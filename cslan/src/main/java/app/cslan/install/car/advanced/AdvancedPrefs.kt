package app.cslan.install.car.advanced

import android.content.Context
import app.cslan.install.common.mode.AppMode
import app.cslan.install.common.mode.AppModeStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * 第 1 层持久化：高级页的全部配置（登录态、各功能开关/目标/档位）都落盘到
 * SharedPreferences `advanced_panel`，重启车机、杀进程后不丢；后台服务读的也是这一份。
 *
 * 版本服务的地址已在 [AppUpdater.VERSION_API_BASE_URL] 编译期写死，不再读这里。
 */
object AdvancedPrefs {
    private const val FILE = "advanced_panel"

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    // ---- 连接与登录 ----
    fun username(ctx: Context): String = sp(ctx).getString("username", "").orEmpty()
    fun token(ctx: Context): String = sp(ctx).getString("token", "").orEmpty()
    fun tokenExpiresAt(ctx: Context): Long = sp(ctx).getLong("token_expires_at", 0L)

    fun saveSession(ctx: Context, username: String, token: String, expiresInSeconds: Long) {
        val expiresAt = System.currentTimeMillis() + expiresInSeconds * 1000L
        sp(ctx).edit()
            .putString("username", username)
            .putString("token", token)
            .putLong("token_expires_at", expiresAt)
            .commit()
    }

    fun clearSession(ctx: Context) {
        sp(ctx).edit().remove("username").remove("token").remove("token_expires_at").commit()
    }

    fun isLoggedIn(ctx: Context): Boolean {
        val token = token(ctx)
        val expires = tokenExpiresAt(ctx)
        return token.isNotBlank() && (expires == 0L || expires > System.currentTimeMillis())
    }

    // ---- 云端登录开关策略缓存 ----
    /** 返回 null 表示尚未从服务端获取过策略。 */
    fun cachedLoginRequired(ctx: Context): Boolean? =
        if (sp(ctx).contains("login_required")) sp(ctx).getBoolean("login_required", true) else null

    fun saveLoginRequired(ctx: Context, required: Boolean) {
        sp(ctx).edit().putBoolean("login_required", required).apply()
    }

    // ---- 第 2 层后台保活 ----
    fun backgroundEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("background_enabled", false)

    fun setBackgroundEnabled(ctx: Context, enabled: Boolean) {
        sp(ctx).edit().putBoolean("background_enabled", enabled).commit()
    }

    /** 至少打开一个后台功能才拉起前台服务（对应 anyEnabled()）。 */
    fun anyEnabled(ctx: Context): Boolean = backgroundEnabled(ctx)

    /**
     * 服务是否需要常驻。
     *
     * 方向盘媒体键接管（默认开启）依赖进程内动态注册的接收器：
     * 车机发的是隐式广播，清单里的静态接收器会被系统判为 Skipped，
     * 只有进程活着才收得到。所以「接管媒体键」本身也必须把服务顶起来，
     * 否则车机重启后没人注册接收器，方向盘按键就彻底失效。
     */
    fun keepAliveNeeded(ctx: Context): Boolean {
        if (AppModeStore.saved(ctx) != AppMode.CAR) return false
        val mediaActive = mediaTakeover(ctx) && takeoverSupportEnabled(ctx)
        return backgroundEnabled(ctx) || mediaActive || engineHeatEnabled(ctx) ||
            passengerEngineHeatEnabled(ctx) || hiCarEnabled(ctx) || carPlayTakeoverEnabled(ctx) ||
            networkDebugEnabled(ctx) || quickActionsEnabled(ctx)
    }

    // ---- 网络调试（手动开启本机 adbd TCP 5555，从 HiCarBridge 抽出的独立功能） ----
    fun networkDebugEnabled(ctx: Context): Boolean =
        sp(ctx).getBoolean("network_debug_enabled", false)

    fun setNetworkDebugEnabled(ctx: Context, enabled: Boolean) {
        sp(ctx).edit().putBoolean("network_debug_enabled", enabled).commit()
    }

    fun networkDebugPrevAdbEnabled(ctx: Context): Int? =
        if (sp(ctx).contains("network_debug_prev_adb")) sp(ctx).getInt("network_debug_prev_adb", 0) else null

    fun setNetworkDebugPrevAdbEnabled(ctx: Context, value: Int?) {
        sp(ctx).edit().apply {
            if (value == null) remove("network_debug_prev_adb") else putInt("network_debug_prev_adb", value)
        }.commit()
    }

    // ---- 接管支持：功能预留，下一轮接入 ----
    fun takeoverSupportEnabled(ctx: Context): Boolean =
        sp(ctx).getBoolean("takeover_support_enabled", false)

