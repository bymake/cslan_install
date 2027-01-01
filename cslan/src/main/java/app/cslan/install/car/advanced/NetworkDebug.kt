package app.cslan.install.car.advanced

import android.content.Context
import android.provider.Settings
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.io.FileDescriptor
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.Collections

/**
 * 网络调试：手动开启/关闭本机车机的网络 ADB（adbd TCP 5555）。
 *
 * 该车机 adbd 只监听 IPv6 通配地址 [::]:5555，且系统的 IPv4 5555 端口不可用（连接会被丢弃）。
 * 这里在应用进程内补一个本地转发：监听 IPv4 0.0.0.0:5557，转发到 [::1]:5555，界面展示 5557。
 * 转发线程挂在 [AdvancedKeepAliveService] 所在进程里，随“网络调试”开关启停。
 */
object NetworkDebug {
    private const val TAG = "CarTools"
    private const val ADB_PORT = 5555
    private const val PROXY_PORT = 5557
    private const val IPV6_LOOPBACK = "::1"

    private val proxyLock = Any()
    @Volatile
    private var proxy: Ipv4AdbProxy? = null

    /** 开/关网络调试；返回“开启时 IPv4 转发端口是否真实可连 / 关闭时是否执行成功”。 */
    fun apply(context: Context, enabled: Boolean): Boolean {
        val app = context.applicationContext
        val resolver = app.contentResolver
        if (enabled) {
            val previous = runCatching { Settings.Global.getInt(resolver, Settings.Global.ADB_ENABLED, 0) }
                .getOrDefault(0)
            if (AdvancedPrefs.networkDebugPrevAdbEnabled(app) == null) {
                AdvancedPrefs.setNetworkDebugPrevAdbEnabled(app, previous)
            }
            // 旧实现里 putInt 和 setprop 是分开容错的：没有 WRITE_SECURE_SETTINGS 时 putInt 会失败，
            // 但仍然要继续 setprop 打开 5555，不能因为前者失败就中断整个网络调试。
            runCatching { Settings.Global.putInt(resolver, Settings.Global.ADB_ENABLED, 1) }
                .onFailure { Log.w(TAG, "设置 ADB_ENABLED 失败：${it.javaClass.simpleName}: ${it.message}") }
            execShell("setprop persist.adb.tcp.port $ADB_PORT; setprop service.adb.tcp.port $ADB_PORT; setprop ctl.restart adbd")
            val listening = waitUntilListening()
            val proxyReady = if (listening) ensureProxy(app) else false
            // 转发线程依赖应用进程存活，拉起前台保活服务把进程兜住。
            runCatching { AdvancedKeepAliveService.start(app) }
            val ipv4Ready = listening && (proxyReady || isIpv4Listening())
            Log.i(TAG, "网络调试已开启：adbd TCP $ADB_PORT，监听=$listening，IPv4转发=$proxyReady（端口 $PROXY_PORT），IPv4可连=$ipv4Ready")
            return ipv4Ready
        } else {
            stopProxy()
            val previous = AdvancedPrefs.networkDebugPrevAdbEnabled(app)
            if (previous != null) {
                runCatching { Settings.Global.putInt(resolver, Settings.Global.ADB_ENABLED, previous) }
                    .onFailure { Log.w(TAG, "恢复 ADB_ENABLED 失败：${it.javaClass.simpleName}: ${it.message}") }
                AdvancedPrefs.setNetworkDebugPrevAdbEnabled(app, null)
            }
            execShell("setprop persist.adb.tcp.port -1; setprop service.adb.tcp.port -1; setprop ctl.restart adbd")
            if (!AdvancedPrefs.keepAliveNeeded(app)) {
                runCatching { AdvancedKeepAliveService.stop(app) }
            }
            Log.i(TAG, "网络调试已关闭：已撤销 adbd TCP $ADB_PORT 并停止 IPv4 转发")
            return true
        }
    }

    /** 按持久化开关同步 IPv4 转发（保活服务启动/运行期间调用）。 */
    fun syncProxy(context: Context) {
        if (AdvancedPrefs.networkDebugEnabled(context.applicationContext)) {
            ensureProxy(context.applicationContext)
        } else {
            stopProxy()
        }
    }

