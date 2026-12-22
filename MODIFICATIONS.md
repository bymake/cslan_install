# Modifications / 修改说明

This repository is based on
[pass-with-high-score/universal-installer](https://github.com/pass-with-high-score/universal-installer)
(tag `v1.14.0`, commit `f965681c7b589c28b4f0e3257d1edb63946fd21a`), licensed under **GPL-3.0-only**.
本仓库在此基础上修改，继续以 **GPL-3.0-only** 许可发布，完整许可证见 `LICENSE`。

## Changes / 当前改动

- **单 APK 三模式**：首次启动由用户显式选择电视版（TV）/ 手机版（PHONE）/ 车机版（CAR），设置页可切换；布局与功能只随模式变化，不按分辨率或旋转自动切换。`AppModeController` 负责按模式启用/回收车机组件。
- **统一 UI**：三模式共用 Apple 风格按钮与滑动开关，统一页头高度、输入栏与按钮等宽布局；紧凑竖屏与电视横屏各自保持独立页面结构。
- **手机版发送到设备**：PHONE 模式首个页签为「发送」，提供扫一扫设备二维码、局域网附近设备发现、手动设备码 / IP 连接，以及 APK 上传进度与结果提示；手机版不提供本地安装入口，也不启动接收服务器。电视版与车机版保留接收安装页。
- **车机高级模块（仅 CAR 模式）**：高级页全部功能本机执行，包括方向盘媒体键派发、188/189 按键映射、自启动、座椅加热联动、车况读取、后台保活、无障碍与通知使用权通道、内置 HiCar（OpenHC）。
- **版本检查**：三种模式设置页「关于」统一请求编译期固定地址 `https://api.olucc.com/api/app/version` 与更新包下载链路（不再读取 `api_base`）；App 读取自身版本号，读取失败时使用 `BuildConfig` 兜底。`webapi/` 继续保留作为可选服务端实现，其余接口兼容保留但当前 App 不再调用。
- **品牌与本地化**：应用名「通用安装」、橙色下载箭头图标与 TV banner、中文上传页面与响应、设置页项目联系方式文案。
- **构建**：Gradle wrapper 使用适配国内网络的发行源；`:app` / `:updater` / `:wearos` 等独立模块源码保留在仓库中，主产物由 `:olucc:assembleRelease` 生成。