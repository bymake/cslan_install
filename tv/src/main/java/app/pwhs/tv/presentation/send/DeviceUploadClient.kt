package app.pwhs.tv.presentation.send

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import app.pwhs.core.receiver.IpEncoder
import app.pwhs.core.receiver.LanAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** A TV or car receiver accepting APK uploads. */
data class DeviceTarget(
    val host: String,
    val port: Int,
    val token: String = "",
    val label: String = "",
    val ipCode: String = "",
) {
    val displayName: String get() = label.ifBlank { host }
    val address: String get() = "$host:$port"

    fun uploadUrl(): String = buildString {
        append("http://").append(host).append(':').append(port).append("/upload")
        if (token.isNotBlank()) append("?token=").append(token)
    }

    fun pingUrl(): String = "http://$host:$port/ping"
    fun disconnectUrl(): String = "http://$host:$port/disconnect"
}

sealed interface DeviceConnectResult {
    data class Connected(val target: DeviceTarget) : DeviceConnectResult
    data object InvalidInput : DeviceConnectResult
    data object Unreachable : DeviceConnectResult
}

/** Connects to a scanned QR / manual code / IP and uploads APKs over the local network. */
object DeviceConnector {

    private val candidatePorts = listOf(8787, 8788, 8789, 8790, 8791, 8792)

    private data class ParsedInput(
        val host: String,
        val port: Int?,
        val token: String,
    )

    private fun userAgent(): String =
        "${Build.MANUFACTURER} ${Build.MODEL} (Universal Installer App)"

    suspend fun connect(
        rawInput: String,
        displayName: String = "",
        ipCode: String = "",
    ): DeviceConnectResult = withContext(Dispatchers.IO) {
        val parsed = parseInput(rawInput) ?: return@withContext DeviceConnectResult.InvalidInput
        val ports = buildList {
            parsed.port?.let { add(it) }
            candidatePorts.forEach { if (it != parsed.port) add(it) }
        }.distinct()
        for (port in ports) {
            if (pingHost(parsed.host, port)) {
                return@withContext DeviceConnectResult.Connected(
                    DeviceTarget(
                        host = parsed.host,
                        port = port,
                        token = parsed.token,
                        label = displayName,
                        ipCode = ipCode,
                    )
                )
            }
        }
        DeviceConnectResult.Unreachable
    }

    private fun parseInput(raw: String): ParsedInput? {
        val text = raw.trim()
        if (text.isBlank()) return null

        if (text.contains("://")) {
            val uri = runCatching { Uri.parse(text) }.getOrNull() ?: return null
            val host = uri.host?.trim('[', ']')?.takeIf { isValidHost(it) } ?: return null
            return ParsedInput(
                host = host,
                port = uri.port.takeIf { it in 1..65535 },
                token = uri.getQueryParameter("token").orEmpty(),
            )
        }

        if (text.length == 4 && text.all { it.isLetter() }) {
            val ip = IpEncoder.decode(text, LanAddress.siteLocalIpv4()) ?: return null
            return ParsedInput(host = ip, port = null, token = "")
        }

        val hostPart: String
        val portPart: String?
        if (text.count { it == ':' } == 1) {
            hostPart = text.substringBefore(':')
            portPart = text.substringAfter(':')
        } else {
            hostPart = text
            portPart = null
        }
        val host = hostPart.trim('[', ']').takeIf { isValidHost(it) } ?: return null
        val port = when {
            portPart == null -> null
            else -> portPart.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        }
        return ParsedInput(host = host, port = port, token = "")
    }

    private val ipv4Regex = Regex(
        "^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$"
    )

    private fun isValidHost(host: String): Boolean {
        if (host.isBlank()) return false
        return host.equals("localhost", ignoreCase = true) ||
            host.endsWith(".local", ignoreCase = true) ||
            ipv4Regex.matches(host)
    }

    suspend fun ping(target: DeviceTarget): Boolean = withContext(Dispatchers.IO) {
        pingHost(target.host, target.port)
    }

