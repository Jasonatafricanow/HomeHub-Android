"""Build and verify the fnOS `homehub-portal.fpk` package (pure Python, zero external deps).

Matches the exact fnOS `.fpk` package layout used by `fnpack build`:
  - manifest
  - ICON.PNG (64x64)
  - ICON_256.PNG (256x256)
  - config/privilege
  - config/resource
  - cmd/main + standard lifecycle callbacks (LF endings, 0o755)
  - wizard/
  - app.tgz:
      - server/portal_server.py
      - www/index.html
      - ui/config
      - ui/images/icon_64.png
      - ui/images/icon_256.png
      - config/privilege
      - config/resource

Usage:
  python build_fpk.py [--out PATH] [--verify]
"""
from __future__ import annotations

import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import struct
import tarfile
import zlib

APP_NAME = "homehub-portal"
APP_VERSION = "1.0.0"
DISPLAY_NAME = "中枢门户"
GATEWAY_PREFIX = f"/app/{APP_NAME}"
HERE = Path(__file__).resolve().parent
DEFAULT_OUT = HERE / "dist" / f"{APP_NAME}.fpk"

CALLBACK_SCRIPTS = (
    "config_callback",
    "config_init",
    "install_callback",
    "install_init",
    "uninstall_callback",
    "uninstall_init",
    "upgrade_callback",
    "upgrade_init",
)


def _png_chunk(tag: bytes, data: bytes) -> bytes:
    crc = zlib.crc32(tag + data) & 0xFFFFFFFF
    return struct.pack("!I", len(data)) + tag + data + struct.pack("!I", crc)


def generate_portal_icon_png(size: int) -> bytes:
    """Generate a crisp warm-navy rounded badge PNG with warm-paper emblem (pure stdlib)."""
    r_corner = max(4, int(size * 0.22))
    margin = max(2, int(size * 0.04))
    bg_navy = (31, 58, 107, 255)      # #1F3A6B
    paper = (248, 247, 243, 255)      # #F8F7F3
    vermilion = (194, 73, 45, 255)    # #C2492D
    transparent = (0, 0, 0, 0)

    x0, y0 = margin, margin
    x1, y1 = size - 1 - margin, size - 1 - margin
    rows = bytearray()

    # Geometric 2x2 hub tiles + vermilion accent dot in warm paper on navy tile
    pad = int(size * 0.25)
    gap = max(2, int(size * 0.07))
    tile = (size - 2 * pad - gap) // 2

    for y in range(size):
        rows.append(0)  # PNG filter type 0
        for x in range(size):
            # Inside rounded square?
            inside = True
            if x < x0 or x > x1 or y < y0 or y > y1:
                inside = False
            else:
                cx = x0 + r_corner if x < x0 + r_corner else (x1 - r_corner if x > x1 - r_corner else x)
                cy = y0 + r_corner if y < y0 + r_corner else (y1 - r_corner if y > y1 - r_corner else y)
                if (x - cx) * (x - cx) + (y - cy) * (y - cy) > r_corner * r_corner:
                    inside = False

            if not inside:
                px = transparent
            else:
                px = bg_navy
                # Top-left, top-right, bottom-left, bottom-right portal grid squares
                in_col0 = pad <= x < pad + tile
                in_col1 = pad + tile + gap <= x < pad + 2 * tile + gap
                in_row0 = pad <= y < pad + tile
                in_row1 = pad + tile + gap <= y < pad + 2 * tile + gap
                if (in_col0 and in_row0) or (in_col0 and in_row1) or (in_col1 and in_row1):
                    px = paper
                elif in_col1 and in_row0:
                    px = vermilion
            rows.extend(px)

    ihdr = struct.pack("!IIBBBBB", size, size, 8, 6, 0, 0, 0)
    idat = zlib.compress(bytes(rows), level=9)
    return b"\x89PNG\r\n\x1a\n" + _png_chunk(b"IHDR", ihdr) + _png_chunk(b"IDAT", idat) + _png_chunk(b"IEND", b"")


