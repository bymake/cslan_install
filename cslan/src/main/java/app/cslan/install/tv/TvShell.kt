package app.cslan.install.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import app.cslan.install.R
import app.cslan.install.common.AppRoute
import app.cslan.install.common.presentation.receive.ReceiveScreen
import app.cslan.install.common.presentation.settings.SettingsScreen
import app.cslan.install.common.switchTab

/** 电视横屏壳：左侧图标导航栏 + 内容区。 */
@Composable
internal fun TvShell(
    navController: NavHostController,
    currentRoute: String,
    onRequestModeSwitch: () -> Unit,
) {
    Row(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxHeight()
                .width(100.dp)
                .background(MaterialTheme.colorScheme.surface)
                // Overscan-safe：侧栏背景延伸到屏幕边缘
                .padding(start = 32.dp, end = 12.dp, top = 28.dp, bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier.fillMaxWidth().height(56.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.logo),
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                    tint = Color.Unspecified,
                )
            }

            Spacer(Modifier.height(32.dp))

            NavigationItem(
                selected = currentRoute == AppRoute.RECEIVE,
                onClick = { navController.switchTab(AppRoute.RECEIVE) },
                iconRes = R.drawable.ic_apk_install,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            NavigationItem(
                selected = currentRoute == AppRoute.MANAGE,
                onClick = { navController.switchTab(AppRoute.MANAGE) },
                iconRes = R.drawable.ic_delete,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            NavigationItem(
                selected = currentRoute == AppRoute.SETTINGS,
                onClick = { navController.switchTab(AppRoute.SETTINGS) },
                iconRes = R.drawable.ic_setting,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Box(Modifier.weight(1f).fillMaxHeight()) {
            TvNavHost(
                navController = navController,
                modifier = Modifier.fillMaxSize(),
                onRequestModeSwitch = onRequestModeSwitch,
            )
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
        startDestination = AppRoute.RECEIVE,
        modifier = modifier,
    ) {
        composable(AppRoute.RECEIVE) { ReceiveScreen(modifier = Modifier.fillMaxSize()) }
        composable(AppRoute.MANAGE) { ManageScreen(modifier = Modifier.fillMaxSize()) }
        composable(AppRoute.SETTINGS) {
            SettingsScreen(
                modifier = Modifier.fillMaxSize(),
                onRequestModeSwitch = onRequestModeSwitch,
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun NavigationItem(
    selected: Boolean,
    onClick: () -> Unit,
    iconRes: Int,
    modifier: Modifier = Modifier,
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
            focusedContentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        ),
        modifier = modifier
            .height(56.dp)
            .clip(shape),
    ) {
        Box(
            Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}