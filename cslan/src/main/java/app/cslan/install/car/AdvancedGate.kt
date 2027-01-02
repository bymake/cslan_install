package app.cslan.install.car

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.cslan.install.car.advanced.AdvancedFeatureSwitches
import app.cslan.install.common.ui.components.AppleButtonSurface
import app.cslan.install.common.ui.components.CompactPageHeader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** 离线高级功能门禁：每设备固定设备码 + 带到期日的 8 位验证码。 */
object AdvancedGate {
    private val secret = listOf("Cslan", "Adv", "Gate", "2026", "#7k9Q").joinToString("")
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val PREFS = "advanced_gate"
    private const val KEY_UNLOCK_UNTIL = "unlock_until"
    private const val KEY_FALLBACK_DEVICE_CODE = "fallback_device_code"
    private const val KEY_MENU_VISIBLE = "menu_visible"
    private const val EPOCH_2000_UTC_MS = 946684800000L
    private const val DAY_MS = 86_400_000L

    data class GateResult(val valid: Boolean, val expireAtMillis: Long = 0L)

    private fun prefs(context: Context) = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 到期时清除解锁记录并自动关闭所有高级功能开关；返回本次是否刚检测到到期。 */
    fun expireIfNeeded(context: Context): Boolean {
        val store = prefs(context)
        val until = store.getLong(KEY_UNLOCK_UNTIL, 0L)
        if (until > System.currentTimeMillis()) return false
        if (until > 0L) {
            store.edit().remove(KEY_UNLOCK_UNTIL).apply()
            android.util.Log.i("CarTools", "高级功能验证码已到期，自动关闭全部高级开关")
            AdvancedFeatureSwitches.disableAll(context)
            return true
        }
        return false
    }

    fun isUnlocked(context: Context): Boolean {
        if (expireIfNeeded(context)) return false
        return prefs(context).getLong(KEY_UNLOCK_UNTIL, 0L) > System.currentTimeMillis()
    }

    fun unlock(context: Context, expireAtMillis: Long) {
        prefs(context).edit().putLong(KEY_UNLOCK_UNTIL, expireAtMillis).apply()
    }

    fun isMenuVisible(context: Context): Boolean =
        prefs(context).getBoolean(KEY_MENU_VISIBLE, false)

    fun enableMenu(context: Context) {
        prefs(context).edit().putBoolean(KEY_MENU_VISIBLE, true).apply()
    }

    /** 剩余有效天数，按自然日计算，到期当天显示 1 天，最多显示 999 天。 */
    fun remainingDays(context: Context): Int {
        val until = prefs(context).getLong(KEY_UNLOCK_UNTIL, 0L)
        if (until <= System.currentTimeMillis()) return 0
        val zone = TimeZone.getDefault()
        val today = Calendar.getInstance(zone)
        val expiry = Calendar.getInstance(zone).apply { timeInMillis = until }
        val utc = TimeZone.getTimeZone("UTC")
        fun dayStart(calendar: Calendar): Long = Calendar.getInstance(utc).apply {
            clear()
            set(
                calendar.get(Calendar.YEAR),
                calendar.get(Calendar.MONTH),
                calendar.get(Calendar.DAY_OF_MONTH),
            )
        }.timeInMillis
        val days = ((dayStart(expiry) - dayStart(today)) / DAY_MS).toInt()
        return days.coerceIn(1, 999)
    }

