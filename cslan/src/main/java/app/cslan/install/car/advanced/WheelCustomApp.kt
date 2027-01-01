package app.cslan.install.car.advanced

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.util.concurrent.Executors

/**
 * 方向盘自定义键 189 映射：打开用户选定的第三方 App。
 * 列表只展示用户自己安装的桌面应用（排除系统预装和本 App）。
 */
object WheelCustomApp {

    private const val TAG = "CarTools"
    private const val KEY_DEBOUNCE_MS = 800L
    private val lock = Any()
    private var lastTriggerAt = 0L
    private var lastWeChatTriggerAt = 0L

    data class AppEntry(val packageName: String, val label: String)

    fun listUserApps(context: Context): List<AppEntry> = runCatching {
        val app = context.applicationContext
        val pm = app.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(intent, 0)
            .mapNotNull { ri ->
                val ai = ri.activityInfo?.applicationInfo ?: return@mapNotNull null
                val pkg = ai.packageName ?: return@mapNotNull null
                if (pkg == app.packageName) return@mapNotNull null
                // 用户级应用：排除系统预装
                if ((ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0) return@mapNotNull null
                val label = runCatching { ri.loadLabel(pm).toString() }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: pkg
                AppEntry(pkg, label)
            }
            .distinctBy { it.packageName }
            .sortedWith(compareBy({ it.label.lowercase() }, { it.packageName }))
    }.onFailure {
        Log.w(TAG, "读取用户应用列表失败：${it.javaClass.simpleName}: ${it.message}")
    }.getOrDefault(emptyList())

    fun labelForPackage(context: Context, packageName: String): String {
        if (packageName.isBlank()) return ""
        return runCatching {
            val pm = context.applicationContext.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        }.getOrNull().orEmpty().ifBlank { packageName }
    }

    fun selectedPackage(context: Context): String {
        val direct = AdvancedPrefs.customAppPackage(context).trim()
        if (direct.isNotBlank()) return direct
        val target = AdvancedPrefs.customTarget(context).trim()
        return when {
            target.startsWith("pkg:") -> target.removePrefix("pkg:").trim()
            target.contains('.') && target != "seat_heat" && target != "rotate" -> target
            else -> ""
        }
    }

    fun selectedWeChatPackage(context: Context): String {
        val direct = AdvancedPrefs.wechatAppPackage(context).trim()
        if (direct.isNotBlank()) return direct
        val target = AdvancedPrefs.wechatTarget(context).trim()
        return when {
            target.startsWith("pkg:") -> target.removePrefix("pkg:").trim()
            target.contains('.') && target != "wechat" -> target
            else -> ""
        }
    }

    /** 微信键映射是否真正生效：接管支持 + 接管媒体键开启 + 映射开关开启 + 已选择目标应用。 */
    fun isWeChatMappingActive(context: Context): Boolean =
        AdvancedPrefs.takeoverSupportEnabled(context) &&
            AdvancedPrefs.mediaTakeover(context) &&
            AdvancedPrefs.wechatForwardEnabled(context) &&
            selectedWeChatPackage(context).isNotBlank()

    /** 星号键映射是否真正生效：接管支持 + 接管媒体键开启 + 星号键映射开启 + 已选择目标应用。 */
    fun isCustomMappingActive(context: Context): Boolean =
        AdvancedPrefs.takeoverSupportEnabled(context) &&
            AdvancedPrefs.mediaTakeover(context) &&
            AdvancedPrefs.customForwardEnabled(context) &&
            selectedPackage(context).isNotBlank()

    /** 星号键映射配置是否已启用（启动时同步原车键模式使用，不依赖无障碍瞬时绑定状态）。 */
    fun isCustomMappingConfigured(context: Context): Boolean =
        isCustomMappingActive(context)

    private const val GLOBAL_USER_DEFINED_BUTTON = "user_defined_button"
    private val modeSyncExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "wheel-mode-sync").apply { isDaemon = true }
    }

    /**
     * 星号键 189 的原车动作（打开蓝牙电话）由 VehicleService 独立执行，普通按键拦截拦不住。
     * 映射开启时把原车 WHEELFUN 模式改成“全屏导航(2)”：该模式下原车只发一条无界面的广播，
     * 不会拉起蓝牙电话；映射关闭时恢复用户原来的模式。
     */
    fun scheduleWheelModeSync(context: Context) {
        val app = context.applicationContext
        runCatching {
            modeSyncExecutor.execute {
                try {
                    syncWheelModeNow(app)
                } catch (t: Throwable) {
                    Log.w(TAG, "同步原车方向盘模式异常：${t.javaClass.simpleName}: ${t.message}")
                }
            }
        }.onFailure {
            Log.w(TAG, "提交原车方向盘模式同步失败：${it.javaClass.simpleName}: ${it.message}")
        }
    }

    private fun currentWheelMode(app: Context): Int = runCatching {
        Settings.Global.getInt(app.contentResolver, GLOBAL_USER_DEFINED_BUTTON, VisteonWheelMode.MODE_BLUETOOTH)
    }.getOrDefault(VisteonWheelMode.MODE_BLUETOOTH)

    private fun syncWheelModeNow(app: Context) {
        val active = isCustomMappingConfigured(app)
        val current = currentWheelMode(app)
        if (active) {
            if (AdvancedPrefs.wheelOriginalMode(app) == null) {
                AdvancedPrefs.saveWheelOriginalMode(app, current)
            }
            val target = VisteonWheelMode.MODE_FULL_BOARD_NAV
            if (current == target) {
                Log.i(TAG, "星号键映射开启：原车自定义键已是模式 $target，无需改写")
                return
            }
            val ok = VisteonWheelMode.setWheelMode(app, target)
            Log.i(TAG, "星号键映射开启：原车自定义键模式 $current → $target，结果=$ok")
        } else {
            val saved = AdvancedPrefs.wheelOriginalMode(app) ?: return
            if (current == saved) {
                AdvancedPrefs.clearWheelOriginalMode(app)
                Log.i(TAG, "星号键映射关闭：原车自定义键模式已是 $saved")
                return
            }
            val ok = VisteonWheelMode.setWheelMode(app, saved)
            Log.i(TAG, "星号键映射关闭：恢复原车自定义键模式 $current → $saved，结果=$ok")
            if (ok) AdvancedPrefs.clearWheelOriginalMode(app)
        }
    }

    fun launchPackage(context: Context, packageName: String): Boolean = runCatching {
        val app = context.applicationContext
        val launch = app.packageManager.getLaunchIntentForPackage(packageName)
            ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        app.startActivity(launch)
        true
    }.onFailure {
        Log.w(TAG, "打开应用 $packageName 失败：${it.javaClass.simpleName}: ${it.message}")
    }.getOrDefault(false)

    /** 188 微信键：接管媒体键且映射开启时打开选定应用；否则沿用原有逻辑直接打开微信。 */
    fun triggerWeChatKey(context: Context, source: String): String {
        val app = context.applicationContext
        if (AdvancedPrefs.mediaTakeover(app) && AdvancedPrefs.wechatForwardEnabled(app)) {
            return triggerWeChatMapping(app, source) ?: "188 微信键映射未选择应用"
        }
        val pm = app.packageManager
        val pkg = "com.tencent.mm"
        val disabled = runCatching {
            when (pm.getApplicationEnabledSetting(pkg)) {
                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED,
                -> true
                else -> !pm.getApplicationInfo(pkg, 0).enabled
            }
        }.getOrDefault(false)
        if (disabled) {
            val msg = "微信键：微信已被禁用"
            Log.i(TAG, "$msg source=$source")
            return msg
        }
        val ok = launchPackage(app, pkg)
        val msg = if (ok) "打开 微信（$pkg）" else "微信键：未安装微信"
        Log.i(TAG, "$msg source=$source")
        return msg
    }

    /** 物理微信键（188）映射：仅在开关开启且已选择应用时生效，返回 null 表示不参与原有流程。 */
    fun triggerWeChatMapping(context: Context, source: String): String? {
        val app = context.applicationContext
        if (!AdvancedPrefs.takeoverSupportEnabled(app)) return null
        if (!AdvancedPrefs.mediaTakeover(app)) return null
        if (!AdvancedPrefs.wechatForwardEnabled(app)) return null
        val pkg = selectedWeChatPackage(app)
        if (pkg.isBlank()) return "188 微信键映射未选择应用"
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            if (now - lastWeChatTriggerAt < KEY_DEBOUNCE_MS) return "188 微信键映射已忽略（去抖）"
            lastWeChatTriggerAt = now
        }
        val label = labelForPackage(app, pkg)
        val ok = launchPackage(app, pkg)
        val msg = if (ok) "188 微信键映射打开 $label（$pkg）" else "188 微信键映射打开失败：$label（$pkg）"
        Log.i(TAG, "$msg source=$source")
        return msg
    }

    /** 自启动：按已保存的多行配置，开机时打开所有启用项对应的应用。 */
    fun triggerAutoStart(context: Context, source: String): String {
        val app = context.applicationContext
        val rules = AdvancedPrefs.autoStartRules(app).filter { it.enabled && it.packageName.isNotBlank() }
        if (rules.isEmpty()) {
            Log.i(TAG, "自启动未配置启用项 source=$source")
            return "自启动未配置启用项"
        }
        val opened = mutableListOf<String>()
        val failed = mutableListOf<String>()
        for (rule in rules) {
            val label = rule.label.ifBlank { labelForPackage(app, rule.packageName) }
            if (launchPackage(app, rule.packageName)) {
                opened += "$label（${rule.packageName}）"
            } else {
                failed += "$label（${rule.packageName}）"
            }
        }
        val msg = buildString {
            append("自启动打开 ${opened.size}/${rules.size} 个应用")
            if (opened.isNotEmpty()) append("：${opened.joinToString("、")}")
            if (failed.isNotEmpty()) append("；失败：${failed.joinToString("、")}")
        }
        Log.i(TAG, "$msg source=$source")
        return msg
    }

    /** 方向盘 189 键触发：按已保存映射打开选定的用户 App（带 800ms 去抖）。 */
    fun triggerCustomKey(context: Context, source: String): String {
        val app = context.applicationContext
        if (!AdvancedPrefs.takeoverSupportEnabled(app)) {
            Log.i(TAG, "189 未开启接管支持，不执行映射 source=$source")
            return "189 请先开启接管支持"
        }
        if (!AdvancedPrefs.mediaTakeover(app)) {
            Log.i(TAG, "189 未开启接管媒体键，不执行映射 source=$source")
            return "189 请先开启接管媒体键"
        }
        if (!AdvancedPrefs.customForwardEnabled(app)) {
            Log.i(TAG, "189 星号键未开启映射，忽略 source=$source")
            return "189 未开启星号键映射"
        }
        val pkg = selectedPackage(app)
        if (pkg.isBlank()) {
            Log.i(TAG, "189 自定义键未选择应用 source=$source")
            return "星号键 未选择应用"
        }
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            if (now - lastTriggerAt < KEY_DEBOUNCE_MS) return "189 按键已忽略（去抖）"
            lastTriggerAt = now
        }
        val label = labelForPackage(app, pkg)
        val ok = launchPackage(app, pkg)
        val msg = if (ok) "189 打开 $label（$pkg）" else "189 打开失败：$label（$pkg）"
        Log.i(TAG, "$msg source=$source")
        return msg
    }
}