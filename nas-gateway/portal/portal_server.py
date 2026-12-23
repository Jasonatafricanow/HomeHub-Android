"""Lightweight HomeHub Unified Portal server for fnOS FPK (:8001/app/homehub-portal/).

Listens on a Unix domain socket (for fnOS app gateway) or TCP address (--tcp HOST:PORT for local testing).
Serves the unified warm-paper/warm-ink portal page and a local /api/system probe for the 13 NAS services.
"""
from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor
from http.server import BaseHTTPRequestHandler
import json
import os
import socket
import socketserver
import sys
import time
from typing import Any
from urllib.parse import urlsplit

SERVICE_PROBES: list[tuple[str, str, str, int]] = [
    ("workbench", "工作台核心", "127.0.0.1", 8791),
    ("piweb", os.environ.get("HUB_CONSOLE_LABEL", "代理控制台"), "127.0.0.1", 30141),
    ("primary", os.environ.get("HUB_PRIMARY_AGENT_LABEL", "主代理网关"), "127.0.0.1", 8892),
    ("assistant", os.environ.get("HUB_ASSISTANT_AGENT_LABEL", "协作代理网关"), "127.0.0.1", 8893),
    ("nutrition", "家庭健康", "127.0.0.1", 3456),
    ("mihomo", "旁路代理", "127.0.0.1", 9090),
    ("mrmem_primary", os.environ.get("HUB_PRIMARY_MEMORY_LABEL", "MR-Mem 主记忆"), "127.0.0.1", 8883),
    ("mrmem_v41", "MR-Mem 工作记忆", "127.0.0.1", 8882),
    ("atlas", "记忆图谱", "127.0.0.1", 8879),
    ("miband", "手环健康桥", "127.0.0.1", 8788),
    ("fluxdown", "下载中心", "127.0.0.1", 17800),
    ("ow", "MR 观察窗", "127.0.0.1", 8881),
    ("desktop", "家里桌面 (noVNC)", "127.0.0.1", 6080),
]


def probe_services(probes: list[tuple[str, str, str, int]] | None = None) -> list[dict[str, Any]]:
    items = probes if probes is not None else SERVICE_PROBES

    def _one(entry: tuple[str, str, str, int]) -> dict[str, Any]:
        sid, label, host, port = entry
        online = False
        latency_ms = 0
        t0 = time.time()
        try:
            with socket.create_connection((host, port), timeout=1.0):
                online = True
            latency_ms = int((time.time() - t0) * 1000)
        except OSError:
            online = False
        return {
            "id": sid,
            "label": label,
            "port": port,
            "online": online,
            "latency_ms": latency_ms,
        }

    with ThreadPoolExecutor(max_workers=max(1, len(items))) as pool:
        return list(pool.map(_one, items))


def make_portal_handler(prefix: str, www_dir: str, log_file: str = ""):
    clean_prefix = prefix.rstrip("/")
    index_path = os.path.join(www_dir, "index.html")

    def _log(msg: str) -> None:
        if not log_file:
            return
        try:
            with open(log_file, "a", encoding="utf-8") as f:
                f.write(time.strftime("%m-%d %H:%M:%S ") + msg + "\n")
        except OSError:
            pass

    class PortalHandler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.0"

        def log_message(self, fmt: str, *args: Any) -> None:
            _log(fmt % args)

        def _send_bytes(self, status: int, content_type: str, data: bytes) -> None:
            self.send_response(status)
            self.send_header("Content-Type", content_type)
            self.send_header("Cache-Control", "no-store")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            if self.command != "HEAD":
                self.wfile.write(data)

        def _route(self) -> str:
            path = urlsplit(self.path).path or "/"
            if clean_prefix and (path == clean_prefix or path.startswith(clean_prefix + "/")):
                rest = path[len(clean_prefix):]
                return rest or "/"
            return path

        def _handle(self) -> None:
            if self.command not in ("GET", "HEAD"):
                payload = json.dumps({"ok": False, "code": "METHOD_NOT_ALLOWED"}).encode("utf-8")
                self._send_bytes(405, "application/json; charset=utf-8", payload)
                return

            rel = self._route()
            if rel == "/health":
                payload = json.dumps({"ok": True, "service": "homehub-portal"}).encode("utf-8")
                self._send_bytes(200, "application/json; charset=utf-8", payload)
                return

            if rel == "/api/system":
                payload = json.dumps(
                    {"ok": True, "services": probe_services()},
                    ensure_ascii=False,
                ).encode("utf-8")
                self._send_bytes(200, "application/json; charset=utf-8", payload)
                return

            if rel in ("/", "/index.html"):
                try:
                    with open(index_path, "rb") as f:
                        data = f.read()
                    # When served via fnOS FPK (:8001), mark fnos gateway mode upfront and point health card to /app/nutrition/
                    data = data.replace(b'data-gateway="zhongshu"', b'data-gateway="fnos"', 1)
                    data = data.replace(
                        b'id="health-app-card" href="/app/health/"',
                        b'id="health-app-card" href="/app/nutrition/"',
                        1,
                    )
                    data = data.replace(
                        b'id="health-app-path">/app/health/<',
                        b'id="health-app-path">/app/nutrition/<',
                        1,
                    )
                except OSError:
                    data = b"<!doctype html><title>HomeHub</title><h1>Portal asset missing</h1>"
                self._send_bytes(200, "text/html; charset=utf-8", data)
                return

            payload = json.dumps({"ok": False, "code": "NOT_FOUND"}).encode("utf-8")
            self._send_bytes(404, "application/json; charset=utf-8", payload)

        do_GET = do_HEAD = _handle

    return PortalHandler


def main(argv: list[str]) -> int:
    if len(argv) >= 2 and argv[1] == "--tcp":
        addr = argv[2] if len(argv) > 2 else "127.0.0.1:8781"
        www_dir = argv[3] if len(argv) > 3 else os.path.dirname(os.path.abspath(__file__))
        host, port_s = addr.rsplit(":", 1)

        class TcpServer(socketserver.ThreadingMixIn, socketserver.TCPServer):
            daemon_threads = True
            allow_reuse_address = True

        srv = TcpServer((host, int(port_s)), make_portal_handler("/app/homehub-portal", www_dir))
        print(f"homehub-portal listening on http://{host}:{port_s}", flush=True)
        srv.serve_forever()
        return 0

    if len(argv) < 5:
        print("Usage: portal_server.py SOCKET PREFIX WWW_DIR LOGFILE", file=sys.stderr)
        return 2

    sock_path, prefix, www_dir, log_file = argv[1:5]
    if os.path.exists(sock_path):
        os.unlink(sock_path)

    class UnixServer(socketserver.ThreadingMixIn, socketserver.UnixStreamServer):
        daemon_threads = True
        request_queue_size = 128

    srv = UnixServer(sock_path, make_portal_handler(prefix, www_dir, log_file))
    os.chmod(sock_path, 0o666)
    srv.serve_forever()
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
