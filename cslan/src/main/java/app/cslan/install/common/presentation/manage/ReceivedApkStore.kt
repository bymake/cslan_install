package app.cslan.install.common.presentation.manage

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ReceivedApkFile(
    val fileName: String,
    val sizeBytes: Long,
    val lastModified: Long,
)

/** 读取与删除「从电话接收」暂存在 cache/received 下的安装包。 */
object ReceivedApkStore {
    private const val DIR_NAME = "received"

    private fun dir(context: Context): File = File(context.cacheDir, DIR_NAME)

    fun list(context: Context): List<ReceivedApkFile> {
        val files = dir(context).listFiles() ?: return emptyList()
        return files.filter { file ->
            file.isFile &&
                (file.name.endsWith(".apk", ignoreCase = true) ||
                    file.name.endsWith(".apks", ignoreCase = true))
        }.map { file ->
            ReceivedApkFile(
                fileName = file.name,
                sizeBytes = file.length(),
                lastModified = file.lastModified(),
            )
        }
    }

    fun delete(context: Context, fileName: String): Boolean {
        if (fileName.isBlank() || fileName.contains('/') || fileName.contains('\\')) return false
        val file = File(dir(context), fileName)
        return !file.exists() || file.delete()
    }

    fun formatDate(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
}