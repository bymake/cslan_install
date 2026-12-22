# WebAPI（可选版本 / 兼容接口服务）

Python 3 标准库实现的 HTTP 服务，**无第三方依赖**，默认监听 `0.0.0.0:8090`。

当前 Android App **仅调用版本检查与更新包下载两个接口**：

- `GET /api/app/version?package=<包名>&versionCode=<版本号>`
- `GET /api/app/download`

其余接口（登录鉴权、登录开关、设备状态、车控配置、座椅加热联动等）为兼容后续扩展保留，当前 App 不调用。服务端不运行 ADB、不连接设备、不维持长连接。

---

## 目录文件

| 文件 | 说明 |
| --- | --- |
| `server.py` | 服务入口，仅依赖 Python 3 标准库 |
| `config.json` | 服务配置与 `app_version` 发布信息 |
| `start_api.bat` | Windows 快速启动脚本 |
| `state.json` | 运行期状态文件，由服务自动生成，不建议提交 |

---

## 快速启动

要求：Python 3.8+。

```bash
cd webapi
python server.py --config config.json
```

Windows 也可双击 `start_api.bat`。默认监听 `0.0.0.0:8090`，启动后检查：

```bash
curl http://127.0.0.1:8090/api/health
curl "http://127.0.0.1:8090/api/app/version?package=app.pwhs.universalinstaller&versionCode=2100"
```

---

## 配置说明（`config.json`）

| 字段 | 说明 |
| --- | --- |
| `host` | 监听地址，默认 `0.0.0.0` |
| `port` | 监听端口，默认 `8090` |
| `token_secret` | 兼容登录接口的 HMAC 密钥；对外提供服务前务必改为随机长字符串 |
| `token_ttl_seconds` | 兼容登录 Token 有效期（秒） |
| `login_required` | 兼容登录策略开关；仅影响登录相关接口，不影响当前 App |
| `admin_api_key` | 可选项；非空时切换 `/api/auth/policy` 需携带 `X-Admin-Key` 请求头 |
| `state_file` | 运行状态文件名，相对 `webapi/` 目录 |
| `outside_temperature_stale_seconds` | 兼容接口使用的温度过期时间（秒） |
| `seat_heat_link` | 兼容接口默认联动配置：`enabled` / `threshold_c` |
| `app_version` | 版本接口与下载接口使用的发布信息，见下文 |
| `users` | 兼容登录接口的账号列表；默认示例账号请务必修改或删除 |

`app_version` 字段：

| 字段 | 说明 |
| --- | --- |
| `packageName` | 应用包名，`app.pwhs.universalinstaller` |
| `versionName` | 展示版本号，如 `1.20.0` |
| `versionCode` | 递增整数版本号，如 `2100` |
| `file` | APK 路径，相对 `webapi/` 目录或绝对路径；默认 `../build/olucc-install-car-tv-v1.20.0.apk` |
| `changelog` | 更新说明 |
| `publishedAt` | 发布日期 |
| `downloadUrl` | 可选；非空时优先于自动生成的 `/api/app/download` 地址 |

> 安全提示：`config.json` 包含示例账号与默认密钥。若服务对公网或不可信网络开放，请先修改 `token_secret` 与 `users`，并考虑在反向代理层启用 HTTPS。

---

## 部署方式

### Windows

1. 安装 Python 3。
2. 修改 `webapi/config.json`。
3. 在 `webapi` 目录运行 `python server.py --config config.json`，或双击 `start_api.bat`。
4. 如需开机自启，可在「任务计划程序」创建基本任务：触发器选“计算机启动时”，程序填 `python.exe`，参数填 `server.py --config config.json`，起始于填 `webapi` 目录。

### Linux（systemd）

假设仓库部署在 `/opt/olucc-install-car-tv/webapi`：

```ini
[Unit]
Description=Install car and tv optional WebAPI
After=network.target

[Service]
Type=simple
WorkingDirectory=/opt/olucc-install-car-tv/webapi
ExecStart=/usr/bin/python3 /opt/olucc-install-car-tv/webapi/server.py --config /opt/olucc-install-car-tv/webapi/config.json
Restart=on-failure

[Install]
WantedBy=multi-user.target
```

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now install-car-tv-webapi
sudo systemctl status install-car-tv-webapi
journalctl -u install-car-tv-webapi -f
```

也可临时运行：

```bash
cd webapi
nohup python3 server.py --config config.json > webapi.log 2>&1 &
```

---

## 发布新版本流程

1. 构建并签名 APK，放到 `config.json` 中 `app_version.file` 指向的位置（默认 `../build/olucc-install-car-tv-v1.16.0.apk`，按实际版本调整文件名）。
2. 修改 `webapi/config.json`：
   - `app_version.versionName`
   - `app_version.versionCode`（必须大于旧版本）
   - `app_version.file`
   - `app_version.changelog`、`app_version.publishedAt`
3. 重启服务（`systemctl restart install-car-tv-webapi` 或重新运行 `server.py`）。
4. 验证版本接口返回新版本号与可访问的 `downloadUrl`。

App 侧会以本机 `versionCode` 比较；版本服务不可达时静默跳过，不影响其他功能。

---

## 接口列表

| 方法 | 路径 | 当前 App 是否调用 | 说明 |
| --- | --- | --- | --- |
| GET | `/`、`/api/health` | 否 | 健康检查 |
| GET | `/api/app/version` | **是** | 版本检查，可按 `package`、`versionCode` 查询并返回 `needUpdate` |
| GET | `/api/app/download` | **是** | 下载 `app_version.file` 指向的 APK |
| POST | `/api/login` | 否 | 兼容登录，换取 Bearer Token |
| POST | `/api/logout` | 否 | 注销当前 Token |
| GET | `/api/auth/policy` | 否 | 查询登录开关策略 |
| PUT | `/api/auth/policy` | 否 | 切换登录开关（可选 `X-Admin-Key`） |
| GET | `/api/me` | 否 | 查询当前账号与授权功能 |
| GET / POST | `/api/device/status` | 否 | 读取 / 上报设备状态 |
| GET / POST | `/api/car/outside-temperature` | 否 | 读取 / 上报室外温度 |
| GET / PUT | `/api/seat-heat/link` | 否 | 读取 / 设置座椅加热联动 |
| POST | `/api/wheel/media` | 否 | 返回媒体键动作描述 |
| POST | `/api/wheel/shortcut` | 否 | 返回快捷键动作描述 |
| GET / PUT | `/api/wheel/config` | 否 | 读取 / 保存方向盘配置 |
| GET / PUT | `/api/seat-heat/config` | 否 | 读取 / 保存座椅加热配置 |
| POST | `/api/seat-heat/cycle` | 否 | 兼容座椅加热循环动作 |

兼容接口的登录、Token 与 action 协议由 `server.py` 实现，保持在仓库中以便后续按需启用；当前 App 的车控功能均在本地执行，不依赖这些接口。