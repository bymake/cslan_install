package io.github.gcbond.openhc.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.stringPreferencesKey
import app.cslan.core.data.local.dataStore
import app.cslan.core.domain.AppThemePreset
import app.cslan.core.domain.ThemeMode
import app.cslan.core.ui.theme.DarkExtendedColors
import app.cslan.core.ui.theme.ExtendedColors
import app.cslan.core.ui.theme.LightExtendedColors
import app.cslan.core.ui.theme.UniversalInstallerTheme
import app.cslan.core.ui.theme.getPresetColorScheme
import kotlinx.coroutines.flow.map

// 界面的配色、字号和几个公共尺寸。配色不再独立维护，统一读取主应用“设置 → 外观”的深浅模式与主题色。

/**
 * 配色。颜色全部取自主应用 [getPresetColorScheme] 与扩展色，由 [OpenHcTheme] 写入；
 * 快照状态变化后读过它的界面都会重画，所以只能在组合、布局、绘制时读，不要存进 remember 或顶层常量。
 */
internal object Palette {
    private var scheme by mutableStateOf(getPresetColorScheme(true, AppThemePreset.Orange))
    private var extended by mutableStateOf<ExtendedColors>(DarkExtendedColors)

    /** 当前是不是深色，由主应用的深浅外观设置决定。 */
    var dark by mutableStateOf(true)
        private set

    fun apply(scheme: ColorScheme, dark: Boolean, extended: ExtendedColors) {
        this.scheme = scheme
        this.dark = dark
        this.extended = extended
    }

    /** 页面底色。 */
    val Background get() = scheme.background

    /** 卡片、分组框。 */
    val Card get() = scheme.surface

    /** 卡片描边：浅色时白卡片放在浅灰底上要一圈细线，深色时不画。 */
    val CardBorder get() = if (dark) Color.Transparent else scheme.outlineVariant
    val Text get() = scheme.onSurface

    /** 比正文淡一档、仍要读的文字（卡片里的一句话说明）。 */
    val Text2 get() = lerp(scheme.onSurface, scheme.onSurfaceVariant, 0.45f)

    /** 次要文字：说明、页脚。 */
    val Muted get() = scheme.onSurfaceVariant

    /** 小标题、图标。 */
    val Accent get() = scheme.primary

    /** 图标底下的浅色方块。 */
    val Tint get() = scheme.primary.copy(alpha = if (dark) 0.16f else 0.10f)

    /** 要用户注意的：缺东西、出错、需要重开才生效。 */
    val Warn get() = extended.warning
    val WarnBackground get() = extended.warningContainer
    val WarnBorder get() = extended.warning.copy(alpha = if (dark) 0.45f else 0.55f)

    /** 好的状态（开着、已连上）的小圆点。 */
    val Positive get() = extended.success

    /** 主按钮、开关打开、选项选中。上面的字用 [OnAccent]。 */
    val On get() = scheme.primary
    val OnAccent get() = scheme.onPrimary
    val OnError get() = scheme.onError
    val SwitchOff get() = scheme.surfaceVariant

    /** 次要按钮（「设置」「返回」「停止」、行内小按钮）的底色和字色。 */
    val Button get() = lerp(scheme.surfaceVariant, scheme.surface, 0.45f)
    val ButtonText get() = scheme.onSurface

    /** 分段选择、声道一排的底槽。 */
    val SegmentBackground get() = scheme.surfaceVariant
    val Divider get() = scheme.outlineVariant

    /** 连接码方框。 */
    val PinBox get() = scheme.surfaceVariant
    val PinText get() = scheme.onSurface

    /** 弹出框的底色。 */
    val Raised get() = scheme.surfaceContainerHigh

    /** 设置页左边目录里选中的那一项。 */
    val NavSelected get() = scheme.primaryContainer
    val NavSelectedText get() = scheme.onPrimaryContainer
}

/** 公共尺寸。 */
internal object Dimens {
    /** 页面左右留白；窄屏（宽不到 [WIDE_PAGE_MIN]）收成 [PageSideNarrow]。 */
    val PageSide = 32.dp
    val PageSideNarrow = 16.dp
    val WIDE_PAGE_MIN = 600.dp

    /** 低于这个高度算矮屏：字号、间距收一档。 */
    val CompactHeight = 560.dp
    val CardRadius = 20.dp
    val CardPadding = 24.dp
    val CardPaddingCompact = 16.dp
}

