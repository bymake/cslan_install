# CarPlay 接管实现说明（按源码证据编写）

> 原则：本文只记录能在源码或 APK 中核对到的事实；没有在真实车机上验证过的内容，明确标成“未验证”，不猜、不补、不把推测写成结论。

## 0. 结论先说

1. 本项目“CarPlay 接管”使用的**包名、服务名、AIDL 描述符、事务码、回调码**，来自原车 `CarPlay.apk` 的反编译还原源码，不是猜的。
2. 原车 APK 证据来源：
   - 还原工程：`D:\github\and\CarPlay`
   - 原始包名：`com.ts.cockpit.carplay`
   - 原始版本：`versionName 1.0.90` / `versionCode 100230890`
   - 原 APK 内业务源码位于 `D:\github\and\CarPlay\app\src\main\java\com\ts\cockpit\carplay\`
3. **透明 `CarPlayAnchorActivity` 占任务栈、倒车退出后恢复焦点/主画面**这套流程，是我们自己设计的实现，不是原车 CarPlay 自带的逻辑。
4. 目前**没有在真实车机上运行验证过**。因此：
   - “接口存在、事务码匹配、调用后原车 CarPlay 内部会执行什么” = 已有源码证据；
   - “装到这台车上，倒车退出后是否真的恢复到 CarPlay” = 尚未实车验证。

## 1. 证据等级定义

- **A 级：原车 CarPlay 还原源码确认**
  - 可核对到具体文件、方法、`onTransact` 分支或 `AndroidManifest.xml` 声明。
- **B 级：本项目代码已实现**
  - 可核对到 `cslan_install` 内具体代码，只代表“我们写了”，不代表车机运行结果。
- **C 级：未验证**
  - 未在目标车机上抓包、看 logcat 或实车操作验证，不能对外声称可用。

## 2. 原车 CarPlay 对外接口（A 级）

### 2.1 两个导出服务

证据：`D:\github\and\CarPlay\app\src\main\AndroidManifest.xml` 第 35–44 行。

| 服务类名 | exported | intent-filter action | 是否声明 permission |
|---|---:|---|---|
| `com.ts.cockpit.carplay.aidllaunchserver.LaunchAppService` | `true` | `com.ts.cockpit.carplay.aidllaunchserver.LaunchAppService` | 未声明 |
| `com.ts.cockpit.carplay.aidlsettingserver.CarPlaySettingService` | `true` | `com.ts.cockpit.carplay.aidlsettingserver.CarPlaySettingService` | 未声明 |

说明：
- 两个服务在 APK 清单里都是 `enabled=true, exported=true`。
- 两个服务节点都没有声明 `android:permission`。
- 从还原源码看，`onBind()` 直接返回 AIDL Stub，没有看到调用方 UID/签名校验。

### 2.2 `LaunchAppService` / `LaunchAppManager`

接口定义证据：
`D:\github\and\CarPlay\app\src\main\java\com\ts\cockpit\carplay\aidllaunchserver\LaunchAppManager.java`

- 描述符：`com.ts.cockpit.carplay.aidllaunchserver.LaunchAppManager`
- 方法签名（第 11–20 行）：
  - `boolean getConnectState()`
  - `boolean getFrontState()`
  - `void registerListener(LaunchAppListener listener)`
  - `void unregisterListener(LaunchAppListener listener)`
  - `void updateLaunchCarPlay(int appType)`

事务码（第 51–57 行，`onTransact` 第 80–115 行）：

| 事务码 | 方法 | Parcel 参数 | 返回值 |
|---:|---|---|---|
| 1 | `getConnectState()` | 无 | `int`：0/1 布尔值 |
| 2 | `getFrontState()` | 无 | `int`：0/1 布尔值 |
| 3 | `updateLaunchCarPlay(int appType)` | `int appType` | void |
| 4 | `registerListener(LaunchAppListener)` | `strongBinder` | void |
| 5 | `unregisterListener(LaunchAppListener)` | `strongBinder` | void |

实际行为证据：
`D:\github\and\CarPlay\app\src\main\java\com\ts\cockpit\carplay\aidllaunchserver\LaunchAppService.java`

- `getConnectState()` 第 24–26 行：返回 `CPManager.getInstance().isCurrentConnect()`
- `getFrontState()` 第 29–34 行：返回 `CPInitSDKManager.getInstance().getLaunchStatus() == 5`
- `updateLaunchCarPlay(int appType)` 第 37–42 行：调用 `CPManager.getInstance().selectedLaunchApp(appType)`
- `registerListener()` 第 46–53 行：注册到 `RemoteCallbackList`，并关联 `LaunchAppServerManager`
- `unregisterListener()` 第 57–64 行：从 `RemoteCallbackList` 注销

`updateLaunchCarPlay(0)` 的语义核对：
- `CPManager.java` 第 646–656 行：`selectedLaunchApp(type)` 构造 `RemoteableAppType` 并传给 `com.allgo.rui` 的 `launchApp()`。
- `app/libs/carplay-libs.jar` 中 `com.allgo.rui.RemoteableAppType` 常量：
  - `APP_HOME = 0`
  - `APP_MUSIC = 1`
  - `APP_MAPS = 2`
  - `APP_PHONE = 3`
  - `APP_NOWPLAYING = 4`
  - `APP_DESTINATION_VIEW = 5`
- 因此 `updateLaunchCarPlay(0)` 对应 `APP_HOME`，即请求 CarPlay 拉起主界面。

### 2.3 `LaunchAppListener` 回调

证据：
`D:\github\and\CarPlay\app\src\main\java\com\ts\cockpit\carplay\aidllaunchserver\LaunchAppListener.java`

- 描述符：`com.ts.cockpit.carplay.aidllaunchserver.LaunchAppListener`
- 方法：
  - `notifyConnectStatus(boolean isConnect)`
  - `notifyFrontStatus(boolean isFront)`
- 回调事务码（第 30–33 行，`onTransact` 第 56–70 行）：

| 回调码 | 方法 | Parcel 参数 |
|---:|---|---|
| 1 | `notifyConnectStatus(boolean)` | `int` 0/1 |
| 2 | `notifyFrontStatus(boolean)` | `int` 0/1 |

前台/后台状态来源证据：
`D:\github\and\CarPlay\app\src\main\java\com\ts\cockpit\carplay\manager\CPInitSDKManager.java`

- `onScreenStarted` 中：
  - `mLaunchStatus = 5`
  - 调用 `LaunchAppServerManager.updateCarplayFontState(true)`
  - 广播 `sendFrontBroadcast(true)`
- `onScreenStopped` 中：
  - `mLaunchStatus = 6`
  - 广播 `sendFrontBroadcast(false)`
  - 调用 `LaunchAppServerManager.updateCarplayFontState(false)`

`LaunchAppServerManager.java` 第 34–69 行：
- 连接状态回调 `listener.notifyConnectStatus(isConnect)`
- 前台状态回调 `listener.notifyFrontStatus(isConnect)`（参数名源码里叫 isConnect，实际承载前台布尔值）

### 2.4 `CarPlaySettingService` / `CarPlaySDKDataManager`

接口定义证据：
`D:\github\and\CarPlay\app\src\main\java\com\ts\cockpit\carplay\aidlsettingserver\CarPlaySDKDataManager.java`

- 描述符：`com.ts.cockpit.carplay.aidlsettingserver.CarPlaySDKDataManager`
- 事务码（第 71–80 行）：
  - `1 = getDevicesList`
  - `2 = updateServer`
  - `3 = updateServerFocus`
  - `4 = updateRemove`
  - `5 = registerListener`
  - `6 = unregisterListener`
  - `7 = getConnectState`
  - `8 = getConnectCarBitState`
- `onTransact` 第 123–127 行：`case 3` 调用无参 `updateServerFocus()`。

实际行为证据：
`D:\github\and\CarPlay\app\src\main\java\com\ts\cockpit\carplay\aidlsettingserver\CarPlaySettingService.java`

- 第 113–116 行：`updateServerFocus()` 向 Handler 发送 `msg.what = 200`
- 第 189–191 行：`case 200` 调用 `CPManager.getInstance().setScreenFocus()`

`CPManager.java` 第 440–447 行：
- `setScreenFocus()` 创建 `RemoteableSessionType`，`sessionType = 2`
- 调用 `com.allgo.rui` 服务的 `setScreenFocus(remoteableSessionType)`

## 3. 本项目当前实现（B 级）

文件：`cslan/src/main/java/app/cslan/install/car/advanced/CarPlayTakeover.kt`

### 3.1 常量映射（与原车源码一致）

| 本项目常量 | 值 | 原车核对结果 |
|---|---|---|
| `CARPLAY_PKG` | `com.ts.cockpit.carplay` | 一致 |
| `LAUNCH_SERVICE` | `com.ts.cockpit.carplay.aidllaunchserver.LaunchAppService` | 一致 |
| `SETTING_SERVICE` | `com.ts.cockpit.carplay.aidlsettingserver.CarPlaySettingService` | 一致 |
| `LAUNCH_DESCRIPTOR` | `com.ts.cockpit.carplay.aidllaunchserver.LaunchAppManager` | 一致 |
| `LISTENER_DESCRIPTOR` | `com.ts.cockpit.carplay.aidllaunchserver.LaunchAppListener` | 一致 |
| `SETTING_DESCRIPTOR` | `com.ts.cockpit.carplay.aidlsettingserver.CarPlaySDKDataManager` | 一致 |
| `TX_GET_CONNECT_STATE` | 1 | 一致 |
| `TX_GET_FRONT_STATE` | 2 | 一致 |
| `TX_UPDATE_LAUNCH_CARPLAY` | 3 | 一致 |
| `TX_REGISTER_LISTENER` | 4 | 一致 |
| `TX_UNREGISTER_LISTENER` | 5 | 一致 |
| `TX_UPDATE_SERVER_FOCUS` | 3 | 一致 |
| `APP_HOME` | 0 | 一致（`RemoteableAppType.APP_HOME = 0`） |
| 回调码 1 | `notifyConnectStatus` | 一致 |
| 回调码 2 | `notifyFrontStatus` | 一致 |

### 3.2 绑定流程

证据：`CarPlayTakeover.kt` 第 165–186 行。

- 使用 `Intent().setClassName(pkg, serviceClass)` + `Context.BIND_AUTO_CREATE` 绑定两个服务。
- 绑定结果只打日志：
  - `绑定原车 CarPlay 服务：launch=true/false setting=true/false`
- `LaunchAppService` 连接成功后：
  - 注册监听（事务 4）
  - 查询连接状态（事务 1）
  - 查询前台状态（事务 2）

### 3.3 监听与状态处理

- `LaunchAppListener` 回调码 1 → `onConnectChanged(value)`
- 回调码 2 → `onFrontChanged(value)`
- `front = true`：
  - 记录 `carPlayWasActive = true`
  - 取消退出清理任务
  - 启动/前置 `CarPlayAnchorActivity`
- `front = false`：
  - 延迟 400ms 后，如果仍不在前台且锚点没有被覆盖，则结束透明 Activity

### 3.4 倒车/覆盖后的恢复流程

证据：`CarPlayTakeover.kt` 第 304–360 行。

1. `CarPlayAnchorActivity` 被覆盖触发 `onPause`
   - 设置 `anchorPaused = true`
   - 设置 `recoverOnResume = true`
   - **不结束 Activity**
2. 覆盖页面退出，`CarPlayAnchorActivity` 回到前台触发 `onResume`
   - 调用 `recoverCarPlay()`
3. `recoverCarPlay()`：
   - 如果 `SettingService` 已连接：调用事务 3 `updateServerFocus()`
   - 450ms 后调用事务 2 查询前台状态
   - 如果 `front == true`：只记录“焦点已恢复”，不再拉起主画面
   - 如果 `front == false`：调用事务 3 `updateLaunchCarPlay(APP_HOME = 0)` 拉起 CarPlay 主界面
   - 如果 `LaunchAppService` 尚未连接：每 300ms 重试，最多 4 次
4. `front` 正常退出（挂断/退出 CarPlay）：
   - 延迟 400ms 后结束透明 Activity、清空锚点状态
   - 仍保留 Binder 连接和监听，等待下次 CarPlay 前台状态
5. `shutdown()`（关闭开关、退出车机模式、保活服务销毁）：
   - 注销监听
   - 解绑两个服务
   - 结束透明 Activity
   - 清空全部状态

### 3.5 透明锚点 Activity

文件：`cslan/src/main/java/app/cslan/install/car/advanced/CarPlayAnchorActivity.kt`

- 后台启动时使用 `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_SINGLE_TOP | FLAG_ACTIVITY_NO_ANIMATION`
- 窗口使用透明主题 `Theme.UniversalInstaller.CarPlayAnchor`（`Theme.Translucent.NoTitleBar`）
- 设置 `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE | FLAG_LAYOUT_IN_SCREEN`
- 拦截返回键，避免锚点被返回键关闭
- `AndroidManifest.xml`：
  - `android:enabled="false"`（仅车机模式由 `AppModeController` 启用）
  - `android:exported="false"`
  - `android:launchMode="singleTask"`
  - `android:taskAffinity="app.cslan.install.carplay.anchor"`
  - `android:excludeFromRecents="true"`

## 4. 原车接口与本项目实现的分界

### 4.1 原车 CarPlay 本身提供的

- 两个导出 Binder 服务
- 查询连接状态、查询前台状态
- 注册/注销回调监听
- 请求重新拉起 CarPlay 指定页面（`updateLaunchCarPlay(appType)`）
- 请求重新获取屏幕焦点（`updateServerFocus()`）

### 4.2 本项目自己增加的

- 透明 Activity 占任务栈
- 前台状态变化时启动/前置透明 Activity
- 被倒车影像或其他界面覆盖后，利用 `onResume` 触发恢复
- 先请求焦点、450ms 后检查、失败再拉起 Home
- 300ms 重试、最多 4 次
- 车机模式门控、总开关、保活服务联动

## 5. 尚未在实车验证的项目（C 级，禁止当成已成立）

以下内容目前只有代码逻辑，没有实车 logcat/画面证据：

1. **目标车机的 CarPlay 版本是否匹配**
   - 还原用的是 `1.0.90 / 100230890`。
   - 如果实车安装的是其他版本，服务/事务码是否完全一致尚未确认。
2. **透明 Activity 是否真的能覆盖在原车 CarPlay 之上并保持透明不抢焦点**
   - 涉及车机 WindowManager / `com.allgo.rui` 窗口层级，未实车验证。
3. **前台状态回调在透明 Activity 启动后是否会被打断**
   - 启动透明 Activity 后，原车 CarPlay 是否会认为 `onScreenStopped` 并回调 `front=false`，代码尚未验证。
4. **倒车影像退出后，系统是否会回到 `CarPlayAnchorActivity`**
   - 取决于车机倒车影像 Activity 的任务栈行为，未实车验证。
5. **后台启动 Activity 是否被允许**
   - 已声明 `START_ANY_ACTIVITY` 和 `START_ACTIVITIES_FROM_BACKGROUND`，但公签版/AD 平台签版的实际授权差异未验证。
6. **450ms / 400ms / 300ms 延时是否适配这台车机**
   - 属于经验参数，没有实车时序测量。
7. **公签版与 AD 平台签版差异**
   - 原车服务清单本身 `exported=true` 且无 `permission`；但公签版在车机上是否受系统策略限制尚未验证。

## 6. 实车验证步骤（拿到车之后再执行）

### 6.1 先确认原车版本与包

只读检查，不修改车机：

```bash
adb shell dumpsys package com.ts.cockpit.carplay | grep -E "versionName|versionCode|LaunchAppService|CarPlaySettingService"
```

确认：
- `versionName` 是否等于 `1.0.90`
- `versionCode` 是否等于 `100230890`
- 两个服务是否导出

### 6.2 安装并开启开关

1. 安装测试包，确认版本和渠道。
2. 打开高级页 → 开启“CarPlay 接管”。
3. 清空日志并开始抓取：

```bash
adb logcat -c
adb logcat -s CarTools:I
```

### 6.3 必须看到的日志顺序

连接 CarPlay 后应看到：

1. `绑定原车 CarPlay 服务：launch=true setting=true`
2. `CarPlay LaunchAppService 已连接`
3. `CarPlay SettingService 已连接`
4. `已监听 CarPlay 前台状态`
5. `CarPlay 当前状态：connected=true front=true/false`
6. 开启 CarPlay 后：`CarPlay 前台状态：true`
7. `CarPlay 任务栈锚点已启动/前置`

挂入倒挡再退出应看到：

1. `CarPlay 锚点被覆盖（倒车/其他页面），等待返回后恢复`
2. `恢复 CarPlay 显示（attempt=0, front=...）`
3. 若焦点恢复成功：`CarPlay 焦点已恢复`
4. 若焦点未恢复：`CarPlay 未回到前台，重新拉起主画面`

### 6.4 验证通过标准

必须同时满足：

- 绑定日志 `launch=true setting=true`
- 没有 `CarPlay AIDL 调用失败`
- 倒车退出后 2 秒内画面确实回到原车 CarPlay
- 如果回到的是 CarPlay 桌面而不是倒车前页面，记录为“恢复 Home，不是恢复原页面”
- 如果挂倒挡时 `front=false` 导致锚点被提前结束，记录日志并视为当前方案失败，不能掩盖

### 6.5 失败时必须记录的证据

- 完整 `adb logcat -s CarTools:I CarWallpaperService:* WindowManager:* ActivityTaskManager:*` 片段
- 当时 CarPlay 是否已连接
- 透明 Activity 是否在 `dumpsys activity activities` 中
- 倒车退出后顶部 Activity 是什么
- 公签版还是 AD 平台签版

## 7. 明确不能说的话

在拿到上述实车日志前，不能声称：

- “已经实车验证可用”
- “倒车退出一定能恢复 CarPlay”
- “公签版/AD 版都没问题”
- “所有车机固件都兼容”

当前可以说的是：

- 原车 `CarPlay 1.0.90` 中存在这两个导出服务，事务码和本项目代码一致；
- 本项目已经按这些接口写出监听与恢复逻辑；
- 最终实车效果待验证。
