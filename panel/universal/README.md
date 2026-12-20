# Universal Root for ARM64 Android

This profile targets rooted Android devices with USB host support. Prefer a native CP210x driver that exposes a working `/dev/ttyUSB*` node. The [Bridge APK](../bridge/README.md) is an alternative when a kernel serial driver is unavailable. Realme partition images belong only to the [Bengal profile](../realme-bengal/README.md).

## Repository layout

| Path | Purpose |
| --- | --- |
| [bin/](bin/README.md) | ARM64 Musl utilities, Makefiles and native defaults |
| [kpm/usb-serial/](kpm/usb-serial/) | GKI source, Makefile, [build helper](kpm/usb-serial/build_gki.sh) and [family manifest](kpm/usb-serial/manifest.json) |
| [modul/jacktor-audio-framework/](modul/jacktor-audio-framework/) | Root module source tree, configuration, system overlay and WebUI |
| [scripts/check_usb_serial_kpm.sh](scripts/check_usb_serial_kpm.sh) | Standalone detection test with mock inputs |

## Runtime

[service.sh](modul/jacktor-audio-framework/service.sh) starts BusyBox HTTP on port 80 and `serial-bridge` for UART telemetry at 921,600 bps. The native API communicates with the serial daemon on local TCP port 7777. The service starts OpenSSH unless `/data/adb/ssh/no-autostart` exists. It advertises SSH through the UDP beacon while sshd is running.

## Experimental GKI builds

The installer looks for CP210x driver registration, a bound adapter or a built-in CP210x configuration. Verify the actual TTY with the adapter connected.

The checkout includes source for GKI 5.10, 5.15, 6.1 and 6.6. It omits prebuilt GKI modules. The helper creates its destination directory. From the repository root, with KernelPatch headers available at `KP_KERNEL_DIR` or `/tmp/KernelPatch/kernel`, run

```bash
panel/universal/kpm/usb-serial/build_gki.sh --gki 6.1
```

The example writes `kpm/gki-6.1/usb-serial.kpm` under the module tree. The family number alone cannot establish compatibility with a device kernel. [customize.sh](modul/jacktor-audio-framework/customize.sh) copies a matching candidate for APatch when the checks pass. The boot service logs availability without verifying a successful driver load.

## Detector tests

These checks simulate a native driver and a missing module. They do not load anything into the kernel.

```bash
JACKTOR_MOCK_NATIVE_TTYUSB=1 sh panel/universal/scripts/check_usb_serial_kpm.sh
JACKTOR_MOCK_NATIVE_TTYUSB=0 JACKTOR_MOCK_UNAME_M=aarch64 JACKTOR_MOCK_UNAME_R=6.1.75-android14 JACKTOR_MOCK_APATCH=1 sh panel/universal/scripts/check_usb_serial_kpm.sh
```

## Build and deployment

The repository directory is `modul/jacktor-audio-framework/`. The installed module ID is `jacktor-audio-framework-universal`. Its default location is `/data/adb/modules/jacktor-audio-framework-universal/`. The sync tool verifies the installed ID before transferring files.

```bash
# Build native utilities
python3 tools/build.py --target universal --bin-only

# Optional GKI builds for all four kernel families
python3 tools/build.py --target universal --kpm-only

# Update an installed Universal module over SSH
python3 tools/sync_module.py --target universal
```

The host output directory is `build/universal/`. For a public release, `python3 tools/build.py --target universal` packages this profile with any GKI artifacts already in its module tree. Use sync during development.
