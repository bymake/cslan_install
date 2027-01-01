# Cslan / 智途爱东 在线升级 API（Cloudflare Workers）

多包名共用的车机 App 在线升级接口，以及一个浏览器直接安装 APK 的 WebUSB 页面
（同一个 Worker、同一套域名 `api.cslan.com`）。

## 渠道配置

版本号、APK 文件名、独立通知统一在 `src/apps.js` 的 `APPS` 中按包名配置；APK 放在 `public/` 下。

| 包名 | 说明 | 签名 | 默认 APK |
| --- | --- | --- | --- |
| `app.cslan.install.public` | 公签发布版（名称/图标通用安装） | 个签 `cslan-key-qm` | `cslan_install-public-v1.23.04.apk` |
| `app.cslan.install.private.ad` | 智途爱东平台签版 | 平台签 | `cslan_install-private-ad-v1.23.04-platform.apk` |

仅保留以上两个新包名渠道，旧包名接口已移除；每个渠道独立更新和接收通知。

## 接口

- `GET /api/health`
- `GET /api/app/version?package=<包名>&versionCode=2119&channel=<可选通道>`
- `GET /api/app/notice?package=<包名>&channel=<可选通道>`
- `GET /api/app/download?package=<包名>&channel=<可选通道>`

不带 `package` 参数时默认使用智途爱东渠道 `app.cslan.install.private.ad`。

## 浏览器直装页面（站点根目录 `/`）

| 路径 | 说明 |
| --- | --- |
| `/` | 安装页（`public/index.html`） |
| `/assets/*`、`/favicon.svg` | 页面静态资源 |
| `/apps/app.json` | 动态应用清单，支持 `?package=<包名>`，默认智途爱东渠道 |

清单示例：

```json
{
  "name": "智途爱东",
  "packageName": "app.cslan.install.private.ad",
  "versionName": "1.23.04",
  "apk": "/api/app/download?package=app.cslan.install.private.ad",
  "size": 3947906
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
  "packageName": "app.cslan.install.private.ad",
  "enabled": false,
  "id": "",
  "title": "",
  "content": "",
  "updatedAt": "2027-01-01"
}
```

直接在 `src/apps.js` 里修改对应包名的 `notice.enabled/id/title/content` 后重新部署即可。
也可以绑定 Cloudflare KV：变量名 `NOTICE_KV`，键 `notice:<包名>` 存 JSON。

## 本地运行

```bash
npm install
npm run dev
```

验证：

```bash
curl "http://127.0.0.1:8787/api/app/version?package=app.cslan.install.public&versionCode=2115"
curl "http://127.0.0.1:8787/api/app/notice?package=app.cslan.install.public"
curl -I "http://127.0.0.1:8787/api/app/download?package=app.cslan.install.public"
```

## 部署

```bash
npm install
npx wrangler deploy
```

`wrangler.toml` 仅绑定自定义域 `api.cslan.com`，并已关闭 `workers.dev` 生产 URL 与预览 URL：

```toml
workers_dev = false
preview_urls = false
```

## 注意签名

- 公签版使用 `D:\github\and\cslan-key-qm\universal.jks`，保留 `app.cslan.install.public` 的签名一致性。
- AD 平台签版使用 `D:\github\and\platform-key\platform.jks`，保留 `app.cslan.install.private.ad` 的签名一致性。
- 仅保留 `app.cslan.install.public` 与 `app.cslan.install.private.ad` 两个渠道接口。
