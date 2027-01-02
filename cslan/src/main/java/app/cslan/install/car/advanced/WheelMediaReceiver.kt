package app.cslan.install.car.advanced
import app.cslan.install.car.AdvancedGate

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import app.cslan.install.common.mode.AppMode
import app.cslan.install.common.mode.AppModeStore
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 车机方向盘媒体键接收器。
 *
 * 车机在按下方向盘键时发送的广播：
 *  1. com.ts.cockpit.carplay.action.media       extra carplay_media_type=3(下一首)/4(上一首)
 *  2. com.ts.cockpit.carplay.action.media.fast  长按快进/快退
 *  3. com.ts.cockpit.carplay.action.sirikey     extra carplay_sirikey_type（语音键/自定义键）
 *
 * 注意：部分车机（如 Visteon/JMC）未连接 CarPlay 时也会通过 CarplayLogic 发送这条广播，
 * 因此不能把“收到 action.media”直接当成 CarPlay 活跃。
 *
 * 实际优先级：
 *  1. HiCar 开启且 OpenHC 已协商接管 → 转 HiCar 手机
 *  2. 本地第三方播放器正在播放/前台可见 → 派发给第三方（MediaSession 优先，系统媒体键兜底）
 *  3. 无本地第三方目标 → 不处理，让原车/CarPlay 自行处理
 */
class WheelMediaReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (AppModeStore.saved(context) != AppMode.CAR) return
        if (AdvancedGate.expireIfNeeded(context)) return
        // 软件开关必须真正控制行为：接管支持、接管媒体键、无障碍按键通道任一未开启都不处理，
        // 避免手动授权通知监听后即使开关关闭仍继续拦截方向盘按键。
        val supportOn = AdvancedPrefs.takeoverSupportEnabled(context)
        val takeoverOn = AdvancedPrefs.mediaTakeover(context)
        val channelOn = WheelKeyAccessibilityService.isEnabled(context)
        if (!supportOn || !takeoverOn || !channelOn) {
            Log.i("CarTools", "收到方向盘媒体键但接管未开启（support=$supportOn takeover=$takeoverOn channel=$channelOn），忽略")
            return
        }
        val action = intent?.action ?: return
        when (action) {
            MediaKeyDispatcher.ACTION_CARPLAY_MEDIA -> handleMedia(context, intent)
            MediaKeyDispatcher.ACTION_CARPLAY_MEDIA_FAST -> {
                Log.i("CarTools", "收到长按媒体键广播（fast）extras=${intent.extras}")
                AdvancedPrefs.saveSyncStatus(context, "长按媒体键（fast）")
            }
            MediaKeyDispatcher.ACTION_CARPLAY_SIRIKEY -> {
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
        if (isDuplicateBroadcast(direction)) {
            Log.i("CarTools", "重复方向盘媒体键广播 $direction，已去重")
            return
        }
        val hiCarKeyCode = when (direction) {
            "next" -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> -1
        }
        val pending = goAsync()
        val finished = AtomicBoolean(false)
        fun finishOnce() {
            if (finished.compareAndSet(false, true)) {
                runCatching { pending.finish() }
            }
        }
        try {
            // 优先级 1：HiCar 开着且 OpenHC 已和手机协商好按键 → 转给 HiCar 手机
            HiCarBridge.forwardMediaKeyAsync(context, hiCarKeyCode) { handledByHiCar ->
                try {
                    if (handledByHiCar) {
                        Log.i("CarTools", "方向盘媒体键 $direction -> HiCar")
                        AdvancedPrefs.saveSyncStatus(context, "方向盘媒体键 $direction · HiCar")
                        return@forwardMediaKeyAsync
                    }
                    // 优先级 2：本地第三方播放器优先；未命中则放行原车
                    val channel = MediaKeyDispatcher.dispatchFromBroadcast(context, direction)
                    if (channel.isNotBlank()) {
                        Log.i("CarTools", "方向盘媒体键 $direction -> $channel")
                        AdvancedPrefs.saveSyncStatus(context, "方向盘媒体键 $direction · $channel")
                    } else {
                        Log.i("CarTools", "方向盘媒体键 $direction 未命中本地第三方，保持原车处理")
                    }
                } catch (t: Throwable) {
                    Log.w("CarTools", "方向盘媒体键 $direction 处理异常：${t.javaClass.simpleName}: ${t.message}")
                } finally {
                    finishOnce()
                }
            }
        } catch (e: Exception) {
            Log.w("CarTools", "方向盘媒体键 $direction 处理失败：${e.message}")
            finishOnce()
        }
    }

    companion object {
        private const val BROADCAST_DEDUP_MS = 300L
        private val DEDUP_LOCK = Any()
        private var lastDirection: String = ""
        private var lastBroadcastAt: Long = 0L

        /**
         * 静态清单接收器与前台服务动态接收器可能同时收到同一条隐式广播，
         * 在进入派发前去重，避免一次按键切两首。
         */
        private fun isDuplicateBroadcast(direction: String): Boolean = synchronized(DEDUP_LOCK) {
            val now = SystemClock.elapsedRealtime()
            if (direction == lastDirection && now - lastBroadcastAt in 0..BROADCAST_DEDUP_MS) {
                true
            } else {
                lastDirection = direction
                lastBroadcastAt = now
                false
            }
        }
    }
}
