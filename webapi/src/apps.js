/**
 * 各发行渠道的版本与通知配置（多个包名共用同一个 Worker / 域名）。
 *
 * 旧包名接口仅用于让老版本收到升级提示，并下载安装新包名 APK：
 * - 旧通用包 / 旧智途爱东包 -> 新智途爱东包 app.cslan.install.private.ad
 * - 旧公签包 -> 新公签包 app.cslan.install.public
 * 新包安装后直接使用自己的新包名接口更新与接收通知。
 */
export const DEFAULT_PACKAGE = "app.pwhs.universalinstaller";

const DISABLED_NOTICE = {
  enabled: false,
  id: "",
  title: "",
  content: "",
};

export const APPS = {
  // 旧通用包接口：返回新包名智途爱东 APK，安装后是一个新的独立应用。
  [DEFAULT_PACKAGE]: {
    appName: "智途爱东",
    versionName: "1.23.03",
    versionCode: 2120,
    apkFile: "cslan_install-private-ad-v1.23.03-platform.apk",
    changelog:
      "1.23.03：下载并安装新包名智途爱东版（app.cslan.install.private.ad），老版本无需卸载。",
    publishedAt: "2027-01-01",
    noticeUpdatedAt: "2027-01-01",
    notice: {
      enabled: true,
      id: "newyear-2027",
      title: "通知",
      content: "新年快乐",
    },
  },

  // 旧公签包接口：返回新公签包 APK。
  "app.olucc.install.public": {
    appName: "通用安装",
    versionName: "1.23.03",
    versionCode: 2120,
    apkFile: "cslan_install-public-v1.23.03.apk",
    changelog:
      "1.23.03：下载并安装新包名公签版（app.cslan.install.public），清理未使用图片资源。",
    publishedAt: "2027-01-01",
    noticeUpdatedAt: "2027-01-01",
    notice: DISABLED_NOTICE,
  },

  // 旧智途爱东包接口：返回新智途爱东包 APK。
  "app.olucc.install.private.ad": {
    appName: "智途爱东",
    versionName: "1.23.03",
    versionCode: 2120,
    apkFile: "cslan_install-private-ad-v1.23.03-platform.apk",
    changelog:
      "1.23.03：下载并安装新包名智途爱东版（app.cslan.install.private.ad），更新 AD 渠道 Logo。",
    publishedAt: "2027-01-01",
    noticeUpdatedAt: "2027-01-01",
    notice: DISABLED_NOTICE,
  },

  // 新公签渠道。
  "app.cslan.install.public": {
    appName: "通用安装",
    versionName: "1.23.03",
    versionCode: 2120,
    apkFile: "cslan_install-public-v1.23.03.apk",
    changelog: "1.23.03：清理未使用图片资源。",
    publishedAt: "2027-01-01",
    noticeUpdatedAt: "2027-01-01",
    notice: DISABLED_NOTICE,
  },

  // 新智途爱东渠道。
  "app.cslan.install.private.ad": {
    appName: "智途爱东",
    versionName: "1.23.03",
    versionCode: 2120,
    apkFile: "cslan_install-private-ad-v1.23.03-platform.apk",
    changelog: "1.23.03：更新 AD 渠道 Logo 并清理未使用图片资源。",
    publishedAt: "2027-01-01",
    noticeUpdatedAt: "2027-01-01",
    notice: DISABLED_NOTICE,
  },
};
