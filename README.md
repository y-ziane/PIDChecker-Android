# PID Key Checker — Android Port

[![Download Android APK](https://img.shields.io/badge/Download_APK-v5.1.0_(1.52_MB)-115EA3?style=for-the-badge&logo=android&logoColor=white)](https://github.com/y-ziane/PIDChecker-Android/releases/latest/download/PIDKeyChecker-v5.1.0-android.apk)
[![All Releases](https://img.shields.io/badge/Releases-android--v5.1.0-292929?style=for-the-badge&logo=github&logoColor=white)](https://github.com/y-ziane/PIDChecker-Android/releases)

> **Android Port Notice:** This repository is a fork of [ja7ad/PIDChecker](https://github.com/ja7ad/PIDChecker) by **Javad (BlackRouter)**, adding a full native **Android (Kotlin + Jetpack Compose)** port in [`android/`](android/) alongside the original Rust desktop / CLI / REST API project.

## Android App Features

Built with a Fluent 2 Dark interface matching the desktop application, the Android port includes every feature of PID Key Checker except Windows-specific license inspection and `pidgenx.dll` legacy validation:

- **Key Checker:** Offline decoding and validation of `pkey2009` Microsoft product keys (Windows 8/8.1/10/11, Windows Server, Office 2013–2024, Visual Studio, SQL Server, Exchange, SharePoint, etc.) against all 121 pkeyconfig files (`3,304` products) pre-compiled into a fast binary asset (`pkeydb.pkdb`), plus online MAK remaining-activation and blocked (`0x67`) lookups against Microsoft's BatchActivation service.
- **Batch Check:** Paste keys or arbitrary text to auto-detect keys, run parallel offline validation and chunked concurrent online MAK lookups with live progress, tap any result to inspect its full report, and copy or share CSV output.
- **Blocked Keys:** Persistent local blocklist database with auto-recording for keys Microsoft reports as blocked (`0x67`) or in revoked key ranges, plus manual add (with optional note), remove, and lookup.
- **Server & Settings:** Embedded HTTP/1.1 REST API server exposing all `/api/v1` endpoints (`health`, `check`, `check/batch`, `errors`, `blocklist`, `apikeys`) with optional Bearer / `X-API-Key` authentication, GCRA rate limiting (`RateLimit-*` / `Retry-After` headers), CORS, LAN (`0.0.0.0`) binding, configurable result cache, and live **Catalog Sync** from GitHub `data/manifest.toml` with SHA-256 verification and hot reload.
- **API Keys:** Generate opaque `pkc_…` bearer tokens (256-bit random, only SHA-256 hashes stored), assign `user` or `admin` roles, set optional expiry in days, track usage, revoke, and delete keys.
- **About:** App build info, database statistics, and attribution to the upstream project.

> **Platform limitations on Android:**
> - **This PC** (installed Windows/Office licenses and one-click `slmgr` activation) is desktop Windows-only and omitted on Android.
> - **Legacy keys (`pkey2005` — Vista / Windows 7 / Office 2010)** require Microsoft's Windows-only `pidgenx.dll` and are reported as `Unsupported` on Android (same as non-Windows builds of the Rust app).

### Download & Install (Android)

- **[Direct Download: PIDKeyChecker-v5.1.0-android.apk (1.52 MB)](https://github.com/y-ziane/PIDChecker-Android/releases/latest/download/PIDKeyChecker-v5.1.0-android.apk)** — requires Android 8.0 (API 26) or newer.
- Checksums and release notes are available on the [Releases page](https://github.com/y-ziane/PIDChecker-Android/releases).

### Build the Android APK from Source

Requirements: JDK 17+ (or Android Studio JBR), Android SDK (API 36), and Python 3.11+ (only needed if regenerating `pkeydb.pkdb` after updating `data/`).

```bash
# Optional: regenerate android/app/src/main/assets/pkeydb.pkdb from data/
python android/scripts/build_pkeydb.py

# Run unit tests and build release + debug APKs
cd android
./gradlew testDebugUnitTest assembleRelease assembleDebug
```

Built APKs are written to:
- `android/app/build/outputs/apk/release/app-release.apk`
- `android/app/build/outputs/apk/debug/app-debug.apk`

---

## Original Project (Rust — Windows Desktop, CLI & REST API)

A Rust rewrite of PID Key Checker for Windows: it validates Microsoft product keys offline, shows the product, edition, channel and IDs, checks remaining MAK activations and blocked status with Microsoft, and exposes everything through a Fluent-style desktop app (Iced), a CLI and a REST API (actix-web).

![PID Key Checker 5 on Windows 11](docs/img/screenshot.png)

### Features
- Offline validation of Windows, Windows Server, Office, SQL Server, Exchange, SharePoint, Visual Studio and other Microsoft keys, against 120+ pkeyconfig files (3,304 products).
- Detects the product directly from the key. For Windows 8+ / Office 2013+ keys, the group ID is decoded and looked up in an index, so a check takes microseconds.
- Legacy Vista / 7 / Office 2010 keys are verified through Microsoft's `pidgenx.dll` (Windows only).
- Full details per key: product, description, edition, license type and channel, part number, Product ID, Extended PID, SKU ID, Crypto ID, serial and security value. There's also a plain-language note on what the key type can do (Retail, OEM, MAK, GVLK, CSVLK).
- Online lookup through Microsoft's activation service: remaining MAK activations, and whether the key is blocked (`0x67`).
- Batch checking, local blocked-keys database, result cache, activation error-code explanations (`0xC004C003`, `0xC004F074`, …), REST API, and catalog sync.

### REST API

Base URL `http://host:port/api/v1`. Authenticate with `Authorization: Bearer pkc_…` or `X-API-Key: pkc_…`.

| Method | Path | Role |
|---|---|---|
| GET | `/health` | none |
| GET | `/check/{key}?online=true` | user |
| POST | `/check` `{"key": "...", "online": true}` | user |
| POST | `/check/batch` `{"keys": [...], "online": false}` | user |
| GET | `/errors`, `/errors/{code}` | user |
| GET | `/blocklist`, `/blocklist/{key}` | user |
| POST | `/blocklist` `{"keys": [...], "note": "..."}` | admin |
| POST | `/blocklist/remove` `{"keys": [...]}` | admin |
| DELETE | `/blocklist/{key}` | admin |
| GET / POST | `/apikeys` `{"name", "role", "expires_in_days"}` | admin |
| POST | `/apikeys/{id}/revoke` | admin |
| PUT | `/apikeys/{id}/ratelimit` `{"requests_per_minute": 600}` | admin |
| DELETE | `/apikeys/{id}` | admin |

### Build (Rust)

```bash
cargo build --release                                       # native
cargo xwin build --release --target x86_64-pc-windows-msvc  # Windows x64 from macOS/Linux
cargo xwin build --release --target aarch64-pc-windows-msvc # Windows ARM64
cargo build --release --no-default-features                 # headless (no GUI)
cargo test
```

### Credits

Original Rust project, pkeyconfig catalog, and design by **Javad (BlackRouter)** — [https://github.com/ja7ad/PIDChecker](https://github.com/ja7ad/PIDChecker).
