package app.pwhs.tv

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.pwhs.tv.mode.AppModeController
import app.pwhs.tv.mode.AppModeStore
import app.pwhs.tv.presentation.mode.AppModeSelectionScreen
import app.pwhs.tv.ui.components.TouchBox
import app.pwhs.tv.mode.AppMode
import app.pwhs.tv.presentation.advanced.CompactAdvancedScreen
import app.pwhs.tv.presentation.manage.ManageScreen
import app.pwhs.tv.presentation.receive.ReceiveScreen
import app.pwhs.tv.presentation.send.PhoneSendScreen
import app.pwhs.tv.presentation.settings.SettingsScreen

/**
 * 当前运行模式（TV / PHONE / CAR），由首次启动用户选择并持久化。
 * 布局与高级功能只随该模式变化，不随窗口宽度或旋转自动切换。
 */
val LocalAppMode = compositionLocalOf { AppMode.TV }

/**
 * 是否使用竖屏紧凑布局（PHONE / CAR 为 true，TV 为 false）。
 */
val LocalTvCompactLayout = compositionLocalOf { false }

/** Top-level destinations reachable from the side rail. */
private object TvRoute {
    const val RECEIVE = "receive"
    const val MANAGE = "manage"
    const val SETTINGS = "settings"
    const val ADVANCED = "advanced"
}

