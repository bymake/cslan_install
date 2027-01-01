package app.cslan.install.common.presentation.mode

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.cslan.install.common.mode.AppMode
import app.cslan.install.common.ui.components.AppleButtonSurface
import kotlinx.coroutines.delay

/**
 * 运行模式选择页：用于首次启动引导，也用于设置页切换模式。
 *
 * 同时支持触控与遥控器：TV 宽屏下三张卡片横向排列，紧凑界面纵向排列；卡片本身可聚焦，选中后点击底部按钮确认。
 */
@Composable
fun AppModeSelectionScreen(
    initialMode: AppMode,
    allowBack: Boolean = false,
    compactOverride: Boolean? = null,
    onBack: () -> Unit = {},
    onConfirm: (AppMode) -> Unit,
) {
    var selected by remember(initialMode) { mutableStateOf(initialMode) }
    val selectedFocus = remember { FocusRequester() }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        val compact = compactOverride ?: (maxWidth <= 800.dp)
        val viewportHeight = maxHeight

        LaunchedEffect(compact) {
            if (!compact) {
                delay(180)
                runCatching { selectedFocus.requestFocus() }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = viewportHeight)
                .padding(horizontal = if (compact) 18.dp else 48.dp, vertical = if (compact) 14.dp else 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = if (allowBack) "切换使用模式" else "选择使用模式",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(if (compact) 6.dp else 10.dp))
            Text(
                text = if (compact) {
                    "只有车机版包含「高级」菜单与车控后台；之后可在设置中修改。"
                } else {
                    "选择后即按该模式渲染界面与功能；只有车机版才包含「高级」菜单和车控后台服务。之后可在「设置 → 使用模式」中修改。"
                },
                style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 620.dp),
            )
            Spacer(Modifier.height(if (compact) 14.dp else 30.dp))

            if (compact) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppMode.entries.forEach { mode ->
                        ModeCard(
                            mode = mode,
                            selected = selected == mode,
                            compact = true,
                            onClick = { selected = mode },
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (selected == mode) Modifier.focusRequester(selectedFocus) else Modifier),
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    AppMode.entries.forEach { mode ->
                        ModeCard(
                            mode = mode,
                            selected = selected == mode,
                            compact = false,
                            onClick = { selected = mode },
                            modifier = Modifier
                                .weight(1f)
                                .then(if (selected == mode) Modifier.focusRequester(selectedFocus) else Modifier),
                        )
                    }
                }
            }

            Spacer(Modifier.height(if (compact) 10.dp else 30.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (allowBack) {
                    AppleButtonSurface(
                        onClick = onBack,
                        primary = false,
                        modifier = Modifier.height(44.dp),
                    ) {
                        Text(
                            "返回",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                    }
                }
                AppleButtonSurface(
                    onClick = { onConfirm(selected) },
                    primary = true,
                    modifier = Modifier.height(44.dp),
                ) {
                    Text(
                        if (allowBack) "切换到${selected.displayName}" else "进入${selected.displayName}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 26.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ModeCard(
    mode: AppMode,
    selected: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(if (compact) 16.dp else 20.dp)
    val cs = MaterialTheme.colorScheme
    val borderColor = when {
        selected -> cs.primary
        focused -> cs.primary.copy(alpha = 0.75f)
        else -> cs.onSurfaceVariant.copy(alpha = 0.35f)
    }
    val bg = when {
        selected -> cs.primaryContainer.copy(alpha = 0.55f)
        focused -> cs.surfaceVariant.copy(alpha = 0.75f)
        else -> cs.surfaceVariant.copy(alpha = 0.42f)
    }
    val icon = mode.icon()

    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(width = if (selected || focused) 2.dp else 1.dp, color = borderColor, shape = shape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = if (compact) 16.dp else 20.dp, vertical = if (compact) 10.dp else 20.dp),
    ) {
        if (compact) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ModeIcon(icon, selected)
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        mode.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface,
                    )
                    Text(
                        mode.tagline,
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Text(
                        mode.description,
                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 16.sp),
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                if (selected) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "已选择",
                        tint = cs.primary,
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .size(22.dp),
                    )
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ModeIcon(icon, selected)
                    Spacer(Modifier.weight(1f))
                    if (selected) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "已选择",
                            tint = cs.primary,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
                Spacer(Modifier.height(18.dp))
                Text(
                    mode.displayName,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface,
                )
                Text(
                    mode.tagline,
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.primary,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    mode.description,
                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ModeIcon(icon: ImageVector, selected: Boolean) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) cs.primary else cs.primary.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) cs.onPrimary else cs.primary,
            modifier = Modifier.size(26.dp),
        )
    }
}

private fun AppMode.icon(): ImageVector = when (this) {
    AppMode.TV -> Icons.Rounded.Tv
    AppMode.PHONE -> Icons.Rounded.Smartphone
    AppMode.CAR -> Icons.Rounded.DirectionsCar
}