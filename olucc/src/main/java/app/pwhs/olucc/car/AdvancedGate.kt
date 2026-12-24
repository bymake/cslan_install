package app.pwhs.olucc.car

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
import app.pwhs.olucc.common.ui.components.AppleButtonSurface
import app.pwhs.olucc.common.ui.components.CompactPageHeader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** 离线高级功能门禁：随机设备码 + 本地算法校验 8 位验证码。 */
object AdvancedGate {
    private val secret = listOf("Olucc", "Adv", "Gate", "2026", "#7k9Q").joinToString("")
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    @Volatile
    private var unlocked = false

    fun isUnlocked(): Boolean = unlocked
    fun unlock() { unlocked = true }
    fun reset() { unlocked = false }

    fun newDeviceCode(): String {
        val n = SecureRandom().nextInt(900000) + 100000
        return n.toString()
    }

    fun expectedCode(deviceCode: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val digest = mac.doFinal("olucc-advanced-v1:${deviceCode.trim()}".toByteArray(Charsets.UTF_8))
        var value = 0L
        for (i in 0 until 5) {
            value = (value shl 8) or (digest[i].toLong() and 0xFF)
        }
        return CharArray(8) { index ->
            ALPHABET[((value shr (35 - index * 5)) and 0x1F).toInt()]
        }.concatToString()
    }

    fun verify(deviceCode: String, input: String): Boolean {
        val expected = expectedCode(deviceCode).toByteArray(Charsets.UTF_8)
        val actual = input.trim().uppercase(Locale.ROOT).toByteArray(Charsets.UTF_8)
        return expected.size == actual.size && MessageDigest.isEqual(expected, actual)
    }
}

@Composable
fun AdvancedGateScreen(modifier: Modifier = Modifier) {
    var unlocked by remember { mutableStateOf(AdvancedGate.isUnlocked()) }
    if (unlocked) {
        CompactAdvancedScreen(modifier = modifier)
        return
    }
    AdvancedGateView(modifier = modifier, onUnlocked = {
        AdvancedGate.unlock()
        unlocked = true
    })
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun AdvancedGateView(modifier: Modifier, onUnlocked: () -> Unit) {
    val deviceCode = remember { AdvancedGate.newDeviceCode() }
    var input by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var verifySuccess by remember { mutableStateOf(false) }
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
            onUnlocked()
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
            val ok = code.length == 8 && AdvancedGate.verify(deviceCode, code)
            checking = false
            verifySuccess = ok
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