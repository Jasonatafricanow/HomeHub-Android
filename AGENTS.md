# HomeHub-Android Contributor & Agent Instructions

Authority order: current source code (`app/`, `nas-gateway/`) -> executable tests & build/CI config (`app/build.gradle.kts`, `.github/workflows/ci.yml`) -> [docs/ARCHITECTURE_AND_BOUNDARIES.md](docs/ARCHITECTURE_AND_BOUNDARIES.md) -> `README.md`.

## Security, Auth & Dual-Toolchain Invariants

- **Single-token cookie isolation (`nas-gateway/gateway.py`)**: Downstream backend secrets (`/run/secrets/*`, `.env`) stay strictly server-side; never expose internal tokens to WebViews, HTML/JS responses, or logs. Preserve `HttpOnly; SameSite=Lax` on `zhongshu_sid`, `Path=/_hub/qr` on `zhongshu_qr_claim`, rate limits, and `ALLOWED_NETS` (RFC 1918 + Tailscale `100.64.0.0/10` / `fd7a:115c:a1e0::/48` + loopback).
- **Parameterized hosts & zero personal leaks**: Keep `AndroidManifest.xml` App Links parameterized via `manifestPlaceholders` (`HUB_TAILSCALE_HOST`, `HUB_TAILSCALE_IP`, `HUB_LAN_HOST` with RFC 5737/example defaults). Never commit real `tail*.ts.net` domains, personal IPs, API keys, private PEM blocks, or release keystores (enforced by CI secret guard).
- **Strict deep-link & failover guards**: Preserve `HubDeepLink.kt` allowlisting (reject `javascript:`, `file:`, non-HTTP schemes, and `..` traversal) and LAN ↔ Tailscale failover idempotency in `ChatClient.kt`, `HubGatewayClient.kt`, and `HubWebPane.kt`.
- **Dual-component parity**: Changes spanning auth, `/_hub/*` routes, deep links, or portal packaging must keep `app/` (Kotlin/Compose) and `nas-gateway/` (Python stdlib + FPK) aligned.

## Verification Gates

- Run Android JVM unit tests: `./gradlew testDebugUnitTest --no-daemon`
- Run gateway unit & QR auth tests: `pytest nas-gateway/ -q`
- Verify fnOS portal archive integrity: `python nas-gateway/portal/build_fpk.py --verify`

## Information Density & Anti-Entropy Ratchets

- **Untrusted boundaries**: HTTP/WS proxy & QR challenge handlers (`nas-gateway/gateway.py`, `portal/portal_server.py`), deep-link parsing (`HubDeepLink.kt`), SSE/JSON network parsers (`ChatClient.kt`, `HubGatewayClient.kt`, `ProxyModels.kt`), and BLE/Health Connect ingestion (`MiWearProto.kt`, `HealthConnectMapper.kt`). Validate once at the boundary; keep internal state transitions free of silent exception swallows.
- **Test hygiene**: Test real parsing, auth, failover, and protocol framing directly (`test_gateway_open.py` and `app/src/test/`); avoid brittle internal mocks or weakening CI checks.
- **Net-LOC discipline**: Prefer shrinking or neutral diffs on fixes/refactors; keep Compose UI and gateway routing cohesive without speculative abstractions.
