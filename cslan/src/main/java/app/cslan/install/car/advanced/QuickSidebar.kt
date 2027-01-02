package app.cslan.install.car.advanced

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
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
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.LinearInterpolator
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
import kotlin.math.hypot

/**
 * 车机高级页「04 系统 - 快捷操作」：
 * 本应用内置的悬浮侧边栏功能（由 AdvancedKeepAliveService 管理），不是独立 App。
 *
 * 收起态：紧贴屏幕左缘的毛玻璃小箭头（内侧直角、外侧圆角，图标严格居中）；
 * 左侧整条边缘透明热区，点击箭头或任意位置向右滑动唤出。
 * 滑动唤出：箭头彻底隐藏，面板缓慢从左画出，图标由模糊渐变为清晰。
 * 点击唤出：箭头淡出、面板从箭头原尺寸连续平滑长成完整面板，图标由模糊渐变为清晰。
 * 面板最多完整显示 9 个槽位，无半截图标；加号位于列表最下端并随列表滚动；第 5 槽正好在屏幕中心/箭头位置。
 * 长按图标进入抖动编辑态：所有图标轻微抖动、屏幕中心显示垃圾桶；按住图标可拖动排序，拖到垃圾桶松手删除。
 * 点击面板外空白：编辑态先退出编辑，常态收回面板。
 * 关闭快捷操作开关：彻底移除所有悬浮窗、编辑层与动画，立即完全关闭。
 */
object QuickSidebar {
    private const val TAG = "CarTools"
    private const val PREFS_FILE = "advanced_panel"
    private const val KEY_ITEMS = "quick_sidebar_items"
    private const val ACTION_RECENTS = "recents"
    private const val APP_LIMIT = 80
    private const val EDGE_OVERDRAW_DP = 2

    private const val PANEL_WIDTH_DP = 68
    private const val ICON_SIZE_DP = 52
    private const val ROW_HEIGHT_DP = 60
    private const val PANEL_VERTICAL_PADDING_DP = 8
    private const val MAX_VISIBLE_SLOTS = 9
    private const val ARROW_WIDTH_DP = 22
    private const val ARROW_HEIGHT_DP = 62
    private const val TRASH_SIZE_DP = 96
    private const val TRASH_HOT_RADIUS_DP = 82

    private val main = Handler(Looper.getMainLooper())

    private var appContext: Context? = null
    private var windowManager: WindowManager? = null

    private var touchStripView: View? = null
    private var arrowView: View? = null
    private var arrowParams: WindowManager.LayoutParams? = null
    private var arrowAnimator: ValueAnimator? = null

    private var panelView: View? = null
    private var panelOuter: FrameLayout? = null
    private var panelScrollView: ScrollView? = null
    private var panelContentView: View? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var panelAnimator: ValueAnimator? = null
    private var panelBlurOverlay: ImageView? = null
    private var panelChevron: ImageView? = null
    private var panelIconViews: List<Pair<ImageView, SidebarEntry>> = emptyList()
    private var panelRowHeightPx = 0

    private var scrimView: View? = null
    private var pickerView: View? = null
    private var pickerCardView: View? = null

    private var editMode = false
    private var jiggleRunners: MutableList<Pair<View, ObjectAnimator>> = mutableListOf()

    private var dragLayerView: FrameLayout? = null
    private var dragTrashView: ImageView? = null
    private var dragFloatingView: ImageView? = null
    private var dragActive = false
    private var dragEntry: SidebarEntry? = null
    private var dragSourceView: ImageView? = null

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

    private data class PanelMetrics(
        val panelHeight: Int,
        val entryAreaHeight: Int,
        val totalSlots: Int,
        val rowHeight: Int,
        val iconSize: Int,
    )