    /** 优先由 ANDROID_ID 派生固定 6 位设备码；读不到时用本地保存的随机码兜底。 */
    fun deviceCode(context: Context): String {
        val app = context.applicationContext
        val store = prefs(app)
        val androidId = runCatching {
            Settings.Secure.getString(app.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull()
        if (!androidId.isNullOrBlank() && androidId != "9774d56d682e549c") {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$androidId|${app.packageName}".toByteArray(Charsets.UTF_8))
            val value = BigInteger(1, digest.copyOfRange(0, 4))
                .mod(BigInteger.valueOf(900000))
                .toInt() + 100000
            return value.toString()
        }
        val saved = store.getString(KEY_FALLBACK_DEVICE_CODE, null)
        if (!saved.isNullOrBlank() && saved.length == 6 && saved.all { it.isDigit() }) return saved
        val generated = (SecureRandom().nextInt(900000) + 100000).toString()
        store.edit().putString(KEY_FALLBACK_DEVICE_CODE, generated).apply()
        return generated
    }

    private fun encodeBlock(value: Int, chars: Int): String = buildString(chars) {
        for (i in chars - 1 downTo 0) {
            append(ALPHABET[(value ushr (i * 5)) and 0x1F])
        }
    }

    private fun decodeBlock(text: String): Int? {
        var value = 0
        for (ch in text) {
            val idx = ALPHABET.indexOf(ch)
            if (idx < 0) return null
            value = (value shl 5) or idx
        }
        return value
    }

    private fun mac(deviceCode: String, expiryDay: Int): Int {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val digest = mac.doFinal(
            "cslan-advanced-v2:${deviceCode.trim()}:$expiryDay".toByteArray(Charsets.UTF_8)
        )
        var value = 0
        for (i in 0 until 4) {
            value = (value shl 8) or (digest[i].toInt() and 0xFF)
        }
        return value ushr 7
    }

    private fun expireAtMillis(expiryDay: Int): Long {
        val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = EPOCH_2000_UTC_MS + expiryDay.toLong() * DAY_MS
        }
        return Calendar.getInstance().apply {
            clear()
            set(
                utc.get(Calendar.YEAR),
                utc.get(Calendar.MONTH),
                utc.get(Calendar.DAY_OF_MONTH),
                23, 59, 59,
            )
            set(Calendar.MILLISECOND, 999)
        }.timeInMillis
    }

    fun verify(deviceCode: String, input: String): GateResult {
        val code = input.trim().uppercase(Locale.ROOT)
        if (code.length != 8) return GateResult(false)
        val expiryDay = decodeBlock(code.substring(0, 3)) ?: return GateResult(false)
        val givenMac = decodeBlock(code.substring(3, 8)) ?: return GateResult(false)
        if (givenMac != mac(deviceCode, expiryDay)) return GateResult(false)
        val expireAt = expireAtMillis(expiryDay)
        if (expireAt <= System.currentTimeMillis()) return GateResult(false)
        return GateResult(true, expireAt)
    }

    }

@Composable
fun AdvancedGateScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var unlocked by remember { mutableStateOf(AdvancedGate.isUnlocked(context)) }

    LaunchedEffect(unlocked) {
        if (!unlocked) return@LaunchedEffect
        while (true) {
            delay(60_000)
            if (!AdvancedGate.isUnlocked(context)) {
                unlocked = false
                break
            }
        }
    }

