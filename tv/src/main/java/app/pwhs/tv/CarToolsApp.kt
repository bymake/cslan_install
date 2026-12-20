package app.pwhs.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.pwhs.tv.advanced.AdvancedKeepAliveService
import app.pwhs.tv.advanced.AdvancedPrefs
import app.pwhs.tv.advanced.CabinLogWatcher
import app.pwhs.tv.advanced.HiCarBridge
import app.pwhs.tv.advanced.MediaKeyDispatcher
import app.pwhs.tv.advanced.VisteonProbe
import app.pwhs.tv.advanced.VisteonTempHunt
import app.pwhs.tv.advanced.WheelKeyAccessibilityService
import app.pwhs.tv.advanced.WheelMediaReceiver
import app.pwhs.tv.mode.AppMode
import app.pwhs.tv.mode.AppModeController
import app.pwhs.tv.mode.AppModeStore

/**
 * 进程级入口，同时承载车机高级功能的运行时。
 *
 * 只有用户选择了 [AppMode.CAR] 时才初始化 OpenHC / 注册方向盘媒体键接收器 / 拉起保活服务；
 * 电视版和手机版不启动任何高级后台逻辑。运行模式在 Application 启动时按持久化配置生效。
 */
class CarToolsApp : io.github.gcbond.openhc.OpenHcApp() {

    private var wheelReceiver: BroadcastReceiver? = null
    private var probeReceiver: BroadcastReceiver? = null
    private var usbDiagReceiver: BroadcastReceiver? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var carRuntimeActive = false

    private val probeRunnable = Runnable {
        if (AppModeStore.saved(this) != AppMode.CAR) return@Runnable
        runCatching { VisteonProbe.probe(this) }
            .onFailure { Log.w(TAG, "Visteon 探针启动失败：${it.javaClass.simpleName}: ${it.message}") }
    }

    override fun shouldInitializeRuntime(): Boolean =
        AppModeStore.saved(this) == AppMode.CAR

    override fun onCreate() {
        super.onCreate()
        AppModeController.applySavedMode(this)
    }

    /** 由 [AppModeController] 在模式切换时调用。 */
    fun syncForMode(mode: AppMode?) {
        if (mode == AppMode.CAR) {
            startCarRuntime()
        } else {
            stopCarRuntime()
        }
    }

    private fun startCarRuntime() {
        if (carRuntimeActive) return
        carRuntimeActive = true

        // 若进程启动时还不是车机模式，这里补做 OpenHC 运行时初始化（幂等）。
        ensureRuntimeInitialized()

        // 进程启动时尝试补回无障碍按键通道（已授权 WRITE_SECURE_SETTINGS 时车机重启后自动恢复）
        runCatching {
            WheelKeyAccessibilityService.ensureEnabled(this)
        }.onFailure { Log.w(TAG, "无障碍按键通道自动恢复失败：${it.javaClass.simpleName}: ${it.message}") }
        // 照 base.apk CabinInput：常驻读车机日志 onButtonClick: 188/189（物理 189 键的另一条采集通道）
        runCatching { CabinLogWatcher.start(this) }
            .onFailure { Log.w(TAG, "车机日志按键监听启动失败：${it.javaClass.simpleName}: ${it.message}") }
        registerWheelMediaReceiver()
        registerProbeReceiver()
        registerUsbDiagReceiver()
        HiCarBridge.logUsbDevices(this, "启动")
        runCatching { HiCarBridge.ensureOpenHcDefaults(this) }
            .onFailure { Log.w(TAG, "HiCar 默认配置初始化失败：${it.javaClass.simpleName}: ${it.message}") }
        // 进程一旦起来就把保活服务顶上：这样车机重启后只要有任何一次进程唤醒，
        // 方向盘媒体键接收器就能重新注册上（不再依赖用户手动打开 APP）。
        runCatching {
            if (AdvancedPrefs.keepAliveNeeded(this)) {
                AdvancedKeepAliveService.start(this)
            }
        }
        // 进程起来 12s 后自动跑一次 Visteon 只读探针（每个进程一次，只落日志）
        mainHandler.removeCallbacks(probeRunnable)
        mainHandler.postDelayed(probeRunnable, 12_000)
    }

