# Testing

## Automated (what has actually been run)
| Suite | Where | Result |
|---|---|---|
| `tests/python/test_runner.py` (9 tests: Flask+templates, port override, two isolated sessions, port conflict, error log, static site, WSGI-only app, stopping a busy loop, address-in-use) | host CPython 3.13, run during development and in CI | **9/9 passed** locally |
| `CoreTest.kt` (URL validation, path safety, PBKDF2, ELF check, URL parsing, zip-slip) | `./gradlew testDebugUnitTest` in CI | passed in CI |
| APK build + validation (ARM64 only, Python bundled, signature) | GitHub Actions | passed in CI (artifact website-transfer-and-build-debug-arm64) |

## Device checklist (ARM64 phone, Android 8+)
1. Install APK → create account → relaunch → login works; wrong password rejected.
2. Runtime Manager shows Python 3.12 + Flask ready.
3. Create Project → New file `app.py` (Flask starter) → Save & Run → console shows "Serving on http://127.0.0.1:8080"; Open in Chrome shows the page.
4. Upload a Flask `.zip` with `templates/` → Start → page renders; edit a file, Stop, Start → change visible.
5. Two sessions on 8080 and 8081 run simultaneously; stop one, other stays up.
6. Lock the screen 5 min → servers still reachable (notification visible; battery exemption set).
7. Public URL Transfer → Cloudflare → first run downloads cloudflared with progress → real `*.trycloudflare.com` URL appears → open it from another network.
8. ngrok → save token → download agent → real `*.ngrok*` URL → Stop Tunnel ends it.
9. Wrong port (nothing listening) is rejected with a clear message; `http://example.com:80` rejected.
10. Airplane mode during download → error + Retry works and resumes.
11. Runtime Manager: remove / re-download; Download Manager: clear cache.
