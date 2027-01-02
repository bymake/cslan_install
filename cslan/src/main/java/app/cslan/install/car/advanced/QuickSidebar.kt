package app.cslan.install.car.advanced

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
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
 * - 收起时只在屏幕左侧边缘显示一个毛玻璃小箭头；左侧任意位置向右滑动可唤出。
 * - 展开后只显示图标：默认仅「多任务」，可长按删除；底部固定一个空图标加号，点击选择应用/多任务新增。
 * - 点击面板外的空白区域自动收回并重新显示左侧小箭头。
 * - 列表持久化到 AdvancedPrefs 同一份 SharedPreferences 中。
 */
object QuickSidebar {
    private const val TAG = "CarTools"
    private const val PREFS_FILE = "advanced_panel"
    private const val KEY_ITEMS = "quick_sidebar_items"
    private const val ACTION_RECENTS = "recents"
    private const val APP_LIMIT = 80

    private val main = Handler(Looper.getMainLooper())

    private var appContext: Context? = null
    private var windowManager: WindowManager? = null
    private var handleView: View? = null
    private var panelView: View? = null
    private var scrimView: View? = null
    private var pickerView: View? = null
    private var panelOpen = false
    private var generation = 0
    private var appsLoading = false
    private var appShortcuts: List<AppShortcut> = emptyList()

    private data class AppShortcut(
        val packageName: String,
        val className: String,
        val label: String,
        val icon: Drawable,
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
        if (appContext === app && (handleView != null || panelView != null)) return

        teardown()
        appContext = app
        windowManager = app.getSystemService(WindowManager::class.java)
        runCatching {
            if (!WheelKeyAccessibilityService.isEnabled(app)) {
                WheelKeyAccessibilityService.ensureEnabled(app)
            }
        }
        showHandle(app)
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

    fun isShowing(): Boolean = handleView != null || panelView != null || pickerView != null

    private fun isEnabled(app: Context): Boolean =
        AppModeStore.saved(app) == AppMode.CAR && AdvancedPrefs.quickActionsEnabled(app)

    private fun teardown() {
        generation++
        appsLoading = false
        appShortcuts = emptyList()
        panelOpen = false
        removeOverlayView(pickerView)
        removeOverlayView(panelView)
        removeOverlayView(scrimView)
        removeOverlayView(handleView)
        pickerView = null
        panelView = null
        scrimView = null
        handleView = null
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
    ): WindowManager.LayoutParams {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            width,
            height,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            this.gravity = gravity
            x = 0
            y = 0
        }
        if (blurRadiusDp > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            runCatching { params.blurBehindRadius = dp(ctx, blurRadiusDp) }
        }
        return params
    }

    // ---- 收起态：左侧整条边缘热区 + 居中毛玻璃小箭头 ----

    private fun showHandle(app: Context) {
        val wm = windowManager ?: return
        if (!isEnabled(app) || !Settings.canDrawOverlays(app)) return
        val arrow = TextView(app).apply {
            text = "›"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = glassBackground(app, Color.argb(132, 28, 32, 40), 9f, Color.argb(90, 255, 255, 255))
            elevation = dp(app, 3).toFloat()
            alpha = 0.88f
            contentDescription = "展开快捷操作"
        }
        val strip = FrameLayout(app).apply {
            setBackgroundColor(Color.TRANSPARENT)
            clipChildren = false
            addView(
                arrow,
                FrameLayout.LayoutParams(dp(app, 18), dp(app, 46), Gravity.START or Gravity.CENTER_VERTICAL),
            )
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
                    arrow.alpha = 1f
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(event.rawX - downRawX) > touchSlop || abs(event.rawY - downRawY) > touchSlop) {
                        moved = true
                    }
                    if (!opened && event.rawX - downRawX > swipeThreshold) {
                        opened = true
                        main.post { showPanel(app) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    arrow.alpha = 0.88f
                    if (!opened && !moved) {
                        val arrowCenterY = strip.height / 2f
                        if (abs(event.y - arrowCenterY) <= dp(app, 32) && event.x <= dp(app, 22)) {
                            main.post { showPanel(app) }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    arrow.alpha = 0.88f
                    true
                }
                else -> false
            }
        }
        val lp = overlayParams(
            ctx = app,
            width = dp(app, 18),
            height = WindowManager.LayoutParams.MATCH_PARENT,
            gravity = Gravity.START or Gravity.TOP,
        )
        runCatching {
            wm.addView(strip, lp)
            handleView = strip
            Log.i(TAG, "快捷操作悬浮箭头已显示")
        }.onFailure {
            Log.w(TAG, "添加快捷操作悬浮箭头失败：${it.javaClass.simpleName}: ${it.message}")
        }
    }

    // ---- 展开态：空白遮罩 + 图标面板 ----

    private fun showPanel(app: Context) {
        val wm = windowManager ?: return
        if (panelOpen || pickerView != null || !isEnabled(app) || !Settings.canDrawOverlays(app)) return
        removeOverlayView(handleView)
        handleView = null

        val scrim = FrameLayout(app).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN && panelOpen) {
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
                showHandle(app)
                return
            }
        scrimView = scrim
        panelOpen = true
        addPanelWindow(app)
        Log.i(TAG, "快捷操作面板已展开")
    }

