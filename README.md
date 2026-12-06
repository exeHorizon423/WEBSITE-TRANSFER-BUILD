# WEBSITE TRANSFER & BUILD

Developer: **EXE Horizon** · Android (ARM64 / arm64-v8a) · Kotlin + embedded CPython (Chaquopy)

Standalone Android app that (1) builds and runs Python / Flask / static websites on the phone and
(2) publishes a localhost port to a public URL with a Cloudflare Tunnel or ngrok. No backend server;
the account is local (PBKDF2-SHA256 hash).

## Build with GitHub Actions
1. Push to `main`, or open **Actions → Android Build (ARM64 APK) → Run workflow**.
2. When the run is green, open it and download the artifact **website-transfer-and-build-debug-arm64** (a zip containing the APK).
3. If the run fails, open the failed step to read the log; build reports are uploaded as `build-reports`.

`release.yml` is manual only and creates a **draft** release; signing uses GitHub Secrets
(`WTB_KEYSTORE_BASE64`, `WTB_KEYSTORE_PASSWORD`, `WTB_KEY_ALIAS`, `WTB_KEY_PASSWORD`). Nothing is hard-coded.

## Local build
JDK 17, Android SDK 34, Python 3.12 on PATH: `./gradlew assembleDebug`

## Docs
- [docs/RUNTIME_SETUP.md](docs/RUNTIME_SETUP.md) – how the runtimes work
- [docs/TESTING.md](docs/TESTING.md) – device test checklist and test report
- [docs/LIMITATIONS.md](docs/LIMITATIONS.md) – known limitations
