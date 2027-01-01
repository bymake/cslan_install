package app.cslan.install.car.advanced

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.ResultReceiver
import android.os.SystemClock
import android.util.Log

/**
 * 发动机转速读取与座椅加热联动。
 *
 * 转速通过 car_service 的 shell 通道读取：
 *  1. 反射 android.os.ServiceManager.getService("car_service") 获取 IBinder
 *  2. shellGetProperty(0x2141a002)：创建 3 组 pipe，transact(SHELL_COMMAND_TRANSACTION = 0x5F434D44)
 *       writeFileDescriptor(in) ×1、out ×1、err ×1
 *       writeStringArray(["get-property-value", "2141a002", "0"])
 *       writeStrongBinder(null)（ShellCallback 为空）+ ResultReceiver
 *     从 out/err 的 pipe 读取全部输出文本
 *  3. parseInt32(text)：正则 `int32Values:\s*\[([^\]]*)]` → 按逗号切分 → 解析整数
 *  4. 取 a[12]（该属性 25 个 int = 5 槽 × 5 字段：id[0..4] position[5..9] digitalData[10..14]
 *     dynData[15..19] unit[20..24]，12 = 10 + 2 → 第 3 槽 digitalData = 转速 rpm）
 *
 * 联动规则：
 *  每 1000ms 读取一次 rpm；高级页开关开启时：
 *  rpm ≥ 400 且持续 5s → SeatHeat.setDisplay(engineHeatLevel)（1/2/3 档）
 *  开关关闭不执行；转速掉回 < 400（熄火/断电）后允许下一轮通电周期再次触发。
 */
object EngineHeat {

    private const val TAG = "CarTools"

    const val PROP_ENGINE_RPM_VENDOR = 0x2141a002
    private const val RPM_INDEX = 12
    private const val RPM_THRESHOLD = 400f
    private const val HOLD_MS = 5000L

    private const val SHELL_COMMAND_TRANSACTION = 0x5F434D44

    private val INT32_RE = Regex("int32Values:\\s*\\[([^\\]]*)]")

    // ------------------------------------------------------------------
    // 转速
    // ------------------------------------------------------------------

    private fun carServiceBinder(): IBinder? = runCatching {
        val sm = Class.forName("android.os.ServiceManager")
        val m = sm.getMethod("getService", String::class.java)
        m.invoke(null, "car_service") as? IBinder
    }.onFailure {
        Log.w(TAG, "读 car_service binder 失败：${it.javaClass.simpleName}: ${it.message}")
    }.getOrNull()

