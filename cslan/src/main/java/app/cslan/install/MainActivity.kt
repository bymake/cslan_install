package app.cslan.install

import android.content.pm.ActivityInfo
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.cslan.core.data.local.SharedPrefsKeys
import androidx.lifecycle.lifecycleScope
import app.cslan.install.common.presentation.receive.ExternalApkIntake
import app.cslan.core.data.local.dataStore
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.launch
import app.cslan.core.presentation.onboarding.OnboardingScreen
import app.cslan.install.common.mode.AppMode
import app.cslan.install.common.mode.AppModeController
import app.cslan.install.common.mode.AppModeStore
import app.cslan.install.common.presentation.mode.AppModeSelectionScreen
import app.cslan.install.common.presentation.splash.SplashScreen
import app.cslan.install.common.ui.theme.OnboardingThemeBridge
import app.cslan.install.common.ui.theme.UniversalInstallerTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map

import androidx.datastore.preferences.core.stringPreferencesKey
import app.cslan.core.domain.AppThemePreset
import app.cslan.core.domain.ThemeMode

import app.cslan.install.common.util.LocaleHelper

private const val MIN_SPLASH_MS = 1500L

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    /** singleTop: a second "Open with" while we're already running lands here, not in onCreate. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeInExternalApks(intent)
    }

    /**
     * Stage anything another app opened with us and publish it as the pending install (#94).
     *
     * The intent is marked consumed so an Activity recreate — a locale change, say — doesn't
     * ingest the same APK a second time. TvReceiverState replays the last arrival, so this works
     * even while onboarding is still on screen: the card is waiting once the receive tab appears.
     */
    private fun takeInExternalApks(intent: Intent?) {
        val uris = ExternalApkIntake.urisFrom(intent)
        if (uris.isEmpty()) return
        ExternalApkIntake.markConsumed(intent)
        lifecycleScope.launch {
            uris.forEach { ExternalApkIntake.accept(applicationContext, it) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app.cslan.install.common.telemetry.TelemetryInit.init(applicationContext)
        takeInExternalApks(intent)

        // Only play the brand splash on a genuine cold start — not on config-change/locale recreate,
        // which would otherwise replay the full splash and feel like a reset.
        val coldStart = savedInstanceState == null

        setContent {
            val themeModeName by dataStore.data
                .map { it[stringPreferencesKey("theme_mode")] ?: ThemeMode.System.name }
                .collectAsState(initial = ThemeMode.System.name)

            val themeMode = remember(themeModeName) {
                ThemeMode.entries.find { it.name == themeModeName } ?: ThemeMode.System
            }

            val themePresetName by dataStore.data
                .map { it[stringPreferencesKey("theme_preset")] ?: AppThemePreset.Orange.name }
                .collectAsState(initial = AppThemePreset.Orange.name)
            val themePreset = remember(themePresetName) {
                AppThemePreset.entries.find { it.name == themePresetName } ?: AppThemePreset.Orange
            }

            UniversalInstallerTheme(themeMode = themeMode, themePreset = themePreset) {
                val onboardingCompleted by dataStore.data
                    .map { it[SharedPrefsKeys.ONBOARDING_COMPLETED] ?: false }
                    .collectAsState(initial = null)

                var appMode by remember { mutableStateOf(AppModeStore.saved(applicationContext)) }

                // Splash stays up until (a) the minimum brand-display time has elapsed AND
                // (b) preferences have resolved so we know which screen to reveal underneath.
                var minElapsed by remember { mutableStateOf(!coldStart) }
                LaunchedEffect(Unit) {
                    if (coldStart) {
                        delay(MIN_SPLASH_MS)
                        minElapsed = true
                    }
                }
                // Gate on coldStart too: on a locale recreate, onboardingCompleted is briefly null
                // again, which would otherwise flash the splash for a frame before fading out.
                val showSplash = coldStart && (onboardingCompleted == null || !minElapsed)

                Box(Modifier.fillMaxSize()) {
                    when (onboardingCompleted) {
                        false -> {
                            val scope = androidx.compose.runtime.rememberCoroutineScope()
                            // Bridge the TV brand palette into the shared (mobile-material3) onboarding.
                            OnboardingThemeBridge(themeMode) {
                                OnboardingScreen(onFinish = {
                                    scope.launch {
                                        dataStore.edit { prefs ->
                                            prefs[SharedPrefsKeys.ONBOARDING_COMPLETED] = true
                                        }
                                    }
                                })
                            }
                        }

                        true -> {
                            val mode = appMode
                            // 电视版固定横屏；手机版/车机版跟随系统旋转。
                            LaunchedEffect(mode) {
                                if (mode != null) {
                                    val desired = if (mode == AppMode.TV) {
                                        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                                    } else {
                                        ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                                    }
                                    if (requestedOrientation != desired) requestedOrientation = desired
                                }
                            }
                            if (mode == null) {
                                // 首次启动：让用户显式选择使用模式，不自动按分辨率决定。
                                val suggested = remember { AppModeStore.suggested(applicationContext) }
                                AppModeSelectionScreen(
                                    initialMode = suggested,
                                    onConfirm = { chosen ->
                                        AppModeController.selectMode(applicationContext, chosen)
                                        appMode = chosen
                                    },
                                )
                            } else {
                                LaunchedEffect(mode) {
                                    if (mode == AppMode.PHONE) {
                                        app.cslan.core.receiver.TvReceiver.stop()
                                    } else {
                                        app.cslan.core.receiver.TvReceiver.start(applicationContext)
                                    }
                                }
                                CslanApp(mode = mode)
                            }
                        }

                        null -> Unit // splash covers the screen while prefs load
                    }

                    // Single splash instance; AnimatedVisibility owns the only fade.
                    AnimatedVisibility(visible = showSplash, enter = fadeIn(), exit = fadeOut()) {
                        SplashScreen()
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        app.cslan.core.receiver.TvReceiver.stop()
    }
}
