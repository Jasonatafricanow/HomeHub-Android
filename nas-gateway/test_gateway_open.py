import http.client
import json
import os
import socket
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from http.server import BaseHTTPRequestHandler, HTTPServer

import gateway

_TEST_STATE_TMPDIR: tempfile.TemporaryDirectory[str] | None = None
_ORIG_SESSION_STATE_FILE = gateway.SESSION_STATE_FILE


def _reset_test_session_state() -> None:
    with gateway._AUTH_LOCK:
        gateway._VERIFIED_TOKENS.clear()
        gateway._SESSIONS.clear()
        gateway._AUTH_FAILURES.clear()
        gateway._AUTH_LOCKED_UNTIL.clear()
        gateway._SESSION_STATE_CACHE.clear()
        gateway._SESSION_STATE_MTIME_NS = -1
        gateway._SESSION_STATE_PATH_LOADED = ""
        if gateway.SESSION_STATE_FILE and os.path.exists(gateway.SESSION_STATE_FILE):
            try:
                os.unlink(gateway.SESSION_STATE_FILE)
            except OSError:
                pass
    with gateway._RPK_LOCK:
        gateway._RPK_EVENT_RECEIPTS.clear()


def setUpModule() -> None:
    global _TEST_STATE_TMPDIR
    _TEST_STATE_TMPDIR = tempfile.TemporaryDirectory(prefix="hh_gw_test_state_")
    gateway.SESSION_STATE_FILE = os.path.join(_TEST_STATE_TMPDIR.name, "session_state.json")
    _reset_test_session_state()


def tearDownModule() -> None:
    global _TEST_STATE_TMPDIR
    _reset_test_session_state()
    gateway.SESSION_STATE_FILE = _ORIG_SESSION_STATE_FILE
    if _TEST_STATE_TMPDIR is not None:
        _TEST_STATE_TMPDIR.cleanup()
        _TEST_STATE_TMPDIR = None


class TestOpenBridge(unittest.TestCase):
    def test_resolve_health_aliases(self):
        for path in ("/health", "/health/", "/nutrition", "/pantry", "/fridge"):
            resolved = gateway.resolve_open_target(path)
            self.assertIsNotNone(resolved, path)
            title, deep_path, web_path = resolved
            self.assertEqual(deep_path, "health")
            self.assertEqual(web_path, "/app/nutrition/")
            self.assertIn("家庭健康", title)

    def test_resolve_timeline_and_health_subs(self):
        self.assertEqual(gateway.resolve_open_target("/timeline")[1], "health/timeline")
        self.assertEqual(gateway.resolve_open_target("/band")[1], "health/band")
        self.assertEqual(gateway.resolve_open_target("/sleep")[1], "health/sleep")
        self.assertEqual(gateway.resolve_open_target("/health/timeline")[1], "health/timeline")
        self.assertEqual(gateway.resolve_open_target("/health/nutrition")[1], "health/nutrition")
        self.assertIsNone(gateway.resolve_open_target("/health/evil"))

    def test_resolve_other_targets(self):
        self.assertEqual(gateway.resolve_open_target("")[1], "workbench")
        self.assertEqual(gateway.resolve_open_target("/task/task-123")[1], "task/task-123")
        self.assertEqual(gateway.resolve_open_target("/workbench/calendar")[1], "workbench/calendar")
        self.assertEqual(gateway.resolve_open_target("/agent/chat")[1], "agent/chat")
        self.assertEqual(gateway.resolve_open_target("/assistant/diagnostics")[1], "assistant/diagnostics")
        self.assertEqual(gateway.resolve_open_target("/proxy")[1], "proxy")
        self.assertEqual(gateway.resolve_open_target("/arch")[1], "arch")
        self.assertEqual(gateway.resolve_open_target("/atlas")[1], "atlas")
        self.assertEqual(gateway.resolve_open_target("/ow")[1], "ow")
        self.assertEqual(gateway.resolve_open_target("/ow")[2], "/ow/agent/")
        self.assertEqual(gateway.resolve_open_target("/fluxdown")[1], "fluxdown")
        self.assertEqual(gateway.resolve_open_target("/downloads")[1], "fluxdown")
        self.assertEqual(gateway.resolve_open_target("/download")[1], "fluxdown")
        self.assertEqual(gateway.resolve_open_target("/fluxdown")[2], "/app/fluxdown/")
        self.assertEqual(gateway.resolve_open_target("/desktop")[1], "desktop")
        self.assertEqual(
            gateway.resolve_open_target("/desktop")[2],
            "/app/desktop/vnc.html?path=app/desktop/websockify&autoconnect=1&resize=scale",
        )
        self.assertEqual(gateway.resolve_open_target("/admin")[1], "admin")
        self.assertEqual(gateway.resolve_open_target("/admin")[2], "https://admin.example.com/")

    def test_rejects_unknown_or_unsafe_targets(self):
        self.assertIsNone(gateway.resolve_open_target("/unknown"))
        self.assertIsNone(gateway.resolve_open_target("/task/../../etc/passwd"))
        self.assertIsNone(gateway.resolve_open_target("/task/<script>"))
        self.assertIsNone(gateway.resolve_open_target("/agent/evil"))

    def test_render_html_contains_intent_scheme_and_fallbacks(self):
        raw = gateway.render_open_bridge_html("家庭健康 · 冰箱与饮食", "health", "/app/nutrition/").decode("utf-8")
        self.assertIn("intent://health#Intent;scheme=zhongshu;package=com.jason.homehub;end", raw)
        self.assertIn("zhongshu://health", raw)
        self.assertIn("https://198.51.100.10:8001/app/nutrition/", raw)
        self.assertIn("https://192.0.2.10:8001/app/nutrition/", raw)
        self.assertIn("desktop-mode", raw)
        self.assertIn("#141311", raw)

        # OW/desktop/fluxdown/atlas are Zhongshu (:8780) exclusive and must NEVER emit :8001 links
        for slug, web_path in (
            ("ow", "/ow/agent/"),
            ("desktop", "/app/desktop/vnc.html?path=app/desktop/websockify&autoconnect=1&resize=scale"),
            ("fluxdown", "/app/fluxdown/"),
            ("atlas", "/app/atlas-me/"),
        ):
            bridge_html = gateway.render_open_bridge_html(slug, slug, web_path).decode("utf-8")
            self.assertIn(":8780", bridge_html, slug)
            self.assertNotIn(":8001", bridge_html, slug)
            self.assertIn("中枢网页打开", bridge_html, slug)

        # fnOS-mounted targets (workbench/piweb/nutrition/proxypanel) keep :8001 buttons
        wb_raw = gateway.render_open_bridge_html("工作台", "workbench", "/app/workbench/").decode("utf-8")
        self.assertIn(":8001/app/workbench/", wb_raw)

        admin_raw = gateway.render_open_bridge_html("外部管理面板", "admin", "https://admin.example.com/").decode("utf-8")
        self.assertIn("https://admin.example.com/", admin_raw)
        self.assertNotIn("8001https://", admin_raw)
        empty_raw = gateway.render_open_bridge_html("未知", "other", "").decode("utf-8")
        self.assertIn("暂无独立网页直达入口", empty_raw)
        self.assertIn("前往 HomeHub 统一门户", empty_raw)


class TestMibandGatewayProxy(unittest.TestCase):
    def setUp(self):
        self.captured: list[dict] = []
        captured = self.captured

        class MockMibandHandler(BaseHTTPRequestHandler):
            def log_message(self, fmt, *args):
                pass

            def _handle(self):
                length = int(self.headers.get("Content-Length") or 0)
                body = self.rfile.read(length).decode("utf-8") if length > 0 else ""
                captured.append({
                    "method": self.command,
                    "path": self.path,
                    "auth": self.headers.get("Authorization"),
                    "prefix": self.headers.get("X-Forwarded-Prefix"),
                    "body": body,
                })
                payload = json.dumps({"ok": True, "echoPath": self.path, "method": self.command}).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)

            do_GET = do_POST = _handle

        class MockWorkbenchHandler(BaseHTTPRequestHandler):
            def log_message(self, fmt, *args):
                pass

            def do_GET(self):
                auth = self.headers.get("Authorization") or ""
                ok = auth == "Bearer test-owner-token-1234"
                self.send_response(200 if ok else 401)
                self.send_header("Content-Length", "2")
                self.end_headers()
                self.wfile.write(b"{}")

        self.miband_srv = HTTPServer(("127.0.0.1", 0), MockMibandHandler)
        self.wb_srv = HTTPServer(("127.0.0.1", 0), MockWorkbenchHandler)
        self.gw_srv = gateway.ThreadedHubServer(("127.0.0.1", 0), gateway.HubHandler)

        self._orig_wb = gateway.WORKBENCH_TARGET
        self._orig_apps = list(gateway.APPS)
        gateway.WORKBENCH_TARGET = f"127.0.0.1:{self.wb_srv.server_port}"
        gateway.APPS = [
            gateway.AppRoute("/_miband", f"127.0.0.1:{self.miband_srv.server_port}", strip=True, rewrite=False, auth_kind="miband")
            if a.prefix == "/_miband" else a
            for a in self._orig_apps
        ]
        with gateway._AUTH_LOCK:
            gateway._VERIFIED_TOKENS.clear()

        for srv in (self.miband_srv, self.wb_srv, self.gw_srv):
            threading.Thread(target=srv.serve_forever, daemon=True).start()

    def tearDown(self):
        gateway.WORKBENCH_TARGET = self._orig_wb
        gateway.APPS = self._orig_apps
        with gateway._AUTH_LOCK:
            gateway._VERIFIED_TOKENS.clear()
        for srv in (self.gw_srv, self.miband_srv, self.wb_srv):
            srv.shutdown()
            srv.server_close()

    def _req(self, method: str, path: str, *, token: str | None = None, body: dict | None = None):
        conn = http.client.HTTPConnection("127.0.0.1", self.gw_srv.server_address[1], timeout=5)
        try:
            headers = {}
            if token:
                headers["Authorization"] = f"Bearer {token}"
            raw = None
            if body is not None:
                raw = json.dumps(body).encode("utf-8")
                headers["Content-Type"] = "application/json"
            conn.request(method, path, body=raw, headers=headers)
            res = conn.getresponse()
            data = json.loads(res.read().decode("utf-8"))
            return res.status, data
        finally:
            conn.close()

    def test_miband_requires_owner_token(self):
        status, data = self._req("GET", "/_miband/api/mobile/health/export?limit=5")
        self.assertEqual(status, 401)
        self.assertFalse(data["ok"])
        self.assertEqual(len(self.captured), 0)

    def test_miband_get_and_post_proxy_strips_owner_auth(self):
        st, info = self._req("GET", "/_hub/info", token="test-owner-token-1234")
        self.assertEqual(st, 200)
        self.assertIn("/_miband", info["apps"])

        st, data = self._req(
            "GET",
            "/_miband/api/mobile/health/export?since_ms=100&limit=5",
            token="test-owner-token-1234",
        )
        self.assertEqual(st, 200)
        self.assertEqual(data["echoPath"], "/api/mobile/health/export?since_ms=100&limit=5")
        self.assertIsNone(self.captured[-1]["auth"])
        self.assertEqual(self.captured[-1]["prefix"], "/_miband")

        st, data = self._req(
            "POST",
            "/_miband/api/mobile/timeline/events",
            token="test-owner-token-1234",
            body={"kind": "place_note", "place": "早饭"},
        )
        self.assertEqual(st, 200)
        self.assertEqual(data["echoPath"], "/api/mobile/timeline/events")
        self.assertEqual(json.loads(self.captured[-1]["body"])["place"], "早饭")


