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
    versionName: "1.23.07",
    versionCode: 2124,
    apkFile: "cslan_install-public-v1.23.07.apk",
    changelog: "1.23.07：调整高级页面开关与座椅加热按钮边距。",
    publishedAt: "2027-01-02",
    noticeUpdatedAt: "2027-01-02",
    notice: DISABLED_NOTICE,
  },

  // AD 平台签渠道（智途爱东）。
  "app.cslan.install.private.ad": {
    appName: "智途爱东",
    versionName: "1.23.07",
    versionCode: 2124,
    apkFile: "cslan_install-private-ad-v1.23.07-platform.apk",
    changelog: "1.23.07：调整高级页面开关与座椅加热按钮边距。",
    publishedAt: "2027-01-02",
    noticeUpdatedAt: "2027-01-02",
    notice: DISABLED_NOTICE,
  },
};