def _manifest_text(checksum: str) -> str:
    return (
        f"appname               = {APP_NAME}\n"
        f"version               = {APP_VERSION}\n"
        f"display_name          = {DISPLAY_NAME}\n"
        f"desc                  = HomeHub 统一门户：应用网格、13 项服务状态灯与待拍板入口，经飞牛网关打开先过飞牛登录\n"
        "platform              = x86\n"
        "source                = thirdparty\n"
        "maintainer            = homehub\n"
        "distributor           = homehub\n"
        "desktop_uidir         = ui\n"
        f"desktop_applaunchname = {APP_NAME}.Application\n"
        f"checksum              = {checksum}\n"
    )


def _ui_config_text() -> str:
    cfg = {
        ".url": {
            f"{APP_NAME}.Application": {
                "title": DISPLAY_NAME,
                "icon": "images/icon_{0}.png",
                "type": "url",
                "protocol": "",
                "gatewayPrefix": GATEWAY_PREFIX,
                "gatewaySocket": "app.sock",
                "url": f"{GATEWAY_PREFIX}/",
                "allUsers": False,
            }
        }
    }
    return json.dumps(cfg, ensure_ascii=False, indent=2) + "\n"


def _cmd_main_text() -> str:
    return (
        "#!/bin/bash\n\n"
        'LOG_FILE="${TRIM_PKGVAR}/info.log"\n'
        'PID_FILE="${TRIM_PKGVAR}/app.pid"\n'
        f'CMD="python3 ${{TRIM_APPDEST}}/server/portal_server.py ${{TRIM_APPDEST}}/app.sock {GATEWAY_PREFIX} ${{TRIM_APPDEST}}/www ${{TRIM_PKGVAR}}/portal.log"\n\n'
        "log_msg() {\n"
        '    echo "$(date \'+%Y-%m-%d %H:%M:%S\') - $1" >> "${LOG_FILE}"\n'
        "}\n\n"
        "check_process() {\n"
        '    local pid=$1\n'
        '    if kill -0 "${pid}" 2>/dev/null; then return 0; else return 1; fi\n'
        "}\n\n"
        "status() {\n"
        '    if [ -f "${PID_FILE}" ]; then\n'
        '        pid=$(head -n 1 "${PID_FILE}" | tr -d \'[:space:]\')\n'
        '        if check_process "${pid}"; then return 0; else rm -f "${PID_FILE}"; fi\n'
        "    fi\n"
        "    return 1\n"
        "}\n\n"
        "start_process() {\n"
        "    if status; then return 0; fi\n"
        '    log_msg "Starting homehub-portal..."\n'
        '    bash -c "${CMD}" >> "${LOG_FILE}" 2>&1 &\n'
        '    printf "%s" "$!" > "${PID_FILE}"\n'
        "    return 0\n"
        "}\n\n"
        "stop_process() {\n"
        '    if [ -r "${PID_FILE}" ]; then\n'
        '        pid=$(head -n 1 "${PID_FILE}" | tr -d \'[:space:]\')\n'
        '        if check_process "${pid}"; then\n'
        '            kill -TERM "${pid}" >> "${LOG_FILE}" 2>&1\n'
        "            local count=0\n"
        '            while check_process "${pid}" && [ $count -lt 10 ]; do sleep 1; count=$((count + 1)); done\n'
        '            if check_process "${pid}"; then kill -KILL "${pid}"; fi\n'
        "        fi\n"
        '        rm -f "${PID_FILE}"\n'
        "    fi\n"
        "    return 0\n"
        "}\n\n"
        'case "$1" in\n'
        "start) start_process ;;\n"
        "stop) stop_process ;;\n"
        "status) if status; then exit 0; else exit 3; fi ;;\n"
        "*) exit 1 ;;\n"
        "esac\n"
    )


def _callback_text(name: str) -> str:
    return f"#!/bin/bash\n# {name} hook for {APP_NAME}\nexit 0\n"


def _add_bytes(tf: tarfile.TarFile, arcname: str, data: bytes, mode: int = 0o644) -> None:
    info = tarfile.TarInfo(name=arcname)
    info.size = len(data)
    info.mode = mode
    info.mtime = 1700000000
    info.uid = 0
    info.gid = 0
    info.uname = "root"
    info.gname = "root"
    tf.addfile(info, io.BytesIO(data))


