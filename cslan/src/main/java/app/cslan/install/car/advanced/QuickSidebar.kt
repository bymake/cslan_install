package app.cslan.install.car.advanced

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import app.cslan.install.R
import app.cslan.install.common.mode.AppMode
import app.cslan.install.common.mode.AppModeStore
import kotlin.math.abs

/**
 * 车机高级页「04 系统 - 快捷操作」：
 * 是本应用内置的悬浮功能（由 AdvancedKeepAliveService 管理），不是独立 App。
 *
 * 收起态：紧贴屏幕左侧的毛玻璃小箭头（内侧直角、外侧圆角，图标严格居中）；
 * 左侧整条边缘透明热区，任意位置向右滑动或点击小箭头唤出。
 * 滑动唤出：面板缓慢从左画出，从未模糊到清晰渐变。
 * 点击箭头：先从箭头原尺寸/原位置等宽等高画出同高度横条，再上下展开成完整面板。
 * 展开后只显示图标：默认仅「多任务」，可长按删除；底部固定空图标加号，点击选择应用/多任务新增。
 * 点击面板外空白处收回，面板向左滑出后左侧小箭头重新滑入。
 */
object QuickSidebar {
    private const val TAG = "CarTools"
    private const val PREFS_FILE = "advanced_panel"
    private const val KEY_ITEMS = "quick_sidebar_items"
    private const val ACTION_RECENTS = "recents"
    private const val APP_LIMIT = 80
    private const val EDGE_OVERDRAW_DP = 2

    private val main = Handler(Looper.getMainLooper())

    private var appContext: Context? = null
    private var windowManager: WindowManager? = null

    private var touchStripView: View? = null
    private var arrowView: View? = null
    private var arrowParams: WindowManager.LayoutParams? = null
    private var arrowAnimator: ValueAnimator? = null

    private var panelView: View? = null
    private var panelOuter: FrameLayout? = null
    private var panelContentView: View? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var panelAnimator: ValueAnimator? = null
    private var panelStage2Animator: ValueAnimator? = null
    private var scrimView: View? = null

    private var pickerView: View? = null
    private var pickerCardView: View? = null

    private var panelOpen = false
    private var panelClosing = false
    private var generation = 0
    private var appsLoading = false
    private var appShortcuts: List<AppShortcut> = emptyList()

    private data class AppShortcut(
        val packageName: String,
        val className: String,
        val label: String,
        val icon: Drawable,
    )

    private data class PanelViews(
        val outer: FrameLayout,
        val content: ScrollView,
    )

    private data class SidebarEntry(
        val action: String? = null,
        val packageName: String? = null,
        val className: String? = null,
    ) {
        fun encode(): String =
            if (action != null) "action:$action" else "app:${packageName.orEmpty()}/${className.orEmpty()}"

        companion object {
            fun decode(raw: String): SidebarEntry? {
                if (raw.startsWith("action:")) {
                    val action = raw.substringAfter("action:")
                    if (action.isBlank()) return null
                    return SidebarEntry(action = action)
                }
                if (raw.startsWith("app:")) {
                    val body = raw.substringAfter("app:")
                    val pkg = body.substringBefore("/", "")
                    val cls = body.substringAfter("/", "")
                    if (pkg.isBlank() || cls.isBlank()) return null
                    return SidebarEntry(packageName = pkg, className = cls)
                }
                return null
            }
        }
    }

    /** 幂等：服务启动、配置变化、开关重开时调用。必须已授予 SYSTEM_ALERT_WINDOW。 */
    fun apply(ctx: Context) {
        val app = ctx.applicationContext
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { apply(app) }
            return
        }
        if (!isEnabled(app) || !Settings.canDrawOverlays(app)) {
            if (isEnabled(app)) Log.w(TAG, "快捷操作已开启但未授予悬浮窗权限，暂不显示")
            teardown()
            return
        }
        if (appContext === app && (touchStripView != null || panelView != null)) return

