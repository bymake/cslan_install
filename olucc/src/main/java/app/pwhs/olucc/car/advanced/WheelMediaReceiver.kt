package app.pwhs.olucc.car.advanced

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import app.pwhs.olucc.common.mode.AppMode
import app.pwhs.olucc.common.mode.AppModeStore

/**
 * 车机方向盘媒体键接收器。
 *
 * 车机在按下方向盘键时发送的广播：
 *  1. com.ts.cockpit.carplay.action.media       extra carplay_media_type=3(下一首)/4(上一首)
 *  2. com.ts.cockpit.carplay.action.media.fast  长按快进/快退
 *  3. com.ts.cockpit.carplay.action.sirikey     extra carplay_sirikey_type（语音键/自定义键）
 *
 * 优先级：HiCar → CarPlay → 原车 → 第三方白名单。
 * 收到 CarPlay 广播说明方向盘键正由原车 CarPlay 处理，这里只旁听并记录 CarPlay 活跃时间，
 * 不再转发给第三方播放器；只有 HiCar 开启且 OpenHC 能接管时才转给 HiCar 手机。
 */
class WheelMediaReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (AppModeStore.saved(context) != AppMode.CAR) return
        val action = intent?.action ?: return
        when (action) {
            MediaKeyDispatcher.ACTION_CARPLAY_MEDIA -> {
                noteCarPlayActive()
                handleMedia(context, intent)
            }
            MediaKeyDispatcher.ACTION_CARPLAY_MEDIA_FAST -> {
                noteCarPlayActive()
                Log.i("CarTools", "收到长按媒体键广播（fast）extras=${intent.extras}")
                AdvancedPrefs.saveSyncStatus(context, "长按媒体键（fast）")
            }
            MediaKeyDispatcher.ACTION_CARPLAY_SIRIKEY -> {
                noteCarPlayActive()
                val type = intent.getIntExtra(MediaKeyDispatcher.EXTRA_CARPLAY_SIRIKEY_TYPE, -1)
                Log.i(
                    "CarTools",
                    "收到 sirikey 广播：carplay_sirikey_type=$type extras=${intent.extras}",
                )
                AdvancedPrefs.saveSyncStatus(context, "自定义键 sirikey type=$type")
                // 车机把自定义键以广播形式发过来时按映射处理（188 = 微信键映射，189 = 自定义键）
                if (type == 188 && WheelCustomApp.isWeChatMappingActive(context)) {
                    WheelCustomApp.triggerWeChatMapping(context, "sirikey-broadcast")?.let { msg ->
                        Log.i("CarTools", msg)
                        AdvancedPrefs.saveSyncStatus(context, msg)
                    }
                } else if (type == 189) {
                    val msg = WheelCustomApp.triggerCustomKey(context, "sirikey-broadcast")
                    Log.i("CarTools", msg)
                    AdvancedPrefs.saveSyncStatus(context, msg)
                }
            }
            else -> return
        }
    }

    private fun handleMedia(context: Context, intent: Intent) {
        val mediaType = intent.getIntExtra(MediaKeyDispatcher.EXTRA_CARPLAY_MEDIA_TYPE, -1)
        val direction = MediaKeyDispatcher.directionFor(mediaType) ?: run {
            Log.d("CarTools", "忽略未知 carplay_media_type=$mediaType")
            return
        }
        val hiCarKeyCode = when (direction) {
            "next" -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> -1
        }
        val pending = goAsync()
        try {
            // 优先级 1：HiCar 开着且 OpenHC 已和手机协商好按键 → 转给 HiCar 手机
            HiCarBridge.forwardMediaKeyAsync(context, hiCarKeyCode) { handledByHiCar ->
                if (handledByHiCar) {
                    Log.i("CarTools", "方向盘媒体键 $direction -> HiCar")
                    AdvancedPrefs.saveSyncStatus(context, "方向盘媒体键 $direction · HiCar")
                    pending.finish()
                    return@forwardMediaKeyAsync
                }
                // 优先级 2：CarPlay 活跃时由原车 CarPlay 处理，不转发第三方
                Log.i("CarTools", "方向盘媒体键 $direction -> CarPlay 原车处理（不转发第三方）")
                AdvancedPrefs.saveSyncStatus(context, "方向盘媒体键 $direction · CarPlay")
                pending.finish()
            }
        } catch (e: Exception) {
            Log.w("CarTools", "方向盘媒体键 $direction 处理失败：${e.message}")
            pending.finish()
        }
    }

    companion object {
        private const val CARPLAY_ACTIVE_WINDOW_MS = 3_000L

        @Volatile
        private var lastCarPlayMediaAt: Long = 0L

        fun noteCarPlayActive() {
            lastCarPlayMediaAt = SystemClock.elapsedRealtime()
        }

        /** 最近 3 秒内收到过 CarPlay 媒体广播，视为 CarPlay 活跃，方向盘键优先让 CarPlay 原车处理。 */
        fun isCarPlayActive(now: Long = SystemClock.elapsedRealtime()): Boolean {
            val at = lastCarPlayMediaAt
            return at > 0L && now - at in 0..CARPLAY_ACTIVE_WINDOW_MS
        }
    }
}
