# HomeHub Android & Unified NAS Gateway

[![CI](https://github.com/Jasonatafricanow/HomeHub-Android/actions/workflows/ci.yml/badge.svg)](https://github.com/Jasonatafricanow/HomeHub-Android/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-Jetpack%20Compose%20%C2%B7%20API%2026%2B-3DDC84)](app/build.gradle.kts)
[![Version](https://img.shields.io/badge/Version-v1.5.21-0A66C2)](app/build.gradle.kts)

English | [简体中文](README.zh-CN.md) · Web companion: **[home-console](https://github.com/Jasonatafricanow/home-console)** · [llms.txt](llms.txt)

**One native Android hub + single-entry reverse-proxy gateway (`nas-gateway/`) for your entire self-hosted personal AI stack — one Owner Token, QR login, automatic LAN ↔ Tailscale failover, and zero backend secrets exposed to mobile WebViews.**

Self-hosting AI agents, a task workbench, a proxy router, health telemetry, and remote desktops quickly fractures on mobile into half a dozen broken LAN bookmarks, separate logins, and clunky phone browsers. **HomeHub** puts a single authenticated Python gateway (`nas-gateway/`) in front of all services and pairs it with a warm-paper / warm-ink Jetpack Compose Android app featuring native SSE agent chat, QR challenge auth (`v1.5.21`), interactive approval & noVNC takeover cards, Health Connect + BLE wearable sync, and 4 home-screen widgets.

<p align="center">
  <img src="docs/images/homehub-gateway-demo.gif" alt="HomeHub Unified Gateway live demo: Warm Paper and Warm Ink QR challenge login and 13-service Unified Portal" width="880">
</p>

<p align="center">
  <img src="docs/images/homehub-android-architecture.svg" alt="Fragmented mobile bookmarks vs HomeHub Android and Unified NAS Gateway" width="880">
</p>

## Why HomeHub

| Single-Token + QR Auth (`v1.5.21`) | 5-Tab Native Compose Client | Widgets & Edge Sync |
| :---: | :---: | :---: |
| **1 Owner Token** unlocks every service · **CameraX QR login** (`gateway 1.3.4` challenge auth) · HttpOnly cookie + server-side secret injection | **Workbench · Agent SSE · Proxy · Architecture · More** · automatic **LAN ↔ Tailscale failover** · in-app **noVNC** takeover overlay | **4 Home-Screen Widgets** (Todo `2x3`/`2x1`, Band `4x2`, Proxy Wheel `2x2`) · **Health Connect** incremental sync · **BLE wearable bridge** · fnOS FPK portal |

## Key Features

### 5-Tab Native Android Client (`app/`)
- **Workbench**: Native deliverable sign-off and approval cards, human-in-the-loop replies, NOW/NEXT focus queue, triage recommendations, and tablet/foldable split-pane detail view.
- **Agent**: Keep-alive native SSE chat with multi-agent switching (header & tab label adapt to configured agent names), streaming markdown + code/table rendering, interactive governance cards (payment/credential approval, desktop takeover, vault fill, WorkBench confirmation, errand progress), and an 8-section management drawer.
- **Proxy**: Native Mihomo / Clash controller with mode switching (`rule` / `global` / `direct`), per-device exit routing, latency telemetry, and embedded full panel.
- **Architecture**: Live multi-device executor status, closed-loop stage board, blocker triage, and one-tap in-app noVNC desktop overlay.
- **More**: Memory Graph, Mind Runtime Observation Window, Unified Health Console, FluxDown download manager, configurable External Admin Panel, Health Connect incremental sync, BLE wearable bridge, and sports track importer.
- **QR Login (`v1.5.21`)**: Built-in CameraX + ZXing QR scanner paired with `nas-gateway` challenge-response auth so desktop browsers can sign in via phone approval without typing the Owner Token.

### Home-Screen Widgets & Deep Links
- **Today Focus (`2x3`)** & **Compact Todo (`2x1`)**: Live NOW task, next queue, quick complete & quick add.
- **Band & Health (`4x2`)**: Battery, steps, heart rate, sleep summary, and one-tap water logging.
- **Proxy Exit Wheel (`2x2`)**: Compact bi-directional selector to switch device & exit route from the home screen.
- **App Shortcuts & Deep Links**: `zhongshu://` / `homehub://` and HTTPS App Links (`/open/*`, `/_hub/open/*`) with strict allowlisting and path-traversal rejection.

## Quick Start

### 1. Deploy the Unified NAS Gateway (`nas-gateway/`)

```bash
cd nas-gateway
cp .env.example .env
cp compose.example.yaml compose.local.yaml
# Edit .env with your LAN/Tailscale origins, service ports, and data paths
docker compose -f compose.local.yaml up -d
```

See [nas-gateway/.env.example](nas-gateway/.env.example) for all gateway variables (`HUB_LAN_ORIGIN`, `HUB_TS_ORIGIN`, `HUB_NODE_NAME`, `HUB_ADMIN_CONSOLE_URL`, `HUB_PRIMARY_AGENT_LABEL`, etc.).

Verify the optional fnOS portal package (FPK):

```bash
python nas-gateway/portal/build_fpk.py --verify
```

### 2. Build the Android App (`app/`)

App-link hosts in `AndroidManifest.xml` are parameterized via Gradle `manifestPlaceholders` (defaults: `hub.example.ts.net`, `198.51.100.10`, `hub.local`). Override via `-P` flags or `~/.gradle/gradle.properties`:

```bash
./gradlew assembleRelease \
  -PHUB_TAILSCALE_HOST=my-nas.tailnet.ts.net \
  -PHUB_TAILSCALE_IP=100.64.0.10 \
  -PHUB_LAN_HOST=192.168.1.10
```

Run unit tests and gateway tests:

```bash
./gradlew testDebugUnitTest
pytest nas-gateway/
```

## Engineering Docs & Security Boundaries

- **[Architecture, Security Model & Honest Boundaries](docs/ARCHITECTURE_AND_BOUNDARIES.md)** — QR challenge-response protocol (`v1.3.4`), LAN ↔ Tailscale failover state machine, single-token `HttpOnly` cookie isolation, deep-link sanitization, CI verification matrix, and explicit open boundaries.
- **[Gateway Environment Template](nas-gateway/.env.example)** — full list of configurable service origins, labels, and secret mount paths.

## License

[MIT](LICENSE)
