# Olucc / 智途爱东 在线升级 API（Cloudflare Workers）

多包名共用的车机 App 在线升级接口，以及一个浏览器直接安装 APK 的 WebUSB 页面
（同一个 Worker、同一套域名 `api.cslan.com`）。

## 渠道配置

版本号、APK 文件名、独立通知统一在 `src/apps.js` 的 `APPS` 中按包名配置；APK 放在 `public/` 下。

| 包名 | 说明 | 签名 | 默认 APK |
| --- | --- | --- | --- |
| `app.pwhs.universalinstaller` | 老通用版 API（对外名称：爱东智途），兼容旧设备更新 | 平台签 | `olucc_install-v1.22.14-gate32-platform.apk` |
| `app.olucc.install.public` | 公签发布版，名称/图标保持通用安装 | 个签 `olucc-key-qm` | `olucc_install-public-v1.22.14.apk` |
| `app.olucc.install.private.ad` | AD 渠道平台签版，名称/图标为智途爱东 | 平台签 | `olucc_install-private-ad-v1.22.14-platform.apk` |

## 接口

- `GET /api/health`
- `GET /api/app/version?package=<包名>&versionCode=2115`
- `GET /api/app/notice?package=<包名>`
- `GET /api/app/download?package=<包名>`

不带 `package` 参数时默认走老包名 `app.pwhs.universalinstaller`，保证旧版本客户端兼容。

## 浏览器直装页面（站点根目录 `/`）

| 路径 | 说明 |
| --- | --- |
| `/` | 安装页（`public/index.html`） |
| `/assets/*`、`/favicon.svg` | 页面静态资源 |
| `/apps/app.json` | 动态应用清单，支持 `?package=<包名>`，默认老包名 |

清单示例：

```json
{
  "name": "爱东智途",
  "packageName": "app.pwhs.universalinstaller",
  "versionName": "1.22.14",
  "apk": "/api/app/download?package=app.pwhs.universalinstaller",
  "size": 3854650
}
```

页面源码在 `installer/`（Vite + TypeScript + Tango ADB 库），构建产物同步到 `public/` 根目录：

```bash
npm run build:installer
npm run test:installer
```

## 独立通知

`GET /api/app/notice?package=<包名>` 返回该包名自己的通知：

```json
{
  "ok": true,
  "packageName": "app.olucc.install.private.ad",
  "enabled": false,
  "id": "",
  "title": "",
  "content": "",
  "updatedAt": "2027-01-01"
}
```

直接在 `src/apps.js` 里修改对应包名的 `notice.enabled/id/title/content` 后重新部署即可。
也可以绑定 Cloudflare KV：变量名 `NOTICE_KV`，键 `notice:<包名>` 存 JSON；老包兼容键 `current`。

## 本地运行

```bash
npm install
npm run dev
```

验证：

```bash
curl "http://127.0.0.1:8787/api/app/version?package=app.olucc.install.public&versionCode=2115"
curl "http://127.0.0.1:8787/api/app/notice?package=app.olucc.install.public"
curl -I "http://127.0.0.1:8787/api/app/download?package=app.olucc.install.public"
```

## 部署

```bash
npm install
npx wrangler deploy
```

`wrangler.toml` 同时绑定自定义域：

- `api.cslan.com`：新版公共域名
- `api.olucc.com`：老版本继续使用的兼容域名

## 注意签名

- 公签版使用 `D:\github\and\olucc-key-qm\universal.jks`，保留 `app.olucc.install.public` 的签名一致性。
- AD 平台签版使用 `D:\github\and\platform-key\platform.jks`，保留 `app.olucc.install.private.ad` 的签名一致性。
- 老包 `app.pwhs.universalinstaller` 继续使用原有平台签 APK，避免旧设备无法升级。
