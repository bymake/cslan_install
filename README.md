<div align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.webp" width="120" height="120">
  <h1>Install car and tv</h1>
  <p><strong>通用安装</strong> —— 一套代码，三种运行模式：电视版 / 手机版 / 车机版，统一 UI 组件，各有各的布局与功能。</p>
  <p>安装 <strong>APK / APKS / XAPK / APKM / APK+</strong>（含分卷与 OBB），远程下载安装，批量管理已装应用，Shizuku / Root 静默安装；车机版内置「高级」车控模块，全部功能在本机执行。</p>
</div>

---

## 项目定位

这是一个自用的通用安卓安装器与车机工具主线：

1. **通用安装器**：在车机、电视盒子、手机、平板上安装和管理各种格式的安卓包。
2. **车机高级模块**：方向盘媒体键派发、车机快捷按键转发、座舱与座椅加热联动、自启动、后台保活与内置 HiCar（OpenHC）等本地设备操作。

车机与手机共用**紧凑竖屏 UI**，电视使用 **10 英尺横屏 UI**；三种模式共用同一套 `:cslan` 源码、UI 组件与业务逻辑，由用户显式选择运行模式，不按分辨率或旋转自动切换。

---

## 功能总览

### 安装

- 支持 `.apk`、`.apk+`、`.apks`、`.xapk`、`.apkm`，自动识别分卷并一次装完
- **合并分卷**：把手工拆出的多个 `.apk` 归并为一个安装会话
- **远程下载安装**：粘链接即下，落盘 `/sdcard/Download/UniversalInstaller/`，带下载历史，可复装、复制源地址、删除
- **安装包预览**：包名、版本、大小、min/target SDK、ABI、语言、权限、OBB 与分卷数量，确认后再装
- **OBB 附加**：归档内置 OBB 自动释放；也可手动挑基础 APK 后挂载多个 `.obb`，前台 worker 拷贝，切后台不中断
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

### 高级（仅车机版）

- **方向盘媒体键**：上一首 / 下一首，支持网易云 IoT、汽水音乐、抖音、Auxio 等播放器通道
- **快捷按键**：188 微信键、189 自定义键映射，带去抖
- **自启动**：多应用自启动列表，开机自动打开启用项
- **座椅加热联动**：读取发动机转速，转速 ≥ 400 保持 5 秒自动开启设定档位；读取室外温度用于状态显示
- **HiCar**：内置 OpenHC，支持有线 / 无线连接与方向盘媒体键转发
- **后台保活**：前台服务 + 开机自启 + AlarmManager 看门狗自愈
- **配置持久化**：开关与参数落本机 `SharedPreferences`，界面关闭后不影响后台

### 版本检查与更新

- App 在本机读取自身 `versionName` / `versionCode`，读取失败时回退到编译期生成的 `BuildConfig` 版本号
- 三种模式（TV / PHONE / CAR）的设置页「关于」都会向编译期固定的版本服务 `https://api.cslan.com/api/app/version?package=<包名>&versionCode=<版本号>` 检查；有新版本时显示更新按钮，下载 APK 后调起系统安装器（不再读取高级页 `api_base` 配置）
- 版本服务不可达时静默跳过，不影响其他功能

### 局域网互传

- 电视版 / 车机版内置 HTTP 接收服务器，扫码或浏览器直连，网页上传 / 下载安装包，实时进度，4–8 位 PIN 保护
- 手机版不启动接收服务，安装入口为「发送到设备」：扫一扫电视 / 车机上的二维码，或从附近设备、手动设备码 / IP 连接后选择 APK 发送；接收端确认后安装

---

## 三种运行模式（单 APK，首次启动显式选择）

同一个 APK 安装后首次启动（完成引导后）让用户选择使用模式，选择结果持久化保存；之后可在「设置 → 使用模式」中切换。布局与功能只随模式变化，**不随窗口宽度或旋转自动切换**；电视版自动横屏，手机版/车机版跟随系统旋转，紧凑界面按宽高自适应缩放，电视版在较窄横屏窗口下按比例缩小以保持布局完整。

| 模式 | 布局 | 功能范围 |
| --- | --- | --- |
| 电视版（TV） | 10 英尺横屏：左侧导航栏 + 大卡片 + 遥控器焦点 | 安装（从电话接收 / 本地下载）/ 管理 / 设置 |
| 手机版（PHONE） | 竖屏紧凑：底部导航胶囊、堆叠面板、触控优先 | 发送（扫一扫 / 附近设备 / 手动设备码）/ 管理 / 设置；不提供手机本地安装 |
| 车机版（CAR） | 竖屏紧凑（与手机版共用） | 安装 / 管理 / 设置 + **高级**车控菜单 |

只有**车机版**才启用高级衍生功能：高级页、方向盘媒体键、保活服务、无障碍/通知监听、内置 HiCar（OpenHC）。电视版与手机版会在运行时禁用相关组件且不初始化 OpenHC，不会产生后台常驻。

