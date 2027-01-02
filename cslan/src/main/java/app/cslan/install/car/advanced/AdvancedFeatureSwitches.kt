package app.cslan.install.car.advanced

import android.content.Context
import android.os.Handler
import android.os.Looper

/** 高级功能验证码到期后：关闭所有高级开关，并撤销仍在运行的系统副作用。 */
object AdvancedFeatureSwitches {
    fun disableAll(context: Context) {
        val app = context.applicationContext
        // 先同步落盘关闭所有开关，让按键/保活/加热等逻辑立即失效。
        AdvancedPrefs.disableAllSwitches(app)
        // 再异步收尾：停止代理、恢复 ADB、撤销通知监听、恢复原车方向盘模式、停止保活与 HiCar/CarPlay。
        Thread({
            runCatching { NetworkDebug.apply(app, false) }
                .onFailure { android.util.Log.w("CarTools", "到期关闭网络调试失败：${it.javaClass.simpleName}: ${it.message}") }
            runCatching { CarToolsNotificationListener.disable(app) }
                .onFailure { android.util.Log.w("CarTools", "到期撤销通知使用权监听失败：${it.javaClass.simpleName}: ${it.message}") }
            runCatching { WheelCustomApp.scheduleWheelModeSync(app) }
                .onFailure { android.util.Log.w("CarTools", "到期恢复原车方向盘模式失败：${it.javaClass.simpleName}: ${it.message}") }
            Handler(Looper.getMainLooper()).post {
                runCatching { CarPlayTakeover.shutdown() }
                    .onFailure { android.util.Log.w("CarTools", "到期关闭 CarPlay 接管失败：${it.javaClass.simpleName}: ${it.message}") }
                runCatching { QuickSidebar.shutdown() }
                    .onFailure { android.util.Log.w("CarTools", "到期关闭快捷操作失败：${it.javaClass.simpleName}: ${it.message}") }
                runCatching { HiCarBridge.disable(app) }
                    .onFailure { android.util.Log.w("CarTools", "到期关闭 HiCar 失败：${it.javaClass.simpleName}: ${it.message}") }
                runCatching { AdvancedKeepAliveService.stop(app) }
                    .onFailure { android.util.Log.w("CarTools", "到期停止保活服务失败：${it.javaClass.simpleName}: ${it.message}") }
            }
        }, "advanced-license-expired").start()
    }
}