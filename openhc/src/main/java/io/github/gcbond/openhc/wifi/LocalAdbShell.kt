package io.github.gcbond.openhc.wifi

import android.content.Context
import android.util.Log
import io.github.gcbond.openhc.core.common.adb.AdbClient
import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * 经车机本机网络 ADB（127.0.0.1:5555）以 shell 身份执行一条任意命令，复用 OpenHC 已经生成/授权的 ADB 钥匙。
 *
 * 与 [LocalAdbRunner] 的区别：不按 helper 协议解析输出，直接把 shell 命令返回；[ask] 为真时第一次会发公钥，
 * 车机上弹「允许调试吗」，车主点允许后钥匙被保存，后续可以静默执行。
 */
fun runLocalAdbShell(
    context: Context,
    command: String,
    ask: Boolean,
    tag: String = "LocalAdbShell",
): AdbSwitchResult {
    val app = context.applicationContext
    val keys = try {
        LocalAdbRunner.loadKeys(app)
    } catch (e: Exception) {
        Log.w(tag, "ADB 钥匙读不了：${e.javaClass.simpleName}")
        return AdbSwitchResult.FAILED
    }

    fun open(): Socket? {
        val socket = Socket()
        return try {
            socket.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 5555), 2_000)
            socket
        } catch (e: IOException) {
            socket.close()
            null
        }
    }

    fun runOn(socket: Socket, mayAsk: Boolean, handshakeMillis: Int): AdbSwitchResult = try {
        socket.tcpNoDelay = true
        socket.soTimeout = handshakeMillis
        val client = AdbClient(
            BufferedInputStream(socket.getInputStream()),
            socket.getOutputStream(),
            keys,
            "OpenHC",
        )
        when (client.connect(mayAsk)) {
            AdbClient.Access.READY -> {
                socket.soTimeout = 20_000
                val out = client.shell(command)
                Log.i(tag, "本机 ADB shell 已完成：${out.take(160)}")
                AdbSwitchResult.DONE
            }
            AdbClient.Access.NOT_APPROVED -> AdbSwitchResult.NOT_APPROVED
            AdbClient.Access.TLS_ONLY -> AdbSwitchResult.TLS_ONLY
            AdbClient.Access.FAILED -> AdbSwitchResult.FAILED
        }
    } catch (e: IOException) {
        Log.w(tag, "本机 ADB shell 失败：${e.javaClass.simpleName}: ${e.message}")
        AdbSwitchResult.FAILED
    }

    if (!ask) {
        val socket = open() ?: return AdbSwitchResult.ADB_OFF
        return socket.use { runOn(it, mayAsk = false, handshakeMillis = 8_000) }
    }

    val prompt = open() ?: return AdbSwitchResult.ADB_OFF
    try {
        val first = runOn(prompt, mayAsk = true, handshakeMillis = 3_000)
        if (first != AdbSwitchResult.NOT_APPROVED) return first
        Log.i(tag, "已请求车机调试授权，等待车主点「允许」")
        val deadline = System.currentTimeMillis() + 60_000L
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(2_000L)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return AdbSwitchResult.FAILED
            }
            val socket = open() ?: continue
            val result = socket.use { runOn(it, mayAsk = false, handshakeMillis = 8_000) }
            if (result != AdbSwitchResult.NOT_APPROVED) return result
        }
        return AdbSwitchResult.NOT_APPROVED
    } finally {
        prompt.close()
    }
}
