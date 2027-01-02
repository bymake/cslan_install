package app.cslan.install.car.advanced

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent

/**
 * 方向盘媒体键派发器。
 *
 * 车机广播入口：com.ts.cockpit.carplay.action.media + extra carplay_media_type
 *   3 = 下一首 → KEYCODE_MEDIA_NEXT(87)
 *   4 = 上一首 → KEYCODE_MEDIA_PREVIOUS(88)
 *
 * 优先级（见 WheelKeyAccessibilityService / WheelMediaReceiver）：
 *   HiCar → CarPlay → 原车 → 第三方白名单
 *
 * 这里只处理「第三方白名单」这一段：
 *   1. 网易云 IoT 在播或在前台 → 发 SWC_MEDIA_KEY 广播；
 *   2. 抖音严格前台 → 无障碍竖滑；
 *   3. 白名单内的 MediaSession 应用（汽水音乐等）→ 直连活动 MediaController
 *      skipToNext/skipToPrevious；后台只认 PLAYING/BUFFERING，前台可接受 PAUSED。
 *
 * 未命中第三方时 handled=false，由调用方原样放行原车按键，不注入任何媒体键。
 */
object MediaKeyDispatcher {

    private const val TAG = "CarTools"

    private val DEBOUNCE_LOCK = Any()
    private const val DEBOUNCE_MS = 800L
    @Volatile
    private var lastDirection: String = ""
    @Volatile
    private var lastDispatchAt: Long = 0L

    // ---- 车机广播入口常量 ----
    const val ACTION_CARPLAY_MEDIA = "com.ts.cockpit.carplay.action.media"
    const val EXTRA_CARPLAY_MEDIA_TYPE = "carplay_media_type"
    const val MEDIA_TYPE_NEXT = 3
    const val MEDIA_TYPE_PREVIOUS = 4
    const val ACTION_CARPLAY_MEDIA_FAST = "com.ts.cockpit.carplay.action.media.fast"
    const val ACTION_CARPLAY_SIRIKEY = "com.ts.cockpit.carplay.action.sirikey"
    const val EXTRA_CARPLAY_SIRIKEY_TYPE = "carplay_sirikey_type"

    // ---- 车机与开放平台协议常量 ----
    const val ACTION_SWC_MEDIA_KEY = "hozon.intent.action.SWC_MEDIA_KEY"
    const val PKG_NETEASE_IOT = "com.netease.cloudmusic.iot"
    const val NETEASE_RECEIVER = "com.netease.cloudmusic.iot.mediacenter.MediaButtonEventReceiver"
    const val NETEASE_KEY_EXTRA = "KeyEvent.keyCode"
    const val PKG_DOUYIN = "com.ss.android.ugc.aweme"
    const val PKG_LUNA = "com.luna.music"
    const val PKG_SYSTEMUI = "com.android.systemui"

    /** 第三方 MediaSession 白名单（汽水音乐等支持媒体会话切歌的应用）。 */
    private val MEDIA_SESSION_WHITELIST = listOf(
        PKG_LUNA,
        "com.netease.cloudmusic",
        "com.tencent.qqmusiccar", "com.tencent.qqmusic",
        "com.kugou.android.auto", "com.kugou.android",
        "cn.kuwo.kwmusiccar", "cn.kuwo.player",
        "com.ximalaya.ting.android.car", "com.ximalaya.ting.android",
        "com.bilibili.bilithings", "com.apple.android.music", AuxioPlayback.PACKAGE,
    )
    private val MEDIA_SESSION_WHITELIST_SET = MEDIA_SESSION_WHITELIST.toSet()

    data class DispatchResult(val handled: Boolean, val channel: String)

    fun directionFor(carplayMediaType: Int): String? = when (carplayMediaType) {
        MEDIA_TYPE_NEXT -> "next"
        MEDIA_TYPE_PREVIOUS -> "previous"
        else -> null
    }

    fun keyCodeFor(direction: String): Int = when (direction) {
        "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
        "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
        else -> throw IllegalArgumentException("未知的媒体方向参数：$direction")
    }

    private fun typeFor(direction: String): Int = when (direction) {
        "next" -> MEDIA_TYPE_NEXT
        "previous" -> MEDIA_TYPE_PREVIOUS
        else -> throw IllegalArgumentException("未知的媒体方向参数：$direction")
    }

    /** 媒体类型映射：3→下一首(87)、4→上一首(88)，其它返回 null。 */
    private fun keyCode(type: Int): Int? = when (type) {
        MEDIA_TYPE_NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
        MEDIA_TYPE_PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
        else -> null
    }

