package app.cslan.install.car.advanced

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import app.cslan.install.common.mode.AppMode
import app.cslan.install.common.mode.AppModeStore
import kotlin.math.abs

/**
 * 车机高级页「04 系统 - 快捷操作」：
 * 在屏幕左侧显示一个可点击/右滑的悬浮把手，展开后提供返回、主页、多任务、音量、媒体控制、
 * 常用系统设置入口和已安装应用快捷图标。
 *
 * 实现参考 `ce.apk`（com.hzsoft.sidebar 侧边栏）的交互方式，但使用本应用自己的
 * WindowManager 悬浮窗重新实现，不依赖原老旧 StandOutWindow 服务和旧版 Support 库。
 * 仅车机模式且开关开启、已授予悬浮窗权限时显示。
 */
object QuickSidebar {
    private const val TAG = "CarTools"
    private const val APP_LIMIT = 40

    private val main = Handler(Looper.getMainLooper())

    private var appContext: Context? = null
    private var windowManager: WindowManager? = null
    private var handleView: View? = null
    private var panelView: View? = null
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

    private enum class QuickAction(val label: String) {
        BACK("返回"),
        HOME("主页"),
        RECENTS("多任务"),
        VOLUME_UP("音量+"),
        VOLUME_DOWN("音量-"),
        MEDIA_PLAY_PAUSE("播放/暂停"),
        MEDIA_PREVIOUS("上一曲"),
        MEDIA_NEXT("下一曲"),
        WIFI("WiFi"),
        BLUETOOTH("蓝牙"),
        LOCATION("定位"),
        DISPLAY("显示"),
        SETTINGS("设置"),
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

    fun isShowing(): Boolean = handleView != null || panelView != null

    private fun isEnabled(app: Context): Boolean =
        AppModeStore.saved(app) == AppMode.CAR && AdvancedPrefs.quickActionsEnabled(app)

    private fun teardown() {
        generation++
        appsLoading = false
        appShortcuts = emptyList()
        panelOpen = false
        removeOverlayView(panelView)
        removeOverlayView(handleView)
        panelView = null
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
        width: Int,
        height: Int,
        gravity: Int,
    ): WindowManager.LayoutParams {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        return WindowManager.LayoutParams(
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
    }

    private fun showHandle(app: Context) {
        val wm = windowManager ?: return
        if (!isEnabled(app) || !Settings.canDrawOverlays(app)) return
        val handle = TextView(app).apply {
            text = "⋮"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = rounded(Color.argb(165, 0, 0, 0), 10f)
            alpha = 0.72f
            elevation = dp(app, 4).toFloat()
            contentDescription = "快捷操作"
        }
        val touchSlop = dp(app, 8).toFloat()
        val openDelta = dp(app, 12).toFloat()
        var downRawX = 0f
        var downRawY = 0f
        var moved = false
        handle.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    moved = false
                    view.alpha = 1f
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(event.rawX - downRawX) > touchSlop || abs(event.rawY - downRawY) > touchSlop) {
                        moved = true
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    view.alpha = 0.72f
                    if (!moved || event.rawX - downRawX > openDelta) {
                        view.performClick()
                        showPanel(app)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.alpha = 0.72f
                    true
                }
                else -> false
            }
        }
        val lp = overlayParams(
            width = dp(app, 20),
            height = dp(app, 160),
            gravity = Gravity.START or Gravity.CENTER_VERTICAL,
        )
        runCatching {
            wm.addView(handle, lp)
            handleView = handle
            Log.i(TAG, "快捷操作悬浮把手已显示")
        }.onFailure {
            Log.w(TAG, "添加快捷操作悬浮把手失败：${it.javaClass.simpleName}: ${it.message}")
        }
    }

    private fun showPanel(app: Context) {
        val wm = windowManager ?: return
        if (panelOpen || !isEnabled(app) || !Settings.canDrawOverlays(app)) return
        removeOverlayView(handleView)
        handleView = null
        val panel = buildPanel(app)
        val screenHeight = app.resources.displayMetrics.heightPixels
        val panelHeight = (screenHeight * 0.78f).toInt().coerceAtLeast(dp(app, 260))
        val lp = overlayParams(
            width = dp(app, 72),
            height = panelHeight,
            gravity = Gravity.START or Gravity.CENTER_VERTICAL,
        )
        runCatching {
            wm.addView(panel, lp)
            panelView = panel
            panelOpen = true
            Log.i(TAG, "快捷操作面板已展开")
        }.onFailure {
            Log.w(TAG, "添加快捷操作面板失败：${it.javaClass.simpleName}: ${it.message}")
            showHandle(app)
        }
    }

    private fun closePanel(app: Context) {
        removeOverlayView(panelView)
        panelView = null
        panelOpen = false
        if (isEnabled(app) && Settings.canDrawOverlays(app)) showHandle(app)
    }

