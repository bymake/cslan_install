package app.pwhs.olucc.common.mode

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import app.pwhs.olucc.CarToolsApp
import app.pwhs.olucc.car.AdvancedGate
import app.pwhs.olucc.car.advanced.AdvancedKeepAliveService

/**
 * 模式落盘后的统一生效入口：启用/禁用清单组件，并同步 CarToolsApp 的车机运行时。
 *
 * - 电视版 / 手机版：关闭高级组件与 OpenHC 组件，停止车机后台服务。
 * - 车机版：启用高级组件与 OpenHC 组件，启动车机后台运行时。
 */
object AppModeController {

    /** 本项目的车机高级组件，仅在 CAR 模式启用。 */
    private val ADVANCED_COMPONENTS = listOf(
        "app.pwhs.olucc.car.advanced.AdvancedKeepAliveService",
        "app.pwhs.olucc.car.advanced.AdvancedBootReceiver",
        "app.pwhs.olucc.car.advanced.AdvancedWatchdogReceiver",
        "app.pwhs.olucc.car.advanced.WheelMediaReceiver",
        "app.pwhs.olucc.car.advanced.WheelKeyAccessibilityService",
        "app.pwhs.olucc.car.advanced.CarToolsNotificationListener",
    )

    /**
     * 内置 OpenHC 组件。清单里的默认启用状态保持不变，非车机模式运行时禁用；
     * 切回车机模式恢复清单默认（OpenHC 自己会按开关维护 UsbAttachAlias / 蓝牙接收器状态）。
     */
    private val OPENHC_COMPONENTS = listOf(
        "io.github.gcbond.openhc.MainActivity",
        "io.github.gcbond.openhc.UsbAttachAlias",
        "io.github.gcbond.openhc.connection.ConnectionService",
        "io.github.gcbond.openhc.wireless.WirelessService",
        "io.github.gcbond.openhc.platform.net.WiredVpnService",
        "io.github.gcbond.openhc.wireless.BluetoothConnectionReceiver",
        "io.github.gcbond.openhc.startup.BootStartReceiver",
    )

    fun selectMode(context: Context, mode: AppMode) {
        val app = context.applicationContext
        AppModeStore.save(app, mode)
        apply(app, mode)
    }

    fun applySavedMode(context: Context) {
        apply(context.applicationContext, AppModeStore.saved(context))
    }

    fun apply(context: Context, mode: AppMode?) {
        val app = context.applicationContext
        val car = mode == AppMode.CAR
        val tools = app as? CarToolsApp

        if (car) {
            setAdvancedComponents(app, enabled = true)
            setOpenHcComponents(app, enabled = true)
            tools?.syncForMode(mode)
        } else {
            AdvancedGate.reset()
            tools?.syncForMode(mode)
            runCatching { app.stopService(Intent(app, AdvancedKeepAliveService::class.java)) }
            setAdvancedComponents(app, enabled = false)
            setOpenHcComponents(app, enabled = false)
        }
    }

    private fun setAdvancedComponents(app: Context, enabled: Boolean) {
        val pm = app.packageManager
        val state = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        ADVANCED_COMPONENTS.forEach { className ->
            runCatching {
                val component = ComponentName(app.packageName, className)
                if (pm.getComponentEnabledSetting(component) != state) {
                    pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
                }
            }
        }
    }

    private fun setOpenHcComponents(app: Context, enabled: Boolean) {
        val pm = app.packageManager
        val state = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        OPENHC_COMPONENTS.forEach { className ->
            runCatching {
                val component = ComponentName(app.packageName, className)
                if (pm.getComponentEnabledSetting(component) != state) {
                    pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
                }
            }
        }
    }
}