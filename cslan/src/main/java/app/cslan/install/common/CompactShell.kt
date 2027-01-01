package app.cslan.install.common

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.cslan.install.R
import app.cslan.install.car.AdvancedGateScreen
import app.cslan.install.common.presentation.receive.ReceiveScreen
import app.cslan.install.common.presentation.settings.SettingsScreen
import app.cslan.install.common.ui.components.TouchBox
import app.cslan.install.phone.PhoneSendScreen
import app.cslan.install.tv.ManageScreen

/** 竖屏紧凑壳：内容区 + 底部导航，手机与车机共用。 */
@Composable
internal fun CompactShell(
    navController: NavHostController,
    currentRoute: String,
    phoneMode: Boolean,
    showAdvanced: Boolean,
    onRequestModeSwitch: () -> Unit,
    onEnableAdvanced: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CompactNavHost(
                navController = navController,
                phoneMode = phoneMode,
                onRequestModeSwitch = onRequestModeSwitch,
                onEnableAdvanced = onEnableAdvanced,
                modifier = Modifier.fillMaxSize(),
            )
        }
        MobileBottomNav(
            currentRoute = currentRoute,
            phoneMode = phoneMode,
            showAdvanced = showAdvanced,
            onSelect = { navController.switchTab(it) },
        )
    }
}

/** 紧凑竖屏导航图：手机版为基础页，车机版额外包含“高级”页。 */
@Composable
private fun CompactNavHost(
    navController: NavHostController,
    phoneMode: Boolean,
    onRequestModeSwitch: () -> Unit,
    onEnableAdvanced: () -> Unit,
    modifier: Modifier = Modifier,
) {
    NavHost(
        navController = navController,
        startDestination = AppRoute.RECEIVE,
        modifier = modifier,
    ) {
        composable(AppRoute.RECEIVE) {
            if (phoneMode) {
                PhoneSendScreen(modifier = Modifier.fillMaxSize())
            } else {
                ReceiveScreen(modifier = Modifier.fillMaxSize())
            }
        }
        composable(AppRoute.MANAGE) { ManageScreen(modifier = Modifier.fillMaxSize()) }
        composable(AppRoute.SETTINGS) {
            SettingsScreen(
                modifier = Modifier.fillMaxSize(),
                onRequestModeSwitch = onRequestModeSwitch,
                onEnableAdvanced = onEnableAdvanced,
            )
        }
        composable(AppRoute.ADVANCED) { AdvancedGateScreen(modifier = Modifier.fillMaxSize()) }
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
            selected = currentRoute == AppRoute.RECEIVE,
            onClick = { onSelect(AppRoute.RECEIVE) },
            iconRes = if (phoneMode) R.drawable.ic_send else R.drawable.ic_apk_install,
            label = stringResource(if (phoneMode) R.string.phone_send_tab else R.string.tv_nav_install),
            modifier = Modifier.weight(1f),
        )
        MobileNavItem(
            selected = currentRoute == AppRoute.MANAGE,
            onClick = { onSelect(AppRoute.MANAGE) },
            iconRes = R.drawable.ic_delete,
            label = stringResource(R.string.tv_nav_manage),
            modifier = Modifier.weight(1f),
        )
        if (showAdvanced) {
            MobileNavItem(
                selected = currentRoute == AppRoute.ADVANCED,
                onClick = { onSelect(AppRoute.ADVANCED) },
                iconRes = R.drawable.ic_advanced,
                label = "高级",
                modifier = Modifier.weight(1f),
            )
        }
        MobileNavItem(
            selected = currentRoute == AppRoute.SETTINGS,
            onClick = { onSelect(AppRoute.SETTINGS) },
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