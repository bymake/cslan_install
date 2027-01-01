package app.cslan.install.car.advanced

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.util.Log
import app.cslan.install.common.mode.AppMode
import app.cslan.install.common.mode.AppModeStore

/** Settings.Secure 隐藏常量，Android SDK 未公开该字段。 */
internal const val SECURE_ENABLED_NOTIFICATION_LISTENERS = "enabled_notification_listeners"

/**
 * 通知使用权监听，用于获得读取活动媒体会话（MediaSessionManager.getActiveSessions）的授权。
 *
 * 车机方向盘媒体键只发送 `com.ts.cockpit.carplay.action.media` 广播（见 WheelMediaReceiver），
 * 而汽水音乐 / 抖音在后台播放时竖滑手势无法落到播放器窗口，车机也不给第三方发 KeyEvent。
 * Android 只允许系统签名应用（MEDIA_CONTENT_CONTROL）或已启用的通知使用权监听器读取活动会话；
 * 启用本服务后，MediaSessionManager.getActiveSessions(ComponentName) 会返回各播放器的
 * MediaController，可直接调用 transportControls.skipToNext()/skipToPrevious()，
 * 前台与后台播放均有效，且不向系统注入按键事件。
 */
class CarToolsNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        if (AppModeStore.saved(this) != AppMode.CAR) {
            connected = false
            runCatching { stopSelf() }
            return
        }
        connected = true
        Log.i(TAG, "通知使用权监听已连接（可读取活动媒体会话）")
    }

    override fun onListenerDisconnected() {
        connected = false
        Log.i(TAG, "通知使用权监听已断开")
        super.onListenerDisconnected()
    }

    companion object {
        private const val TAG = "CarTools"

        @Volatile
        var connected: Boolean = false
            private set

        fun componentName(context: Context): ComponentName =
            ComponentName(context.applicationContext, CarToolsNotificationListener::class.java)

        fun isEnabled(context: Context): Boolean {
            val app = context.applicationContext
            val cur = runCatching {
                Settings.Secure.getString(app.contentResolver, SECURE_ENABLED_NOTIFICATION_LISTENERS)
            }.getOrNull().orEmpty()
            val comp = componentName(app)
            val flat = comp.flattenToString()
            val short = comp.flattenToShortString()
            val full = "${app.packageName}/${CarToolsNotificationListener::class.java.name}"
            return cur.split(':').any { it == flat || it == short || it == full }
        }

        /**
         * 平台签名/已授 WRITE_SECURE_SETTINGS 时直接补写通知使用权。
         * 这样 MediaKeyDispatcher 才能读取活动 MediaSession，完成第三方播放器精确派发。
         */
        fun ensureEnabled(context: Context): Boolean {
            if (isEnabled(context)) return true
            val app = context.applicationContext
            val comp = componentName(app)
            val flat = comp.flattenToString()
            val short = comp.flattenToShortString()
            val full = "${app.packageName}/${CarToolsNotificationListener::class.java.name}"
            val cur = runCatching {
                Settings.Secure.getString(app.contentResolver, SECURE_ENABLED_NOTIFICATION_LISTENERS)
            }.getOrNull().orEmpty()
            val parts = cur.split(':')
                .filter { it.isNotBlank() && it != "null" && it != flat && it != short && it != full }
                .toMutableList()
            parts.add(flat)
            val value = parts.joinToString(":")
            val ok = runCatching {
                Settings.Secure.putString(
                    app.contentResolver,
                    SECURE_ENABLED_NOTIFICATION_LISTENERS,
                    value,
                )
            }.getOrDefault(false)
            Log.i(TAG, "自动补齐通知使用权监听：putString=$ok")
            return ok || isEnabled(app)
        }

        /** 关闭接管支持时撤销本应用的通知使用权监听，避免开关关闭后仍残留读取媒体会话的能力。 */
        fun disable(context: Context): Boolean {
            val app = context.applicationContext
            val comp = componentName(app)
            val flat = comp.flattenToString()
            val short = comp.flattenToShortString()
            val full = "${app.packageName}/${CarToolsNotificationListener::class.java.name}"
            val cur = runCatching {
                Settings.Secure.getString(app.contentResolver, SECURE_ENABLED_NOTIFICATION_LISTENERS)
            }.getOrNull().orEmpty()
            val parts = cur.split(':')
                .filter { it.isNotBlank() && it != "null" && it != flat && it != short && it != full }
            val value = parts.joinToString(":")
            val ok = runCatching {
                Settings.Secure.putString(
                    app.contentResolver,
                    SECURE_ENABLED_NOTIFICATION_LISTENERS,
                    value,
                )
            }.getOrDefault(false)
            connected = false
            Log.i(TAG, "已撤销通知使用权监听：putString=$ok")
            return ok || !isEnabled(app)
        }
    }
}