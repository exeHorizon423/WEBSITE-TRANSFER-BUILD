# VirusTotal scan

Scan of the debug APK built by GitHub Actions (artifact `website-transfer-and-build-debug-arm64`).

- Report: https://www.virustotal.com/gui/file-analysis/YTRkNWI3ZDUzZDE5OGFlNmI5ZjZkMzAzMzNmZjYzNGM6MTc5NjU1ODg3OQ==
- File: `WEBSITE TRANSFER & BUILD.apk`, 15.14 MB
- Date: 2026-12-06
- Result: **0 / 67** security vendors flagged the file as malicious (tags: android, apk, contains-elf)

Notes
- `contains-elf` is expected: the APK bundles native libraries for the embedded Python runtime (arm64-v8a).
- Every build produces a different file, so this result applies only to that APK. Scan your own download at https://www.virustotal.com to check it.
- A clean scan is not a guarantee of safety. See the README section on the Play Protect warning for how to verify the app from its source.
