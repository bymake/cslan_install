/**
 * Cloudflare Worker：Cslan / 智途爱东 在线升级 API + WebUSB ADB 安装页
 *
 * 站点根目录直接是安装页：
 * GET /                WebUSB ADB 安装页（public/index.html）
 * GET /apps/app.json   安装页读取的应用清单（?package=包名，默认老通用包）
 * GET /assets/*、/favicon.svg  安装页静态资源
 *
 * 多包名升级接口：
 * GET /api/health
 * GET /api/app/version?package=<包名>&versionCode=2108
 * GET /api/app/notice?package=<包名>
 * GET /api/app/download?package=<包名>
 *
 * 不带 package 参数时默认兼容老通用包 app.pwhs.universalinstaller。
 * 静态 APK 放在 public/ 下，通过 ASSETS 绑定读取。
 * 通知优先读取可选 KV 绑定 NOTICE_KV 的 notice:<包名> 键（老包也兼容 current 键），
 * 否则读取 apps.js 里各包名独立的 notice 配置。
 */

import { APPS, DEFAULT_PACKAGE } from "./apps.js";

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

function resolvePackage(url) {
  const pkg = (url.searchParams.get("package") || DEFAULT_PACKAGE).trim();
  const channel = (url.searchParams.get("channel") || "").trim();
  const base = APPS[pkg] || null;
  if (!base) return { pkg, channel, app: null };
  const variant = channel && base.variants && base.variants[channel];
  return {
    pkg,
    channel,
    app: variant ? { ...base, ...variant, notice: variant.notice || base.notice } : base,
  };
}

function downloadPath(pkg, channel) {
  const base = `/api/app/download?package=${encodeURIComponent(pkg)}`;
  return channel ? `${base}&channel=${encodeURIComponent(channel)}` : base;
}

function normalizeNotice(raw) {
  const src = raw && typeof raw === "object" ? raw : {};
  return {
    enabled: src.enabled !== false && String(src.enabled).toLowerCase() !== "false",
    id: String(src.id || "").trim(),
    title: String(src.title || "").trim(),
    content: String(src.content || src.message || "").trim(),
  };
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
async function installManifest(env, url, pkg, app) {
  const size = await apkAssetSize(env, url, app.apkFile);
  return {
    name: app.appName,
    packageName: pkg,
    versionName: app.versionName,
    apk: `/api/app/download?package=${encodeURIComponent(pkg)}`,
    size,
  };
}

async function resolveNotice(env, pkg, app) {
  let notice = normalizeNotice(app.notice);
  if (env.NOTICE_KV) {
    try {
      let kvNotice = await env.NOTICE_KV.get(`notice:${pkg}`, "json");
      if (!kvNotice && pkg === DEFAULT_PACKAGE) {
        kvNotice = await env.NOTICE_KV.get("current", "json");
      }
      if (kvNotice && typeof kvNotice === "object") {
        notice = normalizeNotice(kvNotice);
      }
    } catch (_) {
      // KV 读取失败时回退到内置配置，不影响其他接口。
    }
  }
  return notice;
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

    const publicBase = (env.PUBLIC_BASE_URL || url.origin).replace(/\/+$/, "");
    const legacyApp = APPS[DEFAULT_PACKAGE];

    if (path === "/api/health") {
      return json({
        ok: true,
        service: "cslan-version-api-worker",
        packageName: DEFAULT_PACKAGE,
        appName: legacyApp.appName,
        versionName: legacyApp.versionName,
        versionCode: legacyApp.versionCode,
        apkFile: legacyApp.apkFile,
        packages: Object.keys(APPS),
        time: Math.floor(Date.now() / 1000),
      });
    }

    if (path === "/api/app/version") {
      if (method !== "GET" && method !== "HEAD") {
        return json({ ok: false, error: "Method Not Allowed" }, 405);
      }
      const { pkg, channel, app } = resolvePackage(url);
      if (!app) {
        return json({ ok: false, error: `未知包名: ${pkg}` }, 404);
      }
      const rawCode = url.searchParams.get("versionCode");
      const clientCode = rawCode === null || rawCode === "" ? null : Number.parseInt(rawCode, 10);

      const payload = {
        ok: true,
        appName: app.appName,
        packageName: pkg,
        versionName: app.versionName,
        versionCode: app.versionCode,
        downloadUrl: `${publicBase}${downloadPath(pkg, channel)}`,
        changelog: app.changelog,
        publishedAt: app.publishedAt,
      };
      if (clientCode !== null && Number.isFinite(clientCode)) {
        payload.needUpdate = app.versionCode > clientCode;
      }
      return json(payload);
    }

    if (path === "/api/app/notice") {
      if (method !== "GET" && method !== "HEAD") {
        return json({ ok: false, error: "Method Not Allowed" }, 405);
      }
      const { pkg, app } = resolvePackage(url);
      if (!app) {
        return json({ ok: false, error: `未知包名: ${pkg}` }, 404);
      }
      const notice = await resolveNotice(env, pkg, app);
      const active = notice.enabled && (notice.title !== "" || notice.content !== "");
      return json({
        ok: true,
        packageName: pkg,
        enabled: active,
        id: active ? notice.id : "",
        title: active ? notice.title : "",
        content: active ? notice.content : "",
        updatedAt: app.noticeUpdatedAt || app.publishedAt,
      });
    }

    if (path === "/api/app/download") {
      if (method !== "GET" && method !== "HEAD") {
        return json({ ok: false, error: "Method Not Allowed" }, 405);
      }
      const { pkg, app } = resolvePackage(url);
      if (!app) {
        return json({ ok: false, error: `未知包名: ${pkg}` }, 404);
      }
      if (!env.ASSETS) {
        return json({ ok: false, error: "缺少 ASSETS 绑定，请检查 wrangler 配置" }, 500);
      }
      const assetUrl = new URL(`/${app.apkFile}`, url.origin).toString();
      const assetResp = await env.ASSETS.fetch(
        new Request(assetUrl, { method: "GET" })
      );
      if (!assetResp.ok) {
        return json({ ok: false, error: `APK 文件不存在: ${app.apkFile}` }, 404);
      }
      const headers = new Headers();
      headers.set("Content-Type", "application/vnd.android.package-archive");
      headers.set(
        "Content-Disposition",
        `attachment; filename="${app.apkFile}"`
      );
      headers.set("Cache-Control", "no-store");
      headers.set("Access-Control-Allow-Origin", "*");
      const length =
        assetResp.headers.get("Content-Length") ||
        (APK_SIZE_CACHE.has(app.apkFile) ? String(APK_SIZE_CACHE.get(app.apkFile)) : "");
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
      const { pkg, app } = resolvePackage(url);
      if (!app) {
        return json({ ok: false, error: `未知包名: ${pkg}` }, 404);
      }
      return json(await installManifest(env, url, pkg, app));
    }

    if (path === "/favicon.svg" || path.startsWith("/assets/")) {
      return serveAsset(env, url, path, method);
    }

    return json({ ok: false, error: "接口不存在" }, 404);
  },
};
