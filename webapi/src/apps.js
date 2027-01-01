/**
 * 各发行渠道的版本与通知配置（多个包名共用同一个 Worker / 域名）。
 *
 * 兼容说明：
 * - 旧包名 app.pwhs.universalinstaller / app.olucc.install.public / app.olucc.install.private.ad
 *   只用于让已安装客户端收到同包名、同签名的升级桥 APK；
 * - 升级桥安装后，客户端改用新包名 app.cslan.install.* + channel=*Legacy 查询，
 *   旧包名接口不再参与后续更新与通知；
 * - 新安装用户直接走 app.cslan.install.public / app.cslan.install.private.ad。
 */
export const DEFAULT_PACKAGE = "app.pwhs.universalinstaller";

const DISABLED_NOTICE = {
  enabled: false,
  id: "",
  title: "",
  content: "",
};

export const APPS = {
  // 旧通用包：同包名原地升级为智途爱东版（平台签），升级后切到新接口 universalLegacy 通道。
  [DEFAULT_PACKAGE]: {
    appName: "智途爱东",
    versionName: "1.23.01",
    versionCode: 2118,
    apkFile: "cslan_install-universal-legacy-v1.23.01-platform.apk",
    changelog:
      "1.23.01：旧通用包原地升级为智途爱东版，升级后切换到 api.cslan.com 新接口。",
    publishedAt: "2027-01-01",
    noticeUpdatedAt: "2027-01-01",
    notice: {
      enabled: true,
      id: "newyear-2027",
      title: "通知",
      content: "新年快乐",
    },
  },

  // 旧公签包：仅负责迁移到新接口 publicLegacy 通道。
  "app.olucc.install.public": {
    appName: "通用安装",
    versionName: "1.23.01",
    versionCode: 2118,
    apkFile: "cslan_install-public-legacy-v1.23.01.apk",
    changelog:
      "1.23.01：旧公签包原地升级，随后使用 api.cslan.com 新接口进行更新与接收通知。",
    publishedAt: "2027-01-01",
    noticeUpdatedAt: "2027-01-01",
    notice: DISABLED_NOTICE,
  },

  // 旧智途爱东包：仅负责迁移到新接口 privateAdLegacy 通道。
  "app.olucc.install.private.ad": {
    appName: "智途爱东",
    versionName: "1.23.01",
    versionCode: 2118,
    apkFile: "cslan_install-private-ad-legacy-v1.23.01-platform.apk",
    changelog:
      "1.23.01：旧智途爱东包原地升级，随后使用 api.cslan.com 新接口进行更新与接收通知。",
    publishedAt: "2027-01-01",
    noticeUpdatedAt: "2027-01-01",
    notice: DISABLED_NOTICE,
  },

  // 新公签渠道：新安装包 + 旧公签升级桥通道。
  "app.cslan.install.public": {
    appName: "通用安装",
    versionName: "1.23.01",
    versionCode: 2118,
    apkFile: "cslan_install-public-v1.23.01.apk",
    changelog:
      "1.23.01：新增旧包名兼容升级桥；新包名使用独立在线更新与独立通知。",
    publishedAt: "2027-01-01",
    noticeUpdatedAt: "2027-01-01",
    notice: DISABLED_NOTICE,
    variants: {
      publicLegacy: {
        versionName: "1.23.01",
        versionCode: 2118,
        apkFile: "cslan_install-public-legacy-v1.23.01.apk",
        changelog:
          "1.23.01：旧公签包已完成新接口迁移，可继续通过 cslan 新接口更新。",
      },
    },
  },

  // 新智途爱东渠道：新安装包 + 旧智途爱东包、旧通用包两个升级桥通道。
  "app.cslan.install.private.ad": {
    appName: "智途爱东",
    versionName: "1.23.01",
    versionCode: 2118,
    apkFile: "cslan_install-private-ad-v1.23.01-platform.apk",
    changelog:
      "1.23.01：新增旧包名兼容升级桥；新包名使用独立在线更新与独立通知。",
    publishedAt: "2027-01-01",
    noticeUpdatedAt: "2027-01-01",
    notice: DISABLED_NOTICE,
    variants: {
      privateAdLegacy: {
        versionName: "1.23.01",
        versionCode: 2118,
        apkFile: "cslan_install-private-ad-legacy-v1.23.01-platform.apk",
        changelog:
          "1.23.01：旧智途爱东包已完成新接口迁移，可继续通过 cslan 新接口更新。",
      },
      universalLegacy: {
        versionName: "1.23.01",
        versionCode: 2118,
        apkFile: "cslan_install-universal-legacy-v1.23.01-platform.apk",
        changelog:
          "1.23.01：旧通用包已升级为智途爱东版，并切换至 cslan 新接口。",
      },
    },
  },
};