    private fun stopCarRuntime() {
        val wasActive = carRuntimeActive
        carRuntimeActive = false
        mainHandler.removeCallbacks(probeRunnable)

        listOfNotNull(wheelReceiver, probeReceiver, usbDiagReceiver).forEach { receiver ->
            runCatching { unregisterReceiver(receiver) }
        }
        wheelReceiver = null
        probeReceiver = null
        usbDiagReceiver = null

        if (wasActive) {
            runCatching { CabinLogWatcher.stop() }
            runCatching { AdvancedKeepAliveService.stop(this) }
            runCatching { HiCarBridge.stopRuntime(this) }
            runCatching { stopService(Intent(this, io.github.gcbond.openhc.connection.ConnectionService::class.java)) }
            runCatching { stopService(Intent(this, io.github.gcbond.openhc.wireless.WirelessService::class.java)) }
        }
    }

    /**
     * 现场触发入口（只读探针）：
     *   adb shell am broadcast -a app.pwhs.cartools.PROBE
     * 日志：adb logcat -s CarTools
     */
    private fun registerProbeReceiver() {
        if (probeReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (AppModeStore.saved(this@CarToolsApp) != AppMode.CAR) return
                Log.i(TAG, "收到探针触发广播：${intent?.action}")
                if (intent?.action == TEMPHUNT_ACTION) {
                    VisteonTempHunt.start(this@CarToolsApp)
                } else {
                    VisteonProbe.probe(this@CarToolsApp)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(PROBE_ACTION)
            addAction(TEMPHUNT_ACTION)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(receiver, filter)
            }
            probeReceiver = receiver
            Log.i(TAG, "Visteon 只读探针已注册，触发：$PROBE_ACTION")
        }.onFailure {
            Log.w(TAG, "注册探针广播失败：${it.javaClass.simpleName}: ${it.message}")
        }
    }

    private fun registerUsbDiagReceiver() {
        if (usbDiagReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (AppModeStore.saved(this@CarToolsApp) != AppMode.CAR) return
                val action = intent?.action ?: return
                @Suppress("DEPRECATION")
                val device = intent.getParcelableExtra<android.hardware.usb.UsbDevice>(
                    android.hardware.usb.UsbManager.EXTRA_DEVICE,
                )
                val what = if (device != null) {
                    "${device.deviceName} " +
                        io.github.gcbond.openhc.platform.usb.UsbDescriber.summary(device) +
                        " mode=${io.github.gcbond.openhc.platform.usb.UsbDescriber.phoneMode(device)}"
                } else {
                    "无设备附加信息"
                }
                Log.i(TAG, "收到 $action：$what")
                HiCarBridge.logUsbDevices(this@CarToolsApp, action)
            }
        }
        val filter = IntentFilter().apply {
            addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(receiver, filter)
            }
            usbDiagReceiver = receiver
        }.onFailure { Log.w(TAG, "注册 USB 诊断接收器失败：${it.javaClass.simpleName}: ${it.message}") }
    }

    private fun registerWheelMediaReceiver() {
        if (wheelReceiver != null) return
        val receiver = WheelMediaReceiver()
        val filter = IntentFilter().apply {
            addAction(MediaKeyDispatcher.ACTION_CARPLAY_MEDIA)
            addAction(MediaKeyDispatcher.ACTION_CARPLAY_MEDIA_FAST)
            addAction(MediaKeyDispatcher.ACTION_CARPLAY_SIRIKEY)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(receiver, filter)
            }
            wheelReceiver = receiver
            Log.i(TAG, "方向盘媒体键接收器已进程级动态注册：${MediaKeyDispatcher.ACTION_CARPLAY_MEDIA}")
        }.onFailure {
            Log.w(TAG, "动态注册媒体键接收器失败：${it.javaClass.simpleName}: ${it.message}")
        }
    }

    private companion object {
        const val TAG = "CarTools"
        const val PROBE_ACTION = "app.pwhs.cartools.PROBE"
        const val TEMPHUNT_ACTION = "app.pwhs.cartools.TEMPHUNT"
    }
}