class TestFluxdownGatewayProxy(unittest.TestCase):
    def setUp(self):
        self.captured: list[dict] = []
        captured = self.captured
        fd, self.env_path = tempfile.mkstemp(prefix="fd_env_", suffix=".env")
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            f.write("FLUXDOWN_TOKEN=secret-fd-token-xyz\n")

        class MockFluxdownHandler(BaseHTTPRequestHandler):
            def log_message(self, fmt, *args):
                pass

            def _handle(self):
                length = int(self.headers.get("Content-Length") or 0)
                body = self.rfile.read(length).decode("utf-8") if length > 0 else ""
                captured.append({
                    "method": self.command,
                    "path": self.path,
                    "auth": self.headers.get("Authorization"),
                    "ws_proto": self.headers.get("Sec-WebSocket-Protocol"),
                    "body": body,
                })
                if self.path == "/":
                    payload = b'<!doctype html><html><head><meta charset="UTF-8" /><script src="/assets/app.js"></script></head><body></body></html>'
                    ctype = "text/html; charset=utf-8"
                elif self.path == "/assets/app.js":
                    payload = b'fetch(`/api/v1/info`);const u=`ws://${location.host}/rpc`;Ir({defaultPreload:`intent`});'
                    ctype = "text/javascript; charset=utf-8"
                else:
                    payload = json.dumps({"ok": True, "path": self.path}).encode("utf-8")
                    ctype = "application/json; charset=utf-8"
                self.send_response(200)
                self.send_header("Content-Type", ctype)
                self.send_header("Content-Length", str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)

            do_GET = do_POST = _handle

        class MockWorkbenchHandler(BaseHTTPRequestHandler):
            def log_message(self, fmt, *args):
                pass

            def do_GET(self):
                ok = (self.headers.get("Authorization") or "") == "Bearer test-owner-token-1234"
                self.send_response(200 if ok else 401)
                self.send_header("Content-Length", "2")
                self.end_headers()
                self.wfile.write(b"{}")

        self.fd_srv = HTTPServer(("127.0.0.1", 0), MockFluxdownHandler)
        self.wb_srv = HTTPServer(("127.0.0.1", 0), MockWorkbenchHandler)
        self.gw_srv = gateway.ThreadedHubServer(("127.0.0.1", 0), gateway.HubHandler)

        self._orig_wb = gateway.WORKBENCH_TARGET
        self._orig_env = gateway.FLUXDOWN_ENV_FILE
        self._orig_apps = list(gateway.APPS)
        gateway.WORKBENCH_TARGET = f"127.0.0.1:{self.wb_srv.server_port}"
        gateway.FLUXDOWN_ENV_FILE = self.env_path
        gateway.APPS = [
            gateway.AppRoute(
                a.prefix,
                f"127.0.0.1:{self.fd_srv.server_port}",
                strip=a.strip,
                rewrite=a.rewrite,
                backend_host=a.backend_host,
                rewrite_paths=("rpc", "jsonrpc", "mcp", "ping", "ws", "events", "link"),
                replace_rules=a.replace_rules,
                auth_kind=a.auth_kind,
            )
            if a.prefix == "/app/fluxdown" else a
            for a in self._orig_apps
        ]
        with gateway._AUTH_LOCK:
            gateway._VERIFIED_TOKENS.clear()

        for srv in (self.fd_srv, self.wb_srv, self.gw_srv):
            threading.Thread(target=srv.serve_forever, daemon=True).start()

    def tearDown(self):
        gateway.WORKBENCH_TARGET = self._orig_wb
        gateway.FLUXDOWN_ENV_FILE = self._orig_env
        gateway.APPS = self._orig_apps
        with gateway._AUTH_LOCK:
            gateway._VERIFIED_TOKENS.clear()
        for srv in (self.gw_srv, self.fd_srv, self.wb_srv):
            srv.shutdown()
            srv.server_close()
        if os.path.exists(self.env_path):
            os.unlink(self.env_path)

    def _raw_req(self, method: str, path: str, headers: dict[str, str] | None = None):
        conn = http.client.HTTPConnection("127.0.0.1", self.gw_srv.server_address[1], timeout=5)
        try:
            conn.request(method, path, headers=headers or {})
            res = conn.getresponse()
            return res.status, dict(res.getheaders()), res.read().decode("utf-8")
        finally:
            conn.close()

    def test_fluxdown_requires_auth_and_rewrites_html_and_js(self):
        st, _, _ = self._raw_req("GET", "/app/fluxdown/")
        self.assertEqual(st, 401)
        self.assertEqual(len(self.captured), 0)

        st, hdrs, body = self._raw_req("GET", "/app/fluxdown/", {"Authorization": "Bearer test-owner-token-1234"})
        self.assertEqual(st, 200)
        self.assertEqual(self.captured[-1]["auth"], "Bearer secret-fd-token-xyz")
        self.assertNotIn("secret-fd-token-xyz", body)
        self.assertIn("sessionStorage.setItem('fluxdown.web.token','gateway')", body)
        self.assertIn('/app/fluxdown/assets/app.js', body)

        st, _, js = self._raw_req("GET", "/app/fluxdown/assets/app.js", {"Authorization": "Bearer test-owner-token-1234"})
        self.assertEqual(st, 200)
        self.assertIn("fetch(`/app/fluxdown/api/v1/info`)", js)
        self.assertIn("ws://${location.host}/app/fluxdown/rpc", js)
        self.assertIn("defaultPreload:`intent`,basepath:`/app/fluxdown`", js)
        self.assertNotIn("sessionStorage.setItem", js)

    def test_fluxdown_strips_dummy_ws_subprotocol_token(self):
        st, _, _ = self._raw_req(
            "GET",
            "/app/fluxdown/rpc",
            {
                "Authorization": "Bearer test-owner-token-1234",
                "Sec-WebSocket-Protocol": "fluxdown.rpc.v1, fluxdown.token.Z2F0ZXdheQ",
            },
        )
        self.assertEqual(st, 200)
        self.assertEqual(self.captured[-1]["auth"], "Bearer secret-fd-token-xyz")
        self.assertEqual(self.captured[-1]["ws_proto"], "fluxdown.rpc.v1")


class TestOwGatewayProxy(unittest.TestCase):
    def setUp(self):
        self.captured: list[dict] = []
        captured = self.captured
        fd, self.env_path = tempfile.mkstemp(prefix="mr_env_", suffix=".env")
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            f.write("MR_HTTP_TOKEN=secret-mr-token-abc\n")

        class MockOwHandler(BaseHTTPRequestHandler):
            def log_message(self, fmt, *args):
                pass

            def _handle(self):
                captured.append({
                    "method": self.command,
                    "path": self.path,
                    "auth": self.headers.get("Authorization"),
                })
                if self.path == "/ow/agent/":
                    payload = b'<!doctype html><html><head><title>MR \xe8\xa7\x82\xe5\xaf\x9f\xe7\xaa\x97</title><link href="/ow/agent/static/style.css"></head></html>'
                    ctype = "text/html; charset=utf-8"
                else:
                    payload = json.dumps({"ok": True, "path": self.path}).encode("utf-8")
                    ctype = "application/json; charset=utf-8"
                self.send_response(200)
                self.send_header("Content-Type", ctype)
                self.send_header("Content-Length", str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)

            do_GET = do_POST = _handle

        class MockWorkbenchHandler(BaseHTTPRequestHandler):
            def log_message(self, fmt, *args):
                pass

            def do_GET(self):
                ok = (self.headers.get("Authorization") or "") == "Bearer test-owner-token-1234"
                self.send_response(200 if ok else 401)
                self.send_header("Content-Length", "2")
                self.end_headers()
                self.wfile.write(b"{}")

        self.ow_srv = HTTPServer(("127.0.0.1", 0), MockOwHandler)
        self.wb_srv = HTTPServer(("127.0.0.1", 0), MockWorkbenchHandler)
        self.gw_srv = gateway.ThreadedHubServer(("127.0.0.1", 0), gateway.HubHandler)

        self._orig_wb = gateway.WORKBENCH_TARGET
        self._orig_env = gateway.MIND_RUNTIME_ENV_FILE
        self._orig_apps = list(gateway.APPS)
        gateway.WORKBENCH_TARGET = f"127.0.0.1:{self.wb_srv.server_port}"
        gateway.MIND_RUNTIME_ENV_FILE = self.env_path
        gateway.APPS = [
            gateway.AppRoute(
                a.prefix,
                f"127.0.0.1:{self.ow_srv.server_port}",
                strip=a.strip,
                rewrite=a.rewrite,
                backend_host=a.backend_host,
                auth_kind=a.auth_kind,
            )
            if a.prefix == "/ow" else a
            for a in self._orig_apps
        ]
        with gateway._AUTH_LOCK:
            gateway._VERIFIED_TOKENS.clear()

        for srv in (self.ow_srv, self.wb_srv, self.gw_srv):
            threading.Thread(target=srv.serve_forever, daemon=True).start()

    def tearDown(self):
        gateway.WORKBENCH_TARGET = self._orig_wb
        gateway.MIND_RUNTIME_ENV_FILE = self._orig_env
        gateway.APPS = self._orig_apps
        with gateway._AUTH_LOCK:
            gateway._VERIFIED_TOKENS.clear()
        for srv in (self.gw_srv, self.ow_srv, self.wb_srv):
            srv.shutdown()
            srv.server_close()
        if os.path.exists(self.env_path):
            os.unlink(self.env_path)

    def _raw_req(self, method: str, path: str, headers: dict[str, str] | None = None):
        conn = http.client.HTTPConnection("127.0.0.1", self.gw_srv.server_address[1], timeout=5)
        try:
            conn.request(method, path, headers=headers or {})
            res = conn.getresponse()
            return res.status, dict(res.getheaders()), res.read().decode("utf-8")
        finally:
            conn.close()

    def test_ow_requires_auth_injects_mr_token_and_preserves_path(self):
        st, _, _ = self._raw_req("GET", "/ow/agent/")
        self.assertEqual(st, 401)
        self.assertEqual(len(self.captured), 0)

        hdr = {"Authorization": "Bearer test-owner-token-1234"}
        st, _, body = self._raw_req("GET", "/ow/agent/", hdr)
        self.assertEqual(st, 200)
        self.assertEqual(self.captured[-1]["path"], "/ow/agent/")
        self.assertEqual(self.captured[-1]["auth"], "Bearer secret-mr-token-abc")
        self.assertNotIn("secret-mr-token-abc", body)
        self.assertIn('/ow/agent/static/style.css', body)

        st, hdrs, _ = self._raw_req("GET", "/app/ow/", hdr)
        self.assertEqual(st, 302)
        self.assertEqual(hdrs.get("Location"), "/ow/agent/")

        st, hdrs, _ = self._raw_req("GET", "/app/ow/agent/moments?limit=5", hdr)
        self.assertEqual(st, 302)
        self.assertEqual(hdrs.get("Location"), "/ow/agent/moments?limit=5")

    def test_ow_blocks_writes_and_traversal(self):
        hdr = {"Authorization": "Bearer test-owner-token-1234"}
        st, _, _ = self._raw_req("POST", "/ow/agent/api/overview", hdr)
        self.assertEqual(st, 405)
        st, _, _ = self._raw_req("GET", "/ow/../v1/admin", hdr)
        self.assertEqual(st, 403)
        st, _, _ = self._raw_req("GET", "/ow/%2e%2e/v1/admin", hdr)
        self.assertEqual(st, 403)
        self.assertEqual(len(self.captured), 0)


