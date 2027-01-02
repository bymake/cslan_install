package app.cslan.install.car.advanced

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import app.cslan.install.MainActivity
import app.cslan.install.R
import app.cslan.install.car.AdvancedGate
import app.cslan.install.common.mode.AppMode
import app.cslan.install.common.mode.AppModeStore

/**
 * 高级页「后台保活」的前台服务。
 * 周期性读取本地车况并更新通知状态，同时注册看门狗；进程被杀后 START_STICKY 重建。
 */
class AdvancedKeepAliveService : Service() {

    private lateinit var workerThread: HandlerThread
    private lateinit var handler: Handler
    private var lastNotificationText = ""
    private var wheelReceiver: BroadcastReceiver? = null

    private val tick = object : Runnable {
        override fun run() {
            if (AdvancedGate.expireIfNeeded(this@AdvancedKeepAliveService)) {
                stopSelf()
                return
            }
            if (!AdvancedPrefs.keepAliveNeeded(this@AdvancedKeepAliveService)) {
                stopSelf()
                return
            }
            if (AdvancedPrefs.backgroundEnabled(this@AdvancedKeepAliveService)) syncOnce()
            runCatching { NetworkDebug.syncProxy(this@AdvancedKeepAliveService) }
            if (::handler.isInitialized) {
                handler.postDelayed(this, SYNC_INTERVAL_MS)
            }
        }
    }

