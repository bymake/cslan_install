package app.pwhs.tv.advanced

import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** 版本检查接口客户端。 */
class AdvancedApi(private val baseUrl: String) {

    class ApiException(message: String) : IOException(message)

    private fun buildUrl(path: String): URL {
        val base = baseUrl.trim().trimEnd('/')
        return URL(base + path)
    }

    fun get(path: String): JSONObject {
        val conn = buildUrl(path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "GET"
            conn.connectTimeout = 6000
            conn.readTimeout = 12000
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
            }.orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull()
            if (code !in 200..299) {
                val msg = json?.optString("error").orEmpty().ifBlank { "HTTP $code" }
                throw ApiException(msg)
            }
            if (json == null) throw ApiException("服务器返回的不是 JSON")
            if (json.has("ok") && !json.optBoolean("ok", true)) {
                throw ApiException(json.optString("error", "请求失败"))
            }
            return json
        } catch (e: ApiException) {
            throw e
        } catch (e: Exception) {
            throw IOException("无法连接 API：${e.message ?: e.javaClass.simpleName}")
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        fun versionPath(packageName: String, versionCode: Long): String {
            val pkg = URLEncoder.encode(packageName, "UTF-8")
            return "/api/app/version?package=$pkg&versionCode=$versionCode"
        }
    }
}