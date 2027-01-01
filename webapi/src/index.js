/**
 * Cloudflare Worker：Olucc 在线升级 API + WebUSB ADB 安装页
 *
 * 站点根目录直接是安装页：
 * GET /                WebUSB ADB 安装页（public/index.html）
 * GET /apps/app.json   安装页读取的应用清单，由本 Worker 按 [vars] 生成
 * GET /assets/*、/favicon.svg  安装页静态资源
 *
 * 原有升级接口（行为不变）：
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

/** 从 ASSETS 读取 public/ 下的静态资源并透传。 */
async function serveAsset(env, url, assetPath, method) {
  if (!env.ASSETS) {
    return json({ ok: false, error: "缺少 ASSETS 绑定，请检查 wrangler 配置" }, 500);
  }
  if (method !== "GET" && method !== "HEAD") {
    return json({ ok: false, error: "Method Not Allowed" }, 405);
  }
  const assetResp = await env.ASSETS.fetch(
    new Request(new URL(assetPath, url.origin).toString(), { method: "GET" })
  );
  if (!assetResp.ok) {
    return json({ ok: false, error: "资源不存在" }, 404);
  }
  const headers = new Headers(assetResp.headers);
  headers.set("Access-Control-Allow-Origin", "*");
  if (assetPath.endsWith(".html")) {
    // 安装页要保证拿到最新产物，避免缓存旧 bundle。
    headers.set("Cache-Control", "no-cache");
  }
  return new Response(method === "HEAD" ? null : assetResp.body, {
    status: 200,
    headers,
  });
}

/**
 * 取得 public/ 下 APK 的字节数。
 * 资源响应不一定带 Content-Length（本地与线上表现可能不同），
 * 因此退回一次性读取长度并按文件名缓存，避免每次请求都完整读一遍。
 */
const APK_SIZE_CACHE = new Map();

async function apkAssetSize(env, url, apkFile) {
  if (APK_SIZE_CACHE.has(apkFile)) {
    return APK_SIZE_CACHE.get(apkFile);
  }
  if (!env.ASSETS) {
    return 0;
  }

  const assetUrl = new URL(`/${apkFile}`, url.origin).toString();
  let size = 0;

  try {
    const head = await env.ASSETS.fetch(new Request(assetUrl, { method: "HEAD" }));
    if (head.ok) {
      const length = Number.parseInt(head.headers.get("Content-Length") || "0", 10);
      if (Number.isFinite(length) && length > 0) size = length;
    }
  } catch (_) {
    // 忽略，继续尝试完整读取。
  }

  if (size === 0) {
    try {
      const full = await env.ASSETS.fetch(new Request(assetUrl, { method: "GET" }));
      if (full.ok) {
        size = (await full.arrayBuffer()).byteLength;
      }
    } catch (_) {
      // 取不到大小不影响安装，页面会改用下载响应的 Content-Length。
    }
  }

  if (size > 0) {
    APK_SIZE_CACHE.set(apkFile, size);
  }
  return size;
}

/** 生成安装页读取的 app.json，与 /api/app/download 共用同一份版本配置。 */
async function installManifest(env, url) {
  const apkFile = env.APK_FILE || "olucc-install-car-tv-v1.22.14-gate32-platform.apk";
  const size = await apkAssetSize(env, url, apkFile);

  return {
    name: env.APP_NAME || "通用安装",
    packageName: env.PACKAGE_NAME || "app.pwhs.universalinstaller",
    versionName: env.VERSION_NAME || "1.22.14",
    apk: "/api/app/download",
    size,
  };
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
    const versionName = env.VERSION_NAME || "1.22.14";
    const versionCode = Number.parseInt(env.VERSION_CODE || "2116", 10);
    const apkFile = env.APK_FILE || "olucc-install-car-tv-v1.22.14-gate32-platform.apk";
    const changelog =
      env.CHANGELOG ||
      "1.22.14：微信键映射改为功能开发中占位（选择应用和开关不可操作）；回退上传页改动；更新联系方式与文案。";
    const publishedAt = env.PUBLISHED_AT || "2027-01-01";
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

    if (path === "/api/health") {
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
      const length =
        assetResp.headers.get("Content-Length") ||
        (APK_SIZE_CACHE.has(apkFile) ? String(APK_SIZE_CACHE.get(apkFile)) : "");
      if (length) headers.set("Content-Length", length);
      return new Response(method === "HEAD" ? null : assetResp.body, {
        status: 200,
        headers,
      });
    }

    // ---------- WebUSB ADB 安装页（站点根目录，静态产物在 public/ 根下） ----------
    if (path === "/") {
      return serveAsset(env, url, "/index.html", method);
    }

    if (path === "/apps/app.json") {
      if (method !== "GET" && method !== "HEAD") {
        return json({ ok: false, error: "Method Not Allowed" }, 405);
      }
      return json(await installManifest(env, url));
    }

    if (path === "/favicon.svg" || path.startsWith("/assets/")) {
      return serveAsset(env, url, path, method);
    }

    return json({ ok: false, error: "接口不存在" }, 404);
  },
};
