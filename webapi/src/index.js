/**
 * Cloudflare Worker：Cslan / 智途+ 在线升级 API + WebUSB ADB 安装页
 *
 * 同一个 Worker 按 Host 拆分两套职责：
 *
 * 1) 接口域名 api.cslan.com（只提供接口，不提供页面）：
 *    GET /                     {"message":"v <版本号>"}
 *    GET /api/health
 *    GET /v?package=<包名>&versionCode=2108
 *    GET /api/app/version?package=<包名>&versionCode=2108（旧客户端兼容别名）
 *    GET /api/app/notice?package=<包名>
 *    GET /api/app/download?package=<包名>
 *    其余路径一律 404 {"message":"Not Found"}
 *
 * 2) 其他域名（cslan.com 等，只提供安装页，不提供接口）：
 *    GET /                WebUSB ADB 安装页（public/index.html）
 *    GET /apps/app.json   安装页读取的应用清单（?package=包名，默认智途+渠道）
 *    GET /apk?package=<包名>  安装页同源下载 APK
 *    GET /assets/*、/favicon.svg  安装页静态资源
 *    其余路径（含 /v、/api/*）一律 404 {"message":"Not Found"}
 *
 * 不带 package 参数时默认使用 AD 平台签渠道 app.cslan.install.private.ad。
 * 静态 APK 放在 public/ 下，通过 ASSETS 绑定读取。
 * 通知优先读取可选 KV 绑定 NOTICE_KV 的 notice:<包名> 键，
 * 否则读取 apps.js 里各包名独立的 notice 配置。
 */

import { APPS, DEFAULT_PACKAGE } from "./apps.js";

/** 只有这个主机名走接口，其余主机只提供安装页。 */
const API_HOST = "api.cslan.com";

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

function notFound() {
  return json({ message: "Not Found" }, 404);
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

/** 生成安装页读取的 app.json；apk 必须是页面同源路径（安装页会校验）。 */
async function installManifest(env, url, pkg, app) {
  const size = await apkAssetSize(env, url, app.apkFile);
  return {
    name: app.appName,
    packageName: pkg,
    versionName: app.versionName,
    apk: `/apk?package=${encodeURIComponent(pkg)}`,
    size,
  };
}

async function resolveNotice(env, pkg, app) {
  let notice = normalizeNotice(app.notice);
  if (env.NOTICE_KV) {
    try {
      const kvNotice = await env.NOTICE_KV.get(`notice:${pkg}`, "json");
      if (kvNotice && typeof kvNotice === "object") {
        notice = normalizeNotice(kvNotice);
      }
    } catch (_) {
      // KV 读取失败时回退到内置配置，不影响其他接口。
    }
  }
  return notice;
}

/** 返回对应包名的 APK 附件（接口域名与安装页同源下载共用）。 */
async function serveApk(env, url, method) {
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
  const assetResp = await env.ASSETS.fetch(new Request(assetUrl, { method: "GET" }));
  if (!assetResp.ok) {
    return json({ ok: false, error: `APK 文件不存在: ${app.apkFile}` }, 404);
  }
  const headers = new Headers();
  headers.set("Content-Type", "application/vnd.android.package-archive");
  headers.set("Content-Disposition", `attachment; filename="${app.apkFile}"`);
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

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, "") || "/";
    const method = request.method.toUpperCase();
    const host = url.hostname.toLowerCase();
    const isApiHost = host === API_HOST;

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

    // ---------- 接口域名 api.cslan.com：只有这里走接口 ----------
    if (isApiHost) {
      if (path === "/") {
        if (method !== "GET" && method !== "HEAD") {
          return json({ ok: false, error: "Method Not Allowed" }, 405);
        }
        return json({ message: `v ${legacyApp.versionName}` });
      }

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

      if (path === "/v" || path === "/api/app/version") {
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
        return serveApk(env, url, method);
      }

      // 接口域名不提供安装页及其静态资源。
      return notFound();
    }

    // ---------- 其他域名（cslan.com 等）：只提供安装页 ----------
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

    // 安装页同源下载 APK（页面脚本要求 APK 与页面同源，因此不能走接口域名的 /api/app/download）。
    if (path === "/apk") {
      return serveApk(env, url, method);
    }

    if (path === "/favicon.svg" || path.startsWith("/assets/")) {
      return serveAsset(env, url, path, method);
    }

    // 页面域名不提供任何接口（/v、/api/*）。
    return notFound();
  },
};