    fun setTakeoverSupportEnabled(ctx: Context, enabled: Boolean) {
        sp(ctx).edit().putBoolean("takeover_support_enabled", enabled).commit()
    }

    // ---- CarPlay 接管（透明 Activity 占位 + 原车 CarPlay 焦点恢复） ----
    fun carPlayTakeoverEnabled(ctx: Context): Boolean =
        sp(ctx).getBoolean("carplay_takeover_enabled", false)

    fun setCarPlayTakeoverEnabled(ctx: Context, enabled: Boolean) {
        sp(ctx).edit().putBoolean("carplay_takeover_enabled", enabled).commit()
    }

    // ---- HiCar（内置 OpenHC）：高级页 SYS 后台任务下的滑动开关 ----
    fun hiCarEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("hi_car_enabled", false)

    fun setHiCarEnabled(ctx: Context, enabled: Boolean) {
        sp(ctx).edit().putBoolean("hi_car_enabled", enabled).commit()
    }

    // ---- 快捷操作（悬浮侧边栏）----
    fun quickActionsEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("quick_actions_enabled", false)

    fun setQuickActionsEnabled(ctx: Context, enabled: Boolean) {
        sp(ctx).edit().putBoolean("quick_actions_enabled", enabled).commit()
    }

    // ---- 功能 6：方向盘 ----
    /** 接管媒体键默认关闭，必须由用户显式打开“接管支持 + 接管媒体键”后才生效。 */
    fun mediaTakeover(ctx: Context): Boolean = sp(ctx).getBoolean("media_takeover", false)
    fun forwardEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("forward_enabled", false)
    fun wechatForwardEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("wechat_forward_enabled", false)
    fun wechatTarget(ctx: Context): String = sp(ctx).getString("wechat_target", "wechat").orEmpty()
    fun customForwardEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("custom_forward_enabled", false)
    fun customTarget(ctx: Context): String = sp(ctx).getString("custom_target", "seat_heat").orEmpty()
    fun customAppPackage(ctx: Context): String = sp(ctx).getString("custom_app_package", "").orEmpty()
    fun customAppLabel(ctx: Context): String = sp(ctx).getString("custom_app_label", "").orEmpty()
    fun wechatAppPackage(ctx: Context): String = sp(ctx).getString("wechat_app_package", "").orEmpty()
    fun wechatAppLabel(ctx: Context): String = sp(ctx).getString("wechat_app_label", "").orEmpty()

    fun saveCustomApp(ctx: Context, packageName: String, label: String) {
        sp(ctx).edit()
            .putString("custom_app_package", packageName)
            .putString("custom_app_label", label)
            .commit()
    }

    fun saveWeChatApp(ctx: Context, packageName: String, label: String) {
        sp(ctx).edit()
            .putString("wechat_app_package", packageName)
            .putString("wechat_app_label", label)
            .commit()
    }

    fun saveWheel(
        ctx: Context,
        mediaTakeover: Boolean,
        forwardEnabled: Boolean,
        wechatForwardEnabled: Boolean,
        wechatTarget: String,
        customForwardEnabled: Boolean,
        customTarget: String,
    ) {
        sp(ctx).edit()
            .putBoolean("media_takeover", mediaTakeover)
            .putBoolean("forward_enabled", forwardEnabled)
            .putBoolean("wechat_forward_enabled", wechatForwardEnabled)
            .putString("wechat_target", wechatTarget)
            .putBoolean("custom_forward_enabled", customForwardEnabled)
            .putString("custom_target", customTarget)
            .commit()
    }

    /** 验证码到期时关闭全部高级功能开关；保留目标应用、自启动规则列表等配置，仅把开关置为关闭。 */
    fun disableAllSwitches(ctx: Context) {
        val edit = sp(ctx).edit()
            .putBoolean("background_enabled", false)
            .putBoolean("network_debug_enabled", false)
            .putBoolean("takeover_support_enabled", false)
            .putBoolean("carplay_takeover_enabled", false)
            .putBoolean("hi_car_enabled", false)
            .putBoolean("quick_actions_enabled", false)
            .putBoolean("media_takeover", false)
            .putBoolean("forward_enabled", false)
            .putBoolean("wechat_forward_enabled", false)
            .putBoolean("custom_forward_enabled", false)
            .putBoolean("engine_heat_seat_enabled", false)
            .putBoolean("passenger_engine_heat_enabled", false)
            .putBoolean("auto_start_enabled", false)
        val rules = autoStartRules(ctx)
        if (rules.isNotEmpty()) {
            val arr = JSONArray()
            rules.forEach { rule ->
                arr.put(
                    JSONObject()
                        .put("package", rule.packageName)
                        .put("label", rule.label)
                        .put("enabled", false),
                )
            }
            edit.putString("auto_start_rules", arr.toString())
        }
        edit.commit()
    }
    /** 星号键映射开启前保存的原车方向盘自定义键模式（关闭映射时恢复）。 */
    fun wheelOriginalMode(ctx: Context): Int? =
        if (sp(ctx).contains("wheel_original_mode")) sp(ctx).getInt("wheel_original_mode", 0) else null

