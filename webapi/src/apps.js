/**
 * 各发行渠道的版本与通知配置（多个包名共用同一个 Worker / 域名）。
 *
 * 仅保留两个正式渠道：
 * - app.cslan.install.public：公签版
 * - app.cslan.install.private.ad：AD 平台签版（智途+）
 */
export const DEFAULT_PACKAGE = "app.cslan.install.private.ad";

const DISABLED_NOTICE = {
  enabled: false,
  id: "",
  title: "",
  content: "",
};

export const APPS = {
  // 公签渠道。
  "app.cslan.install.public": {
    appName: "通用安装",
    versionName: "1.23.10",
    versionCode: 2127,
    apkFile: "cslan_install-public-v1.23.10.apk",
    changelog: "1.23.10：版本检查接口调整为 /v，兼容旧接口。",
    publishedAt: "2027-01-02",
    noticeUpdatedAt: "2027-01-02",
    notice: DISABLED_NOTICE,
  },

  // AD 平台签渠道（智途+）。
  "app.cslan.install.private.ad": {
    appName: "智途+",
    versionName: "1.23.10",
    versionCode: 2127,
    apkFile: "cslan_install-private-ad-v1.23.10-platform.apk",
    changelog: "1.23.10：版本检查接口调整为 /v，兼容旧接口。",
    publishedAt: "2027-01-02",
    noticeUpdatedAt: "2027-01-02",
    notice: DISABLED_NOTICE,
  },
};
