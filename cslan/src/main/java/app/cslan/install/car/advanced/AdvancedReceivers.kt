package app.cslan.install.car.advanced
import app.cslan.install.car.AdvancedGate

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.cslan.install.common.mode.AppMode
import app.cslan.install.common.mode.AppModeStore

/** 开机自启 / 应用更新后：只要车机模式开启了后台保活就把前台服务拉起。
 *  监听事件：BOOT_COMPLETED / LOCKED_BOOT_COMPLETED / QUICKBOOT_POWERON / MY_PACKAGE_REPLACED。
 *  判定用 keepAliveNeeded——「接管媒体键」也算（默认开启），
 *  否则车机重启后没进程注册按键接收器，方向盘切歌会失效。 */
class AdvancedBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (AppModeStore.saved(context) != AppMode.CAR) return
        val action = intent?.action ?: return
        if (action !in BOOT_ACTIONS) return
        if (AdvancedGate.expireIfNeeded(context)) return
        // 仅在真正的开机事件里启动选定应用，应用升级后不抢前台
        if (action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            runCatching { HiCarBridge.prepareBootEnvironment(context) }
                .onFailure { android.util.Log.w("CarTools", "开机 HiCar USB 环境处理失败：${it.javaClass.simpleName}: ${it.message}") }
            if (AdvancedPrefs.networkDebugEnabled(context)) {
                // 网络调试需要等待 adbd 重启并做 TCP 探测，不能在主线程执行，交给后台线程并 goAsync 保活。
                val appContext = context.applicationContext
                val pending = goAsync()
                Thread({
                    try {
                        runCatching { NetworkDebug.apply(appContext, true) }
                            .onFailure {
                                android.util.Log.w("CarTools", "开机恢复网络调试失败：${it.javaClass.simpleName}: ${it.message}")
                            }
                    } finally {
                        pending.finish()
                    }
                }, "boot-network-debug").start()
            }
            runCatching {
                val msg = WheelCustomApp.triggerAutoStart(context, "boot")
                AdvancedPrefs.saveSyncStatus(context, msg)
            }
        }
        if (AdvancedPrefs.keepAliveNeeded(context)) {
            AdvancedKeepAliveService.start(context)
        }
    }

    companion object {
        val BOOT_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.LOCKED_BOOT_COMPLETED",
            "android.intent.action.QUICKBOOT_POWERON",
            Intent.ACTION_MY_PACKAGE_REPLACED,
        )
    }
}

/** 看门狗广播，每 10 分钟检查一次，服务不在就拉起。 */
class AdvancedWatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (AppModeStore.saved(context) != AppMode.CAR) return
        runCatching { AdvancedGate.expireIfNeeded(context) }
        if (AdvancedPrefs.keepAliveNeeded(context)) {
            AdvancedKeepAliveService.start(context)
        }
    }
}