    /** 启动 IPv4 -> IPv6 转发；若转发已在运行直接返回 true。 */
    fun ensureProxy(context: Context): Boolean {
        if (!isListening()) {
            Log.w(TAG, "IPv4 转发未启动：adbd 尚未监听 $ADB_PORT")
            return false
        }
        if (isIpv4Listening()) return true
        synchronized(proxyLock) {
            val current = proxy
            if (current != null && current.isRunning) return true
            val started = Ipv4AdbProxy()
            if (started.start()) {
                proxy = started
                return true
            }
            // 端口可能刚被其他进程占用，再确认一次 IPv4 是否可连。
            return isIpv4Listening()
        }
    }

    fun stopProxy() {
        synchronized(proxyLock) {
            val current = proxy ?: return
            proxy = null
            current.stop()
        }
    }

    private fun canConnect(host: String, port: Int, timeoutMs: Int = 300): Boolean = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress(InetAddress.getByName(host), port), timeoutMs)
            true
        }
    }.getOrDefault(false)

    /** adbd 是否已经在监听（该车机只监听 IPv6 ::1，同时兼容已双栈的设备）。 */
    fun isListening(): Boolean = canConnect(IPV6_LOOPBACK, ADB_PORT) || canConnect("127.0.0.1", ADB_PORT)

    /** IPv4 转发端口 5557 是否可连接（由应用转发层提供）。 */
    fun isIpv4Listening(): Boolean = canConnect("127.0.0.1", PROXY_PORT)

    /** 等待 adbd 重启后 5555 真正开始监听（最多 3 秒）。 */
    fun waitUntilListening(timeoutMs: Long = 3000L): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (isListening()) return true
            runCatching { Thread.sleep(150L) }
        }
        return isListening()
    }

    /** 本机当前联网 IPv4（优先 wlan / eth），用于展示 ADB 连接地址。 */
    fun localIpv4(): String {
        return runCatching {
            val candidates = mutableListOf<Pair<Int, String>>()
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching ""
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name.lowercase()
                val priority = when {
                    name.startsWith("wlan") || name.startsWith("en") || name.startsWith("eth") -> 0
                    name.startsWith("rmnet") || name.startsWith("ap") || name.startsWith("swlan") -> 1
                    else -> 2
                }
                for (addr in nif.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        candidates.add(priority to (addr.hostAddress ?: ""))
                    }
                }
            }
            candidates.filter { it.second.isNotBlank() }.minByOrNull { it.first }?.second ?: ""
        }.getOrDefault("")
    }

    /** 返回 "IP:5557"，未拿到本机 IP 时为空串。 */
    fun endpoint(): String {
        val ip = localIpv4()
        return if (ip.isBlank()) "" else "$ip:$PROXY_PORT"
    }

    private fun execShell(command: String) {
        val process = Runtime.getRuntime().exec(arrayOf("sh", "-c", command))
        process.waitFor()
    }

    /**
     * IPv4 0.0.0.0:5557 -> IPv6 [::1]:5555 的透明 TCP 转发。
     *
     * Android 的 Java ServerSocket 默认会创建 AF_INET6 双栈 socket，和 adbd 的 [::]:5555 冲突；
     * 这里直接用 Os.socket(AF_INET) 创建纯 IPv4 监听 socket，再转发到 adbd 的 IPv6 回环。
     */
    private class Ipv4AdbProxy {
        @Volatile
        private var running = false
        private var serverFd: FileDescriptor? = null
        private var acceptThread: Thread? = null
        private val fds = Collections.synchronizedSet(mutableSetOf<FileDescriptor>())

        val isRunning: Boolean
            get() = running && serverFd != null

        fun start(): Boolean {
            var fd: FileDescriptor? = null
            return try {
                fd = Os.socket(OsConstants.AF_INET, OsConstants.SOCK_STREAM, 0)
                Os.setsockoptInt(fd, OsConstants.SOL_SOCKET, OsConstants.SO_REUSEADDR, 1)
                val bindAddr = InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0))
                Os.bind(fd, InetSocketAddress(bindAddr, PROXY_PORT))
                Os.listen(fd, 16)
                serverFd = fd
                running = true
                acceptThread = Thread({ acceptLoop(fd) }, "adb-ipv4-proxy").apply {
                    isDaemon = true
                    start()
                }
                Log.i(TAG, "IPv4→IPv6 ADB 转发已启动：0.0.0.0:$PROXY_PORT -> [$IPV6_LOOPBACK]:$ADB_PORT")
                true
            } catch (t: Throwable) {
                running = false
                fd?.let { closeFd(it) }
                serverFd = null
                Log.w(TAG, "IPv4→IPv6 ADB 转发启动失败：${t.javaClass.simpleName}: ${t.message}")
                false
            }
        }

        private fun acceptLoop(listenFd: FileDescriptor) {
            while (running) {
                val client = try {
                    Os.accept(listenFd, null)
                } catch (e: ErrnoException) {
                    if (running) Log.w(TAG, "IPv4 转发 accept 失败：errno=${e.errno} ${e.message}")
                    break
                } catch (t: Throwable) {
                    if (running) Log.w(TAG, "IPv4 转发 accept 异常：${t.javaClass.simpleName}: ${t.message}")
                    break
                }
                fds.add(client)
                try {
                    Thread({ bridge(client) }, "adb-ipv4-conn").apply {
                        isDaemon = true
                        start()
                    }
                } catch (t: Throwable) {
                    fds.remove(client)
                    closeFd(client)
                    Log.w(TAG, "创建 IPv4 转发连接线程失败：${t.javaClass.simpleName}: ${t.message}")
                }
            }
        }

        private fun bridge(client: FileDescriptor) {
            var upstream: FileDescriptor? = null
            try {
                val up = Os.socket(OsConstants.AF_INET6, OsConstants.SOCK_STREAM, 0)
                upstream = up
                fds.add(up)
                Os.connect(up, InetSocketAddress(InetAddress.getByName(IPV6_LOOPBACK), ADB_PORT))
                runCatching { Os.setsockoptInt(up, OsConstants.IPPROTO_TCP, OsConstants.TCP_NODELAY, 1) }
                runCatching { Os.setsockoptInt(client, OsConstants.IPPROTO_TCP, OsConstants.TCP_NODELAY, 1) }
                Thread({
                    try {
                        pump(up, client)
                    } catch (_: Throwable) {
                    } finally {
                        closeFd(client)
                        closeFd(up)
                        fds.remove(client)
                        fds.remove(up)
                    }
                }, "adb-ipv4-up").apply {
                    isDaemon = true
                    start()
                }
                pump(client, up)
            } catch (_: Throwable) {
                // 对端关闭或链路中断均直接结束当前连接，不影响监听线程。
            } finally {
                closeFd(client)
                upstream?.let { closeFd(it) }
                fds.remove(client)
                upstream?.let { fds.remove(it) }
            }
        }

        private fun pump(src: FileDescriptor, dst: FileDescriptor) {
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = try {
                    Os.read(src, buf, 0, buf.size)
                } catch (e: ErrnoException) {
                    if (e.errno == OsConstants.EINTR) continue
                    break
                } catch (_: Throwable) {
                    break
                }
                if (n <= 0) break
                var off = 0
                while (off < n) {
                    val w = try {
                        Os.write(dst, buf, off, n - off)
                    } catch (e: ErrnoException) {
                        if (e.errno == OsConstants.EINTR) continue
                        return
                    } catch (_: Throwable) {
                        return
                    }
                    if (w <= 0) return
                    off += w
                }
            }
        }

        private fun closeFd(fd: FileDescriptor) {
            runCatching { Os.close(fd) }
        }

        fun stop() {
            running = false
            serverFd?.let { closeFd(it) }
            serverFd = null
            acceptThread?.interrupt()
            acceptThread = null
            val active = synchronized(fds) { fds.toList() }
            for (fd in active) closeFd(fd)
            fds.clear()
            Log.i(TAG, "IPv4→IPv6 ADB 转发已停止")
        }
    }
}