界面规范统一：三模式共用同一套 Apple 风格按钮与滑动开关（配色跟随设置里的外观主题），页头等高，右侧统一「退出」按钮，点击即关闭本体。

---

## 模块结构

| 目录 / 模块 | 类型 | 说明 |
| --- | --- | --- |
| `:cslan` | application | 单 APK 三模式应用：TV / PHONE / CAR（显式模式选择，含高级页），主构建产物 |
| `:core` | library | 与 UI 无关的安装 / 管理引擎 |
| `:openhc` | library | 内置 HiCar 接收端（仅 CAR 模式初始化） |
| `:cslan-baselineprofile` | library | Baseline Profile 生成，随 `:cslan` 打包 |
| `:app` / `:updater` / `:wearos` | application / library | 仓库保留的独立模块源码，不随主 APK 打包 |
| `webapi/` | Python 3 服务 | 可选版本 / 兼容接口服务（不在 Gradle 构建内） |

---

## 构建

环境要求：JDK 17+，Android SDK（`compileSdk 37` / `targetSdk 36`）。

```bash
# 单 APK 三模式主产物
./gradlew :cslan:assembleRelease

# 调试包
./gradlew :cslan:assembleDebug
```

Windows 下把 `./gradlew` 换成 `.\gradlew.bat`。产物在 `cslan/build/outputs/apk/release/`，签名配置读根目录 `key.properties`（不入库），没有配置时输出未签名包。

---

## 版本服务（webapi，可选）

`webapi/` 是 Python 3 标准库实现的可选 HTTP 服务，无第三方依赖，默认监听 `0.0.0.0:8090`。当前 Android App **仅使用版本检查与更新包下载接口**；其他接口继续保留用于后续扩展或兼容旧客户端，当前 App 不调用：

- `GET /api/app/version`：按 `package` / `versionCode` 返回版本信息与更新地址
- `GET /api/app/download`：返回 `config.json` 中 `app_version.file` 指向的 APK
- 其余登录、登录开关、设备状态、车控配置等接口为兼容保留，不依赖任何 ADB 或常驻连接

版本服务未部署时 App 正常运行，仅不显示更新提示。

```bash
cd webapi
python server.py --config config.json
```

部署细节（Windows / Linux systemd、`config.json` 字段、接口列表、防火墙与 HTTPS、发版流程）见 [webapi/README.md](webapi/README.md)。

---

## 版本与发布

当前版本 **1.23.01**（versionCode `2118`）。

- App 版本号写在 `cslan/build.gradle.kts`，同时用于生成 `BuildConfig` 兜底版本号
- 版本检查地址由 `BuildConfig.VERSION_API_BASE_URL` 注入（`https://api.cslan.com/`）；发布新包时同步部署 `webapi` 的 `src/apps.js`
- 双渠道交付：公签版 `cslan_install-public-v<版本>.apk`（`app.cslan.install.public`）、智途爱东平台签版 `cslan_install-private-ad-v<版本>-platform.apk`（`app.cslan.install.private.ad`）
- 旧包名兼容升级桥：`app.pwhs.universalinstaller`、`app.olucc.install.public`、`app.olucc.install.private.ad` 先原地升级，再把 API 身份切到新包名 + `channel=*Legacy` 通道
- 默认分支为 `main`；历史改动记录见 [MODIFICATIONS.md](MODIFICATIONS.md)

---

## 目录速查

```
cslan/                单 APK 三模式应用（主产物，包名 app.pwhs.cslan）
  src/main/java/app/pwhs/cslan/
    CarToolsApp.kt     进程入口：按运行模式初始化/回收车机运行时
    MainActivity.kt    单 Activity，按模式承载 CslanApp
    CslanApp.kt        顶层应用壳：模式切换与密度缩放，分发 TV/紧凑壳
    UiUtils.kt         通用 UI 工具
    common/            三模式共用：模式、安装、接收、设置、遥测、通用组件与紧凑壳
    tv/                电视版专属：横屏壳 TvShell、TV 管理页
    phone/             手机版专属：发送到设备（扫码、局域网发现、APK 上传）
    car/               车机版专属：高级页与 advanced/ 车控功能
  src/main/java/app/pwhs/cslan/common/presentation/mode/  首次启动与设置页模式选择
  src/main/java/app/pwhs/cslan/common/presentation/settings/  设置与安装选项
openhc/              内置 HiCar/OpenHC 模块（CAR 模式延迟初始化）
core/                安装 / 管理引擎
cslan-baselineprofile/  Baseline Profile 生成（命名空间 app.pwhs.cslan.baselineprofile）
app/ updater/ wearos/ 独立模块源码
webapi/              可选版本 / 兼容接口服务（Python）
```

---

## 许可

本项目以 **GPL-3.0-only** 发布，完整条款见 [LICENSE](LICENSE)。

代码基于开源项目 [pass-with-high-score/universal-installer](https://github.com/pass-with-high-score/universal-installer)（GPL-3.0-only，v1.14.0）二次开发；原始著作权归原作者所有，本仓库的改动同样以 GPL-3.0-only 开放。