    private data class PanelViews(
        val outer: FrameLayout,
        val scroll: ScrollView,
        val column: LinearLayout,
        val plus: View,
        val icons: List<Pair<ImageView, SidebarEntry>>,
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
        if (appContext === app && (touchStripView != null || panelView != null || dragLayerView != null)) return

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

    /** 关闭开关、退出车机模式、保活服务销毁或授权到期时调用：彻底移除所有悬浮窗与编辑层。 */
    fun shutdown() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post {
                main.removeCallbacksAndMessages(null)
                teardown()
            }
            return
        }
        main.removeCallbacksAndMessages(null)
        teardown()
    }

    fun isShowing(): Boolean =
        arrowView != null || touchStripView != null || panelView != null ||
            pickerView != null || dragLayerView != null

    private fun isEnabled(app: Context): Boolean =
        AppModeStore.saved(app) == AppMode.CAR && AdvancedPrefs.quickActionsEnabled(app)

    private val activeOverlays = mutableListOf<Pair<View, WindowManager>>()

    private fun addOverlay(wm: WindowManager, view: View, lp: WindowManager.LayoutParams) {
        wm.addView(view, lp)
        activeOverlays.removeAll { it.first === view }
        activeOverlays.add(view to wm)
    }

    private fun teardown() {
        generation++
        appsLoading = false
        appShortcuts = emptyList()
        panelOpen = false
        panelClosing = false
        editMode = false
        dragActive = false
        dragEntry = null
        dragSourceView = null

        stopJiggleInternal()
        val oldPicker = pickerView
        val oldCard = pickerCardView
        val oldPanel = panelView
        val oldScrim = scrimView
        val oldStrip = touchStripView
        val oldArrow = arrowView
        val oldDragLayer = dragLayerView
        val oldWm = windowManager
        // 先清空引用，防止取消动画时回调再次执行 finishClosePanel/showHandle
        pickerView = null
        pickerCardView = null
        panelView = null
        panelOuter = null
        panelScrollView = null
        panelContentView = null
        panelParams = null
        panelBlurOverlay = null
        panelChevron = null
        panelIconViews = emptyList()
        panelRowHeightPx = 0
        scrimView = null
        touchStripView = null
        arrowView = null
        arrowParams = null
        dragLayerView = null
        dragTrashView = null
        dragFloatingView = null
        arrowAnimator?.cancel()
        arrowAnimator = null
        panelAnimator?.cancel()
        panelAnimator = null
        oldPanel?.animate()?.cancel()
        oldScrim?.animate()?.cancel()
        oldPicker?.animate()?.cancel()
        oldCard?.animate()?.cancel()
        oldDragLayer?.animate()?.cancel()
        val tracked = activeOverlays.toList()
        activeOverlays.clear()
        // 按实际 addView 时绑定的 WindowManager 逐个移除，避免 windowManager 字段被提前清空导致窗口泄漏
        val targets = linkedMapOf<View, WindowManager>()
        tracked.forEach { (view, wm) -> targets[view] = wm }
        listOf(oldDragLayer, oldPicker, oldPanel, oldScrim, oldStrip, oldArrow).forEach { view ->
            if (view != null && !targets.containsKey(view)) {
                oldWm?.let { targets[view] = it }
            }
        }
        Log.i(TAG, "快捷操作 teardown：active=${tracked.size} arrow=${oldArrow != null} strip=${oldStrip != null} wm=${oldWm != null}")
        targets.forEach { (view, wm) ->
            runCatching { wm.removeViewImmediate(view) }
                .onFailure { Log.w(TAG, "快捷操作移除悬浮窗失败：${it.javaClass.simpleName}: ${it.message}") }
        }
        windowManager = null
        appContext = null
        Log.i(TAG, "快捷操作已彻底关闭，所有悬浮窗已移除")
    }

    private fun removeOverlayView(view: View?) {
        if (view == null) return
        val idx = activeOverlays.indexOfFirst { it.first === view }
        val trackedWm = if (idx >= 0) activeOverlays.removeAt(idx).second else null
        activeOverlays.removeAll { it.first === view }
        val wm = trackedWm ?: windowManager ?: appContext?.getSystemService(WindowManager::class.java)
        if (wm == null) return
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

        val arrowWidth = dp(app, ARROW_WIDTH_DP)
        val arrowHeight = dp(app, ARROW_HEIGHT_DP)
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
                            // 点击毛玻璃箭头与侧边滑动唤出完全一致，不再使用单独的点击展开动画
                            main.post { showPanel(app, fromSwipe = true) }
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
            addOverlay(wm, arrow, arrowLp)
            addOverlay(wm, strip, stripLp)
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

    private fun showPanel(app: Context, fromSwipe: Boolean) {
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
                    main.post {
                        if (editMode) exitEditMode(app) else closePanel(app)
                    }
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
        runCatching { addOverlay(wm, scrim, scrimLp) }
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

    /** 固定 9 槽上限：最多完整显示 9 个列表项（快捷图标依次排列，加号位于列表最下端，随列表一起滚动）；屏幕较矮时等比压缩行高。 */
    private fun panelMetrics(app: Context, entryCount: Int): PanelMetrics {
        val screenHeight = app.resources.displayMetrics.heightPixels
        val pad = dp(app, PANEL_VERTICAL_PADDING_DP)
        val maxPanelHeight = (screenHeight - dp(app, 24) * 2).coerceAtLeast(dp(app, 36))
        val rowHeight = minOf(
            dp(app, ROW_HEIGHT_DP),
            ((maxPanelHeight - pad * 2) / MAX_VISIBLE_SLOTS).coerceAtLeast(dp(app, 32)),
        )
        val maxSlots = minOf(
            MAX_VISIBLE_SLOTS,
            ((maxPanelHeight - pad * 2) / rowHeight).coerceAtLeast(1),
        )
        val iconSize = minOf(dp(app, ICON_SIZE_DP), rowHeight - dp(app, 4))
            .coerceAtLeast(dp(app, 28))
        val desiredSlots = entryCount + 1
        val totalSlots = desiredSlots.coerceIn(1, maxSlots)
        val panelHeight = totalSlots * rowHeight + pad * 2
        return PanelMetrics(
            panelHeight = panelHeight,
            entryAreaHeight = panelHeight,
            totalSlots = totalSlots,
            rowHeight = rowHeight,
            iconSize = iconSize,
        )
    }

    private fun addPanelWindow(app: Context, animateIn: Boolean, fromSwipe: Boolean) {
        val wm = windowManager ?: return
        val entries = readEntries(app)
        val metrics = panelMetrics(app, entries.size)
        val panelWidth = dp(app, PANEL_WIDTH_DP)
        val flushX = -dp(app, EDGE_OVERDRAW_DP)
        val views = buildPanel(app, entries, metrics)
        val outer = views.outer
        val content = views.scroll

        // 窗口本身始终固定为最终完整尺寸，动画只改内部 outer 视图，避免 WindowManager 改高度时重心漂移
        val root = FrameLayout(app).apply {
            setBackgroundColor(Color.TRANSPARENT)
            clipChildren = false
        }
        val startWidth = if (animateIn && !fromSwipe) dp(app, ARROW_WIDTH_DP) else panelWidth
        val startHeight = if (animateIn && !fromSwipe) dp(app, ARROW_HEIGHT_DP) else metrics.panelHeight
        outer.layoutParams = FrameLayout.LayoutParams(
            startWidth,
            startHeight,
            Gravity.START or Gravity.CENTER_VERTICAL,
        )
        root.addView(outer)
        if (animateIn) content.alpha = 0f

        val lp = overlayParams(
            ctx = app,
            width = panelWidth,
            height = metrics.panelHeight,
            gravity = Gravity.START or Gravity.CENTER_VERTICAL,
            blurRadiusDp = if (animateIn) 0 else 24,
            flushToEdge = false,
            blurFlag = true,
        ).apply {
            x = flushX
        }
        runCatching {
            addOverlay(wm, root, lp)
            panelView = root
            panelOuter = outer
            panelScrollView = content
            panelContentView = content
            panelParams = lp
            panelIconViews = views.icons
            panelRowHeightPx = metrics.rowHeight
            if (animateIn) {
                if (fromSwipe) {
                    // 先同步布局一次并生成透明内容模糊快照，保证所有版本上都能看到「模糊→清晰」
                    root.measure(
                        View.MeasureSpec.makeMeasureSpec(panelWidth, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(metrics.panelHeight, View.MeasureSpec.EXACTLY),
                    )
                    root.layout(0, 0, panelWidth, metrics.panelHeight)
                    content.alpha = 1f
                    val blurOverlay = buildBlurOverlay(app, outer, panelWidth, metrics.panelHeight)
                    content.alpha = 0f
                    if (blurOverlay != null) {
                        outer.addView(
                            blurOverlay,
                            FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT,
                            ),
                        )
                        panelBlurOverlay = blurOverlay
                    }
                    root.measure(
                        View.MeasureSpec.makeMeasureSpec(panelWidth, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(metrics.panelHeight, View.MeasureSpec.EXACTLY),
                    )
                    root.layout(0, 0, panelWidth, metrics.panelHeight)
                    animateSwipeOpen(root, outer, content, blurOverlay, lp, panelWidth)
                } else {
                    // 点击：先生成完整面板的透明图标模糊快照
                    val olp = outer.layoutParams as FrameLayout.LayoutParams
                    olp.width = panelWidth
                    olp.height = metrics.panelHeight
                    outer.layoutParams = olp
                    root.measure(
                        View.MeasureSpec.makeMeasureSpec(panelWidth, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(metrics.panelHeight, View.MeasureSpec.EXACTLY),
                    )
                    root.layout(0, 0, panelWidth, metrics.panelHeight)
                    content.alpha = 1f
                    val blurOverlay = buildBlurOverlay(app, outer, panelWidth, metrics.panelHeight)
                    content.alpha = 0f
                    applyContentBlur(content, dp(app, 18).toFloat())

                    // 恢复箭头原尺寸，保证与收起态毛玻璃箭头无缝衔接
                    olp.width = startWidth
                    olp.height = startHeight
                    outer.layoutParams = olp
                    if (blurOverlay != null) {
                        outer.addView(
                            blurOverlay,
                            FrameLayout.LayoutParams(
                                panelWidth,
                                metrics.panelHeight,
                                Gravity.CENTER,
                            ),
                        )
                    }
                    val chevron = buildChevron(app)
                    outer.addView(
                        chevron,
                        FrameLayout.LayoutParams(dp(app, 12), dp(app, 20), Gravity.CENTER),
                    )
                    panelBlurOverlay = blurOverlay
                    panelChevron = chevron
                    root.measure(
                        View.MeasureSpec.makeMeasureSpec(panelWidth, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(metrics.panelHeight, View.MeasureSpec.EXACTLY),
                    )
                    root.layout(0, 0, panelWidth, metrics.panelHeight)
                    animateTapOpen(app, root, outer, content, blurOverlay, chevron, lp, panelWidth, metrics.panelHeight)
                }
            } else if (editMode) {
                startJiggle(app)
                ensureDragLayer(app)
            }
        }.onFailure {
            Log.w(TAG, "添加快捷操作面板失败：${it.javaClass.simpleName}: ${it.message}")
            if (panelOpen && panelView == null) closePanel(app)
        }
    }

    /** 滑动唤出：缓慢从左画出，模糊图标快照渐隐、清晰内容渐显，背景模糊逐渐加深。 */
    private fun animateSwipeOpen(
        root: View,
        outer: FrameLayout,
        content: View,
        blurOverlay: ImageView?,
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
                content.alpha = (0.05f + 0.95f * f).coerceIn(0f, 1f)
                setBlurBehind(wm, root, lp, 24f * f)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (panelView !== root) return
                    outer.translationX = 0f
                    blurOverlay?.let { view ->
                        outer.removeView(view)
                    }
                    panelBlurOverlay = null
                    content.alpha = 1f
                    applyContentBlur(content, 0f)
                    setBlurBehind(wm, root, lp, 24f)
                }
            })
            start()
        }
        panelAnimator = anim
    }

    /**
     * 点击箭头：单段连续动画。
     * 开头与毛玻璃箭头完全重合；箭头图标先缓慢淡出，同时面板从箭头尺寸平滑长成完整面板，
     * 中间的图标由模糊过渡到清晰，消除原先「横条阶段→展开阶段」的割裂感。
     */
    private fun animateTapOpen(
        app: Context,
        root: View,
        outer: FrameLayout,
        content: View,
        blurOverlay: ImageView?,
        chevron: ImageView,
        lp: WindowManager.LayoutParams,
        finalWidth: Int,
        finalHeight: Int,
    ) {
        val wm = windowManager ?: return
        val startWidth = dp(app, ARROW_WIDTH_DP)
        val startHeight = dp(app, ARROW_HEIGHT_DP)
        val blurStart = dp(app, 18).toFloat()
        val outerLp = outer.layoutParams as FrameLayout.LayoutParams
        panelAnimator?.cancel()
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 560L
            interpolator = LinearInterpolator()
            addUpdateListener { va ->
                if (panelView !== root) return@addUpdateListener
                val t = va.animatedValue as Float
                // 箭头先缓慢消失（前 50% 时间内淡出并轻微缩小）
                val arrowFade = (1f - t / 0.5f).coerceIn(0f, 1f)
                chevron.alpha = 0.92f * arrowFade
                val chevScale = 0.86f + 0.14f * arrowFade
                chevron.scaleX = chevScale
                chevron.scaleY = chevScale

                // 尺寸从箭头原尺寸连续平滑增长到完整面板
                val g = ((t - 0.08f) / 0.92f).coerceIn(0f, 1f)
                val e = g * g * (3f - 2f * g)
                outerLp.width = (startWidth + (finalWidth - startWidth) * e).toInt()
                outerLp.height = (startHeight + (finalHeight - startHeight) * e).toInt()
                outerLp.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                outer.layoutParams = outerLp

                // 模糊快照 → 清晰内容
                content.alpha = e
                blurOverlay?.alpha = 1f - e
                applyContentBlur(content, blurStart * (1f - e))
                setBlurBehind(wm, root, lp, 24f * e)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (panelView !== root) return
                    outerLp.width = finalWidth
                    outerLp.height = finalHeight
                    outer.layoutParams = outerLp
                    chevron.alpha = 0f
                    outer.removeView(chevron)
                    blurOverlay?.let { outer.removeView(it) }
                    panelChevron = null
                    panelBlurOverlay = null
                    content.alpha = 1f
                    applyContentBlur(content, 0f)
                    setBlurBehind(wm, root, lp, 24f)
                }
            })
            start()
        }
        panelAnimator = anim
    }

    private fun refreshPanel(app: Context) {
        if (!panelOpen || panelClosing) return
        val oldScrollY = panelScrollView?.scrollY ?: 0
        if (editMode) {
            stopJiggle()
            removeDragLayerWindow()
        }
        cancelPanelAnimators()
        removeOverlayView(panelView)
        panelView = null
        panelOuter = null
        panelScrollView = null
        panelContentView = null
        panelParams = null
        panelBlurOverlay = null
        panelChevron = null
        panelIconViews = emptyList()
        panelRowHeightPx = 0
        addPanelWindow(app, animateIn = false, fromSwipe = false)
        if (oldScrollY > 0) {
            panelScrollView?.post {
                panelScrollView?.scrollTo(0, oldScrollY)
            }
        }
    }

    private fun cancelPanelAnimators() {
        panelAnimator?.cancel()
        panelAnimator = null
        panelView?.animate()?.cancel()
    }

    private fun closePanel(app: Context, onClosed: (() -> Unit)? = null) {
        if (panelClosing) return
        if (!panelOpen || panelView == null) {
            onClosed?.invoke()
            return
        }
        closePicker(app, immediate = true)
        if (editMode) exitEditMode(app)
        panelClosing = true
        cancelPanelAnimators()
        val panel = panelView ?: run {
            panelClosing = false
            onClosed?.invoke()
            return
        }
        val outer = panelOuter
        val content = panelContentView
        val panelWidth = dp(app, PANEL_WIDTH_DP)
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
        panelScrollView = null
        panelContentView = null
        panelParams = null
        panelBlurOverlay = null
        panelChevron = null
        panelIconViews = emptyList()
        panelRowHeightPx = 0
        scrimView = null
        panelOpen = false
        panelClosing = false
        panelAnimator = null
        if (editMode) exitEditMode(app)
        if (isEnabled(app) && Settings.canDrawOverlays(app) && pickerView == null) {
            showHandle(app, animateIn = true)
        }
        Log.i(TAG, "快捷操作面板已收回")
        onClosed?.invoke()
    }

    private fun buildPanel(app: Context, entries: List<SidebarEntry>, metrics: PanelMetrics): PanelViews {
        val outer = FrameLayout(app).apply {
            background = edgeGlassBackground(
                app,
                radiusDp = 12f,
                color = Color.argb(176, 24, 28, 36),
                strokeColor = Color.argb(64, 255, 255, 255),
            )
            clipToOutline = true
            clipChildren = true
            elevation = dp(app, 6).toFloat()
        }
        val scroll = ScrollView(app).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setBackgroundColor(Color.TRANSPARENT)
        }
        val column = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val pad = dp(app, PANEL_VERTICAL_PADDING_DP)
            setPadding(0, pad, 0, pad)
        }
        val icons = mutableListOf<Pair<ImageView, SidebarEntry>>()
        entries.forEach { entry ->
            val iconView = buildIconView(app, entry, metrics)
            icons.add(iconView to entry)
            column.addView(iconView)
        }
        val plusRow = buildPlusRow(app, metrics)
        column.addView(
            plusRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                metrics.rowHeight,
            ),
        )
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
                metrics.entryAreaHeight,
                Gravity.TOP,
            ),
        )
        return PanelViews(outer, scroll, column, plusRow, icons)
    }

    private fun buildIconView(app: Context, entry: SidebarEntry, metrics: PanelMetrics): ImageView {
        val pad = (metrics.iconSize * 0.15f).toInt().coerceAtMost(dp(app, 8))
        val iconView = ImageView(app).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(pad, pad, pad, pad)
            background = rounded(app, Color.argb(34, 255, 255, 255), 12f)
            val vGap = ((metrics.rowHeight - metrics.iconSize).coerceAtLeast(0)) / 2
            layoutParams = LinearLayout.LayoutParams(metrics.iconSize, metrics.iconSize).apply {
                topMargin = vGap
                bottomMargin = metrics.rowHeight - metrics.iconSize - vGap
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

        var downRawX = 0f
        var downRawY = 0f
        iconView.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    // 不拦截 down，交给 View 自身处理点击/长按，也不影响 ScrollView 正常滑动
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragActive && dragSourceView === v) {
                        handleDragMove(app, event.rawX, event.rawY)
                        true
                    } else {
                        false
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (dragActive && dragSourceView === v) {
                        val upX = event.rawX
                        val upY = event.rawY
                        // 必须等本次触摸事件派发结束后再重建面板，否则在 ViewGroup 派发过程中移除窗口会导致 TouchTarget 二次回收崩溃
                        main.post {
                            if (dragActive && dragSourceView === v) {
                                handleDragEnd(app, upX, upY, cancelled = false)
                            }
                        }
                        true
                    } else {
                        false
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (dragActive && dragSourceView === v) {
                        val upX = event.rawX
                        val upY = event.rawY
                        main.post {
                            if (dragActive && dragSourceView === v) {
                                handleDragEnd(app, upX, upY, cancelled = true)
                            }
                        }
                        true
                    } else {
                        false
                    }
                }
                else -> dragActive && dragSourceView === v
            }
        }
        iconView.setOnLongClickListener { v ->
            if (v !is ImageView) return@setOnLongClickListener false
            if (!editMode) enterEditMode(app)
            startIconDrag(app, v, entry, downRawX, downRawY)
            true
        }
        iconView.setOnClickListener {
            if (editMode) return@setOnClickListener
            closePanel(app) {
                executeEntry(app, entry)
            }
        }
        return iconView
    }

    private fun buildPlusRow(app: Context, metrics: PanelMetrics): FrameLayout {
        val row = FrameLayout(app).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener {
                if (editMode) exitEditMode(app)
                showPicker(app)
            }
        }
        val plus = TextView(app).apply {
            text = "+"
            textSize = if (metrics.iconSize < dp(app, 46)) 20f else 26f
            gravity = Gravity.CENTER
            setTextColor(Color.argb(235, 255, 255, 255))
            background = glassBackground(app, Color.argb(26, 255, 255, 255), 12f, Color.argb(105, 255, 255, 255))
            contentDescription = "添加快捷图标"
            isClickable = false
        }
        row.addView(
            plus,
            FrameLayout.LayoutParams(metrics.iconSize, metrics.iconSize, Gravity.CENTER),
        )
        return row
    }

    private fun buildChevron(app: Context): ImageView =
        ImageView(app).apply {
            setImageResource(R.drawable.ic_quick_arrow)
            setColorFilter(Color.WHITE)
            alpha = 0.92f
            contentDescription = "展开快捷操作"
        }

    // ---- 长按抖动编辑态：拖动排序 + 垃圾桶删除 ----

    private fun ensureDragLayer(app: Context) {
        if (dragLayerView != null) return
        val wm = windowManager ?: return
        val layer = FrameLayout(app).apply {
            setBackgroundColor(Color.TRANSPARENT)
            clipChildren = false
        }
        val trash = ImageView(app).apply {
            setImageResource(R.drawable.ic_quick_trash)
            setColorFilter(Color.WHITE)
            setPadding(dp(app, 20), dp(app, 20), dp(app, 20), dp(app, 20))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(215, 30, 34, 42))
                setStroke(dp(app, 1), Color.argb(95, 255, 255, 255))
            }
            elevation = dp(app, 10).toFloat()
            alpha = 0.86f
            scaleX = 0.94f
            scaleY = 0.94f
            contentDescription = "拖到此处删除"
        }
        layer.addView(
            trash,
            FrameLayout.LayoutParams(dp(app, TRASH_SIZE_DP), dp(app, TRASH_SIZE_DP), Gravity.CENTER),
        )
        val floating = ImageView(app).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(app, 8), dp(app, 8), dp(app, 8), dp(app, 8))
            background = rounded(app, Color.argb(34, 255, 255, 255), 12f)
            visibility = View.GONE
            elevation = dp(app, 12).toFloat()
        }
        layer.addView(
            floating,
            FrameLayout.LayoutParams(
                dp(app, ICON_SIZE_DP),
                dp(app, ICON_SIZE_DP),
                Gravity.TOP or Gravity.START,
            ),
        )
        val lp = overlayParams(
            ctx = app,
            width = WindowManager.LayoutParams.MATCH_PARENT,
            height = WindowManager.LayoutParams.MATCH_PARENT,
            gravity = Gravity.START or Gravity.TOP,
            touchable = false,
        )
        runCatching {
            addOverlay(wm, layer, lp)
            dragLayerView = layer
            dragTrashView = trash
            dragFloatingView = floating
        }.onFailure {
            Log.w(TAG, "添加快捷操作编辑层失败：${it.javaClass.simpleName}: ${it.message}")
        }
    }

    private fun removeDragLayerWindow() {
        dragActive = false
        dragEntry = null
        dragSourceView = null
        val layer = dragLayerView
        dragLayerView = null
        dragTrashView = null
        dragFloatingView = null
        removeOverlayView(layer)
    }

    private fun enterEditMode(app: Context) {
        if (editMode) return
        editMode = true
        ensureDragLayer(app)
        startJiggle(app)
        Log.i(TAG, "快捷操作进入抖动编辑态")
    }

    private fun exitEditMode(app: Context) {
        if (!editMode && dragLayerView == null) return
        editMode = false
        stopJiggle()
        removeDragLayerWindow()
        Log.i(TAG, "快捷操作退出抖动编辑态")
    }

    private fun startJiggle(app: Context) {
        stopJiggle()
        panelIconViews.forEachIndexed { index, (view, _) ->
            if (dragActive && dragSourceView === view) return@forEachIndexed
            val anim = ObjectAnimator.ofFloat(view, View.ROTATION, -2.2f, 2.2f).apply {
                duration = 150L + (index % 3) * 14L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                startDelay = ((index * 17 + 7) % 90).toLong()
            }
            anim.start()
            jiggleRunners.add(view to anim)
        }
    }

    private fun stopJiggle() {
        stopJiggleInternal()
        panelIconViews.forEach { it.first.rotation = 0f }
    }

    private fun stopJiggleInternal() {
        jiggleRunners.forEach { (view, anim) ->
            runCatching { anim.cancel() }
            view.rotation = 0f
        }
        jiggleRunners.clear()
    }

    private fun pauseJiggleFor(view: View) {
        val iter = jiggleRunners.iterator()
        while (iter.hasNext()) {
            val pair = iter.next()
            if (pair.first === view) {
                runCatching { pair.second.cancel() }
                view.rotation = 0f
                iter.remove()
            }
        }
    }

    private fun startIconDrag(app: Context, source: ImageView, entry: SidebarEntry, downRawX: Float, downRawY: Float) {
        ensureDragLayer(app)
        pauseJiggleFor(source)
        dragActive = true
        dragEntry = entry
        dragSourceView = source
        // 长按进入拖动后禁止 ScrollView 拦截后续移动事件，否则父容器会向图标发送 ACTION_CANCEL 中断拖动
        source.parent?.requestDisallowInterceptTouchEvent(true)
        source.alpha = 0.22f
        source.rotation = 0f
        val floating = dragFloatingView ?: return
        val iconW = source.width.takeIf { it > 0 } ?: dp(app, ICON_SIZE_DP)
        floating.layoutParams = FrameLayout.LayoutParams(iconW, iconW, Gravity.TOP or Gravity.START)
        floating.setPadding(source.paddingLeft, source.paddingTop, source.paddingRight, source.paddingBottom)
        floating.setImageDrawable(source.drawable)
        floating.colorFilter = source.colorFilter
        floating.alpha = 1f
        floating.visibility = View.VISIBLE
        floating.scaleX = 1.10f
        floating.scaleY = 1.10f
        handleDragMove(app, downRawX, downRawY)
        Log.i(TAG, "快捷操作开始拖动图标：${entry.encode()}")
    }

    private fun isOverTrash(app: Context, rawX: Float, rawY: Float): Boolean {
        val dm = app.resources.displayMetrics
        val cx = dm.widthPixels / 2f
        val cy = dm.heightPixels / 2f
        return hypot((rawX - cx).toDouble(), (rawY - cy).toDouble()) <= dp(app, TRASH_HOT_RADIUS_DP)
    }

    private fun handleDragMove(app: Context, rawX: Float, rawY: Float) {
        val layer = dragLayerView ?: return
        val loc = IntArray(2)
        layer.getLocationOnScreen(loc)
        val floatingSize = dragFloatingView?.width?.takeIf { it > 0 } ?: dp(app, ICON_SIZE_DP)
        val half = floatingSize / 2f
        dragFloatingView?.let { floating ->
            floating.visibility = View.VISIBLE
            floating.x = rawX - loc[0] - half
            floating.y = rawY - loc[1] - half
        }
        val overTrash = isOverTrash(app, rawX, rawY)
        dragTrashView?.let { trash ->
            val s = if (overTrash) 1.18f else 0.94f
            trash.scaleX = s
            trash.scaleY = s
            trash.alpha = if (overTrash) 1f else 0.86f
        }
        dragFloatingView?.alpha = if (overTrash) 0.55f else 1f

        val scroll = panelScrollView
        if (scroll != null && scroll.height > 0) {
            val scrollLoc = IntArray(2)
            scroll.getLocationOnScreen(scrollLoc)
            val localY = rawY - scrollLoc[1]
            val edge = dp(app, 30).toFloat()
            val step = dp(app, 12)
            when {
                localY < edge -> scroll.scrollBy(0, -step)
                localY > scroll.height - edge -> scroll.scrollBy(0, step)
            }
        }
    }

    private fun handleDragEnd(app: Context, rawX: Float, rawY: Float, cancelled: Boolean) {
        if (!dragActive) return
        val entry = dragEntry
        val source = dragSourceView
        val overTrash = !cancelled && isOverTrash(app, rawX, rawY)
        dragActive = false
        dragEntry = null
        dragSourceView = null
        dragFloatingView?.visibility = View.GONE
        dragTrashView?.let {
            it.scaleX = 0.94f
            it.scaleY = 0.94f
            it.alpha = 0.86f
        }
        source?.alpha = 1f
        source?.rotation = 0f
        if (entry != null) {
            if (overTrash) {
                removeEntry(app, entry)
                Toast.makeText(app, "已删除", Toast.LENGTH_SHORT).show()
                Log.i(TAG, "快捷操作拖动删除图标：${entry.encode()}")
            } else if (!cancelled) {
                reorderEntry(app, entry, rawY)
            }
            if (isEnabled(app)) refreshPanel(app)
        }
    }

    private fun reorderEntry(app: Context, entry: SidebarEntry, rawY: Float) {
        val entries = readEntries(app).toMutableList()
        val oldIndex = entries.indexOfFirst { it.encode() == entry.encode() }
        if (oldIndex < 0) return
        val scroll = panelScrollView ?: return
        val loc = IntArray(2)
        scroll.getLocationOnScreen(loc)
        val rowHeight = panelRowHeightPx.takeIf { it > 0 } ?: dp(app, ROW_HEIGHT_DP)
        val localY = rawY - loc[1] + scroll.scrollY - dp(app, PANEL_VERTICAL_PADDING_DP)
        val target = (localY / rowHeight.toFloat()).toInt().coerceIn(0, entries.size - 1)
        if (target == oldIndex) return
        val item = entries.removeAt(oldIndex)
        val insert = if (target > oldIndex) target.coerceAtMost(entries.size) else target.coerceIn(0, entries.size)
        entries.add(insert, item)
        saveEntries(app, entries)
        Log.i(TAG, "快捷操作拖动排序：$oldIndex -> $insert")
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
            addOverlay(wm, root, lp)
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

    /** 生成仅含面板内容（不含背景）的低清模糊快照，用于所有版本实现「模糊→清晰」渐变。 */
    private fun buildBlurOverlay(app: Context, outer: View, width: Int, height: Int): ImageView? {
        val blurred = runCatching { createBlurredSnapshot(outer, width, height) }.getOrNull() ?: return null
        return ImageView(app).apply {
            setImageBitmap(blurred)
            scaleType = ImageView.ScaleType.FIT_XY
            isClickable = false
            isFocusable = false
        }
    }

    private fun createBlurredSnapshot(view: View, width: Int, height: Int): Bitmap? {
        if (width <= 0 || height <= 0) return null
        val full = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(full)
        val bg = view.background
        // 只截内容，不重复叠加面板背景
        view.background = null
        runCatching { view.draw(canvas) }.onFailure { view.background = bg; full.recycle(); throw it }
        view.background = bg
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
