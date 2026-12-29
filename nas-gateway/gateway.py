"""Zhongshu (HomeHub) single-port unified token gateway for NAS.

Listens on a single port (default 8780) restricted to LAN (RFC1918),
Tailscale (100.64.0.0/10, fd7a:115c:a1e0::/48), and loopback (127.0.0.0/8, ::1).

Authentication:
- Clients authenticate with the single WorkBench Owner Token via:
  - `Authorization: Bearer <owner_token>` (native Android APIs / widgets), OR
  - `POST /_hub/auth` -> receives an `HttpOnly; SameSite=Lax; Path=/` cookie
    `zhongshu_sid` (for WebView panes across all 5 apps).
- The gateway verifies the presented token live against `127.0.0.1:8791/api/mobile/today`
  and caches the verified digest + Basic Auth header in memory (never writes secrets to disk
  or logs).
- Per-backend internal credentials (`PI_WEB_GATEWAY_TOKEN`, mihomo `secret`) are read from
  mounted read-only files at runtime and injected server-side.
"""
from __future__ import annotations

import base64
from concurrent.futures import ThreadPoolExecutor
import hashlib
import hmac
import html
import http.client
import ipaddress
import json
import os
import re
import secrets
import select
import socket
import socketserver
import threading
import time
from http.cookies import SimpleCookie
from http.server import BaseHTTPRequestHandler
from typing import Any
from urllib.parse import parse_qs, quote, unquote, urlsplit

LISTEN_HOST = os.environ.get("HUB_LISTEN_HOST", "0.0.0.0")
LISTEN_PORT = int(os.environ.get("HUB_LISTEN_PORT", "8780"))
WORKBENCH_TARGET = os.environ.get("HUB_WORKBENCH_TARGET", "127.0.0.1:8791")
PIWEB_TARGET = os.environ.get("HUB_PIWEB_TARGET", "127.0.0.1:30141")
NUTRITION_TARGET = os.environ.get("HUB_NUTRITION_TARGET", "127.0.0.1:3456")
PROXYPANEL_TARGET = os.environ.get("HUB_PROXYPANEL_TARGET", "127.0.0.1:18890")
MIHOMO_TARGET = os.environ.get("HUB_MIHOMO_TARGET", "127.0.0.1:9090")
MIHOMO_REWRITE_ORIGIN = os.environ.get("HUB_MIHOMO_REWRITE_ORIGIN", "http://192.0.2.10:9090").rstrip("/")
NODE_NAME = os.environ.get("HUB_NODE_NAME", "homehub-nas")
OW_DEFAULT_PATH = os.environ.get("HUB_OW_DEFAULT_PATH", "/ow/agent/")
ADMIN_CONSOLE_URL = os.environ.get("HUB_ADMIN_CONSOLE_URL", "https://admin.example.com/")
ATLAS_TARGET = os.environ.get("HUB_ATLAS_TARGET", "127.0.0.1:8879")
MIBAND_TARGET = os.environ.get("HUB_MIBAND_TARGET", "127.0.0.1:8788")
FLUXDOWN_TARGET = os.environ.get("HUB_FLUXDOWN_TARGET", "127.0.0.1:17800")
OW_TARGET = os.environ.get("HUB_OW_TARGET", "127.0.0.1:8881")
DESKTOP_TARGET = os.environ.get("HUB_DESKTOP_TARGET", "127.0.0.1:6080")
PORTAL_TARGET = os.environ.get("HUB_PORTAL_TARGET", "").strip()
PORTAL_HTML_FILE = os.environ.get(
    "HUB_PORTAL_HTML_FILE",
    os.path.join(os.path.dirname(os.path.abspath(__file__)), "portal", "index.html"),
)

PIWEB_ENV_FILE = os.environ.get("HUB_PIWEB_ENV_FILE", "/run/secrets/piweb.env")
MIHOMO_CFG_FILE = os.environ.get("HUB_MIHOMO_CFG_FILE", "/run/secrets/mihomo-config.yaml")
FLUXDOWN_ENV_FILE = os.environ.get("HUB_FLUXDOWN_ENV_FILE", "/run/secrets/fluxdown.env")
MIND_RUNTIME_ENV_FILE = os.environ.get("HUB_MIND_RUNTIME_ENV_FILE", "/run/secrets/mind-runtime.env")
MIBAND_ENV_FILE = os.environ.get("HUB_MIBAND_ENV_FILE", "/run/secrets/miband.env")
MIBAND_TOKEN = os.environ.get("HUB_MIBAND_TOKEN", "").strip()
HEALTH_AUTH_SECRET_FILE = os.environ.get("HUB_HEALTH_AUTH_SECRET_FILE", "/run/secrets/health-gateway.secret")
HEALTH_AUTH_SECRET = os.environ.get("HUB_HEALTH_AUTH_SECRET", "").strip()
SESSION_SECRET_FILE = os.environ.get("HUB_SESSION_SECRET_FILE", "").strip()
SESSION_SECRET = os.environ.get("HUB_SESSION_SECRET", "").strip()
_DEFAULT_STATE_DIR = os.environ.get("HUB_STATE_DIR", "").strip() or os.path.join(
    os.path.expanduser("~"), ".local", "state", "homehub-gateway"
)
SESSION_STATE_FILE = os.environ.get(
    "HUB_SESSION_STATE_FILE",
    os.path.join(_DEFAULT_STATE_DIR, "session_state.json"),
)
RPK_DEDUP_TTL_S = 24 * 3600
RPK_DEDUP_MAX_ENTRIES = 512
_RPK_MUTATION_CMDS = frozenset({
    "log_water",
    "log_dose",
    "focus_break_done",
    "log_kb",
    "focus_start",
    "focus_done",
})
HUB_OWNER_UID = os.environ.get("HUB_OWNER_UID", "1000").strip()
HUB_OWNER_USERNAME = os.environ.get("HUB_OWNER_USERNAME", "owner").strip()
HUB_OWNER_MEMBER = os.environ.get("HUB_OWNER_MEMBER", "owner").strip()

ALLOWED_NETS = [
    ipaddress.ip_network("127.0.0.0/8"),
    ipaddress.ip_network("10.0.0.0/8"),
    ipaddress.ip_network("172.16.0.0/12"),
    ipaddress.ip_network("192.168.0.0/16"),
    ipaddress.ip_network("100.64.0.0/10"),
    ipaddress.ip_network("::1/128"),
    ipaddress.ip_network("fd7a:115c:a1e0::/48"),
]

COOKIE_NAME = "zhongshu_sid"
QR_CLAIM_COOKIE_NAME = "zhongshu_qr_claim"
SESSION_TTL_S = 30 * 24 * 3600
TOKEN_CACHE_TTL_S = 600
QR_CHALLENGE_TTL_S = int(os.environ.get("HUB_QR_CHALLENGE_TTL_S", "120"))
QR_MAX_CHALLENGES = int(os.environ.get("HUB_QR_MAX_CHALLENGES", "256"))
QR_START_RATE_WINDOW_S = int(os.environ.get("HUB_QR_START_RATE_WINDOW_S", "60"))
QR_START_MAX_PER_WINDOW = int(os.environ.get("HUB_QR_START_MAX_PER_WINDOW", "20"))
QR_POLL_RATE_WINDOW_S = int(os.environ.get("HUB_QR_POLL_RATE_WINDOW_S", "60"))
QR_POLL_MAX_PER_WINDOW = int(os.environ.get("HUB_QR_POLL_MAX_PER_WINDOW", "120"))
QR_CONFIRM_RATE_WINDOW_S = int(os.environ.get("HUB_QR_CONFIRM_RATE_WINDOW_S", "60"))
QR_CONFIRM_MAX_PER_WINDOW = int(os.environ.get("HUB_QR_CONFIRM_MAX_PER_WINDOW", "30"))
PUBLIC_PROTO = os.environ.get("HUB_PUBLIC_PROTO", "http").strip().lower()
if PUBLIC_PROTO not in ("http", "https"):
    PUBLIC_PROTO = "http"

AUTH_RATE_WINDOW_S = int(os.environ.get("HUB_AUTH_RATE_WINDOW_S", "60"))
AUTH_MAX_FAILURES = int(os.environ.get("HUB_AUTH_MAX_FAILURES", "5"))
AUTH_LOCKOUT_S = int(os.environ.get("HUB_AUTH_LOCKOUT_S", "60"))

_SAFE_HOST_RE = re.compile(
    r"^(?:[A-Za-z0-9](?:[A-Za-z0-9.-]{0,251}[A-Za-z0-9])?|[A-Za-z0-9]|\[[0-9A-Fa-f:]+\])(?::([1-9]\d{0,4}))?$"
)
_SAFE_QR_CODE_RE = re.compile(r"^[A-Za-z0-9_-]{16,96}$")
_QR_VERIFY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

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

_AUTH_LOCK = threading.Lock()
# sha256(token) -> (owner_token, expires_at)
_VERIFIED_TOKENS: dict[str, tuple[str, float]] = {}
# sid -> (owner_token, expires_at)
_SESSIONS: dict[str, tuple[str, float]] = {}
# client_ip -> list of recent failed /_hub/auth timestamps
_AUTH_FAILURES: dict[str, list[float]] = {}
# client_ip -> lockout expiry epoch
_AUTH_LOCKED_UNTIL: dict[str, float] = {}
# code -> {claim_secret, verify_code, client_ip, device_summary, status, created_at, expires_at, next_path, owner_token}
_QR_CHALLENGES: dict[str, dict[str, Any]] = {}
# (bucket, client_ip) -> list of recent request timestamps
_QR_RATE_HITS: dict[tuple[str, str], list[float]] = {}
# Persistent session key & revocation cache (never stores plaintext owner_token on disk)
_SESSION_STATE_CACHE: dict[str, Any] = {}
_SESSION_STATE_PATH_LOADED: str = ""
_SESSION_STATE_MTIME_NS: int = -1
# Bounded RPK mutation idempotency cache: event_id -> (expires_at, response_dict)
_RPK_LOCK = threading.Lock()
_RPK_EVENT_RECEIPTS: dict[str, tuple[float, dict[str, Any]]] = {}


def _is_valid_host(host: str) -> bool:
    h = (host or "").strip()
    if not h or ".." in h:
        return False
    m = _SAFE_HOST_RE.match(h)
    if not m:
        return False
    if m.group(1) is not None and int(m.group(1)) > 65535:
        return False
    return True


def _parse_origin(origin: str) -> tuple[str, str, int] | None:
    raw = (origin or "").strip()
    if not raw:
        return None
    try:
        u = urlsplit(raw)
    except ValueError:
        return None
    scheme = (u.scheme or "").lower()
    if scheme not in ("http", "https"):
        return None
    if not u.hostname or u.username is not None or u.password is not None:
        return None
    if u.path != "" or u.query or u.fragment:
        return None
    try:
        port = u.port
    except ValueError:
        return None
    eff_port = port if port is not None else (443 if scheme == "https" else 80)
    return (scheme, u.hostname.lower(), eff_port)


def _expected_origin(host_header: str, scheme: str = "http") -> tuple[str, str, int] | None:
    s = (scheme or "").strip().lower()
    if s not in ("http", "https") or not _is_valid_host(host_header):
        return None
    return _parse_origin(f"{s}://{host_header.strip()}")


def _origin_matches(origin_header: str, host_header: str, scheme: str = "http") -> bool:
    got = _parse_origin(origin_header)
    exp = _expected_origin(host_header, scheme)
    return got is not None and exp is not None and got == exp


def _auth_retry_after(ip: str, now: float | None = None) -> int:
    t = time.time() if now is None else now
    with _AUTH_LOCK:
        locked = _AUTH_LOCKED_UNTIL.get(ip, 0.0)
        if locked > t:
            return max(1, int(locked - t + 0.999))
        if locked:
            _AUTH_LOCKED_UNTIL.pop(ip, None)
        cutoff = t - AUTH_RATE_WINDOW_S
        hist = [ts for ts in _AUTH_FAILURES.get(ip, ()) if ts > cutoff]
        if hist:
            _AUTH_FAILURES[ip] = hist
        else:
            _AUTH_FAILURES.pop(ip, None)
        if len(hist) >= AUTH_MAX_FAILURES:
            _AUTH_LOCKED_UNTIL[ip] = t + AUTH_LOCKOUT_S
            return max(1, AUTH_LOCKOUT_S)
    return 0


def _record_auth_failure(ip: str, now: float | None = None) -> int:
    t = time.time() if now is None else now
    with _AUTH_LOCK:
        if len(_AUTH_FAILURES) > 1024:
            cutoff_all = t - AUTH_RATE_WINDOW_S
            for k in [k for k, v in _AUTH_FAILURES.items() if not any(ts > cutoff_all for ts in v)]:
                _AUTH_FAILURES.pop(k, None)
        cutoff = t - AUTH_RATE_WINDOW_S
        hist = [ts for ts in _AUTH_FAILURES.get(ip, ()) if ts > cutoff]
        hist.append(t)
        _AUTH_FAILURES[ip] = hist
        if len(hist) >= AUTH_MAX_FAILURES:
            _AUTH_LOCKED_UNTIL[ip] = t + AUTH_LOCKOUT_S
            return max(1, AUTH_LOCKOUT_S)
    return 0


def _clear_auth_failures(ip: str) -> None:
    with _AUTH_LOCK:
        _AUTH_FAILURES.pop(ip, None)
        _AUTH_LOCKED_UNTIL.pop(ip, None)


def _extract_cookie_value(cookie_header: str, name: str) -> str:
    if not cookie_header or not name:
        return ""
    jar = SimpleCookie()
    try:
        jar.load(cookie_header)
    except Exception:
        return ""
    morsel = jar.get(name)
    if morsel is None:
        return ""
    return morsel.value.strip()


def _extract_session_id(cookie_header: str) -> str:
    return _extract_cookie_value(cookie_header, COOKIE_NAME)


def _parse_user_agent_summary(ua: str) -> str:
    raw = (ua or "").strip()
    if not raw:
        return "桌面浏览器"
    low = raw.lower()
    if "iphone" in low:
        os_name = "iPhone"
    elif "ipad" in low:
        os_name = "iPad"
    elif "android" in low:
        os_name = "Android"
    elif "windows nt" in low or "win64" in low or "wow64" in low:
        os_name = "Windows"
    elif "mac os x" in low or "macintosh" in low:
        os_name = "macOS"
    elif "cros" in low:
        os_name = "ChromeOS"
    elif "linux" in low:
        os_name = "Linux"
    else:
        os_name = "未知设备"

    if "edg/" in low or "edga/" in low or "edgios/" in low or "edge/" in low:
        browser = "Edge"
    elif "opr/" in low or "opera" in low:
        browser = "Opera"
    elif "firefox/" in low or "fxios/" in low:
        browser = "Firefox"
    elif "chrome/" in low or "crios/" in low:
        browser = "Chrome"
    elif "safari/" in low:
        browser = "Safari"
    elif "curl/" in low:
        browser = "curl"
    else:
        browser = "浏览器"
    return f"{os_name} · {browser}"


def _make_qr_verify_code() -> str:
    chars = "".join(secrets.choice(_QR_VERIFY_ALPHABET) for _ in range(6))
    return f"{chars[:3]}-{chars[3:]}"


