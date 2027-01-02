/**
 * 各发行渠道的版本与通知配置（多个包名共用同一个 Worker / 域名）。
 *
 * 仅保留两个正式渠道：
 * - app.cslan.install.public：公签版
 * - app.cslan.install.private.ad：AD 平台签版（智途+）
 */
export const DEFAULT_PACKAGE = "app.cslan.install.private.ad";

const TEST_NOTICE = {
  enabled: true,
  id: "test-20270102-01",
  title: "测试通知",
  content: "这是一条测试通知内容",
};

export const APPS = {
  // 公签渠道。
  "app.cslan.install.public": {
    appName: "通用安装",
    versionName: "1.24.1",
    versionCode: 2130,
    apkFile: "cslan_install-public-v1.24.1.apk",
    changelog: "1.24.1：优化快捷操作展开动效、9槽布局与编辑交互，修复长按拖动闪退。",
    publishedAt: "2027-01-02",
    noticeUpdatedAt: "2027-01-02",
    notice: TEST_NOTICE,
  },

  // AD 平台签渠道（智途+）。
  "app.cslan.install.private.ad": {
    appName: "智途+",
    versionName: "1.24.1",
    versionCode: 2130,
    apkFile: "cslan_install-private-ad-v1.24.1-platform.apk",
    changelog: "1.24.1：优化快捷操作展开动效、9槽布局与编辑交互，修复长按拖动闪退。",
    publishedAt: "2027-01-02",
    noticeUpdatedAt: "2027-01-02",
    notice: TEST_NOTICE,
  },
};
