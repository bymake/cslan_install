package app.cslan.install.car.advanced

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.util.Log
import app.cslan.install.common.mode.AppMode
import app.cslan.install.common.mode.AppModeStore
import java.lang.ref.WeakReference

/**
 * CarPlay 接管：不改原车 carplay.apk，只用我们自己的透明 Activity 占住 Activity 任务栈，
 * 并通过原车 CarPlay 已导出的 AIDL 查询前台状态、在倒车退出后重新请求焦点/拉起主画面。
 *
 * 模块间关系：
 * - 原车 CarPlay 投屏仍由 com.allgo.rui / carplay 负责，本类不渲染画面、不改其逻辑；
 * - [CarPlayAnchorActivity] 只负责让倒车退出后系统恢复到「CarPlay 仍在用」的栈顶；
 * - 原车 LaunchAppManager 的 notifyFrontStatus(true) → 启动/前置锚点 Activity；
 *   锚点被倒车视频覆盖后 onResume → 先 updateServerFocus()，若仍不在前台再 updateLaunchCarPlay(0)。
 */
object CarPlayTakeover {
    private const val TAG = "CarTools"

    private const val CARPLAY_PKG = "com.ts.cockpit.carplay"
    private const val LAUNCH_SERVICE = "com.ts.cockpit.carplay.aidllaunchserver.LaunchAppService"
    private const val SETTING_SERVICE = "com.ts.cockpit.carplay.aidlsettingserver.CarPlaySettingService"

    private const val LAUNCH_DESCRIPTOR = "com.ts.cockpit.carplay.aidllaunchserver.LaunchAppManager"
    private const val LISTENER_DESCRIPTOR = "com.ts.cockpit.carplay.aidllaunchserver.LaunchAppListener"
    private const val SETTING_DESCRIPTOR = "com.ts.cockpit.carplay.aidlsettingserver.CarPlaySDKDataManager"

    private const val TX_GET_CONNECT_STATE = 1
    private const val TX_GET_FRONT_STATE = 2
    private const val TX_UPDATE_LAUNCH_CARPLAY = 3
    private const val TX_REGISTER_LISTENER = 4
    private const val TX_UNREGISTER_LISTENER = 5

    private const val TX_UPDATE_SERVER_FOCUS = 3
    private const val APP_HOME = 0

    private const val USER_EXIT_FINISH_DELAY_MS = 400L
    private const val RECOVER_FALLBACK_DELAY_MS = 450L
    private const val RECOVER_RETRY_DELAY_MS = 300L
    private const val RECOVER_MAX_RETRY = 4

    private val main = Handler(Looper.getMainLooper())

    private var appContext: Context? = null
    private var bindingStarted = false
    private var launchBindRequested = false
    private var settingBindRequested = false
    private var launchBinder: IBinder? = null
    private var focusBinder: IBinder? = null
    private var listenerRegistered = false

    private var connected = false
    private var front = false
    private var anchor: WeakReference<CarPlayAnchorActivity>? = null
    private var anchorPaused = false
    private var carPlayWasActive = false
    private var recoverOnResume = false
    private var finishRunnable: Runnable? = null
    private var recoverTask: Runnable? = null