    if (unlocked) {
        CompactAdvancedScreen(modifier = modifier)
        return
    }
    AdvancedGateView(modifier = modifier, onUnlocked = { expireAt ->
        AdvancedGate.unlock(context, expireAt)
        unlocked = true
    })
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun AdvancedGateView(modifier: Modifier, onUnlocked: (Long) -> Unit) {
    val context = LocalContext.current
    val deviceCode = remember { AdvancedGate.deviceCode(context) }
    var input by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var verifySuccess by remember { mutableStateOf(false) }
    var pendingExpireAt by remember { mutableStateOf(0L) }
    var stageText by remember { mutableStateOf("正在验证") }
    var inputFocused by remember { mutableStateOf(false) }
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(verifying, verifySuccess) {
        if (!verifying) return@LaunchedEffect
        progress.snapTo(0f)
        if (verifySuccess) {
            val steps = listOf(
                Triple("正在验证", 0.25f, 400),
                Triple("验证成功", 0.40f, 300),
                Triple("正在解密功能", 0.90f, 1500),
                Triple("完成", 1f, 250),
            )
            for ((label, target, duration) in steps) {
                stageText = label
                progress.animateTo(target, animationSpec = tween(duration, easing = FastOutSlowInEasing))
                if (label != "完成") delay(if (label == "正在解密功能") 150 else 100)
            }
            delay(150)
            onUnlocked(pendingExpireAt)
        } else {
            stageText = "正在验证"
            progress.animateTo(0.5f, animationSpec = tween(600, easing = FastOutSlowInEasing))
            delay(180)
            stageText = "验证错误"
            progress.animateTo(1f, animationSpec = tween(600, easing = FastOutSlowInEasing))
            delay(450)
            input = ""
            verifying = false
        }
    }

    fun submit() {
        if (checking || verifying) return
        val code = input.trim().uppercase(Locale.ROOT)
        scope.launch {
            checking = true
            delay(30)
            val result = if (code.length == 8) AdvancedGate.verify(deviceCode, code)
            else AdvancedGate.GateResult(false)
            pendingExpireAt = result.expireAtMillis
            checking = false
            verifySuccess = result.valid
            verifying = true
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 14.dp),
    ) {
        CompactPageHeader(title = "高级")
        Spacer(Modifier.height(12.dp))
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "高级功能验证",
                style = MaterialTheme.typography.headlineMedium.copy(fontSize = 20.sp, lineHeight = 26.sp),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "输入验证码启用高级功能",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 15.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 14.dp),
            ) {
                Text(
                    text = "设备码",
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(5.dp))
                Text(
                    text = deviceCode.chunked(3).joinToString(" "),
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontSize = 30.sp,
                        lineHeight = 36.sp,
                        letterSpacing = 4.sp,
                    ),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(14.dp))
                if (verifying) {
                    Text(
                        text = stageText,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp, lineHeight = 16.sp),
                        color = if (stageText == "验证错误") MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(8.dp))
                    val fraction = progress.value.coerceIn(0f, 1f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(
                                    if (stageText == "验证错误") MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.primary
                                ),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "${(fraction * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.End,
                    )
                } else {
                    Text(
                        text = "验证码",
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(5.dp))
                    val activeIndex = (input.length / 2).coerceAtMost(3)
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            repeat(4) { index ->
                                val start = index * 2
                                val segment = if (start < input.length) {
                                    input.substring(start, minOf(start + 2, input.length))
                                } else {
                                    ""
                                }
                                val display = segment.padEnd(2, '-')
                                val active = index == activeIndex
                                val shape = RoundedCornerShape(11.dp)
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(54.dp)
                                        .clip(shape)
                                        .background(MaterialTheme.colorScheme.surface)
                                        .border(
                                            width = if (active && inputFocused) 2.dp else 1.dp,
                                            color = if (active && inputFocused) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f),
                                            shape = shape,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = display.toCharArray().joinToString(" "),
                                        style = MaterialTheme.typography.titleLarge.copy(
                                            fontSize = 22.sp,
                                            lineHeight = 26.sp,
                                            letterSpacing = 1.sp,
                                        ),
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (segment.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                        else MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }
                        BasicTextField(
                            value = input,
                            onValueChange = { raw ->
                                input = raw.uppercase(Locale.ROOT)
                                    .filter { it in 'A'..'Z' || it in '0'..'9' }
                                    .take(8)
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.titleMedium.copy(color = MaterialTheme.colorScheme.primary),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Characters,
                                keyboardType = KeyboardType.Text,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { submit() }),
                            modifier = Modifier
                                .matchParentSize()
                                .alpha(0f)
                                .onFocusChanged { inputFocused = it.isFocused },
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    AppleButtonSurface(
                        onClick = { submit() },
                        enabled = input.trim().length == 8 && !checking,
                        primary = true,
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "确认",
                            style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            }
        }
    }
}