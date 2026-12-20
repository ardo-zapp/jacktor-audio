# Jacktor Audio — Realme C15 Bengal Exclusive (`panel/realme-bengal/`)

> **WARNING**: This directory is **STRICTLY** for **Realme C15 Qualcomm Edition (`RMX2195` / `RECE4244` / `bengal`)** running Realme UI 2.0 C.06 base firmware.
> Installing this module, its Linux 4.19 `usb-serial.kpm`, or `image/*.img.xz` on any other device may cause bootloops or hard bricks.

## Repository layout

| Path | Contents |
| --- | --- |
| [bin/](bin/README.md) | ARM64 utilities and shared native defaults |
| [kpm/](kpm/README.md) | CP210x driver for the Bengal Linux 4.19 kernel |
| [modul/](modul/README.md) | Installer, boot services, system overlay and WebUI |
| [scripts/check_device_guard.sh](scripts/check_device_guard.sh) | Standalone model and platform check |
| [image/](image/) | Compressed partition images for this profile |

## Partition images

[boot.img.xz](image/boot.img.xz) and [vbmeta.img.xz](image/vbmeta.img.xz) belong to the RMX2195 C.06 base. The model guard checks device properties. It cannot verify the installed firmware revision or validate a partition image. Keep these assets out of Universal Root and Bridge installations.

## Strict Device-Model Guard
Enforced in:
- `panel/realme-bengal/scripts/check_device_guard.sh` (dry-run testable)
- `panel/realme-bengal/modul/jacktor-audio-framework/customize.sh` (calls `abort` on mismatch)
- `panel/realme-bengal/modul/jacktor-audio-framework/service.sh` (exits safely on mismatch)
- `tools/sync_module.py --target realme-bengal` (remote SSH guard before syncing)

See the [profile comparison](../README.md) for alternatives.
- [Universal Root](../universal/README.md) for rooted ARM64 devices
- [Bridge](../bridge/README.md) for Android USB Host access

## Dry-Run Test

Run from the repository root.
```bash
# Incompatible device -> exit 1
JACKTOR_MOCK_MODEL="Pixel 8" JACKTOR_MOCK_DEVICE="shiba" JACKTOR_MOCK_PLATFORM="zuma" sh panel/realme-bengal/scripts/check_device_guard.sh
# Compatible Realme C15 -> exit 0
JACKTOR_MOCK_MODEL="RMX2195" JACKTOR_MOCK_DEVICE="RECE4244" JACKTOR_MOCK_PLATFORM="bengal" sh panel/realme-bengal/scripts/check_device_guard.sh
```
