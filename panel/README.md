# Jacktor Audio — Panel Architecture & 4-Scenario Matrix

The `panel/` directory is cleanly separated into **4 focused directories**:

| Directory | Purpose | Default API Port |
| :--- | :--- | :---: |
| [`launcher/`](launcher/) | **Full KMP Compose Multiplatform Launcher** (`:composeApp`, `:androidApp`, `:desktopApp`) — Material 3, Ktor SSE, configurable endpoint | `80` or `8080` |
| [`bridge/`](bridge/) | **Universal Non-Root Bridge App** (USB Host API + embedded HTTP/SSE + optional Shizuku / Standard Root) — NO APatch, NO `.kpm`, NO `.img` | `8080` |
| [`universal/`](universal/) | **Universal Root + APatch/AAPatch/GKI Module** — vendor-neutral, conditional GKI `usb-serial.kpm`, NO vendor tweaks, NO `.img` | `80` |
| [`realme-bengal/`](realme-bengal/) | **Realme C15 (`RMX2195` / `RECE4244` / `bengal`) Exclusive** — vendor tweaks, Linux 4.19 `usb-serial.kpm`, patched `.img` | `80` |

Gradle creates a missing `local.properties` in the launcher and bridge projects when it finds an installed Android SDK through `ANDROID_HOME`, `ANDROID_SDK_ROOT`, or the standard user directory on Linux, macOS, or Windows. Existing files are preserved.

## Feature & Installation Matrix

| Feature | `bridge` (Non-Root) | `bridge` (Shizuku / Std Root) | `universal` (Root+APatch/GKI) | `realme-bengal` (RMX2195) |
| :--- | :---: | :---: | :---: | :---: |
| USB Host Serial @ 921,600 bps | Yes (UsbManager) | Yes (UsbManager) | `/dev/ttyUSB*` (native / GKI KPM) | `/dev/ttyUSB*` (4.19 KPM) |
| Embedded HTTP + SSE (`action=stream`) | Yes (`:8080`) | Yes (`:8080`, opt `80->8080`) | Yes (`:80` jacktor-api) | Yes (`:80` jacktor-api) |
| Webroot Dashboard | Yes (`assets/webroot`) | Yes (`assets/webroot`) | Yes (`httpd`) | Yes (`httpd`) |
| `panel/launcher/` KMP Client | Yes (`:8080`) | Yes (`:8080` / `:80`) | Yes (`:80`) | Yes (`:80` default HOME) |
| Non-Root ESP32 Bootloader Flash | Yes (DTR/RTS) | Yes (DTR/RTS) | `esputil` via API | `esputil` via API |
| Battery Optimization / Auto-Start | Manual prompt | Enhanced (Shizuku/Root) | Service daemon | Service daemon |
| Vendor Tweaks / 24/7 Battery Bypass | No | No | No | Yes (Bengal only) |

## WAJIB Diinstal vs JANGAN Diinstal

| Scenario | WAJIB Diinstal | JANGAN Diinstal |
| :--- | :--- | :--- |
| **`bridge` (Non-Root)** | `panel/bridge/` APK (+ optional `panel/launcher/` APK pointing to `:8080`) | `panel/universal/`, `panel/realme-bengal/`, `.kpm`, `.img` |
| **`bridge` (Shizuku / Standard Root)** | `panel/bridge/` APK + Shizuku app (optional) (+ optional `panel/launcher/` APK) | `panel/realme-bengal/`, Bengal `.kpm`, `.img` |
| **`universal` (Root + APatch/GKI)** | `panel/universal/modul/jacktor-audio-framework` (+ GKI KPM only if kernel lacks native `/dev/ttyUSB*`) + `panel/launcher/` APK | `panel/realme-bengal/`, Linux 4.19 Bengal `usb-serial.kpm`, `.img` |
| **`realme-bengal` (RMX2195 only)** | `panel/realme-bengal/` module + `panel/launcher/` APK (+ `image/*.img.xz` only for RMX2195 C.06) | Installing `realme-bengal` or `.img` on any non-RMX2195 device |

## Tools Commands by Target

```bash
# Sync root module
python3 tools/sync_module.py --target realme-bengal
python3 tools/sync_module.py --target universal

# Flash ESP32 firmware
python3 tools/upload.py panel --profile realme-bengal
python3 tools/upload.py panel --profile universal
python3 tools/upload.py panel --profile bridge
```
