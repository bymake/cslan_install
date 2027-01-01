package app.cslan.install.common

import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination

/** 顶层页面路由，电视侧栏与竖屏底栏共用。 */
internal object AppRoute {
    const val RECEIVE = "receive"
    const val MANAGE = "manage"
    const val SETTINGS = "settings"
    const val ADVANCED = "advanced"
}

/**
 * 顶层页签切换：每个页签只保留一个入口，离开页的状态保存、返回时恢复。
 */
internal fun NavController.switchTab(route: String) {
    if (currentDestination?.route == route) return
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}