class TestUnifiedHealthGatewayAndFnosShim(unittest.TestCase):
    def setUp(self):
        import fnos_health_shim
        self.shim_mod = fnos_health_shim
        self.secret = "h" * 64
        fd, self.secret_path = tempfile.mkstemp(prefix="health_sec_", suffix=".secret")
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            f.write(self.secret + "\n")

        self.miband_hits: list[dict] = []
        self.nutrition_hits: list[dict] = []
        miband_hits = self.miband_hits
        nutrition_hits = self.nutrition_hits

        def _make_echo_handler(bucket: list[dict], html_body: bytes | None = None):
            class EchoHandler(BaseHTTPRequestHandler):
                def log_message(self, fmt, *args):
                    pass

                def _handle(self):
                    bucket.append({
                        "method": self.command,
                        "path": self.path,
                        "headers": {k.lower(): v for k, v in self.headers.items()},
                    })
                    if html_body is not None and self.path == "/":
                        payload = html_body
                        ctype = "text/html; charset=utf-8"
                    else:
                        payload = json.dumps({"ok": True, "path": self.path}).encode("utf-8")
                        ctype = "application/json; charset=utf-8"
                    self.send_response(200)
                    self.send_header("Content-Type", ctype)
                    self.send_header("Content-Length", str(len(payload)))
                    self.end_headers()
                    self.wfile.write(payload)

                do_GET = do_POST = _handle
            return EchoHandler

        class MockWorkbenchHandler(BaseHTTPRequestHandler):
            def log_message(self, fmt, *args):
                pass

            def do_GET(self):
                ok = (self.headers.get("Authorization") or "") == "Bearer test-owner-token-1234"
                self.send_response(200 if ok else 401)
                self.send_header("Content-Length", "2")
                self.end_headers()
                self.wfile.write(b"{}")

        sample_html = b'<script>fetch("/api/me");fetch("/nutrition/api/snapshot");</script>'
        self.mb_srv = HTTPServer(("127.0.0.1", 0), _make_echo_handler(miband_hits, sample_html))
        self.nut_srv = HTTPServer(("127.0.0.1", 0), _make_echo_handler(nutrition_hits))
        self.wb_srv = HTTPServer(("127.0.0.1", 0), MockWorkbenchHandler)
        self.gw_srv = gateway.ThreadedHubServer(("127.0.0.1", 0), gateway.HubHandler)

        shim_handler = fnos_health_shim.make_shim_handler(
            prefix="/app/health",
            target=f"127.0.0.1:{self.mb_srv.server_port}",
            strip=True,
            rewrite=True,
            rewrite_paths=("tracks", "family", "football", "console", "api", "nutrition"),
            routes=(("/nutrition", f"127.0.0.1:{self.nut_srv.server_port}"),),
            health_auth_secret_file=self.secret_path,
        )
        self.shim_srv = HTTPServer(("127.0.0.1", 0), shim_handler)

        self._orig_wb = gateway.WORKBENCH_TARGET
        self._orig_sec = gateway.HEALTH_AUTH_SECRET_FILE
        self._orig_apps = list(gateway.APPS)
        gateway.WORKBENCH_TARGET = f"127.0.0.1:{self.wb_srv.server_port}"
        gateway.HEALTH_AUTH_SECRET_FILE = self.secret_path
        gateway.APPS = [
            gateway.AppRoute(
                "/app/health",
                f"127.0.0.1:{self.mb_srv.server_port}",
                strip=True,
                rewrite=True,
                rewrite_paths=("tracks", "family", "football", "console", "api", "nutrition"),
                sub_routes=(("/nutrition", f"127.0.0.1:{self.nut_srv.server_port}"),),
                auth_kind="health",
            )
            if a.prefix == "/app/health" else a
            for a in self._orig_apps
        ]
        with gateway._AUTH_LOCK:
            gateway._VERIFIED_TOKENS.clear()

        for srv in (self.mb_srv, self.nut_srv, self.wb_srv, self.gw_srv, self.shim_srv):
            threading.Thread(target=srv.serve_forever, daemon=True).start()

    def tearDown(self):
        gateway.WORKBENCH_TARGET = self._orig_wb
        gateway.HEALTH_AUTH_SECRET_FILE = self._orig_sec
        gateway.APPS = self._orig_apps
        with gateway._AUTH_LOCK:
            gateway._VERIFIED_TOKENS.clear()
        for srv in (self.gw_srv, self.shim_srv, self.mb_srv, self.nut_srv, self.wb_srv):
            srv.shutdown()
            srv.server_close()
        if os.path.exists(self.secret_path):
            os.unlink(self.secret_path)

    def _raw(self, port: int, path: str, headers: dict[str, str] | None = None):
        conn = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
        try:
            conn.request("GET", path, headers=headers or {})
            res = conn.getresponse()
            return res.status, dict(res.getheaders()), res.read().decode("utf-8")
        finally:
            conn.close()

    def test_homehub_health_route_rewrites_and_signs_both_backends(self):
        hdrs = {
            "Authorization": "Bearer test-owner-token-1234",
            # Attempted header spoofing from client must be stripped!
            "X-Trim-UserId": "1001",
            "X-Health-Auth-Member": "member_b",
            "X-Health-Auth-Sig": "0" * 64,
        }
        st, _, html_body = self._raw(self.gw_srv.server_address[1], "/app/health/", hdrs)
        self.assertEqual(st, 200)
        self.assertIn('fetch("/app/health/api/me")', html_body)
        self.assertIn('fetch("/app/health/nutrition/api/snapshot")', html_body)
        mb_hdrs = self.miband_hits[-1]["headers"]
        self.assertEqual(mb_hdrs["x-health-auth-source"], "homehub")
        self.assertEqual(mb_hdrs["x-health-auth-member"], "owner")
        self.assertNotIn("x-trim-userid", mb_hdrs)

        st2, _, _ = self._raw(self.gw_srv.server_address[1], "/app/health/nutrition/api/snapshot", hdrs)
        self.assertEqual(st2, 200)
        self.assertEqual(self.nutrition_hits[-1]["path"], "/api/snapshot")
        nut_hdrs = self.nutrition_hits[-1]["headers"]
        self.assertEqual(nut_hdrs["x-health-auth-source"], "homehub")
        self.assertEqual(nut_hdrs["x-health-auth-member"], "owner")

    def test_fnos_shim_signs_member_identity_and_fails_closed_without_trim_uid(self):
        # Missing X-Trim-UserId -> fail closed with 401
        st0, _, _ = self._raw(self.shim_srv.server_address[1], "/app/health/api/me", {"X-Health-Auth-Member": "owner"})
        self.assertEqual(st0, 401)

        member_hdrs = {
            "X-Trim-UserId": "1001",
            "X-Trim-Username": "MemberA",
            "X-Trim-IsAdmin": "false",
            # Attempted spoof must be stripped
            "X-Health-Auth-Member": "owner",
        }
        st1, _, _ = self._raw(self.shim_srv.server_address[1], "/app/health/api/me", member_hdrs)
        self.assertEqual(st1, 200)
        mb_h = self.miband_hits[-1]["headers"]
        self.assertEqual(mb_h["x-health-auth-source"], "fnos")
        self.assertEqual(mb_h["x-health-auth-uid"], "1001")
        self.assertEqual(mb_h["x-health-auth-username"], "MemberA")
        self.assertEqual(mb_h["x-health-auth-isadmin"], "0")
        self.assertEqual(mb_h["x-health-auth-member"], "")
        self.assertNotIn("x-trim-userid", mb_h)

        # Sub-route to nutrition also receives valid signed member headers
        st2, _, _ = self._raw(self.shim_srv.server_address[1], "/app/health/nutrition/api/snapshot", member_hdrs)
        self.assertEqual(st2, 200)
        self.assertEqual(self.nutrition_hits[-1]["path"], "/api/snapshot")
        self.assertEqual(self.nutrition_hits[-1]["headers"]["x-health-auth-uid"], "1001")