    private fun pingHost(host: String, port: Int): Boolean = runCatching {
        val conn = URL("http://$host:$port/ping").openConnection() as HttpURLConnection
        conn.connectTimeout = 1500
        conn.readTimeout = 1500
        conn.setRequestProperty("User-Agent", userAgent())
        val code = conn.responseCode
        val body = if (code == 200) {
            conn.inputStream.bufferedReader().use { it.readText().trim() }
        } else {
            ""
        }
        conn.disconnect()
        code == 200 && (body == "pong" || body.isEmpty())
    }.getOrDefault(false)

    suspend fun notifyDisconnect(target: DeviceTarget) = withContext(Dispatchers.IO) {
        runCatching {
            val conn = URL(target.disconnectUrl()).openConnection() as HttpURLConnection
            conn.connectTimeout = 1500
            conn.readTimeout = 1500
            conn.setRequestProperty("User-Agent", userAgent())
            conn.responseCode
            conn.disconnect()
        }
    }

    sealed interface UploadResult {
        data object Success : UploadResult
        data class Failure(val message: String) : UploadResult
    }

    /**
     * Streams the selected APK as multipart/form-data so large files do not sit in memory.
     */
    suspend fun upload(
        context: Context,
        target: DeviceTarget,
        apk: Uri,
        fileName: String,
        onProgress: ((bytesUploaded: Long, totalBytes: Long, percent: Int) -> Unit)? = null,
    ): UploadResult = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val size = runCatching {
            resolver.query(apk, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx != -1) cursor.getLong(idx) else null
                } else {
                    null
                }
            }
        }.getOrNull() ?: runCatching {
            resolver.openAssetFileDescriptor(apk, "r")?.use { it.length }
        }.getOrNull()?.takeIf { it >= 0 } ?: -1L

        val boundary = "----uitv${System.currentTimeMillis()}"
        val crlf = "\r\n"
        val preamble = buildString {
            append("--").append(boundary).append(crlf)
            append("Content-Disposition: form-data; name=\"apk\"; filename=\"")
                .append(fileName.replace("\"", "_"))
                .append("\"").append(crlf)
            append("Content-Type: application/octet-stream").append(crlf).append(crlf)
        }.toByteArray(Charsets.UTF_8)
        val epilogue = "$crlf--$boundary--$crlf".toByteArray(Charsets.UTF_8)
        val totalLength = if (size >= 0) {
            preamble.size.toLong() + size + epilogue.size.toLong()
        } else {
            -1L
        }

        try {
            val conn = (URL(target.uploadUrl()).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 10_000
                readTimeout = 120_000
                setRequestProperty("User-Agent", userAgent())
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                if (totalLength >= 0) {
                    setFixedLengthStreamingMode(totalLength)
                } else {
                    setChunkedStreamingMode(64 * 1024)
                }
            }
            DataOutputStream(conn.outputStream).use { out ->
                out.write(preamble)
                val input = resolver.openInputStream(apk)
                    ?: return@withContext UploadResult.Failure("Could not read the selected file")
                input.use { stream ->
                    val buffer = ByteArray(32 * 1024)
                    var bytesCopied = 0L
                    var lastProgressMs = 0L
                    var read: Int
                    while (stream.read(buffer).also { read = it } >= 0) {
                        out.write(buffer, 0, read)
                        bytesCopied += read
                        val now = System.currentTimeMillis()
                        if (now - lastProgressMs > 100L || bytesCopied == size) {
                            lastProgressMs = now
                            val percent = if (size > 0) {
                                ((bytesCopied * 100) / size).toInt().coerceIn(0, 100)
                            } else {
                                0
                            }
                            onProgress?.invoke(bytesCopied, size, percent)
                        }
                    }
                }
                out.write(epilogue)
                out.flush()
            }
            val code = conn.responseCode
            if (code in 200..299) {
                runCatching { conn.inputStream.use { it.readBytes() } }
                conn.disconnect()
                UploadResult.Success
            } else {
                val errorBody = runCatching {
                    conn.errorStream?.bufferedReader()?.use { it.readText().trim() }
                }.getOrNull().orEmpty()
                conn.disconnect()
                UploadResult.Failure(
                    if (errorBody.isBlank()) "Device rejected upload (HTTP $code)"
                    else errorBody.take(180)
                )
            }
        } catch (t: Throwable) {
            UploadResult.Failure(t.message ?: "Upload failed")
        }
    }
}