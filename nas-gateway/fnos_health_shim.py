"""fnOS app-gateway shim with cryptographic per-user identity signing (`--health-auth-secret-file`).

fnOS `trim_http_cgi` verifies the user's NAS login session, enforces fnOS app access, and forwards
`/app/<name>/*` over the app's Unix domain socket (`app.sock`) with trusted identity headers:
  - X-Trim-UserId   (e.g. "1000" for owner, "1001" for member)
  - X-Trim-Username (e.g. "owner", "member")
  - X-Trim-IsAdmin  ("true" | "false")

When `--health-auth-secret-file=PATH` is supplied, this shim:
  1. Strips any inbound `X-Health-Auth-*` and `X-Trim-*` headers before forwarding downstream.
  2. Fails closed with HTTP 401 if `X-Trim-UserId` is missing or non-numeric.
  3. Signs `v1\\nfnos\\n{ts}\\n{uid}\\n{username}\\n{is_admin}\\n` using HMAC-SHA256 and attaches
     `X-Health-Auth-{Source,Uid,Username,IsAdmin,Member,Ts,Sig}` to BOTH the main target (miband-sync)
     and sub-routes (e.g. `--route=/nutrition=127.0.0.1:3456`).

Usage:
  python3 fnos_health_shim.py SOCKET PREFIX HOST:PORT LOGFILE [options]
    --strip
    --rewrite
    --rewrite-paths=tracks,family,football,console,api,nutrition
    --route=/nutrition=127.0.0.1:3456
    --health-auth-secret-file=PATH
"""

from __future__ import annotations

import hashlib
import hmac
import http.client
import os
import re
import select
import socket
import socketserver
import sys
import time
from http.server import BaseHTTPRequestHandler
from typing import Any
from urllib.parse import quote, urlsplit

HOP = {
    "connection",
    "keep-alive",
    "transfer-encoding",
    "te",
    "trailer",
    "upgrade",
    "proxy-authorization",
    "proxy-authenticate",
    "content-length",
}
_UID_RE = re.compile(r"^[1-9][0-9]*$")


def sign_fnos_health_headers(
    secret: str,
    *,
    uid: str,
    username: str = "",
    is_admin: bool = False,
    now_sec: int | None = None,
) -> dict[str, str]:
    ts_str = str(int(time.time() if now_sec is None else now_sec))
    uid_str = str(uid or "").strip()
    uname_str = str(username or "").strip()
    is_adm_str = "1" if is_admin else "0"
    payload = "\n".join(("v1", "fnos", ts_str, uid_str, uname_str, is_adm_str, "")).encode("utf-8")
    sig = hmac.new(secret.encode("utf-8"), payload, hashlib.sha256).hexdigest()
    return {
        "X-Health-Auth-Source": "fnos",
        "X-Health-Auth-Uid": uid_str,
        "X-Health-Auth-Username": quote(uname_str, safe=""),
        "X-Health-Auth-IsAdmin": is_adm_str,
        "X-Health-Auth-Member": "",
        "X-Health-Auth-Ts": ts_str,
        "X-Health-Auth-Sig": sig,
    }


def extract_fnos_identity(headers: Any) -> tuple[str, str, bool] | None:
    """Extract verified fnOS gateway identity (`uid`, `username`, `is_admin`) from request headers."""
    raw_uid = (headers.get("X-Trim-UserId") or "").strip()
    if not _UID_RE.match(raw_uid):
        return None
    raw_user = (headers.get("X-Trim-Username") or "").strip()[:120]
    raw_admin = (headers.get("X-Trim-IsAdmin") or "").strip().lower()
    is_admin = raw_admin in ("true", "1")
    return raw_uid, raw_user, is_admin