        teardown()
        appContext = app
        windowManager = app.getSystemService(WindowManager::class.java)
        runCatching {
            if (!WheelKeyAccessibilityService.isEnabled(app)) {
                WheelKeyAccessibilityService.ensureEnabled(app)
            }
        }
        showHandle(app, animateIn = false)
        loadApps(app, generation)
    }

    /** 关闭开关、退出车机模式、保活服务销毁或授权到期时调用。 */
    fun shutdown() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { shutdown() }
            return
        }
        teardown()
    }

    fun isShowing(): Boolean =
        arrowView != null || touchStripView != null || panelView != null || pickerView != null

    private fun isEnabled(app: Context): Boolean =
        AppModeStore.saved(app) == AppMode.CAR && AdvancedPrefs.quickActionsEnabled(app)

    private fun teardown() {
        generation++
        appsLoading = false
        appShortcuts = emptyList()
        panelOpen = false
        panelClosing = false
        val oldPicker = pickerView
        val oldCard = pickerCardView
        val oldPanel = panelView
        val oldScrim = scrimView
        val oldStrip = touchStripView
        val oldArrow = arrowView
        val oldWm = windowManager
        // 先清空引用，防止取消动画时回调再次执行 finishClosePanel/showHandle
        pickerView = null
        pickerCardView = null
        panelView = null
        panelOuter = null
        panelContentView = null
        panelParams = null
        scrimView = null
        touchStripView = null
        arrowView = null
        arrowParams = null
        arrowAnimator?.cancel()
        arrowAnimator = null
        panelAnimator?.cancel()
        panelAnimator = null
        panelStage2Animator?.cancel()
        panelStage2Animator = null
        oldPanel?.animate()?.cancel()
        oldScrim?.animate()?.cancel()
        oldPicker?.animate()?.cancel()
        oldCard?.animate()?.cancel()
        listOf(oldPicker, oldPanel, oldScrim, oldStrip, oldArrow).forEach { view ->
            if (view != null && oldWm != null) {
                runCatching { oldWm.removeViewImmediate(view) }
                    .onFailure { Log.w(TAG, "快捷操作移除悬浮窗失败：${it.javaClass.simpleName}: ${it.message}") }
            }
        }
        windowManager = null
        appContext = null
    }

    private fun removeOverlayView(view: View?) {
        val wm = windowManager ?: appContext?.getSystemService(WindowManager::class.java)
        if (view == null || wm == null) return
        runCatching { wm.removeViewImmediate(view) }
            .onFailure { Log.w(TAG, "快捷操作移除悬浮窗失败：${it.javaClass.simpleName}: ${it.message}") }
    }

    private fun overlayParams(
        ctx: Context,
        width: Int,
        height: Int,
        gravity: Int,
        blurRadiusDp: Int = 0,
        touchable: Boolean = true,
        flushToEdge: Boolean = false,
        blurFlag: Boolean = false,
    ): WindowManager.LayoutParams {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!touchable) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        if ((blurRadiusDp > 0 || blurFlag) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
        }
        val params = WindowManager.LayoutParams(
            width,
            height,
            type,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            this.gravity = gravity
            x = 0
            y = 0
        }
        // 贴左边缘：禁止系统 inset / cutout 给悬浮窗留白，并额外向左压 2dp，保证视觉上零间隔
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                params.fitInsetsTypes = 0
                params.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                params.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (flushToEdge) {
            params.x = -dp(ctx, EDGE_OVERDRAW_DP)
        }
        if (blurRadiusDp > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { params.blurBehindRadius = dp(ctx, blurRadiusDp) }
        }
        return params
    }

    // ---- 收起态：左侧整条边缘透明热区 + 贴边毛玻璃小箭头 ----

    private fun showHandle(app: Context, animateIn: Boolean) {
        val wm = windowManager ?: return
        if (!isEnabled(app) || !Settings.canDrawOverlays(app)) return
        removeOverlayView(touchStripView)
        removeOverlayView(arrowView)
        touchStripView = null
        arrowView = null
        arrowParams = null

        val arrowWidth = dp(app, 22)
        val arrowHeight = dp(app, 62)
        val flushX = -dp(app, EDGE_OVERDRAW_DP)

        val arrow = FrameLayout(app).apply {
            background = edgeGlassBackground(
                app,
                radiusDp = 12f,
                color = Color.argb(166, 28, 32, 40),
                strokeColor = Color.argb(70, 255, 255, 255),
            )
            elevation = dp(app, 4).toFloat()
            alpha = if (animateIn) 0f else 1f
            contentDescription = "展开快捷操作"
        }
        arrow.addView(
            ImageView(app).apply {
                setImageResource(R.drawable.ic_quick_arrow)
                setColorFilter(Color.WHITE)
                alpha = 0.92f
            },
            FrameLayout.LayoutParams(dp(app, 12), dp(app, 20), Gravity.CENTER),
        )

        val arrowLp = overlayParams(
            ctx = app,
            width = arrowWidth,
            height = arrowHeight,
            gravity = Gravity.START or Gravity.CENTER_VERTICAL,
            blurRadiusDp = 20,
            touchable = false,
            flushToEdge = true,
        ).apply {
            x = if (animateIn) flushX - arrowWidth else flushX
        }

        val strip = FrameLayout(app).apply {
            setBackgroundColor(Color.TRANSPARENT)
            alpha = if (animateIn) 0f else 1f
        }
        val swipeThreshold = dp(app, 26).toFloat()
        val touchSlop = dp(app, 8).toFloat()
        var downRawX = 0f
        var downRawY = 0f
        var moved = false
        var opened = false
        strip.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    moved = false
                    opened = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(event.rawX - downRawX) > touchSlop || abs(event.rawY - downRawY) > touchSlop) {
                        moved = true
                    }
                    if (!opened && event.rawX - downRawX > swipeThreshold) {
                        opened = true
                        main.post { showPanel(app, fromSwipe = true) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!opened && !moved) {
                        val centerY = strip.height / 2f
                        if (abs(event.y - centerY) <= dp(app, 34) && event.x <= dp(app, 26)) {
                            main.post { showPanel(app, fromSwipe = false) }
                        }
                    }
                    true
                }
                else -> true
            }
        }
        val stripLp = overlayParams(
            ctx = app,
            width = dp(app, 24),
            height = WindowManager.LayoutParams.MATCH_PARENT,
            gravity = Gravity.START or Gravity.TOP,
            flushToEdge = true,
        )

        runCatching {
            wm.addView(arrow, arrowLp)
            wm.addView(strip, stripLp)
            arrowView = arrow
            arrowParams = arrowLp
            touchStripView = strip
            if (animateIn) animateArrowIn(app, arrow, arrowLp, strip)
            Log.i(TAG, "快捷操作悬浮箭头已显示")
        }.onFailure {
            removeOverlayView(arrow)
            removeOverlayView(strip)
            Log.w(TAG, "添加快捷操作悬浮箭头失败：${it.javaClass.simpleName}: ${it.message}")
        }
    }

    private fun animateArrowIn(
        app: Context,
        arrow: View,
        params: WindowManager.LayoutParams,
        strip: View,
    ) {
        val wm = windowManager ?: return
        val flushX = -dp(app, EDGE_OVERDRAW_DP)
        val startX = flushX - params.width
        arrowAnimator?.cancel()
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260L
            interpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
            addUpdateListener { va ->
                if (arrowView !== arrow) return@addUpdateListener
                val f = va.animatedValue as Float
                params.x = (startX + (flushX - startX) * f).toInt()
                arrow.alpha = f.coerceAtMost(1f)
                strip.alpha = (f * 0.99f).coerceAtMost(1f)
                runCatching { wm.updateViewLayout(arrow, params) }
            }
            start()
        }
        arrowAnimator = anim
    }

    // ---- 展开态：空白遮罩 + 面板动画 ----

    private fun showPanel(app: Context, fromSwipe: Boolean = false) {
        val wm = windowManager ?: return
        if (panelOpen || panelClosing || pickerView != null || !isEnabled(app) || !Settings.canDrawOverlays(app)) return

        cancelArrowAndRemove()
        arrowAnimator?.cancel()
        arrowAnimator = null

        val scrim = FrameLayout(app).apply {
            setBackgroundColor(Color.argb(26, 0, 0, 0))
            alpha = 0f
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    main.post { closePanel(app) }
                }
                true
            }
        }
        val scrimLp = overlayParams(
            ctx = app,
            width = WindowManager.LayoutParams.MATCH_PARENT,
            height = WindowManager.LayoutParams.MATCH_PARENT,
            gravity = Gravity.START or Gravity.TOP,
        )
        runCatching { wm.addView(scrim, scrimLp) }
            .onFailure {
                Log.w(TAG, "添加快捷操作空白遮罩失败：${it.javaClass.simpleName}: ${it.message}")
                showHandle(app, animateIn = true)
                return
            }
        scrimView = scrim
        scrim.animate().alpha(1f).setDuration(if (fromSwipe) 360L else 240L).start()
        panelOpen = true
        panelClosing = false
        addPanelWindow(app, animateIn = true, fromSwipe = fromSwipe)
        Log.i(TAG, if (fromSwipe) "快捷操作面板滑动展开" else "快捷操作面板点击展开")
    }

    private fun cancelArrowAndRemove() {
        removeOverlayView(touchStripView)
        removeOverlayView(arrowView)
        touchStripView = null
        arrowView = null
        arrowParams = null
    }

    private fun finalPanelHeight(app: Context): Int {
        val entryCount = readEntries(app).size
        val screenHeight = app.resources.displayMetrics.heightPixels
        val maxHeight = (screenHeight * 0.78f).toInt().coerceAtLeast(dp(app, 72))
        val desired = dp(app, 16) + (entryCount + 1) * dp(app, 56)
        return desired.coerceAtMost(maxHeight)
    }

    private fun addPanelWindow(app: Context, animateIn: Boolean, fromSwipe: Boolean) {
        val wm = windowManager ?: return
        val panelHeight = finalPanelHeight(app)
        val panelWidth = dp(app, 68)
        val flushX = -dp(app, EDGE_OVERDRAW_DP)
        val views = buildPanel(app)
        val outer = views.outer
        val content = views.content

        // 窗口本身始终是最终完整尺寸，动画只改内部 outer 视图，避免 WindowManager 改高度时重心漂移
        val root = FrameLayout(app).apply {
            setBackgroundColor(Color.TRANSPARENT)
            clipChildren = false
        }
        val startWidth = if (animateIn && !fromSwipe) dp(app, 22) else panelWidth
        val startHeight = if (animateIn && !fromSwipe) dp(app, 62) else panelHeight
        outer.layoutParams = FrameLayout.LayoutParams(
            startWidth,
            startHeight,
            Gravity.START or Gravity.CENTER_VERTICAL,
        )
        root.addView(outer)
        if (animateIn) {
            content.alpha = 0f
            if (fromSwipe) {
                outer.translationX = -panelWidth.toFloat()
            } else {
                applyContentBlur(content, dp(app, 18).toFloat())
            }
        }

        val lp = overlayParams(
            ctx = app,
            width = panelWidth,
            height = panelHeight,
            gravity = Gravity.START or Gravity.CENTER_VERTICAL,
            blurRadiusDp = if (animateIn) 0 else 24,
            flushToEdge = false,
            blurFlag = true,
        ).apply {
            x = flushX
        }
        runCatching {
            wm.addView(root, lp)
            panelView = root
            panelOuter = outer
            panelContentView = content
            panelParams = lp
            if (animateIn) {
                if (fromSwipe) {
                    // 先同步布局一次并生成低清模糊快照，保证 Android 9 也能看到「模糊→清晰」
                    root.measure(
                        View.MeasureSpec.makeMeasureSpec(panelWidth, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(panelHeight, View.MeasureSpec.EXACTLY),
                    )
                    root.layout(0, 0, panelWidth, panelHeight)
                    content.alpha = 1f
                    val blurOverlay = buildBlurOverlay(app, outer, panelWidth, panelHeight)
                    if (blurOverlay != null) {
                        outer.addView(
                            blurOverlay,
                            FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT,
                            ),
                        )
                    }
                    content.alpha = 0f
                    animateSwipeOpen(root, outer, content, blurOverlay, lp, panelWidth)
                } else {
                    animateTapMorphOpen(app, root, outer, content, lp, panelWidth, panelHeight)
                }
            }
        }.onFailure {
            Log.w(TAG, "添加快捷操作面板失败：${it.javaClass.simpleName}: ${it.message}")
            if (panelOpen && panelView == null) closePanel(app)
        }
    }

    /** 滑动唤出：缓慢从左画出，模糊快照渐隐、清晰内容渐显，同时背景模糊逐渐加深。 */
    private fun animateSwipeOpen(
        root: View,
        outer: FrameLayout,
        content: View,
        blurOverlay: View?,
        lp: WindowManager.LayoutParams,
        panelWidth: Int,
    ) {
        val wm = windowManager ?: return
        panelAnimator?.cancel()
        val startX = -panelWidth.toFloat()
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 480L
            interpolator = PathInterpolator(0.25f, 0.1f, 0.25f, 1f)
            addUpdateListener { va ->
                if (panelView !== root) return@addUpdateListener
                val f = va.animatedValue as Float
                outer.translationX = startX * (1f - f)
                blurOverlay?.alpha = (1f - f).coerceIn(0f, 1f)
                content.alpha = (0.08f + 0.92f * f).coerceIn(0f, 1f)
                setBlurBehind(wm, root, lp, 24f * f)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (panelView !== root) return
                    outer.translationX = 0f
                    blurOverlay?.let { view ->
                        view.visibility = View.GONE
                        outer.removeView(view)
                    }
                    content.alpha = 1f
                    applyContentBlur(content, 0f)
                    setBlurBehind(wm, root, lp, 24f)
                }
            })
            start()
        }
        panelAnimator = anim
    }

    /** 点击箭头：先画出与毛玻璃箭头同高度的横条，再上下对称展开成完整面板。 */
    private fun animateTapMorphOpen(
        app: Context,
        root: View,
        outer: FrameLayout,
        content: View,
        lp: WindowManager.LayoutParams,
        finalWidth: Int,
        finalHeight: Int,
    ) {
        val wm = windowManager ?: return
        val startWidth = dp(app, 22)
        val startHeight = dp(app, 62)
        val blurStart = dp(app, 18).toFloat()
        val outerLp = outer.layoutParams as FrameLayout.LayoutParams
        panelAnimator?.cancel()
        panelStage2Animator?.cancel()

        fun applyOuterSize(width: Int, height: Int) {
            outerLp.width = width
            outerLp.height = height
            outerLp.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            outer.layoutParams = outerLp
        }

        fun runStage2() {
            val stage2 = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 440L
                interpolator = PathInterpolator(0.25f, 0.1f, 0.25f, 1f)
                addUpdateListener { va ->
                    if (panelView !== root) return@addUpdateListener
                    val f = va.animatedValue as Float
                    applyOuterSize(
                        finalWidth,
                        (startHeight + (finalHeight - startHeight) * f).toInt(),
                    )
                    content.alpha = f.coerceAtMost(1f)
                    applyContentBlur(content, blurStart * (1f - f))
                    setBlurBehind(wm, root, lp, 24f * f)
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (panelView !== root) return
                        applyOuterSize(finalWidth, finalHeight)
                        content.alpha = 1f
                        applyContentBlur(content, 0f)
                        setBlurBehind(wm, root, lp, 24f)
                    }
                })
                start()
            }
            panelStage2Animator = stage2
        }

        // 阶段 1：保持箭头高度，先横向画出与毛玻璃箭头等高的横条
        val stage1 = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 190L
            interpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
            addUpdateListener { va ->
                if (panelView !== root) return@addUpdateListener
                val f = va.animatedValue as Float
                applyOuterSize(
                    (startWidth + (finalWidth - startWidth) * f).toInt(),
                    startHeight,
                )
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (panelView !== root) return
                    applyOuterSize(finalWidth, startHeight)
                    runStage2()
                }
            })
            start()
        }
        panelAnimator = stage1
    }

    private fun refreshPanel(app: Context) {
        if (!panelOpen || panelClosing) return
        cancelPanelAnimators()
        removeOverlayView(panelView)
        panelView = null
        panelOuter = null
        panelContentView = null
        panelParams = null
        addPanelWindow(app, animateIn = false, fromSwipe = false)
    }

    private fun cancelPanelAnimators() {
        panelAnimator?.cancel()
        panelAnimator = null
        panelStage2Animator?.cancel()
        panelStage2Animator = null
        panelView?.animate()?.cancel()
    }

    private fun closePanel(app: Context, onClosed: (() -> Unit)? = null) {
        if (panelClosing) return
        if (!panelOpen || panelView == null) {
            onClosed?.invoke()
            return
        }
        closePicker(app, immediate = true)
        panelClosing = true
        cancelPanelAnimators()
        val panel = panelView ?: run {
            panelClosing = false
            onClosed?.invoke()
            return
        }
        val outer = panelOuter
        val content = panelContentView
        val panelWidth = dp(app, 68)
        scrimView?.animate()?.alpha(0f)?.setDuration(180L)?.start()
        val startTx = outer?.translationX ?: 0f
        val endTx = -panelWidth.toFloat()
        val blurEnd = dp(app, 10).toFloat()
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 230L
            interpolator = PathInterpolator(0.4f, 0f, 0.8f, 0.55f)
            addUpdateListener { va ->
                if (panelView !== panel) return@addUpdateListener
                val f = va.animatedValue as Float
                outer?.translationX = startTx + (endTx - startTx) * f
                panel.alpha = 1f - f
                content?.let { applyContentBlur(it, blurEnd * f) }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (panelView !== panel) return
                    finishClosePanel(app, panel, onClosed)
                }
            })
            start()
        }
        panelAnimator = anim
    }

    private fun finishClosePanel(app: Context, panel: View, onClosed: (() -> Unit)?) {
        removeOverlayView(panel)
        removeOverlayView(scrimView)
        if (panelView === panel) panelView = null
        panelOuter = null
        panelContentView = null
        panelParams = null
        scrimView = null
        panelOpen = false
        panelClosing = false
        panelAnimator = null
        panelStage2Animator = null
        if (isEnabled(app) && Settings.canDrawOverlays(app) && pickerView == null) {
            showHandle(app, animateIn = true)
        }
        Log.i(TAG, "快捷操作面板已收回")
        onClosed?.invoke()
    }

    private fun buildPanel(app: Context): PanelViews {
        val outer = FrameLayout(app).apply {
            background = edgeGlassBackground(
                app,
                radiusDp = 12f,
                color = Color.argb(176, 24, 28, 36),
                strokeColor = Color.argb(64, 255, 255, 255),
            )
            clipToOutline = true
            elevation = dp(app, 6).toFloat()
        }
        val scroll = ScrollView(app).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            setBackgroundColor(Color.TRANSPARENT)
        }
        val column = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(app, 4), dp(app, 8), dp(app, 4), dp(app, 8))
        }
        scroll.addView(
            column,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        outer.addView(
            scroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )

        readEntries(app).forEach { entry ->
            column.addView(buildIconView(app, entry))
        }
        column.addView(
            plusIconView(app).apply {
                setOnClickListener { showPicker(app) }
            },
        )
        return PanelViews(outer, scroll)
    }

    private fun buildIconView(app: Context, entry: SidebarEntry): ImageView {
        val iconView = ImageView(app).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(app, 8), dp(app, 8), dp(app, 8), dp(app, 8))
            background = rounded(app, Color.argb(34, 255, 255, 255), 12f)
            layoutParams = LinearLayout.LayoutParams(dp(app, 52), dp(app, 52)).apply {
                bottomMargin = dp(app, 4)
            }
            contentDescription = entryLabel(app, entry)
        }
        if (entry.action == ACTION_RECENTS) {
            iconView.setImageResource(R.drawable.ic_quick_recents)
            iconView.setColorFilter(Color.WHITE)
        } else {
            val shortcut = resolveShortcut(app, entry)
            iconView.setImageDrawable(shortcut?.icon ?: app.packageManager.defaultActivityIcon)
        }
        iconView.setOnClickListener {
            closePanel(app) {
                executeEntry(app, entry)
            }
        }
        iconView.setOnLongClickListener {
            removeEntry(app, entry)
            Toast.makeText(app, "已删除", Toast.LENGTH_SHORT).show()
            main.post { refreshPanel(app) }
            true
        }
        return iconView
    }

    private fun plusIconView(app: Context): TextView =
        TextView(app).apply {
            text = "+"
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(Color.argb(235, 255, 255, 255))
            background = glassBackground(app, Color.argb(26, 255, 255, 255), 12f, Color.argb(105, 255, 255, 255))
            layoutParams = LinearLayout.LayoutParams(dp(app, 52), dp(app, 52)).apply {
                bottomMargin = dp(app, 4)
            }
            contentDescription = "添加快捷图标"
        }

    // ---- 新增图标选择器 ----

    private fun showPicker(app: Context) {
        val wm = windowManager ?: return
        if (pickerView != null) return
        val root = FrameLayout(app).apply {
            setBackgroundColor(Color.argb(125, 0, 0, 0))
            alpha = 0f
            setOnClickListener { closePicker(app) }
        }
        val screenWidth = app.resources.displayMetrics.widthPixels
        val screenHeight = app.resources.displayMetrics.heightPixels
        val cardWidth = minOf(screenWidth - dp(app, 40), dp(app, 340)).coerceAtLeast(dp(app, 240))
        val cardHeight = minOf((screenHeight * 0.78f).toInt(), dp(app, 540)).coerceAtLeast(dp(app, 240))
        val card = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            background = glassBackground(app, Color.argb(238, 26, 30, 38), 18f, Color.argb(70, 255, 255, 255))
            clipToOutline = true
            elevation = dp(app, 10).toFloat()
            setPadding(dp(app, 14), dp(app, 14), dp(app, 14), dp(app, 10))
            isClickable = true
            setOnClickListener { }
            scaleX = 0.96f
            scaleY = 0.96f
            alpha = 0f
        }
        card.addView(
            TextView(app).apply {
                text = "添加快捷图标"
                textSize = 17f
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, dp(app, 8))
            },
        )
        val list = ScrollView(app).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
        }
        val listColumn = LinearLayout(app).apply { orientation = LinearLayout.VERTICAL }
        list.addView(
            listColumn,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        card.addView(
            list,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )

        listColumn.addView(
            pickerRow(app, R.drawable.ic_quick_recents, "多任务", null) {
                addEntry(app, SidebarEntry(action = ACTION_RECENTS))
                closePicker(app)
                refreshPanel(app)
            },
        )
        if (appShortcuts.isEmpty()) {
            listColumn.addView(
                TextView(app).apply {
                    text = if (appsLoading) "正在加载应用…" else "没有可添加的应用"
                    textSize = 14f
                    setTextColor(Color.argb(190, 255, 255, 255))
                    gravity = Gravity.CENTER
                    setPadding(0, dp(app, 22), 0, dp(app, 22))
                },
            )
        } else {
            appShortcuts.forEach { shortcut ->
                listColumn.addView(
                    pickerRow(app, null, shortcut.label, shortcut.icon) {
                        addEntry(
                            app,
                            SidebarEntry(
                                packageName = shortcut.packageName,
                                className = shortcut.className,
                            ),
                        )
                        closePicker(app)
                        refreshPanel(app)
                    },
                )
            }
        }

        root.addView(card, FrameLayout.LayoutParams(cardWidth, cardHeight, Gravity.CENTER))
        val lp = overlayParams(
            ctx = app,
            width = WindowManager.LayoutParams.MATCH_PARENT,
            height = WindowManager.LayoutParams.MATCH_PARENT,
            gravity = Gravity.START or Gravity.TOP,
            blurRadiusDp = 16,
        )
        runCatching {
            wm.addView(root, lp)
            pickerView = root
            pickerCardView = card
            root.animate().alpha(1f).setDuration(200L).start()
            card.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(280L)
                .setInterpolator(PathInterpolator(0.22f, 1f, 0.36f, 1f))
                .start()
            Log.i(TAG, "快捷操作新增图标选择器已展开")
        }.onFailure {
            Log.w(TAG, "打开快捷操作新增图标选择器失败：${it.javaClass.simpleName}: ${it.message}")
        }
    }

    private fun pickerRow(
        app: Context,
        iconRes: Int?,
        label: String,
        iconDrawable: Drawable?,
        onClick: () -> Unit,
    ): LinearLayout =
        LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(app, 6), dp(app, 8), dp(app, 6), dp(app, 8))
            background = rounded(app, Color.argb(20, 255, 255, 255), 10f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(app, 6) }
            isClickable = true
            setOnClickListener { onClick() }
            addView(
                ImageView(app).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(app, 42), dp(app, 42))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    if (iconRes != null) {
                        setImageResource(iconRes)
                        setColorFilter(Color.WHITE)
                        setPadding(dp(app, 7), dp(app, 7), dp(app, 7), dp(app, 7))
                    } else {
                        setImageDrawable(iconDrawable ?: app.packageManager.defaultActivityIcon)
                        setPadding(dp(app, 3), dp(app, 3), dp(app, 3), dp(app, 3))
                    }
                },
            )
            addView(
                TextView(app).apply {
                    text = label
                    textSize = 15f
                    setTextColor(Color.WHITE)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { marginStart = dp(app, 12) }
                },
            )
        }

    private fun closePicker(app: Context, immediate: Boolean = false) {
        val root = pickerView ?: return
        val card = pickerCardView
        if (immediate) {
            root.animate().cancel()
            card?.animate()?.cancel()
            removeOverlayView(root)
            if (pickerView === root) {
                pickerView = null
                pickerCardView = null
            }
            return
        }
        root.animate().cancel()
        card?.animate()?.cancel()
        root.animate()
            .alpha(0f)
            .setDuration(150L)
            .withEndAction {
                if (pickerView === root) {
                    removeOverlayView(root)
                    pickerView = null
                    pickerCardView = null
                    Log.i(TAG, "快捷操作新增图标选择器已关闭")
                }
            }
            .start()
        card?.animate()
            ?.scaleX(0.97f)
            ?.scaleY(0.97f)
            ?.alpha(0f)
            ?.setDuration(150L)
            ?.start()
    }

    // ---- 持久化与图标解析 ----

    private fun readEntries(app: Context): List<SidebarEntry> {
        val prefs = app.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ITEMS, null)
        if (raw == null) return listOf(SidebarEntry(action = ACTION_RECENTS))
        if (raw.isEmpty()) return emptyList()
        return raw.split("\n").mapNotNull { SidebarEntry.decode(it) }.distinct()
    }

    private fun saveEntries(app: Context, entries: List<SidebarEntry>) {
        val raw = entries.joinToString("\n") { it.encode() }
        app.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ITEMS, raw)
            .commit()
    }

    private fun addEntry(app: Context, entry: SidebarEntry) {
        val entries = readEntries(app).toMutableList()
        if (entries.any { it.encode() == entry.encode() }) {
            Toast.makeText(app, "已在快捷操作中", Toast.LENGTH_SHORT).show()
            return
        }
        entries.add(entry)
        saveEntries(app, entries)
    }

    private fun removeEntry(app: Context, entry: SidebarEntry) {
        val entries = readEntries(app).filterNot { it.encode() == entry.encode() }
        saveEntries(app, entries)
    }

    private fun entryLabel(app: Context, entry: SidebarEntry): String =
        if (entry.action == ACTION_RECENTS) "多任务" else resolveShortcut(app, entry)?.label ?: "应用"

    private fun resolveShortcut(app: Context, entry: SidebarEntry): AppShortcut? {
        val pkg = entry.packageName ?: return null
        val cls = entry.className ?: return null
        val pm = app.packageManager
        return runCatching {
            val info = pm.getActivityInfo(ComponentName(pkg, cls), 0)
            val label = runCatching { info.loadLabel(pm).toString() }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: pkg
            val icon = runCatching { info.loadIcon(pm) }.getOrNull() ?: pm.defaultActivityIcon
            AppShortcut(pkg, cls, label, icon)
        }.getOrNull()
    }

    private fun loadApps(app: Context, gen: Int) {
        if (appsLoading) return
        appsLoading = true
        Thread({
            val pm = app.packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = runCatching { pm.queryIntentActivities(launcherIntent, 0) }.getOrDefault(emptyList())
            val list = resolved.asSequence()
                .mapNotNull { info ->
                    val ai = info.activityInfo ?: return@mapNotNull null
                    if (ai.packageName == app.packageName) return@mapNotNull null
                    val label = runCatching { info.loadLabel(pm).toString() }.getOrNull()
                        ?.takeIf { it.isNotBlank() } ?: ai.packageName
                    val icon = runCatching { info.loadIcon(pm) }.getOrNull() ?: return@mapNotNull null
                    AppShortcut(ai.packageName, ai.name, label, icon)
                }
                .sortedBy { it.label.lowercase() }
                .take(APP_LIMIT)
                .toList()
            main.post {
                if (gen != generation || appContext !== app) return@post
                appsLoading = false
                appShortcuts = list
                if (panelOpen && !panelClosing) refreshPanel(app)
                if (pickerView != null) {
                    val old = pickerView
                    old?.animate()?.cancel()
                    pickerCardView?.animate()?.cancel()
                    removeOverlayView(old)
                    pickerView = null
                    pickerCardView = null
                    showPicker(app)
                }
            }
        }, "quick-sidebar-apps").apply { isDaemon = true }.start()
    }

    // ---- 动作执行 ----

    private fun executeEntry(app: Context, entry: SidebarEntry) {
        if (entry.action == ACTION_RECENTS) {
            performGlobal(app, AccessibilityService.GLOBAL_ACTION_RECENTS)
            return
        }
        val pkg = entry.packageName ?: return
        val cls = entry.className ?: return
        runCatching {
            val intent = Intent().setClassName(pkg, cls).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            }
            app.startActivity(intent)
        }.onFailure {
            Log.w(TAG, "快捷操作启动应用失败 $pkg/$cls：${it.javaClass.simpleName}: ${it.message}")
            Toast.makeText(app, "无法启动该应用", Toast.LENGTH_SHORT).show()
        }
    }

    private fun performGlobal(app: Context, action: Int) {
        val ok = WheelKeyAccessibilityService.globalAction(action)
        if (!ok) {
            Toast.makeText(app, "请先开启接管支持（无障碍按键通道）", Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyContentBlur(view: View, radiusPx: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        runCatching {
            if (radiusPx <= 0.15f) {
                view.setRenderEffect(null)
            } else {
                view.setRenderEffect(
                    RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP),
                )
            }
        }
    }

    /** Android 12+ 跨窗口背景模糊强度渐变；低版本自动跳过。 */
    private fun setBlurBehind(
        wm: WindowManager,
        root: View,
        lp: WindowManager.LayoutParams,
        radiusDp: Float,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val ctx = appContext ?: return
        runCatching {
            lp.blurBehindRadius = (radiusDp * ctx.resources.displayMetrics.density).toInt().coerceAtLeast(0)
            wm.updateViewLayout(root, lp)
        }
    }

    /** 生成面板低清模糊快照，用于所有 Android 版本上实现「模糊→清晰」渐变。 */
    private fun buildBlurOverlay(app: Context, outer: View, width: Int, height: Int): ImageView? {
        val blurred = runCatching { createBlurredSnapshot(outer, width, height) }.getOrNull() ?: return null
        return ImageView(app).apply {
            setImageBitmap(blurred)
            scaleType = ImageView.ScaleType.FIT_XY
            isClickable = false
            isFocusable = false
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }
    }

    private fun createBlurredSnapshot(view: View, width: Int, height: Int): Bitmap? {
        if (width <= 0 || height <= 0) return null
        val full = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(full)
        view.draw(canvas)
        val sw = (width / 14).coerceAtLeast(3)
        val sh = (height / 14).coerceAtLeast(3)
        val small = Bitmap.createScaledBitmap(full, sw, sh, true)
        full.recycle()
        boxBlur(small)
        val blurred = Bitmap.createScaledBitmap(small, width, height, true)
        small.recycle()
        return blurred
    }

    private fun boxBlur(bitmap: Bitmap) {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 3 || h < 3) return
        val src = IntArray(w * h)
        val dst = IntArray(w * h)
        bitmap.getPixels(src, 0, w, 0, 0, w, h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var a = 0
                var r = 0
                var g = 0
                var b = 0
                var n = 0
                for (dy in -1..1) {
                    val yy = (y + dy).coerceIn(0, h - 1)
                    for (dx in -1..1) {
                        val xx = (x + dx).coerceIn(0, w - 1)
                        val p = src[yy * w + xx]
                        a += (p ushr 24) and 0xff
                        r += (p ushr 16) and 0xff
                        g += (p ushr 8) and 0xff
                        b += p and 0xff
                        n++
                    }
                }
                dst[y * w + x] = ((a / n) shl 24) or
                    ((r / n) shl 16) or
                    ((g / n) shl 8) or
                    (b / n)
            }
        }
        bitmap.setPixels(dst, 0, w, 0, 0, w, h)
    }

    private fun dp(ctx: Context, value: Int): Int =
        (value * ctx.resources.displayMetrics.density + 0.5f).toInt()

    private fun rounded(
        ctx: Context,
        color: Int,
        radiusDp: Float,
        strokeColor: Int? = null,
        strokeDp: Float = 0f,
    ): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(color)
            cornerRadius = radiusDp * ctx.resources.displayMetrics.density
            if (strokeColor != null && strokeDp > 0f) {
                setStroke(dp(ctx, strokeDp.toInt().coerceAtLeast(1)), strokeColor)
            }
        }

    private fun glassBackground(
        ctx: Context,
        color: Int,
        radiusDp: Float,
        strokeColor: Int,
    ): GradientDrawable = rounded(ctx, color, radiusDp, strokeColor, 1f)

    /** 贴边悬浮件：内侧（屏幕左缘）直角，外侧（右边）圆角。 */
    private fun edgeGlassBackground(
        ctx: Context,
        radiusDp: Float,
        color: Int,
        strokeColor: Int,
    ): GradientDrawable {
        val r = radiusDp * ctx.resources.displayMetrics.density
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(color)
            cornerRadii = floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
            setStroke(dp(ctx, 1), strokeColor)
        }
    }
}
