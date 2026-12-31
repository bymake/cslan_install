# Olucc 在线升级 API（Cloudflare Workers）

给车机 App `1.22.6` 升级到 `1.22.7`（versionCode `2108` → `2109`）使用的极简 Workers 项目。

## 接口

- `GET /api/health`
- `GET /api/app/version?package=app.pwhs.universalinstaller&versionCode=2108`
- `GET /api/app/download`

版本号和 APK 文件在 `wrangler.toml` 的 `[vars]` 中配置；APK 放在 `public/` 下。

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
- 构建命令：`npm install`
- 部署命令：`npx wrangler deploy`

部署后在 Workers 的自定义域名/路由里绑定 `api.olucc.com`，或在 `wrangler.toml` 中增加 routes 配置。App 里的版本请求地址是固定的 `https://api.olucc.com/api/app/version`。

## 注意签名

`public/` 里放的是**平台签名版** `olucc-install-car-tv-v1.22.7-gate25-platform.apk`，对应平台签名版 1.22.6 车机升级。如果车机装的是通用签名版 1.22.6，请把 `public/` 中的 APK 换成通用签名版，并同步修改 `wrangler.toml` 的 `APK_FILE`。
