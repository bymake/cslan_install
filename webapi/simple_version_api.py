#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
极简在线升级 API（只依赖 Python 3 标准库）

App 固定请求：
  GET /api/app/version?package=app.pwhs.universalinstaller&versionCode=2108
  GET /api/app/download

启动示例：
  python3 simple_version_api.py

环境变量（可选）：
  HOST=127.0.0.1
  PORT=8090
  PUBLIC_BASE_URL=https://api.olucc.com
  APK_PATH=/opt/version-api/olucc-install-car-tv-v1.22.7-gate25-platform.apk

注意：车机上 1.22.6 如果是平台签名版，这里必须放平台签名版 v1.22.7；
如果是通用签名版，请把 APK_PATH 换成通用签名版，否则系统安装时会报签名不一致。
"""

import json
import os
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

BASE_DIR = Path(__file__).resolve().parent

PACKAGE_NAME = os.environ.get("PACKAGE_NAME", "app.pwhs.universalinstaller")
VERSION_NAME = os.environ.get("VERSION_NAME", "1.22.7")
VERSION_CODE = int(os.environ.get("VERSION_CODE", "2109"))
PUBLIC_BASE_URL = os.environ.get("PUBLIC_BASE_URL", "https://api.olucc.com").rstrip("/")
APK_PATH = Path(
    os.environ.get(
        "APK_PATH",
        str(BASE_DIR / "public" / "olucc-install-car-tv-v1.22.7-gate25-platform.apk"),
    )
)
HOST = os.environ.get("HOST", "127.0.0.1")
PORT = int(os.environ.get("PORT", "8090"))
CHANGELOG = os.environ.get(
    "CHANGELOG",
    "1.22.7：修复安装页无网络后无法恢复 Wi-Fi、二维码地址不刷新的问题；平台签名版无网络时可自动尝试恢复 Wi-Fi",
)
PUBLISHED_AT = os.environ.get("PUBLISHED_AT", "2026-12-31")


class UpgradeHandler(BaseHTTPRequestHandler):
    server_version = "OluccUpgradeAPI/1.0"

    def log_message(self, fmt, *args):
        sys.stderr.write("[%s] %s\n" % (time.strftime("%Y-%m-%d %H:%M:%S"), fmt % args))

    def _send_json(self, status, payload):
        body = json.dumps(payload, ensure_ascii=False, indent=2).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def do_HEAD(self):
        self._dispatch("HEAD")

    def do_GET(self):
        self._dispatch("GET")

    def _dispatch(self, method):
        parsed = urlparse(self.path)
        path = parsed.path.rstrip("/") or "/"

        if path in ("/", "/api/health"):
            self._send_json(
                200,
                {
                    "ok": True,
                    "service": "olucc-version-api",
                    "versionName": VERSION_NAME,
                    "versionCode": VERSION_CODE,
                    "apkExists": APK_PATH.is_file(),
                    "time": int(time.time()),
                },
            )
            return

        if path == "/api/app/version":
            query = parse_qs(parsed.query)
            pkg = (query.get("package") or [PACKAGE_NAME])[0]
            client_code = None
            try:
                client_code = int((query.get("versionCode") or [""])[0])
            except (TypeError, ValueError):
                pass

            if pkg != PACKAGE_NAME:
                self._send_json(404, {"ok": False, "error": f"未知包名: {pkg}"})
                return

            payload = {
                "ok": True,
                "packageName": PACKAGE_NAME,
                "versionName": VERSION_NAME,
                "versionCode": VERSION_CODE,
                "downloadUrl": f"{PUBLIC_BASE_URL}/api/app/download",
                "changelog": CHANGELOG,
                "publishedAt": PUBLISHED_AT,
            }
            if client_code is not None:
                payload["needUpdate"] = VERSION_CODE > client_code
            self._send_json(200, payload)
            return

        if path == "/api/app/download":
            if not APK_PATH.is_file():
                self._send_json(404, {"ok": False, "error": f"APK 文件不存在: {APK_PATH}"})
                return
            size = APK_PATH.stat().st_size
            self.send_response(200)
            self.send_header("Content-Type", "application/vnd.android.package-archive")
            self.send_header("Content-Disposition", 'attachment; filename="olucc-v1.22.7.apk"')
            self.send_header("Content-Length", str(size))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            if method == "HEAD":
                return
            try:
                with APK_PATH.open("rb") as f:
                    while True:
                        chunk = f.read(64 * 1024)
                        if not chunk:
                            break
                        self.wfile.write(chunk)
            except (BrokenPipeError, ConnectionResetError):
                self.log_message("客户端中断下载: %s", self.client_address[0])
            return

        self._send_json(404, {"ok": False, "error": "接口不存在"})


def main():
    if not APK_PATH.is_file():
        print(f"[WARN] APK 文件不存在：{APK_PATH}")
        print("[WARN] 版本接口仍可返回，但 /api/app/download 会报 404，请先设置 APK_PATH")
    else:
        print(f"[OK] APK: {APK_PATH} ({APK_PATH.stat().st_size} bytes)")
    print(f"[OK] Version: {VERSION_NAME} / {VERSION_CODE}, package={PACKAGE_NAME}")
    print(f"[OK] Download URL: {PUBLIC_BASE_URL}/api/app/download")
    server = ThreadingHTTPServer((HOST, PORT), UpgradeHandler)
    print(f"[OK] Listening on http://{HOST}:{PORT}")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nstopped")


if __name__ == "__main__":
    main()
