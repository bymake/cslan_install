/**
 * Cloudflare Worker：Olucc 在线升级 API
 *
 * GET /api/health
 * GET /api/app/version?package=app.pwhs.universalinstaller&versionCode=2108
 * GET /api/app/notice
 * GET /api/app/download
 *
 * 静态 APK 放在 public/ 下，通过 ASSETS 绑定读取。
 * 通知优先读取可选 KV 绑定 NOTICE_KV 的 current 键，否则读取 NOTICE_* 环境变量。
 */

const JSON_HEADERS = {
  "Content-Type": "application/json; charset=utf-8",
  "Cache-Control": "no-store",
  "Access-Control-Allow-Origin": "*",
};

function json(data, status = 200) {
  return new Response(JSON.stringify(data, null, 2), {
    status,
    headers: JSON_HEADERS,
  });
}

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, "") || "/";
    const method = request.method.toUpperCase();

    if (method === "OPTIONS") {
      return new Response(null, {
        status: 204,
        headers: {
          "Access-Control-Allow-Origin": "*",
          "Access-Control-Allow-Methods": "GET, HEAD, OPTIONS",
          "Access-Control-Allow-Headers": "Content-Type",
        },
      });
    }

    const packageName = env.PACKAGE_NAME || "app.pwhs.universalinstaller";
    const versionName = env.VERSION_NAME || "1.22.13";
    const versionCode = Number.parseInt(env.VERSION_CODE || "2115", 10);
    const apkFile = env.APK_FILE || "olucc-install-car-tv-v1.22.13-gate31-platform.apk";
    const changelog =
      env.CHANGELOG ||
      "1.22.13：修正网络调试 IPv4 无法连接问题：车机 adbd 只监听 IPv6 5555 且 IPv4 5555 被系统屏蔽，软件内新增 IPv4 5557→IPv6 5555 TCP 转发并随网络调试开关启停，界面显示 IPv4:5557，电脑可正常连接 ADB。";
    const publishedAt = env.PUBLISHED_AT || "2026-12-31";
    const publicBase = (env.PUBLIC_BASE_URL || url.origin).replace(/\/+$/, "");

    let notice = {
      enabled: String(env.NOTICE_ENABLED || "false").toLowerCase() === "true",
      id: String(env.NOTICE_ID || "").trim(),
      title: String(env.NOTICE_TITLE || "").trim(),
      content: String(env.NOTICE_CONTENT || "").trim(),
    };
    if (env.NOTICE_KV) {
      try {
        const kvNotice = await env.NOTICE_KV.get("current", "json");
        if (kvNotice && typeof kvNotice === "object") {
          notice = {
            enabled: kvNotice.enabled !== false,
            id: String(kvNotice.id || "").trim(),
            title: String(kvNotice.title || "").trim(),
            content: String(kvNotice.content || kvNotice.message || "").trim(),
          };
        }
      } catch (_) {
        // KV 读取失败时回退到环境变量配置，不影响其他接口。
      }
    }

    if (path === "/" || path === "/api/health") {
      return json({
        ok: true,
        service: "olucc-version-api-worker",
        packageName,
        versionName,
        versionCode,
        apkFile,
        time: Math.floor(Date.now() / 1000),
      });
    }

    if (path === "/api/app/version") {
      if (method !== "GET" && method !== "HEAD") {
        return json({ ok: false, error: "Method Not Allowed" }, 405);
      }
      const pkg = url.searchParams.get("package") || packageName;
      if (pkg !== packageName) {
        return json({ ok: false, error: `未知包名: ${pkg}` }, 404);
      }
      const rawCode = url.searchParams.get("versionCode");
      const clientCode = rawCode === null || rawCode === "" ? null : Number.parseInt(rawCode, 10);

      const payload = {
        ok: true,
        packageName,
        versionName,
        versionCode,
        downloadUrl: `${publicBase}/api/app/download`,
        changelog,
        publishedAt,
      };
      if (clientCode !== null && Number.isFinite(clientCode)) {
        payload.needUpdate = versionCode > clientCode;
      }
      return json(payload);
    }

    if (path === "/api/app/notice") {
      if (method !== "GET" && method !== "HEAD") {
        return json({ ok: false, error: "Method Not Allowed" }, 405);
      }
      const active = notice.enabled && (notice.title !== "" || notice.content !== "");
      return json({
        ok: true,
        enabled: active,
        id: active ? notice.id : "",
        title: active ? notice.title : "",
        content: active ? notice.content : "",
        updatedAt: env.NOTICE_UPDATED_AT || publishedAt,
      });
    }

    if (path === "/api/app/download") {
      if (method !== "GET" && method !== "HEAD") {
        return json({ ok: false, error: "Method Not Allowed" }, 405);
      }
      if (!env.ASSETS) {
        return json({ ok: false, error: "缺少 ASSETS 绑定，请检查 wrangler 配置" }, 500);
      }
      const assetUrl = new URL(`/${apkFile}`, url.origin).toString();
      const assetResp = await env.ASSETS.fetch(
        new Request(assetUrl, { method: "GET" })
      );
      if (!assetResp.ok) {
        return json({ ok: false, error: `APK 文件不存在: ${apkFile}` }, 404);
      }
      const headers = new Headers();
      headers.set("Content-Type", "application/vnd.android.package-archive");
      headers.set(
        "Content-Disposition",
        `attachment; filename="${apkFile}"`
      );
      headers.set("Cache-Control", "no-store");
      headers.set("Access-Control-Allow-Origin", "*");
      const length = assetResp.headers.get("Content-Length");
      if (length) headers.set("Content-Length", length);
      return new Response(method === "HEAD" ? null : assetResp.body, {
        status: 200,
        headers,
      });
    }

    return json({ ok: false, error: "接口不存在" }, 404);
  },
};
