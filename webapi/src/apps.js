/**
 * 各发行渠道的版本与通知配置（多个包名共用同一个 Worker / 域名）。
 *
 * 注意：
 * - 每个包名必须使用自己独立的 applicationId 和签名证书；
 * - apkFile 对应 public/ 目录下的实际文件名；
 * - notice 按包名独立配置，id 改变后车机会再次弹窗。
 */
export const DEFAULT_PACKAGE = "app.pwhs.universalinstaller";

export const APPS = {
  // 老版本通用安装包（保留原接口，方便旧设备继续升级；对外名称为爱东智途）
  [DEFAULT_PACKAGE]: {
    appName: "爱东智途",
    versionName: "1.22.14",
    versionCode: 2116,
    apkFile: "cslan_install-v1.22.14-gate32-platform.apk",
    changelog:
      "1.22.14：微信键映射改为功能开发中占位（选择应用和开关不可操作）；回退上传页改动；更新联系方式与文案。",
    publishedAt: "2027-01-01",
    noticeUpdatedAt: "2026-12-31",
    notice: {
      enabled: true,
      id: "newyear-2027",
      title: "通知",
      content: "新年快乐",
    },
  },

  // 渠道 1：个签发布版，名称/图标保持“通用安装”
  "app.cslan.install.public": {
    appName: "通用安装",
    versionName: "1.23.00",
    versionCode: 2117,
    apkFile: "cslan_install-public-v1.23.00.apk",
    changelog:
      "1.23.00：升级版本号规则；优化公签发布渠道，使用独立包名、独立在线更新与独立通知。",
    publishedAt: "2027-01-01",
    noticeUpdatedAt: "2027-01-01",
    notice: {
      enabled: false,
      id: "public-notice",
      title: "",
      content: "",
    },
  },

  // 渠道 2：AD 渠道平台签版，名称/图标为“智途爱东”
  "app.cslan.install.private.ad": {
    appName: "智途爱东",
    versionName: "1.23.00",
    versionCode: 2117,
    apkFile: "cslan_install-private-ad-v1.23.00-platform.apk",
    changelog:
      "1.23.00：升级版本号规则；优化智途爱东 AD 渠道，使用独立包名、独立在线更新与独立通知。",
    publishedAt: "2027-01-01",
    noticeUpdatedAt: "2027-01-01",
    notice: {
      enabled: false,
      id: "private-ad-notice",
      title: "",
      content: "",
    },
  },
};