def _add_dir(tf: tarfile.TarFile, arcname: str, mode: int = 0o755) -> None:
    info = tarfile.TarInfo(name=arcname)
    info.type = tarfile.DIRTYPE
    info.mode = mode
    info.mtime = 1700000000
    info.uid = 0
    info.gid = 0
    info.uname = "root"
    info.gname = "root"
    tf.addfile(info)


def build_fpk(out_path: Path = DEFAULT_OUT) -> Path:
    index_html = (HERE / "index.html").read_bytes()
    server_py = (HERE / "portal_server.py").read_bytes().replace(b"\r\n", b"\n")
    icon_64 = generate_portal_icon_png(64)
    icon_256 = generate_portal_icon_png(256)
    privilege_bytes = (json.dumps({"defaults": {"run-as": "package"}}, indent=2) + "\n").encode("utf-8")
    resource_bytes = (json.dumps({"data-share": {"shares": [{"name": APP_NAME}]}}, indent=2) + "\n").encode("utf-8")

    # 1. Build nested app.tgz (includes config/privilege & config/resource matching fnpack layout)
    app_buf = io.BytesIO()
    with tarfile.open(fileobj=app_buf, mode="w:gz") as app_tar:
        for d in ("server", "ui", "ui/images", "www", "config"):
            _add_dir(app_tar, d)
        _add_bytes(app_tar, "server/portal_server.py", server_py, mode=0o755)
        _add_bytes(app_tar, "www/index.html", index_html, mode=0o644)
        _add_bytes(app_tar, "ui/config", _ui_config_text().encode("utf-8"), mode=0o644)
        _add_bytes(app_tar, "ui/images/icon_64.png", icon_64, mode=0o644)
        _add_bytes(app_tar, "ui/images/icon_256.png", icon_256, mode=0o644)
        _add_bytes(app_tar, "config/privilege", privilege_bytes, mode=0o644)
        _add_bytes(app_tar, "config/resource", resource_bytes, mode=0o644)
    app_tgz_bytes = app_buf.getvalue()
    app_checksum = hashlib.md5(app_tgz_bytes).hexdigest()

    # 2. Build outer .fpk tar.gz
    out_path.parent.mkdir(parents=True, exist_ok=True)

    with tarfile.open(out_path, mode="w:gz") as fpk:
        _add_bytes(fpk, "app.tgz", app_tgz_bytes, mode=0o644)
        _add_dir(fpk, "cmd")
        _add_bytes(fpk, "cmd/main", _cmd_main_text().encode("utf-8"), mode=0o755)
        for cb in CALLBACK_SCRIPTS:
            _add_bytes(fpk, f"cmd/{cb}", _callback_text(cb).encode("utf-8"), mode=0o755)
        _add_dir(fpk, "config")
        _add_bytes(fpk, "config/privilege", privilege_bytes, mode=0o644)
        _add_bytes(fpk, "config/resource", resource_bytes, mode=0o644)
        _add_bytes(fpk, "ICON.PNG", icon_64, mode=0o644)
        _add_bytes(fpk, "ICON_256.PNG", icon_256, mode=0o644)
        _add_bytes(fpk, "manifest", _manifest_text(app_checksum).encode("utf-8"), mode=0o644)
        _add_dir(fpk, "wizard")

    return out_path