class TestDesktopGatewayProxy(unittest.TestCase):
    def setUp(self):
        import socket as _socket

        self.http_hits: list[dict] = []
        self.ws_requests: list[str] = []
        http_hits = self.http_hits
        ws_requests = self.ws_requests

        # Raw TCP server supporting both HTTP (/vnc.html) and WebSocket upgrade (/websockify)
        self.sock = _socket.socket(_socket.AF_INET, _socket.SOCK_STREAM)
        self.sock.setsockopt(_socket.SOL_SOCKET, _socket.SO_REUSEADDR, 1)
        self.sock.bind(("127.0.0.1", 0))
        self.sock.listen(16)
        self.desktop_port = self.sock.getsockname()[1]
        self._stop = threading.Event()

        def serve_desktop():
            self.sock.settimeout(0.2)
            while not self._stop.is_set():
                try:
                    conn, _ = self.sock.accept()
                except OSError:
                    continue
                threading.Thread(target=handle_conn, args=(conn,), daemon=True).start()

        def handle_conn(conn):
            try:
                conn.settimeout(3.0)
                buf = b""
                while b"\r\n\r\n" not in buf:
                    chunk = conn.recv(4096)
                    if not chunk:
                        return
                    buf += chunk
                head, rest = buf.split(b"\r\n\r\n", 1)
                lines = head.decode("latin-1").split("\r\n")
                req_line = lines[0]
                method, path, _ = req_line.split(" ", 2)
                hdrs = {}
                for line in lines[1:]:
                    if ":" in line:
                        k, v = line.split(":", 1)
                        hdrs[k.strip().lower()] = v.strip()
                if hdrs.get("upgrade", "").lower() == "websocket":
                    ws_requests.append(req_line + "\n" + "\n".join(f"{k}:{v}" for k, v in sorted(hdrs.items())))
                    conn.sendall(
                        b"HTTP/1.1 101 Switching Protocols\r\n"
                        b"Upgrade: websocket\r\n"
                        b"Connection: Upgrade\r\n"
                        b"Sec-WebSocket-Protocol: binary\r\n\r\n"
                    )
                    echo = rest or conn.recv(1024)
                    if echo:
                        conn.sendall(b"RFB:" + echo)
                else:
                    http_hits.append({"method": method, "path": path, "headers": hdrs})
                    body = b"<!doctype html><title>noVNC</title>"
                    conn.sendall(
                        b"HTTP/1.1 200 OK\r\n"
                        b"Content-Type: text/html; charset=utf-8\r\n"
                        + f"Content-Length: {len(body)}\r\n\r\n".encode("ascii")
                        + body
                    )
            except OSError:
                pass
            finally:
                try:
                    conn.close()
                except OSError:
                    pass

        class MockWorkbenchHandler(BaseHTTPRequestHandler):
            def log_message(self, fmt, *args):
                pass

            def do_GET(self):
                ok = (self.headers.get("Authorization") or "") == "Bearer test-owner-token-1234"
                self.send_response(200 if ok else 401)
                self.send_header("Content-Length", "2")
                self.end_headers()
                self.wfile.write(b"{}")

        self.wb_srv = HTTPServer(("127.0.0.1", 0), MockWorkbenchHandler)
        self.gw_srv = gateway.ThreadedHubServer(("127.0.0.1", 0), gateway.HubHandler)

        self._orig_wb = gateway.WORKBENCH_TARGET
        self._orig_desk = gateway.DESKTOP_TARGET
        self._orig_apps = list(gateway.APPS)
        gateway.WORKBENCH_TARGET = f"127.0.0.1:{self.wb_srv.server_port}"
        gateway.DESKTOP_TARGET = f"127.0.0.1:{self.desktop_port}"
        gateway.APPS = [
            gateway.AppRoute(
                "/app/desktop",
                f"127.0.0.1:{self.desktop_port}",
                strip=True,
                rewrite=False,
                backend_host=True,
                auth_kind="none",
            )
            if a.prefix == "/app/desktop" else a
            for a in self._orig_apps
        ]
        with gateway._AUTH_LOCK:
            gateway._VERIFIED_TOKENS.clear()

        threading.Thread(target=serve_desktop, daemon=True).start()
        for srv in (self.wb_srv, self.gw_srv):
            threading.Thread(target=srv.serve_forever, daemon=True).start()

    def tearDown(self):
        self._stop.set()
        try:
            self.sock.close()
        except OSError:
            pass
        gateway.WORKBENCH_TARGET = self._orig_wb
        gateway.DESKTOP_TARGET = self._orig_desk
        gateway.APPS = self._orig_apps
        with gateway._AUTH_LOCK:
            gateway._VERIFIED_TOKENS.clear()
        for srv in (self.gw_srv, self.wb_srv):
            srv.shutdown()
            srv.server_close()

    def test_desktop_http_redirect_proxy_and_system_probe(self):
        gw_port = self.gw_srv.server_address[1]
        hdr = {"Authorization": "Bearer test-owner-token-1234"}

        # Unauthenticated rejected
        conn = http.client.HTTPConnection("127.0.0.1", gw_port, timeout=5)
        conn.request("GET", "/app/desktop/vnc.html")
        self.assertEqual(conn.getresponse().status, 401)
        conn.close()

        # Bare prefix redirects to trailing slash
        conn = http.client.HTTPConnection("127.0.0.1", gw_port, timeout=5)
        conn.request("GET", "/app/desktop", headers=hdr)
        res = conn.getresponse()
        res.read()
        self.assertEqual(res.status, 302)
        self.assertEqual(res.getheader("Location"), "/app/desktop/")
        conn.close()

        # Proxied noVNC request strips /app/desktop, rewrites Host to backend, strips owner Authorization
        conn = http.client.HTTPConnection("127.0.0.1", gw_port, timeout=5)
        conn.request(
            "GET",
            "/app/desktop/vnc.html?path=app/desktop/websockify&autoconnect=1&resize=scale",
            headers={**hdr, "Origin": f"http://127.0.0.1:{gw_port}"},
        )
        res = conn.getresponse()
        body = res.read().decode("utf-8")
        self.assertEqual(res.status, 200)
        self.assertIn("noVNC", body)
        conn.close()
        self.assertEqual(
            self.http_hits[-1]["path"],
            "/vnc.html?path=app/desktop/websockify&autoconnect=1&resize=scale",
        )
        self.assertEqual(self.http_hits[-1]["headers"]["host"], f"127.0.0.1:{self.desktop_port}")
        self.assertEqual(self.http_hits[-1]["headers"]["origin"], f"http://127.0.0.1:{self.desktop_port}")
        self.assertNotIn("authorization", self.http_hits[-1]["headers"])

        # /_hub/system probes desktop service
        conn = http.client.HTTPConnection("127.0.0.1", gw_port, timeout=5)
        conn.request("GET", "/_hub/system", headers=hdr)
        res = conn.getresponse()
        sys_data = json.loads(res.read().decode("utf-8"))
        conn.close()
        desk = next((s for s in sys_data["services"] if s["id"] == "desktop"), None)
        self.assertIsNotNone(desk)
        self.assertTrue(desk["online"])
        self.assertEqual(desk["port"], self.desktop_port)

    def test_desktop_websockify_tunnel(self):
        import socket as _socket

        gw_port = self.gw_srv.server_address[1]
        s = _socket.create_connection(("127.0.0.1", gw_port), timeout=5)
        try:
            req = (
                "GET /app/desktop/websockify HTTP/1.1\r\n"
                f"Host: 127.0.0.1:{gw_port}\r\n"
                "Authorization: Bearer test-owner-token-1234\r\n"
                "Upgrade: websocket\r\n"
                "Connection: Upgrade\r\n"
                "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n"
                "Sec-WebSocket-Version: 13\r\n"
                "Sec-WebSocket-Protocol: binary\r\n\r\n"
            ).encode("latin-1")
            s.sendall(req)
            resp = s.recv(4096)
            self.assertIn(b"101 Switching Protocols", resp)
            self.assertIn(b"Sec-WebSocket-Protocol: binary", resp)
            s.sendall(b"PING_VNC")
            echo = s.recv(4096)
            self.assertEqual(echo, b"RFB:PING_VNC")
        finally:
            s.close()
        self.assertTrue(any("GET /websockify HTTP/1.1" in r for r in self.ws_requests))
        self.assertTrue(any("sec-websocket-protocol:binary" in r for r in self.ws_requests))