    private fun addPanelWindow(app: Context) {
        val wm = windowManager ?: return
        val entryCount = readEntries(app).size
        val screenHeight = app.resources.displayMetrics.heightPixels
        val maxHeight = (screenHeight * 0.78f).toInt().coerceAtLeast(dp(app, 72))
        val desired = dp(app, 16) + (entryCount + 1) * dp(app, 56)
        val panelHeight = desired.coerceAtMost(maxHeight)
        val panel = buildPanel(app)
        val lp = overlayParams(
            ctx = app,
            width = dp(app, 68),
            height = panelHeight,
            gravity = Gravity.START or Gravity.CENTER_VERTICAL,
            blurRadiusDp = 24,
        )
        runCatching {
            wm.addView(panel, lp)
            panelView = panel
        }.onFailure {
            Log.w(TAG, "添加快捷操作面板失败：${it.javaClass.simpleName}: ${it.message}")
            if (panelOpen && panelView == null) closePanel(app)
        }
    }

    private fun refreshPanel(app: Context) {
        if (!panelOpen) return
        removeOverlayView(panelView)
        panelView = null
        addPanelWindow(app)
    }

    private fun closePanel(app: Context) {
        if (!panelOpen && panelView == null && scrimView == null && pickerView == null) {
            if (handleView == null && isEnabled(app) && Settings.canDrawOverlays(app)) showHandle(app)
            return
        }
        closePicker(app)
        removeOverlayView(panelView)
        removeOverlayView(scrimView)
        panelView = null
        scrimView = null
        panelOpen = false
        if (isEnabled(app) && Settings.canDrawOverlays(app)) showHandle(app)
        Log.i(TAG, "快捷操作面板已收回")
    }

    private fun buildPanel(app: Context): View {
        val scroll = ScrollView(app).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            background = glassBackground(app, Color.argb(178, 24, 28, 36), 18f, Color.argb(64, 255, 255, 255))
            clipToOutline = true
            elevation = dp(app, 6).toFloat()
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

        readEntries(app).forEach { entry ->
            val icon = buildIconView(app, entry)
            column.addView(icon)
        }
        column.addView(
            plusIconView(app).apply {
                setOnClickListener { showPicker(app) }
            },
        )
        return scroll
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
            iconView.setImageDrawable(
                shortcut?.icon ?: app.packageManager.defaultActivityIcon,
            )
        }
        iconView.setOnClickListener {
            closePanel(app)
            main.postDelayed({ executeEntry(app, entry) }, 60)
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
        val listColumn = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
        }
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

        root.addView(
            card,
            FrameLayout.LayoutParams(cardWidth, cardHeight, Gravity.CENTER),
        )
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

    private fun closePicker(app: Context) {
        if (pickerView != null) {
            removeOverlayView(pickerView)
            pickerView = null
            Log.i(TAG, "快捷操作新增图标选择器已关闭")
        }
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
            val icon = runCatching { info.loadIcon(pm) }.getOrNull()
                ?: pm.defaultActivityIcon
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
                if (panelOpen) refreshPanel(app)
                if (pickerView != null) {
                    removeOverlayView(pickerView)
                    pickerView = null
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
            Log.w(
                TAG,
                "快捷操作启动应用失败 $pkg/$cls：${it.javaClass.simpleName}: ${it.message}",
            )
            Toast.makeText(app, "无法启动该应用", Toast.LENGTH_SHORT).show()
        }
    }

    private fun performGlobal(app: Context, action: Int) {
        val ok = WheelKeyAccessibilityService.globalAction(action)
        if (!ok) {
            Toast.makeText(app, "请先开启接管支持（无障碍按键通道）", Toast.LENGTH_SHORT).show()
        }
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
    ): GradientDrawable =
        rounded(ctx, color, radiusDp, strokeColor, 1f)
}