def verify_fpk(fpk_path: Path) -> dict[str, object]:
    if not fpk_path.is_file():
        raise FileNotFoundError(f"FPK not found: {fpk_path}")

    required_outer = {
        "app.tgz",
        "manifest",
        "ICON.PNG",
        "ICON_256.PNG",
        "cmd/main",
        "config/privilege",
        "config/resource",
        *(f"cmd/{cb}" for cb in CALLBACK_SCRIPTS),
    }

    with tarfile.open(fpk_path, mode="r:gz") as fpk:
        members = {m.name.lstrip("./"): m for m in fpk.getmembers()}
        missing = sorted(required_outer - set(members.keys()))
        if missing:
            raise ValueError(f"Missing required FPK members: {missing}")

        manifest_raw = fpk.extractfile(members["manifest"]).read().decode("utf-8")
        if f"appname               = {APP_NAME}" not in manifest_raw:
            raise ValueError("manifest missing expected appname")
        if "\r\n" in manifest_raw:
            raise ValueError("manifest must use LF line endings")

        for name in ("cmd/main", *(f"cmd/{cb}" for cb in CALLBACK_SCRIPTS)):
            m = members[name]
            if (m.mode & 0o111) == 0:
                raise ValueError(f"{name} is not executable")
            raw = fpk.extractfile(m).read()
            if b"\r\n" in raw:
                raise ValueError(f"{name} contains CRLF line endings")

        for icon in ("ICON.PNG", "ICON_256.PNG"):
            raw = fpk.extractfile(members[icon]).read()
            if not raw.startswith(b"\x89PNG\r\n\x1a\n"):
                raise ValueError(f"{icon} is not a valid PNG")

        outer_priv = fpk.extractfile(members["config/privilege"]).read()
        outer_res = fpk.extractfile(members["config/resource"]).read()
        json.loads(outer_priv.decode("utf-8"))
        json.loads(outer_res.decode("utf-8"))

        app_bytes = fpk.extractfile(members["app.tgz"]).read()
        actual_md5 = hashlib.md5(app_bytes).hexdigest()
        m_chk = re.search(r"^checksum\s*=\s*([0-9a-f]{32})\s*$", manifest_raw, flags=re.MULTILINE)
        if not m_chk:
            raise ValueError("manifest missing checksum = <md5(app.tgz)>")
        if m_chk.group(1) != actual_md5:
            raise ValueError(f"manifest checksum mismatch: {m_chk.group(1)} != {actual_md5}")

    with tarfile.open(fileobj=io.BytesIO(app_bytes), mode="r:gz") as app_tar:
        app_members = {m.name.lstrip("./"): m for m in app_tar.getmembers()}
        required_inner = {
            "server/portal_server.py",
            "www/index.html",
            "ui/config",
            "ui/images/icon_64.png",
            "ui/images/icon_256.png",
            "config/privilege",
            "config/resource",
        }
        missing_inner = sorted(required_inner - set(app_members.keys()))
        if missing_inner:
            raise ValueError(f"Missing required app.tgz members: {missing_inner}")

        inner_priv = app_tar.extractfile(app_members["config/privilege"]).read()
        inner_res = app_tar.extractfile(app_members["config/resource"]).read()
        if inner_priv != outer_priv or inner_res != outer_res:
            raise ValueError("app.tgz config/privilege or config/resource differs from outer config")

        ui_cfg = json.loads(app_tar.extractfile(app_members["ui/config"]).read().decode("utf-8"))
        app_entry = ui_cfg.get(".url", {}).get(f"{APP_NAME}.Application", {})
        if app_entry.get("gatewayPrefix") != GATEWAY_PREFIX or app_entry.get("gatewaySocket") != "app.sock":
            raise ValueError("ui/config missing gatewayPrefix or gatewaySocket")

        html_text = app_tar.extractfile(app_members["www/index.html"]).read().decode("utf-8")
        for token in ("#F8F7F3", "#141311", "/app/workbench/", "/app/piweb/chat", "/app/health/", "/app/nutrition/", "/app/proxypanel/", "/app/desktop/", "/app/fluxdown/", "/ow/agent/", "/app/atlas-me/", "/_hub/system"):
            if token not in html_text:
                raise ValueError(f"portal index.html missing expected token: {token}")

    return {
        "ok": True,
        "path": str(fpk_path),
        "size_bytes": os.path.getsize(fpk_path),
        "checksum": actual_md5,
        "outer_count": len(members),
        "inner_count": len(app_members),
    }


def main() -> int:
    parser = argparse.ArgumentParser(description="Build & verify homehub-portal.fpk")
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT, help="Output .fpk file path")
    parser.add_argument("--verify", action="store_true", help="Verify the built .fpk archive")
    args = parser.parse_args()

    out = build_fpk(args.out)
    result = verify_fpk(out) if args.verify else {"ok": True, "path": str(out), "size_bytes": os.path.getsize(out)}
    print(json.dumps(result, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