def _prune_qr_challenges_locked(now: float) -> None:
    stale = [
        code
        for code, rec in _QR_CHALLENGES.items()
        if rec.get("expires_at", 0.0) <= now or rec.get("status") == "consumed"
    ]
    for code in stale:
        _QR_CHALLENGES.pop(code, None)
    if len(_QR_CHALLENGES) >= QR_MAX_CHALLENGES:
        overflow = len(_QR_CHALLENGES) - QR_MAX_CHALLENGES + 1
        oldest = sorted(_QR_CHALLENGES.items(), key=lambda kv: kv[1].get("created_at", 0.0))[:overflow]
        for code, _ in oldest:
            _QR_CHALLENGES.pop(code, None)


def _qr_check_rate(bucket: str, ip: str, now: float | None = None) -> int:
    t = time.time() if now is None else now
    if bucket == "start":
        window_s, limit = QR_START_RATE_WINDOW_S, QR_START_MAX_PER_WINDOW
    elif bucket == "poll":
        window_s, limit = QR_POLL_RATE_WINDOW_S, QR_POLL_MAX_PER_WINDOW
    else:
        window_s, limit = QR_CONFIRM_RATE_WINDOW_S, QR_CONFIRM_MAX_PER_WINDOW
    key = (bucket, ip)
    with _AUTH_LOCK:
        if len(_QR_RATE_HITS) > 1024:
            max_win = max(QR_START_RATE_WINDOW_S, QR_POLL_RATE_WINDOW_S, QR_CONFIRM_RATE_WINDOW_S)
            cutoff_all = t - max_win
            for k in [k for k, v in _QR_RATE_HITS.items() if not any(ts > cutoff_all for ts in v)]:
                _QR_RATE_HITS.pop(k, None)
        cutoff = t - window_s
        hist = [ts for ts in _QR_RATE_HITS.get(key, ()) if ts > cutoff]
        if len(hist) >= limit:
            _QR_RATE_HITS[key] = hist
            retry = int(hist[0] + window_s - t + 0.999)
            return max(1, retry)
        hist.append(t)
        _QR_RATE_HITS[key] = hist
    return 0


def _b64u_encode(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).rstrip(b"=").decode("ascii")


def _b64u_decode(text: str) -> bytes | None:
    if not text:
        return None
    for ch in text:
        if not (ch.isascii() and (ch.isalnum() or ch in ("-", "_"))):
            return None
    pad = "=" * ((4 - (len(text) % 4)) % 4)
    try:
        return base64.urlsafe_b64decode((text + pad).encode("ascii"))
    except (ValueError, UnicodeEncodeError):
        return None


def _xor_sid_stream(master_key: bytes, nonce: bytes, payload: bytes) -> bytes:
    enc_key = hmac.new(master_key, b"zhongshu-sid-enc-v1:" + nonce, hashlib.sha256).digest()
    out = bytearray(len(payload))
    offset = 0
    counter = 0
    while offset < len(payload):
        block = hmac.new(enc_key, counter.to_bytes(4, "big"), hashlib.sha256).digest()
        take = min(len(block), len(payload) - offset)
        for i in range(take):
            out[offset + i] = payload[offset + i] ^ block[i]
        offset += take
        counter += 1
    return bytes(out)


def _sign_sid_payload(master_key: bytes, payload_b64: str) -> str:
    mac_key = hmac.new(master_key, b"zhongshu-sid-mac-v1", hashlib.sha256).digest()
    digest = hmac.new(mac_key, ("zs1." + payload_b64).encode("ascii"), hashlib.sha256).digest()
    return _b64u_encode(digest)


def _explicit_session_master_key() -> bytes | None:
    secret = SESSION_SECRET or (
        _read_plain_secret(SESSION_SECRET_FILE) if SESSION_SECRET_FILE else ""
    )
    if not secret:
        return None
    return hashlib.sha256(secret.encode("utf-8")).digest()


def _prune_revoked_sids_locked(state: dict[str, Any], now: float) -> bool:
    revoked = state.get("revoked_sids")
    if not isinstance(revoked, dict):
        state["revoked_sids"] = {}
        return True
    expired = [jti for jti, exp in revoked.items() if not isinstance(exp, int | float) or exp <= now]
    for jti in expired:
        revoked.pop(jti, None)
    if len(revoked) > 4096:
        oldest = sorted(revoked.items(), key=lambda kv: float(kv[1]))[: len(revoked) - 4096]
        for jti, _ in oldest:
            revoked.pop(jti, None)
        return True
    return bool(expired)


