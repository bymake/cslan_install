package app.pwhs.olucc.car.advanced

import android.content.Context
import android.provider.Settings
import android.util.Log

/**
 * 网络调试：手动开启/关闭本机车机的网络 ADB（adbd TCP 5555）。
 *
 * 原来这段逻辑混在 [HiCarBridge.prepareBootEnvironment] 里，每次开机都无条件执行；
 * 现抽成独立开关，只在用户手动打开（或打开后下次开机恢复）时生效，关闭时恢复原 ADB 开关并撤掉 TCP 端口。
 */
object NetworkDebug {
    private const val TAG = "CarTools"
    private const val TCP_PORT = 5555

    fun apply(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        val resolver = app.contentResolver
        if (enabled) {
            val previous = runCatching { Settings.Global.getInt(resolver, Settings.Global.ADB_ENABLED, 0) }
                .getOrDefault(0)
            if (AdvancedPrefs.networkDebugPrevAdbEnabled(app) == null) {
                AdvancedPrefs.setNetworkDebugPrevAdbEnabled(app, previous)
            }
            Settings.Global.putInt(resolver, Settings.Global.ADB_ENABLED, 1)
            execShell("setprop persist.adb.tcp.port $TCP_PORT; setprop service.adb.tcp.port $TCP_PORT; setprop ctl.restart adbd")
            Log.i(TAG, "网络调试已开启：adbd TCP $TCP_PORT")
        } else {
            val previous = AdvancedPrefs.networkDebugPrevAdbEnabled(app)
            if (previous != null) {
                Settings.Global.putInt(resolver, Settings.Global.ADB_ENABLED, previous)
                AdvancedPrefs.setNetworkDebugPrevAdbEnabled(app, null)
            }
            execShell("setprop persist.adb.tcp.port -1; setprop service.adb.tcp.port -1; setprop ctl.restart adbd")
            Log.i(TAG, "网络调试已关闭：已撤销 adbd TCP $TCP_PORT")
        }
    }

    private fun execShell(command: String) {
        val process = Runtime.getRuntime().exec(arrayOf("sh", "-c", command))
        process.waitFor()
    }
}
