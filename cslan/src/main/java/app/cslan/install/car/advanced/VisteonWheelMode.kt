package app.cslan.install.car.advanced

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import android.util.Log

/**
 * Visteon 车辆服务 · 方向盘自定义键模式（IVehicleSettingBinder）。
 *
 * 原车星号键（189）由 VehicleService 的 CarHardKeyLogic 独立处理，
 * 默认模式 WHEELFUN=BLUETOOTH(0) 会直接打开原车蓝牙电话；本应用无法从
 * 输入层拦截，只能在按键到达系统前把原车模式改成一个“不拉起前台应用”的模式：
 *   FULL_BOARD_NAV(2) → 原车只发送 com.vehicle.service.wheel.custom.func 广播
 *   （实测该广播在当前车机不会拉起任何界面），由本应用完成实际映射打开。
 *
 * 调用流程：
 *  1. bindService → `com.visteon.vehicle.service/.VehicleService`
 *  2. IBinderPool.queryBinder(2)（BinderCode.VEHICLE_SETTING = 2）
 *  3. IVehicleSettingBinder tx 16 setWheelMode：writeString(pkg) → writeInt(mode)
 *        → transact(16) → readException() → readInt()（0 / 2000 成功）
 */
object VisteonWheelMode {

    private const val TAG = "CarTools"

    private const val SVC_PKG = "com.visteon.vehicle.service"
    private const val SVC_CLS = "com.visteon.vehicle.service.VehicleService"
    private const val EXTRA_CLIENT_KEY = "CLIENT_SERVICE_CLASS_KEY"

    private const val D_POOL = "com.visteon.vehicle.sdk.IBinderPool"
    private const val D_SETTING = "com.visteon.vehicle.sdk.setting.IVehicleSettingBinder"

    private const val TX_POOL_QUERY = 1
    private const val CODE_VEHICLE_SETTING = 2
    private const val TX_SET_WHEEL_MODE = 16

    const val MODE_BLUETOOTH = 0
    const val MODE_FULL_BOARD_NAV = 2
    const val MODE_SWITCH_AUDIO_SOURCE = 3
    const val MODE_NAV_HOME = 4

    private const val WAIT_MS = 500L
    private const val REBIND_COOLDOWN_MS = 5000L

    private val lock = Any()

    @Volatile
    private var pool: IBinder? = null

    @Volatile
    private var settingBinder: IBinder? = null

    @Volatile
    private var connecting = false
    private var connectStartedAt = 0L
    private var connection: ServiceConnection? = null

    private fun bindLocked(app: Context) {
        if (connecting && SystemClock.elapsedRealtime() - connectStartedAt < REBIND_COOLDOWN_MS) return
        connecting = true
        connectStartedAt = SystemClock.elapsedRealtime()
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                Log.i(TAG, "Visteon 服务已连上（方向盘模式通道）：$name")
                pool = service
                settingBinder = null
                connecting = false
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                Log.w(TAG, "Visteon 服务断开（方向盘模式通道）：$name")
                pool = null
                settingBinder = null
                connecting = false
            }
        }
        connection?.let { old -> runCatching { app.unbindService(old) } }
        connection = conn
        val intent = Intent().apply {
            component = ComponentName(SVC_PKG, SVC_CLS)
            putExtra(EXTRA_CLIENT_KEY, app.packageName + "/" + VisteonWheelMode::class.java.name)
        }
        val ok = runCatching { app.bindService(intent, conn, Context.BIND_AUTO_CREATE) }
            .onFailure { Log.w(TAG, "bind Visteon 服务（方向盘模式）抛异常：${it.javaClass.simpleName}: ${it.message}") }
            .getOrDefault(false)
        Log.i(TAG, "bind Visteon 服务（方向盘模式）：$ok")
        if (!ok) connecting = false
    }

    private fun querySetting(poolBinder: IBinder): IBinder? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(D_POOL)
            data.writeInt(CODE_VEHICLE_SETTING)
            if (!poolBinder.transact(TX_POOL_QUERY, data, reply, 0)) return null
            reply.readException()
            reply.readStrongBinder()
        } catch (t: Throwable) {
            Log.d(TAG, "queryBinder($CODE_VEHICLE_SETTING) 失败：${t.javaClass.simpleName}: ${t.message}")
            null
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun ensure(context: Context): IBinder? {
        settingBinder?.let { if (it.isBinderAlive) return it }
        synchronized(lock) {
            settingBinder?.let { if (it.isBinderAlive) return it }
            val app = context.applicationContext
            if (pool?.isBinderAlive != true) bindLocked(app)
            val deadline = SystemClock.uptimeMillis() + WAIT_MS
            while (true) {
                val p = pool
                if (p != null && p.isBinderAlive) {
                    val s = querySetting(p)
                    if (s != null) {
                        settingBinder = s
                        return s
                    }
                }
                if (SystemClock.uptimeMillis() >= deadline) break
                try {
                    Thread.sleep(20L)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
        return null
    }

    /** 写入原车方向盘自定义键模式（WheelFuncMode 数值：0 蓝牙电话、2 全屏导航、3 切换音源、4 导航主页）。 */
    fun setWheelMode(context: Context, mode: Int): Boolean {
        val binder = ensure(context) ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(D_SETTING)
            data.writeString(context.packageName)
            data.writeInt(mode)
            val ok = binder.transact(TX_SET_WHEEL_MODE, data, reply, 0)
            if (!ok) {
                Log.w(TAG, "setWheelMode(mode=$mode) transact 返回 false")
                return false
            }
            reply.readException()
            val ret = reply.readInt()
            Log.i(TAG, "setWheelMode(mode=$mode) -> ret=$ret")
            ret == 0 || ret == 2000
        } catch (t: Throwable) {
            Log.w(TAG, "setWheelMode(mode=$mode) 失败：${t.javaClass.simpleName}: ${t.message}")
            false
        } finally {
            reply.recycle()
            data.recycle()
        }
    }
}
