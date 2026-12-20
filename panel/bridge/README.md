# Jacktor Audio Bridge (`panel/bridge/`)

Universal **Non-Root** Android USB Host bridge + embedded HTTP/SSE server for Jacktor Audio.
Contains **NO** APatch/Magisk module scripts, **NO** `.kpm` kernel drivers, and **NO** `.img` partition images.

## Features
- **Baseline Non-Root**:
  - Foreground Service + `PARTIAL_WAKE_LOCK`
  - Android `UsbManager` USB Host serial (CP210x, CH340/CH341, FTDI, PL2303, CDC-ACM @ `921,600 bps`) with runtime permission
  - Embedded HTTP/1.1 + SSE server on configurable unprivileged port (default `8080`) serving Jacktor API (`login`, `status`, `stream`, `send_cmd`, `upload_file`, `flash_status`, `languages`) and synced `assets/webroot/`
  - `X-Jacktor-Token` auth (no `su` required)
  - Non-root ESP32 ROM bootloader DTR/RTS sync helper (`Esp32Flasher.kt`)
- **Optional Shizuku / Standard Root Enhancements**:
  - Runtime detection (`NON_ROOT` / `SHIZUKU` / `STANDARD_ROOT`)
  - Battery optimization whitelist prompt
  - Optional `iptables` port `80 -> 8080` forward (standard root only)

## Build
```bash
cd panel/bridge
./gradlew assembleDebug
```

## WAJIB / JANGAN
- **WAJIB**: Install `panel/bridge/` APK (+ optional `panel/launcher/` APK pointing to `:8080`).
- **JANGAN**: Install `panel/universal/`, `panel/realme-bengal/`, `.kpm`, or `.img` files on non-root / non-APatch devices.
