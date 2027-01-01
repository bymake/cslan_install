# Modifications / 修改说明

This repository is based on
[pass-with-high-score/universal-installer](https://github.com/pass-with-high-score/universal-installer)
(tag `v1.14.0`, commit `f965681c7b589c28b4f0e3257d1edb63946fd21a`), licensed under **GPL-3.0-only**.
本仓库在此基础上修改，继续以 **GPL-3.0-only** 许可发布，完整许可证见 `LICENSE`。

本仓库自上游版本后进行了大量修改，当前独立维护，不再跟随上游主线更新。

## Changes / 当前改动

- **品牌与渠道**：应用名称、图标与包名已独立；发行渠道为 `app.cslan.install.public`（公签版）与 `app.cslan.install.private.ad`（智途爱东平台签版）。
- **单 APK 三模式**：支持电视版（TV）/ 手机版（PHONE）/ 车机版（CAR），首次启动由用户显式选择，设置页可切换。
- **车机高级模块（仅 CAR 模式）**：本机执行方向盘媒体键派发、按键映射、自启动、保活、无障碍与通知使用权通道等功能。
- **内置 HiCar**：基于 [GGBondLab/OpenHC](https://github.com/GGBondLab/OpenHC)（GPL-3.0）集成，来源与许可证说明见 `openhc/THIRD_PARTY_NOTICES.md`。
- **在线更新**：使用 `https://api.cslan.com` 的新渠道接口，旧包名兼容接口已移除。
- **构建结构**：仓库仅保留 `:core`、`:cslan`、`:openhc`、`:cslan-baselineprofile`；车机版主产物由 `:cslan` 两个渠道 Release 任务生成。