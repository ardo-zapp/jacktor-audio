# Jacktor Audio Framework — Universal Root / APatch / GKI (`panel/universal/`)

Vendor-neutral root module for **APatch / AAPatch / KernelSU / Magisk** devices.
Contains **NO** Realme/Oppo/`bengal` vendor code or spoofing and **NO** `.img` files.

## Conditional `usb-serial.kpm` (GKI-Oriented)
Both `customize.sh` and `service.sh` (plus standalone testable `scripts/check_usb_serial_kpm.sh`) check for **native `/dev/ttyUSB*` support** first:
- Checks `/dev/ttyUSB*`, `/proc/tty/drivers`, `/sys/bus/usb-serial`, `/sys/module/usbserial`, `/sys/bus/usb/drivers/{ch341,cp210x,ftdi_sio,pl2303}`, and `/proc/config.gz`.
- If native support exists → **SKIP** KPM install & load.
- If absent → loads `kpm/gki-<major.minor>/usb-serial.kpm` **only if** present and compatible (`aarch64`, APatch `/data/adb/ap`, matching GKI family `5.10`/`5.15`/`6.1`/`6.6`). Otherwise safely skips without crash/bootloop.

### Status of GKI KPM Source
`panel/universal/kpm/usb-serial/usb_serial_gki.c` is a **full GKI port** of the CP210x `/dev/ttyUSB0..ttyUSB7` driver (8-port slots, 16KB TX ring buffer, RX/TX kthreads, dynamic termios/baud up to 3,000,000 bps, DTR/RTS/flow/break/purge, ioctl, hotplug-safe `slot_io_enter`/`slot_io_exit`, GKI-parameterized GFP flags, overridable struct/vtable offsets, and `kallsyms` fallbacks including `__kmalloc_noprof` / `tty_alloc_driver`). Build per GKI family with `panel/universal/kpm/usb-serial/build_gki.sh --gki <5.10|5.15|6.1|6.6>`.

## Dry-Run Test
```bash
# Native ttyUSB present -> must SKIP
JACKTOR_MOCK_NATIVE_TTYUSB=1 sh panel/universal/scripts/check_usb_serial_kpm.sh
# Absent, no matching GKI KPM -> must ABORT safely (exit 0)
JACKTOR_MOCK_NATIVE_TTYUSB=0 JACKTOR_MOCK_UNAME_M=aarch64 JACKTOR_MOCK_UNAME_R=6.1.75-android14 JACKTOR_MOCK_APATCH=1 sh panel/universal/scripts/check_usb_serial_kpm.sh
```

## Sync
```bash
python3 tools/sync_module.py --target universal
```