class TestGatewaySecurity(unittest.TestCase):
    def setUp(self):
        self.captured: list[dict] = []
        self.ws_hits: list[bytes] = []
        captured = self.captured
        ws_hits = self.ws_hits

        class MockProxyPanelHandler(BaseHTTPRequestHandler):
            def log_message(self, fmt, *args):
                pass

            def _handle(self):
                captured.append({
                    "method": self.command,
                    "path": self.path,
                    "host": self.headers.get("Host"),
                    "origin": self.headers.get("Origin"),
                    "xff": self.headers.get("X-Forwarded-For"),
                    "xfp": self.headers.get("X-Forwarded-Proto"),
                    "xfh": self.headers.get("X-Forwarded-Host"),
                    "xfpref": self.headers.get("X-Forwarded-Prefix"),
                    "zhongshu_gw": self.headers.get("X-Zhongshu-Gateway"),
                })
                if self.path == "/app.js":
                    payload = b"const ctl = 'http://192.0.2.10:9090';"
                    ctype = "text/javascript; charset=utf-8"
                else:
                    payload = b'{"ok":true}'
                    ctype = "application/json; charset=utf-8"
                self.send_response(200)
                self.send_header("Content-Type", ctype)
                self.send_header("Content-Length", str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)

            do_GET = do_POST = _handle

        class MockWorkbenchHandler(BaseHTTPRequestHandler):
            def log_message(self, fmt, *args):
                pass

            def do_GET(self):
                ok = (self.headers.get("Authorization") or "") == "Bearer test-owner-token-1234"
                self.send_response(200 if ok else 401)
                self.send_header("Content-Length", "2")
                self.end_headers()
                self.wfile.write(b"{}")

        self.ws_sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self.ws_sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.ws_sock.bind(("127.0.0.1", 0))
        self.ws_sock.listen(8)
        self.ws_port = self.ws_sock.getsockname()[1]
        self._ws_stop = threading.Event()

        def _ws_loop():
            self.ws_sock.settimeout(0.2)
            while not self._ws_stop.is_set():
                try:
                    conn, _ = self.ws_sock.accept()
                except socket.timeout:
                    continue
                except OSError:
                    break
                with conn:
                    conn.settimeout(2)
                    try:
                        req = conn.recv(8192)
                        ws_hits.append(req)
                        conn.sendall(
                            b"HTTP/1.1 101 Switching Protocols\r\n"
                            b"Upgrade: websocket\r\n"
                            b"Connection: Upgrade\r\n\r\n"
                        )
                    except OSError:
                        pass

        self.ws_thread = threading.Thread(target=_ws_loop, daemon=True)
        self.ws_thread.start()

        self.pp_srv = HTTPServer(("127.0.0.1", 0), MockProxyPanelHandler)
        self.wb_srv = HTTPServer(("127.0.0.1", 0), MockWorkbenchHandler)
        self.gw_srv = gateway.ThreadedHubServer(("127.0.0.1", 0), gateway.HubHandler)
        self.gw_port = self.gw_srv.server_address[1]

        self._orig_wb = gateway.WORKBENCH_TARGET
        self._orig_apps = list(gateway.APPS)
        self._orig_max_fail = gateway.AUTH_MAX_FAILURES
        self._orig_lockout = gateway.AUTH_LOCKOUT_S

        gateway.WORKBENCH_TARGET = f"127.0.0.1:{self.wb_srv.server_port}"
        gateway.AUTH_MAX_FAILURES = 3
        gateway.AUTH_LOCKOUT_S = 30
        gateway.APPS = [
            gateway.AppRoute(
                a.prefix,
                f"127.0.0.1:{self.pp_srv.server_port}",
                strip=a.strip,
                rewrite=a.rewrite,
                backend_host=True,
                sub_routes=(("/mihomo", f"127.0.0.1:{self.ws_port}"),),
                replace_rules=a.replace_rules,
                auth_kind=a.auth_kind,
            )
            if a.prefix == "/app/proxypanel"
            else a
            for a in self._orig_apps
        ]
        gateway.APPS.append(
            gateway.AppRoute(
                "/app/wsdirect",
                f"127.0.0.1:{self.ws_port}",
                strip=True,
                rewrite=False,
                backend_host=True,
                auth_kind="none",
            )
        )
        self._reset_auth_state()
        for srv in (self.pp_srv, self.wb_srv, self.gw_srv):
            threading.Thread(target=srv.serve_forever, daemon=True).start()

    def _reset_auth_state(self):
        _reset_test_session_state()

    def tearDown(self):
        self._ws_stop.set()
        self.ws_sock.close()
        gateway.WORKBENCH_TARGET = self._orig_wb
        gateway.APPS = self._orig_apps
        gateway.AUTH_MAX_FAILURES = self._orig_max_fail
        gateway.AUTH_LOCKOUT_S = self._orig_lockout
        self._reset_auth_state()
        for srv in (self.gw_srv, self.pp_srv, self.wb_srv):
            srv.shutdown()
            srv.server_close()

    def _raw_http(self, raw_request: bytes, close_write: bool = True) -> bytes:
        with socket.create_connection(("127.0.0.1", self.gw_port), timeout=5) as s:
            s.sendall(raw_request)
            if close_write:
                s.shutdown(socket.SHUT_WR)
            chunks = []
            while True:
                data = s.recv(65536)
                if not data:
                    break
                chunks.append(data)
                if not close_write and b"\r\n\r\n" in b"".join(chunks):
                    break
            return b"".join(chunks)

    def _req(self, method: str, path: str, *, headers: dict[str, str] | None = None, body: bytes | None = None):
        conn = http.client.HTTPConnection("127.0.0.1", self.gw_port, timeout=5)
        try:
            conn.request(method, path, body=body, headers=headers or {})
            res = conn.getresponse()
            return res.status, dict(res.getheaders()), res.read().decode("utf-8", errors="replace")
        finally:
            conn.close()

    def test_origin_matching_requires_exact_scheme_host_and_port(self):
        gw_host = f"127.0.0.1:{self.gw_port}"
        pp_own = f"127.0.0.1:{self.pp_srv.server_port}"
        auth = {"Authorization": "Bearer test-owner-token-1234", "Host": gw_host}

        # Exact match (scheme + host + port) rewrites Origin to backend origin
        st, _, _ = self._req("GET", "/app/proxypanel/status", headers={**auth, "Origin": f"http://{gw_host}"})
        self.assertEqual(st, 200)
        self.assertEqual(self.captured[-1]["origin"], f"http://{pp_own}")

        # Same host but wrong port must NOT be rewritten to backend origin
        st, _, _ = self._req("GET", "/app/proxypanel/status", headers={**auth, "Origin": "http://127.0.0.1:9999"})
        self.assertEqual(st, 200)
        self.assertEqual(self.captured[-1]["origin"], "http://127.0.0.1:9999")

        # Same host and port but wrong scheme must NOT be rewritten to backend origin
        st, _, _ = self._req("GET", "/app/proxypanel/status", headers={**auth, "Origin": f"https://{gw_host}"})
        self.assertEqual(st, 200)
        self.assertEqual(self.captured[-1]["origin"], f"https://{gw_host}")

    def test_websocket_tunnel_enforces_exact_origin(self):
        gw_host = f"127.0.0.1:{self.gw_port}"
        st, hdrs, body = self._req(
            "POST",
            "/_hub/auth",
            headers={"Content-Type": "application/json"},
            body=json.dumps({"token": "test-owner-token-1234"}).encode("utf-8"),
        )
        self.assertEqual(st, 200)
        cookie_pair = json.loads(body)["cookie"]

        def ws_req(extra_headers: list[str]) -> bytes:
            lines = [
                "GET /app/wsdirect/ws HTTP/1.1",
                f"Host: {gw_host}",
                "Connection: Upgrade",
                "Upgrade: websocket",
                "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==",
                "Sec-WebSocket-Version: 13",
            ] + extra_headers
            return self._raw_http(("\r\n".join(lines) + "\r\n\r\n").encode("latin-1"), close_write=False)

        # Wrong port -> 403, never reaches upstream
        resp = ws_req([f"Cookie: {cookie_pair}", "Origin: http://127.0.0.1:9999"])
        self.assertIn(b"403", resp.splitlines()[0])
        self.assertEqual(len(self.ws_hits), 0)

        # Wrong scheme -> 403
        resp = ws_req([f"Cookie: {cookie_pair}", f"Origin: https://{gw_host}"])
        self.assertIn(b"403", resp.splitlines()[0])
        self.assertEqual(len(self.ws_hits), 0)

        # Missing Origin with cookie auth -> 403
        resp = ws_req([f"Cookie: {cookie_pair}"])
        self.assertIn(b"403", resp.splitlines()[0])
        self.assertEqual(len(self.ws_hits), 0)

        # Exact same-origin -> 101 Switching Protocols
        resp = ws_req([f"Cookie: {cookie_pair}", f"Origin: http://{gw_host}"])
        self.assertIn(b"101", resp.splitlines()[0])
        self.assertEqual(len(self.ws_hits), 1)
        self.assertIn(f"Origin: http://127.0.0.1:{self.ws_port}".encode("latin-1"), self.ws_hits[0])

    def test_auth_rate_limiting_and_logout_revocation(self):
        # 3 failed attempts trigger 429 lockout on the 4th attempt (even with valid token!)
        for _ in range(3):
            st, _, _ = self._req(
                "POST",
                "/_hub/auth",
                headers={"Content-Type": "application/json"},
                body=json.dumps({"token": "wrong-token-xxxx"}).encode("utf-8"),
            )
            self.assertEqual(st, 401)
        st, hdrs, body = self._req(
            "POST",
            "/_hub/auth",
            headers={"Content-Type": "application/json"},
            body=json.dumps({"token": "test-owner-token-1234"}).encode("utf-8"),
        )
        self.assertEqual(st, 429)
        self.assertIn("Retry-After", hdrs)
        self.assertEqual(json.loads(body)["code"], "RATE_LIMITED")

        # Clear lockout, create two sessions, verify single-session and all-session revocation
        self._reset_auth_state()
        st1, _, b1 = self._req(
            "POST",
            "/_hub/auth",
            headers={"Content-Type": "application/json"},
            body=json.dumps({"token": "test-owner-token-1234"}).encode("utf-8"),
        )
        st2, _, b2 = self._req(
            "POST",
            "/_hub/auth",
            headers={"Content-Type": "application/json"},
            body=json.dumps({"token": "test-owner-token-1234"}).encode("utf-8"),
        )
        self.assertEqual(st1, 200)
        self.assertEqual(st2, 200)
        c1 = json.loads(b1)["cookie"]
        c2 = json.loads(b2)["cookie"]

        self.assertEqual(self._req("GET", "/_hub/info", headers={"Cookie": c1})[0], 200)
        st_del, hdrs_del, body_del = self._req("DELETE", "/_hub/auth", headers={"Cookie": c1})
        self.assertEqual(st_del, 200)
        self.assertEqual(json.loads(body_del)["revoked"], 1)
        self.assertIn("Max-Age=0", hdrs_del.get("Set-Cookie", ""))
        self.assertEqual(self._req("GET", "/_hub/info", headers={"Cookie": c1})[0], 401)
        # Second session still active until all=1 revocation
        self.assertEqual(self._req("GET", "/_hub/info", headers={"Cookie": c2})[0], 200)
        st_all, _, body_all = self._req("DELETE", "/_hub/auth?all=1", headers={"Cookie": c2})
        self.assertEqual(st_all, 200)
        self.assertEqual(json.loads(body_all)["revoked"], 1)
        self.assertEqual(self._req("GET", "/_hub/info", headers={"Cookie": c2})[0], 401)

    def test_forwarded_headers_overwritten_and_proxypanel_js_rewrite_validated(self):
        gw_host = f"127.0.0.1:{self.gw_port}"
        auth = {"Authorization": "Bearer test-owner-token-1234", "Host": gw_host}

        # Spoofed X-Forwarded-* headers must be overwritten, never preserved via setdefault
        st, _, js = self._req(
            "GET",
            "/app/proxypanel/app.js",
            headers={
                **auth,
                "X-Forwarded-For": "203.0.113.99",
                "X-Forwarded-Proto": "javascript",
                "X-Forwarded-Host": "evil.example:9999",
                "X-Forwarded-Prefix": "/evil",
                "X-Zhongshu-Gateway": "0",
            },
        )
        self.assertEqual(st, 200)
        self.assertEqual(self.captured[-1]["xff"], "127.0.0.1")
        self.assertEqual(self.captured[-1]["xfp"], "http")
        self.assertEqual(self.captured[-1]["xfh"], gw_host)
        self.assertEqual(self.captured[-1]["xfpref"], "/app/proxypanel")
        self.assertEqual(self.captured[-1]["zhongshu_gw"], "1")
        # Invalid proto must never be interpolated into JS
        self.assertNotIn("javascript://", js)
        self.assertIn(f"http://{gw_host}/app/proxypanel/mihomo", js)

        # Malicious Host header attempting JS breakout must be rejected with 400
        raw_resp = self._raw_http(
            (
                "GET /app/proxypanel/app.js HTTP/1.1\r\n"
                "Host: evil.com');alert(1)//\r\n"
                "Authorization: Bearer test-owner-token-1234\r\n"
                "\r\n"
            ).encode("latin-1")
        )
        self.assertIn(b"400", raw_resp.splitlines()[0])
        self.assertNotIn(b"alert(1)", raw_resp)


