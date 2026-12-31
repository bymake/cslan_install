package app.pwhs.olucc

import android.content.Intent
import android.util.Log
import app.pwhs.olucc.car.advanced.AdvancedKeepAliveService
import app.pwhs.olucc.car.advanced.AdvancedPrefs
import app.pwhs.olucc.car.advanced.CabinLogWatcher
import app.pwhs.olucc.car.advanced.CarToolsNotificationListener
import app.pwhs.olucc.car.advanced.HiCarBridge
import app.pwhs.olucc.car.advanced.WheelKeyAccessibilityService
import app.pwhs.olucc.common.mode.AppMode
import app.pwhs.olucc.common.mode.AppModeController
import app.pwhs.olucc.common.mode.AppModeStore

/**
 * 进程级入口，同时承载车机高级功能的运行时。
 *
 * 只有用户选择了 [AppMode.CAR] 时才初始化 OpenHC、拉起保活服务并托管方向盘媒体键接收器；
 * 电视版和手机版不启动任何高级后台逻辑。
 */
class CarToolsApp : io.github.gcbond.openhc.OpenHcApp() {

    private var carRuntimeActive = false

    override fun shouldInitializeRuntime(): Boolean =
        AppModeStore.saved(this) == AppMode.CAR

    override fun onCreate() {
        super.onCreate()
        AppModeController.applySavedMode(this)
    }

    /** 由 [AppModeController] 在模式切换时调用。 */
    fun syncForMode(mode: AppMode?) {
        if (mode == AppMode.CAR) {
            startCarRuntime()
        } else {
            stopCarRuntime()
        }
    }

    private fun startCarRuntime() {
        if (carRuntimeActive) return
        carRuntimeActive = true

        // 若进程启动时还不是车机模式，这里补做 OpenHC 运行时初始化（幂等）。
        ensureRuntimeInitialized()

        // 已授权 WRITE_SECURE_SETTINGS 时，车机重启后自动恢复无障碍按键通道
        runCatching {
            WheelKeyAccessibilityService.ensureEnabled(this)
        }.onFailure { Log.w(TAG, "无障碍按键通道自动恢复失败：${it.javaClass.simpleName}: ${it.message}") }

        // 已开启接管支持时，顺带补齐通知使用权（读取活动 MediaSession 派发本地第三方播放器）
        if (AdvancedPrefs.takeoverSupportEnabled(this)) {
            runCatching {
                CarToolsNotificationListener.ensureEnabled(this)
            }.onFailure { Log.w(TAG, "通知使用权自动恢复失败：${it.javaClass.simpleName}: ${it.message}") }
        }

        // 监听车机日志中的方向盘 188/189 按键回调
        runCatching { CabinLogWatcher.start(this) }
            .onFailure { Log.w(TAG, "车机日志按键监听启动失败：${it.javaClass.simpleName}: ${it.message}") }

        runCatching { HiCarBridge.ensureOpenHcDefaults(this) }
            .onFailure { Log.w(TAG, "HiCar 默认配置初始化失败：${it.javaClass.simpleName}: ${it.message}") }

        // 进程启动后只要存在保活需求就拉起前台服务，无需用户手动打开应用
        runCatching {
            if (AdvancedPrefs.keepAliveNeeded(this)) {
                AdvancedKeepAliveService.start(this)
            }
        }
    }

    private fun stopCarRuntime() {
        val wasActive = carRuntimeActive
        carRuntimeActive = false

        if (wasActive) {
            runCatching { CabinLogWatcher.stop() }
            runCatching { AdvancedKeepAliveService.stop(this) }
            runCatching { HiCarBridge.stopRuntime(this) }
            runCatching { stopService(Intent(this, io.github.gcbond.openhc.connection.ConnectionService::class.java)) }
            runCatching { stopService(Intent(this, io.github.gcbond.openhc.wireless.WirelessService::class.java)) }
        }
    }

    private companion object {
        const val TAG = "CarTools"
    }
}