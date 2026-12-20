package app.pwhs.olucc.car.advanced

import android.service.notification.NotificationListenerService
import android.util.Log
import app.pwhs.olucc.common.mode.AppMode
import app.pwhs.olucc.common.mode.AppModeStore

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
    }
}