/** 当前是不是矮屏（见 [Dimens.CompactHeight]），由各页面的根布局按实际高度提供。 */
internal val LocalCompact = compositionLocalOf { false }

/** 各处文字样式。只定字号、粗细，颜色由调用处给；字距一律为 0（中文加字距反而难看）。 */
internal object UiType {
    private val base = TextStyle(letterSpacing = 0.sp)

    fun title(compact: Boolean) = base.copy(fontSize = if (compact) 20.sp else 24.sp, fontWeight = FontWeight.Bold)
    val topButton = base.copy(fontSize = 17.sp)
    val pill = base.copy(fontSize = 19.sp, fontWeight = FontWeight.Medium)
    fun action(compact: Boolean) = base.copy(fontSize = if (compact) 14.sp else 15.sp)

    // 首页卡片
    fun cardTitle(compact: Boolean) = base.copy(fontSize = if (compact) 22.sp else 26.sp, fontWeight = FontWeight.Bold)
    fun cardText(compact: Boolean) = base.copy(fontSize = if (compact) 15.sp else 17.sp, lineHeight = 1.55.em)
    fun cardHeader(compact: Boolean) = base.copy(fontSize = if (compact) 13.sp else 15.sp)
    val status = base.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold)
    val hint = base.copy(fontSize = 14.sp, lineHeight = 1.5.em)
    fun message(compact: Boolean) = base.copy(fontSize = if (compact) 17.sp else 20.sp, lineHeight = 1.5.em)
    fun footer(compact: Boolean) = base.copy(fontSize = if (compact) 12.sp else 13.sp, lineHeight = 1.4.em)

    // 设置页
    fun groupTitle(compact: Boolean) = base.copy(fontSize = if (compact) 13.sp else 14.sp, fontWeight = FontWeight.Bold)
    fun nav(compact: Boolean) = base.copy(fontSize = if (compact) 15.sp else 17.sp)
    fun rowTitle(compact: Boolean) = base.copy(fontSize = if (compact) 16.sp else 18.sp)
    fun rowSummary(compact: Boolean) = base.copy(fontSize = if (compact) 13.sp else 14.sp, lineHeight = 1.45.em)
    fun rowDesc(compact: Boolean) = base.copy(fontSize = if (compact) 13.sp else 14.sp, lineHeight = 1.5.em)
    fun rowNote(compact: Boolean) =
        base.copy(fontSize = if (compact) 13.sp else 14.sp, fontWeight = FontWeight.Bold, lineHeight = 1.4.em)
    fun option(compact: Boolean) = base.copy(fontSize = if (compact) 14.sp else 16.sp)
    fun value(compact: Boolean) = base.copy(fontSize = if (compact) 14.sp else 15.sp, fontFamily = FontFamily.Monospace)
    fun chevron(compact: Boolean) = base.copy(fontSize = if (compact) 18.sp else 20.sp)
}

/**
 * 全应用的主题：与主应用共用“设置 → 外观”的深浅模式（跟随系统 / 浅色 / 深色）和主题色（橙 / 蓝 / 绿 / 红 / 紫）。
 * 配色、扩展色与 Material 组件统一走 core 的 [UniversalInstallerTheme]，不再维护 OpenHC 自己的一套颜色。
 */
@Composable
internal fun OpenHcTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val themeModeName by context.dataStore.data
        .map { it[stringPreferencesKey("theme_mode")] ?: ThemeMode.System.name }
        .collectAsState(initial = ThemeMode.System.name)
    val themePresetName by context.dataStore.data
        .map { it[stringPreferencesKey("theme_preset")] ?: AppThemePreset.Orange.name }
        .collectAsState(initial = AppThemePreset.Orange.name)

    val themeMode = remember(themeModeName) {
        ThemeMode.entries.find { it.name == themeModeName } ?: ThemeMode.System
    }
    val themePreset = remember(themePresetName) {
        AppThemePreset.entries.find { it.name == themePresetName } ?: AppThemePreset.Orange
    }
    val dark = when (themeMode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val scheme = remember(dark, themePreset) { getPresetColorScheme(dark, themePreset) }
    val extended = if (dark) DarkExtendedColors else LightExtendedColors
    Palette.apply(scheme, dark, extended)

    UniversalInstallerTheme(darkTheme = dark, themePreset = themePreset, content = content)
}