# Architecture, Security Model & Honest Engineering Boundaries

This document captures the protocol boundaries, security invariants, failover state machine, verification surface, and known open limits of **`HomeHub-Android`** and **`nas-gateway/`**. For product overview and quick start, see [`README.md`](../README.md).

---

## 1. End-to-End Trust & Routing Architecture

`HomeHub` separates **mobile UX & edge sync** (`app/`, Jetpack Compose) from **single-entry authentication & secret injection** (`nas-gateway/gateway.py`):

```text
HomeHub-Android (Jetpack Compose · v1.5.21)
   │  LAN (hub.local) ──auto failover──► Tailscale (hub.example.ts.net)
   │  Owner Token / QR Challenge Confirm (CameraX + ZXing)
   ▼
nas-gateway (:8780 HTTP / :8443 TLS · v1.3.4)
   ├─► Session Auth      [Owner Token verified vs WorkBench -> HttpOnly; SameSite=Lax cookie + lockout]
   ├─► QR Challenge Auth [/_hub/qr/start -> /info -> /confirm -> /poll + HttpOnly claim cookie]
   ├─► Network Guard     [RFC 1918 + 100.64.0.0/10 Tailscale + loopback only; 403 outside]
   ├─► Prefix Rewriter   [HTML/JS/WS proxy injection; backend tokens stay strictly server-side]
   └─► fnOS Portal FPK   [nas-gateway/portal/: Unix socket / TCP portal + 13-service probe]
```

### Core Structural Invariants

1. **Single-Token Gateway Isolation**: Downstream backend tokens (`home-console`, WorkBench, Health, Mind-Runtime, Mihomo) are loaded exclusively on the server side via `/run/secrets/*` or `.env` and injected by `nas-gateway`. Mobile WebViews and desktop browsers receive only an `HttpOnly; SameSite=Lax` gateway session cookie (`zhongshu_sid`).
2. **QR Challenge-Response Login (`v1.5.21` / `gateway 1.3.4`)**:
   - Desktop calls `POST /_hub/qr/start` and receives a short-lived challenge code (`120s` TTL, capped at 256 active challenges, per-IP rate limits on `start`, `poll`, and `confirm`) plus an `HttpOnly` claim cookie (`zhongshu_qr_claim`) bound strictly to `Path=/_hub/qr`.
   - Mobile scans the QR code (`CameraX` + `ZXing`), inspects device/origin metadata via `/_hub/qr/info`, and explicitly approves via `POST /_hub/qr/confirm` with its verified Owner Token.
   - Desktop's `GET /_hub/qr/poll` exchanges the approved claim cookie for a session cookie — zero Owner Token typing on shared or desktop browsers.
3. **LAN ↔ Tailscale Automatic Failover**: `ChatClient`, `HubGatewayClient`, and `HubWebPane` probe the primary LAN origin first and fail over transparently to the configured Tailscale origin when off-LAN, preserving active chat keep-alive state without duplicating messages.
4. **Strict Deep-Link & WebView Confinement**:
   - `AndroidManifest.xml` parameterizes App Link hosts via Gradle `manifestPlaceholders` (`HUB_TAILSCALE_HOST`, `HUB_TAILSCALE_IP`, `HUB_LAN_HOST`) with RFC 5737 / example defaults.
   - `HubDeepLink` rejects `javascript:`, `file:`, and non-HTTP schemes, strips `..` traversal segments, and confines in-app WebView navigation to verified gateway origins.
5. **Wearable Edge & Health Connect Sync**:
   - `dev.miband11.bridge` implements byte-exact MiWear Protobuf2 framing and BLE/SPPv2 bridging alongside `BandLocalRawVault` and `BandRadioPowerPolicy`.
   - `HealthConnectSyncWorker` runs incremental background sync into the local health hub without vendor cloud round-trips.

---

## 2. Verification Matrix

Automated verification runs in GitHub Actions (`.github/workflows/ci.yml`) on Ubuntu (Python 3.12 + JDK 17):

| Job / Suite | Command | Coverage |
| :--- | :--- | :--- |
| Gateway Unit & Auth Tests | `pytest nas-gateway/ -q` | **26 tests** covering gateway auth, cookie isolation, `X-Zhongshu-Gateway` capability headers, deep-link bridge, and `v1.3.4` QR challenge lifecycle (`start`/`info`/`confirm`/`poll`/expiry/rate-limit) |
| fnOS Portal FPK Verification | `python nas-gateway/portal/build_fpk.py --verify` | Deterministic archive structure, checksum & inner config verification |
| Android JVM Unit Tests | `./gradlew testDebugUnitTest --no-daemon` | **23 Kotlin test suites (100+ tests)** across `QrLoginTest`, `HubDeepLinkTest`, `HubModelsTest`, `ProxyModelsTest`, `ChatMergeTest`, `WaveA`–`WaveD` hardening, `HealthConnectMapperTest`, `MiWearBridgeProtocolTest`, and BLE power/vault guards |
| Release APK Build (Local/Pre-Release) | `./gradlew assembleRelease` | Verified on Android SDK 35 toolchain prior to public cutover |
| Secret / Tailnet Leak Guard | CI `grep` gate | Blocks accidental API keys, private PEM blocks, or real `tail*.ts.net` hostnames |

---

## 3. Honest Open Boundaries

To keep engineering claims strictly bounded:

- **Self-Hosted Ecosystem Target**: `HomeHub` is purpose-built for a self-hosted personal AI stack (`Agent-WorkBench`, `home-console`, Mihomo, `miband11-personal-terminal`, `Atlas`). Standalone use without `nas-gateway` or compatible upstream endpoints is limited to configuration/offline UI states.
- **No Instrumented On-Device CI**: GitHub Actions runs all JVM unit tests (`testDebugUnitTest`), Python gateway tests, and FPK verification; physical CameraX QR scanning, Bluetooth SPP/BLE radios, and Health Connect permissions require an Android device and are verified on-hardware rather than on headless CI emulators.
- **Debug Signing Default in Gradle**: `buildTypes.release` defaults to debug signing in the public repository so contributors can compile cleanly without private keystores; production distribution requires supplying your own release signing config.
- **Private Network Threat Model**: `nas-gateway` assumes deployment inside a LAN / Tailscale overlay (`ALLOWED_NETS` enforces RFC 1918 + CGNAT + loopback) rather than direct unproxied exposure to the public Internet without TLS termination and WAF hardening.
- **Chinese-First UI & Customizable Proxy Wheel Presets**: Both the Compose mobile client and the unified gateway portal currently ship with Chinese-first UI strings (`zh-CN`; full multi-language i18n is pending), and the 4-stop proxy rotary wheel (`ProxyModels.kt`) ships with neutral example group presets (`PrimaryPhone`, `区域A/B/C`, `智能分流`) intended to be customized to match each deployment's Mihomo selector names.
