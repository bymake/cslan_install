/**
 * 各发行渠道的版本与通知配置（多个包名共用同一个 Worker / 域名）。
 *
 * 仅保留两个正式渠道：
 * - app.cslan.install.public：公签版
 * - app.cslan.install.private.ad：AD 平台签版（智途爱东）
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
    versionName: "1.23.04",
    versionCode: 2121,
    apkFile: "cslan_install-public-v1.23.04.apk",
    changelog: "1.23.04：HiCar 连接提示与设备名称统一显示为 HiCar。",
    publishedAt: "2027-01-01",
    noticeUpdatedAt: "2027-01-01",
    notice: DISABLED_NOTICE,
  },

  // AD 平台签渠道（智途爱东）。
  "app.cslan.install.private.ad": {
    appName: "智途爱东",
    versionName: "1.23.04",
    versionCode: 2121,
    apkFile: "cslan_install-private-ad-v1.23.04-platform.apk",
    changelog: "1.23.04：HiCar 连接提示与设备名称统一显示为 HiCar。",
    publishedAt: "2027-01-01",
    noticeUpdatedAt: "2027-01-01",
    notice: DISABLED_NOTICE,
  },
};
