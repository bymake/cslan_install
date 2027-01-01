package app.cslan.install.car.advanced

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import app.cslan.install.BuildConfig
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** 版本检查 + 下载更新包 + 拉起系统安装。 */
object AppUpdater {
    /** 版本服务地址编译期由渠道 flavor 写入 BuildConfig。 */
    val VERSION_API_BASE_URL: String = BuildConfig.VERSION_API_BASE_URL

    data class NoticeInfo(
        val enabled: Boolean,
        val id: String,
        val title: String,
        val content: String,
    ) {
        val effectiveId: String
            get() = id.ifBlank { "${title}|${content}".hashCode().toString() }
        val isValid: Boolean
            get() = enabled && (title.isNotBlank() || content.isNotBlank())
    }

    data class VersionInfo(
        val versionName: String,
        val versionCode: Long,
        val downloadUrl: String,
        val changelog: String,
        val packageName: String,
    )

    fun checkVersion(packageName: String, versionCode: Long): VersionInfo {
        val apiPackage = BuildConfig.VERSION_API_PACKAGE.ifBlank { packageName }
        val path = AdvancedApi.versionPath(apiPackage, versionCode) + apiChannelSuffix()
        val json = AdvancedApi(VERSION_API_BASE_URL).get(path)
        return parse(json)
    }

    /** 拉取服务端下发的通知；按包名区分渠道，无通知时返回 enabled=false。 */
    fun checkNotice(packageName: String): NoticeInfo {
        val apiPackage = BuildConfig.VERSION_API_PACKAGE.ifBlank { packageName }
        val pkg = java.net.URLEncoder.encode(apiPackage, "UTF-8")
        val json = AdvancedApi(VERSION_API_BASE_URL).get("/api/app/notice?package=$pkg${apiChannelSuffix()}", auth = false)
        return parseNotice(json)
    }

    private fun apiChannelSuffix(): String {
        val channel = BuildConfig.VERSION_API_CHANNEL.trim()
        if (channel.isEmpty()) return ""
        return "&channel=${java.net.URLEncoder.encode(channel, "UTF-8")}"
    }

    private fun parseNotice(json: JSONObject): NoticeInfo = NoticeInfo(
        enabled = json.optBoolean("enabled", false),
        id = json.optString("id").trim(),
        title = json.optString("title").trim(),
        content = json.optString("content").trim().ifBlank { json.optString("message").trim() },
    )

    private fun parse(json: JSONObject): VersionInfo = VersionInfo(
        versionName = json.optString("versionName"),
        versionCode = json.optLong("versionCode"),
        downloadUrl = json.optString("downloadUrl"),
        changelog = json.optString("changelog"),
        packageName = json.optString("packageName"),
    )

    fun isNewer(info: VersionInfo, currentVersionCode: Long): Boolean =
        info.versionCode > currentVersionCode && info.downloadUrl.isNotBlank()

    fun downloadApk(context: Context, url: String, onProgress: (Int) -> Unit): File {
        val dir = File(context.cacheDir, "update").apply { mkdirs() }
        val target = File(dir, "update.apk")
        val tmp = File(dir, "update.apk.part")
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 20000
            instanceFollowRedirects = true
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("下载失败：HTTP $code")
            val total = conn.contentLengthLong
            tmp.outputStream().use { out ->
                conn.inputStream.use { input ->
                    val buf = ByteArray(64 * 1024)
                    var readTotal = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        readTotal += n
                        if (total > 0) {
                            onProgress(((readTotal * 100) / total).toInt().coerceIn(0, 100))
                        }
                    }
                }
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            onProgress(100)
            return target
        } finally {
            conn.disconnect()
        }
    }

    /** 调起系统安装器；未授权“安装未知应用”时先跳到授权页。 */
    fun installApk(context: Context, apk: File): Boolean {
        if (!context.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updatefile", apk)
        // 本应用的 MainActivity 注册了 APK 的 VIEW intent-filter，隐式 ACTION_VIEW 会被自己接住，
        // 导致点击更新后只回到主界面、不弹系统安装器。这里显式指定其他安装器组件。
        val intent = resolveSystemInstaller(context, uri) ?: return false
        return runCatching {
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.clipData = ClipData.newRawUri("apk", uri)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun resolveSystemInstaller(context: Context, uri: Uri): Intent? {
        val mime = "application/vnd.android.package-archive"
        val pm = context.packageManager
        for (action in listOf(Intent.ACTION_VIEW, Intent.ACTION_INSTALL_PACKAGE)) {
            val probe = Intent(action).setDataAndType(Uri.parse("content://probe/base.apk"), mime)
            val preferred = runCatching {
                pm.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY)
            }.getOrDefault(emptyList())
            val candidates = preferred.ifEmpty {
                runCatching { pm.queryIntentActivities(probe, 0) }.getOrDefault(emptyList())
            }.asSequence()
                .filter { it.activityInfo != null }
                .filter { it.activityInfo.packageName != context.packageName }
                .filter { it.activityInfo.exported && it.activityInfo.enabled }
                .sortedBy {
                    if (it.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0) 0 else 1
                }
                .toList()
            val target = candidates.firstOrNull() ?: continue
            return Intent(action).apply {
                component = ComponentName(target.activityInfo.packageName, target.activityInfo.name)
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        return null
    }
}