    /**
     * 方向盘按键入口：只走第三方白名单。
     * 返回 handled=true 表示已经派发给第三方，调用方可以消费按键；
     * handled=false 表示未命中，调用方必须放行原车按键。
     */
    fun handleWheel(context: Context, direction: String): DispatchResult {
        val app = context.applicationContext
        val type = typeFor(direction)
        val now = SystemClock.elapsedRealtime()
        synchronized(DEBOUNCE_LOCK) {
            if (direction == lastDirection && now - lastDispatchAt < DEBOUNCE_MS) {
                Log.d(TAG, "重复媒体键 $direction 已忽略（去抖）")
                return DispatchResult(true, "重复按键已忽略")
            }
        }
        val result = runCatching { dispatchThirdParty(app, type) }.getOrElse { err ->
            Log.w(TAG, "媒体键派发异常：${err.message}")
            DispatchResult(false, "派发失败：${err.message}")
        }
        if (result.handled) {
            synchronized(DEBOUNCE_LOCK) {
                lastDirection = direction
                lastDispatchAt = SystemClock.elapsedRealtime()
            }
        }
        Log.i(TAG, "方向盘媒体键 direction=$direction handled=${result.handled} channel=${result.channel}")
        return result
    }

    /** 清掉 800ms 去抖状态（开关切换 / 高级页按钮点击时调用，避免"刚按过就被吞"）。 */
    fun resetDebounce() {
        synchronized(DEBOUNCE_LOCK) {
            lastDirection = ""
            lastDispatchAt = 0L
        }
    }

    /**
     * 高级页「上一首 / 下一首」按钮使用，与方向盘媒体键共用第三方白名单；
     * 按钮是手动测试，未命中第三方时允许直接发一对系统媒体键，不拉起播放器。
     */
    fun dispatchFromUi(context: Context, direction: String): String {
        val app = context.applicationContext
        resetDebounce()
        val type = typeFor(direction)
        val code = keyCode(type) ?: return "未知媒体类型 $type"
        val result = runCatching { dispatchThirdParty(app, type) }.getOrElse { err ->
            Log.w(TAG, "媒体键派发异常：${err.message}")
            DispatchResult(false, "派发失败：${err.message}")
        }
        if (result.handled) return result.channel
        val audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return "无音频服务"
        val ok = runCatching {
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            true
        }.onFailure { Log.w(TAG, "系统媒体键派发失败：${it.message}") }.getOrDefault(false)
        return if (ok) "系统媒体键" else "系统媒体键派发失败"
    }

    /**
     * 车机方向盘广播入口（WheelMediaReceiver）：
     * 优先走第三方白名单/MediaSession；只有确认本地存在第三方播放目标、但白名单派发失败时，
     * 才用系统媒体键兜底。没有本地目标则返回空串，让原车继续处理，避免误伤 CarPlay/原厂播放器。
     */
    fun dispatchFromBroadcast(context: Context, direction: String): String {
        val app = context.applicationContext
        val result = handleWheel(app, direction)
        if (result.handled) {
            Log.i(TAG, "广播媒体键 direction=$direction 已派发 channel=${result.channel}")
            return result.channel
        }
        val top = topPackage(app)
        if (!hasLocalTarget(app, top)) {
            Log.i(TAG, "广播媒体键 direction=$direction 无本地第三方目标，保持原车处理")
            return ""
        }
        val type = typeFor(direction)
        val code = keyCode(type) ?: return ""
        val audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (audio == null) {
            Log.w(TAG, "广播媒体键系统兜底失败：无音频服务")
            return ""
        }
        val ok = runCatching {
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            true
        }.onFailure {
            Log.w(TAG, "广播媒体键系统兜底失败：${it.javaClass.simpleName}: ${it.message}")
        }.getOrDefault(false)
        return if (ok) "系统媒体键兜底" else ""
    }

    /** 当前是否有本地第三方播放器在播/前台可见（用于广播入口判断是否兜底，不误伤 CarPlay）。 */
    private fun hasLocalTarget(context: Context, top: String? = topPackage(context)): Boolean {
        if (isNeteasePlaying(context) || isNeteaseForeground(context)) return true
        if (top == PKG_DOUYIN) return true
        val controllers = activeSessionControllers(context)
        return controllers.any { c ->
            c.packageName in MEDIA_SESSION_WHITELIST_SET && sessionAllowed(c, top)
        }
    }

    // ======================================================================
    // 第三方白名单派发
    // ======================================================================

    private fun dispatchThirdParty(context: Context, type: Int): DispatchResult {
        val code = keyCode(type) ?: return DispatchResult(false, "未知媒体类型 $type")

        // 1) 网易云 IoT：在播或前台 → 走它的方向盘广播协议
        val playing = isNeteasePlaying(context)
        val foreground = isNeteaseForeground(context)
        if (playing || foreground) {
            val swc = neteaseSwcIntent(type) ?: return DispatchResult(false, "未知媒体类型 $type")
            runCatching { context.sendBroadcast(swc) }
                .onFailure { Log.w(TAG, "网易云 SWC 广播失败：${it.message}") }
            val neteaseLabel = appLabel(context, PKG_NETEASE_IOT).ifBlank { "网易云" }
            return DispatchResult(true, "$neteaseLabel IoT SWC 广播")
        }

        val top = topPackage(context)

        // 2) 抖音：只认严格前台，用上下滑切换；后台不处理
        if (top == PKG_DOUYIN) {
            val next = type == MEDIA_TYPE_NEXT
            val swiped = WheelKeyAccessibilityService.swipeVertical(next)
            Log.i(TAG, "douyin swipe next=$next ok=$swiped")
            return if (swiped) {
                DispatchResult(true, if (next) "抖音上滑·下一个" else "抖音下滑·上一个")
            } else {
                DispatchResult(false, "抖音前台手势失败，放行")
            }
        }

        // 3) 白名单内的 MediaSession 应用（汽水音乐等）
        skipViaWhitelistedSession(context, type, top)?.let { return DispatchResult(true, it) }

        return DispatchResult(false, "未命中第三方播放器")
    }

