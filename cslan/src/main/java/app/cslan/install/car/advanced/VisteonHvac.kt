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
 * Visteon 车辆服务 · 空调 / 座椅加热通道（IHvacBinder）。
 *
 * 调用流程：
 *  1. bindService → `com.visteon.vehicle.service/.VehicleService`（exported，无权限）
 *  2. 对 IBinderPool 调 transact(1)：writeInterfaceToken("com.visteon.vehicle.sdk.IBinderPool") + writeInt(1)
 *     → 得到 IHvacBinder（BinderCode：HVAC=1；12 是 IVehicleInfoBinder）
 *  3. tx 26 setSeatHeatVentLevel：writeInterfaceToken(D_HVAC)
 *        → writeString(pkg) → writeInt(zone) → writeInt(level) → transact(26)
 *        → reply.readException() → reply.readInt()（0 / 2000 = 成功）
 *     Parcel 顺序为 zone 在前、level 在后
 *  线值换算：写 1=关、2=1档、3=2档、4=3档 → wireOf(display 0..3) = display + 1
 */
object VisteonHvac {

    private const val TAG = "CarTools"

    private const val SVC_PKG = "com.visteon.vehicle.service"
    private const val SVC_CLS = "com.visteon.vehicle.service.VehicleService"
    private const val EXTRA_CLIENT_KEY = "CLIENT_SERVICE_CLASS_KEY"

    private const val D_POOL = "com.visteon.vehicle.sdk.IBinderPool"
    private const val D_HVAC = "com.visteon.vehicle.sdk.hvac.IHvacBinder"

    private const val TX_POOL_QUERY = 1
    private const val CODE_HVAC = 1
    private const val TX_SET_SEAT_HEAT_VENT_LEVEL = 26

    /** ensure() 等待服务绑定的最长时间。 */
    private const val WAIT_MS = 500L
    /** 绑定挂死时的重绑冷却。 */
    private const val REBIND_COOLDOWN_MS = 5000L

    private val lock = Any()

    @Volatile
    private var pool: IBinder? = null

    @Volatile
    private var hvac: IBinder? = null

    @Volatile
    private var connecting = false
    private var connectStartedAt = 0L
    private var connection: ServiceConnection? = null

    // ------------------------------------------------------------------
    // 绑定 + 取 IHvacBinder
    // ------------------------------------------------------------------

    private fun bindLocked(app: Context) {
        if (connecting && SystemClock.elapsedRealtime() - connectStartedAt < REBIND_COOLDOWN_MS) return
        connecting = true
        connectStartedAt = SystemClock.elapsedRealtime()
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                Log.i(TAG, "Visteon 服务已连上（HVAC 通道）：$name")
                pool = service
                hvac = null
                connecting = false
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                Log.w(TAG, "Visteon 服务断开（HVAC 通道）：$name")
                pool = null
                hvac = null
                connecting = false
            }
        }
        connection?.let { old -> runCatching { app.unbindService(old) } }
        connection = conn
        val intent = Intent().apply {
            component = ComponentName(SVC_PKG, SVC_CLS)
            putExtra(EXTRA_CLIENT_KEY, app.packageName + "/" + VisteonHvac::class.java.name)
        }
        val ok = runCatching { app.bindService(intent, conn, Context.BIND_AUTO_CREATE) }
            .onFailure { Log.w(TAG, "bind Visteon 服务（HVAC）抛异常：${it.javaClass.simpleName}: ${it.message}") }
            .getOrDefault(false)
        Log.i(TAG, "bind Visteon 服务（HVAC）：$ok")
        if (!ok) connecting = false
    }

    private fun queryHvac(poolBinder: IBinder): IBinder? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(D_POOL)
            data.writeInt(CODE_HVAC)
            if (!poolBinder.transact(TX_POOL_QUERY, data, reply, 0)) return null
            reply.readException()
            reply.readStrongBinder()
        } catch (t: Throwable) {
            Log.d(TAG, "queryBinder($CODE_HVAC) 失败：${t.javaClass.simpleName}: ${t.message}")
            null
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    /** 已有可用的 IHvacBinder 则直接复用；否则绑定服务并最多等待 500ms。 */
    private fun ensure(context: Context): IBinder? {
        hvac?.let { if (it.isBinderAlive) return it }
        synchronized(lock) {
            hvac?.let { if (it.isBinderAlive) return it }
            val app = context.applicationContext
            if (pool?.isBinderAlive != true) bindLocked(app)
            val deadline = SystemClock.uptimeMillis() + WAIT_MS
            while (true) {
                val p = pool
                if (p != null && p.isBinderAlive) {
                    val h = queryHvac(p)
                    if (h != null) {
                        hvac = h
                        return h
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

    // ------------------------------------------------------------------
    // tx 26 / tx 27
    // ------------------------------------------------------------------

    /** tx 26 setSeatHeatVentLevel：level 是线值（1=关、2=1档、3=2档、4=3档），zone 0=主驾、1=副驾。 */
    fun setSeatHeatVentLevel(context: Context, level: Int, zone: Int = 0): Boolean {
        val binder = ensure(context) ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(D_HVAC)
            data.writeString(context.packageName)
            data.writeInt(zone)
            data.writeInt(level)
            val ok = binder.transact(TX_SET_SEAT_HEAT_VENT_LEVEL, data, reply, 0)
            if (!ok) {
                Log.w(TAG, "setSeatHeatVentLevel(zone=$zone, wire=$level) transact 返回 false")
                return false
            }
            reply.readException()
            val ret = reply.readInt()
            Log.i(TAG, "setSeatHeatVentLevel(zone=$zone, wire=$level) -> ret=$ret")
            // Visteon SDK 返回 2000 表示成功（0 也兼容），不能只看 0
            ret == 0 || ret == 2000
        } catch (t: Throwable) {
            Log.w(TAG, "setSeatHeatVentLevel 失败：${t.javaClass.simpleName}: ${t.message}")
            false
        } finally {
            reply.recycle()
            data.recycle()
        }
    }
}

/**
 * 座椅加热挡位换算与循环切换。
 *   display：0=关、1=1档、2=2档、3=3档
 *   wire   ：1=关、2=1档、3=2档、4=3档（= display + 1）
 */
object SeatHeat {

    fun wireOf(display: Int): Int = display.coerceIn(0, 3) + 1

    /** 设置主驾挡位（显示值 0..3）→ 换算成线值 1..4 写入。 */
    fun setDisplay(context: Context, display: Int, zone: Int = 0): Boolean =
        VisteonHvac.setSeatHeatVentLevel(context, wireOf(display), zone)
}