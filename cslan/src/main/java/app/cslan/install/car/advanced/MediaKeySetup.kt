package app.cslan.install.car.advanced

import android.content.Context
import android.provider.Settings
import android.util.Log

/**
 * 初始化系统设置标记：
 *   Settings.Secure.user_setup_complete != 1 → 置 1
 *   Settings.Global.device_provisioned  != 1 → 置 1
 * 普通应用无写入权限时静默失败，不影响后续派发。
 */
object MediaKeySetup {

    private const val TAG = "MediaKeySetup"

    fun ensure(context: Context) {
        runCatching {
            val cr = context.contentResolver
            if (Settings.Secure.getInt(cr, "user_setup_complete", 0) != 1) {
                Settings.Secure.putInt(cr, "user_setup_complete", 1)
                Log.i(TAG, "set user_setup_complete=1")
            }
        }
        runCatching {
            val cr = context.contentResolver
            if (Settings.Global.getInt(cr, "device_provisioned", 0) != 1) {
                Settings.Global.putInt(cr, "device_provisioned", 1)
                Log.i(TAG, "set device_provisioned=1")
            }
        }
    }
}