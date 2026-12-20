<div align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.webp" width="120" height="120">
  <h1>Install car and tv</h1>
  <p><strong>通用安装</strong> —— 一套代码，三种运行模式：电视版 / 手机版 / 车机版，统一 UI 组件，各有各的布局与功能。</p>
  <p>安装 <strong>APK / APKS / XAPK / APKM / APK+</strong>（含分卷与 OBB），远程下载安装，批量管理已装应用，Shizuku / Root 静默安装；并内置车控「高级」模块：云端下发权限与参数，本地执行。</p>
</div>

---

## 项目定位

这个仓库是**自用主线**，不是上游项目的镜像。它做两件事：

1. **通用安装器**：在车机、电视盒子、手机、平板上安装和管理各种格式的安卓包。
2. **车控高级模块**：登录 + 云端功能权限，实现方向盘媒体键派发、车机快捷按键转发、座舱与座椅加热联动等本地设备操作。

车机与手机共用**紧凑竖屏 UI**，电视使用 **10 英尺横屏 UI**；三种模式共用同一套 `:tv` 源码、UI 组件与业务逻辑，由用户显式选择运行模式，不再按分辨率或旋转自动切换。

---

## 功能总览

### 安装

- 支持 `.apk`、`.apk+`、`.apks`、`.xapk`、`.apkm`，自动识别分卷并一次装完
- **合并分卷**：把手工拆出的多个 `.apk` 归并为一个安装会话
- **远程下载安装**：粘链接即下，落盘 `/sdcard/Download/UniversalInstaller/`，带下载历史，可复装、复制源地址、删除
- **安装包预览**：包名、版本、大小、min/target SDK、ABI、语言、权限、OBB 与分卷数量，确认后再装
- **OBB 附加**：归档内置 OBB 自动释放；也可手动挑 base APK 后挂载多个 `.obb`，前台 worker 拷贝，切后台不中断
- **外部打开**：从浏览器下载、邮件附件、IM 或文件管理器直接交给本应用安装

### 管理

- 应用列表（可选显示系统应用），名称 / 包名 / 版本 / 大小 / 首次安装 / 最近使用
- 排序与筛选、长按进入批量选择、批量卸载、独立卸载记录
- **详情面板按需展开**：未选中任何应用时不占位，选中才出现，点空白或焦点离开即收起

### 安全

- VirusTotal 集成：选中文件即查 SHA-256，未知文件可按需上传做多引擎扫描（大文件走专用端点）
- 安装前给出引擎判定（恶意 / 可疑 / 无害 / 未检出）

### 特权能力（Shizuku / Root）

- 静默安装与卸载、替换安装、允许降级、授予全部权限、允许测试包、绕过低 targetSdk 限制、装给全部用户
- **安装来源伪装**：把 installer 包名伪装成应用商店预设或自定义值
- **Installer Profiles**：按应用或全局保存安装配置组合，一键复用

### 高级（车控）

- 登录鉴权；云端可一键关闭登录要求，关闭后高级页直接进入功能区
- 方向盘媒体键派发（上一首 / 下一首）
- 车机快捷按键转发（188 / 189），带去抖
- 座舱联动、座椅加热联动（读取室外温度参与判定）
- 配置持久化：开关与参数落本机 `SharedPreferences`，界面关掉不影响后台
- 常驻保活：前台服务 + 开机自启 + AlarmManager 看门狗自愈
- 设备状态上报、App 版本检查与更新包分发

### 局域网互传

- 内置 HTTP 服务器，扫码或浏览器直连，网页上传 / 下载安装包，实时进度，4–8 位 PIN 保护

---

## 三种运行模式（单 APK，首次启动显式选择）

同一个 APK 安装后首次启动（完成引导后）让用户选择使用模式，选择结果持久化保存；之后可在「设置 → 使用模式」中切换。布局与功能只随模式变化，**不随窗口宽度或旋转自动切换**；电视版自动横屏，手机版/车机版跟随系统旋转，紧凑界面按宽高自适应缩放，电视版在较窄横屏窗口下按比例缩放以保持布局完整。

| 模式 | 布局 | 功能范围 |
| --- | --- | --- |
| 电视版（TV） | 10 英尺横屏：左侧导航栏 + 大卡片 + 遥控器焦点 | 安装 / 管理 / 设置 |
| 手机版（PHONE） | 竖屏紧凑：底部导航胶囊、堆叠面板、触控优先 | 安装 / 管理 / 设置 |
| 车机版（CAR） | 竖屏紧凑（与手机版共用） | 安装 / 管理 / 设置 + **高级**车控菜单 |

