# Olucc 在线升级 API（Cloudflare Workers）

车机 App `app.pwhs.universalinstaller` 的在线升级接口，以及一个浏览器直接安装 APK 的
WebUSB 页面（同一个 Worker、同一个域名）。

## 接口

- `GET /api/health`
- `GET /api/app/version?package=app.pwhs.universalinstaller&versionCode=2108`
- `GET /api/app/notice`
- `GET /api/app/download`

版本号和 APK 文件在 `wrangler.toml` 的 `[vars]` 中配置；APK 放在 `public/` 下。

## 浏览器直装页面（站点根目录 `/`）

Windows 的 Chrome/Edge、Android 的 Chrome 直接打开域名根地址 `/` 就是安装页，用 USB 数据线（Android 主机用 OTG）
连接已开启 USB 调试的设备，即可在网页里完成 ADB RSA 授权并把本站的 APK 直接装进设备，
效果等同于 `adb install`，多设备时可选择目标序列号（等同 `adb -s <serial> install`）。

| 路径 | 说明 |
| --- | --- |
| `/` | 安装页（`public/index.html`） |
| `/assets/*`、`/favicon.svg` | 页面静态资源 |
| `/apps/app.json` | 由 Worker 按 `[vars]` 动态生成的应用清单 |

清单示例：

```json
{
  "name": "通用安装",
  "packageName": "app.pwhs.universalinstaller",
  "versionName": "1.22.14",
  "apk": "/api/app/download",
  "size": 3854650
}
```

- `apk` 指向 `/api/app/download`，所以安装包只有 `public/` 一份，不额外拷贝；页面按需流式校验 SHA-256 并流式安装，不会整包进内存。
- `size` 由 Worker 读取 `public/` 下 APK 的实际字节数得出（资源响应可能不带 `Content-Length` 时退回完整读取一次并按文件名缓存），仅用于进度条与安装前长度校验。
- 不支持的浏览器（Safari/iOS/Firefox）打开页面会提示不满足条件；纯网页无法直连网络 ADB 的 `IP:端口`，只走 USB。

页面源码在 `installer/`（Vite + TypeScript + Tango ADB 库），构建产物同步到 `public/` 根目录：

```bash
npm run build:installer   # 安装依赖 + 构建 + 同步到 public/
npm run test:installer    # 安装器单元测试（vitest）
```

`scripts/sync-installer.mjs` 只清理并重写安装页自己的产物（`index.html`、`assets/`、`favicon.svg`），
不触碰 `public/` 里的 APK；并跳过 `installer/dist/apps/`，避免静态 `app.json` 与 Worker 动态清单出现两份数据。

## 目录

```
src/index.js           Worker 入口：原有升级接口 + 根路径安装页与 /apps/app.json
wrangler.toml          [vars] 版本配置，[assets] 指向 ./public
public/                静态资源：APK + 安装页产物（index.html、assets/、favicon.svg）
installer/             安装页源码（独立 npm 子项目）
scripts/               sync-installer.mjs 构建产物同步脚本
```

## 下发通知

`GET /api/app/notice` 返回：

```json
{
  "ok": true,
  "enabled": true,
  "id": "20261231-01",
  "title": "通知标题",
  "content": "通知内容",
  "updatedAt": "2026-12-31"
}
```

在 `wrangler.toml` 的 `[vars]` 中设置：

```toml
NOTICE_ENABLED = "true"
NOTICE_ID = "20261231-01"
NOTICE_TITLE = "通知标题"
NOTICE_CONTENT = "通知内容"
```

修改后重新部署即可下发。车机点击「确定」后按 `NOTICE_ID` 记录，同一 ID 不会重复弹出；更换 `NOTICE_ID` 才会再次弹出；`NOTICE_ENABLED = "false"` 表示不下发通知。

也可以绑定 Cloudflare KV：变量名 `NOTICE_KV`，键 `current` 存 JSON（`enabled/id/title/content`），这样无需重新部署即可改通知。

## 本地运行

```bash
npm install
npm run dev
```

验证：

```bash
curl "http://127.0.0.1:8787/api/app/version?package=app.pwhs.universalinstaller&versionCode=2108"
curl -I http://127.0.0.1:8787/api/app/download
```

## 部署到 Cloudflare Workers

方式一：Wrangler CLI

```bash
npm install
npx wrangler login
npm run deploy
```

方式二：Cloudflare Dashboard 连接 Git 仓库

- 根目录：仓库根目录（即 `webapi/`）
- 构建命令：`npm install && npm run build:installer`
- 部署命令：`npx wrangler deploy`

如果不想在 CI 里构建安装页，也可以把 `public/` 里的安装页产物一起提交，构建命令保持 `npm install` 即可。

部署后在 Workers 的自定义域名/路由里绑定 `api.olucc.com`，或在 `wrangler.toml` 中增加 routes 配置。App 里的版本请求地址是固定的 `https://api.olucc.com/api/app/version`。

## 注意签名

`public/` 里放的是**平台签名版** APK。如果车机装的是通用签名版，请把 `public/` 中的 APK 换成通用签名版，并同步修改 `wrangler.toml` 的 `APK_FILE`。

APK 只有 `public/` 一份来源：`/api/app/download` 与 `/apps/app.json` 都读同一个 `APK_FILE`，发版时只换 `public/` 下的文件、改 `[vars]` 里的版本号即可，不用动安装页代码。
