package app.cslan.install.car.advanced

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.WindowManager

/**
 * CarPlay 任务栈锚点：全屏透明、不抢焦点、不拦截触摸。
 *
 * 原车 CarPlay 画面由 com.allgo.rui 叠在应用窗口之上；这个 Activity 只负责在
 * CarPlay 在前台时占住 Activity 栈顶。倒车视频退出后系统恢复到它，[CarPlayTakeover]
 * 便会在 onResume 里把原车 CarPlay 显示重新叫回来。
 */
class CarPlayAnchorActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        window.addFlags(flags)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.decorView.setBackgroundColor(Color.TRANSPARENT)
        CarPlayTakeover.onAnchorCreated(this)
    }

    override fun onResume() {
        super.onResume()
        CarPlayTakeover.onAnchorResumed(this)
    }

    override fun onPause() {
        CarPlayTakeover.onAnchorPaused(this)
        super.onPause()
    }

    override fun onDestroy() {
        CarPlayTakeover.onAnchorDestroyed(this)
        super.onDestroy()
    }

    @Deprecated("透明锚点不处理返回键，避免误结束占位")
    override fun onBackPressed() {
        // 不调用 super，不结束锚点；按键正常由 CarPlay 或上层系统消费。
    }
}
