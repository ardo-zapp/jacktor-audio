# Jacktor Audio — Realme C15 Bengal Exclusive (`panel/realme-bengal/`)

> **WARNING**: This directory is **STRICTLY** for **Realme C15 Qualcomm Edition (`RMX2195` / `RECE4244` / `bengal`)** running Realme UI 2.0 C.06 base firmware.
> Installing this module, its Linux 4.19 `usb-serial.kpm`, or `image/*.img.xz` on any other device may cause bootloops or hard bricks.

## Strict Device-Model Guard
Enforced in:
- `panel/realme-bengal/scripts/check_device_guard.sh` (dry-run testable)
- `panel/realme-bengal/modul/jacktor-audio-framework/customize.sh` (calls `abort` on mismatch)
- `panel/realme-bengal/modul/jacktor-audio-framework/service.sh` (exits safely on mismatch)
- `tools/sync_module.py --target realme-bengal` (remote SSH guard before syncing)

For other devices, use:
- **`panel/universal/`** — Root + APatch / AAPatch / GKI
- **`panel/bridge/`** — Non-Root / Shizuku / Standard Root (no APatch)

## Dry-Run Test
```bash
# Incompatible device -> exit 1
JACKTOR_MOCK_MODEL="Pixel 8" JACKTOR_MOCK_DEVICE="shiba" JACKTOR_MOCK_PLATFORM="zuma" sh panel/realme-bengal/scripts/check_device_guard.sh
# Compatible Realme C15 -> exit 0
JACKTOR_MOCK_MODEL="RMX2195" JACKTOR_MOCK_DEVICE="RECE4244" JACKTOR_MOCK_PLATFORM="bengal" sh panel/realme-bengal/scripts/check_device_guard.sh
```
