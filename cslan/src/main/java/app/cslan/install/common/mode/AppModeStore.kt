package app.cslan.install.common.mode

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.core.content.getSystemService

/**
 * 运行模式的持久化与首次推荐。
 *
 * 使用同步可读的 SharedPreferences，保证 Application.onCreate / 广播接收器 / 服务在进程被系统拉起的
 * 第一时间就能判断当前是不是车机模式，无需等待 DataStore 协程初始化。
 */
object AppModeStore {

    private const val PREFS_FILE = "app_mode"
    private const val KEY_MODE = "selected_mode"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    /** 尚未由用户选择过时返回 null。 */
    fun saved(context: Context): AppMode? =
        AppMode.fromStored(prefs(context).getString(KEY_MODE, null))

    fun save(context: Context, mode: AppMode) {
        prefs(context).edit().putString(KEY_MODE, mode.storageValue).apply()
    }

    /**
     * 仅用于首次启动时预选推荐项，绝不自动写盘覆盖用户选择。
     * 判断优先使用系统设备类型，而不是单纯看分辨率。
     */
    fun suggested(context: Context): AppMode {
        val app = context.applicationContext
        val uiMode = app.getSystemService<UiModeManager>()?.currentModeType
            ?: Configuration.UI_MODE_TYPE_UNDEFINED
        if (uiMode == Configuration.UI_MODE_TYPE_TELEVISION) return AppMode.TV
        if (uiMode == Configuration.UI_MODE_TYPE_CAR) return AppMode.CAR

        val pm = app.packageManager
        val tvFeature = runCatching {
            @Suppress("DEPRECATION")
            pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION) ||
                pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        }.getOrDefault(false)
        if (tvFeature) return AppMode.TV

        return AppMode.PHONE
    }
}