    private val listener = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            return when (code) {
                1 -> {
                    data.enforceInterface(LISTENER_DESCRIPTOR)
                    val value = data.readInt() != 0
                    reply?.writeNoException()
                    main.post { onConnectChanged(value) }
                    true
                }
                2 -> {
                    data.enforceInterface(LISTENER_DESCRIPTOR)
                    val value = data.readInt() != 0
                    reply?.writeNoException()
                    main.post { onFrontChanged(value) }
                    true
                }
                else -> super.onTransact(code, data, reply, flags)
            }
        }
    }

    private val launchConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (!bindingStarted) return
            launchBinder = service
            Log.i(TAG, "CarPlay LaunchAppService 已连接")
            if (service != null) {
                registerListener()
                refreshState()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            launchBinder = null
            listenerRegistered = false
            Log.w(TAG, "CarPlay LaunchAppService 已断开")
            main.post {
                onConnectChanged(false)
                onFrontChanged(false)
            }
        }
    }

    private val settingConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (!bindingStarted) return
            focusBinder = service
            Log.i(TAG, "CarPlay SettingService 已连接")
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            focusBinder = null
            Log.w(TAG, "CarPlay SettingService 已断开")
        }
    }

    /** 由后台任务服务在启动/配置变化时调用；幂等。 */
    fun apply(ctx: Context) {
        val app = ctx.applicationContext
        if (AppModeStore.saved(app) != AppMode.CAR || !AdvancedPrefs.carPlayTakeoverEnabled(app)) {
            shutdown()
            return
        }
        if (appContext === app && bindingStarted) return
        shutdown()
        appContext = app
        bindServices(app)
    }

    /** 关闭 CarPlay 接管或后台任务服务销毁时调用。 */
    fun shutdown() {
        val app = appContext
        unregisterListener()
        if (app != null && bindingStarted) {
            if (launchBindRequested) {
                runCatching { app.unbindService(launchConnection) }
            }
            if (settingBindRequested) {
                runCatching { app.unbindService(settingConnection) }
            }
        }
        bindingStarted = false
        launchBindRequested = false
        settingBindRequested = false
        launchBinder = null
        focusBinder = null
        listenerRegistered = false
        appContext = null
        connected = false
        front = false
        finishAnchor()
    }

    private fun bindServices(app: Context) {
        if (bindingStarted) return
        bindingStarted = true
        val launchOk = runCatching {
            app.bindService(
                Intent().setClassName(CARPLAY_PKG, LAUNCH_SERVICE),
                launchConnection,
                Context.BIND_AUTO_CREATE,
            )
        }.getOrDefault(false)
        val settingOk = runCatching {
            app.bindService(
                Intent().setClassName(CARPLAY_PKG, SETTING_SERVICE),
                settingConnection,
                Context.BIND_AUTO_CREATE,
            )
        }.getOrDefault(false)
        launchBindRequested = launchOk
        settingBindRequested = settingOk
        Log.i(TAG, "绑定原车 CarPlay 服务：launch=$launchOk setting=$settingOk")
        if (!launchOk && !settingOk) bindingStarted = false
    }

    private fun registerListener() {
        val binder = launchBinder ?: return
        listenerRegistered = transactVoid(binder, LAUNCH_DESCRIPTOR, TX_REGISTER_LISTENER) {
            it.writeStrongBinder(this.listener)
        }
        if (listenerRegistered) {
            Log.i(TAG, "已监听 CarPlay 前台状态")
        } else {
            Log.w(TAG, "注册 CarPlay 前台状态监听失败")
        }
    }

    private fun unregisterListener() {
        if (!listenerRegistered) return
        val binder = launchBinder
        listenerRegistered = false
        if (binder != null) {
            transactVoid(binder, LAUNCH_DESCRIPTOR, TX_UNREGISTER_LISTENER) {
                it.writeStrongBinder(listener)
            }
        }
    }

    private fun refreshState() {
        val binder = launchBinder ?: return
        val c = transactBool(binder, LAUNCH_DESCRIPTOR, TX_GET_CONNECT_STATE)
        val f = transactBool(binder, LAUNCH_DESCRIPTOR, TX_GET_FRONT_STATE)
        if (c != null) connected = c
        if (f != null) {
            Log.i(TAG, "CarPlay 当前状态：connected=$connected front=$f")
            // 初始状态与当前 front 相等时 onFrontChanged 不会走变化分支，这里手动同步一次。
            if (f) onFrontChanged(true) else if (carPlayWasActive && !anchorPaused) scheduleFinishIfIdle()
        }
    }

    private fun onConnectChanged(value: Boolean) {
        if (!isEnabled()) return
        if (connected == value) return
        connected = value
        Log.i(TAG, "CarPlay 连接状态：$value")
        if (!value) {
            finishAnchor()
        }
    }

    private fun onFrontChanged(value: Boolean) {
        if (!isEnabled()) return
        if (front == value) {
            if (value) showAnchor()
            return
        }
        front = value
        Log.i(TAG, "CarPlay 前台状态：$value")
        if (value) {
            carPlayWasActive = true
            cancelPendingFinish()
            showAnchor()
        } else {
            scheduleFinishIfIdle()
        }
    }

    private fun showAnchor() {
        val app = appContext ?: return
        if (!isEnabled()) return
        carPlayWasActive = true
        val intent = Intent(app, CarPlayAnchorActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION,
            )
        }
        runCatching { app.startActivity(intent) }
            .onSuccess { Log.i(TAG, "CarPlay 任务栈锚点已启动/前置") }
            .onFailure { Log.w(TAG, "启动 CarPlay 任务栈锚点失败：${it.javaClass.simpleName}: ${it.message}") }
    }

    private fun scheduleFinishIfIdle() {
        if (!carPlayWasActive || anchorPaused) return
        cancelPendingFinish()
        val task = Runnable {
            finishRunnable = null
            if (!front && !anchorPaused && carPlayWasActive) {
                Log.i(TAG, "CarPlay 已退出前台，结束任务栈锚点")
                finishAnchor()
            }
        }
        finishRunnable = task
        main.postDelayed(task, USER_EXIT_FINISH_DELAY_MS)
    }

    private fun cancelPendingFinish() {
        finishRunnable?.let { main.removeCallbacks(it) }
        finishRunnable = null
    }

    private fun finishAnchor() {
        cancelPendingFinish()
        recoverTask?.let { main.removeCallbacks(it) }
        recoverTask = null
        val old = anchor?.get()
        anchor = null
        anchorPaused = false
        carPlayWasActive = false
        recoverOnResume = false
        if (old != null && !old.isFinishing) {
            runCatching { old.finish() }
        }
    }

    fun onAnchorCreated(activity: CarPlayAnchorActivity) {
        anchor = WeakReference(activity)
        anchorPaused = false
    }

    fun onAnchorResumed(activity: CarPlayAnchorActivity) {
        if (anchor?.get() !== activity) anchor = WeakReference(activity)
        anchorPaused = false
        if (recoverOnResume) {
            recoverOnResume = false
            val app = appContext ?: return
            if (isEnabled() && carPlayWasActive) recoverCarPlay(app, 0)
        }
    }

    fun onAnchorPaused(activity: CarPlayAnchorActivity) {
        if (anchor?.get() !== activity) return
        anchorPaused = true
        cancelPendingFinish()
        if (carPlayWasActive) {
            recoverOnResume = true
            Log.i(TAG, "CarPlay 锚点被覆盖（倒车/其他页面），等待返回后恢复")
        }
    }

    fun onAnchorDestroyed(activity: CarPlayAnchorActivity) {
        if (anchor?.get() !== activity) return
        anchor = null
        anchorPaused = false
        recoverOnResume = false
    }

    private fun recoverCarPlay(app: Context, attempt: Int) {
        if (!isEnabled() || !carPlayWasActive) return
        val launch = launchBinder
        if (launch == null) {
            if (attempt < RECOVER_MAX_RETRY) {
                scheduleRecover(RECOVER_RETRY_DELAY_MS) { recoverCarPlay(app, attempt + 1) }
            } else {
                Log.w(TAG, "恢复 CarPlay 失败：LaunchAppService 未连接")
            }
            return
        }
        Log.i(TAG, "恢复 CarPlay 显示（attempt=$attempt, front=$front）")
        // 先只请求原车 CarPlay 重新拿到屏幕焦点；大多数「只是被倒车盖住」的场景这一步就能回来，不会重置 CarPlay 当前 App 页面。
        focusBinder?.let { focus ->
            val ok = transactVoid(focus, SETTING_DESCRIPTOR, TX_UPDATE_SERVER_FOCUS)
            if (!ok) Log.w(TAG, "请求 CarPlay 焦点失败")
        } ?: Log.w(TAG, "CarPlay SettingService 未连接，稍后直接尝试重新拉起")
        scheduleRecover(RECOVER_FALLBACK_DELAY_MS) {
            if (!isEnabled() || !carPlayWasActive) return@scheduleRecover
            val current = transactBool(launch, LAUNCH_DESCRIPTOR, TX_GET_FRONT_STATE)
            if (current == true) {
                Log.i(TAG, "CarPlay 焦点已恢复")
            } else {
                Log.i(TAG, "CarPlay 未回到前台，重新拉起主画面")
                val ok = transactVoid(launch, LAUNCH_DESCRIPTOR, TX_UPDATE_LAUNCH_CARPLAY) {
                    it.writeInt(APP_HOME)
                }
                if (!ok) Log.w(TAG, "重新拉起 CarPlay 失败")
            }
        }
    }

    private fun scheduleRecover(delayMs: Long, block: () -> Unit) {
        recoverTask?.let { main.removeCallbacks(it) }
        val task = Runnable {
            recoverTask = null
            block()
        }
        recoverTask = task
        main.postDelayed(task, delayMs)
    }

    private fun isEnabled(): Boolean {
        val app = appContext ?: return false
        return AppModeStore.saved(app) == AppMode.CAR && AdvancedPrefs.carPlayTakeoverEnabled(app)
    }

    private fun transactBool(binder: IBinder, descriptor: String, code: Int): Boolean? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(descriptor)
            if (!binder.transact(code, data, reply, 0)) return null
            reply.readException()
            reply.readInt() != 0
        } catch (t: Throwable) {
            Log.w(TAG, "CarPlay AIDL 调用失败 code=$code：${t.javaClass.simpleName}: ${t.message}")
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun transactVoid(
        binder: IBinder,
        descriptor: String,
        code: Int,
        writeArgs: ((Parcel) -> Unit)? = null,
    ): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(descriptor)
            writeArgs?.invoke(data)
            if (!binder.transact(code, data, reply, 0)) return false
            reply.readException()
            true
        } catch (t: Throwable) {
            Log.w(TAG, "CarPlay AIDL 调用失败 code=$code：${t.javaClass.simpleName}: ${t.message}")
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }
}