    private fun buildPanel(app: Context): View {
        val scroll = ScrollView(app).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            background = rounded(Color.argb(238, 24, 25, 28), 12f)
            elevation = dp(app, 6).toFloat()
        }
        val column = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(app, 5), dp(app, 8), dp(app, 5), dp(app, 8))
        }
        scroll.addView(
            column,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        column.addView(
            TextView(app).apply {
                text = "收起"
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                background = rounded(Color.rgb(70, 74, 84), 8f)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(app, 30),
                ).apply { bottomMargin = dp(app, 6) }
                setOnClickListener {
                    closePanel(app)
                    Log.i(TAG, "快捷操作面板已收起")
                }
            },
        )
        column.addView(
            TextView(app).apply {
                text = "快捷操作"
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(Color.argb(220, 255, 255, 255))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(app, 6) }
            },
        )

        QuickAction.entries.forEach { action ->
            column.addView(
                TextView(app).apply {
                    text = action.label
                    textSize = 10.5f
                    gravity = Gravity.CENTER
                    maxLines = 2
                    setTextColor(Color.WHITE)
                    background = rounded(Color.rgb(48, 51, 58), 8f)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(app, 44),
                    ).apply { bottomMargin = dp(app, 4) }
                    setOnClickListener {
                        closePanel(app)
                        main.postDelayed({ executeAction(app, action) }, 60)
                    }
                },
            )
        }

        if (appShortcuts.isNotEmpty()) {
            column.addView(
                View(app).apply {
                    background = GradientDrawable().apply {
                        setColor(Color.argb(60, 255, 255, 255))
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(app, 1),
                    ).apply {
                        topMargin = dp(app, 4)
                        bottomMargin = dp(app, 6)
                    }
                },
            )
            column.addView(
                TextView(app).apply {
                    text = "应用"
                    textSize = 10f
                    gravity = Gravity.CENTER
                    setTextColor(Color.argb(200, 255, 255, 255))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = dp(app, 4) }
                },
            )
            appShortcuts.forEach { shortcut ->
                column.addView(
                    ImageView(app).apply {
                        setImageDrawable(shortcut.icon)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setPadding(dp(app, 8), dp(app, 8), dp(app, 8), dp(app, 8))
                        contentDescription = shortcut.label
                        background = rounded(Color.argb(28, 255, 255, 255), 10f)
                        layoutParams = LinearLayout.LayoutParams(dp(app, 52), dp(app, 52)).apply {
                            bottomMargin = dp(app, 6)
                        }
                        setOnClickListener {
                            closePanel(app)
                            main.postDelayed({ launchApp(app, shortcut) }, 60)
                        }
                    },
                )
            }
        }
        return scroll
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
                if (panelOpen) {
                    removeOverlayView(panelView)
                    panelView = null
                    panelOpen = false
                    showPanel(app)
                }
            }
        }, "quick-sidebar-apps").apply { isDaemon = true }.start()
    }

    private fun executeAction(app: Context, action: QuickAction) {
        when (action) {
            QuickAction.BACK -> performGlobal(app, AccessibilityService.GLOBAL_ACTION_BACK)
            QuickAction.HOME -> performGlobal(app, AccessibilityService.GLOBAL_ACTION_HOME)
            QuickAction.RECENTS -> performGlobal(app, AccessibilityService.GLOBAL_ACTION_RECENTS)
            QuickAction.VOLUME_UP -> adjustVolume(app, AudioManager.ADJUST_RAISE)
            QuickAction.VOLUME_DOWN -> adjustVolume(app, AudioManager.ADJUST_LOWER)
            QuickAction.MEDIA_PLAY_PAUSE -> dispatchMediaKey(app, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            QuickAction.MEDIA_PREVIOUS -> dispatchMediaKey(app, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            QuickAction.MEDIA_NEXT -> dispatchMediaKey(app, KeyEvent.KEYCODE_MEDIA_NEXT)
            QuickAction.WIFI -> openSystemPage(app, Settings.ACTION_WIFI_SETTINGS)
            QuickAction.BLUETOOTH -> openSystemPage(app, Settings.ACTION_BLUETOOTH_SETTINGS)
            QuickAction.LOCATION -> openSystemPage(app, Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            QuickAction.DISPLAY -> openSystemPage(app, Settings.ACTION_DISPLAY_SETTINGS)
            QuickAction.SETTINGS -> openSystemPage(app, Settings.ACTION_SETTINGS)
        }
    }

    private fun performGlobal(app: Context, action: Int) {
        val ok = WheelKeyAccessibilityService.globalAction(action)
        if (!ok) {
            Toast.makeText(app, "请先开启接管支持（无障碍按键通道）", Toast.LENGTH_SHORT).show()
        }
    }

    private fun adjustVolume(app: Context, direction: Int) {
        val audio = app.getSystemService(AudioManager::class.java) ?: return
        runCatching {
            audio.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                direction,
                AudioManager.FLAG_SHOW_UI,
            )
        }.onFailure { Log.w(TAG, "快捷操作调节音量失败：${it.javaClass.simpleName}: ${it.message}") }
    }

    private fun dispatchMediaKey(app: Context, keyCode: Int) {
        val audio = app.getSystemService(AudioManager::class.java) ?: return
        runCatching {
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            main.postDelayed({
                runCatching {
                    audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
                }
            }, 30)
        }.onFailure { Log.w(TAG, "快捷操作发送媒体键失败：${it.javaClass.simpleName}: ${it.message}") }
    }

    private fun openSystemPage(app: Context, action: String) {
        runCatching {
            app.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            Log.w(TAG, "快捷操作打开系统页失败 action=$action：${it.javaClass.simpleName}: ${it.message}")
            Toast.makeText(app, "无法打开系统设置", Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchApp(app: Context, shortcut: AppShortcut) {
        runCatching {
            val intent = Intent().setClassName(shortcut.packageName, shortcut.className).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            }
            app.startActivity(intent)
        }.onFailure {
            Log.w(
                TAG,
                "快捷操作启动应用失败 ${shortcut.packageName}/${shortcut.className}：${it.javaClass.simpleName}: ${it.message}",
            )
            Toast.makeText(app, "无法启动 ${shortcut.label}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun dp(ctx: Context, value: Int): Int =
        (value * ctx.resources.displayMetrics.density + 0.5f).toInt()

    private fun rounded(color: Int, radiusDp: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(color)
            cornerRadius = radiusDp * 3f
        }
}