def make_shim_handler(
    *,
    prefix: str,
    target: str,
    logfile: str = "",
    strip: bool = False,
    rewrite: bool = False,
    backend_host: bool = False,
    rewrite_paths: tuple[str, ...] = (),
    routes: tuple[tuple[str, str], ...] = (),
    replace_rules: tuple[tuple[str, str], ...] = (),
    public_origin: str = "",
    token_file: str | None = None,
    auth_file: str | None = None,
    health_auth_secret_file: str | None = None,
):
    pfx = prefix.rstrip("/")
    pub_origin = public_origin.rstrip("/")
    sorted_routes = tuple(sorted(((s.rstrip("/"), t) for s, t in routes), key=lambda r: -len(r[0])))
    words = b"assets|favicon|static|_next|api|images|icons" + b"".join(
        b"|" + re.escape(w.strip().encode()) for w in rewrite_paths if w.strip()
    )
    root_link = re.compile(rb'''(["'(=`]\s*)/(?!/|app/)(''' + words + rb''')(?=[/"'`?#).]|$)''')
    attr_link = re.compile(rb"""(\b(?:href|src|action)\s*=\s*["']?)/(?!/|app/)""")

    def _log(msg: str) -> None:
        if not logfile:
            return
        try:
            with open(logfile, "a", encoding="utf-8") as f:
                f.write(time.strftime("%m-%d %H:%M:%S ") + msg + "\n")
        except OSError:
            pass

    def _read_secret(path: str | None) -> str:
        if not path:
            return ""
        try:
            with open(path, "r", encoding="utf-8") as fh:
                return fh.read().strip()
        except OSError:
            return ""

    def _replace_literals(data: bytes) -> bytes:
        for old, new in replace_rules:
            o = old.replace("{q}", "'")
            n = new.replace("{q}", "'").replace("{origin}", pub_origin).replace("{prefix}", pfx)
            data = data.replace(o.encode("utf-8"), n.encode("utf-8"))
        return data

    class Handler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.0"

        def address_string(self) -> str:
            return self.headers.get("X-Real-IP") or self.headers.get("X-Forwarded-For") or "gateway"

        def log_message(self, fmt: str, *args: Any) -> None:
            _log("%s %s" % (self.address_string(), fmt % args))

        def _destination(self) -> tuple[str, int, str, bool]:
            path = self.path
            if (strip or sorted_routes) and (
                path == pfx or path.startswith(pfx + "/") or path.startswith(pfx + "?")
            ):
                rest = path[len(pfx) :] or "/"
                if rest.startswith("?"):
                    rest = "/" + rest
                for sub, sub_target in sorted_routes:
                    if rest == sub or rest.startswith(sub + "/") or rest.startswith(sub + "?"):
                        host, port = sub_target.rsplit(":", 1)
                        sub_path = rest[len(sub) :] or "/"
                        if sub_path.startswith("?"):
                            sub_path = "/" + sub_path
                        return host, int(port), sub_path, False
                if strip:
                    path = rest
            host, port = target.rsplit(":", 1)
            return host, int(port), path, True

        def _outgoing_headers(self, host: str, port: int, main: bool) -> dict[str, str] | None:
            headers: dict[str, str] = {}
            for k, v in self.headers.items():
                kl = k.lower()
                if (
                    kl in HOP
                    or kl == "x-pi-web-gateway"
                    or kl.startswith("x-health-auth-")
                    or kl.startswith("x-trim-")
                ):
                    continue
                headers[k] = v

            if health_auth_secret_file:
                secret = _read_secret(health_auth_secret_file)
                if len(secret) < 16:
                    self.send_error(503, "health gateway secret unavailable")
                    return None
                ident = extract_fnos_identity(self.headers)
                if ident is None:
                    self.send_error(401, "fnOS user identity header missing")
                    return None
                uid, uname, is_adm = ident
                headers.update(
                    sign_fnos_health_headers(
                        secret,
                        uid=uid,
                        username=uname,
                        is_admin=is_adm,
                    )
                )

            if main and token_file:
                tok = _read_secret(token_file)
                if tok:
                    headers["X-Pi-Web-Gateway"] = tok
            if main and auth_file:
                auth_val = _read_secret(auth_file)
                if auth_val:
                    headers = {k: v for k, v in headers.items() if k.lower() != "authorization"}
                    headers["Authorization"] = auth_val

            browser_host = self.headers.get("Host") or ""
            try:
                o = urlsplit(self.headers.get("Origin") or "")
                if o.port and ":" not in browser_host and (o.hostname or "") == browser_host.lower():
                    browser_host = f"{browser_host}:{o.port}"
                    headers = {k: v for k, v in headers.items() if k.lower() != "host"}
                    headers["Host"] = browser_host
            except ValueError:
                pass
            headers.setdefault("X-Forwarded-Proto", "https")
            headers.setdefault("X-Forwarded-Host", browser_host)
            headers.setdefault("X-Forwarded-Prefix", pfx)
            if backend_host and main:
                own = f"{host}:{port}"
                origin = self.headers.get("Origin")
                bhost = (self.headers.get("Host") or "").split(":")[0]
                headers = {k: v for k, v in headers.items() if k.lower() not in ("host", "origin")}
                headers["Host"] = own
                if origin:
                    headers["Origin"] = f"http://{own}" if urlsplit(origin).hostname == bhost else origin
            return headers

        def _tunnel(self, host: str, port: int, path: str, headers: dict[str, str]) -> None:
            try:
                upstream = socket.create_connection((host, port), timeout=10)
            except OSError as exc:
                self.send_error(502, f"backend down: {exc}")
                return
            hdrs = {k: v for k, v in headers.items() if k.lower() != "host"}
            lines = [
                f"{self.command} {path} HTTP/1.1",
                f"Host: {host}:{port}",
                "Connection: Upgrade",
                f"Upgrade: {self.headers.get('Upgrade')}",
            ] + [f"{k}: {v}" for k, v in hdrs.items()]
            upstream.sendall(("\r\n".join(lines) + "\r\n\r\n").encode("latin-1"))
            upstream.settimeout(None)
            client = self.connection
            try:
                while True:
                    ready, _, _ = select.select([client, upstream], [], [], 300)
                    if not ready:
                        break
                    for src in ready:
                        data = src.recv(65536)
                        if not data:
                            return
                        (upstream if src is client else client).sendall(data)
            except OSError:
                pass
            finally:
                upstream.close()
                self.close_connection = True

        def _proxy(self) -> None:
            route = urlsplit(self.path).path
            if strip and route == pfx:
                qs = urlsplit(self.path).query
                loc = pfx + "/" + (f"?{qs}" if qs else "")
                self.send_response(302)
                self.send_header("Location", loc)
                self.send_header("Content-Length", "0")
                self.end_headers()
                return

            host, port, path, main = self._destination()
            headers = self._outgoing_headers(host, port, main)
            if headers is None:
                return
            if (self.headers.get("Upgrade") or "").lower() == "websocket":
                self._tunnel(host, port, path, headers)
                return

            length = int(self.headers.get("Content-Length") or 0)
            body = self.rfile.read(length) if length > 0 else None
            if body is not None:
                headers["Content-Length"] = str(len(body))
            rewrite_ok = rewrite and main
            if rewrite_ok:
                headers["Accept-Encoding"] = "identity"

            conn = http.client.HTTPConnection(host, port, timeout=600)
            try:
                conn.request(self.command, path, body=body, headers=headers)
                res = conn.getresponse()
            except OSError as exc:
                conn.close()
                self.send_error(502, f"backend down: {exc}")
                return
            try:
                ctype = res.getheader("Content-Type", "")
                do_rw = rewrite_ok and any(t in ctype for t in ("text/html", "javascript", "text/css"))
                self.send_response(res.status, res.reason)
                for k, v in res.getheaders():
                    kl = k.lower()
                    if kl in HOP or (do_rw and kl == "content-encoding"):
                        continue
                    if (strip or not main) and kl == "location" and v.startswith("/") and not v.startswith(pfx):
                        v = pfx + v
                    self.send_header(k, v)
                if do_rw:
                    data = root_link.sub(lambda m: m.group(1) + pfx.encode() + b"/" + m.group(2), res.read())
                    if "text/html" in ctype:
                        data = attr_link.sub(lambda m: m.group(1) + pfx.encode() + b"/", data)
                    data = _replace_literals(data)
                    self.send_header("Content-Length", str(len(data)))
                    self.end_headers()
                    if self.command != "HEAD":
                        self.wfile.write(data)
                    return
                res_len = res.getheader("Content-Length")
                if res_len:
                    self.send_header("Content-Length", res_len)
                if "text/event-stream" in ctype:
                    self.send_header("X-Accel-Buffering", "no")
                self.end_headers()
                if self.command == "HEAD":
                    return
                while True:
                    chunk = res.read1(65536) if hasattr(res, "read1") else res.read(65536)
                    if not chunk:
                        break
                    self.wfile.write(chunk)
                    self.wfile.flush()
            except (BrokenPipeError, ConnectionResetError):
                pass
            finally:
                conn.close()

        do_GET = do_POST = do_PUT = do_PATCH = do_DELETE = do_HEAD = do_OPTIONS = _proxy

    return Handler


