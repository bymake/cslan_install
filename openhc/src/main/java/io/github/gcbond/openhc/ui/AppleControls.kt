package io.github.gcbond.openhc.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp

private val ApplePressEase = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

/**
 * 与主应用一致的 Apple 风格按钮表面：纵向渐变、顶部高光、底部内阴影、柔和投影，
 * 按下 55ms 内缩放到 0.96 并下沉 1dp。颜色全部取自主应用统一主题，不写死。
 */
@Composable
internal fun AppleButtonSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(14.dp),
    enabled: Boolean = true,
    primary: Boolean = true,
    destructive: Boolean = false,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val colored = primary || destructive

    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = tween(durationMillis = 55, easing = ApplePressEase),
        label = "openhcBtnScale",
    )
    val pressShift by animateDpAsState(
        targetValue = if (pressed) 1.dp else 0.dp,
        animationSpec = tween(durationMillis = 55, easing = ApplePressEase),
        label = "openhcBtnShift",
    )
    val shadowElevation by animateDpAsState(
        targetValue = when {
            !enabled -> 0.dp
            pressed -> 0.8.dp
            else -> 2.5.dp
        },
        animationSpec = tween(durationMillis = 70),
        label = "openhcBtnShadow",
    )

    val base = when {
        destructive -> cs.error
        primary -> cs.primary
        else -> lerp(cs.surfaceVariant, cs.surface, 0.45f)
    }
    val bgTop = lerp(base, Color.White, if (colored) 0.22f else 0.55f)
    val bgBottom = lerp(base, Color.Black, if (colored) 0.12f else 0.07f)
    val borderColor = if (colored) Color.White.copy(alpha = 0.24f) else cs.onSurface.copy(alpha = 0.08f)
    val innerTop = when {
        pressed -> Color.White.copy(alpha = if (colored) 0.08f else 0.12f)
        colored -> Color.White.copy(alpha = 0.26f)
        else -> Color.White.copy(alpha = 0.22f)
    }
    val innerBottom = when {
        pressed -> Color.Black.copy(alpha = if (colored) 0.22f else 0.10f)
        colored -> Color.Black.copy(alpha = 0.10f)
        else -> Color.Black.copy(alpha = 0.06f)
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationY = pressShift.toPx()
                alpha = if (enabled) 1f else 0.45f
            }
            .shadow(elevation = shadowElevation, shape = shape, clip = false)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(bgTop, base, bgBottom)))
            .border(1.dp, borderColor, shape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            ),
        contentAlignment = contentAlignment,
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0f to innerTop,
                            0.42f to Color.Transparent,
                            0.72f to Color.Transparent,
                            1f to innerBottom,
                        ),
                    ),
                ),
        )
        content()
    }
}

/**
 * 与主应用一致的 Apple 风格滑动开关：
 * - 开：主色渐变轨道 + onPrimary 高光滑块；关：surfaceVariant 渐变轨道 + onSurfaceVariant 滑块
 * - compact = 30x17dp，常规 = 56x32dp
 * - 按下时滑块拉长并保持贴边一侧固定，位置用弹簧动画，轨道和上层高光/内阴影 260ms 过渡
 */