    fun saveWheelOriginalMode(ctx: Context, mode: Int) {
        sp(ctx).edit().putInt("wheel_original_mode", mode).commit()
    }

    fun clearWheelOriginalMode(ctx: Context) {
        sp(ctx).edit().remove("wheel_original_mode").commit()
    }

    // ---- 功能 9：座椅加热联动（主驾 / 副驾各自独立开关与档位） ----
    fun engineHeatEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("engine_heat_seat_enabled", false)
    fun engineHeatLevel(ctx: Context): Int = sp(ctx).getInt("engine_heat_seat_level", 1)
    fun passengerEngineHeatEnabled(ctx: Context): Boolean =
        sp(ctx).getBoolean("passenger_engine_heat_enabled", false)
    fun passengerEngineHeatLevel(ctx: Context): Int = sp(ctx).getInt("passenger_engine_heat_level", 1)
    fun tempLinkEnabled(ctx: Context): Boolean = sp(ctx).getBoolean("temp_link_enabled", true)
    fun tempThreshold(ctx: Context): Float = sp(ctx).getFloat("temp_threshold_c", 10f)
    fun lastOutsideTemp(ctx: Context): Float? =
        if (sp(ctx).contains("last_outside_temp")) sp(ctx).getFloat("last_outside_temp", 0f) else null

    fun saveSeat(
        ctx: Context,
        engineHeatEnabled: Boolean,
        engineHeatLevel: Int,
        tempLinkEnabled: Boolean,
        tempThreshold: Float,
    ) {
        sp(ctx).edit()
            .putBoolean("engine_heat_seat_enabled", engineHeatEnabled)
            .putInt("engine_heat_seat_level", engineHeatLevel)
            .putBoolean("temp_link_enabled", tempLinkEnabled)
            .putFloat("temp_threshold_c", tempThreshold)
            .commit()
    }

    fun savePassengerSeat(ctx: Context, enabled: Boolean, level: Int) {
        sp(ctx).edit()
            .putBoolean("passenger_engine_heat_enabled", enabled)
            .putInt("passenger_engine_heat_level", level)
            .commit()
    }

    fun saveOutsideTemp(ctx: Context, temp: Float) {
        sp(ctx).edit().putFloat("last_outside_temp", temp).commit()
    }

    // ---- 功能 03：自启动（可添加多行，每行：选择应用 + 应用名称 + 滑动开关 + 删除） ----
    data class AutoStartRule(
        val packageName: String,
        val label: String,
        val enabled: Boolean,
    )

    fun autoStartRules(ctx: Context): List<AutoStartRule> {
        val raw = sp(ctx).getString("auto_start_rules", "").orEmpty()
        if (raw.isNotBlank()) {
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val pkg = o.optString("package").trim()
                    val label = o.optString("label").trim()
                    AutoStartRule(
                        packageName = pkg,
                        label = label,
                        enabled = o.optBoolean("enabled", true),
                    )
                }
            }.getOrDefault(emptyList())
        }
        // 兼容旧版单条自启动配置
        val legacyPkg = sp(ctx).getString("auto_start_package", "").orEmpty().trim()
        if (legacyPkg.isNotBlank() && sp(ctx).getBoolean("auto_start_enabled", false)) {
            val label = sp(ctx).getString("auto_start_label", "").orEmpty()
            return listOf(AutoStartRule(legacyPkg, label.ifBlank { legacyPkg }, true))
        }
        return emptyList()
    }

    fun saveAutoStartRules(ctx: Context, rules: List<AutoStartRule>) {
        val arr = JSONArray()
        rules.forEach { rule ->
            arr.put(
                JSONObject()
                    .put("package", rule.packageName)
                    .put("label", rule.label)
                    .put("enabled", rule.enabled),
            )
        }
        sp(ctx).edit().putString("auto_start_rules", arr.toString()).commit()
    }

    // ---- 后台服务状态 ----
    fun lastSyncAt(ctx: Context): Long = sp(ctx).getLong("last_sync_at", 0L)
    fun lastSyncStatus(ctx: Context): String = sp(ctx).getString("last_sync_status", "").orEmpty()

    fun saveSyncStatus(ctx: Context, status: String) {
        sp(ctx).edit()
            .putString("last_sync_status", status)
            .putLong("last_sync_at", System.currentTimeMillis())
            .commit()
    }
}