class TestPortalLoginAndFpk(unittest.TestCase):
    def setUp(self):
        class MockWorkbenchHandler(BaseHTTPRequestHandler):
            def log_message(self, fmt, *args):
                pass

            def do_GET(self):
                ok = (self.headers.get("Authorization") or "") == "Bearer test-owner-token-1234"
                self.send_response(200 if ok else 401)
                self.send_header("Content-Length", "2")
                self.end_headers()
                self.wfile.write(b"{}")

        self.wb_srv = HTTPServer(("127.0.0.1", 0), MockWorkbenchHandler)
        self.gw_srv = gateway.ThreadedHubServer(("127.0.0.1", 0), gateway.HubHandler)
        self.gw_port = self.gw_srv.server_address[1]
        self._orig_wb = gateway.WORKBENCH_TARGET
        gateway.WORKBENCH_TARGET = f"127.0.0.1:{self.wb_srv.server_port}"
        with gateway._AUTH_LOCK:
            gateway._VERIFIED_TOKENS.clear()
            gateway._SESSIONS.clear()
            gateway._AUTH_FAILURES.clear()
            gateway._AUTH_LOCKED_UNTIL.clear()
        for srv in (self.wb_srv, self.gw_srv):
            threading.Thread(target=srv.serve_forever, daemon=True).start()

    def tearDown(self):
        gateway.WORKBENCH_TARGET = self._orig_wb
        with gateway._AUTH_LOCK:
            gateway._VERIFIED_TOKENS.clear()
            gateway._SESSIONS.clear()
            gateway._AUTH_FAILURES.clear()
            gateway._AUTH_LOCKED_UNTIL.clear()
        for srv in (self.gw_srv, self.wb_srv):
            srv.shutdown()
            srv.server_close()

    def _req(self, method: str, path: str, headers: dict[str, str] | None = None, body: bytes | None = None):
        conn = http.client.HTTPConnection("127.0.0.1", self.gw_port, timeout=5)
        try:
            conn.request(method, path, body=body, headers=headers or {})
            res = conn.getresponse()
            return res.status, dict(res.getheaders()), res.read().decode("utf-8", errors="replace")
        finally:
            conn.close()

    def test_html_login_for_browsers_and_json_401_for_api(self):
        # Browser Accept: text/html gets warm-paper/warm-ink HTML login page
        st, hdrs, body = self._req("GET", "/?next=/app/workbench/", headers={"Accept": "text/html,application/xhtml+xml"})
        self.assertEqual(st, 401)
        self.assertIn("text/html", hdrs.get("Content-Type", ""))
        self.assertIn("#F8F7F3", body)
        self.assertIn("#141311", body)
        self.assertIn("/_hub/auth", body)
        self.assertIn("/app/workbench/", body)

        # Open-redirect protection on ?next= (including backslash, scheme, and logout loop)
        for evil_next in (
            "//evil.example/steal",
            "/\\evil.example/steal",
            "https://evil.example/steal",
            "/_hub/logout",
            "/_hub/auth",
        ):
            self.assertEqual(gateway._sanitize_next_path(evil_next), "/", evil_next)
        st_bad, _, body_bad = self._req("GET", "/?next=//evil.example/steal", headers={"Accept": "text/html"})
        self.assertEqual(st_bad, 401)
        self.assertNotIn("evil.example", body_bad)

    def test_auth_and_logout_enforce_origin_and_cookie_attributes(self):
        gw_host = f"127.0.0.1:{self.gw_port}"

        # Cross-origin POST /_hub/auth rejected with 403
        st_x, _, body_x = self._req(
            "POST",
            "/_hub/auth",
            headers={
                "Host": gw_host,
                "Origin": "http://evil.example",
                "Content-Type": "application/json",
            },
            body=json.dumps({"token": "test-owner-token-1234"}).encode("utf-8"),
        )
        self.assertEqual(st_x, 403)
        self.assertEqual(json.loads(body_x)["code"], "FORBIDDEN_ORIGIN")

        # Same-origin POST /_hub/auth succeeds with HttpOnly; SameSite=Lax; Path=/
        st_ok, hdrs_ok, body_ok = self._req(
            "POST",
            "/_hub/auth",
            headers={
                "Host": gw_host,
                "Origin": f"http://{gw_host}",
                "Content-Type": "application/json",
            },
            body=json.dumps({"token": "test-owner-token-1234"}).encode("utf-8"),
        )
        self.assertEqual(st_ok, 200)
        set_cookie = hdrs_ok.get("Set-Cookie", "")
        self.assertIn("HttpOnly", set_cookie)
        self.assertIn("SameSite=Lax", set_cookie)
        self.assertIn("Path=/", set_cookie)
        cookie_pair = json.loads(body_ok)["cookie"]

        # Cross-origin POST /_hub/logout rejected with 403 and session stays valid
        st_lx, _, _ = self._req(
            "POST",
            "/_hub/logout",
            headers={"Host": gw_host, "Origin": "http://evil.example", "Cookie": cookie_pair},
        )
        self.assertEqual(st_lx, 403)
        self.assertEqual(self._req("GET", "/_hub/info", headers={"Cookie": cookie_pair})[0], 200)

        # Same-origin POST /_hub/logout succeeds and clears cookie with HttpOnly + SameSite=Lax + Max-Age=0
        st_lo, hdrs_lo, _ = self._req(
            "POST",
            "/_hub/logout",
            headers={"Host": gw_host, "Origin": f"http://{gw_host}", "Cookie": cookie_pair},
        )
        self.assertEqual(st_lo, 200)
        clear_cookie = hdrs_lo.get("Set-Cookie", "")
        self.assertIn("HttpOnly", clear_cookie)
        self.assertIn("SameSite=Lax", clear_cookie)
        self.assertIn("Max-Age=0", clear_cookie)
        self.assertEqual(self._req("GET", "/_hub/info", headers={"Cookie": cookie_pair})[0], 401)

        # HTTPS mode adds Secure attribute to Set-Cookie
        orig_proto = gateway.PUBLIC_PROTO
        try:
            gateway.PUBLIC_PROTO = "https"
            st_s, hdrs_s, _ = self._req(
                "POST",
                "/_hub/auth",
                headers={
                    "Host": gw_host,
                    "Origin": f"https://{gw_host}",
                    "Content-Type": "application/json",
                },
                body=json.dumps({"token": "test-owner-token-1234"}).encode("utf-8"),
            )
            self.assertEqual(st_s, 200)
            self.assertIn("; Secure", hdrs_s.get("Set-Cookie", ""))
        finally:
            gateway.PUBLIC_PROTO = orig_proto

        # API / Bearer clients always receive JSON 401
        st_api, hdrs_api, body_api = self._req("GET", "/_hub/info", headers={"Accept": "text/html"})
        self.assertEqual(st_api, 401)
        self.assertIn("application/json", hdrs_api.get("Content-Type", ""))
        self.assertEqual(json.loads(body_api)["code"], "UNAUTHORIZED")

        st_bearer, hdrs_bearer, _ = self._req(
            "GET",
            "/",
            headers={"Accept": "text/html", "Authorization": "Bearer wrong-token-1234"},
        )
        self.assertEqual(st_bearer, 401)
        self.assertIn("application/json", hdrs_bearer.get("Content-Type", ""))

    def test_authenticated_root_serves_unified_portal_with_logout(self):
        st_auth, _, auth_body = self._req(
            "POST",
            "/_hub/auth",
            headers={"Content-Type": "application/json"},
            body=json.dumps({"token": "test-owner-token-1234"}).encode("utf-8"),
        )
        self.assertEqual(st_auth, 200)
        cookie_pair = json.loads(auth_body)["cookie"]

        st, hdrs, html_body = self._req("GET", "/", headers={"Accept": "text/html", "Cookie": cookie_pair})
        self.assertEqual(st, 200)
        self.assertIn("text/html", hdrs.get("Content-Type", ""))
        for expected in (
            "#F8F7F3",
            "#141311",
            "/app/workbench/",
            "/app/piweb/chat",
            "/app/health/",
            "/app/proxypanel/",
            "/app/desktop/",
            "/app/fluxdown/",
            "/ow/agent/",
            "/app/atlas-me/",
            "/_hub/system",
            "/_hub/logout",
            "退出登录",
        ):
            self.assertIn(expected, html_body)

        # Logout invalidates cookie and subsequent browser GET / returns login HTML again
        st_out, _, _ = self._req("POST", "/_hub/logout", headers={"Cookie": cookie_pair})
        self.assertEqual(st_out, 200)
        st_after, _, body_after = self._req("GET", "/", headers={"Accept": "text/html", "Cookie": cookie_pair})
        self.assertEqual(st_after, 401)
        self.assertIn("Owner Token", body_after)

    def test_portal_fpk_build_verify_and_local_server(self):
        from pathlib import Path
        import sys

        portal_dir = Path(__file__).resolve().parent / "portal"
        sys.path.insert(0, str(portal_dir))
        try:
            import build_fpk
            import portal_server
        finally:
            sys.path.remove(str(portal_dir))

        with tempfile.TemporaryDirectory() as tmp:
            fpk_path = Path(tmp) / "homehub-portal.fpk"
            built = build_fpk.build_fpk(fpk_path)
            meta = build_fpk.verify_fpk(built)
            self.assertTrue(meta["ok"])
            self.assertGreater(meta["size_bytes"], 1000)
            self.assertEqual(len(meta["checksum"]), 32)

            # Verify FPK structure matches fnpack spec: manifest checksum == md5(app.tgz) & app.tgz has config/*
            import hashlib
            import tarfile
            import io as _io

            with tarfile.open(built, mode="r:gz") as tf:
                manifest_text = tf.extractfile("manifest").read().decode("utf-8")
                app_bytes = tf.extractfile("app.tgz").read()
                expected_md5 = hashlib.md5(app_bytes).hexdigest()
                self.assertIn(f"checksum              = {expected_md5}", manifest_text)
                outer_priv = tf.extractfile("config/privilege").read()
                outer_res = tf.extractfile("config/resource").read()
            with tarfile.open(fileobj=_io.BytesIO(app_bytes), mode="r:gz") as atf:
                inner_names = {m.name.lstrip("./") for m in atf.getmembers()}
                self.assertIn("config/privilege", inner_names)
                self.assertIn("config/resource", inner_names)
                self.assertEqual(atf.extractfile("config/privilege").read(), outer_priv)
                self.assertEqual(atf.extractfile("config/resource").read(), outer_res)

            # Tampered checksum in manifest must be rejected by verify_fpk
            bad_fpk = Path(tmp) / "bad.fpk"
            with tarfile.open(built, mode="r:gz") as src, tarfile.open(bad_fpk, mode="w:gz") as dst:
                for m in src.getmembers():
                    f = src.extractfile(m) if m.isfile() else None
                    if m.name.lstrip("./") == "manifest":
                        bad_manifest = f.read().decode("utf-8").replace(expected_md5, "0" * 32).encode("utf-8")
                        m.size = len(bad_manifest)
                        dst.addfile(m, _io.BytesIO(bad_manifest))
                    else:
                        dst.addfile(m, f)
            with self.assertRaises(ValueError):
                build_fpk.verify_fpk(bad_fpk)

        # Also test portal_server HTTP handler (fnOS :8001 mode)
        psrv = HTTPServer(("127.0.0.1", 0), portal_server.make_portal_handler("/app/homehub-portal", str(portal_dir)))
        pport = psrv.server_port
        t = threading.Thread(target=psrv.serve_forever, daemon=True)
        t.start()
        try:
            conn = http.client.HTTPConnection("127.0.0.1", pport, timeout=5)
            conn.request("GET", "/app/homehub-portal/")
            res = conn.getresponse()
            body = res.read().decode("utf-8")
            self.assertEqual(res.status, 200)
            self.assertIn("中枢 · HomeHub", body)
            self.assertIn('data-gateway="fnos"', body)
            self.assertIn('id="health-app-card" href="/app/nutrition/"', body)
            self.assertIn(r'replace(/\/index\.html$/i, "")', body)
            conn.close()

            conn = http.client.HTTPConnection("127.0.0.1", pport, timeout=5)
            conn.request("GET", "/app/homehub-portal/index.html")
            res = conn.getresponse()
            body2 = res.read().decode("utf-8")
            self.assertEqual(res.status, 200)
            self.assertIn('data-gateway="fnos"', body2)
            conn.close()

            conn = http.client.HTTPConnection("127.0.0.1", pport, timeout=5)
            conn.request("GET", "/app/homehub-portal/health")
            res = conn.getresponse()
            self.assertEqual(res.status, 200)
            self.assertTrue(json.loads(res.read().decode("utf-8"))["ok"])
            conn.close()
        finally:
            psrv.shutdown()
            psrv.server_close()


