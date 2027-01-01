package app.cslan.install

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.tv.material3.MaterialTheme
import app.cslan.install.common.AppRoute
import app.cslan.install.common.CompactShell
import app.cslan.install.common.switchTab
import app.cslan.install.car.AdvancedGate
import app.cslan.install.common.mode.AppMode
import app.cslan.install.common.mode.AppModeController
import app.cslan.install.common.mode.AppModeStore
import app.cslan.install.common.presentation.mode.AppModeSelectionScreen
import app.cslan.install.tv.TvShell

/**
 * 当前运行模式（TV / PHONE / CAR），由首次启动用户选择并持久化。
 * 布局与高级功能只随该模式变化，不随窗口宽度或旋转自动切换。
 */
val LocalAppMode = compositionLocalOf { AppMode.TV }

/**
 * 是否使用竖屏紧凑布局（PHONE / CAR 为 true，TV 为 false）。
 */
val LocalTvCompactLayout = compositionLocalOf { false }

/** 应用主壳：按运行模式选择电视横屏壳或竖屏紧凑壳。 */
@Composable
fun CslanApp(
    mode: AppMode = AppMode.TV,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var showModeSwitch by remember { mutableStateOf(false) }
    var advancedMenuVisible by remember { mutableStateOf(AdvancedGate.isMenuVisible(context)) }

    // 设置页切换模式：全屏显示选择页，避免被紧凑底栏和缩放后的内容区挤压。
    if (showModeSwitch) {
        val current = remember { AppModeStore.saved(context) ?: mode }
        AppModeSelectionScreen(
            initialMode = current,
            allowBack = true,
            onBack = { showModeSwitch = false },
            onConfirm = { chosen ->
                if (chosen == current) {
                    showModeSwitch = false
                } else {
                    AppModeController.selectMode(context, chosen)
                    (context as? Activity)?.recreate()
                }
            },
        )
        return
    }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: AppRoute.RECEIVE

    BoxWithConstraints(
        modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface),
    ) {
        // 布局只由用户选择的运行模式决定。
        val compact = mode.isCompact
        // Auto-scale the compact layout: designed at 360x640dp, enlarged uniformly on
        // wider/taller screens (capped at 2x) so fonts/buttons/cards scale with the display.
        // 以宽高共同约束，避免横屏时只按宽度放大导致内容区被撑成超大字号。
        val baseDensity = LocalDensity.current
        val compactScale = if (compact) {
            minOf(maxWidth.value / 360f, maxHeight.value / 640f).coerceIn(1f, 2f)
        } else 1f
        // 电视版按 960dp 宽设计：在手机横屏等较窄窗口下按比例缩小密度，保持三栏布局完整。
        val tvScale = if (!compact && maxWidth.value < 960f) {
            (maxWidth.value / 960f).coerceIn(0.6f, 1f)
        } else 1f
        val effectiveDensity = when {
            compact -> Density(baseDensity.density * compactScale, baseDensity.fontScale)
            tvScale < 1f -> Density(baseDensity.density * tvScale, baseDensity.fontScale)
            else -> baseDensity
        }
        CompositionLocalProvider(
            LocalAppMode provides mode,
            LocalTvCompactLayout provides compact,
            LocalDensity provides effectiveDensity,
        ) {
            if (compact) {
                CompactShell(
                    navController = navController,
                    currentRoute = currentRoute,
                    phoneMode = mode == AppMode.PHONE,
                    showAdvanced = mode.hasAdvanced && advancedMenuVisible,
                    onRequestModeSwitch = { showModeSwitch = true },
                    onEnableAdvanced = {
                        AdvancedGate.enableMenu(context)
                        advancedMenuVisible = true
                        navController.switchTab(AppRoute.ADVANCED)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                TvShell(
                    navController = navController,
                    currentRoute = currentRoute,
                    onRequestModeSwitch = { showModeSwitch = true },
                )
            }
            app.cslan.install.common.StartupDialogs()
        }
    }
}