def main(argv: list[str] | None = None) -> None:
    args = sys.argv[1:] if argv is None else argv
    sock_path, prefix, target, logfile = args[0], args[1].rstrip("/"), args[2], args[3]
    opts = args[4:]

    def opt(name: str) -> str | None:
        return next((a.split("=", 1)[1] for a in opts if a.startswith(name + "=")), None)

    handler_cls = make_shim_handler(
        prefix=prefix,
        target=target,
        logfile=logfile,
        strip="--strip" in opts,
        rewrite="--rewrite" in opts,
        backend_host="--backend-host" in opts,
        rewrite_paths=tuple(w.strip() for w in (opt("--rewrite-paths") or "").split(",") if w.strip()),
        routes=tuple(
            tuple(a.split("=", 1)[1].split("=", 1))  # type: ignore[misc]
            for a in opts
            if a.startswith("--route=")
        ),
        replace_rules=tuple(
            tuple(a.split("=", 1)[1].split("=>", 1))  # type: ignore[misc]
            for a in opts
            if a.startswith("--replace=")
        ),
        public_origin=(opt("--public-origin") or "").rstrip("/"),
        token_file=opt("--token-file"),
        auth_file=opt("--auth-file"),
        health_auth_secret_file=opt("--health-auth-secret-file"),
    )

    class UnixServer(socketserver.ThreadingMixIn, socketserver.UnixStreamServer):
        daemon_threads = True
        request_queue_size = 128

    if os.path.exists(sock_path):
        os.unlink(sock_path)
    srv = UnixServer(sock_path, handler_cls)
    os.chmod(sock_path, 0o666)
    srv.serve_forever()


if __name__ == "__main__":
    main()
