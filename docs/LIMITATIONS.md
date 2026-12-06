# Known limitations
- **Not tested on a physical device.** CI builds and validates the APK (run 47631641717 passed); runtime behaviour on a phone is covered only by the checklist in docs/TESTING.md.
- Cloudflare quick tunnels on Android depend on the DNS forwarder binding 127.0.0.1:53 (may be blocked by the OS); if so cloudflared cannot resolve Cloudflare's edge and the app shows the error instead of a URL.
- Executing downloaded binaries requires the targetSdk-28 trick; a future Android version or OEM policy may block it (the self-test reports this).
- No official Node.js build for Android exists; you must supply an ARM64 build URL. Node sessions run only built-in modules (no `npm install`).
- Python sessions share one interpreter: a global `os.chdir`, `sys.modules` and CPU/GIL are shared between sessions. Code blocked in C calls may not be interruptible by Stop.
- Only bundled packages (Flask stack, requests) import; `pip install` at runtime is not available.
- Release signing needs your own keystore as GitHub Secrets.