@Composable
internal fun AppleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()

    val trackW = if (compact) 30.dp else 56.dp
    val trackH = if (compact) 17.dp else 32.dp
    val thumbSize = if (compact) 13.dp else 26.dp
    val margin = if (compact) 2.dp else 3.dp
    val pressedThumb = thumbSize + 4.dp
    val maxLeft = trackW - margin - thumbSize
    val pressedCheckedLeft = trackW - margin - pressedThumb

    val trackTop by animateColorAsState(
        targetValue = if (checked) lerp(cs.primary, Color.White, 0.16f)
        else lerp(cs.surfaceVariant, Color.White, 0.20f),
        animationSpec = tween(260),
        label = "openhcSwitchTrackTop",
    )
    val trackMid by animateColorAsState(
        targetValue = if (checked) cs.primary else cs.surfaceVariant,
        animationSpec = tween(260),
        label = "openhcSwitchTrackMid",
    )
    val trackBottom by animateColorAsState(
        targetValue = if (checked) lerp(cs.primary, Color.Black, 0.10f)
        else lerp(cs.surfaceVariant, Color.Black, 0.07f),
        animationSpec = tween(260),
        label = "openhcSwitchTrackBottom",
    )
    val trackBorder by animateColorAsState(
        targetValue = if (checked) lerp(cs.primary, Color.Black, 0.26f).copy(alpha = 0.55f)
        else cs.onSurface.copy(alpha = 0.12f),
        animationSpec = tween(260),
        label = "openhcSwitchTrackBorder",
    )
    val thumbTop by animateColorAsState(
        targetValue = if (checked) cs.onPrimary
        else lerp(cs.onSurfaceVariant, Color.White, 0.24f),
        animationSpec = tween(220),
        label = "openhcSwitchThumbTop",
    )
    val thumbMid by animateColorAsState(
        targetValue = if (checked) lerp(cs.onPrimary, Color.Black, 0.025f)
        else cs.onSurfaceVariant,
        animationSpec = tween(220),
        label = "openhcSwitchThumbMid",
    )
    val thumbBottom by animateColorAsState(
        targetValue = if (checked) lerp(cs.onPrimary, Color.Black, 0.10f)
        else lerp(cs.onSurfaceVariant, Color.Black, 0.12f),
        animationSpec = tween(220),
        label = "openhcSwitchThumbBottom",
    )
    val trackInset by animateColorAsState(
        targetValue = if (checked) Color.Black.copy(alpha = 0.20f) else Color.Black.copy(alpha = 0.12f),
        animationSpec = tween(260),
        label = "openhcSwitchInset",
    )
    val trackGloss by animateColorAsState(
        targetValue = if (checked) Color.White.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.42f),
        animationSpec = tween(260),
        label = "openhcSwitchGloss",
    )

    val offset by animateDpAsState(
        targetValue = when {
            pressed && checked -> pressedCheckedLeft
            checked -> maxLeft
            else -> margin
        },
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 800f),
        label = "openhcSwitchOffset",
    )
    val thumbWidth by animateDpAsState(
        targetValue = if (pressed) pressedThumb else thumbSize,
        animationSpec = tween(durationMillis = 55),
        label = "openhcSwitchWidth",
    )
    val thumbElevation by animateDpAsState(
        targetValue = if (pressed) (if (compact) 4.dp else 6.dp) else (if (compact) 2.5.dp else 4.dp),
        animationSpec = tween(180),
        label = "openhcSwitchElevation",
    )
    val corner = trackH / 2
    val thumbCorner = thumbSize / 2

    Box(
        modifier = modifier
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .size(trackW, trackH)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled) {
                onCheckedChange(!checked)
            },
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(RoundedCornerShape(corner))
                .background(Brush.verticalGradient(listOf(trackTop, trackMid, trackBottom)))
                .border(1.dp, trackBorder, RoundedCornerShape(corner)),
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(RoundedCornerShape(corner))
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0f to trackInset,
                            0.42f to Color.Transparent,
                            0.78f to Color.Transparent,
                            1f to trackGloss,
                        ),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .offset(x = offset, y = (trackH - thumbSize) / 2)
                .width(thumbWidth)
                .height(thumbSize)
                .shadow(elevation = thumbElevation, shape = RoundedCornerShape(thumbCorner), clip = false)
                .clip(RoundedCornerShape(thumbCorner))
                .background(Brush.verticalGradient(listOf(thumbTop, thumbMid, thumbBottom)))
                .border(
                    0.5.dp,
                    Color.White.copy(alpha = if (checked) 0.85f else 0.35f),
                    RoundedCornerShape(thumbCorner),
                ),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = thumbSize * 0.12f)
                    .width(thumbSize * 0.62f)
                    .height(thumbSize * 0.26f)
                    .clip(CircleShape)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = if (checked) 0.95f else 0.55f),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )
        }
    }
}