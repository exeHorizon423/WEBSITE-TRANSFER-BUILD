# Runtime setup

| Component | Delivery | Notes |
|---|---|---|
| Python 3.12 + Flask 3.0.3, Werkzeug, Jinja2, requests | Bundled in the APK (Chaquopy) | Extracted on first launch; status in *Runtime Manager* |
| cloudflared | Downloaded on first use of Cloudflare | `github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-arm64` |
| ngrok agent v3 | Downloaded on first use of ngrok | `bin.equinox.io/.../ngrok-v3-stable-linux-arm64.tgz` (mirror: ngrok-agent.s3.amazonaws.com) |
| Node.js | Optional, downloaded from a URL you provide | Needs an Android/Linux ARM64 build with `bin/node` |

Every download: HTTPS only, resumable, 3 attempts, ELF AArch64 header check, `chmod +x`, then a self-test
(`--version`). A binary that fails the self-test is deleted and the failure is shown; the app never claims a
tunnel is running unless the tool printed a real public URL.

## How Python sessions work
Each session runs your entry file with `runpy` in its own thread. `app.run()` is intercepted: host is forced to
127.0.0.1, the port is the session port, debug/reloader are off. A script that only defines `app` is served
automatically. Folder without a script = static site. Stop shuts the server down (and interrupts the thread).

## targetSdk 28
Android 10+ forbids executing files from app storage for apps targeting API 29+. Because cloudflared/ngrok/node are
downloaded executables, `targetSdkVersion` is 28 (installable on Android 8–15, not Play-Store eligible).

## DNS on Android
Go binaries read `/etc/resolv.conf`, which Android lacks. For Cloudflare the app tries to run a tiny DNS forwarder
on 127.0.0.1:53; if the device forbids binding port 53 the tunnel log says so. ngrok gets `dns_resolver_ips` in its config.
