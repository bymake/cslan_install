package app.cslan.install.car.advanced
import app.cslan.install.car.AdvancedGate

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import app.cslan.install.common.mode.AppMode
import app.cslan.install.common.mode.AppModeStore

/**
 * 方向盘媒体键的无障碍按键抓取通道。
 *
 * 车机（Visteon / 腾讯车联）把方向盘上的上/下一曲按键只派给它自己的应用，
 * 第三方播放器拿不到 KeyEvent；车机广播 com.ts.cockpit.carplay.action.media
 * 只在 CarPlay 场景发送，普通蓝牙/本地音乐下不发。本服务通过
 * AccessibilityService 的按键过滤能力在系统层拦截按键，再派发给当前播放器。
 *
 * 约束：
 *   - 只读按键、只派发媒体控制命令，不注入系统输入、不改车机配置；
 *   - 需要用户在「设置 → 无障碍」里手动开启一次（无 root 无法自动授予）。
 */
class WheelKeyAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        // 任一异常都会导致系统判定绑定失败并关闭无障碍开关，因此整段捕获。
        runCatching {
            // flags 清除触摸探索(4)，置按键过滤(0x20)与无障碍按钮(0x40)；
            // eventTypes 置窗口状态(0x20)、窗口变化(0x400000)、窗口内容变化(0x800)
            val info = serviceInfo ?: AccessibilityServiceInfo()
            info.flags = (info.flags and 4.inv()) or 0x20 or 0x40
            info.eventTypes = info.eventTypes or 0x20 or 0x400000 or 0x800
            info.notificationTimeout = 50
            serviceInfo = info
        }.onFailure { Log.w(TAG, "设置 serviceInfo 失败：${it.javaClass.simpleName}: ${it.message}") }
        Log.i(TAG, "无障碍按键通道已连接，等待方向盘按键")
        instance = this
        runCatching { AdvancedPrefs.saveSyncStatus(this, "方向盘按键通道就绪（无障碍）") }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString()
        val type = event.eventType
        // TYPE_WINDOW_STATE_CHANGED → 记录顶层窗口与播放器并同步可见窗口；
        // TYPE_WINDOWS_CHANGED → 同步可见窗口。
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            VisiblePackages.noteTop(pkg)
            VisiblePackages.notePlayer(pkg)
            syncVisibleWindows()
        } else if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            syncVisibleWindows()
        }
        /** 前台包名变化日志。 */
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && !pkg.isNullOrEmpty() && pkg != lastTopPackage) {
            Log.i(TAG, "前台窗口变为 $pkg")
            lastTopPackage = pkg
        }
    }

    /**
     * 遍历 AccessibilityService.windows，收集 displayId==0 的窗口包名并更新可见集合；
     * 优先记录系统标记为 active 的应用窗口包名，取不到时保留上一次的顶层包名。
     */
    private fun syncVisibleWindows() {
        val wins = windows.orEmpty()
        fun displayOk(w: android.view.accessibility.AccessibilityWindowInfo): Boolean =
            if (android.os.Build.VERSION.SDK_INT >= 30) w.displayId == 0 else true
        val packages = wins.mapNotNull { w ->
            if (!displayOk(w)) null else runCatching { w.root?.packageName?.toString() }.getOrNull()
        }
        VisiblePackages.update(packages)
        val active = wins.firstOrNull { w ->
            displayOk(w) &&
                w.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION &&
                w.isActive
        }?.let { w -> runCatching { w.root?.packageName?.toString() }.getOrNull() }
        if (!active.isNullOrBlank()) {
            VisiblePackages.noteTop(active)
            VisiblePackages.notePlayer(active)
        }
        // active 取不到时保留上一次的 top，避免被 systemui 状态栏窗口覆盖
    }

    /** 已由本服务消费的 DOWN 键码，对应的 UP 也一起消费，避免留下孤立抬起事件。 */
    private val consumedDownKeys = mutableSetOf<Int>()

    private fun consumeConsumedUp(code: Int): Boolean = synchronized(consumedDownKeys) {
        consumedDownKeys.remove(code)
    }

    override fun onInterrupt() = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean = try {
        handleKey(event)
    } catch (t: Throwable) {
        Log.w(TAG, "按键处理异常：${t.javaClass.simpleName}: ${t.message}")
        false
    }

    private fun handleKey(event: KeyEvent): Boolean {
        if (AppModeStore.saved(this) != AppMode.CAR) return false
        if (AdvancedGate.expireIfNeeded(this)) return false
        if (!AdvancedPrefs.takeoverSupportEnabled(this)) return false
        val code = event.keyCode
        // 记录所有按键事件，便于排查键值
        Log.i(TAG, "按键事件 code=$code action=${event.action} repeat=${event.repeatCount} " +
            "name=${KeyEvent.keyCodeToString(code)}")

        // 方向盘微信键 188：仅当「微信键映射」开启且已选应用时接管，否则放行给原车逻辑。
        if (code == KEY_WECHAT_188) {
            if (!WheelCustomApp.isWeChatMappingActive(this)) return false
            if (event.action == KeyEvent.ACTION_UP) {
                WheelCustomApp.triggerWeChatMapping(this, "a11y-key188")?.let { msg ->
                    Log.i(TAG, msg)
                    AdvancedPrefs.saveSyncStatus(this, msg)
                }
            }
            return true
        }

        // 方向盘自定义键 189（KEYCODE_VIDEO_APP_2）：ACTION_UP 时打开映射应用，按下与抬起都消费。
        if (code == KEY_CUSTOM_189) {
            if (event.action == KeyEvent.ACTION_UP) {
                val msg = WheelCustomApp.triggerCustomKey(this, "a11y-key189")
                Log.i(TAG, msg)
                AdvancedPrefs.saveSyncStatus(this, msg)
            }
            return true
        }

        // 长按 repeat 不重复派发：只跟随已消费的 DOWN 保持消费，否则放行
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount > 0) {
            return synchronized(consumedDownKeys) { code in consumedDownKeys }
        }

        if (event.action != KeyEvent.ACTION_DOWN) {
            // 本服务消费过 DOWN 的媒体键，抬起成对消费
            if (consumeConsumedUp(code)) {
                Log.i(TAG, "媒体键抬起成对消费 code=$code")
                return true
            }
            // HiCar 开着时，先让 OpenHC 处理抬起（它的按下是转给 HiCar 手机的那次）；没转过就照旧不消费
            if (HiCarBridge.isEnabled(this) && HiCarBridge.isMediaKeyCode(code) &&
                HiCarBridge.onKeyEvent(event)
            ) {
                Log.i(TAG, "HiCar 接管方向盘媒体键抬起 code=$code")
                return true
            }
            return false
        }

        // 同键码的新按下，清掉可能丢失抬起留下的旧标记
        synchronized(consumedDownKeys) { consumedDownKeys.remove(code) }

        // 优先级 1：HiCar 开着时，车机媒体键先交给内置 OpenHC 转给 HiCar 手机
        if (HiCarBridge.isEnabled(this) && HiCarBridge.isMediaKeyCode(code) && HiCarBridge.onKeyEvent(event)) {
            Log.i(TAG, "HiCar 接管方向盘媒体键 code=$code")
            AdvancedPrefs.saveSyncStatus(this, "HiCar 方向盘媒体键 code=$code")
            return true
        }

        if (!AdvancedPrefs.mediaTakeover(this)) return false

        val direction = when (code) {
            KeyEvent.KEYCODE_MEDIA_NEXT -> DIRECTION_NEXT
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> DIRECTION_PREVIOUS
            // 部分车机把上/下一曲映射成快进快退
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> DIRECTION_NEXT
            KeyEvent.KEYCODE_MEDIA_REWIND -> DIRECTION_PREVIOUS
            else -> return false
        }

        // 优先级 2：第三方白名单（会根据当前活动 MediaSession 判断本地播放归属）；
        // 未命中则原样放行原车，不误伤 CarPlay/原厂播放器。
        val result = MediaKeyDispatcher.handleWheel(this, direction)
        if (!result.handled) {
            Log.i(TAG, "方向盘媒体键 code=$code 未命中第三方，放行原车（${result.channel}）")
            return false
        }
        synchronized(consumedDownKeys) { consumedDownKeys.add(code) }
        Log.i(TAG, "无障碍拦到方向盘媒体键 code=$code -> $direction channel=${result.channel}")
        AdvancedPrefs.saveSyncStatus(this, "方向盘媒体键 $direction · ${result.channel}")
        return true
    }

    override fun onDestroy() {
        Log.i(TAG, "无障碍按键通道已断开")
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "CarTools"
        private const val KEY_WECHAT_188 = 188
        private const val KEY_CUSTOM_189 = 189
        private const val DIRECTION_NEXT = "next"
        private const val DIRECTION_PREVIOUS = "previous"

        /** 汽水音乐（com.luna.music）为竖屏信息流应用，切歌通过上/下滑完成。 */
        const val PKG_LUNA = "com.luna.music"

        @Volatile
        private var instance: WheelKeyAccessibilityService? = null

        @Volatile
        var lastTopPackage: String = ""
            private set

        /** 开关重开 / 派发前强制刷新一次"当前可见窗口 + 前台包名"（无障碍没绑定时静默跳过）。 */
        fun requestResync(): Boolean {
            val service = instance ?: return false
            return runCatching { service.syncVisibleWindows(); true }.getOrDefault(false)
        }

        /**
         * 竖滑切歌：midX = 宽 * 0.5，top = 高 * 0.28，bottom = 高 * 0.72，时长 280ms；
         * next=true 从下往上滑，false 反向。
         */
        fun swipeVertical(next: Boolean): Boolean {
            val service = instance ?: return false
            val m = service.resources.displayMetrics
            val midX = m.widthPixels * 0.5f
            val top = m.heightPixels * 0.28f
            val bottom = m.heightPixels * 0.72f
            val path = android.graphics.Path()
            if (next) {
                path.moveTo(midX, bottom)
                path.lineTo(midX, top)
            } else {
                path.moveTo(midX, top)
                path.lineTo(midX, bottom)
            }
            val stroke = android.accessibilityservice.GestureDescription.StrokeDescription(path, 0L, 280L)
            val gesture = android.accessibilityservice.GestureDescription.Builder()
                .addStroke(stroke)
                .build()
            return service.dispatchGesture(gesture, null, null)
        }

        /** 按键通道是否真正已连接：只有绑定成功后才能在 onKeyEvent 收到按键。 */
        fun isEnabled(ctx: Context): Boolean = instance != null

        /** 供「快捷操作」悬浮栏执行返回/主页/多任务；无障碍未连接时返回 false。 */
        fun globalAction(action: Int): Boolean {
            val service = instance ?: return false
            return runCatching { service.performGlobalAction(action) }.getOrDefault(false)
        }

        /**
         * 尝试把本应用无障碍服务写入系统启用列表（需要 WRITE_SECURE_SETTINGS）。
         * 平台签名安装后该权限自动授予，这里用于车机启动 / 安装后自动补齐按键通道。
         */
        fun ensureEnabled(ctx: Context): Boolean {
            if (isEnabled(ctx)) return true
            val app = ctx.applicationContext
            val comp = ComponentName(app, WheelKeyAccessibilityService::class.java)
            val flat = comp.flattenToString()
            val short = comp.flattenToShortString()
            // 服务清单默认 enabled=true，避免系统无障碍管理器缓存“组件已禁用”而不绑定；这里再兜底确保组件已启用
            runCatching {
                val pm = app.packageManager
                if (pm.getComponentEnabledSetting(comp) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                    pm.setComponentEnabledSetting(
                        comp,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                }
            }
            val cur = runCatching {
                Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            }.getOrNull().orEmpty()
            if (cur.split(':').any { it == flat || it == short }) return true
            return writeEnabledServices(app, flat)
        }

        private fun writeEnabledServices(app: Context, flat: String): Boolean {
            val resolver = app.contentResolver
            val comp = ComponentName(app, WheelKeyAccessibilityService::class.java)
            val short = comp.flattenToShortString()
            val full = "${app.packageName}/${WheelKeyAccessibilityService::class.java.name}"
            val cur = runCatching {
                Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            }.getOrNull().orEmpty()
            val parts = cur.split(':')
                .filter { it.isNotBlank() && it != flat && it != short && it != full }
                .toMutableList()
            parts.add(flat)
            val okString = runCatching {
                Settings.Secure.putString(
                    resolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    parts.joinToString(":"),
                )
            }.getOrDefault(false)
            val okInt = runCatching {
                Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            }.getOrDefault(false)
            Log.i(TAG, "自动补齐无障碍按键通道：putString=$okString putInt=$okInt")
            return okString || okInt
        }
    }
}