class TestQrLoginProtocol(unittest.TestCase):
    def setUp(self):
        class MockWorkbenchHandler(BaseHTTPRequestHandler):
            def log_message(self, fmt, *args):
                pass

            def do_GET(self):
                ok = (self.headers.get("Authorization") or "") == "Bearer test-owner-token-1234"
                self.send_response(200 if ok else 401)
                self.send_header("Content-Length", "2")
                self.end_headers()
                self.wfile.write(b"{}")

        self.wb_srv = HTTPServer(("127.0.0.1", 0), MockWorkbenchHandler)
        self.gw_srv = gateway.ThreadedHubServer(("127.0.0.1", 0), gateway.HubHandler)
        self.gw_port = self.gw_srv.server_address[1]
        self._orig_wb = gateway.WORKBENCH_TARGET
        self._orig_start_max = gateway.QR_START_MAX_PER_WINDOW
        self._orig_poll_max = gateway.QR_POLL_MAX_PER_WINDOW
        self._orig_confirm_max = gateway.QR_CONFIRM_MAX_PER_WINDOW
        self._orig_max_ch = gateway.QR_MAX_CHALLENGES
        gateway.WORKBENCH_TARGET = f"127.0.0.1:{self.wb_srv.server_port}"
        self._reset_state()
        for srv in (self.wb_srv, self.gw_srv):
            threading.Thread(target=srv.serve_forever, daemon=True).start()

    def _reset_state(self):
        _reset_test_session_state()
        with gateway._AUTH_LOCK:
            gateway._QR_CHALLENGES.clear()
            gateway._QR_RATE_HITS.clear()

    def tearDown(self):
        gateway.WORKBENCH_TARGET = self._orig_wb
        gateway.QR_START_MAX_PER_WINDOW = self._orig_start_max
        gateway.QR_POLL_MAX_PER_WINDOW = self._orig_poll_max
        gateway.QR_CONFIRM_MAX_PER_WINDOW = self._orig_confirm_max
        gateway.QR_MAX_CHALLENGES = self._orig_max_ch
        self._reset_state()
        for srv in (self.gw_srv, self.wb_srv):
            srv.shutdown()
            srv.server_close()

    def _req(self, method: str, path: str, *, headers: dict[str, str] | None = None, body: bytes | None = None):
        conn = http.client.HTTPConnection("127.0.0.1", self.gw_port, timeout=5)
        try:
            conn.request(method, path, body=body, headers=headers or {})
            res = conn.getresponse()
            raw_headers = res.getheaders()
            text = res.read().decode("utf-8", errors="replace")
            return res.status, raw_headers, text
        finally:
            conn.close()

    @staticmethod
    def _set_cookies(raw_headers: list[tuple[str, str]]) -> list[str]:
        return [v for k, v in raw_headers if k.lower() == "set-cookie"]

    @staticmethod
    def _cookie_pair(set_cookies: list[str], name: str) -> str:
        prefix = name + "="
        for sc in set_cookies:
            first = sc.split(";", 1)[0].strip()
            if first.startswith(prefix):
                return first
        return ""

    def test_qr_full_lifecycle_security_and_single_use_replay(self):
        gw_host = f"127.0.0.1:{self.gw_port}"
        ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36"

        # 1) Cross-origin POST /_hub/qr/start rejected
        st_x, _, bx = self._req(
            "POST",
            "/_hub/qr/start",
            headers={"Host": gw_host, "Origin": "http://evil.example", "Content-Type": "application/json"},
            body=b'{"next":"/app/workbench/"}',
        )
        self.assertEqual(st_x, 403)
        self.assertEqual(json.loads(bx)["code"], "FORBIDDEN_ORIGIN")

        # 2) Same-origin POST /_hub/qr/start issues code, verify_code, qr_payload, and HttpOnly claim cookie
        st_s, hdrs_s, body_s = self._req(
            "POST",
            "/_hub/qr/start",
            headers={
                "Host": gw_host,
                "Origin": f"http://{gw_host}",
                "User-Agent": ua,
                "Content-Type": "application/json",
            },
            body=json.dumps({"next": "/app/workbench/"}).encode("utf-8"),
        )
        self.assertEqual(st_s, 200)
        d_start = json.loads(body_s)
        self.assertTrue(d_start["ok"])
        code = d_start["code"]
        verify_code = d_start["verify_code"]
        self.assertRegex(verify_code, r"^[A-Z2-9]{3}-[A-Z2-9]{3}$")
        self.assertEqual(d_start["expires_in"], gateway.QR_CHALLENGE_TTL_S)
        self.assertEqual(d_start["qr_payload"], f"zhongshu://qr-login?code={code}")

        sc_start = self._set_cookies(hdrs_s)
        claim_sc = next((c for c in sc_start if c.startswith("zhongshu_qr_claim=")), "")
        self.assertIn("HttpOnly", claim_sc)
        self.assertIn("SameSite=Lax", claim_sc)
        self.assertIn("Path=/_hub/qr", claim_sc)
        claim_pair = self._cookie_pair(sc_start, "zhongshu_qr_claim")
        self.assertTrue(claim_pair)

        # 3) Poll with right claim cookie returns pending & Cache-Control: no-store
        st_p1, hdrs_p1, body_p1 = self._req("GET", f"/_hub/qr/poll?code={code}", headers={"Cookie": claim_pair})
        self.assertEqual(st_p1, 200)
        self.assertEqual(dict(hdrs_p1).get("Cache-Control"), "no-store")
        self.assertEqual(json.loads(body_p1)["status"], "pending")

        # 4) Wrong or missing claim cookie on poll -> 403
        st_bad_claim, _, b_bad_claim = self._req(
            "GET", f"/_hub/qr/poll?code={code}", headers={"Cookie": "zhongshu_qr_claim=wrong-secret-value"}
        )
        self.assertEqual(st_bad_claim, 403)
        self.assertEqual(json.loads(b_bad_claim)["code"], "FORBIDDEN_CLAIM")

        st_no_claim, _, _ = self._req("GET", f"/_hub/qr/poll?code={code}")
        self.assertEqual(st_no_claim, 403)

        # 5) info / confirm WITHOUT Bearer token -> 401 (even if a session cookie is sent!)
        st_auth, _, auth_body = self._req(
            "POST",
            "/_hub/auth",
            headers={"Content-Type": "application/json"},
            body=json.dumps({"token": "test-owner-token-1234"}).encode("utf-8"),
        )
        self.assertEqual(st_auth, 200)
        existing_sid = json.loads(auth_body)["cookie"]

        self.assertEqual(self._req("GET", f"/_hub/qr/info?code={code}")[0], 401)
        self.assertEqual(self._req("GET", f"/_hub/qr/info?code={code}", headers={"Cookie": existing_sid})[0], 401)
        self.assertEqual(
            self._req(
                "POST",
                "/_hub/qr/confirm",
                headers={"Content-Type": "application/json", "Cookie": existing_sid},
                body=json.dumps({"code": code, "approve": True}).encode("utf-8"),
            )[0],
            401,
        )

        # 6) info WITH Bearer returns verify_code, IP, device summary, remaining seconds
        bearer = {"Authorization": "Bearer test-owner-token-1234"}
        st_i, _, body_i = self._req("GET", f"/_hub/qr/info?code={code}", headers=bearer)
        self.assertEqual(st_i, 200)
        info = json.loads(body_i)
        self.assertEqual(info["status"], "pending")
        self.assertEqual(info["verify_code"], verify_code)
        self.assertEqual(info["client_ip"], "127.0.0.1")
        self.assertEqual(info["device_summary"], "Windows · Chrome")
        self.assertGreater(info["expires_in"], 0)

        # 7) confirm(approve=True) WITH Bearer succeeds; duplicate confirm fails with 409
        st_c, _, body_c = self._req(
            "POST",
            "/_hub/qr/confirm",
            headers={**bearer, "Content-Type": "application/json"},
            body=json.dumps({"code": code, "approve": True}).encode("utf-8"),
        )
        self.assertEqual(st_c, 200)
        self.assertEqual(json.loads(body_c)["status"], "approved")

        st_c_dup, _, _ = self._req(
            "POST",
            "/_hub/qr/confirm",
            headers={**bearer, "Content-Type": "application/json"},
            body=json.dumps({"code": code, "approve": True}).encode("utf-8"),
        )
        self.assertEqual(st_c_dup, 409)

        # 8) poll consumes challenge atomically, issues 30d zhongshu_sid & clears claim cookie, sanitizes redirect
        st_p2, hdrs_p2, body_p2 = self._req(
            "GET",
            f"/_hub/qr/poll?code={code}&next=//evil.example/phish",
            headers={"Cookie": claim_pair},
        )
        self.assertEqual(st_p2, 200)
        d_p2 = json.loads(body_p2)
        self.assertEqual(d_p2["status"], "authenticated")
        self.assertEqual(d_p2["redirect"], "/")

        sc_p2 = self._set_cookies(hdrs_p2)
        sid_sc = next((c for c in sc_p2 if c.startswith("zhongshu_sid=")), "")
        clear_claim_sc = next((c for c in sc_p2 if c.startswith("zhongshu_qr_claim=")), "")
        self.assertIn("HttpOnly", sid_sc)
        self.assertIn("SameSite=Lax", sid_sc)
        self.assertIn(f"Max-Age={gateway.SESSION_TTL_S}", sid_sc)
        self.assertIn("Max-Age=0", clear_claim_sc)

        # New session cookie authenticates gateway endpoints
        new_sid_pair = self._cookie_pair(sc_p2, "zhongshu_sid")
        self.assertEqual(self._req("GET", "/_hub/info", headers={"Cookie": new_sid_pair})[0], 200)

        # 9) Replay poll fails (410) and NEVER issues another zhongshu_sid
        st_replay, hdrs_replay, _ = self._req("GET", f"/_hub/qr/poll?code={code}", headers={"Cookie": claim_pair})
        self.assertEqual(st_replay, 410)
        self.assertFalse(any(c.startswith("zhongshu_sid=") for c in self._set_cookies(hdrs_replay)))
        self.assertNotIn(code, gateway._QR_CHALLENGES)

    def test_qr_reject_expiry_capacity_and_rate_limit(self):
        bearer = {"Authorization": "Bearer test-owner-token-1234"}

        # Reject flow
        st_s, hdrs_s, body_s = self._req("POST", "/_hub/qr/start")
        self.assertEqual(st_s, 200)
        code = json.loads(body_s)["code"]
        claim = self._cookie_pair(self._set_cookies(hdrs_s), "zhongshu_qr_claim")

        st_rej, _, body_rej = self._req(
            "POST",
            "/_hub/qr/confirm",
            headers={**bearer, "Content-Type": "application/json"},
            body=json.dumps({"code": code, "approve": False}).encode("utf-8"),
        )
        self.assertEqual(st_rej, 200)
        self.assertEqual(json.loads(body_rej)["status"], "rejected")

        st_pr, hdrs_pr, body_pr = self._req("GET", f"/_hub/qr/poll?code={code}", headers={"Cookie": claim})
        self.assertEqual(st_pr, 200)
        self.assertEqual(json.loads(body_pr)["status"], "rejected")
        self.assertFalse(any(c.startswith("zhongshu_sid=") for c in self._set_cookies(hdrs_pr)))
        self.assertTrue(any("Max-Age=0" in c for c in self._set_cookies(hdrs_pr)))

        # TTL expiration flow
        st_s2, hdrs_s2, body_s2 = self._req("POST", "/_hub/qr/start")
        code2 = json.loads(body_s2)["code"]
        claim2 = self._cookie_pair(self._set_cookies(hdrs_s2), "zhongshu_qr_claim")
        with gateway._AUTH_LOCK:
            gateway._QR_CHALLENGES[code2]["expires_at"] = 1.0
        st_pe, hdrs_pe, body_pe = self._req("GET", f"/_hub/qr/poll?code={code2}", headers={"Cookie": claim2})
        self.assertEqual(st_pe, 200)
        self.assertEqual(json.loads(body_pe)["status"], "expired")
        self.assertTrue(any("Max-Age=0" in c for c in self._set_cookies(hdrs_pe)))

        # Expired challenge rejected on confirm (410)
        st_s3, _, body_s3 = self._req("POST", "/_hub/qr/start")
        code3 = json.loads(body_s3)["code"]
        with gateway._AUTH_LOCK:
            gateway._QR_CHALLENGES[code3]["expires_at"] = 1.0
        st_ce, _, _ = self._req(
            "POST",
            "/_hub/qr/confirm",
            headers={**bearer, "Content-Type": "application/json"},
            body=json.dumps({"code": code3, "approve": True}).encode("utf-8"),
        )
        self.assertEqual(st_ce, 410)

        # Memory cap bounding
        self._reset_state()
        gateway.QR_MAX_CHALLENGES = 3
        for _ in range(5):
            st_c, _, _ = self._req("POST", "/_hub/qr/start")
            self.assertEqual(st_c, 200)
        self.assertLessEqual(len(gateway._QR_CHALLENGES), 3)

        # Rate limiting on /_hub/qr/start -> 429 + Retry-After
        self._reset_state()
        gateway.QR_START_MAX_PER_WINDOW = 2
        self.assertEqual(self._req("POST", "/_hub/qr/start")[0], 200)
        self.assertEqual(self._req("POST", "/_hub/qr/start")[0], 200)
        st_rl, hdrs_rl, body_rl = self._req("POST", "/_hub/qr/start")
        self.assertEqual(st_rl, 429)
        self.assertEqual(json.loads(body_rl)["code"], "RATE_LIMITED")
        self.assertTrue(any(k.lower() == "retry-after" for k, _ in hdrs_rl))

    def test_login_html_renders_default_qr_view_white_quiet_zone_and_valid_js_qr(self):
        html_text = gateway.render_login_html("/app/workbench/").decode("utf-8")
        self.assertIn("手机中枢扫码登录", html_text)
        self.assertIn("使用管理员令牌登录", html_text)
        self.assertIn("/_hub/qr/start", html_text)
        self.assertIn("/_hub/qr/poll", html_text)
        self.assertIn("background: #FFFFFF;", html_text)
        self.assertIn("刷新二维码", html_text)
        self.assertIn("Owner Token", html_text)