只有**车机版**才启用高级衍生功能：高级页、方向盘媒体键、保活服务、无障碍/通知监听、内置 HiCar（OpenHC）以及云端版本检查。电视版与手机版会在运行时禁用相关组件且不初始化 OpenHC，不会产生后台常驻。

界面规范统一：三模式共用同一套 Apple 风格按钮与滑动开关（配色跟随设置里的外观主题），页头等高，右侧统一「退出」按钮，点击即关闭本体。

---

## 模块结构

| 模块 | 类型 | 说明 |
| --- | --- | --- |
| `:app` | application | 手机 / 平板应用 |
| `:tv` | application | 单 APK 三模式应用：TV / PHONE / CAR（显式模式选择，含高级页） |
| `:core` | library | 与 UI 无关的安装 / 管理引擎，供应用复用 |
| `:updater` | library | 应用内更新 |
| `:openhc` | library | 内置 HiCar 接收端（仅 CAR 模式初始化） |
| `:wearos` | application | 手表端 |
| `:tv-baselineprofile` | library | Baseline Profile 生成，随 `:tv` 打包 |
| `webapi/` | Python 3 服务 | 云端参数中心（不在 Gradle 构建内） |

---

## 构建

环境要求：JDK 17+、Android SDK 36。

```bash
# 车机 / TV 版（本项目主要产物）
./gradlew :tv:assembleRelease

# 手机 / 平板版
./gradlew :app:assembleRelease

# 调试包
./gradlew :tv:assembleDebug
```

Windows 下把 `./gradlew` 换成 `.\gradlew.bat`。产物在 `tv/build/outputs/apk/release/`，签名配置读根目录 `key.properties`（不入库），没有配置时输出未签名包。

`app` 模块按 `distribution` 维度分 `opensource` / `play` 两个 flavor，只差统计埋点；`play` 需要 `app/src/play/google-services.json`，缺失时该变体不参与构建。

---

## 云端参数中心（webapi）

`webapi/` 是纯粹的**参数与配置中心**，Python 3 标准库实现，无第三方依赖，默认监听 `0.0.0.0:8090`，负责：

- 登录鉴权、登录开关（`/api/auth/policy`）
- 功能权限与云端配置下发
- 室外温度、座椅加热联动参数
- 设备状态接收、App 版本检查与更新包地址

控制类接口**只返回动作描述**（`action`），由本机 APK 内置模块拼装执行——服务端不运行 ADB、不接管设备、不维持常驻连接。

```bash
cd webapi
python server.py --config config.json
```

部署细节（Windows / Linux systemd、`config.json` 字段、接口与 action 协议、防火墙与 HTTPS、发版流程）见 [webapi/README.md](webapi/README.md)。

---

## 版本与发布

当前版本 **1.16.0**（versionCode `2065`）。

- 版本号写在 `tv/build.gradle.kts` 与 `webapi/config.json`，两处需同步
- 单 APK 交付：`./gradlew :tv:assembleRelease`，产物命名 `olucc-install-car-tv-v1.16.0.apk`
- 默认分支为 `main`；历史改动记录见 [MODIFICATIONS.md](MODIFICATIONS.md)

---

## 目录速查

```
app/                 原上游手机 / 平板应用模块
tv/                  单 APK 三模式应用
  src/main/java/app/pwhs/tv/
    CarToolsApp.kt     进程入口：按运行模式初始化/回收车机运行时
    TvApp.kt           顶层壳体：按 AppMode 切换横屏/紧凑布局
    mode/              AppMode(TV/PHONE/CAR)、模式存储、组件门控
    presentation/mode/ 首次启动与设置页的模式选择界面
    advanced/          车机高级功能：API 客户端、本地执行器、保活服务
openhc/              内置 HiCar/OpenHC 模块（CAR 模式延迟初始化）
core/                安装 / 管理引擎
updater/             应用内更新
wearos/              手表端
webapi/              云端参数中心（Python）
```

---

## 许可与来源

本项目以 **GPL-3.0-only** 发布，完整条款见 [LICENSE](LICENSE)。

它是开源项目 [pass-with-high-score/universal-installer](https://github.com/pass-with-high-score/universal-installer)（GPL-3.0-only）的衍生作品，在其 v1.14.0 基础上二次开发；原始著作权归上游作者所有，本仓库的改动同样以 GPL-3.0-only 开放。