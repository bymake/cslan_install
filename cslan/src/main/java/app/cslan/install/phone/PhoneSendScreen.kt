package app.cslan.install.phone

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.cslan.install.R
import app.cslan.install.formatSize
import app.cslan.install.common.ui.components.AppleButtonSurface
import app.cslan.install.common.ui.components.CompactPageHeader
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private sealed interface UploadUiResult {
    data class Success(val fileName: String) : UploadUiResult
    data class Failure(val message: String) : UploadUiResult
}

/**
 * Phone-mode first tab: scan a receiver QR code or pick a nearby TV / car device and send an APK
 * to it over the local network. The phone itself does not expose any local install entry here.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun PhoneSendScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val discoveredDevices by remember {
        DeviceDiscovery.discover(context.applicationContext)
    }.collectAsState(initial = emptyList())

    var target by remember { mutableStateOf<DeviceTarget?>(null) }
    var connecting by remember { mutableStateOf(false) }
    var connectError by remember { mutableStateOf<String?>(null) }
    var showManualDialog by remember { mutableStateOf(false) }
    var manualError by remember { mutableStateOf<String?>(null) }

    var uploading by remember { mutableStateOf(false) }
    var uploadProgress by remember { mutableIntStateOf(0) }
    var uploadedBytes by remember { mutableStateOf(0L) }
    var totalBytes by remember { mutableStateOf(-1L) }
    var currentFileName by remember { mutableStateOf("") }
    var uploadResult by remember { mutableStateOf<UploadUiResult?>(null) }

    fun resetUploadState() {
        uploading = false
        uploadProgress = 0
        uploadedBytes = 0L
        totalBytes = -1L
        currentFileName = ""
        uploadResult = null
    }

    fun connectTo(rawInput: String, displayName: String = "", ipCode: String = "", fromManual: Boolean = false) {
        if (connecting) return
        connecting = true
        connectError = null
        if (fromManual) manualError = null
        scope.launch {
            when (val result = DeviceConnector.connect(rawInput, displayName, ipCode)) {
                is DeviceConnectResult.Connected -> {
                    resetUploadState()
                    target = result.target
                    connecting = false
                    connectError = null
                    manualError = null
                    showManualDialog = false
                }
                DeviceConnectResult.InvalidInput -> {
                    connecting = false
                    val message = context.getString(R.string.phone_send_invalid_input)
                    if (fromManual) manualError = message else connectError = message
                }
                DeviceConnectResult.Unreachable -> {
                    connecting = false
                    val message = context.getString(R.string.phone_send_connect_failed)
                    if (fromManual) manualError = message else connectError = message
                }
            }
        }
    }

    fun selectDiscovered(device: DiscoveredDevice) {
        if (connecting || uploading) return
        resetUploadState()
        connectError = null
        target = DeviceTarget(
            host = device.host,
            port = device.port,
            token = device.token,
            label = device.name,
            ipCode = device.ipCode,
        )
    }

    fun disconnect() {
        if (uploading) return
        val previous = target
        target = null
        connectError = null
        manualError = null
        connecting = false
        resetUploadState()
        if (previous != null) {
            scope.launch { DeviceConnector.notifyDisconnect(previous) }
        }
    }

    fun startUpload(device: DeviceTarget, uri: Uri) {
        val name = queryDisplayName(context, uri)
        currentFileName = name
        uploading = true
        uploadProgress = 0
        uploadedBytes = 0L
        totalBytes = -1L
        uploadResult = null
        scope.launch {
            val result = DeviceConnector.upload(context, device, uri, name) { copied, total, percent ->
                scope.launch(Dispatchers.Main.immediate) {
                    uploadedBytes = copied
                    totalBytes = total
                    uploadProgress = percent
                }
            }
            uploading = false
            uploadResult = when (result) {
                DeviceConnector.UploadResult.Success -> UploadUiResult.Success(name)
                is DeviceConnector.UploadResult.Failure -> UploadUiResult.Failure(result.message)
            }
        }
    }

    val apkLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val device = target
        if (uri != null && device != null) startUpload(device, uri)
    }
    val fallbackApkLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val device = target
        if (uri != null && device != null) startUpload(device, uri)
    }

    fun pickApk() {
        val device = target ?: return
        if (uploading) return
        uploadResult = null
        val launched = runCatching { apkLauncher.launch(arrayOf("*/*")) }.isSuccess
        if (!launched) {
            val fallback = runCatching { fallbackApkLauncher.launch("*/*") }.isSuccess
            if (!fallback) {
                Toast.makeText(context, context.getString(R.string.phone_send_no_file_picker), Toast.LENGTH_SHORT).show()
            }
        }
    }

    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val contents = result.contents?.trim().orEmpty()
        if (contents.isNotEmpty()) connectTo(contents, fromManual = false)
    }

    fun launchScanner() {
        val launched = runCatching {
            scanLauncher.launch(
                ScanOptions()
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setPrompt(context.getString(R.string.phone_send_scan_prompt))
                    .setBeepEnabled(false)
                    .setOrientationLocked(true)
                    .setCaptureActivity(PhoneScannerActivity::class.java)
            )
        }.isSuccess
        if (!launched) {
            Toast.makeText(context, context.getString(R.string.phone_send_no_camera), Toast.LENGTH_SHORT).show()
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchScanner()
        } else {
            Toast.makeText(context, context.getString(R.string.phone_send_camera_permission), Toast.LENGTH_SHORT).show()
        }
    }

    fun requestScan() {
        if (connecting) return
        connectError = null
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
            Toast.makeText(context, context.getString(R.string.phone_send_no_camera), Toast.LENGTH_SHORT).show()
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            launchScanner()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // Keep the receiver's "device connected" card alive while this phone stays connected.
    LaunchedEffect(target) {
        val device = target ?: return@LaunchedEffect
        while (isActive) {
            DeviceConnector.ping(device)
            delay(2500)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 16.dp),
    ) {
        CompactPageHeader(title = stringResource(R.string.phone_send_title))
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(top = 4.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val device = target
            if (device == null) {
                SendHomeContent(
                    devices = discoveredDevices,
                    connecting = connecting,
                    connectError = connectError,
                    onScan = ::requestScan,
                    onManual = {
                        if (!connecting) {
                            manualError = null
                            showManualDialog = true
                        }
                    },
                    onSelectDevice = ::selectDiscovered,
                )
            } else {
                ConnectedDeviceContent(
                    target = device,
                    uploading = uploading,
                    uploadProgress = uploadProgress,
                    uploadedBytes = uploadedBytes,
                    totalBytes = totalBytes,
                    fileName = currentFileName,
                    result = uploadResult,
                    onPickApk = ::pickApk,
                    onDisconnect = ::disconnect,
                )
            }
        }
    }

    if (showManualDialog) {
        ManualConnectDialog(
            connecting = connecting,
            error = manualError,
            onInputChanged = { manualError = null },
            onDismiss = {
                if (!connecting) {
                    showManualDialog = false
                    manualError = null
                }
            },
            onConnect = { input -> connectTo(input, fromManual = true) },
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SendHomeContent(
    devices: List<DiscoveredDevice>,
    connecting: Boolean,
    connectError: String?,
    onScan: () -> Unit,
    onManual: () -> Unit,
    onSelectDevice: (DiscoveredDevice) -> Unit,
) {
    val cs = MaterialTheme.colorScheme

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(cs.surfaceVariant.copy(alpha = 0.35f))
            .padding(horizontal = 16.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(cs.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.QrCodeScanner,
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(25.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.phone_send_scan_title),
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, lineHeight = 19.sp),
            fontWeight = FontWeight.Bold,
            color = cs.onSurface,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.phone_send_scan_subtitle),
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp, lineHeight = 15.sp),
            color = cs.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(14.dp))
        AppleButtonSurface(
            onClick = onScan,
            enabled = !connecting,
            primary = true,
            modifier = Modifier.fillMaxWidth().height(42.dp),
            shape = RoundedCornerShape(13.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.QrCodeScanner,
                    contentDescription = null,
                    tint = cs.onPrimary,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.phone_send_scan_btn),
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, lineHeight = 16.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onPrimary,
                )
            }
        }
    }

    if (connecting) {
        InlineStatusCard(
            text = stringResource(R.string.phone_send_connecting),
            showSpinner = true,
        )
    }
    if (connectError != null) {
        InlineErrorCard(text = connectError)
    }

    Text(
        text = stringResource(R.string.phone_send_nearby_title),
        style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp, lineHeight = 15.sp),
        fontWeight = FontWeight.SemiBold,
        color = cs.primary,
        modifier = Modifier.padding(top = 2.dp, start = 2.dp),
    )

    if (devices.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(cs.surfaceVariant.copy(alpha = 0.30f))
                .padding(horizontal = 12.dp, vertical = 11.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    color = cs.primary,
                    strokeWidth = 1.8.dp,
                )
                Spacer(Modifier.width(9.dp))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.phone_send_searching),
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp, lineHeight = 15.sp),
                        color = cs.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.phone_send_nearby_empty),
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.5.sp, lineHeight = 14.sp),
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            devices.forEach { device ->
                DiscoveredDeviceRow(
                    device = device,
                    enabled = !connecting,
                    onClick = { onSelectDevice(device) },
                )
            }
        }
    }

    AppleButtonSurface(
        onClick = onManual,
        enabled = !connecting,
        primary = false,
        modifier = Modifier.fillMaxWidth().height(38.dp),
        shape = RoundedCornerShape(13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.phone_send_manual_btn),
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp, lineHeight = 15.sp),
            fontWeight = FontWeight.SemiBold,
            color = cs.onSurface,
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun DiscoveredDeviceRow(
    device: DiscoveredDevice,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val subtitle = buildString {
        append(device.host).append(':').append(device.port)
        if (device.ipCode.isNotBlank()) append(" · ").append(device.ipCode)
    }
    AppleButtonSurface(
        onClick = onClick,
        enabled = enabled,
        primary = false,
        modifier = Modifier.fillMaxWidth().height(46.dp),
        shape = RoundedCornerShape(13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Rounded.Tv,
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(19.dp),
            )
            Spacer(Modifier.width(9.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = device.name.ifBlank { device.host },
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.5.sp, lineHeight = 15.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.5.sp, lineHeight = 13.sp),
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ConnectedDeviceContent(
    target: DeviceTarget,
    uploading: Boolean,
    uploadProgress: Int,
    uploadedBytes: Long,
    totalBytes: Long,
    fileName: String,
    result: UploadUiResult?,
    onPickApk: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current

    // Device identity card
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(cs.primaryContainer.copy(alpha = 0.35f))
            .padding(horizontal = 14.dp, vertical = 13.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(cs.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Tv,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF22C55E)),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = stringResource(R.string.phone_send_connected_title),
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.5.sp, lineHeight = 14.sp),
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface,
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = target.displayName,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.5.sp, lineHeight = 15.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = cs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (target.label.isNotBlank() && target.label != target.host) {
                    Text(
                        text = target.address,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.5.sp, lineHeight = 13.sp),
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }
    }

    when {
        uploading -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(cs.surfaceVariant.copy(alpha = 0.32f))
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.UploadFile,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(19.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.phone_send_uploading),
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp, lineHeight = 15.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                        )
                        Text(
                            text = fileName,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.5.sp, lineHeight = 13.sp),
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = "$uploadProgress%",
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.5.sp, lineHeight = 15.sp),
                        fontWeight = FontWeight.Bold,
                        color = cs.primary,
                    )
                }
                LinearProgressIndicator(
                    progress = { (uploadProgress / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                    color = cs.primary,
                    trackColor = cs.onSurface.copy(alpha = 0.12f),
                )
                val uploadedLabel = formatSize(context, uploadedBytes).ifBlank { "0 B" }
                val totalLabel = if (totalBytes > 0L) formatSize(context, totalBytes) else "…"
                Text(
                    text = "$uploadedLabel / $totalLabel",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.5.sp, lineHeight = 13.sp),
                    color = cs.onSurfaceVariant,
                )
            }
        }

        result is UploadUiResult.Success -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(cs.primaryContainer.copy(alpha = 0.35f))
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(cs.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.phone_send_success_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, lineHeight = 19.sp),
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = result.fileName,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 14.sp),
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = stringResource(R.string.phone_send_success_subtitle),
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp, lineHeight = 15.sp),
                    color = cs.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            AppleButtonSurface(
                onClick = onPickApk,
                primary = true,
                modifier = Modifier.fillMaxWidth().height(42.dp),
                shape = RoundedCornerShape(13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.phone_send_send_another),
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, lineHeight = 16.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onPrimary,
                )
            }
            AppleButtonSurface(
                onClick = onDisconnect,
                primary = false,
                modifier = Modifier.fillMaxWidth().height(38.dp),
                shape = RoundedCornerShape(13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.phone_send_done),
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp, lineHeight = 15.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )
            }
        }

        result is UploadUiResult.Failure -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(cs.errorContainer.copy(alpha = 0.55f))
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = cs.error,
                    modifier = Modifier.size(28.dp),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.phone_send_error_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp, lineHeight = 18.sp),
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface,
                )
                Spacer(Modifier.height(3.dp))
                if (fileName.isNotBlank()) {
                    Text(
                        text = fileName,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 14.sp),
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = result.message,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp, lineHeight = 15.sp),
                    color = cs.error,
                    textAlign = TextAlign.Center,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AppleButtonSurface(
                onClick = onPickApk,
                primary = true,
                modifier = Modifier.fillMaxWidth().height(42.dp),
                shape = RoundedCornerShape(13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.phone_send_retry),
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, lineHeight = 16.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onPrimary,
                )
            }
            AppleButtonSurface(
                onClick = onDisconnect,
                primary = false,
                modifier = Modifier.fillMaxWidth().height(38.dp),
                shape = RoundedCornerShape(13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.phone_send_disconnect),
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp, lineHeight = 15.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )
            }
        }

        else -> {
            Text(
                text = stringResource(R.string.phone_send_connected_subtitle),
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp, lineHeight = 15.sp),
                color = cs.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
            AppleButtonSurface(
                onClick = onPickApk,
                primary = true,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.UploadFile,
                        contentDescription = null,
                        tint = cs.onPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = stringResource(R.string.phone_send_choose_apk),
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, lineHeight = 16.sp),
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onPrimary,
                    )
                }
            }
            AppleButtonSurface(
                onClick = onDisconnect,
                primary = false,
                modifier = Modifier.fillMaxWidth().height(38.dp),
                shape = RoundedCornerShape(13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.LinkOff,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.phone_send_disconnect),
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp, lineHeight = 15.sp),
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun InlineStatusCard(text: String, showSpinner: Boolean) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(cs.surfaceVariant.copy(alpha = 0.32f))
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showSpinner) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    color = cs.primary,
                    strokeWidth = 1.8.dp,
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp, lineHeight = 15.sp),
                color = cs.onSurface,
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun InlineErrorCard(text: String) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(cs.errorContainer.copy(alpha = 0.55f))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = cs.error,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp, lineHeight = 15.sp),
            color = cs.onSurface,
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ManualConnectDialog(
    connecting: Boolean,
    error: String?,
    onInputChanged: () -> Unit,
    onDismiss: () -> Unit,
    onConnect: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var input by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val shape = RoundedCornerShape(20.dp)

    LaunchedEffect(Unit) {
        delay(150)
        runCatching { focusRequester.requestFocus() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(cs.surface)
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.phone_send_manual_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, lineHeight = 19.sp),
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface,
                )
                Text(
                    text = stringResource(R.string.phone_send_manual_hint),
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp, lineHeight = 15.sp),
                    color = cs.onSurfaceVariant,
                )
                val fieldShape = RoundedCornerShape(12.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .clip(fieldShape)
                        .background(cs.onSurface.copy(alpha = 0.05f))
                        .border(1.dp, cs.onSurface.copy(alpha = 0.15f), fieldShape)
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (input.isEmpty()) {
                        Text(
                            text = stringResource(R.string.phone_send_manual_placeholder),
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp, lineHeight = 15.sp),
                            color = cs.onSurfaceVariant,
                        )
                    }
                    BasicTextField(
                        value = input,
                        onValueChange = {
                            if (!connecting) {
                                input = it
                                onInputChanged()
                            }
                        },
                        singleLine = true,
                        enabled = !connecting,
                        textStyle = TextStyle(
                            color = cs.onSurface,
                            fontSize = 12.sp,
                            lineHeight = 15.sp,
                        ),
                        cursorBrush = SolidColor(cs.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (!connecting && input.isNotBlank()) onConnect(input)
                            }
                        ),
                        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                    )
                }
                if (error != null) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 14.sp),
                        color = cs.error,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppleButtonSurface(
                        onClick = onDismiss,
                        enabled = !connecting,
                        primary = false,
                        modifier = Modifier.weight(1f).height(38.dp),
                        shape = RoundedCornerShape(12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.phone_send_cancel),
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp, lineHeight = 15.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                        )
                    }
                    AppleButtonSurface(
                        onClick = { if (input.isNotBlank()) onConnect(input) },
                        enabled = !connecting && input.isNotBlank(),
                        primary = true,
                        modifier = Modifier.weight(1f).height(38.dp),
                        shape = RoundedCornerShape(12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (connecting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    color = cs.onPrimary,
                                    strokeWidth = 1.5.dp,
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                text = stringResource(
                                    if (connecting) R.string.phone_send_connecting else R.string.phone_send_connect
                                ),
                                style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp, lineHeight = 15.sp),
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onPrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx != -1) return cursor.getString(idx) ?: "app.apk"
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "app.apk"
}