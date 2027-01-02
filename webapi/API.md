# Cslan 在线升级 API 文档



* **接口域名**：`https://api.cslan.com`（只有该域名提供接口；其他任何域名访问 `/v`、`/n`、`/d` 均返回 `404 {"message":"Not Found"}`）

* **协议**：HTTPS，`GET` / `HEAD`

* **响应格式**：`application/json; charset=utf-8`（`/d` 为 APK 二进制流）

* **公共响应头**：`Cache-Control: no-store`、`Access-Control-Allow-Origin: *`

* **预检**：`OPTIONS *` → `204`，允许 `GET, HEAD, OPTIONS`、`Content-Type`

* **通用错误**：`405 {"ok": false, "error": "Method Not Allowed"}`；未知路径 `404 {"message": "Not Found"}`

## 渠道（包名）



| 渠道      | 包名                             | 应用名  | 当前版本                      |
| ------- | ------------------------------ | ---- | ------------------------- |
| AD 平台签版 | `app.cslan.install.private.ad` | 智途 + | 1.23.11（versionCode 2128） |
| 公签版     | `app.cslan.install.public`     | 通用安装 | 1.23.11（versionCode 2128） |

所有接口的 `package` 参数不传时，默认取 `app.cslan.install.private.ad`；`channel` 为可选的渠道变体参数（`apps.js` 中某包名配置了 `variants` 时生效，否则忽略）。



***

## 1. 根路径

`GET /`

接口域名根路径，返回当前默认渠道的版本号。

**响应 200**



```
{
  "message": "v 1.23.11"
}
```



***

## 2. 版本检查

`GET /v?package=<包名>&versionCode=<版本号>&channel=<通道>`



| 参数            | 必填 | 说明                                   |
| ------------- | -- | ------------------------------------ |
| `package`     | 否  | 包名，默认 `app.cslan.install.private.ad` |
| `versionCode` | 否  | 客户端当前版本号（整数）。传入时响应会多出 `needUpdate`   |
| `channel`     | 否  | 渠道变体（可选）                             |

**响应 200**



```
{
  "ok": true,
  "appName": "智途+",
  "packageName": "app.cslan.install.private.ad",
  "versionName": "1.23.11",
  "versionCode": 2128,
  "downloadUrl": "https://api.cslan.com/d?package=app.cslan.install.private.ad",
  "changelog": "1.23.11：适配公告接口 /n，修复启动通知拉取。",
  "publishedAt": "2027-01-02",
  "needUpdate": true
}
```



| 字段            | 类型      | 说明                                                       |
| ------------- | ------- | -------------------------------------------------------- |
| `ok`          | boolean | 固定 `true`                                                |
| `appName`     | string  | 应用名称                                                     |
| `packageName` | string  | 包名                                                       |
| `versionName` | string  | 最新版本名                                                    |
| `versionCode` | number  | 最新版本号                                                    |
| `downloadUrl` | string  | APK 下载地址（即第 4 节的 `/d` 接口，带 `package`/`channel`）          |
| `changelog`   | string  | 更新日志                                                     |
| `publishedAt` | string  | 发布日期 `YYYY-MM-DD`                                        |
| `needUpdate`  | boolean | 仅当传入有效 `versionCode` 时返回：`versionCode > 客户端版本号` 为 `true` |

**错误**



* `404 {"ok": false, "error": "未知包名: <包名>"}`



***

## 3. 通知（公告）

`GET /n?package=<包名>&channel=<通道>`



| 参数        | 必填 | 说明                                   |
| --------- | -- | ------------------------------------ |
| `package` | 否  | 包名，默认 `app.cslan.install.private.ad` |
| `channel` | 否  | 渠道变体（可选）                             |

通知来源：优先读取 KV 绑定 `NOTICE_KV` 的 `notice:<包名>` 键，读取不到时使用 `src/apps.js` 中各包名内置的 `notice` 配置。

**响应 200**



```
{
  "ok": true,
  "packageName": "app.cslan.install.private.ad",
  "enabled": false,
  "id": "",
  "title": "",
  "content": "",
  "updatedAt": "2027-01-02"
}
```



| 字段            | 类型      | 说明                                                                                      |
| ------------- | ------- | --------------------------------------------------------------------------------------- |
| `ok`          | boolean | 固定 `true`                                                                               |
| `packageName` | string  | 包名                                                                                      |
| `enabled`     | boolean | 是否展示通知：配置开启且 `title` 或 `content` 非空时为 `true`；为 `false` 时 `id`/`title`/`content` 均返回空字符串 |
| `id`          | string  | 通知 ID                                                                                   |
| `title`       | string  | 通知标题                                                                                    |
| `content`     | string  | 通知正文                                                                                    |
| `updatedAt`   | string  | 通知更新时间 `YYYY-MM-DD`                                                                     |

**错误**



* `404 {"ok": false, "error": "未知包名: <包名>"}`



***

## 4. APK 下载

`GET /d?package=<包名>&channel=<通道>`（支持 `HEAD`）



| 参数        | 必填 | 说明                                   |
| --------- | -- | ------------------------------------ |
| `package` | 否  | 包名，默认 `app.cslan.install.private.ad` |
| `channel` | 否  | 渠道变体（可选）                             |

**响应 200**



* `Content-Type: application/vnd.android.package-archive`

* `Content-Disposition: attachment; filename="<apkFile>"`

* `Cache-Control: no-store`

* `Access-Control-Allow-Origin: *`

* Body 为 APK 文件流（`HEAD` 无 Body）

**错误**



* `404 {"ok": false, "error": "未知包名: <包名>"}`

* `404 {"ok": false, "error": "APK 文件不存在: <apkFile>"}`



***

## 附：安装页路由（非接口域名，如 `cslan.com`）

同一 Worker 在其他域名下只提供 WebUSB ADB 安装页，不提供上述接口：



| 路径                                 | 说明                                                                               |
| ---------------------------------- | -------------------------------------------------------------------------------- |
| `GET /`                            | WebUSB ADB 安装页（`public/index.html`）                                              |
| `GET /apps/app.json?package=<包名>`  | 安装页应用清单：`name`、`packageName`、`versionName`、`apk`（同源路径 `/apk?package=...`）、`size` |
| `GET /apk?package=<包名>`            | 安装页同源下载 APK（页面脚本要求 APK 与页面同源）                                                    |
| `GET /favicon.svg`、`GET /assets/*` | 安装页静态资源                                                                          |