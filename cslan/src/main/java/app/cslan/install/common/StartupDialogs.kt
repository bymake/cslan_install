package app.cslan.install.common

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import app.cslan.install.BuildConfig
import app.cslan.install.car.advanced.AppUpdater
import app.cslan.install.common.ui.components.AppleButtonSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val STARTUP_PREFS = "startup_prompts"
private const val KEY_IGNORED_UPDATE_CODE = "ignored_update_code"
private const val KEY_DISMISSED_NOTICE_ID = "dismissed_notice_id"

/**
 * 软件打开后的启动弹窗：
 * 1. 检测到新版本：显示版本号与更新内容，提供「忽略 / 升级」；
 * 2. 服务端 /api/app/notice 有通知：显示标题、正文与「确定」。
 *
 * 忽略的版本号、已确认的通知 ID 会保存在本地，同一个版本/同一条通知不会反复打扰；
 * 服务端更换通知 ID 后会再次弹出。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun StartupDialogs() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences(STARTUP_PREFS, Context.MODE_PRIVATE) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var updateInfo by remember { mutableStateOf<AppUpdater.VersionInfo?>(null) }
    var noticeInfo by remember { mutableStateOf<AppUpdater.NoticeInfo?>(null) }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0) }
    var message by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        // 等启动图淡出后再检查，避免弹窗盖在启动图上。
        delay(1600)
        val currentVersionCode = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
        }.getOrNull()?.takeIf { it > 0L } ?: BuildConfig.VERSION_CODE.toLong()

        val (versionResult, noticeResult) = coroutineScope {
            val versionTask = async(Dispatchers.IO) {
                runCatching { AppUpdater.checkVersion(context.packageName, currentVersionCode) }
            }
            val noticeTask = async(Dispatchers.IO) {
                runCatching { AppUpdater.checkNotice(context.packageName) }
            }
            versionTask.await() to noticeTask.await()
        }

        val info = versionResult.getOrNull()
        if (info != null && AppUpdater.isNewer(info, currentVersionCode)) {
            val ignoredCode = prefs.getLong(KEY_IGNORED_UPDATE_CODE, 0L)
            if (info.versionCode > ignoredCode) updateInfo = info
        }

        val notice = noticeResult.getOrNull()
        if (notice != null && notice.isValid) {
            val dismissedId = prefs.getString(KEY_DISMISSED_NOTICE_ID, "").orEmpty()
            if (notice.effectiveId != dismissedId) noticeInfo = notice
        }
    }

    val update = updateInfo
    if (update != null) {
        UpdatePromptDialog(
            info = update,
            downloading = downloading,
            progress = progress,
            message = message,
            onIgnore = {
                if (!downloading) {
                    prefs.edit().putLong(KEY_IGNORED_UPDATE_CODE, update.versionCode).apply()
                    updateInfo = null
                }
            },
            onUpgrade = {
                if (downloading) return@UpdatePromptDialog
                downloading = true
                progress = 0
                message = ""
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        runCatching {
                            AppUpdater.downloadApk(context, update.downloadUrl) { p ->
                                mainHandler.post { progress = p }
                            }
                        }
                    }
                    downloading = false
                    val file = res.getOrNull()
                    if (file != null) {
                        val opened = AppUpdater.installApk(context, file)
                        if (opened) {
                            updateInfo = null
                        } else {
                            message = "请允许“安装未知应用”后重新点击升级"
                        }
                    } else {
                        message = "下载失败：${res.exceptionOrNull()?.message ?: "网络异常"}"
                    }
                }
            },
        )
        return
    }

    val notice = noticeInfo
    if (notice != null && notice.isValid) {
        NoticePromptDialog(
            info = notice,
            onConfirm = {
                prefs.edit().putString(KEY_DISMISSED_NOTICE_ID, notice.effectiveId).apply()
                noticeInfo = null
            },
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun UpdatePromptDialog(
    info: AppUpdater.VersionInfo,
    downloading: Boolean,
    progress: Int,
    message: String,
    onIgnore: () -> Unit,
    onUpgrade: () -> Unit,
) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .widthIn(max = 430.dp)
                .fillMaxWidth(),
            shape = RoundedCornerShape(26.dp),
            colors = SurfaceDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
        ) {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 24.dp)) {
                Text(
                    text = "发现新版本",
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 21.sp, lineHeight = 27.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "版本号 ${info.versionName}",
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 16.sp, lineHeight = 22.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    text = info.changelog.ifBlank { "优化体验并修复已知问题" },
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 21.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState()),
                )
                if (downloading) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "正在下载更新 $progress%",
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else if (message.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 19.sp),
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(22.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    AppleButtonSurface(
                        onClick = onIgnore,
                        primary = false,
                        enabled = !downloading,
                        modifier = Modifier.weight(1f).height(52.dp),
                        shape = RoundedCornerShape(15.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "忽略",
                            style = MaterialTheme.typography.titleSmall.copy(fontSize = 17.sp, lineHeight = 22.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    AppleButtonSurface(
                        onClick = onUpgrade,
                        primary = true,
                        enabled = !downloading,
                        modifier = Modifier.weight(1f).height(52.dp),
                        shape = RoundedCornerShape(15.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (downloading) "下载中 $progress%" else "升级",
                            style = MaterialTheme.typography.titleSmall.copy(fontSize = 17.sp, lineHeight = 22.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun NoticePromptDialog(
    info: AppUpdater.NoticeInfo,
    onConfirm: () -> Unit,
) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .widthIn(max = 430.dp)
                .fillMaxWidth(),
            shape = RoundedCornerShape(26.dp),
            colors = SurfaceDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
        ) {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 24.dp)) {
                Text(
                    text = info.title.ifBlank { "通知" },
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 21.sp, lineHeight = 27.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (info.content.isNotBlank()) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = info.content,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 22.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                }
                Spacer(Modifier.height(24.dp))
                AppleButtonSurface(
                    onClick = onConfirm,
                    primary = true,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(15.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "确定",
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 17.sp, lineHeight = 22.sp),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        }
    }
}
