package app.cslan.install.common.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.provider.Settings

/** 安装页无网络时的恢复辅助：平台签名版尝试直接开 Wi-Fi，否则引导到系统 Wi-Fi 设置。 */
object NetworkRecovery {
    private const val PERMISSION_NETWORK_SETTINGS = "android.permission.NETWORK_SETTINGS"

    fun tryEnableWifi(context: Context): Boolean {
        val app = context.applicationContext
        val wm = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return false
        if (runCatching { wm.isWifiEnabled }.getOrDefault(false)) return true
        // Android 10+ 普通应用不允许再 setWifiEnabled；平台签名版声明 NETWORK_SETTINGS 后才会被授予
        if (app.checkSelfPermission(PERMISSION_NETWORK_SETTINGS) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        return runCatching { wm.setWifiEnabled(true) }.getOrDefault(false)
    }

    fun openWifiSettings(context: Context) {
        runCatching {
            val intent = Intent(Settings.ACTION_WIFI_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