/** 应用主壳：按运行模式选择横屏侧边导航或竖屏底部导航。 */
@Composable
fun TvApp(
    mode: AppMode = AppMode.TV,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var showModeSwitch by remember { mutableStateOf(false) }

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
    val currentRoute = backStackEntry?.destination?.route ?: TvRoute.RECEIVE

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
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        CompactNavHost(
                            navController = navController,
                            phoneMode = mode == AppMode.PHONE,
                            showAdvanced = mode.hasAdvanced,
                            onRequestModeSwitch = { showModeSwitch = true },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    MobileBottomNav(
                        currentRoute = currentRoute,
                        phoneMode = mode == AppMode.PHONE,
                        showAdvanced = mode.hasAdvanced,
                        onSelect = { navController.switchTab(it) },
                    )
                }
            } else {
                Row(Modifier.fillMaxSize()) {
                    // Static Side Navigation Rail (Icon only)
                    Column(
                        Modifier
                            .fillMaxHeight()
                            .width(100.dp)
                            .background(MaterialTheme.colorScheme.surface)
                            // Overscan-safe: the rail background bleeds to the edge
                            .padding(start = 32.dp, end = 12.dp, top = 28.dp, bottom = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // App Logo
                        Box(
                            modifier = Modifier.fillMaxWidth().height(56.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.logo),
                                contentDescription = null,
                                modifier = Modifier.size(32.dp),
                                tint = Color.Unspecified
                            )
                        }

                        Spacer(Modifier.height(32.dp))

                        NavigationItem(
                            selected = currentRoute == TvRoute.RECEIVE,
                            onClick = { navController.switchTab(TvRoute.RECEIVE) },
                            iconRes = R.drawable.ic_apk_install,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(12.dp))
                        NavigationItem(
                            selected = currentRoute == TvRoute.MANAGE,
                            onClick = { navController.switchTab(TvRoute.MANAGE) },
                            iconRes = R.drawable.ic_delete,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(12.dp))
                        NavigationItem(
                            selected = currentRoute == TvRoute.SETTINGS,
                            onClick = { navController.switchTab(TvRoute.SETTINGS) },
                            iconRes = R.drawable.ic_setting,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    // Content Area
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        TvNavHost(
                            navController,
                            Modifier.fillMaxSize(),
                            onRequestModeSwitch = { showModeSwitch = true },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TvNavHost(
    navController: NavHostController,
    modifier: Modifier = Modifier,
    onRequestModeSwitch: () -> Unit,
) {
    NavHost(
        navController = navController,
        startDestination = TvRoute.RECEIVE,
        modifier = modifier,
    ) {
        composable(TvRoute.RECEIVE) { ReceiveScreen(modifier = Modifier.fillMaxSize()) }
        composable(TvRoute.MANAGE) { ManageScreen(modifier = Modifier.fillMaxSize()) }
        composable(TvRoute.SETTINGS) {
            SettingsScreen(
                modifier = Modifier.fillMaxSize(),
                onRequestModeSwitch = onRequestModeSwitch,
            )
        }
    }
}

/** 紧凑竖屏导航图：手机版为基础页，车机版额外包含"高级"页。 */
@Composable
private fun CompactNavHost(
    navController: NavHostController,
    phoneMode: Boolean,
    showAdvanced: Boolean,
    onRequestModeSwitch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    NavHost(
        navController = navController,
        startDestination = TvRoute.RECEIVE,
        modifier = modifier,
    ) {
        composable(TvRoute.RECEIVE) {
            if (phoneMode) {
                PhoneSendScreen(modifier = Modifier.fillMaxSize())
            } else {
                ReceiveScreen(modifier = Modifier.fillMaxSize())
            }
        }
        composable(TvRoute.MANAGE) { ManageScreen(modifier = Modifier.fillMaxSize()) }
        composable(TvRoute.SETTINGS) {
            SettingsScreen(
                modifier = Modifier.fillMaxSize(),
                onRequestModeSwitch = onRequestModeSwitch,
            )
        }
        if (showAdvanced) {
            composable(TvRoute.ADVANCED) { CompactAdvancedScreen(modifier = Modifier.fillMaxSize()) }
        }
    }
}

/**
 * Bottom-nav style tab switch: single top-level entry per tab, with the leaving tab's state saved
 * and the entered tab's state restored so it comes back exactly as the user left it.
 */
private fun NavController.switchTab(route: String) {
    if (currentDestination?.route == route) return
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun NavigationItem(
    selected: Boolean,
    onClick: () -> Unit,
    iconRes: Int,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(12.dp)
    Surface(
        onClick = onClick,
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else Color.Transparent,
            focusedContainerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            pressedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            focusedContentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
        ),
        modifier = modifier
            .height(56.dp) // Fixed height to make it a square-like button
            .clip(shape)
    ) {
        Box(
            Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MobileBottomNav(
    currentRoute: String,
    phoneMode: Boolean,
    showAdvanced: Boolean,
    onSelect: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MobileNavItem(
            selected = currentRoute == TvRoute.RECEIVE,
            onClick = { onSelect(TvRoute.RECEIVE) },
            iconRes = if (phoneMode) R.drawable.ic_send else R.drawable.ic_apk_install,
            label = stringResource(if (phoneMode) R.string.phone_send_tab else R.string.tv_nav_install),
            modifier = Modifier.weight(1f),
        )
        MobileNavItem(
            selected = currentRoute == TvRoute.MANAGE,
            onClick = { onSelect(TvRoute.MANAGE) },
            iconRes = R.drawable.ic_delete,
            label = stringResource(R.string.tv_nav_manage),
            modifier = Modifier.weight(1f),
        )
        if (showAdvanced) {
            MobileNavItem(
                selected = currentRoute == TvRoute.ADVANCED,
                onClick = { onSelect(TvRoute.ADVANCED) },
                iconRes = R.drawable.ic_advanced,
                label = "高级",
                modifier = Modifier.weight(1f),
            )
        }
        MobileNavItem(
            selected = currentRoute == TvRoute.SETTINGS,
            onClick = { onSelect(TvRoute.SETTINGS) },
            iconRes = R.drawable.ic_setting,
            label = stringResource(R.string.tv_nav_settings),
            modifier = Modifier.weight(1f),
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MobileNavItem(
    selected: Boolean,
    onClick: () -> Unit,
    iconRes: Int,
    label: String,
    modifier: Modifier = Modifier,
) {
    val fg = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    TouchBox(
        onClick = onClick,
        modifier = modifier.height(46.dp),
        shape = RoundedCornerShape(14.dp),
        backgroundColor = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = label,
                tint = fg,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = fg,
                maxLines = 1,
            )
        }
    }
}