def _save_session_state_locked(state: dict[str, Any]) -> None:
    global _SESSION_STATE_CACHE, _SESSION_STATE_MTIME_NS, _SESSION_STATE_PATH_LOADED
    state_path = SESSION_STATE_FILE
    if not state_path:
        _SESSION_STATE_CACHE = state
        return
    parent = os.path.dirname(os.path.abspath(state_path))
    try:
        os.makedirs(parent, mode=0o700, exist_ok=True)
        tmp_path = f"{state_path}.{os.getpid()}.{secrets.token_hex(4)}.tmp"
        serialized = json.dumps(state, separators=(",", ":"), sort_keys=True).encode("utf-8")
        fd = os.open(tmp_path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        try:
            os.write(fd, serialized)
        finally:
            os.close(fd)
        os.replace(tmp_path, state_path)
        _SESSION_STATE_MTIME_NS = os.stat(state_path).st_mtime_ns
        _SESSION_STATE_PATH_LOADED = state_path
    except OSError:
        pass
    _SESSION_STATE_CACHE = state


def _load_session_state_locked() -> dict[str, Any]:
    global _SESSION_STATE_CACHE, _SESSION_STATE_MTIME_NS, _SESSION_STATE_PATH_LOADED
    state_path = SESSION_STATE_FILE
    mtime_ns = -1
    if state_path:
        try:
            mtime_ns = os.stat(state_path).st_mtime_ns
        except OSError:
            mtime_ns = -1

    if (
        _SESSION_STATE_CACHE
        and _SESSION_STATE_PATH_LOADED == state_path
        and mtime_ns == _SESSION_STATE_MTIME_NS
    ):
        return _SESSION_STATE_CACHE

    loaded: dict[str, Any] = {}
    if state_path and mtime_ns >= 0:
        try:
            with open(state_path, "r", encoding="utf-8") as f:
                raw = json.load(f)
            if isinstance(raw, dict):
                loaded = raw
        except (OSError, ValueError):
            loaded = {}

    explicit_key = _explicit_session_master_key()
    dirty = False
    key_bytes = _b64u_decode(str(loaded.get("master_key_b64") or ""))
    if explicit_key is not None:
        master_b64 = _b64u_encode(explicit_key)
        if loaded.get("master_key_b64") != master_b64:
            loaded["master_key_b64"] = master_b64
            dirty = True
    elif key_bytes is None or len(key_bytes) != 32:
        loaded["master_key_b64"] = _b64u_encode(secrets.token_bytes(32))
        dirty = True

    if not isinstance(loaded.get("global_epoch"), int):
        loaded["global_epoch"] = 0
        dirty = True
    if not isinstance(loaded.get("token_epochs"), dict):
        loaded["token_epochs"] = {}
        dirty = True
    if not isinstance(loaded.get("revoked_sids"), dict):
        loaded["revoked_sids"] = {}
        dirty = True
    if _prune_revoked_sids_locked(loaded, time.time()):
        dirty = True

    if dirty or (state_path and mtime_ns < 0):
        _save_session_state_locked(loaded)
    else:
        _SESSION_STATE_CACHE = loaded
        _SESSION_STATE_PATH_LOADED = state_path
        _SESSION_STATE_MTIME_NS = mtime_ns
    return _SESSION_STATE_CACHE


def _session_master_key_locked(state: dict[str, Any]) -> bytes:
    explicit_key = _explicit_session_master_key()
    if explicit_key is not None:
        return explicit_key
    decoded = _b64u_decode(str(state.get("master_key_b64") or ""))
    if decoded is not None and len(decoded) == 32:
        return decoded
    fresh = secrets.token_bytes(32)
    state["master_key_b64"] = _b64u_encode(fresh)
    _save_session_state_locked(state)
    return fresh


def _decode_signed_sid_locked(sid: str, state: dict[str, Any]) -> dict[str, Any] | None:
    if not sid.startswith("zs1."):
        return None
    parts = sid.split(".")
    if len(parts) != 3:
        return None
    _, payload_b64, given_sig = parts
    if not payload_b64 or not given_sig:
        return None
    master_key = _session_master_key_locked(state)
    expected_sig = _sign_sid_payload(master_key, payload_b64)
    if not hmac.compare_digest(given_sig, expected_sig):
        return None
    payload_raw = _b64u_decode(payload_b64)
    if payload_raw is None:
        return None
    try:
        claims = json.loads(payload_raw.decode("utf-8"))
    except (UnicodeDecodeError, ValueError):
        return None
    if not isinstance(claims, dict) or claims.get("v") != 1:
        return None
    nonce = _b64u_decode(str(claims.get("n") or ""))
    ct = _b64u_decode(str(claims.get("ct") or ""))
    jti = str(claims.get("jti") or "")
    exp = claims.get("exp")
    ep = claims.get("ep")
    if (
        nonce is None
        or len(nonce) != 16
        or ct is None
        or not ct
        or not jti
        or not isinstance(exp, int | float)
        or not isinstance(ep, int)
    ):
        return None
    try:
        token = _xor_sid_stream(master_key, nonce, ct).decode("utf-8")
    except UnicodeDecodeError:
        return None
    if not token:
        return None
    return {"jti": jti, "exp": float(exp), "ep": ep, "token": token}


def _revoke_session(sid: str) -> bool:
    if not sid:
        return False
    with _AUTH_LOCK:
        legacy_removed = _SESSIONS.pop(sid, None) is not None
        state = _load_session_state_locked()
        decoded = _decode_signed_sid_locked(sid, state)
        if decoded is None:
            return legacy_removed
        now = time.time()
        _prune_revoked_sids_locked(state, now)
        if decoded["exp"] > now:
            state["revoked_sids"][decoded["jti"]] = decoded["exp"]
            _save_session_state_locked(state)
            return True
        return legacy_removed


def _revoke_all_for_token(token: str) -> int:
    if not token:
        return 0
    digest = hashlib.sha256(token.encode("utf-8")).hexdigest()
    with _AUTH_LOCK:
        _VERIFIED_TOKENS.pop(digest, None)
        victim_sids = [sid for sid, (tok, _) in _SESSIONS.items() if tok == token]
        for sid in victim_sids:
            _SESSIONS.pop(sid, None)
        state = _load_session_state_locked()
        epochs = state.setdefault("token_epochs", {})
        cur_ep = int(epochs.get(digest, 0))
        epochs[digest] = cur_ep + 1
        _save_session_state_locked(state)
        return max(1, len(victim_sids))


def _is_allowed_ip(raw_ip: str) -> bool:
    try:
        ip = ipaddress.ip_address(raw_ip)
        if isinstance(ip, ipaddress.IPv6Address) and ip.ipv4_mapped:
            ip = ip.ipv4_mapped
        return any(ip in net for net in ALLOWED_NETS)
    except ValueError:
        return False


def _read_env_value(path: str, key: str) -> str:
    try:
        with open(path, "r", encoding="utf-8") as f:
            for line in f:
                s = line.strip()
                if not s or s.startswith("#") or "=" not in s:
                    continue
                k, v = s.split("=", 1)
                if k.strip() == key:
                    v = v.strip()
                    if len(v) >= 2 and v[0] == v[-1] and v[0] in ("'", '"'):
                        v = v[1:-1]
                    return v.strip()
    except OSError:
        pass
    return ""


def _read_plain_secret(path: str) -> str:
    try:
        with open(path, "r", encoding="utf-8") as f:
            return f.read().strip()
    except OSError:
        return ""


def _resolve_health_auth_secret() -> str:
    return HEALTH_AUTH_SECRET or _read_plain_secret(HEALTH_AUTH_SECRET_FILE)


def sign_health_gateway_headers(
    secret: str,
    *,
    source: str = "homehub",
    uid: str = "",
    username: str = "",
    is_admin: bool = True,
    member_hint: str = "",
    now_sec: int | None = None,
) -> dict[str, str]:
    ts_str = str(int(time.time() if now_sec is None else now_sec))
    uid_str = str(uid or "").strip()
    uname_str = str(username or "").strip()
    hint_str = str(member_hint or "").strip()
    is_adm_str = "1" if is_admin else "0"
    payload = "\n".join(("v1", source, ts_str, uid_str, uname_str, is_adm_str, hint_str)).encode("utf-8")
    sig = hmac.new(secret.encode("utf-8"), payload, hashlib.sha256).hexdigest()
    return {
        "X-Health-Auth-Source": source,
        "X-Health-Auth-Uid": uid_str,
        "X-Health-Auth-Username": quote(uname_str, safe=""),
        "X-Health-Auth-IsAdmin": is_adm_str,
        "X-Health-Auth-Member": hint_str,
        "X-Health-Auth-Ts": ts_str,
        "X-Health-Auth-Sig": sig,
    }


def _read_mihomo_secret(path: str) -> str:
    try:
        with open(path, "r", encoding="utf-8") as f:
            for line in f:
                m = re.match(r"^\s*secret\s*:\s*(.+?)\s*$", line)
                if m:
                    val = m.group(1).split("#", 1)[0].strip()
                    if len(val) >= 2 and val[0] == val[-1] and val[0] in ("'", '"'):
                        val = val[1:-1]
                    return val.strip()
    except OSError:
        pass
    return ""


def _probe_owner_token(token: str) -> bool:
    tok = (token or "").strip()
    if len(tok) < 8:
        return False
    digest = hashlib.sha256(tok.encode("utf-8")).hexdigest()
    now = time.time()
    with _AUTH_LOCK:
        cached = _VERIFIED_TOKENS.get(digest)
        if cached and cached[1] > now:
            return True
    host, port = WORKBENCH_TARGET.rsplit(":", 1)
    conn = http.client.HTTPConnection(host, int(port), timeout=5)
    try:
        conn.request("GET", "/api/mobile/today", headers={"Authorization": f"Bearer {tok}"})
        res = conn.getresponse()
        res.read()
        ok = res.status == 200
    except OSError:
        ok = False
    finally:
        conn.close()
    if ok:
        with _AUTH_LOCK:
            _VERIFIED_TOKENS[digest] = (tok, now + TOKEN_CACHE_TTL_S)
    return ok


def _create_session(token: str) -> str:
    tok = token.strip()
    digest = hashlib.sha256(tok.encode("utf-8")).hexdigest()
    exp = int(time.time() + SESSION_TTL_S)
    jti = _b64u_encode(secrets.token_bytes(16))
    nonce = secrets.token_bytes(16)
    with _AUTH_LOCK:
        state = _load_session_state_locked()
        master_key = _session_master_key_locked(state)
        token_ep = int(state.get("token_epochs", {}).get(digest, 0))
        epoch = max(int(state.get("global_epoch", 0)), token_ep)
        ct = _xor_sid_stream(master_key, nonce, tok.encode("utf-8"))
        claims = {
            "v": 1,
            "jti": jti,
            "exp": exp,
            "ep": epoch,
            "n": _b64u_encode(nonce),
            "ct": _b64u_encode(ct),
        }
        payload_b64 = _b64u_encode(json.dumps(claims, separators=(",", ":")).encode("utf-8"))
        sig_b64 = _sign_sid_payload(master_key, payload_b64)
        sid = f"zs1.{payload_b64}.{sig_b64}"
        if len(_SESSIONS) > 64:
            now = time.time()
            for k in [k for k, (_, e) in _SESSIONS.items() if e < now]:
                _SESSIONS.pop(k, None)
        _SESSIONS[sid] = (tok, float(exp))
    return sid


def _lookup_session(cookie_header: str) -> str:
    sid = _extract_session_id(cookie_header)
    if not sid:
        return ""
    now = time.time()
    candidate_token = ""
    with _AUTH_LOCK:
        if sid.startswith("zs1."):
            state = _load_session_state_locked()
            decoded = _decode_signed_sid_locked(sid, state)
            if decoded is None or decoded["exp"] <= now:
                _SESSIONS.pop(sid, None)
                return ""
            revoked_exp = state.get("revoked_sids", {}).get(decoded["jti"])
            if isinstance(revoked_exp, int | float) and revoked_exp > now:
                _SESSIONS.pop(sid, None)
                return ""
            tok_digest = hashlib.sha256(decoded["token"].encode("utf-8")).hexdigest()
            min_ep = max(
                int(state.get("global_epoch", 0)),
                int(state.get("token_epochs", {}).get(tok_digest, 0)),
            )
            if decoded["ep"] < min_ep:
                _SESSIONS.pop(sid, None)
                return ""
            candidate_token = decoded["token"]
        else:
            rec = _SESSIONS.get(sid)
            if rec and rec[1] > now:
                return rec[0]
            if rec:
                _SESSIONS.pop(sid, None)
            return ""

    # Verify owner_token is still valid (instant in-memory cache hit for 600s; live probe after cold restart)
    if candidate_token and _probe_owner_token(candidate_token):
        return candidate_token
    return ""


def _extract_rpk_mutation_event_id(raw_body: bytes | None) -> str:
    if not raw_body or len(raw_body) > 65536:
        return ""
    try:
        parsed = json.loads(raw_body.decode("utf-8"))
    except (UnicodeDecodeError, ValueError):
        return ""
    if not isinstance(parsed, dict):
        return ""
    payload = parsed.get("payload")
    if isinstance(payload, str):
        try:
            payload = json.loads(payload)
        except ValueError:
            payload = None
    if not isinstance(payload, dict):
        return ""
    cmd = str(payload.get("cmd") or "").strip().lower()
    if cmd not in _RPK_MUTATION_CMDS:
        return ""
    ev_id = str(parsed.get("eventId") or payload.get("eventId") or payload.get("clientEventId") or "").strip()
    return ev_id if 8 <= len(ev_id) <= 128 else ""


def _lookup_rpk_receipt(event_id: str) -> dict[str, Any] | None:
    if not event_id:
        return None
    now = time.time()
    with _RPK_LOCK:
        rec = _RPK_EVENT_RECEIPTS.get(event_id)
        if rec is None:
            return None
        if rec[0] <= now:
            _RPK_EVENT_RECEIPTS.pop(event_id, None)
            return None
        return dict(rec[1])


def _store_rpk_receipt(event_id: str, response_obj: dict[str, Any]) -> None:
    if not event_id:
        return
    now = time.time()
    with _RPK_LOCK:
        expired = [k for k, (exp, _) in _RPK_EVENT_RECEIPTS.items() if exp <= now]
        for k in expired:
            _RPK_EVENT_RECEIPTS.pop(k, None)
        while len(_RPK_EVENT_RECEIPTS) >= RPK_DEDUP_MAX_ENTRIES:
            oldest_key = next(iter(_RPK_EVENT_RECEIPTS))
            _RPK_EVENT_RECEIPTS.pop(oldest_key, None)
        cached = dict(response_obj)
        cached["deduplicated"] = True
        _RPK_EVENT_RECEIPTS[event_id] = (now + RPK_DEDUP_TTL_S, cached)


class AppRoute:
    def __init__(
        self,
        prefix: str,
        target: str,
        *,
        strip: bool = False,
        rewrite: bool = False,
        backend_host: bool = False,
        rewrite_paths: tuple[str, ...] = (),
        sub_routes: tuple[tuple[str, str], ...] = (),
        replace_rules: tuple[tuple[str, str], ...] = (),
        auth_kind: str = "none",
    ):
        self.prefix = prefix.rstrip("/")
        self.target = target
        self.strip = strip
        self.rewrite = rewrite
        self.backend_host = backend_host
        self.sub_routes = tuple(sorted(sub_routes, key=lambda r: -len(r[0])))
        self.replace_rules = replace_rules
        self.auth_kind = auth_kind
        words = b"assets|favicon|static|_next|api|images|icons" + b"".join(
            b"|" + re.escape(w.encode()) for w in rewrite_paths if w
        )
        self.root_link = re.compile(rb'''(["'(=`]\s*)/(?!/|app/)(''' + words + rb''')(?=[/"'`?#).]|$)''')
        self.attr_link = re.compile(rb"""(\b(?:href|src|action)\s*=\s*["']?)/(?!/|app/)""")


APPS: list[AppRoute] = [
    AppRoute(
        "/app/workbench",
        WORKBENCH_TARGET,
        strip=True,
        rewrite=True,
        auth_kind="workbench",
    ),
    AppRoute(
        "/app/piweb",
        PIWEB_TARGET,
        strip=False,
        rewrite=False,
        auth_kind="piweb",
    ),
    AppRoute(
        "/app/health",
        MIBAND_TARGET,
        strip=True,
        rewrite=True,
        rewrite_paths=("tracks", "family", "football", "console", "api", "nutrition"),
        sub_routes=(("/nutrition", NUTRITION_TARGET),),
        auth_kind="health",
    ),
    AppRoute(
        "/app/nutrition",
        NUTRITION_TARGET,
        strip=True,
        rewrite=True,
        auth_kind="health_nutrition",
    ),
    AppRoute(
        "/app/proxypanel",
        PROXYPANEL_TARGET,
        strip=True,
        rewrite=True,
        backend_host=True,
        rewrite_paths=("topology", "integration"),
        sub_routes=(("/mihomo", MIHOMO_TARGET),),
        replace_rules=(
            (".href !== controller + '/')", ".href !== controller && new URL(profile.url).href !== controller + '/')"),
            (f"href === '{MIHOMO_REWRITE_ORIGIN}/')", "href.startsWith('{origin}{prefix}/mihomo'))"),
            (MIHOMO_REWRITE_ORIGIN, "{origin}{prefix}/mihomo"),
        ),
        auth_kind="mihomo",
    ),
    AppRoute(
        "/app/atlas-me",
        ATLAS_TARGET,
        strip=True,
        rewrite=True,
        backend_host=True,
        rewrite_paths=("js", "original.html", "original.css", "folio.html", "folio.css", "theme.css", "app.html", "mrmem.html", "mrmem.css"),
        auth_kind="none",
    ),
    AppRoute(
        "/app/fluxdown",
        FLUXDOWN_TARGET,
        strip=True,
        rewrite=True,
        backend_host=True,
        rewrite_paths=("rpc", "jsonrpc", "mcp", "ping", "ws", "events", "link"),
        replace_rules=(
            (
                '<meta charset="UTF-8" />',
                '<meta charset="UTF-8" /><script>try{if(!sessionStorage.getItem(\'fluxdown.web.token\')&&!localStorage.getItem(\'fluxdown.web.token\')){sessionStorage.setItem(\'fluxdown.web.token\',\'gateway\');}}catch(e){}</script>',
            ),
            ("${location.host}/rpc", "${location.host}{prefix}/rpc"),
            ("defaultPreload:`intent`", "defaultPreload:`intent`,basepath:`{prefix}`"),
        ),
        auth_kind="fluxdown",
    ),
    AppRoute(
        "/ow",
        OW_TARGET,
        strip=False,
        rewrite=False,
        backend_host=True,
        auth_kind="ow",
    ),
    AppRoute(
        "/app/desktop",
        DESKTOP_TARGET,
        strip=True,
        rewrite=False,
        backend_host=True,
        auth_kind="none",
    ),
    AppRoute(
        "/app/miband",
        MIBAND_TARGET,
        strip=True,
        rewrite=True,
        rewrite_paths=("tracks", "family", "football", "console", "api", "nutrition"),
        sub_routes=(("/nutrition", NUTRITION_TARGET),),
        auth_kind="health",
    ),
    AppRoute(
        "/_miband",
        MIBAND_TARGET,
        strip=True,
        rewrite=False,
        auth_kind="miband",
    ),
]


_SAFE_TASK_ID_RE = re.compile(r"^[A-Za-z0-9_-]{1,80}$")
_OPEN_TARGETS: dict[str, tuple[str, str, str]] = {
    "health": ("家庭健康 · 冰箱与饮食", "health", "/app/nutrition/"),
    "nutrition": ("家庭健康 · 冰箱与饮食", "health", "/app/nutrition/"),
    "pantry": ("家庭健康 · 冰箱保质期", "health", "/app/nutrition/"),
    "fridge": ("家庭健康 · 冰箱保质期", "health", "/app/nutrition/"),
    "timeline": ("健康与行为时间轴", "health/timeline", "/app/nutrition/"),
    "band": ("手环生理与睡眠", "health/band", "/app/nutrition/"),
    "sleep": ("手环生理与睡眠", "health/sleep", "/app/nutrition/"),
    "miband": ("手环准备度与健康看板", "miband", "/app/miband/"),
    "family": ("家庭健康档案", "family", "/app/miband/family"),
    "tracks": ("轨迹与地点地图", "tracks", "/app/miband/tracks"),
    "workbench": ("工作台", "workbench", "/app/workbench/"),
    "agent": ("主代理", "agent", "/app/piweb/chat"),
    "primary": ("主代理", "primary", "/app/piweb/chat"),
    "assistant": ("协作代理", "assistant", "/app/piweb/chat"),
    "proxy": ("旁路代理", "proxy", "/app/proxypanel/"),
    "arch": ("闭环架构", "arch", "/app/workbench/devices"),
    "atlas": ("记忆图谱", "atlas", "/app/atlas-me/"),
    "ow": ("MR 观察窗（OW）", "ow", OW_DEFAULT_PATH),
    "fluxdown": ("下载管理（FluxDown）", "fluxdown", "/app/fluxdown/"),
    "downloads": ("下载管理（FluxDown）", "fluxdown", "/app/fluxdown/"),
    "download": ("下载管理（FluxDown）", "fluxdown", "/app/fluxdown/"),
    "desktop": ("家里桌面 (noVNC)", "desktop", "/app/desktop/vnc.html?path=app/desktop/websockify&autoconnect=1&resize=scale"),
    "admin": ("外部管理面板", "admin", ADMIN_CONSOLE_URL),
    "gm": ("外部管理面板", "gm", ADMIN_CONSOLE_URL),
}
_HEALTH_OPEN_SUBS = {"dashboard", "timeline", "band", "sleep", "nutrition", "pantry"}
_AGENT_OPEN_SUBS = {"overview", "chat", "models", "usage", "diagnostics", "artifacts", "vault", "mounts"}
_WORKBENCH_OPEN_SUBS = {"calendar", "timeline", "projects"}
_FNOS_TS_ORIGIN = os.environ.get("HUB_FNOS_TS_ORIGIN", "https://198.51.100.10:8001").rstrip("/")
_FNOS_LAN_ORIGIN = os.environ.get("HUB_FNOS_LAN_ORIGIN", "https://192.0.2.10:8001").rstrip("/")
_HUB_TS_ORIGIN = os.environ.get("HUB_TS_ORIGIN", "http://198.51.100.10:8780").rstrip("/")
_HUB_LAN_ORIGIN = os.environ.get("HUB_LAN_ORIGIN", "http://192.0.2.10:8780").rstrip("/")
_FNOS_MOUNTED_PREFIXES = (
    "/app/workbench",
    "/app/piweb",
    "/app/nutrition",
    "/app/proxypanel",
    "/app/homehub-portal",
)


def _is_fnos_mounted_web_path(web_path: str) -> bool:
    clean = urlsplit((web_path or "").strip()).path
    return any(clean == p or clean.startswith(p + "/") for p in _FNOS_MOUNTED_PREFIXES)


def resolve_open_target(raw_subpath: str) -> tuple[str, str, str] | None:
    """Resolve an allowlisted /_hub/open/<target> subpath into (title, deep_path, web_path)."""
    parts = [p.strip() for p in raw_subpath.strip("/").split("/") if p.strip()]
    if not parts:
        return ("中枢 · 工作台", "workbench", "/app/workbench/")
    head = parts[0].lower()
    rest = parts[1:]
    if head in ("health", "nutrition", "pantry", "fridge"):
        if head == "health" and rest:
            sub = rest[0].lower()
            if sub in _HEALTH_OPEN_SUBS:
                return ("健康与行为时间轴", f"health/{sub}", "/app/nutrition/")
            return None
        return _OPEN_TARGETS[head]
    if head == "task" and rest and _SAFE_TASK_ID_RE.match(rest[0]):
        tid = rest[0]
        return ("工作台 · 任务详情", f"task/{tid}", f"/app/workbench/task/{tid}")
    if head == "workbench":
        if len(rest) >= 2 and rest[0].lower() == "task" and _SAFE_TASK_ID_RE.match(rest[1]):
            tid = rest[1]
            return ("工作台 · 任务详情", f"task/{tid}", f"/app/workbench/task/{tid}")
        if rest and rest[0].lower() in _WORKBENCH_OPEN_SUBS:
            sub = rest[0].lower()
            return (f"工作台 · {sub}", f"workbench/{sub}", f"/app/workbench/{sub}")
        if not rest:
            return _OPEN_TARGETS["workbench"]
        return None
    if head in ("agent", "primary", "assistant"):
        if rest and rest[0].lower() in _AGENT_OPEN_SUBS:
            sub = rest[0].lower()
            label = "协作代理" if head == "assistant" else "主代理"
            web_path = "/app/piweb/chat" if sub == "chat" else f"/app/piweb/manage?tab={sub}"
            return (f"{label} · {sub}", f"{head}/{sub}", web_path)
        if not rest:
            return _OPEN_TARGETS[head]
        return None
    if head in _OPEN_TARGETS and not rest:
        return _OPEN_TARGETS[head]
    return None


def _sanitize_next_path(raw_next: str | None) -> str:
    val = (raw_next or "").strip()
    if not val or not val.startswith("/") or val.startswith("//") or "\\" in val:
        return "/"
    if any(ch in val for ch in ("\r", "\n", "\x00")):
        return "/"
    parsed = urlsplit(val)
    if parsed.scheme or parsed.netloc:
        return "/"
    path_only = parsed.path
    if path_only in ("/_hub/auth", "/_hub/logout", "/_hub/auth/logout", "/_hub/login") or path_only.startswith("/_hub/qr/"):
        return "/"
    return val


def render_login_html(next_path: str = "/") -> bytes:
    """Render warm-paper / warm-ink dual-mode HTML login page with default mobile QR auth + token fallback."""
    safe_next = _sanitize_next_path(next_path)
    next_json = json.dumps(safe_next)
    body = f"""<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="color-scheme" content="light dark">
<title>中枢 · 登录</title>
<style>
  :root {{
    --bg: #F8F7F3;
    --card: #FFFFFF;
    --soft: #F1EFE8;
    --ink: #1D1D1C;
    --muted: #7D786E;
    --line: #E2DED3;
    --navy: #1F3A6B;
    --navy-soft: #E7EDF7;
    --ok: #2E6B47;
    --ok-soft: #E6F2EB;
    --vermilion: #C2492D;
    --vermilion-soft: #F6E5DE;
  }}
  @media (prefers-color-scheme: dark) {{
    :root:not([data-theme="light"]) {{
      --bg: #141311;
      --card: #1E1D1A;
      --soft: #282622;
      --ink: #F2EFE9;
      --muted: #A7A196;
      --line: #34312C;
      --navy: #7CA6E8;
      --navy-soft: #202B3D;
      --ok: #5BC27A;
      --ok-soft: #1B3023;
      --vermilion: #E57A62;
      --vermilion-soft: #38221D;
    }}
  }}
  :root[data-theme="dark"] {{
    --bg: #141311;
    --card: #1E1D1A;
    --soft: #282622;
    --ink: #F2EFE9;
    --muted: #A7A196;
    --line: #34312C;
    --navy: #7CA6E8;
    --navy-soft: #202B3D;
    --ok: #5BC27A;
    --ok-soft: #1B3023;
    --vermilion: #E57A62;
    --vermilion-soft: #38221D;
  }}
  * {{ box-sizing: border-box; }}
  body {{
    margin: 0;
    min-height: 100dvh;
    background: var(--bg);
    color: var(--ink);
    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "PingFang SC", "Noto Sans SC", sans-serif;
    display: flex;
    align-items: center;
    justify-content: center;
    padding: 20px;
  }}
  .card {{
    width: 100%;
    max-width: 420px;
    background: var(--card);
    border: 1px solid var(--line);
    border-radius: 16px;
    padding: 24px 22px;
    box-shadow: 0 4px 18px rgba(0,0,0,0.06);
  }}
  .top {{ display: flex; align-items: center; justify-content: space-between; margin-bottom: 14px; }}
  .brand {{ display: flex; align-items: center; gap: 10px; }}
  .seal {{
    width: 34px; height: 34px; border-radius: 9px;
    background: var(--navy); color: #fff; font-weight: 700; font-size: 16px;
    display: grid; place-items: center;
  }}
  :root[data-theme="dark"] .seal {{ color: #141311; }}
  @media (prefers-color-scheme: dark) {{ :root:not([data-theme="light"]) .seal {{ color: #141311; }} }}
  h1 {{ margin: 0; font-size: 18px; }}
  .tabs {{
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 6px;
    padding: 4px;
    background: var(--soft);
    border: 1px solid var(--line);
    border-radius: 11px;
    margin-bottom: 16px;
  }}
  .tab-btn {{
    border: 0;
    background: transparent;
    color: var(--muted);
    font-size: 13px;
    font-weight: 600;
    padding: 8px 10px;
    border-radius: 8px;
    cursor: pointer;
    transition: background 0.15s, color 0.15s;
  }}
  .tab-btn.active {{
    background: var(--card);
    color: var(--navy);
    box-shadow: 0 1px 4px rgba(0,0,0,0.08);
  }}
  .panel {{ display: none; }}
  .panel.active {{ display: block; }}
  .sub {{ margin: 0 0 14px; font-size: 13px; color: var(--muted); line-height: 1.55; }}
  .qr-stage {{
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 12px;
    padding: 14px 12px;
    border-radius: 14px;
    background: var(--soft);
    border: 1px solid var(--line);
  }}
  .qr-frame {{
    position: relative;
    width: 224px;
    height: 224px;
    padding: 10px;
    border-radius: 14px;
    background: #FFFFFF;
    border: 1px solid #E2DED3;
    box-shadow: 0 2px 10px rgba(0,0,0,0.08);
    display: flex;
    align-items: center;
    justify-content: center;
  }}
  .qr-box {{
    width: 100%;
    height: 100%;
    background: #FFFFFF;
    display: flex;
    align-items: center;
    justify-content: center;
  }}
  .qr-box svg {{
    width: 100%;
    height: 100%;
    display: block;
  }}
  .qr-mask {{
    position: absolute;
    inset: 0;
    border-radius: 14px;
    background: rgba(20, 19, 17, 0.82);
    color: #F2EFE9;
    display: none;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 10px;
    padding: 16px;
    text-align: center;
  }}
  .qr-mask.show {{ display: flex; }}
  .qr-mask-title {{ font-size: 13.5px; font-weight: 600; }}
  .qr-refresh-btn {{
    border: 0;
    border-radius: 9px;
    background: #7CA6E8;
    color: #141311;
    font-size: 13px;
    font-weight: 700;
    padding: 8px 16px;
    cursor: pointer;
  }}
  .qr-meta {{
    width: 100%;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
    padding: 9px 12px;
    border-radius: 10px;
    background: var(--card);
    border: 1px solid var(--line);
  }}
  .verify-label {{ font-size: 11.5px; color: var(--muted); }}
  .verify-code {{
    font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
    font-size: 20px;
    font-weight: 700;
    letter-spacing: 2px;
    color: var(--navy);
  }}
  .ttl-badge {{
    font-size: 12px;
    font-weight: 600;
    color: var(--muted);
    background: var(--soft);
    padding: 5px 9px;
    border-radius: 999px;
    white-space: nowrap;
  }}
  .qr-status {{
    width: 100%;
    font-size: 12.5px;
    text-align: center;
    padding: 8px 10px;
    border-radius: 9px;
    background: var(--navy-soft);
    color: var(--navy);
    font-weight: 500;
  }}
  .qr-status.ok {{ background: var(--ok-soft); color: var(--ok); }}
  .qr-status.err {{ background: var(--vermilion-soft); color: var(--vermilion); }}
  .qr-actions {{
    width: 100%;
    display: flex;
    justify-content: center;
  }}
  .link-btn {{
    border: 1px solid var(--line);
    background: var(--card);
    color: var(--muted);
    border-radius: 8px;
    padding: 5px 12px;
    font-size: 12px;
    cursor: pointer;
  }}
  .link-btn:hover {{ color: var(--ink); border-color: var(--navy); }}
  label {{ display: block; font-size: 12.5px; font-weight: 600; margin-bottom: 6px; }}
  input {{
    width: 100%; padding: 11px 12px; font-size: 14px;
    border-radius: 10px; border: 1px solid var(--line);
    background: var(--soft); color: var(--ink); outline: none;
  }}
  input:focus {{ border-color: var(--navy); }}
  .btn {{
    width: 100%; margin-top: 14px; padding: 12px 16px;
    border: 0; border-radius: 10px; background: var(--navy); color: #fff;
    font-size: 14.5px; font-weight: 600; cursor: pointer;
  }}
  :root[data-theme="dark"] .btn {{ color: #141311; }}
  @media (prefers-color-scheme: dark) {{ :root:not([data-theme="light"]) .btn {{ color: #141311; }} }}
  .btn:disabled {{ opacity: 0.6; cursor: wait; }}
  .toggle {{
    border: 1px solid var(--line); background: var(--soft); color: var(--muted);
    border-radius: 8px; padding: 4px 9px; font-size: 11.5px; cursor: pointer;
  }}
  .err {{
    margin-top: 12px; padding: 9px 11px; border-radius: 9px;
    background: var(--vermilion-soft); color: var(--vermilion);
    font-size: 12.5px; display: none;
  }}
  .err.show {{ display: block; }}
  .foot {{ margin-top: 14px; font-size: 11.5px; color: var(--muted); line-height: 1.5; }}
</style>
</head>
<body>
  <main class="card">
    <div class="top">
      <div class="brand">
        <div class="seal" aria-hidden="true">枢</div>
        <h1>中枢网关 · 登录</h1>
      </div>
      <button class="toggle" id="theme-toggle" type="button">深/浅</button>
    </div>
    <div class="tabs" role="tablist" aria-label="登录方式">
      <button class="tab-btn active" id="tab-qr" type="button" role="tab" aria-selected="true">手机中枢扫码登录</button>
      <button class="tab-btn" id="tab-token" type="button" role="tab" aria-selected="false">使用管理员令牌登录</button>
    </div>

    <section class="panel active" id="panel-qr" role="tabpanel" aria-labelledby="tab-qr">
      <p class="sub">打开手机「中枢」App 点击顶栏扫一扫，核对下方 6 位核对码后确认授权，即可免贴令牌登录 30 天。</p>
      <div class="qr-stage">
        <div class="qr-frame">
          <div class="qr-box" id="qr-box" aria-label="扫码登录二维码"></div>
          <div class="qr-mask" id="qr-mask">
            <div class="qr-mask-title" id="qr-mask-title">二维码已过期</div>
            <button class="qr-refresh-btn" id="qr-refresh-btn" type="button">刷新二维码</button>
          </div>
        </div>
        <div class="qr-meta">
          <div>
            <div class="verify-label">安全核对码</div>
            <div class="verify-code" id="qr-verify-code">--- ---</div>
          </div>
          <div class="ttl-badge" id="qr-ttl">准备中…</div>
        </div>
        <div class="qr-status" id="qr-status" role="status">正在向中枢网关申请一次性二维码…</div>
        <div class="qr-actions">
          <button class="link-btn" id="qr-manual-refresh" type="button">手动刷新二维码</button>
        </div>
      </div>
    </section>

    <section class="panel" id="panel-token" role="tabpanel" aria-labelledby="tab-token">
      <p class="sub">输入 Owner Token 建立安全会话 Cookie，登录后将直达 HomeHub 统一门户与站内全部应用。</p>
      <form id="login-form" autocomplete="off">
        <label for="token-input">Owner Token</label>
        <input id="token-input" name="token" type="password" placeholder="粘贴管理员令牌" required>
        <button class="btn" id="submit-btn" type="submit">验证并进入</button>
        <div class="err" id="err-box" role="alert"></div>
      </form>
    </section>
    <p class="foot">仅限局域网与 Tailscale 白名单访问；API / Bearer 客户端仍保持 JSON 鉴权。</p>
  </main>
<script>
(function(){{
  var THEME_KEY = "homehub_portal_theme";
  var root = document.documentElement;
  var urlTheme = (new URLSearchParams(window.location.search).get("theme") || "").toLowerCase();
  var saved = localStorage.getItem(THEME_KEY);
  var initialTheme = (urlTheme === "light" || urlTheme === "dark") ? urlTheme : saved;
  if (initialTheme === "light" || initialTheme === "dark") root.setAttribute("data-theme", initialTheme);
  document.getElementById("theme-toggle").addEventListener("click", function() {{
    var isDark = root.getAttribute("data-theme") === "dark" ||
      (!root.getAttribute("data-theme") && window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)").matches);
    var next = isDark ? "light" : "dark";
    root.setAttribute("data-theme", next);
    localStorage.setItem(THEME_KEY, next);
  }});

  /* Pure-JS ISO/IEC 18004 QR Code encoder (Byte mode, EC Level M, Versions 1-10) */
  var QR = (function() {{
    var TOTAL_CW = [0, 26, 44, 70, 100, 134, 172, 196, 242, 292, 346];
    var EC_PER_BLK = [0, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26];
    var NUM_BLK = [0, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5];
    var ALIGN = [[], [], [6, 18], [6, 22], [6, 26], [6, 30], [6, 34], [6, 22, 38], [6, 24, 42], [6, 26, 46], [6, 28, 50]];
    var GF_EXP = new Uint8Array(512);
    var GF_LOG = new Uint8Array(256);
    for (var x = 1, i = 0; i < 255; i++) {{
      GF_EXP[i] = x;
      GF_LOG[x] = i;
      x <<= 1;
      if (x & 0x100) x ^= 0x11D;
    }}
    for (var j = 255; j < 512; j++) GF_EXP[j] = GF_EXP[j - 255];

    function gfMul(a, b) {{
      return (a === 0 || b === 0) ? 0 : GF_EXP[GF_LOG[a] + GF_LOG[b]];
    }}
    function rsPoly(deg) {{
      var p = [1];
      for (var d = 0; d < deg; d++) {{
        var next = new Array(p.length + 1).fill(0);
        var root = GF_EXP[d];
        for (var k = 0; k < p.length; k++) {{
          next[k] ^= p[k];
          next[k + 1] ^= gfMul(p[k], root);
        }}
        p = next;
      }}
      return p;
    }}
    function rsRemainder(data, ecLen) {{
      var gen = rsPoly(ecLen);
      var rem = new Uint8Array(ecLen);
      for (var i = 0; i < data.length; i++) {{
        var factor = data[i] ^ rem[0];
        for (var j = 0; j < ecLen - 1; j++) rem[j] = rem[j + 1];
        rem[ecLen - 1] = 0;
        if (factor !== 0) {{
          for (var k = 0; k < ecLen; k++) rem[k] ^= gfMul(gen[k + 1], factor);
        }}
      }}
      return rem;
    }}
    function utf8Bytes(str) {{
      if (typeof TextEncoder !== "undefined") return Array.from(new TextEncoder().encode(str));
      var out = [];
      for (var i = 0; i < str.length; i++) {{
        var c = str.charCodeAt(i);
        if (c < 0x80) out.push(c);
        else if (c < 0x800) out.push(0xC0 | (c >> 6), 0x80 | (c & 0x3F));
        else out.push(0xE0 | (c >> 12), 0x80 | ((c >> 6) & 0x3F), 0x80 | (c & 0x3F));
      }}
      return out;
    }}
    function encodeMatrix(text) {{
      var bytes = utf8Bytes(text);
      var ver = 0;
      for (var v = 1; v <= 10; v++) {{
        var dataCap = TOTAL_CW[v] - EC_PER_BLK[v] * NUM_BLK[v];
        var hdrBits = v <= 9 ? 12 : 20;
        if (hdrBits + bytes.length * 8 <= dataCap * 8) {{ ver = v; break; }}
      }}
      if (!ver) throw new Error("QR payload too long");

      var totalCw = TOTAL_CW[ver];
      var ecLen = EC_PER_BLK[ver];
      var numBlk = NUM_BLK[ver];
      var dataCw = totalCw - ecLen * numBlk;

      var bits = [];
      function pushBits(val, len) {{
        for (var b = len - 1; b >= 0; b--) bits.push((val >>> b) & 1);
      }}
      pushBits(4, 4); /* Byte mode */
      pushBits(bytes.length, ver <= 9 ? 8 : 16);
      for (var i = 0; i < bytes.length; i++) pushBits(bytes[i], 8);
      var capBits = dataCw * 8;
      var term = Math.min(4, capBits - bits.length);
      for (var t = 0; t < term; t++) bits.push(0);
      while (bits.length % 8 !== 0) bits.push(0);
      var padIdx = 0;
      while (bits.length < capBits) {{
        pushBits((padIdx++ & 1) ? 0x11 : 0xEC, 8);
      }}
      var dataBytes = new Uint8Array(dataCw);
      for (var bi = 0; bi < dataCw; bi++) {{
        var bv = 0;
        for (var k = 0; k < 8; k++) bv = (bv << 1) | bits[bi * 8 + k];
        dataBytes[bi] = bv;
      }}

      var shortTotal = Math.floor(totalCw / numBlk);
      var numLong = totalCw % numBlk;
      var numShort = numBlk - numLong;
      var shortData = shortTotal - ecLen;
      var blocks = [];
      var ecs = [];
      var offset = 0;
      for (var blk = 0; blk < numBlk; blk++) {{
        var bLen = blk < numShort ? shortData : shortData + 1;
        var slice = dataBytes.slice(offset, offset + bLen);
        offset += bLen;
        blocks.push(slice);
        ecs.push(rsRemainder(slice, ecLen));
      }}
      var codewords = [];
      var maxDataLen = shortData + (numLong > 0 ? 1 : 0);
      for (var di = 0; di < maxDataLen; di++) {{
        for (var b1 = 0; b1 < numBlk; b1++) {{
          if (di < blocks[b1].length) codewords.push(blocks[b1][di]);
        }}
      }}
      for (var ei = 0; ei < ecLen; ei++) {{
        for (var b2 = 0; b2 < numBlk; b2++) codewords.push(ecs[b2][ei]);
      }}

      var size = ver * 4 + 17;
      var mod = [];
      var isFn = [];
      for (var r = 0; r < size; r++) {{
        mod.push(new Uint8Array(size));
        isFn.push(new Uint8Array(size));
      }}
      function setFn(r, c, dark) {{
        if (r < 0 || c < 0 || r >= size || c >= size) return;
        mod[r][c] = dark ? 1 : 0;
        isFn[r][c] = 1;
      }}
      function drawFinder(cr, cc) {{
        for (var dr = -4; dr <= 4; dr++) {{
          for (var dc = -4; dc <= 4; dc++) {{
            var dist = Math.max(Math.abs(dr), Math.abs(dc));
            var dark = (dist !== 2 && dist !== 4);
            setFn(cr + dr, cc + dc, dark);
          }}
        }}
      }}
      drawFinder(3, 3);
      drawFinder(3, size - 4);
      drawFinder(size - 4, 3);
      for (var ti = 0; ti < size; ti++) {{
        if (!isFn[6][ti]) setFn(6, ti, (ti & 1) === 0);
        if (!isFn[ti][6]) setFn(ti, 6, (ti & 1) === 0);
      }}
      var al = ALIGN[ver];
      for (var ai = 0; ai < al.length; ai++) {{
        for (var aj = 0; aj < al.length; aj++) {{
          var ar = al[ai], ac = al[aj];
          if ((ai === 0 && aj === 0) || (ai === 0 && aj === al.length - 1) || (ai === al.length - 1 && aj === 0)) continue;
          for (var dr2 = -2; dr2 <= 2; dr2++) {{
            for (var dc2 = -2; dc2 <= 2; dc2++) {{
              setFn(ar + dr2, ac + dc2, Math.max(Math.abs(dr2), Math.abs(dc2)) !== 1);
            }}
          }}
        }}
      }}
      /* Reserve format & version info areas */
      for (var fi = 0; fi <= 8; fi++) {{
        if (fi !== 6) {{ setFn(8, fi, false); setFn(fi, 8, false); }}
      }}
      for (var fi2 = 0; fi2 < 8; fi2++) {{
        setFn(8, size - 1 - fi2, false);
        setFn(size - 1 - fi2, 8, false);
      }}
      setFn(size - 8, 8, true);
      if (ver >= 7) {{
        var vRem = ver;
        for (var vb = 0; vb < 12; vb++) vRem = (vRem << 1) ^ ((vRem >>> 11) * 0x1F25);
        var vBits = (ver << 12) | vRem;
        for (var vi = 0; vi < 18; vi++) {{
          var vDark = ((vBits >>> vi) & 1) !== 0;
          var vr = Math.floor(vi / 3), vc = size - 11 + (vi % 3);
          setFn(vr, vc, vDark);
          setFn(vc, vr, vDark);
        }}
      }}

      /* Place data bits in zigzag */
      var bitIdx = 0;
      var totalBits = codewords.length * 8;
      for (var right = size - 1; right >= 1; right -= 2) {{
        if (right === 6) right = 5;
        var upward = (((right + 1) & 2) === 0);
        for (var step = 0; step < size; step++) {{
          var row = upward ? (size - 1 - step) : step;
          for (var dx = 0; dx < 2; dx++) {{
            var col = right - dx;
            if (!isFn[row][col]) {{
              var bit = 0;
              if (bitIdx < totalBits) {{
                bit = (codewords[bitIdx >>> 3] >>> (7 - (bitIdx & 7))) & 1;
              }}
              mod[row][col] = bit;
              bitIdx++;
            }}
          }}
        }}
      }}

      function writeFormat(m, mask) {{
        /* EC Level M indicator = 00 */
        var data = mask & 7;
        var rem = data;
        for (var i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
        var fmt = ((data << 10) | rem) ^ 0x5412;
        var coords1 = [
          [8,0],[8,1],[8,2],[8,3],[8,4],[8,5],[8,7],[8,8],
          [7,8],[5,8],[4,8],[3,8],[2,8],[1,8],[0,8]
        ];
        for (var k = 0; k < 15; k++) {{
          var dark = ((fmt >>> (14 - k)) & 1) !== 0 ? 1 : 0;
          m[coords1[k][0]][coords1[k][1]] = dark;
          if (k < 7) m[size - 1 - k][8] = dark;
          else m[8][size - 15 + k] = dark;
        }}
        m[size - 8][8] = 1;
      }}
      function maskBit(mask, r, c) {{
        switch (mask) {{
          case 0: return ((r + c) & 1) === 0;
          case 1: return (r & 1) === 0;
          case 2: return (c % 3) === 0;
          case 3: return ((r + c) % 3) === 0;
          case 4: return (((r >> 1) + Math.floor(c / 3)) & 1) === 0;
          case 5: return ((r * c) % 2 + (r * c) % 3) === 0;
          case 6: return ((((r * c) % 2) + ((r * c) % 3)) & 1) === 0;
          default: return ((((r + c) % 2) + ((r * c) % 3)) & 1) === 0;
        }}
      }}
      function penalty(m) {{
        var score = 0, darkCount = 0;
        for (var r = 0; r < size; r++) {{
          var runR = 1, runC = 1;
          for (var c = 0; c < size; c++) {{
            if (m[r][c]) darkCount++;
            if (c > 0) {{
              if (m[r][c] === m[r][c - 1]) {{ runR++; if (runR === 5) score += 3; else if (runR > 5) score += 1; }}
              else runR = 1;
              if (m[c][r] === m[c - 1][r]) {{ runC++; if (runC === 5) score += 3; else if (runC > 5) score += 1; }}
              else runC = 1;
            }}
            if (r < size - 1 && c < size - 1) {{
              var v = m[r][c];
              if (v === m[r][c + 1] && v === m[r + 1][c] && v === m[r + 1][c + 1]) score += 3;
            }}
          }}
        }}
        var pct = Math.abs(darkCount * 20 - size * size * 10);
        score += Math.floor(pct / (size * size)) * 10;
        return score;
      }}

      var bestMask = 0, bestScore = 1e9, bestMod = null;
      for (var mask = 0; mask < 8; mask++) {{
        var cand = [];
        for (var r2 = 0; r2 < size; r2++) {{
          var rowArr = new Uint8Array(size);
          for (var c2 = 0; c2 < size; c2++) {{
            rowArr[c2] = isFn[r2][c2] ? mod[r2][c2] : (mod[r2][c2] ^ (maskBit(mask, r2, c2) ? 1 : 0));
          }}
          cand.push(rowArr);
        }}
        writeFormat(cand, mask);
        var sc = penalty(cand);
        if (sc < bestScore) {{ bestScore = sc; bestMask = mask; bestMod = cand; }}
      }}
      return bestMod;
    }}
    function toSvg(text, quiet) {{
      var q = typeof quiet === "number" ? quiet : 4;
      var m = encodeMatrix(text);
      var n = m.length;
      var dim = n + q * 2;
      var paths = [];
      for (var r = 0; r < n; r++) {{
        var c = 0;
        while (c < n) {{
          if (!m[r][c]) {{ c++; continue; }}
          var start = c;
          while (c < n && m[r][c]) c++;
          paths.push("M" + (start + q) + "," + (r + q) + "h" + (c - start) + "v1h-" + (c - start) + "z");
        }}
      }}
      return '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ' + dim + ' ' + dim + '" shape-rendering="crispEdges">' +
        '<rect width="' + dim + '" height="' + dim + '" fill="#FFFFFF"/>' +
        '<path d="' + paths.join("") + '" fill="#111111"/></svg>';
    }}
    return {{ encodeMatrix: encodeMatrix, toSvg: toSvg }};
  }})();
  window.__zhongshuQr = QR;

  var fallbackNext = {next_json};
  var qs = new URLSearchParams(window.location.search);
  var rawNext = qs.get("next") || fallbackNext;
  var safeNext = (rawNext && rawNext.charAt(0) === "/" && rawNext.indexOf("//") !== 0 && rawNext.indexOf("\\\\") === -1) ? rawNext : "/";

  var tabQr = document.getElementById("tab-qr");
  var tabToken = document.getElementById("tab-token");
  var panelQr = document.getElementById("panel-qr");
  var panelToken = document.getElementById("panel-token");
  var qrBox = document.getElementById("qr-box");
  var qrMask = document.getElementById("qr-mask");
  var qrMaskTitle = document.getElementById("qr-mask-title");
  var qrRefreshBtn = document.getElementById("qr-refresh-btn");
  var qrManualRefresh = document.getElementById("qr-manual-refresh");
  var qrVerify = document.getElementById("qr-verify-code");
  var qrTtl = document.getElementById("qr-ttl");
  var qrStatus = document.getElementById("qr-status");

  var activeMode = "qr";
  var currentCode = "";
  var expiresAtMs = 0;
  var pollTimer = null;
  var tickTimer = null;
  var qrInFlight = false;

  function stopQrTimers() {{
    if (pollTimer) {{ clearInterval(pollTimer); pollTimer = null; }}
    if (tickTimer) {{ clearInterval(tickTimer); tickTimer = null; }}
  }}
  function setQrStatus(msg, kind) {{
    qrStatus.textContent = msg;
    qrStatus.className = "qr-status" + (kind ? " " + kind : "");
  }}
  function showQrExpired(title, statusMsg) {{
    stopQrTimers();
    currentCode = "";
    qrTtl.textContent = "已失效";
    qrMaskTitle.textContent = title || "二维码已过期";
    qrMask.classList.add("show");
    setQrStatus(statusMsg || "二维码已过期，请点击刷新重新生成", "err");
  }}
  function updateCountdown() {{
    if (!expiresAtMs) return;
    var rem = Math.max(0, Math.ceil((expiresAtMs - Date.now()) / 1000));
    qrTtl.textContent = rem > 0 ? ("剩余 " + rem + " 秒") : "已过期";
    if (rem <= 0) {{
      showQrExpired("二维码已过期", "二维码已过期，请点击「刷新二维码」");
    }}
  }}
  function pollQrOnce() {{
    if (!currentCode || activeMode !== "qr") return;
    var code = currentCode;
    fetch("/_hub/qr/poll?code=" + encodeURIComponent(code) + "&next=" + encodeURIComponent(safeNext), {{
      method: "GET",
      credentials: "same-origin",
      cache: "no-store",
      headers: {{ "Accept": "application/json" }}
    }}).then(function(res) {{
      return res.json().catch(function() {{ return {{ ok: false }}; }}).then(function(data) {{
        return {{ status: res.status, data: data }};
      }});
    }}).then(function(out) {{
      if (code !== currentCode) return;
      var d = out.data || {{}};
      if (d.status === "authenticated") {{
        stopQrTimers();
        qrMask.classList.remove("show");
        qrTtl.textContent = "已授权";
        setQrStatus("手机已确认授权，正在进入中枢…", "ok");
        var dest = (d.redirect && d.redirect.charAt(0) === "/" && d.redirect.indexOf("//") !== 0) ? d.redirect : safeNext;
        window.location.replace(dest);
        return;
      }}
      if (d.status === "rejected") {{
        showQrExpired("手机端已拒绝登录", d.message || "手机端已拒绝本次登录请求，可刷新重新扫码");
        return;
      }}
      if (d.status === "expired" || out.status === 410 || out.status === 404) {{
        showQrExpired("二维码已过期", d.message || "二维码已失效，请点击刷新二维码");
        return;
      }}
      if (out.status === 403 || out.status === 429) {{
        showQrExpired("会话受限", d.message || "请刷新二维码后重试");
        return;
      }}
      if (typeof d.expires_in === "number") {{
        expiresAtMs = Date.now() + d.expires_in * 1000;
        updateCountdown();
      }}
    }}).catch(function() {{
      if (code === currentCode) setQrStatus("网络暂时波动，正在重试连接中枢网关…", "");
    }});
  }}
  function startQrLogin() {{
    if (qrInFlight) return;
    qrInFlight = true;
    stopQrTimers();
    currentCode = "";
    qrMask.classList.remove("show");
    qrVerify.textContent = "--- ---";
    qrTtl.textContent = "生成中…";
    setQrStatus("正在生成一次性安全二维码…", "");
    fetch("/_hub/qr/start", {{
      method: "POST",
      credentials: "same-origin",
      cache: "no-store",
      headers: {{ "Content-Type": "application/json", "Accept": "application/json" }},
      body: JSON.stringify({{ next: safeNext }})
    }}).then(function(res) {{
      return res.json().catch(function() {{ return {{ ok: false }}; }}).then(function(data) {{
        return {{ status: res.status, data: data }};
      }});
    }}).then(function(out) {{
      var d = out.data || {{}};
      if (out.status < 200 || out.status >= 300 || !d.ok || !d.code || !d.qr_payload) {{
        showQrExpired("生成失败", d.message || ("申请二维码失败（HTTP " + out.status + "）"));
        return;
      }}
      currentCode = d.code;
      qrVerify.textContent = d.verify_code || "--- ---";
      qrBox.innerHTML = QR.toSvg(d.qr_payload, 4);
      expiresAtMs = Date.now() + (Number(d.expires_in) || 120) * 1000;
      updateCountdown();
      setQrStatus("等待手机「中枢」扫码并核对验证码确认…", "");
      tickTimer = setInterval(updateCountdown, 1000);
      pollTimer = setInterval(pollQrOnce, 2000);
    }}).catch(function() {{
      showQrExpired("连接失败", "无法连接中枢网关，请检查网络后刷新二维码");
    }}).finally(function() {{
      qrInFlight = false;
    }});
  }}

  function switchTab(mode) {{
    activeMode = mode;
    var isQr = mode === "qr";
    tabQr.classList.toggle("active", isQr);
    tabQr.setAttribute("aria-selected", isQr ? "true" : "false");
    tabToken.classList.toggle("active", !isQr);
    tabToken.setAttribute("aria-selected", !isQr ? "true" : "false");
    panelQr.classList.toggle("active", isQr);
    panelToken.classList.toggle("active", !isQr);
    if (isQr) {{
      if (!currentCode || Date.now() >= expiresAtMs) startQrLogin();
      else if (!pollTimer) {{
        tickTimer = setInterval(updateCountdown, 1000);
        pollTimer = setInterval(pollQrOnce, 2000);
      }}
    }} else {{
      stopQrTimers();
      setTimeout(function() {{ input.focus(); }}, 30);
    }}
  }}
  tabQr.addEventListener("click", function() {{ switchTab("qr"); }});
  tabToken.addEventListener("click", function() {{ switchTab("token"); }});
  qrRefreshBtn.addEventListener("click", startQrLogin);
  qrManualRefresh.addEventListener("click", startQrLogin);
  window.addEventListener("beforeunload", stopQrTimers);

  var form = document.getElementById("login-form");
  var input = document.getElementById("token-input");
  var btn = document.getElementById("submit-btn");
  var errBox = document.getElementById("err-box");

  form.addEventListener("submit", function(ev) {{
    ev.preventDefault();
    var token = (input.value || "").trim();
    if (!token) return;
    errBox.classList.remove("show");
    btn.disabled = true;
    btn.textContent = "验证中…";
    fetch("/_hub/auth", {{
      method: "POST",
      credentials: "same-origin",
      headers: {{ "Content-Type": "application/json", "Accept": "application/json" }},
      body: JSON.stringify({{ token: token }})
    }}).then(function(res) {{
      return res.json().catch(function() {{ return {{ ok: false }}; }}).then(function(data) {{
        return {{ status: res.status, data: data }};
      }});
    }}).then(function(out) {{
      if (out.status >= 200 && out.status < 300 && out.data && out.data.ok) {{
        window.location.replace(safeNext);
        return;
      }}
      errBox.textContent = (out.data && out.data.message) ? out.data.message : ("登录失败（HTTP " + out.status + "）");
      errBox.classList.add("show");
    }}).catch(function() {{
      errBox.textContent = "无法连接中枢网关，请检查网络后重试。";
      errBox.classList.add("show");
    }}).finally(function() {{
      btn.disabled = false;
      btn.textContent = "验证并进入";
    }});
  }});

  startQrLogin();
}})();
</script>
</body>
</html>"""
    return body.encode("utf-8")


def _load_portal_html() -> bytes:
    try:
        with open(PORTAL_HTML_FILE, "rb") as f:
            return f.read()
    except OSError:
        return (
            b'<!doctype html><html lang="zh-CN"><head><meta charset="utf-8"><title>HomeHub</title></head>'
            b'<body style="background:#F8F7F3;color:#1D1D1C;font-family:sans-serif;padding:24px">'
            b'<h1>HomeHub \xe7\xbb\x9f\xe4\xb8\x80\xe9\x97\xa8\xe6\x88\xb7</h1>'
            b'<p><a href="/app/workbench/">\xe5\xb7\xa5\xe4\xbd\x9c\xe5\x8f\xb0</a> | '
            b'<a href="/app/piweb/chat">\xe5\xaf\xb9\xe8\xaf\x9d\xe6\x8e\xa7\xe5\x88\xb6\xe5\x8f\xb0</a></p></body></html>'
        )


def render_open_bridge_html(title: str, deep_path: str, web_path: str) -> bytes:
    """Render a zero-secret HTML bridge page that launches the Zhongshu Android app or web entry."""
    safe_title = html.escape(title)
    scheme_url = f"zhongshu://{deep_path}"
    intent_url = f"intent://{deep_path}#Intent;scheme=zhongshu;package=com.jason.homehub;end"
    safe_scheme = html.escape(scheme_url, quote=True)
    safe_intent = html.escape(intent_url, quote=True)
    clean_web = (web_path or "").strip()
    is_external_web = clean_web.startswith("http://") or clean_web.startswith("https://")
    if is_external_web:
        ext_url = html.escape(clean_web, quote=True)
        fallback_links = (
            '<div class="alt" id="web-links">'
            f'<a class="sec web-primary" id="web-primary-btn" href="{ext_url}" rel="noopener noreferrer">网页直接打开</a>'
            "</div>"
        )
    elif clean_web:
        rel_url = html.escape(clean_web, quote=True)
        if _is_fnos_mounted_web_path(clean_web):
            ts_url = html.escape(f"{_FNOS_TS_ORIGIN}{clean_web}", quote=True)
            lan_url = html.escape(f"{_FNOS_LAN_ORIGIN}{clean_web}", quote=True)
            fallback_links = (
                '<div class="alt" id="web-links">'
                f'<a class="sec web-primary" id="web-primary-btn" href="{rel_url}">当前入口网页打开</a>'
                f'<a class="sec" href="{ts_url}">飞牛网页打开（Tailscale）</a>'
                f'<a class="sec" href="{lan_url}">飞牛网页打开（局域网）</a>'
                "</div>"
            )
        else:
            ts_url = html.escape(f"{_HUB_TS_ORIGIN}{clean_web}", quote=True)
            lan_url = html.escape(f"{_HUB_LAN_ORIGIN}{clean_web}", quote=True)
            fallback_links = (
                '<div class="alt" id="web-links">'
                f'<a class="sec web-primary" id="web-primary-btn" href="{rel_url}">当前入口网页打开</a>'
                f'<a class="sec" href="{ts_url}">中枢网页打开（Tailscale :8780）</a>'
                f'<a class="sec" href="{lan_url}">中枢网页打开（局域网 :8780）</a>'
                "</div>"
            )
    else:
        fallback_links = (
            '<div class="alt" id="web-links">'
            '<div class="empty-fallback">该模块暂无独立网页直达入口，请使用手机「中枢」App 打开或前往 HomeHub 统一门户。</div>'
            '<a class="sec web-primary" id="web-primary-btn" href="/">前往 HomeHub 统一门户</a>'
            "</div>"
        )
    body = f"""<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="color-scheme" content="light dark">
<title>中枢 · {safe_title}</title>
<style>
  :root {{
    --bg: #F8F7F3; --card: #FFFFFF; --soft: #F3F1EA; --ink: #1D1D1C;
    --muted: #64625B; --subtle: #8A877E; --line: #E4E1D8; --navy: #1F3A6B; --navy-soft: #E7EDF7;
  }}
  @media (prefers-color-scheme: dark) {{
    :root {{
      --bg: #141311; --card: #1D1B18; --soft: #26231F; --ink: #F2EFE8;
      --muted: #A6A095; --subtle: #8A8479; --line: #322E28; --navy: #7FA4E0; --navy-soft: #1E2A3D;
    }}
  }}
  body {{ margin:0; font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,"PingFang SC","Noto Sans SC",sans-serif; background:var(--bg); color:var(--ink); display:flex; min-height:100dvh; align-items:center; justify-content:center; padding:20px; box-sizing:border-box; }}
  .card {{ width:100%; max-width:410px; background:var(--card); border:1px solid var(--line); border-radius:16px; padding:24px 20px; box-shadow:0 4px 18px rgba(0,0,0,.05); }}
  .badge {{ display:inline-block; font-size:12px; color:var(--navy); background:var(--navy-soft); padding:4px 10px; border-radius:999px; font-weight:600; }}
  h1 {{ margin:12px 0 6px; font-size:20px; line-height:1.35; }}
  p {{ margin:0 0 18px; font-size:13px; color:var(--muted); line-height:1.6; }}
  .actions-stack {{ display:flex; flex-direction:column; }}
  .btn {{ display:block; text-align:center; text-decoration:none; background:var(--navy); color:#FFFFFF; font-weight:600; font-size:15px; padding:13px 16px; border-radius:11px; }}
  @media (prefers-color-scheme: dark) {{ .btn {{ color:#141311; }} }}
  .sub {{ display:block; text-align:center; margin-top:10px; font-size:12.5px; color:var(--navy); text-decoration:none; padding:6px; }}
  .alt {{ display:flex; flex-direction:column; gap:8px; margin-top:16px; padding-top:14px; border-top:1px solid var(--line); }}
  .sec {{ display:block; text-align:center; text-decoration:none; background:var(--soft); color:var(--ink); font-size:13px; font-weight:500; padding:10px 12px; border-radius:9px; }}
  .empty-fallback {{ font-size:12.5px; color:var(--muted); background:var(--soft); padding:10px 12px; border-radius:9px; line-height:1.5; }}
  .tip {{ margin-top:14px; font-size:11.5px; color:var(--subtle); line-height:1.5; }}
  .desktop-mode #web-links {{ order:1; margin-top:0; padding-top:0; border-top:0; }}
  .desktop-mode #app-links {{ order:2; margin-top:16px; padding-top:14px; border-top:1px solid var(--line); }}
  .desktop-mode #web-primary-btn {{ background:var(--navy); color:#FFFFFF; font-weight:600; font-size:15px; padding:13px 16px; border-radius:11px; }}
  @media (prefers-color-scheme: dark) {{ .desktop-mode #web-primary-btn {{ color:#141311; }} }}
  .desktop-mode #open-btn {{ background:var(--soft); color:var(--muted); font-weight:500; font-size:13px; padding:10px 12px; border-radius:9px; }}
</style>
</head>
<body>
  <main class="card" id="bridge-card">
    <span class="badge" id="bridge-badge">中枢 App 直达</span>
    <h1>{safe_title}</h1>
    <p id="hint">正在尝试拉起手机上的「中枢」App；如果浏览器拦截了自动跳转，点下方按钮即可直达。</p>
    <div class="actions-stack">
      <div id="app-links">
        <a class="btn" id="open-btn" href="{safe_intent}">打开「中枢」</a>
        <a class="sub" href="{safe_scheme}">备用拉起：{safe_scheme}</a>
      </div>
      {fallback_links}
    </div>
    <p class="tip">提示：在手机「应用信息 → 中枢 → 默认打开」勾选支持链接后，点击推送将免浏览器直接进页。</p>
  </main>
<script>
(function(){{
  var ua = navigator.userAgent || "";
  var schemeUrl = {json.dumps(scheme_url)};
  if (/Android/i.test(ua)) {{
    try {{ window.location.href = schemeUrl; }} catch (e) {{}}
  }} else {{
    var card = document.getElementById("bridge-card");
    if (card) card.classList.add("desktop-mode");
    var badge = document.getElementById("bridge-badge");
    if (badge) badge.textContent = "HomeHub 网页直达";
    var hint = document.getElementById("hint");
    if (hint) hint.textContent = "当前为非安卓设备，已将网页打开入口置于首位；如需在手机端直达，请使用下方「中枢」入口。";
  }}
}})();
</script>
</body>
</html>"""
    return body.encode("utf-8")


def _match_app(path: str) -> AppRoute | None:
    for app in APPS:
        if path == app.prefix or path.startswith(app.prefix + "/") or path.startswith(app.prefix + "?"):
            return app
    return None


class HubHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.0"

    def log_message(self, fmt: str, *args: Any) -> None:
        # Never log auth headers, tokens, or request bodies
        pass

    def _send_json(self, status: int, payload: dict[str, Any], extra_headers: list[tuple[str, str]] | None = None) -> None:
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(data)))
        for k, v in (extra_headers or []):
            self.send_header(k, v)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(data)

    def _check_client(self) -> bool:
        ip = self.client_address[0] if self.client_address else ""
        if not _is_allowed_ip(ip):
            self._send_json(403, {"ok": False, "code": "FORBIDDEN_NETWORK"})
            return False
        return True

    def _authenticate_bearer(self) -> str:
        """Strictly verifies Authorization: Bearer <owner_token> (never accepts session cookies)."""
        auth = (self.headers.get("Authorization") or "").strip()
        if auth.lower().startswith("bearer "):
            tok = auth[7:].strip()
            if _probe_owner_token(tok):
                return tok
        return ""

    def _authenticate(self) -> str:
        """Returns verified owner_token or empty string."""
        tok = self._authenticate_bearer()
        if tok:
            return tok
        return _lookup_session(self.headers.get("Cookie") or "")

    def _check_optional_same_origin(self) -> bool:
        sec_fetch_site = (self.headers.get("Sec-Fetch-Site") or "").strip().lower()
        if sec_fetch_site == "cross-site":
            self._send_json(403, {"ok": False, "code": "FORBIDDEN_ORIGIN", "message": "跨站请求来源被拒绝"})
            return False
        origin = (self.headers.get("Origin") or "").strip()
        if not origin:
            return True
        raw_host = (self.headers.get("Host") or "").strip()
        browser_host = raw_host if _is_valid_host(raw_host) else f"127.0.0.1:{LISTEN_PORT}"
        if not _origin_matches(origin, browser_host, PUBLIC_PROTO):
            self._send_json(403, {"ok": False, "code": "FORBIDDEN_ORIGIN", "message": "跨站请求来源被拒绝"})
            return False
        return True

    def _qr_claim_cookie(self, value: str, max_age: int) -> str:
        secure_attr = "; Secure" if PUBLIC_PROTO == "https" else ""
        return f"{QR_CLAIM_COOKIE_NAME}={value}; Path=/_hub/qr; HttpOnly; SameSite=Lax{secure_attr}; Max-Age={max_age}"

    def _handle_qr_start(self) -> None:
        if not self._check_optional_same_origin():
            return
        client_ip = self.client_address[0] if self.client_address else ""
        retry_after = _qr_check_rate("start", client_ip)
        if retry_after > 0:
            self._send_json(
                429,
                {"ok": False, "code": "RATE_LIMITED", "message": "二维码申请过于频繁，请稍后再试", "retry_after": retry_after},
                extra_headers=[("Retry-After", str(retry_after))],
            )
            return
        next_path = "/"
        length = int(self.headers.get("Content-Length") or 0)
        if 0 < length <= 4096:
            try:
                body = json.loads(self.rfile.read(length).decode("utf-8"))
                if isinstance(body, dict) and body.get("next"):
                    next_path = _sanitize_next_path(str(body.get("next")))
            except Exception:
                pass
        now = time.time()
        code = secrets.token_urlsafe(24)
        claim_secret = secrets.token_urlsafe(24)
        verify_code = _make_qr_verify_code()
        device_summary = _parse_user_agent_summary(self.headers.get("User-Agent") or "")
        ttl = max(10, QR_CHALLENGE_TTL_S)
        with _AUTH_LOCK:
            _prune_qr_challenges_locked(now)
            _QR_CHALLENGES[code] = {
                "code": code,
                "claim_secret": claim_secret,
                "verify_code": verify_code,
                "client_ip": client_ip,
                "device_summary": device_summary,
                "status": "pending",
                "created_at": now,
                "expires_at": now + ttl,
                "next_path": next_path,
                "owner_token": "",
            }
        self._send_json(
            200,
            {
                "ok": True,
                "code": code,
                "verify_code": verify_code,
                "expires_in": ttl,
                "qr_payload": f"zhongshu://qr-login?code={code}",
            },
            extra_headers=[("Set-Cookie", self._qr_claim_cookie(claim_secret, ttl))],
        )

    def _handle_qr_poll(self) -> None:
        client_ip = self.client_address[0] if self.client_address else ""
        retry_after = _qr_check_rate("poll", client_ip)
        if retry_after > 0:
            self._send_json(
                429,
                {"ok": False, "code": "RATE_LIMITED", "message": "轮询过于频繁，请稍后再试", "retry_after": retry_after},
                extra_headers=[("Retry-After", str(retry_after))],
            )
            return
        qs = parse_qs(urlsplit(self.path).query)
        code = (qs.get("code") or [""])[0].strip()
        if not code or not _SAFE_QR_CODE_RE.match(code):
            self._send_json(400, {"ok": False, "code": "INVALID_CODE", "message": "无效的二维码参数"})
            return
        qs_next = (qs.get("next") or [""])[0].strip()
        claim_cookie = _extract_cookie_value(self.headers.get("Cookie") or "", QR_CLAIM_COOKIE_NAME)
        now = time.time()

        approved_token = ""
        redirect_path = "/"
        with _AUTH_LOCK:
            rec = _QR_CHALLENGES.get(code)
            if rec is None:
                if not claim_cookie:
                    self._send_json(403, {"ok": False, "code": "FORBIDDEN_CLAIM", "message": "浏览器绑定凭证缺失"})
                    return
                self._send_json(
                    410,
                    {"ok": False, "status": "expired", "code": "CHALLENGE_EXPIRED", "message": "二维码已失效或已被使用"},
                    extra_headers=[("Set-Cookie", self._qr_claim_cookie("", 0))],
                )
                return
            expected_claim = str(rec.get("claim_secret") or "")
            if not claim_cookie or not expected_claim or not hmac.compare_digest(claim_cookie, expected_claim):
                self._send_json(403, {"ok": False, "code": "FORBIDDEN_CLAIM", "message": "浏览器绑定凭证不匹配"})
                return
            if now >= rec.get("expires_at", 0.0):
                _QR_CHALLENGES.pop(code, None)
                self._send_json(
                    200,
                    {"ok": True, "status": "expired", "message": "二维码已过期，请刷新"},
                    extra_headers=[("Set-Cookie", self._qr_claim_cookie("", 0))],
                )
                return
            status = rec.get("status", "pending")
            if status == "pending":
                rem = max(1, int(rec["expires_at"] - now + 0.999))
                self._send_json(200, {"ok": True, "status": "pending", "expires_in": rem})
                return
            if status == "rejected":
                _QR_CHALLENGES.pop(code, None)
                self._send_json(
                    200,
                    {"ok": True, "status": "rejected", "message": "手机端已拒绝本次登录"},
                    extra_headers=[("Set-Cookie", self._qr_claim_cookie("", 0))],
                )
                return
            if status == "approved":
                consumed = _QR_CHALLENGES.pop(code, None)
                if consumed is None:
                    self._send_json(
                        410,
                        {"ok": False, "status": "expired", "code": "CHALLENGE_EXPIRED", "message": "二维码已被消费"},
                        extra_headers=[("Set-Cookie", self._qr_claim_cookie("", 0))],
                    )
                    return
                approved_token = str(consumed.get("owner_token") or "")
                redirect_path = _sanitize_next_path(qs_next or consumed.get("next_path") or "/")
            else:
                _QR_CHALLENGES.pop(code, None)
                self._send_json(
                    410,
                    {"ok": False, "status": "expired", "code": "CHALLENGE_EXPIRED", "message": "二维码已失效"},
                    extra_headers=[("Set-Cookie", self._qr_claim_cookie("", 0))],
                )
                return

        if not approved_token:
            self._send_json(
                410,
                {"ok": False, "status": "expired", "code": "CHALLENGE_EXPIRED", "message": "授权状态异常，请刷新重试"},
                extra_headers=[("Set-Cookie", self._qr_claim_cookie("", 0))],
            )
            return
        sid = _create_session(approved_token)
        secure_attr = "; Secure" if PUBLIC_PROTO == "https" else ""
        sid_cookie = f"{COOKIE_NAME}={sid}; Path=/; HttpOnly; SameSite=Lax{secure_attr}; Max-Age={SESSION_TTL_S}"
        self._send_json(
            200,
            {
                "ok": True,
                "status": "authenticated",
                "redirect": redirect_path,
            },
            extra_headers=[
                ("Set-Cookie", sid_cookie),
                ("Set-Cookie", self._qr_claim_cookie("", 0)),
            ],
        )

    def _handle_qr_info(self) -> None:
        client_ip = self.client_address[0] if self.client_address else ""
        lock_retry = _auth_retry_after(client_ip)
        if lock_retry > 0:
            self._send_json(
                429,
                {"ok": False, "code": "RATE_LIMITED", "message": "认证失败次数过多，请稍后再试", "retry_after": lock_retry},
                extra_headers=[("Retry-After", str(lock_retry))],
            )
            return
        rate_retry = _qr_check_rate("info", client_ip)
        if rate_retry > 0:
            self._send_json(
                429,
                {"ok": False, "code": "RATE_LIMITED", "message": "查询过于频繁，请稍后再试", "retry_after": rate_retry},
                extra_headers=[("Retry-After", str(rate_retry))],
            )
            return
        if not self._authenticate_bearer():
            lock_s = _record_auth_failure(client_ip)
            extra = [("Retry-After", str(lock_s))] if lock_s > 0 else None
            self._send_json(401, {"ok": False, "code": "UNAUTHORIZED", "message": "需要有效的管理员令牌（Bearer）"}, extra_headers=extra)
            return
        _clear_auth_failures(client_ip)

        qs = parse_qs(urlsplit(self.path).query)
        code = (qs.get("code") or [""])[0].strip()
        if not code or not _SAFE_QR_CODE_RE.match(code):
            self._send_json(400, {"ok": False, "code": "INVALID_CODE", "message": "无效的二维码参数"})
            return
        now = time.time()
        with _AUTH_LOCK:
            rec = _QR_CHALLENGES.get(code)
            if rec is None:
                self._send_json(404, {"ok": False, "code": "NOT_FOUND", "status": "expired", "message": "二维码不存在或已失效"})
                return
            if now >= rec.get("expires_at", 0.0):
                expired_rec = _QR_CHALLENGES.pop(code, rec)
                self._send_json(
                    200,
                    {
                        "ok": True,
                        "code": code,
                        "status": "expired",
                        "verify_code": expired_rec.get("verify_code", ""),
                        "client_ip": expired_rec.get("client_ip", ""),
                        "device_summary": expired_rec.get("device_summary", ""),
                        "expires_in": 0,
                    },
                )
                return
            rem = max(0, int(rec["expires_at"] - now + 0.999))
            self._send_json(
                200,
                {
                    "ok": True,
                    "code": code,
                    "status": rec.get("status", "pending"),
                    "verify_code": rec.get("verify_code", ""),
                    "client_ip": rec.get("client_ip", ""),
                    "device_summary": rec.get("device_summary", ""),
                    "expires_in": rem,
                },
            )

    def _handle_qr_confirm(self) -> None:
        client_ip = self.client_address[0] if self.client_address else ""
        lock_retry = _auth_retry_after(client_ip)
        if lock_retry > 0:
            self._send_json(
                429,
                {"ok": False, "code": "RATE_LIMITED", "message": "认证失败次数过多，请稍后再试", "retry_after": lock_retry},
                extra_headers=[("Retry-After", str(lock_retry))],
            )
            return
        rate_retry = _qr_check_rate("confirm", client_ip)
        if rate_retry > 0:
            self._send_json(
                429,
                {"ok": False, "code": "RATE_LIMITED", "message": "操作过于频繁，请稍后再试", "retry_after": rate_retry},
                extra_headers=[("Retry-After", str(rate_retry))],
            )
            return
        owner_token = self._authenticate_bearer()
        if not owner_token:
            lock_s = _record_auth_failure(client_ip)
            extra = [("Retry-After", str(lock_s))] if lock_s > 0 else None
            self._send_json(401, {"ok": False, "code": "UNAUTHORIZED", "message": "需要有效的管理员令牌（Bearer）"}, extra_headers=extra)
            return
        _clear_auth_failures(client_ip)

        length = int(self.headers.get("Content-Length") or 0)
        if length <= 0 or length > 4096:
            self._send_json(400, {"ok": False, "code": "INVALID_BODY", "message": "请求体无效"})
            return
        try:
            body = json.loads(self.rfile.read(length).decode("utf-8"))
        except Exception:
            self._send_json(400, {"ok": False, "code": "INVALID_JSON", "message": "请求 JSON 格式错误"})
            return
        if not isinstance(body, dict):
            self._send_json(400, {"ok": False, "code": "INVALID_BODY", "message": "请求体必须是 JSON 对象"})
            return
        code = str(body.get("code") or "").strip()
        approve = body.get("approve")
        if not code or not _SAFE_QR_CODE_RE.match(code) or not isinstance(approve, bool):
            self._send_json(400, {"ok": False, "code": "INVALID_PARAMS", "message": "缺少合法的 code 或 approve 参数"})
            return

        now = time.time()
        with _AUTH_LOCK:
            rec = _QR_CHALLENGES.get(code)
            if rec is None:
                self._send_json(404, {"ok": False, "code": "NOT_FOUND", "message": "二维码不存在或已失效"})
                return
            if now >= rec.get("expires_at", 0.0):
                _QR_CHALLENGES.pop(code, None)
                self._send_json(410, {"ok": False, "code": "EXPIRED", "message": "二维码已过期，请在电脑端刷新"})
                return
            if rec.get("status") != "pending":
                self._send_json(
                    409,
                    {
                        "ok": False,
                        "code": "ALREADY_DECIDED",
                        "status": rec.get("status"),
                        "message": "该二维码已被处理，无法重复操作",
                    },
                )
                return
            verify_code = rec.get("verify_code", "")
            if approve:
                rec["status"] = "approved"
                rec["owner_token"] = owner_token
                self._send_json(
                    200,
                    {
                        "ok": True,
                        "status": "approved",
                        "verify_code": verify_code,
                        "message": "已授权电脑端登录（有效期 30 天）",
                    },
                )
            else:
                rec["status"] = "rejected"
                rec["owner_token"] = ""
                self._send_json(
                    200,
                    {
                        "ok": True,
                        "status": "rejected",
                        "verify_code": verify_code,
                        "message": "已拒绝本次电脑端登录请求",
                    },
                )

    def _handle_hub_auth(self) -> None:
        if not self._check_optional_same_origin():
            return
        client_ip = self.client_address[0] if self.client_address else ""
        retry_after = _auth_retry_after(client_ip)
        if retry_after > 0:
            self._send_json(
                429,
                {"ok": False, "code": "RATE_LIMITED", "message": "认证失败次数过多，请稍后再试", "retry_after": retry_after},
                extra_headers=[("Retry-After", str(retry_after))],
            )
            return
        tok = ""
        auth = (self.headers.get("Authorization") or "").strip()
        if auth.lower().startswith("bearer "):
            tok = auth[7:].strip()
        if not tok:
            length = int(self.headers.get("Content-Length") or 0)
            if 0 < length <= 8192:
                try:
                    body = json.loads(self.rfile.read(length).decode("utf-8"))
                    if isinstance(body, dict):
                        tok = str(body.get("token") or "").strip()
                except Exception:
                    pass
        if not _probe_owner_token(tok):
            lock_s = _record_auth_failure(client_ip)
            extra = [("Retry-After", str(lock_s))] if lock_s > 0 else None
            self._send_json(401, {"ok": False, "code": "UNAUTHORIZED", "message": "令牌无效"}, extra_headers=extra)
            return
        _clear_auth_failures(client_ip)
        sid = _create_session(tok)
        secure_attr = "; Secure" if PUBLIC_PROTO == "https" else ""
        cookie_val = f"{COOKIE_NAME}={sid}; Path=/; HttpOnly; SameSite=Lax{secure_attr}; Max-Age={SESSION_TTL_S}"
        self._send_json(
            200,
            {
                "ok": True,
                "service": "zhongshu-gateway",
                "cookie": f"{COOKIE_NAME}={sid}",
                "apps": [a.prefix for a in APPS],
            },
            extra_headers=[("Set-Cookie", cookie_val)],
        )

    def _handle_hub_logout(self) -> None:
        if not self._check_optional_same_origin():
            return
        qs = urlsplit(self.path).query
        revoke_all = "all=1" in qs.split("&") or "all=true" in qs.lower().split("&")
        length = int(self.headers.get("Content-Length") or 0)
        if not revoke_all and 0 < length <= 4096:
            try:
                body = json.loads(self.rfile.read(length).decode("utf-8"))
                if isinstance(body, dict) and body.get("all") is True:
                    revoke_all = True
            except Exception:
                pass
        revoked = 0
        if revoke_all:
            owner_token = self._authenticate()
            if not owner_token:
                self._send_json(401, {"ok": False, "code": "UNAUTHORIZED", "message": "请先通过中枢令牌认证"})
                return
            revoked = _revoke_all_for_token(owner_token)
        else:
            sid = _extract_session_id(self.headers.get("Cookie") or "")
            if sid and _revoke_session(sid):
                revoked = 1
        secure_attr = "; Secure" if PUBLIC_PROTO == "https" else ""
        clear_cookie = f"{COOKIE_NAME}=; Path=/; HttpOnly; SameSite=Lax{secure_attr}; Max-Age=0"
        self._send_json(
            200,
            {"ok": True, "revoked": revoked},
            extra_headers=[("Set-Cookie", clear_cookie)],
        )

    def _resolve_dest(self, app: AppRoute) -> tuple[str, int, str, bool]:
        path = self.path
        if (app.strip or app.sub_routes) and (
            path == app.prefix or path.startswith(app.prefix + "/") or path.startswith(app.prefix + "?")
        ):
            rest = path[len(app.prefix):] or "/"
            if rest.startswith("?"):
                rest = "/" + rest
            for sub, target in app.sub_routes:
                if rest == sub or rest.startswith(sub + "/") or rest.startswith(sub + "?"):
                    host, port = target.rsplit(":", 1)
                    sub_path = rest[len(sub):] or "/"
                    if sub_path.startswith("?"):
                        sub_path = "/" + sub_path
                    return host, int(port), sub_path, False
            if app.strip:
                path = rest
        host, port = app.target.rsplit(":", 1)
        return host, int(port), path, True

    def _build_outgoing_headers(self, app: AppRoute, host: str, port: int, path: str, main: bool, owner_token: str) -> dict[str, str]:
        headers: dict[str, str] = {}
        for k, v in self.headers.items():
            kl = k.lower()
            if (
                kl in HOP
                or kl in (
                    "x-pi-web-gateway",
                    "x-zhongshu-gateway",
                    "authorization",
                    "x-api-token",
                    "x-presence-token",
                    "x-forwarded-for",
                    "x-forwarded-proto",
                    "x-forwarded-host",
                    "x-forwarded-prefix",
                )
                or kl.startswith("x-trim-")
                or kl.startswith("x-health-auth-")
            ):
                continue
            if kl == "cookie":
                # strip gateway session and qr claim cookies before forwarding to backend
                parts = [
                    p.strip()
                    for p in v.split(";")
                    if p.strip()
                    and not p.strip().startswith(COOKIE_NAME + "=")
                    and not p.strip().startswith(QR_CLAIM_COOKIE_NAME + "=")
                ]
                if parts:
                    headers[k] = "; ".join(parts)
                continue
            headers[k] = v

        if app.auth_kind == "workbench":
            if path.startswith("/api/"):
                headers["Authorization"] = f"Bearer {owner_token}"
            else:
                b64 = base64.b64encode(f"owner:{owner_token}".encode("utf-8")).decode("ascii")
                headers["Authorization"] = f"Basic {b64}"
        elif app.auth_kind == "piweb":
            gw_tok = _read_env_value(PIWEB_ENV_FILE, "PI_WEB_GATEWAY_TOKEN")
            if gw_tok:
                headers["X-Pi-Web-Gateway"] = gw_tok
        elif app.auth_kind == "mihomo" and not main:
            secret = _read_mihomo_secret(MIHOMO_CFG_FILE)
            if secret:
                headers["Authorization"] = f"Bearer {secret}"
        elif app.auth_kind in ("health", "health_nutrition"):
            h_secret = _resolve_health_auth_secret()
            if h_secret:
                headers.update(
                    sign_health_gateway_headers(
                        h_secret,
                        source="homehub",
                        uid=HUB_OWNER_UID,
                        username=HUB_OWNER_USERNAME,
                        is_admin=True,
                        member_hint=HUB_OWNER_MEMBER,
                    )
                )
            elif app.auth_kind == "health" and main:
                # Backward-compatible fallback before health-gateway.secret is mounted
                api_tok = MIBAND_TOKEN or _read_env_value(MIBAND_ENV_FILE, "MIBAND_INGEST_TOKEN")
                pres_tok = MIBAND_TOKEN or _read_env_value(MIBAND_ENV_FILE, "MIBAND_PRESENCE_TOKEN") or api_tok
                if api_tok:
                    headers["X-API-Token"] = api_tok
                if pres_tok:
                    headers["X-Presence-Token"] = pres_tok
        elif app.auth_kind == "miband":
            api_tok = MIBAND_TOKEN or _read_env_value(MIBAND_ENV_FILE, "MIBAND_INGEST_TOKEN")
            pres_tok = MIBAND_TOKEN or _read_env_value(MIBAND_ENV_FILE, "MIBAND_PRESENCE_TOKEN") or api_tok
            if api_tok:
                headers["X-API-Token"] = api_tok
            if pres_tok:
                headers["X-Presence-Token"] = pres_tok
        elif app.auth_kind == "ow":
            mr_tok = _read_env_value(MIND_RUNTIME_ENV_FILE, "MR_HTTP_TOKEN")
            if mr_tok:
                headers["Authorization"] = f"Bearer {mr_tok}"
        elif app.auth_kind == "fluxdown":
            fd_tok = _read_env_value(FLUXDOWN_ENV_FILE, "FLUXDOWN_TOKEN")
            if fd_tok:
                headers["Authorization"] = f"Bearer {fd_tok}"
                for wk in list(headers.keys()):
                    if wk.lower() == "sec-websocket-protocol":
                        protos = [
                            p.strip()
                            for p in headers[wk].split(",")
                            if p.strip() and not p.strip().startswith("fluxdown.token.")
                        ]
                        if protos:
                            headers[wk] = ", ".join(protos)
                        else:
                            headers.pop(wk, None)

        raw_host = (self.headers.get("Host") or "").strip()
        browser_host = raw_host if _is_valid_host(raw_host) else f"127.0.0.1:{LISTEN_PORT}"
        client_ip = self.client_address[0] if self.client_address else ""
        headers["X-Forwarded-For"] = client_ip
        headers["X-Forwarded-Proto"] = PUBLIC_PROTO
        headers["X-Forwarded-Host"] = browser_host
        headers["X-Forwarded-Prefix"] = app.prefix
        headers["X-Zhongshu-Gateway"] = "1"

        if app.backend_host and main:
            own = f"{host}:{port}"
            origin = self.headers.get("Origin")
            for drop in list(headers.keys()):
                if drop.lower() in ("host", "origin"):
                    headers.pop(drop, None)
            headers["Host"] = own
            if origin:
                headers["Origin"] = f"http://{own}" if _origin_matches(origin, browser_host, PUBLIC_PROTO) else origin
        return headers

    def _tunnel_ws(self, host: str, port: int, path: str, headers: dict[str, str]) -> None:
        raw_host = (self.headers.get("Host") or "").strip()
        browser_host = raw_host if _is_valid_host(raw_host) else f"127.0.0.1:{LISTEN_PORT}"
        origin = self.headers.get("Origin")
        if origin is not None:
            if not _origin_matches(origin, browser_host, PUBLIC_PROTO):
                self._send_json(403, {"ok": False, "code": "FORBIDDEN_ORIGIN", "message": "WebSocket Origin mismatch"})
                return
        elif not (self.headers.get("Authorization") or "").strip().lower().startswith("bearer "):
            self._send_json(403, {"ok": False, "code": "FORBIDDEN_ORIGIN", "message": "WebSocket Origin required"})
            return
        upgrade_hdr = (self.headers.get("Upgrade") or "websocket").replace("\r", "").replace("\n", "")
        if "\r" in path or "\n" in path:
            self._send_json(400, {"ok": False, "code": "INVALID_PATH"})
            return
        try:
            upstream = socket.create_connection((host, port), timeout=10)
        except OSError as exc:
            self.send_error(502, f"backend down: {exc}")
            return
        hdrs = {
            k.replace("\r", "").replace("\n", ""): v.replace("\r", "").replace("\n", "")
            for k, v in headers.items()
            if k.lower() != "host"
        }
        lines = [
            f"{self.command} {path} HTTP/1.1",
            f"Host: {host}:{port}",
            "Connection: Upgrade",
            f"Upgrade: {upgrade_hdr}",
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

    def _send_html(self, status: int, data: bytes, extra_headers: list[tuple[str, str]] | None = None) -> None:
        self.send_response(status)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(data)))
        for k, v in (extra_headers or []):
            self.send_header(k, v)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(data)

    def _wants_html_login(self, route: str) -> bool:
        if self.command not in ("GET", "HEAD"):
            return False
        if (self.headers.get("Authorization") or "").strip():
            return False
        if (self.headers.get("Upgrade") or "").strip().lower() == "websocket":
            return False
        accept = (self.headers.get("Accept") or "").lower()
        if "text/html" not in accept:
            return False
        if route.startswith("/_miband") or "/api/" in route:
            return False
        if route.startswith("/_hub/") and route not in ("/_hub/login", "/_hub/portal"):
            return False
        return True

    def _serve_portal_root(self) -> None:
        if PORTAL_TARGET:
            host, port_s = PORTAL_TARGET.rsplit(":", 1)
            conn = http.client.HTTPConnection(host, int(port_s), timeout=10)
            try:
                conn.request(self.command, "/", headers={"Accept": "text/html"})
                res = conn.getresponse()
                data = res.read()
                if 200 <= res.status < 300:
                    self._send_html(res.status, data)
                    return
            except OSError:
                pass
            finally:
                conn.close()
        self._send_html(200, _load_portal_html())

    def _dispatch(self) -> None:
        if not self._check_client():
            return
        route = urlsplit(self.path).path
        if route == "/_hub/health":
            self._send_json(200, {"ok": True, "service": "zhongshu-gateway"})
            return
        if (route == "/_hub/open" or route.startswith("/_hub/open/")) and self.command in ("GET", "HEAD"):
            sub = route[len("/_hub/open"):]
            resolved = resolve_open_target(sub)
            if resolved is None:
                self._send_json(404, {"ok": False, "code": "NOT_FOUND"})
                return
            title, deep_path, web_path = resolved
            data = render_open_bridge_html(title, deep_path, web_path)
            self._send_html(200, data)
            return
        if route == "/_hub/login" and self.command in ("GET", "HEAD"):
            qs = parse_qs(urlsplit(self.path).query)
            next_val = (qs.get("next") or ["/"])[0]
            self._send_html(200, render_login_html(next_val))
            return
        if route == "/_hub/auth" and self.command == "POST":
            self._handle_hub_auth()
            return
        if (route == "/_hub/auth" and self.command == "DELETE") or (
            route in ("/_hub/auth/logout", "/_hub/logout") and self.command == "POST"
        ):
            self._handle_hub_logout()
            return
        if route == "/_hub/qr/start" and self.command == "POST":
            self._handle_qr_start()
            return
        if route == "/_hub/qr/poll" and self.command == "GET":
            self._handle_qr_poll()
            return
        if route == "/_hub/qr/info" and self.command == "GET":
            self._handle_qr_info()
            return
        if route == "/_hub/qr/confirm" and self.command == "POST":
            self._handle_qr_confirm()
            return

        owner_token = self._authenticate()
        if not owner_token:
            if self._wants_html_login(route):
                qs = parse_qs(urlsplit(self.path).query)
                next_val = (qs.get("next") or [self.path if route != "/_hub/login" else "/"])[0]
                self._send_html(401, render_login_html(next_val))
                return
            self._send_json(401, {"ok": False, "code": "UNAUTHORIZED", "message": "请先通过中枢令牌认证"})
            return

        if route in ("/", "/index.html", "/_hub/portal") and self.command in ("GET", "HEAD"):
            self._serve_portal_root()
            return

        if route == "/_hub/info":
            self._send_json(200, {"ok": True, "apps": [a.prefix for a in APPS]})
            return

        if route == "/_hub/system":
            probes = [
                ("workbench", "工作台核心", "127.0.0.1", 8791, "/healthz"),
                ("piweb", os.environ.get("HUB_CONSOLE_LABEL", "代理控制台"), "127.0.0.1", 30141, "/app/piweb/login"),
                ("primary", os.environ.get("HUB_PRIMARY_AGENT_LABEL", "主代理网关"), "127.0.0.1", 8892, "/health"),
                ("assistant", os.environ.get("HUB_ASSISTANT_AGENT_LABEL", "协作代理网关"), "127.0.0.1", 8893, "/health"),
                ("nutrition", "家庭健康", "127.0.0.1", 3456, "/"),
                ("mihomo", "旁路代理", "127.0.0.1", 9090, "/version"),
                ("mrmem_primary", os.environ.get("HUB_PRIMARY_MEMORY_LABEL", "MR-Mem 主记忆"), "127.0.0.1", 8883, "/health"),
                ("mrmem_v41", "MR-Mem 工作记忆", "127.0.0.1", 8882, "/health"),
                ("atlas", "记忆图谱", "127.0.0.1", 8879, "/"),
                ("miband", "手环健康桥", "127.0.0.1", 8788, "/health"),
                ("fluxdown", "下载中心", "127.0.0.1", 17800, "/ping"),
                ("ow", "MR 观察窗", "127.0.0.1", 8881, "/health"),
                ("desktop", "家里桌面 (noVNC)", DESKTOP_TARGET.rsplit(":", 1)[0], int(DESKTOP_TARGET.rsplit(":", 1)[1]), "/"),
            ]
            def _probe_one(item: tuple[str, str, str, int, str]) -> dict[str, Any]:
                key, label, h, p, _probe_path = item
                ok_port = False
                latency_ms = 0
                t0 = time.time()
                try:
                    with socket.create_connection((h, p), timeout=1.2):
                        ok_port = True
                    latency_ms = int((time.time() - t0) * 1000)
                except OSError:
                    ok_port = False
                return {
                    "id": key,
                    "label": label,
                    "port": p,
                    "online": ok_port,
                    "latency_ms": latency_ms,
                }

            with ThreadPoolExecutor(max_workers=len(probes)) as pool:
                services = list(pool.map(_probe_one, probes))
            self._send_json(200, {"ok": True, "nas": NODE_NAME, "services": services})
            return

        if route in ("/app/ow", "/app/ow/") or route.startswith("/app/ow/"):
            rest = route[len("/app/ow"):].lstrip("/")
            qs = urlsplit(self.path).query
            loc = (f"/ow/{rest}" if rest else OW_DEFAULT_PATH) + (f"?{qs}" if qs else "")
            self.send_response(302)
            self.send_header("Location", loc)
            self.send_header("Content-Length", "0")
            self.end_headers()
            return

        app = _match_app(self.path)
        if app is None:
            self._send_json(404, {"ok": False, "code": "NOT_FOUND"})
            return

        if app.auth_kind == "ow":
            if ".." in unquote(route).split("/"):
                self._send_json(403, {"ok": False, "code": "FORBIDDEN_PATH"})
                return
            if self.command not in ("GET", "HEAD"):
                self._send_json(405, {"ok": False, "code": "METHOD_NOT_ALLOWED"})
                return

        # Redirect bare /app/name -> /app/name/ for strip-based apps so relative URLs resolve cleanly
        if app.strip and route == app.prefix:
            qs = urlsplit(self.path).query
            loc = app.prefix + "/" + (f"?{qs}" if qs else "")
            self.send_response(302)
            self.send_header("Location", loc)
            self.send_header("Content-Length", "0")
            self.end_headers()
            return

        raw_req_host = self.headers.get("Host")
        if raw_req_host is not None and not _is_valid_host(raw_req_host):
            self._send_json(400, {"ok": False, "code": "INVALID_HOST", "message": "Invalid Host header"})
            return

        host, port, path, main = self._resolve_dest(app)
        headers = self._build_outgoing_headers(app, host, port, path, main, owner_token)
        if (self.headers.get("Upgrade") or "").lower() == "websocket":
            self._tunnel_ws(host, port, path, headers)
            return

        length = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(length) if length > 0 else None
        if body is not None:
            headers["Content-Length"] = str(len(body))

        rpk_event_id = ""
        if (
            app.auth_kind == "miband"
            and self.command == "POST"
            and path.split("?", 1)[0] == "/api/mobile/band/rpk"
        ):
            rpk_event_id = _extract_rpk_mutation_event_id(body)
            cached_rpk = _lookup_rpk_receipt(rpk_event_id)
            if cached_rpk is not None:
                self._send_json(200, cached_rpk)
                return

        rewrite_ok = app.rewrite and main
        if rewrite_ok:
            headers["Accept-Encoding"] = "identity"

        conn = http.client.HTTPConnection(host, port, timeout=600)
        try:
            conn.request(self.command, path, body=body, headers=headers)
            res = conn.getresponse()
        except OSError as exc:
            conn.close()
            self._send_json(502, {"ok": False, "code": "BAD_GATEWAY", "message": str(exc)})
            return

        try:
            ctype = res.getheader("Content-Type", "")
            if rpk_event_id and res.status == 200 and "application/json" in ctype.lower():
                data = res.read()
                try:
                    parsed_rpk = json.loads(data.decode("utf-8"))
                    if isinstance(parsed_rpk, dict) and parsed_rpk.get("ok") is True:
                        _store_rpk_receipt(rpk_event_id, parsed_rpk)
                except (UnicodeDecodeError, ValueError):
                    pass
                self.send_response(res.status, res.reason)
                for k, v in res.getheaders():
                    if k.lower() not in HOP:
                        self.send_header(k, v)
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                if self.command != "HEAD":
                    self.wfile.write(data)
                return

            rewrite = rewrite_ok and any(t in ctype for t in ("text/html", "javascript", "text/css"))
            self.send_response(res.status, res.reason)
            for k, v in res.getheaders():
                kl = k.lower()
                if kl in HOP or (rewrite and kl == "content-encoding"):
                    continue
                if (app.strip or not main) and kl == "location" and v.startswith("/") and not v.startswith(app.prefix):
                    v = app.prefix + v
                self.send_header(k, v)

            if rewrite:
                data = res.read()
                data = app.root_link.sub(lambda m: m.group(1) + app.prefix.encode() + b"/" + m.group(2), data)
                if "text/html" in ctype:
                    data = app.attr_link.sub(lambda m: m.group(1) + app.prefix.encode() + b"/", data)
                if app.replace_rules:
                    raw_host = (self.headers.get("Host") or "").strip()
                    req_host = raw_host if _is_valid_host(raw_host) else f"127.0.0.1:{LISTEN_PORT}"
                    raw_proto = (self.headers.get("X-Forwarded-Proto") or PUBLIC_PROTO).strip().lower()
                    proto = raw_proto if raw_proto in ("http", "https") else "http"
                    origin = f"{proto}://{req_host}"
                    for old, new in app.replace_rules:
                        rep = new.replace("{origin}", origin).replace("{prefix}", app.prefix)
                        data = data.replace(old.encode("utf-8"), rep.encode("utf-8"))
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

    do_GET = do_POST = do_PUT = do_PATCH = do_DELETE = do_HEAD = do_OPTIONS = _dispatch


class ThreadedHubServer(socketserver.ThreadingMixIn, socketserver.TCPServer):
    daemon_threads = True
    allow_reuse_address = True
    request_queue_size = 128


if __name__ == "__main__":
    srv = ThreadedHubServer((LISTEN_HOST, LISTEN_PORT), HubHandler)
    print(f"zhongshu-gateway listening on {LISTEN_HOST}:{LISTEN_PORT}", flush=True)
    srv.serve_forever()
