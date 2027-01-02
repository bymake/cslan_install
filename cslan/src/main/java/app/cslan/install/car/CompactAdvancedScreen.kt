package app.cslan.install.car

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.cslan.install.car.advanced.AdvancedKeepAliveService
import app.cslan.install.car.advanced.AdvancedPrefs
import app.cslan.install.car.advanced.CarPlayTakeover
import app.cslan.install.car.advanced.CarToolsNotificationListener
import app.cslan.install.car.advanced.SECURE_ENABLED_NOTIFICATION_LISTENERS
import app.cslan.install.car.advanced.MediaKeyDispatcher
import app.cslan.install.car.advanced.NetworkDebug
import app.cslan.install.car.advanced.QuickSidebar
import app.cslan.install.car.advanced.WheelCustomApp
import app.cslan.install.car.advanced.WheelKeyAccessibilityService
import app.cslan.install.common.ui.components.AppleButtonSurface
import app.cslan.install.common.ui.components.CompactPageHeader
import app.cslan.install.common.ui.components.TouchSwitch
import io.github.gcbond.openhc.wifi.AdbSwitchResult
import io.github.gcbond.openhc.wifi.runLocalAdbShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 竖屏「高级」页。
 * - 方向盘媒体键、按键映射与自启动配置
 * - 转速联动主驾/副驾座椅加热
 * - 系统后台保活、网络调试、CarPlay 接管、HiCar 开关
 */

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun CompactAdvancedScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    // 功能 01：方向盘
    val initialKeyChannelOn = WheelKeyAccessibilityService.isEnabled(context)
    var keyChannelOn by remember { mutableStateOf(initialKeyChannelOn) }
    val initialTakeover = AdvancedPrefs.mediaTakeover(context) && initialKeyChannelOn
    var mediaTakeover by remember { mutableStateOf(initialTakeover) }
    val forwardEnabled by remember { mutableStateOf(AdvancedPrefs.forwardEnabled(context)) }
    var customForwardEnabled by remember { mutableStateOf(AdvancedPrefs.customForwardEnabled(context) && initialTakeover) }
    var customTarget by remember { mutableStateOf(AdvancedPrefs.customTarget(context)) }
    var customAppPackage by remember { mutableStateOf(WheelCustomApp.selectedPackage(context)) }
    var customAppLabel by remember {
        mutableStateOf(
            AdvancedPrefs.customAppLabel(context).ifBlank {
                WheelCustomApp.labelForPackage(context, customAppPackage)
            },
        )
    }
    // 微信键映射（188）：开关开启且已选应用时映射到目标应用；关闭时不参与原有微信键逻辑
    val storedWeChatTarget = AdvancedPrefs.wechatTarget(context)
    var wechatForwardEnabled by remember {
        mutableStateOf(AdvancedPrefs.wechatForwardEnabled(context) && initialTakeover)
    }
    var wechatTarget by remember { mutableStateOf(storedWeChatTarget) }
    var wechatAppPackage by remember {
        mutableStateOf(
            AdvancedPrefs.wechatAppPackage(context).ifBlank {
                if (storedWeChatTarget.startsWith("pkg:")) storedWeChatTarget.removePrefix("pkg:").trim() else ""
            },
        )
    }
    var wechatAppLabel by remember {
        mutableStateOf(
            AdvancedPrefs.wechatAppLabel(context).ifBlank {
                WheelCustomApp.labelForPackage(context, wechatAppPackage)
            },
        )
    }
    // 应用选择弹窗：null=关闭，"custom"=*键映射，"wechat"=微信键映射，"autostart"=自启动
    var pickerMode by remember { mutableStateOf<String?>(null) }
    var userApps by remember { mutableStateOf<List<WheelCustomApp.AppEntry>>(emptyList()) }
    var userAppsLoaded by remember { mutableStateOf(false) }

    // 功能 02：座椅加热 —— 转速≥400 保持 5 秒自动开启主驾/副驾座椅加热（1/2/3 档），各自独立开关与档位
    var engineHeatEnabled by remember { mutableStateOf(AdvancedPrefs.engineHeatEnabled(context)) }
    var engineHeatLevel by remember { mutableStateOf(AdvancedPrefs.engineHeatLevel(context).coerceIn(1, 3)) }
    var passengerHeatEnabled by remember { mutableStateOf(AdvancedPrefs.passengerEngineHeatEnabled(context)) }
    var passengerHeatLevel by remember { mutableStateOf(AdvancedPrefs.passengerEngineHeatLevel(context).coerceIn(1, 3)) }
    fun persistSeatLink() {
        AdvancedPrefs.saveSeat(
            context,
            engineHeatEnabled,
            engineHeatLevel,
            AdvancedPrefs.tempLinkEnabled(context),
            AdvancedPrefs.tempThreshold(context),
        )
    }
    fun persistPassengerSeat() {
        AdvancedPrefs.savePassengerSeat(context, passengerHeatEnabled, passengerHeatLevel)
    }

    // 功能 03：自启动（可添加多行；每行：选择应用 / 应用名称 / 滑动开关 / 删除）
    var autoStartRules by remember { mutableStateOf(AdvancedPrefs.autoStartRules(context)) }
    var autoPickerIndex by remember { mutableStateOf(-1) }
    fun persistAutoStart() {
        AdvancedPrefs.saveAutoStartRules(context, autoStartRules)
    }

    // 后台保活
    var backgroundEnabled by remember { mutableStateOf(AdvancedPrefs.backgroundEnabled(context)) }
    val notificationManager = remember { context.getSystemService(NotificationManager::class.java) }
    var notificationsAllowed by remember {
        mutableStateOf(notificationManager?.areNotificationsEnabled() ?: true)
    }
    // 快捷操作（悬浮侧边栏）：需要 SYSTEM_ALERT_WINDOW
    var quickActionsEnabled by remember { mutableStateOf(AdvancedPrefs.quickActionsEnabled(context)) }
    var overlayAllowed by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            notificationsAllowed = notificationManager?.areNotificationsEnabled() ?: true
            val allowed = Settings.canDrawOverlays(context)
            overlayAllowed = allowed
            if (quickActionsEnabled) {
                if (allowed) {
                    QuickSidebar.apply(context)
                } else {
                    QuickSidebar.shutdown()
                }
            }
            delay(1500)
        }
    }
    // 网络调试：手动开启本机 adbd TCP 5555
    var networkDebugEnabled by remember { mutableStateOf(AdvancedPrefs.networkDebugEnabled(context)) }
    // 接管支持：状态由无障碍按键通道真实状态决定；不支持时点开关自动走本机网络 ADB 授权
    var takeoverSupportEnabled by remember { mutableStateOf(AdvancedPrefs.takeoverSupportEnabled(context)) }
    var takeoverAttempting by remember { mutableStateOf(false) }
    // CarPlay 接管：透明 Activity 占住任务栈，倒车退出后恢复原车 CarPlay 焦点
    var carPlayTakeoverEnabled by remember { mutableStateOf(AdvancedPrefs.carPlayTakeoverEnabled(context)) }
    // HiCar（内置 OpenHC）：系统下方的滑动开关；只开关 HiCar，不自动跳转界面
    var hiCarEnabled by remember { mutableStateOf(AdvancedPrefs.hiCarEnabled(context)) }
    var networkDebugEndpoint by remember { mutableStateOf(NetworkDebug.endpoint()) }

    fun friendlyError(err: Throwable?): String =
        err?.message.orEmpty().ifBlank { err?.javaClass?.simpleName ?: "未知错误" }

    fun waitForTakeoverChannel(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (WheelKeyAccessibilityService.isEnabled(context)) return true
            runCatching { Thread.sleep(150L) }
        }
        return WheelKeyAccessibilityService.isEnabled(context)
    }

    fun buildAccessibilityShellCommand(): String {
        val comp = ComponentName(context, WheelKeyAccessibilityService::class.java)
        val flat = comp.flattenToString()
        val short = comp.flattenToShortString()
        val full = "${context.packageName}/${WheelKeyAccessibilityService::class.java.name}"
        val cur = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull().orEmpty()
        val parts = cur.split(':')
            .filter { it.isNotBlank() && it != "null" && it != flat && it != short && it != full }
            .toMutableList()
        parts.add(flat)
        val value = parts.joinToString(":")
        val escaped = "'" + value.replace("'", "'\\''") + "'"

        // 通知使用权同样由接管支持一次性补齐：MediaSession 需要它才能读取活动播放器
        val listenerComp = CarToolsNotificationListener.componentName(context)
        val listenerFlat = listenerComp.flattenToString()
        val listenerShort = listenerComp.flattenToShortString()
        val listenerFull =
            "${context.packageName}/${CarToolsNotificationListener::class.java.name}"
        val listenerCur = runCatching {
            Settings.Secure.getString(context.contentResolver, SECURE_ENABLED_NOTIFICATION_LISTENERS)
        }.getOrNull().orEmpty()
        val listenerParts = listenerCur.split(':')
            .filter {
                it.isNotBlank() && it != "null" &&
                    it != listenerFlat && it != listenerShort && it != listenerFull
            }
            .toMutableList()
        listenerParts.add(listenerFlat)
        val listenerValue = listenerParts.joinToString(":")
        val listenerEscaped = "'" + listenerValue.replace("'", "'\\''") + "'"

        return buildString {
            append("cmd notification allow_listener ")
            append(listenerFlat)
            append("; settings put secure enabled_notification_listeners ")
            append(listenerEscaped)
            append("; settings put secure enabled_accessibility_services ")
            append(escaped)
            append("; settings put secure accessibility_enabled 1")
        }
    }

    fun acquireTakeoverSupport() {
        if (takeoverAttempting) return
        takeoverAttempting = true
        scope.launch {
            val prevNetwork = AdvancedPrefs.networkDebugEnabled(context)
            var usedNetwork = false
            var failure = ""
            var ok = false
            message = "正在获取接管支持…"

            // 1) 已拿到 WRITE_SECURE_SETTINGS 时直接写系统设置，不需要网络 ADB
            val direct = withContext(Dispatchers.IO) {
                val listenerOk = runCatching {
                    CarToolsNotificationListener.ensureEnabled(context)
                }.getOrDefault(false)
                val ensured = runCatching {
                    WheelKeyAccessibilityService.ensureEnabled(context)
                }.getOrDefault(false)
                android.util.Log.i(
                    "CarTools",
                    "接管支持直写：通知使用权=$listenerOk 无障碍=$ensured",
                )
                if (ensured) waitForTakeoverChannel(2500) else false
            }
            if (direct) {
                ok = true
            } else {
                // 2) 没有写系统设置权限时，自动开本机网络调试，经 OpenHC 同一把 ADB 钥匙以 shell 身份授权
                val netReady = withContext(Dispatchers.IO) {
                    // 先落盘再 apply：保活服务/转发依赖 network_debug_enabled 保持常驻；失败则回滚
                    AdvancedPrefs.setNetworkDebugEnabled(context, true)
                    val ready = runCatching { NetworkDebug.apply(context, true) }.getOrDefault(false)
                    if (!ready) AdvancedPrefs.setNetworkDebugEnabled(context, false)
                    ready
                }
                if (netReady) {
                    usedNetwork = true
                    networkDebugEnabled = true
                    networkDebugEndpoint = NetworkDebug.endpoint()
                    message = "正在连接本机网络调试，请在车机上点击「允许调试」…"
                    val result = withContext(Dispatchers.IO) {
                        runLocalAdbShell(context, buildAccessibilityShellCommand(), ask = true, tag = "TakeoverSupport")
                    }
                    when (result) {
                        AdbSwitchResult.DONE -> {
                            ok = withContext(Dispatchers.IO) { waitForTakeoverChannel(8000) }
                            if (!ok) failure = "已执行授权命令，但无障碍服务未连接"
                        }
                        AdbSwitchResult.NOT_APPROVED ->
                            failure = "未授权调试：请在车机上点击「允许调试」后重试"
                        AdbSwitchResult.ADB_OFF ->
                            failure = "网络调试端口未就绪"
                        AdbSwitchResult.TLS_ONLY ->
                            failure = "车机只支持加密无线调试，无法自动授权"
                        AdbSwitchResult.FAILED ->
                            failure = "本机 ADB 执行失败"
                        else -> failure = "本机 ADB 执行失败：$result"
                    }
                } else {
                    failure = "网络调试启动失败，无法自动获取接管支持"
                }
                // 网络调试原先是关闭的，授权结束（无论成功失败）自动恢复关闭，并同步界面状态
                if (usedNetwork && !prevNetwork) {
                    withContext(Dispatchers.IO) {
                        AdvancedPrefs.setNetworkDebugEnabled(context, false)
                        runCatching { NetworkDebug.apply(context, false) }
                    }
                    networkDebugEnabled = false
                    networkDebugEndpoint = ""
                }
            }

            if (ok) {
                keyChannelOn = true
                takeoverSupportEnabled = true
                AdvancedPrefs.setTakeoverSupportEnabled(context, true)
                runCatching { AdvancedKeepAliveService.start(context) }
                message = "接管支持已开启"
            } else {
                message = failure.ifBlank { "接管支持获取失败" }
            }
            takeoverAttempting = false
        }
    }

    fun persistWheel() {
        AdvancedPrefs.saveWheel(
            context, mediaTakeover, forwardEnabled,
            wechatForwardEnabled, wechatTarget,
            customForwardEnabled, customTarget,
        )
        // 星号键映射开启时把原车 WHEELFUN 改为不会拉起蓝牙电话的模式，关闭时恢复
        WheelCustomApp.scheduleWheelModeSync(context)
    }

    // 从系统无障碍设置返回或权限被关闭时，实时同步按键通道状态
    LaunchedEffect(Unit) {
        while (true) {
            val enabled = WheelKeyAccessibilityService.isEnabled(context)
            if (enabled != keyChannelOn) {
                keyChannelOn = enabled
                if (!enabled) {
                    mediaTakeover = false
                    customForwardEnabled = false
                    wechatForwardEnabled = false
                } else {
                    mediaTakeover = AdvancedPrefs.mediaTakeover(context)
                    customForwardEnabled = AdvancedPrefs.customForwardEnabled(context)
                    wechatForwardEnabled = AdvancedPrefs.wechatForwardEnabled(context)
                }
            }
            delay(1000)
        }
    }

    fun runAction(label: String, block: () -> String) {
        if (busy) return
        scope.launch {
            busy = true
            message = "$label…"
            val result = withContext(Dispatchers.IO) { runCatching { block() } }
            busy = false
            val err = result.exceptionOrNull()
            message = if (err != null) "$label 失败：${friendlyError(err)}" else result.getOrNull().orEmpty()
        }
    }

    LaunchedEffect(message, busy) {
        if (message.isBlank() || busy) return@LaunchedEffect
        delay(if (isErrorText(message)) 5000L else 2500L)
        message = ""
    }
    // 从系统无障碍页返回后自动复核按键通道状态（用户点了"详情页/设置页"回来就能看到结果）
    LaunchedEffect(Unit) {
        while (true) {
            val enabled = WheelKeyAccessibilityService.isEnabled(context)
            keyChannelOn = enabled
            if (!enabled) {
                mediaTakeover = false
                customForwardEnabled = false
                wechatForwardEnabled = false
            }
            networkDebugEndpoint = if (networkDebugEnabled) NetworkDebug.endpoint() else ""
            delay(2000)
        }
    }

    // 打开应用选择弹窗时加载用户级应用列表
    LaunchedEffect(pickerMode) {
        if (pickerMode != null) {
            userAppsLoaded = false
            userApps = withContext(Dispatchers.IO) {
                runCatching { WheelCustomApp.listUserApps(context) }.getOrDefault(emptyList())
            }
            userAppsLoaded = true
        }
    }

    pickerMode?.let { mode ->
        val pickerSelected = when (mode) {
            "autostart" -> autoStartRules.getOrNull(autoPickerIndex)?.packageName.orEmpty()
            "wechat" -> wechatAppPackage
            else -> customAppPackage
        }
        AppPickerDialog(
            apps = userApps,
            loaded = userAppsLoaded,
            selectedPackage = pickerSelected,
            title = when (mode) {
                "autostart" -> "选择自启动应用"
                "wechat" -> "选择微信键映射应用"
                else -> "选择星号键映射应用"
            },
            subtitle = when (mode) {
                "autostart" -> "仅显示用户安装的应用；开机自动打开该应用"
                "wechat" -> "仅显示用户安装的应用；微信键映射开启后按 188 微信键打开该应用"
                else -> "仅显示用户安装的应用；选择后按方向盘星号键打开该应用"
            },
            onSelect = { app ->
                when (mode) {
                    "autostart" -> {
                        val idx = autoPickerIndex
                        if (idx in autoStartRules.indices) {
                            autoStartRules = autoStartRules.toMutableList().also {
                                it[idx] = it[idx].copy(packageName = app.packageName, label = app.label)
                            }
                            persistAutoStart()
                            message = "自启动应用已设为：${app.label}"
                        }
                    }
                    "wechat" -> {
                        wechatAppPackage = app.packageName
                        wechatAppLabel = app.label
                        wechatTarget = "pkg:${app.packageName}"
                        AdvancedPrefs.saveWeChatApp(context, app.packageName, app.label)
                        persistWheel()
                        message = "微信键映射已设为：${app.label}"
                    }
                    else -> {
                        customAppPackage = app.packageName
                        customAppLabel = app.label
                        val channelOn = WheelKeyAccessibilityService.isEnabled(context)
                        keyChannelOn = channelOn
                        val ready = channelOn && mediaTakeover
                        customForwardEnabled = ready
                        customTarget = "pkg:${app.packageName}"
                        AdvancedPrefs.saveCustomApp(context, app.packageName, app.label)
                        persistWheel()
                        message = when {
                            ready -> "星号键映射已设为：${app.label}（按方向盘星号键打开）"
                            !mediaTakeover -> "星号键映射已设为：${app.label}（请先开启接管媒体键）"
                            else -> "星号键映射已设为：${app.label}（按键通道未开启，未启用转发）"
                        }
                    }
                }
                pickerMode = null
                autoPickerIndex = -1
            },
            onDismiss = {
                pickerMode = null
                autoPickerIndex = -1
            },
        )
    }

    val mappingSwitchEnabled = mediaTakeover && keyChannelOn
    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 14.dp),
        ) {
            CompactPageHeader(
                title = "高级",
                suffix = "剩余${AdvancedGate.remainingDays(context)}天",
            )
            LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 2.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { SectionTitle(code = "01", title = "方向盘") }
            item {
                SectionCard("媒体键与快捷键") {
                    SwitchRow("接管媒体键", mediaTakeover) {
                        val channelOn = WheelKeyAccessibilityService.isEnabled(context)
                        keyChannelOn = channelOn
                        if (it && (!channelOn || !takeoverSupportEnabled)) {
                            // 没有无障碍权限 / 接管支持：滑一下先亮起，随后弹回关闭，不允许停留在开启态
                            mediaTakeover = true
                            message = if (!takeoverSupportEnabled) "请先开启接管支持，再开启接管媒体键"
                            else "按键通道未开启，无法开启接管：请先开启无障碍权限"
                            scope.launch {
                                delay(260)
                                mediaTakeover = false
                            }
                            WheelKeyAccessibilityService.requestResync()
                            return@SwitchRow
                        }
                        mediaTakeover = it
                        persistWheel() // commit 写盘：advanced_panel.media_takeover
                        MediaKeyDispatcher.resetDebounce()
                        // 开 / 关都通知保活服务重新应用：开 → 重新注册接收器；关 → 注销接收器
                        AdvancedKeepAliveService.start(context)
                        WheelKeyAccessibilityService.requestResync()
                        keyChannelOn = WheelKeyAccessibilityService.isEnabled(context)
                        message = if (it) "媒体键接管已开启（已写盘并重新注册按键接收器）"
                        else "媒体键接管已关闭（已写盘并注销按键接收器）"
                    }
                    Spacer(Modifier.height(4.dp))
                    // 车机只把自身应用接在方向盘按键上，第三方播放器收不到按键，
                    // 需要通过无障碍服务在系统层拦截。
                    Text(
                        if (keyChannelOn) "按键通道：已开启" else "按键通道：已关闭",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                        color = if (keyChannelOn) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AdvButton("上一首", {
                            runAction("上一首") {
                                val channel = MediaKeyDispatcher.dispatchFromUi(context, "previous")
                                "上一首：${channel.ifBlank { "已执行" }}"
                            }
                        }, enabled = !busy, compact = true, primary = false, modifier = Modifier.weight(1f))
                        AdvButton("下一首", {
                            runAction("下一首") {
                                val channel = MediaKeyDispatcher.dispatchFromUi(context, "next")
                                "下一首：${channel.ifBlank { "已执行" }}"
                            }
                        }, enabled = !busy, compact = true, primary = false, modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AdvButton("微信键", {
                            runAction("微信键") {
                                "微信键 功能开发中"
                            }
                        }, enabled = !busy, compact = true, primary = false, modifier = Modifier.weight(1f))
                        AdvButton("星号键", {
                            runAction("星号键") {
                                WheelCustomApp.triggerCustomKey(context, "ui-button")
                            }
                        }, enabled = !busy, compact = true, primary = false, modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(6.dp))
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "星号键映射",
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(3.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AdvChip("选择应用", selected = false, enabled = !busy, onClick = { pickerMode = "custom" })
                            Text(
                                "当前：${customAppLabel.ifBlank { "未选择" }}",
                                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                fontWeight = if (customAppLabel.isBlank()) FontWeight.Normal else FontWeight.SemiBold,
                                color = if (customAppLabel.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            TouchSwitch(
                                checked = customForwardEnabled && mappingSwitchEnabled,
                                enabled = mappingSwitchEnabled,
                                onCheckedChange = { on ->
                                    val channelOn = WheelKeyAccessibilityService.isEnabled(context)
                                    keyChannelOn = channelOn
                                    if (on && !(mediaTakeover && channelOn)) {
                                        message = if (!mediaTakeover) "请先开启接管媒体键"
                                        else "按键通道未开启：请先开启无障碍权限"
                                    } else {
                                        customForwardEnabled = on
                                        persistWheel()
                                        message = if (on) "星号键映射已开启" else "星号键映射已关闭"
                                    }
                                },
                                compact = true,
                            )
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "微信键映射",
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(3.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AdvChip("选择应用", selected = false, enabled = false, onClick = {})
                            Text(
                                "当前：功能开发中",
                                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                fontWeight = FontWeight.Normal,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            TouchSwitch(
                                checked = false,
                                enabled = false,
                                onCheckedChange = {},
                                compact = true,
                            )
                        }
                    }

                }
            }

            item { SectionTitle(code = "02", title = "座椅加热") }
            item {
                SectionCard("远程启动加热联动") {
                    SeatHeatBlock(
                        title = "主驾座椅加热",
                        enabled = engineHeatEnabled,
                        level = engineHeatLevel,
                        onEnabledChange = { on ->
                            engineHeatEnabled = on
                            persistSeatLink()
                            if (on) {
                                AdvancedKeepAliveService.start(context)
                                message = "主驾座椅加热已开启：启动自动开启 ${engineHeatLevel} 档"
                            } else {
                                message = "主驾座椅加热已关闭，不执行"
                            }
                        },
                        onLevelChange = { lv ->
                            engineHeatLevel = lv
                            persistSeatLink()
                            message = "主驾座椅加热档位：${lv}档"
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                    SeatHeatBlock(
                        title = "副驾座椅加热",
                        enabled = passengerHeatEnabled,
                        level = passengerHeatLevel,
                        onEnabledChange = { on ->
                            passengerHeatEnabled = on
                            persistPassengerSeat()
                            if (on) {
                                AdvancedKeepAliveService.start(context)
                                message = "副驾座椅加热已开启：启动自动开启 ${passengerHeatLevel} 档"
                            } else {
                                message = "副驾座椅加热已关闭，不执行"
                            }
                        },
                        onLevelChange = { lv ->
                            passengerHeatLevel = lv
                            persistPassengerSeat()
                            message = "副驾座椅加热档位：${lv}档"
                        },
                    )
                }
            }
                item { SectionTitle(code = "03", title = "自启动") }
                item {
                    SectionCard(
                        "自启动应用",
                        trailing = {
                            AdvChip(
                                "添加",
                                selected = true,
                                enabled = !busy,
                                onClick = {
                                    autoStartRules = autoStartRules + AdvancedPrefs.AutoStartRule("", "", true)
                                    persistAutoStart()
                                    message = "已添加自启动项，请点击选择应用"
                                },
                            )
                        },
                    ) {
                        autoStartRules.forEachIndexed { idx, rule ->
                            if (idx > 0) Spacer(Modifier.height(5.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AdvChip(
                                    "删除",
                                    selected = false,
                                    enabled = !busy,
                                    onClick = {
                                        val removed = rule
                                        autoStartRules = autoStartRules.toMutableList().also { it.removeAt(idx) }
                                        persistAutoStart()
                                        val name = removed.label.ifBlank { removed.packageName.ifBlank { "未选择应用" } }
                                        message = "已删除自启动项：$name"
                                    },
                                )
                                AdvChip(
                                    "选择应用",
                                    selected = false,
                                    enabled = !busy,
                                    onClick = {
                                        autoPickerIndex = idx
                                        pickerMode = "autostart"
                                    },
                                )
                                Text(
                                    rule.label.ifBlank { rule.packageName.ifBlank { "未选择" } },
                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                    fontWeight = if (rule.label.isBlank() && rule.packageName.isBlank()) FontWeight.Normal else FontWeight.SemiBold,
                                    color = if (rule.label.isBlank() && rule.packageName.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant
                                    else MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                TouchSwitch(
                                    checked = rule.enabled,
                                    onCheckedChange = { on ->
                                        autoStartRules = autoStartRules.toMutableList().also {
                                            it[idx] = it[idx].copy(enabled = on)
                                        }
                                        persistAutoStart()
                                        val name = rule.label.ifBlank { rule.packageName.ifBlank { "未选择应用" } }
                                        message = if (on) "自启动已开启：$name" else "自启动已关闭：$name"
                                    },
                                    compact = true,
                                )
                            }
                        }
                    }
                }
                item { SectionTitle(code = "04", title = "系统") }
                item {
                    SectionCard("后台运行") {
                        StatusSwitchRow(
                            label = "后台保活",
                            checked = backgroundEnabled,
                            extra = if (backgroundEnabled && !notificationsAllowed) " · 通知权限未授权" else "",
                        ) { on ->
                            backgroundEnabled = on
                            AdvancedPrefs.setBackgroundEnabled(context, on)
                            if (on) {
                                AdvancedKeepAliveService.start(context)
                                message = "后台保活已开启"
                            } else {
                                if (!AdvancedPrefs.keepAliveNeeded(context)) {
                                    AdvancedKeepAliveService.stop(context)
                                }
                                message = "后台保活已关闭"
                            }
                        }
                        Spacer(Modifier.height(5.dp))
                        StatusSwitchRow(
                            label = "网络调试",
                            checked = networkDebugEnabled,
                            extra = if (networkDebugEnabled && networkDebugEndpoint.isNotBlank()) "  $networkDebugEndpoint" else "",
                        ) { on ->
                            networkDebugEnabled = on
                            AdvancedPrefs.setNetworkDebugEnabled(context, on)
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching { NetworkDebug.apply(context, on) }
                                }
                                networkDebugEndpoint = if (on) NetworkDebug.endpoint() else ""
                                message = result.fold(
                                    onSuccess = {
                                        if (on) "网络调试已开启（ADB TCP 5557）" else "网络调试已关闭"
                                    },
                                    onFailure = { "网络调试失败：${friendlyError(it)}" },
                                )
                            }
                        }
                        Spacer(Modifier.height(5.dp))
                        StatusSwitchRow(
                            label = "接管支持",
                            checked = if (keyChannelOn) takeoverSupportEnabled else false,
                            extra = "",
                            statusOverride = when {
                                takeoverAttempting -> "当前状态：正在获取…"
                                !keyChannelOn -> "当前状态：不支持"
                                takeoverSupportEnabled -> "当前状态：已开启"
                                else -> "当前状态：已关闭"
                            },
                            statusActive = keyChannelOn && takeoverSupportEnabled,
                            statusWarning = takeoverAttempting || !keyChannelOn,
                            enabled = !takeoverAttempting,
                        ) { on ->
                            if (!keyChannelOn) {
                                if (on) acquireTakeoverSupport()
                            } else {
                                takeoverSupportEnabled = on
                                AdvancedPrefs.setTakeoverSupportEnabled(context, on)
                                // 接管支持关闭时会同步关闭媒体键接管，这里兜底恢复原车星号键模式
                                WheelCustomApp.scheduleWheelModeSync(context)
                                if (!on) {
                                    // 关闭接管支持时同步关闭媒体键接管配置，避免界面关闭但残留配置继续生效
                                    if (mediaTakeover) {
                                        mediaTakeover = false
                                        persistWheel()
                                    }
                                    message = "接管支持已关闭"
                                } else {
                                    message = "接管支持已开启"
                                }
                                // 立即让保活服务按新开关状态注销/重新注册媒体键接收器
                                AdvancedKeepAliveService.start(context)
                                if (on) {
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) {
                                            runCatching { CarToolsNotificationListener.ensureEnabled(context) }.getOrDefault(false)
                                        }
                                        if (!ok) message = "接管支持已开启，但通知使用权自动开启失败"
                                    }
                                } else {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            runCatching { CarToolsNotificationListener.disable(context) }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(5.dp))
                        StatusSwitchRow("CarPlay接管", carPlayTakeoverEnabled) { on ->
                            carPlayTakeoverEnabled = on
                            AdvancedPrefs.setCarPlayTakeoverEnabled(context, on)
                            if (on) {
                                AdvancedKeepAliveService.start(context)
                                CarPlayTakeover.apply(context)
                                message = "CarPlay 接管已开启"
                            } else {
                                CarPlayTakeover.shutdown()
                                if (!AdvancedPrefs.keepAliveNeeded(context)) {
                                    AdvancedKeepAliveService.stop(context)
                                }
                                message = "CarPlay 接管已关闭"
                            }
                        }
                        Spacer(Modifier.height(5.dp))
                        StatusSwitchRow(
                            label = "快捷操作",
                            checked = quickActionsEnabled,
                            extra = when {
                                quickActionsEnabled && !overlayAllowed -> " · 需悬浮窗权限"
                                quickActionsEnabled && !keyChannelOn -> " · 多任务需接管支持"
                                else -> ""
                            },
                        ) { on ->
                            quickActionsEnabled = on
                            AdvancedPrefs.setQuickActionsEnabled(context, on)
                            if (on) {
                                AdvancedKeepAliveService.start(context)
                                if (Settings.canDrawOverlays(context)) {
                                    overlayAllowed = true
                                    QuickSidebar.apply(context)
                                    message = "快捷操作已开启"
                                } else {
                                    val uri = Uri.parse("package:${context.packageName}")
                                    val opened = runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, uri)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    }.isSuccess
                                    message = if (opened) {
                                        "快捷操作已开启，请授予“显示在其他应用上层”权限"
                                    } else {
                                        "快捷操作已开启，但无法打开悬浮窗权限设置"
                                    }
                                }
                            } else {
                                QuickSidebar.shutdown()
                                if (!AdvancedPrefs.keepAliveNeeded(context)) {
                                    AdvancedKeepAliveService.stop(context)
                                }
                                message = "快捷操作已彻底关闭"
                            }
                        }
                        Spacer(Modifier.height(5.dp))
                        Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "Hicar支持",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp, lineHeight = 16.sp),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                TouchSwitch(
                                    checked = hiCarEnabled,
                                    onCheckedChange = { on ->
                                        hiCarEnabled = on
                                        if (on) {
                                            app.cslan.install.car.advanced.HiCarBridge.enable(context)
                                            message = "HiCar 已开启"
                                        } else {
                                            app.cslan.install.car.advanced.HiCarBridge.disable(context)
                                            message = "HiCar 已关闭"
                                        }
                                    },
                                    compact = true,
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "当前状态：${if (hiCarEnabled) "已开启" else "已关闭"}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp, lineHeight = 13.sp),
                                    color = if (hiCarEnabled) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                )
                                if (hiCarEnabled) {
                                    Spacer(Modifier.width(8.dp))
                                    AdvChip(
                                        "打开 HiCar 连接界面",
                                        selected = false,
                                        enabled = !busy,
                                        onClick = {
                                            app.cslan.install.car.advanced.HiCarBridge.openUi(context)
                                            message = "已打开 HiCar 连接界面"
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (message.isNotBlank()) {
            HeaderInfoBar(
                text = message,
                error = isErrorText(message),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 6.dp),
            )
        }
    }
}



@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LoginPanel(
    baseUrl: String,
    onBaseUrlChange: (String) -> Unit,
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    busy: Boolean,
    error: String,
    onLogin: () -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                brush = Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.34f),
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f),
                    ),
                ),
                shape = shape,
            )
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f), shape)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    "本地控制台",
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 20.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    "登录后管理方向盘、座舱与座椅联动",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.5.sp, lineHeight = 14.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        CompactField(
            label = "API 地址",
            value = baseUrl,
            onValueChange = onBaseUrlChange,
            placeholder = "http://192.168.1.10:8090",
            keyboardType = KeyboardType.Uri,
        )
        Spacer(Modifier.height(9.dp))
        CompactField(
            label = "用户名",
            value = username,
            onValueChange = onUsernameChange,
            placeholder = "admin",
        )
        Spacer(Modifier.height(9.dp))
        CompactField(
            label = "密码",
            value = password,
            onValueChange = onPasswordChange,
            placeholder = "输入密码",
            password = true,
        )
        Spacer(Modifier.height(12.dp))
        AdvButton(
            text = if (busy) "登录中…" else "登录",
            onClick = onLogin,
            enabled = !busy,
            compact = true,
            fontSize = 12.sp,
            modifier = Modifier.fillMaxWidth().height(36.dp),
        )
        if (error.isNotBlank()) {
            Spacer(Modifier.height(9.dp))
            StatusBanner(error, error = true)
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun AccountCard(
    username: String,
    baseUrl: String,
    status: String,
    busy: Boolean,
    onRefresh: () -> Unit,
    onLogout: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f), RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    username.take(1).uppercase().ifBlank { "A" },
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    username.ifBlank { "admin" },
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp, lineHeight = 15.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    baseUrl,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp, lineHeight = 13.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (status.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(
                                if (status.startsWith("已连接")) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.error
                            ),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        status,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AdvButton(
                text = "刷新",
                onClick = onRefresh,
                enabled = !busy,
                compact = true,
                icon = Icons.Rounded.Refresh,
                primary = false,
                modifier = Modifier.weight(1f),
            )
            AdvButton(
                text = "退出登录",
                onClick = onLogout,
                compact = true,
                icon = Icons.AutoMirrored.Rounded.Logout,
                primary = false,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun StatusBanner(text: String, error: Boolean) {
    val color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(color.copy(alpha = 0.08f))
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 5.dp)
                .size(5.dp)
                .clip(CircleShape)
                .background(color),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.5.sp, lineHeight = 15.sp),
            color = color,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun isErrorText(text: String): Boolean =
    text.contains("失败") || text.contains("错误") || text.contains("无法") || text.contains("异常")

/** 标题下方偏上的轻信息栏：停在“高级”与“退出”中间弹出，自动消失，不占页面布局。 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HeaderInfoBar(text: String, error: Boolean, modifier: Modifier = Modifier) {
    val accent = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Row(
        modifier = modifier
            .widthIn(max = 210.dp)
            .shadow(6.dp, RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.97f))
            .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
            .padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(accent),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp, lineHeight = 14.sp),
            color = if (error) accent else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SectionTitle(code: String, title: String, caption: String = "") {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.primaryContainer)
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            Text(
                code,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 11.sp),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
        Spacer(Modifier.width(7.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp, lineHeight = 17.sp),
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (caption.isNotBlank()) {
            Spacer(Modifier.width(7.dp))
            Text(
                caption,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 13.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SectionCard(
    title: String,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f), RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .height(10.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(MaterialTheme.colorScheme.primary),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                title,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 10.5.sp, lineHeight = 14.sp),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (trailing != null) {
                Spacer(Modifier.weight(1f))
                trailing()
            }
        }
        Spacer(Modifier.height(7.dp))
        content()
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp, lineHeight = 16.sp),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        TouchSwitch(checked = checked, onCheckedChange = onChange, compact = true)
    }
}

/** 带状态文案的开关行：状态文字和开关共用同一个真实状态值，开启显示已开启/开关亮，否则已关闭/开关灭。 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun StatusSwitchRow(
    label: String,
    checked: Boolean,
    extra: String = "",
    statusOverride: String? = null,
    statusActive: Boolean = checked,
    statusWarning: Boolean = false,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp, lineHeight = 16.sp),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            TouchSwitch(checked = checked, onCheckedChange = onChange, enabled = enabled, compact = true)
        }
        Text(
            statusOverride ?: "当前状态：${if (checked) "已开启" else "已关闭"}$extra",
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp, lineHeight = 13.sp),
            color = when {
                statusActive -> MaterialTheme.colorScheme.primary
                statusWarning -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
            },
        )
    }
}

/** 主驾/副驾座椅加热共用的控制块：标题 + 状态 + 开关 + 加热挡位。 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SeatHeatBlock(
    title: String,
    enabled: Boolean,
    level: Int,
    onEnabledChange: (Boolean) -> Unit,
    onLevelChange: (Int) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            // 与自启动行使用相同的外边距，滑动开关统一靠右并额外缩进 10dp。
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    if (enabled) "启动自动开启座椅加热 ${level} 档"
                    else "已关闭：不执行自动座椅加热",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.5.sp, lineHeight = 13.sp),
                    color = if (enabled) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TouchSwitch(
                checked = enabled,
                onCheckedChange = onEnabledChange,
                compact = true,
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(
            // 挡位按键左右边距、按键间距均与自启动行保持一致。
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "加热挡位",
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            (1..3).forEach { lv ->
                AdvChip("${lv}档", level == lv, { onLevelChange(lv) })
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun CompactField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    var showPassword by remember { mutableStateOf(false) }
    val borderColor by animateColorAsState(
        targetValue = if (focused) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f),
        animationSpec = tween(140),
        label = "fieldBorder",
    )
    Column(modifier = modifier) {
        if (label.isNotBlank()) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 13.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(3.dp))
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, borderColor, RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(
                        placeholder,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 12.sp,
                        lineHeight = 15.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    visualTransformation = if (password && !showPassword) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboardType),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused },
                )
            }
            if (password) {
                Spacer(Modifier.width(6.dp))
                Text(
                    if (showPassword) "隐藏" else "显示",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { showPassword = !showPassword }
                        .padding(horizontal = 4.dp, vertical = 3.dp),
                )
            }
        }
    }
}



/** 高级页专用小号按钮：复用全局 Apple 按钮表面，仅保留紧凑尺寸与字号，配色沿用主题。 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun AdvButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    compact: Boolean = true,
    fontSize: TextUnit = 11.5.sp,
) {
    val fg = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    AppleButtonSurface(
        onClick = onClick,
        enabled = enabled,
        primary = primary,
        modifier = modifier.heightIn(min = 26.dp).defaultMinSize(minWidth = 48.dp),
        shape = RoundedCornerShape(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = fontSize, lineHeight = fontSize * 1.2f),
                fontWeight = FontWeight.SemiBold,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 高级页专用小号标签，与小号按钮同高。 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun AdvChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    AppleButtonSurface(
        onClick = onClick,
        enabled = enabled,
        primary = selected,
        modifier = modifier.heightIn(min = 22.dp),
        shape = RoundedCornerShape(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/** 应用选择弹窗：*键映射 / 自启动共用。 */
@Composable
private fun AppPickerDialog(
    apps: List<WheelCustomApp.AppEntry>,
    loaded: Boolean,
    selectedPackage: String,
    title: String,
    subtitle: String,
    onSelect: (WheelCustomApp.AppEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 540.dp)
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surface)
                .padding(14.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.5.sp, lineHeight = 13.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            when {
                !loaded -> Box(
                    modifier = Modifier.fillMaxWidth().height(140.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "正在读取应用列表…",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                apps.isEmpty() -> Box(
                    modifier = Modifier.fillMaxWidth().height(140.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "未找到用户安装的应用",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 430.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    items(apps, key = { it.packageName }) { app ->
                        val selected = app.packageName == selectedPackage
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                )
                                .clickable { onSelect(app) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    app.label,
                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    app.packageName,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (selected) {
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "当前",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            AdvButton(
                "取消",
                onDismiss,
                primary = false,
                compact = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * 实体感滑动开关已统一抽取到 ui/components/AppleControls.kt（AppleSwitch / TouchSwitch）。
 */