class TestPersistentSessionColdRestartAndRpkDedup(unittest.TestCase):
    @staticmethod
    def _pick_free_port() -> int:
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
            s.bind(("127.0.0.1", 0))
            return int(s.getsockname()[1])

    @staticmethod
    def _http_call(
        port: int,
        method: str,
        path: str,
        *,
        headers: dict[str, str] | None = None,
        body: dict | None = None,
    ) -> tuple[int, dict[str, str], str]:
        conn = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
        try:
            hdrs = dict(headers or {})
            raw_body = None
            if body is not None:
                raw_body = json.dumps(body).encode("utf-8")
                hdrs.setdefault("Content-Type", "application/json")
            conn.request(method, path, body=raw_body, headers=hdrs)
            res = conn.getresponse()
            resp_headers = {k.lower(): v for k, v in res.getheaders()}
            text = res.read().decode("utf-8", errors="replace")
            return res.status, resp_headers, text
        finally:
            conn.close()

    def test_subprocess_cold_restart_preserves_zhongshu_sid_and_revocations(self):
        owner_tok = "test-owner-token-cold-restart-9999"

        class MockWbHandler(BaseHTTPRequestHandler):
            def log_message(self, fmt, *args):
                pass

            def do_GET(self):
                auth = self.headers.get("Authorization") or ""
                if auth != f"Bearer {owner_tok}":
                    self.send_response(401)
                    self.send_header("Content-Length", "2")
                    self.end_headers()
                    self.wfile.write(b"{}")
                    return
                payload = json.dumps({"ok": True, "path": self.path, "auth": auth}).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)

        wb_srv = HTTPServer(("127.0.0.1", 0), MockWbHandler)
        threading.Thread(target=wb_srv.serve_forever, daemon=True).start()
        gateway_script = os.path.join(os.path.dirname(os.path.abspath(__file__)), "gateway.py")
        active_proc: subprocess.Popen[bytes] | None = None

        def stop_proc() -> None:
            nonlocal active_proc
            if active_proc is None:
                return
            if active_proc.poll() is None:
                active_proc.terminate()
                try:
                    active_proc.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    active_proc.kill()
                    active_proc.wait(timeout=5)
            active_proc = None

        def spawn_gateway(state_file: str) -> int:
            nonlocal active_proc
            stop_proc()
            port = self._pick_free_port()
            env = dict(os.environ)
            env["HUB_LISTEN_HOST"] = "127.0.0.1"
            env["HUB_LISTEN_PORT"] = str(port)
            env["HUB_WORKBENCH_TARGET"] = f"127.0.0.1:{wb_srv.server_port}"
            env["HUB_SESSION_STATE_FILE"] = state_file
            env.pop("HUB_SESSION_SECRET", None)
            env.pop("HUB_SESSION_SECRET_FILE", None)
            active_proc = subprocess.Popen(
                [sys.executable, "-B", gateway_script],
                env=env,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
            )
            deadline = time.time() + 8.0
            while time.time() < deadline:
                if active_proc.poll() is not None:
                    self.fail(f"gateway subprocess exited early with code {active_proc.returncode}")
                try:
                    st, _, _ = self._http_call(port, "GET", "/_hub/health")
                    if st == 200:
                        return port
                except OSError:
                    time.sleep(0.08)
            self.fail("gateway subprocess failed to become healthy within 8s")
            return port

        try:
            with tempfile.TemporaryDirectory(prefix="hh_cold_restart_") as tmp_dir:
                state_path = os.path.join(tmp_dir, "session_state.json")

                # Process #1: issue two 30-day zhongshu_sid cookies
                port1 = spawn_gateway(state_path)
                st_a, _, body_a = self._http_call(port1, "POST", "/_hub/auth", body={"token": owner_tok})
                st_b, _, body_b = self._http_call(port1, "POST", "/_hub/auth", body={"token": owner_tok})
                self.assertEqual(st_a, 200)
                self.assertEqual(st_b, 200)
                cookie_a = json.loads(body_a)["cookie"]
                cookie_b = json.loads(body_b)["cookie"]
                self.assertTrue(cookie_a.startswith("zhongshu_sid=zs1."))
                self.assertTrue(cookie_b.startswith("zhongshu_sid=zs1."))

                # Disk state file must exist and NEVER store plaintext owner_token
                self.assertTrue(os.path.exists(state_path))
                with open(state_path, "r", encoding="utf-8") as f:
                    raw_disk = f.read()
                self.assertNotIn(owner_tok, raw_disk)
                parsed_disk = json.loads(raw_disk)
                self.assertTrue(parsed_disk.get("master_key_b64"))

                st_wb1, _, wb_body1 = self._http_call(
                    port1, "GET", "/app/workbench/api/tasks/echo", headers={"Cookie": cookie_a}
                )
                self.assertEqual(st_wb1, 200)
                self.assertEqual(json.loads(wb_body1)["auth"], f"Bearer {owner_tok}")

                # Cold restart into Process #2: pre-restart cookies remain 200 OK without re-login!
                port2 = spawn_gateway(state_path)
                self.assertEqual(
                    self._http_call(port2, "GET", "/_hub/info", headers={"Cookie": cookie_a})[0],
                    200,
                )
                st_wb2, _, wb_body2 = self._http_call(
                    port2, "GET", "/app/workbench/api/tasks/echo", headers={"Cookie": cookie_a}
                )
                self.assertEqual(st_wb2, 200)
                self.assertEqual(json.loads(wb_body2)["auth"], f"Bearer {owner_tok}")
                self.assertEqual(
                    self._http_call(port2, "GET", "/_hub/info", headers={"Cookie": cookie_b})[0],
                    200,
                )

                # Tampered cookie signature rejected with 401
                tampered = cookie_b[:-2] + ("AA" if not cookie_b.endswith("AA") else "BB")
                self.assertEqual(
                    self._http_call(port2, "GET", "/_hub/info", headers={"Cookie": tampered})[0],
                    401,
                )

                # Single-session logout revokes cookie_a and persists across Process #3 cold restart
                self.assertEqual(
                    self._http_call(port2, "POST", "/_hub/logout", headers={"Cookie": cookie_a})[0],
                    200,
                )
                port3 = spawn_gateway(state_path)
                self.assertEqual(
                    self._http_call(port3, "GET", "/_hub/info", headers={"Cookie": cookie_a})[0],
                    401,
                )
                self.assertEqual(
                    self._http_call(port3, "GET", "/_hub/info", headers={"Cookie": cookie_b})[0],
                    200,
                )

                # Global logout (?all=1) increments token_epochs and persists across Process #4 cold restart
                self.assertEqual(
                    self._http_call(port3, "DELETE", "/_hub/auth?all=1", headers={"Cookie": cookie_b})[0],
                    200,
                )
                port4 = spawn_gateway(state_path)
                self.assertEqual(
                    self._http_call(port4, "GET", "/_hub/info", headers={"Cookie": cookie_b})[0],
                    401,
                )
                st_c, _, body_c = self._http_call(port4, "POST", "/_hub/auth", body={"token": owner_tok})
                self.assertEqual(st_c, 200)
                cookie_c = json.loads(body_c)["cookie"]
                self.assertEqual(
                    self._http_call(port4, "GET", "/_hub/info", headers={"Cookie": cookie_c})[0],
                    200,
                )
        finally:
            stop_proc()
            wb_srv.shutdown()
            wb_srv.server_close()

    def test_miband_rpk_mutation_event_id_deduplicates_replays(self):
        rpk_hits: list[dict] = []

        class MockMibandRpkHandler(BaseHTTPRequestHandler):
            def log_message(self, fmt, *args):
                pass

            def do_POST(self):
                length = int(self.headers.get("Content-Length") or 0)
                raw = self.rfile.read(length).decode("utf-8") if length > 0 else "{}"
                rpk_hits.append({"path": self.path, "body": json.loads(raw)})
                payload = json.dumps({
                    "ok": True,
                    "packageId": "com.jason.healthband",
                    "replies": [{"packageId": "com.jason.healthband", "payload": {"t": "ack", "seq": len(rpk_hits)}}],
                }).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)

        class MockWbHandler(BaseHTTPRequestHandler):
            def log_message(self, fmt, *args):
                pass

            def do_GET(self):
                ok = (self.headers.get("Authorization") or "") == "Bearer test-owner-token-1234"
                self.send_response(200 if ok else 401)
                self.send_header("Content-Length", "2")
                self.end_headers()
                self.wfile.write(b"{}")

        mb_srv = HTTPServer(("127.0.0.1", 0), MockMibandRpkHandler)
        wb_srv = HTTPServer(("127.0.0.1", 0), MockWbHandler)
        gw_srv = gateway.ThreadedHubServer(("127.0.0.1", 0), gateway.HubHandler)
        orig_wb = gateway.WORKBENCH_TARGET
        orig_apps = list(gateway.APPS)
        gateway.WORKBENCH_TARGET = f"127.0.0.1:{wb_srv.server_port}"
        gateway.APPS = [
            gateway.AppRoute("/_miband", f"127.0.0.1:{mb_srv.server_port}", strip=True, rewrite=False, auth_kind="miband")
            if a.prefix == "/_miband" else a
            for a in orig_apps
        ]
        _reset_test_session_state()
        for srv in (mb_srv, wb_srv, gw_srv):
            threading.Thread(target=srv.serve_forever, daemon=True).start()
        try:
            gw_port = gw_srv.server_address[1]
            auth_hdr = {"Authorization": "Bearer test-owner-token-1234"}
            ev_id = "rpk-112233445566778899aabbcc"

            # 1st mutation attempt executes against miband backend
            st1, _, b1 = self._http_call(
                gw_port,
                "POST",
                "/_miband/api/mobile/band/rpk",
                headers=auth_hdr,
                body={
                    "packageId": "com.jason.healthband",
                    "eventId": ev_id,
                    "payload": {"cmd": "log_water", "delta": 1, "eventId": ev_id},
                },
            )
            self.assertEqual(st1, 200)
            d1 = json.loads(b1)
            self.assertTrue(d1["ok"])
            self.assertFalse(d1.get("deduplicated", False))
            self.assertEqual(len(rpk_hits), 1)

            # 2nd attempt (simulating offline queue replay, even with stringified payload) is deduplicated!
            st2, _, b2 = self._http_call(
                gw_port,
                "POST",
                "/_miband/api/mobile/band/rpk",
                headers=auth_hdr,
                body={
                    "packageId": "com.jason.healthband",
                    "payload": json.dumps({"cmd": "log_water", "delta": 1, "eventId": ev_id}),
                },
            )
            self.assertEqual(st2, 200)
            d2 = json.loads(b2)
            self.assertTrue(d2["ok"])
            self.assertTrue(d2.get("deduplicated"))
            self.assertEqual(d2["replies"][0]["payload"]["seq"], 1)
            self.assertEqual(len(rpk_hits), 1)

            # Distinct eventId executes normally
            ev_id2 = "rpk-ffeeddccbbaa998877665544"
            st3, _, b3 = self._http_call(
                gw_port,
                "POST",
                "/_miband/api/mobile/band/rpk",
                headers=auth_hdr,
                body={
                    "packageId": "com.jason.healthband",
                    "eventId": ev_id2,
                    "payload": {"cmd": "log_water", "delta": 1, "eventId": ev_id2},
                },
            )
            self.assertEqual(st3, 200)
            self.assertEqual(len(rpk_hits), 2)
            self.assertFalse(json.loads(b3).get("deduplicated", False))

            # Non-mutation read command is never cached/deduplicated
            for _ in range(2):
                st_r, _, _ = self._http_call(
                    gw_port,
                    "POST",
                    "/_miband/api/mobile/band/rpk",
                    headers=auth_hdr,
                    body={"packageId": "com.jason.healthband", "payload": {"cmd": "get_summary"}},
                )
                self.assertEqual(st_r, 200)
            self.assertEqual(len(rpk_hits), 4)
        finally:
            gateway.WORKBENCH_TARGET = orig_wb
            gateway.APPS = orig_apps
            _reset_test_session_state()
            for srv in (gw_srv, mb_srv, wb_srv):
                srv.shutdown()
                srv.server_close()


if __name__ == "__main__":
    unittest.main()
