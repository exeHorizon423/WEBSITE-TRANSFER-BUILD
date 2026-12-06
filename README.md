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
- [docs/VIRUSTOTAL.md](docs/VIRUSTOTAL.md) – VirusTotal scan of a build

## "Unsafe app" / Play Protect warning
Android may show *"Unsafe app blocked"* or *"App not scanned"* when you install the APK. This is expected for this project:

- The APK is built by GitHub Actions and signed with the **debug key** (no Play Store signature, no reputation history).
- The app is sideloaded, not installed from Google Play.
- Play Protect also flags apps that **download and run native executables** (cloudflared, ngrok, node) and use `targetSdk 28`; this app does both by design (see `docs/RUNTIME_SETUP.md`).

A warning is therefore not evidence of malware, and a clean VirusTotal result is not a guarantee either. The way to verify is the source:
- All code is in this repository and the APK is produced by the public workflow in `.github/workflows/android-build.yml`.
- Network access: only the downloads listed in `docs/RUNTIME_SETUP.md` (cloudflared from github.com, ngrok from bin.equinox.io / ngrok-agent.s3.amazonaws.com, an optional Node.js URL **you** enter) and the tunnels you start.
- Account and ngrok token stay on the device (PBKDF2 hash / Android Keystore). Nothing is sent to the developer.

To install: *Install anyway* (or Play Protect → *More details* → *Install anyway*). Only install APKs you downloaded yourself from this repository's Actions artifacts.