    /**
     * 走 car_service 的 shellCommand 执行 `cmd car_service <args...>`，返回 stdout+stderr 文本。
     * 3 组 pipe：stdin/stdout/stderr；命令结果由 pipe 返回，ResultReceiver 仅占位。
     */
    private fun shellCarService(args: Array<String>): String? {
        val binder = carServiceBinder() ?: return null
        val inPipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull() ?: return null
        val outPipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull() ?: return null
        val errPipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull() ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            // stdin 立刻 EOF（该命令不读 stdin）
            runCatching { inPipe[1].close() }
            // 直接写入 3 个 fd（不写 interfaceToken）
            try {
                data.writeFileDescriptor(inPipe[0].fileDescriptor)
                data.writeFileDescriptor(outPipe[1].fileDescriptor)
                data.writeFileDescriptor(errPipe[1].fileDescriptor)
                data.writeStringArray(args)
                data.writeStrongBinder(null) // ShellCallback 为空
                val rr = object : ResultReceiver(Handler(Looper.getMainLooper())) {
                    override fun onReceiveResult(resultCode: Int, resultData: Bundle?) = Unit
                }
                rr.writeToParcel(data, 0)
                val ok = binder.transact(SHELL_COMMAND_TRANSACTION, data, reply, 0)
                if (!ok) Log.w(TAG, "car_service shell transact 返回 false")
                runCatching { reply.readException() }
                    .onFailure { Log.w(TAG, "car_service shell reply 异常：${it.javaClass.simpleName}: ${it.message}") }
            } finally {
                // Parcel 会 dup 写入的 fd，必须先回收 data/reply 释放写端，
                // 否则读取 stdout pipe 永远等不到 EOF。
                reply.recycle()
                data.recycle()
            }
            // 关掉本进程持有的写端/无用的读端，读端才能看到 EOF
            runCatching { outPipe[1].close() }
            runCatching { errPipe[1].close() }
            runCatching { inPipe[0].close() }
            val out = readAll(outPipe[0])
            val err = readAll(errPipe[0])
            if (err.isNotBlank()) Log.d(TAG, "car_service shell stderr: ${err.take(300)}")
            return out.ifBlank { err }.takeIf { it.isNotBlank() }
        } catch (t: Throwable) {
            Log.w(TAG, "car_service shell 调用失败：${t.javaClass.simpleName}: ${t.message}")
            runCatching { inPipe[0].close() }; runCatching { inPipe[1].close() }
            runCatching { outPipe[0].close() }; runCatching { outPipe[1].close() }
            runCatching { errPipe[0].close() }; runCatching { errPipe[1].close() }
            return null
        } finally {
            runCatching { inPipe[0].close() }; runCatching { inPipe[1].close() }
            runCatching { outPipe[1].close() }; runCatching { outPipe[0].close() }
            runCatching { errPipe[1].close() }; runCatching { errPipe[0].close() }
        }
    }

    private fun readAll(pfd: ParcelFileDescriptor): String = runCatching {
        ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes().toString(Charsets.UTF_8) }
    }.getOrElse {
        runCatching { pfd.close() }
        ""
    }

    /** 解析 `int32Values: [a, b, c]` → IntArray；找不到返回空数组。 */
    fun parseInt32(text: String): IntArray {
        val m = INT32_RE.find(text) ?: return IntArray(0)
        return m.groupValues[1].split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .toIntArray()
    }

    /** cmd car_service get-property-value 0x2141a002 0 → int[25]。读不到返回空数组。 */
    fun readInts(prop: Int, area: Int = 0): IntArray {
        val hex = String.format("%x", prop)
        val text = shellCarService(arrayOf("get-property-value", hex, area.toString()))
            ?: return IntArray(0)
        val arr = parseInt32(text)
        if (arr.isEmpty()) {
            Log.d(TAG, "readInts(0x$hex) 未解析到 int32Values，原始输出=${text.take(200).replace("\n", " ⏎ ")}")
        }
        return arr
    }

    /** 发动机转速（rpm）：a[12]；读不到返回 null。 */
    fun readRpm(): Float? {
        val a = readInts(PROP_ENGINE_RPM_VENDOR)
        val v = a.getOrNull(RPM_INDEX) ?: return null
        return v.toFloat()
    }

    // ------------------------------------------------------------------
    // 联动：每 1s 轮询一次（由保活服务的后台线程驱动）
    // 主驾 zone=0、副驾 zone=1，各自独立开关/档位/点火周期状态
    // ------------------------------------------------------------------

    private class SeatLatch {
        var sinceMs = 0L
        var appliedThisRun = false
        fun reset() {
            sinceMs = 0L
            appliedThisRun = false
        }
    }

    private val driverLatch = SeatLatch()
    private val passengerLatch = SeatLatch()

    /** 保活服务每秒调一次。 */
    fun pollOnce(context: Context) {
        val driverOn = AdvancedPrefs.engineHeatEnabled(context)
        val passengerOn = AdvancedPrefs.passengerEngineHeatEnabled(context)
        if (!driverOn && !passengerOn) {
            if (driverLatch.sinceMs != 0L || passengerLatch.sinceMs != 0L) {
                Log.i(TAG, "座椅加热联动开关已关闭，重置")
            }
            driverLatch.reset()
            passengerLatch.reset()
            return
        }
        val rpm = readRpm()
        val now = SystemClock.elapsedRealtime()
        pollSeat(context, rpm, now, driverOn, 0, "主驾", driverLatch)
        pollSeat(context, rpm, now, passengerOn, 1, "副驾", passengerLatch)
    }

    private fun pollSeat(
        context: Context,
        rpm: Float?,
        now: Long,
        enabled: Boolean,
        zone: Int,
        label: String,
        latch: SeatLatch,
    ) {
        if (!enabled) {
            if (latch.sinceMs != 0L) Log.i(TAG, "${label}座椅加热联动开关已关闭，重置")
            latch.reset()
            return
        }
        if (rpm == null || rpm < RPM_THRESHOLD) {
            if (latch.sinceMs != 0L) {
                Log.i(TAG, "转速 $rpm < ${RPM_THRESHOLD.toInt()}，通电周期结束，重置${label}座椅加热联动")
            }
            latch.reset()
            return
        }
        if (latch.sinceMs == 0L) {
            latch.sinceMs = now
            Log.i(TAG, "${label} rpm ${rpm.toInt()}, heat in ${HOLD_MS / 1000}s")
            return
        }
        if (!latch.appliedThisRun && now - latch.sinceMs >= HOLD_MS) {
            latch.appliedThisRun = true
            val level = if (zone == 0) AdvancedPrefs.engineHeatLevel(context)
            else AdvancedPrefs.passengerEngineHeatLevel(context)
            Log.i(TAG, applySeat(context, rpm, zone, label, level))
        }
    }

    /** 转速保持 5 秒 → 打开对应座位配置的 1/2/3 档，返回写日志用的一行结果。 */
    fun applySeat(context: Context, rpm: Float, zone: Int, label: String, levelRaw: Int): String {
        val level = levelRaw.coerceIn(1, 3)
        val ok = SeatHeat.setDisplay(context, level, zone = zone)
        return "转速 ${rpm.toInt()} 保持 ${HOLD_MS / 1000} 秒，打开${label}座椅加热 ${level}档（联动车机开关）${if (ok) "成功" else "失败"}"
    }
}