    // ---- 辅助方法 ----

    private fun activeSessionControllers(context: Context): List<MediaController> = runCatching {
        val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            ?: return emptyList()
        val listener = ComponentName(context, CarToolsNotificationListener::class.java)
        msm.getActiveSessions(listener).orEmpty().toList()
    }.onFailure {
        Log.w(TAG, "读取活动媒体会话失败（通知使用权未开启？）：${it.javaClass.simpleName}: ${it.message}")
    }.getOrDefault(emptyList())

    /**
     * 会话状态是否允许切歌：
     *   - 播放中/缓冲中：前台、后台都算在播；
     *   - 暂停/连接中：只有该应用在前台/可见时才算目标，避免后台暂停的会话误拦原车。
     */
    private fun sessionAllowed(controller: MediaController, top: String?): Boolean {
        val pkg = controller.packageName ?: return false
        val state = runCatching { controller.playbackState?.state }.getOrNull()
        val foreground = top == pkg || VisiblePackages.contains(pkg)
        return when (state) {
            PlaybackState.STATE_PLAYING,
            PlaybackState.STATE_BUFFERING,
            -> true
            PlaybackState.STATE_PAUSED,
            PlaybackState.STATE_CONNECTING,
            -> foreground
            else -> false
        }
    }

    private fun sessionRank(controller: MediaController): Int {
        val state = runCatching { controller.playbackState?.state }.getOrNull()
        val priority = MEDIA_SESSION_WHITELIST.indexOf(controller.packageName).let {
            if (it < 0) MEDIA_SESSION_WHITELIST.size + 1 else it
        }
        val stateRank = if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) 0 else 1
        return stateRank * 100 + priority
    }

    private fun skipWithController(context: Context, controller: MediaController, type: Int, from: String): String? {
        val pkg = controller.packageName ?: return null
        val controls = controller.transportControls
        val next = type == MEDIA_TYPE_NEXT
        val ok = runCatching {
            if (next) controls.skipToNext() else controls.skipToPrevious()
            true
        }.getOrDefault(false)
        Log.i(TAG, "session skip($from) pkg=$pkg next=$next ok=$ok")
        if (!ok) return null
        val label = appLabel(context, pkg)
        return if (label.isNotBlank()) "$label 已发送" else "已发送"
    }

    /** 直连白名单应用的活动 MediaSession 切歌；不拉起前台、不注入系统按键。 */
    private fun skipViaWhitelistedSession(context: Context, type: Int, top: String?): String? {
        val controllers = activeSessionControllers(context)
        if (controllers.isEmpty()) return null
        val candidates = controllers
            .filter { c -> c.packageName in MEDIA_SESSION_WHITELIST_SET && sessionAllowed(c, top) }
            .sortedBy { c -> sessionRank(c) }
        for (c in candidates) {
            skipWithController(context, c, type, "whitelist")?.let { return it }
        }
        return null
    }

    private fun appLabel(context: Context, packageName: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString().trim()
    }.getOrDefault("")

    private fun installed(context: Context, packageName: String): Boolean = runCatching {
        context.packageManager.getPackageInfo(packageName, 0)
        true
    }.getOrDefault(false)

    private fun isNeteaseForeground(context: Context): Boolean {
        val top = topPackage(context)
        return top == PKG_NETEASE_IOT || VisiblePackages.contains(PKG_NETEASE_IOT)
    }

    private fun isNeteasePlaying(context: Context): Boolean {
        if (!installed(context, PKG_NETEASE_IOT)) return false
        NeteasePlayback.ensure(context)
        return NeteasePlayback.isPlaying()
    }

    private fun neteaseSwcIntent(type: Int): Intent? {
        val code = keyCode(type) ?: return null
        return Intent(ACTION_SWC_MEDIA_KEY)
            .setClassName(PKG_NETEASE_IOT, NETEASE_RECEIVER)
            .putExtra(NETEASE_KEY_EXTRA, code)
    }

    @Suppress("DEPRECATION")
    private fun topPackage(context: Context): String? {
        VisiblePackages.top()?.let { return it }
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.getRunningTasks(1).firstOrNull()?.topActivity?.packageName
        }.getOrNull()
    }
}