    /** 发动机转速轮询（1s）：rpm ≥ 400 保持 5s → 开启主驾/副驾座椅加热（[EngineHeat.pollOnce]）。 */
    private val engineTick = object : Runnable {
        override fun run() {
            runCatching { EngineHeat.pollOnce(this@AdvancedKeepAliveService) }
                .onFailure { android.util.Log.w("CarTools", "转速轮询异常：${it.javaClass.simpleName}: ${it.message}") }
            if (::handler.isInitialized) handler.postDelayed(this, ENGINE_HEAT_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (AppModeStore.saved(this) != AppMode.CAR) {
            NetworkDebug.stopProxy()
            stopSelf()
            return
        }
        if (AdvancedPrefs.takeoverSupportEnabled(this)) {
            runCatching { WheelKeyAccessibilityService.ensureEnabled(this) }
        }
        createChannel()
        startForegroundCompat(buildNotification("后台保活运行中"))
        ensureWheelMediaKeys()
        CarPlayTakeover.apply(this)
        QuickSidebar.apply(this)
        workerThread = HandlerThread("advanced-keepalive").apply { start() }
        handler = Handler(workerThread.looper)
        scheduleWatchdog()
        handler.post { runCatching { NetworkDebug.syncProxy(this@AdvancedKeepAliveService) } }
        handler.post(tick)
        handler.post(engineTick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        runCatching { AdvancedGate.expireIfNeeded(this@AdvancedKeepAliveService) }
        if (AppModeStore.saved(this) != AppMode.CAR || !AdvancedPrefs.keepAliveNeeded(this)) {
            NetworkDebug.stopProxy()
            ensureWheelMediaKeys() // 走"接管已关闭"分支：注销按键接收器
            CarPlayTakeover.shutdown()
            QuickSidebar.shutdown()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundCompat(buildNotification(lastNotificationText.ifBlank { "后台保活运行中" }))
        ensureWheelMediaKeys()
        CarPlayTakeover.apply(this)
        QuickSidebar.apply(this)
        if (::handler.isInitialized) {
            handler.post { runCatching { NetworkDebug.syncProxy(this@AdvancedKeepAliveService) } }
        }
        scheduleWatchdog()
        return START_STICKY
    }

    override fun onDestroy() {
        NetworkDebug.stopProxy()
        CarPlayTakeover.shutdown()
        QuickSidebar.shutdown()
        unregisterWheelReceiver()
        if (::handler.isInitialized) handler.removeCallbacksAndMessages(null)
        if (::workerThread.isInitialized) workerThread.quitSafely()
        super.onDestroy()
    }

    private fun unregisterWheelReceiver() {
        wheelReceiver?.let { r ->
            runCatching { unregisterReceiver(r) }
            android.util.Log.i("CarTools", "方向盘媒体键接收器已注销")
        }
        wheelReceiver = null
    }

    /**
     * 根据「接管媒体键」开关状态应用媒体键通道：
     *   关闭 → 注销接收器并停止播放器会话探针；
     *   开启 → 初始化播放器探针、重新注册接收器并刷新可见窗口。
     */
    private fun ensureWheelMediaKeys() {
        val supportOn = AdvancedPrefs.takeoverSupportEnabled(this)
        val takeoverOn = AdvancedPrefs.mediaTakeover(this)
        // 按当前星号键映射配置同步原车 WHEELFUN 模式（开机/服务重启后也会自动补齐）
        WheelCustomApp.scheduleWheelModeSync(this)
        if (!supportOn || !takeoverOn) {
            unregisterWheelReceiver()
            runCatching { NeteasePlayback.stop() }
            runCatching { AuxioPlayback.stop() }
            android.util.Log.i(
                "CarTools",
                "媒体键接管未开启（接管支持=$supportOn 接管媒体键=$takeoverOn）：已注销按键接收器",
            )
            return
        }
        MediaKeySetup.ensure(this)
        NeteasePlayback.ensure(this)
        AuxioPlayback.ensure(this)
        unregisterWheelReceiver()
        registerWheelReceiver()
        MediaKeyDispatcher.resetDebounce()
        val resynced = WheelKeyAccessibilityService.requestResync()
        android.util.Log.i(
            "CarTools",
            "媒体键接管已开启：按键接收器已注册（接管支持=$supportOn 接管媒体键=$takeoverOn 无障碍=${WheelKeyAccessibilityService.isEnabled(this)} resync=$resynced）",
        )
    }

    /**
     * 把方向盘媒体键接收器挂到本服务进程。
     *
     * 车机按键发的是隐式广播，清单注册的接收器在后台态会被系统跳过，
     * 只有运行时注册才能稳定接收，因此必须由保活服务持有一份注册。
     */
    private fun registerWheelReceiver() {
        val receiver = WheelMediaReceiver()
        val filter = IntentFilter().apply {
            addAction(MediaKeyDispatcher.ACTION_CARPLAY_MEDIA)
            addAction(MediaKeyDispatcher.ACTION_CARPLAY_MEDIA_FAST)
            addAction(MediaKeyDispatcher.ACTION_CARPLAY_SIRIKEY)
        }
        runCatching {
            androidx.core.content.ContextCompat.registerReceiver(
                this,
                receiver,
                filter,
                androidx.core.content.ContextCompat.RECEIVER_EXPORTED,
            )
            wheelReceiver = receiver
            android.util.Log.i("CarTools", "方向盘媒体键接收器已在保活服务中注册")
        }.onFailure {
            android.util.Log.w("CarTools", "服务内注册媒体键接收器失败：${it.javaClass.simpleName}: ${it.message}")
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun syncOnce() {
        val status = runCatching {
            val temp = CarSignals.readOutsideTemperatureSignal(this)
            val tempValue = temp.value
            tempValue?.let { AdvancedPrefs.saveOutsideTemp(this, it) }
            val rpm = CarSignals.readEngineRpmSignal(this).value
            val tempText = tempValue?.let { "${it}°C" } ?: "--"
            val rpmText = rpm?.let { "${it.toInt()} rpm" } ?: "--"
            "本地运行 · 温度 $tempText · 转速 $rpmText"
        }.getOrElse { err ->
            android.util.Log.w("CarTools", "车况直读失败：${err.javaClass.simpleName}: ${err.message}")
            "本地运行 · 车况读取失败"
        }
        AdvancedPrefs.saveSyncStatus(this, status)
        updateStatus("后台保活 · ${status}")
    }

    private fun updateStatus(text: String) {
        if (text == lastNotificationText) return
        lastNotificationText = text
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun scheduleWatchdog() {
        val am = getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(this, AdvancedWatchdogReceiver::class.java).setAction(ACTION_WATCHDOG)
        val pi = PendingIntent.getBroadcast(
            this,
            WATCHDOG_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val triggerAt = SystemClock.elapsedRealtime() + WATCHDOG_INTERVAL_MS
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "高级后台保活",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "保持本地车控与车况状态同步"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_advanced)
            .setContentTitle("通用安装 · 后台保活")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
            .build()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val CHANNEL_ID = "advanced_keepalive"
        const val NOTIFICATION_ID = 2401
        const val ACTION_WATCHDOG = "app.cslan.install.car.advanced.WATCHDOG"
        const val WATCHDOG_REQUEST_CODE = 2402
        const val SYNC_INTERVAL_MS = 60_000L
        const val WATCHDOG_INTERVAL_MS = 10 * 60_000L
        const val ENGINE_HEAT_INTERVAL_MS = 1_000L

        fun start(ctx: Context) {
            if (AppModeStore.saved(ctx) != AppMode.CAR) return
            val intent = Intent(ctx, AdvancedKeepAliveService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ctx.startForegroundService(intent)
                } else {
                    ctx.startService(intent)
                }
            }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.stopService(Intent(ctx, AdvancedKeepAliveService::class.java)) }
        }
    }
}