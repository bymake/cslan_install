package app.pwhs.olucc.car.advanced

import android.content.Context
import android.provider.Settings
import android.util.Log
import java.net.Inet4Address
import java.net.NetworkInterface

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

    /** 本机当前联网 IPv4（优先 wlan / eth），用于展示 ADB 连接地址。 */
    fun localIpv4(): String {
        return runCatching {
            val candidates = mutableListOf<Pair<Int, String>>()
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching ""
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name.lowercase()
                val priority = when {
                    name.startsWith("wlan") || name.startsWith("en") || name.startsWith("eth") -> 0
                    name.startsWith("rmnet") || name.startsWith("ap") || name.startsWith("swlan") -> 1
                    else -> 2
                }
                for (addr in nif.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        candidates.add(priority to (addr.hostAddress ?: ""))
                    }
                }
            }
            candidates.filter { it.second.isNotBlank() }.minByOrNull { it.first }?.second ?: ""
        }.getOrDefault("")
    }

    /** 返回 "IP:5555"，未拿到本机 IP 时为空串。 */
    fun endpoint(): String {
        val ip = localIpv4()
        return if (ip.isBlank()) "" else "$ip:$TCP_PORT"
    }

    private fun execShell(command: String) {
        val process = Runtime.getRuntime().exec(arrayOf("sh", "-c", command))
        process.waitFor()
    }
}
