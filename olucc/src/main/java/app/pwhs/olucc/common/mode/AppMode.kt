package app.pwhs.olucc.common.mode

/**
 * 应用运行模式：安装后首次启动由用户显式选择，之后不再随分辨率或旋转自动变化。
 *
 * 界面只有两套布局（TV 横屏 / 紧凑竖屏），车机版复用手机版的紧凑布局并额外开放"高级"车控功能。
 */
enum class AppMode(
    val storageValue: String,
    val displayName: String,
    val tagline: String,
    val description: String,
) {
    TV(
        storageValue = "tv",
        displayName = "电视版",
        tagline = "横屏 10 英尺界面",
        description = "左侧导航 + 遥控焦点，适合电视盒子与 Android TV。",
    ),
    PHONE(
        storageValue = "phone",
        displayName = "手机版",
        tagline = "竖屏紧凑界面",
        description = "底部导航 + 堆叠面板，适合手机与平板。",
    ),
    CAR(
        storageValue = "car",
        displayName = "车机版",
        tagline = "紧凑界面 + 车控高级功能",
        description = "在手机版基础上开放「高级」菜单，启用车控服务与 HiCar。",
    );

    /** 竖屏紧凑布局（手机版 / 车机版共用）。 */
    val isCompact: Boolean get() = this != TV

    /** 只有车机模式才开放高级菜单与所有高级衍生功能。 */
    val hasAdvanced: Boolean get() = this == CAR

    companion object {
        fun fromStored(value: String?): AppMode? =
            entries.firstOrNull { it.storageValue == value }
    }
}