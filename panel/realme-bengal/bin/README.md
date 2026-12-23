# Jacktor Audio Framework - Native Android System Binaries (`panel/realme-bengal/bin/`)

Each utility has its own source directory and Makefile. The Makefiles use the bundled [AArch64 Musl toolchain](../../../tools/aarch64-linux-musl-cross/) and install into the sibling [module overlay](../modul/jacktor-audio-framework/system/bin/). Review [jacktor_defaults.h](jacktor_defaults.h) when changing paths or ports.

---

## 1. Tools Overview & Authorship

| Binary | Authorship | License | Source Directory | Description |
| :--- | :--- | :--- | :--- | :--- |
| **`amp-status`** | **First-Party** (Ardo Zapp) | **GPL-3.0-or-later** | [`amp-status/`](amp-status/) | Amplifier & Audio Diagnostics — reads ALSA, USB OTG, power supply, and audio server status. |
| **`aplay`** | **First-Party** (Ardo Zapp) | **GPL-3.0-or-later** | [`aplay/`](aplay/) | ALSA Compatibility Layer — wraps Android `tinyplay` with automatic sound card detection. |
| **`audio-test`** | **First-Party** (Ardo Zapp) | **GPL-3.0-or-later** | [`audio-test/`](audio-test/) | Safe 24-bit/44.1kHz Audio Signal Generator — real-time sine/sweep tone generator with hardware volume safety. |
| **`clear`** | **First-Party** (Ardo Zapp) | **GPL-3.0-or-later** | [`clear/`](clear/) | Full Screen & Scrollback Clear — emits ANSI `\033[3J\033[H\033[2J` for clean SSH terminal sessions. |
| **`esputil`** | **Adapted / Ported** (Ardo Zapp) | **GPL-3.0-or-later** | [`esputil/`](esputil/) | ESP32 Serial Flasher & Bootloader Utility — adapted from `cpq/esputil` (Cesanta) under MIT License for AArch64 Musl, flashing ESP32 at 921,600 bps with hard monotonic deadlines, RFC 1055 SLIP parsing, `VMIN=1`, TX chunk pacing, command retries, and post-write `verifybin()` readback verification. |
| **`jacktor-api`** | **First-Party** (Ardo Zapp) | **GPL-3.0-or-later** | [`jacktor-api/`](jacktor-api/) | Native High-Speed API Service & CGI Engine — direct POSIX kernel/sysfs reader, RAM-staged firmware flasher with 25s stall watchdog / 120s deadline / stale-lock cleanup, and native TCP bridge socket client (installed as `/system/bin/jacktor-api` and symlinked to `webroot/cgi-bin/jacktor-api`). |
| **`jacktor-motd`** | **First-Party** (Ardo Zapp) | **GPL-3.0-or-later** | [`jacktor-motd/`](jacktor-motd/) | SSH Login Banner & Telemetry Generator — displays ASCII branding, 2-column hardware telemetry, and service statuses. |
| **`otg-trigger`** | **First-Party** (Ardo Zapp) | **GPL-3.0-or-later** | [`otg-trigger/`](otg-trigger/) | USB OTG State Controller — manages `host`, `device`, and `auto` modes with PMIC/extcon ID-pin detection. |
| **`serial-bridge`** | **First-Party** (Ardo Zapp) | **GPL-3.0-or-later** | [`serial-bridge/`](serial-bridge/) | Serial Telemetry Bridge Daemon — implements multi-client TCP (Port 7777) & PTY (`/dev/ttyESP`) multiplexing for `/dev/ttyUSB0`. |
| **`socat`** | **Ported** (Gerhard Rieger / Ardo Zapp) | **GPL-2.0-only** | [`socat/`](socat/) | Multipurpose Relay — ported to AArch64 Musl Static by Ardo Zapp (Upstream: Gerhard Rieger - [`dest-unreach.org`](http://www.dest-unreach.org/socat/)). Standalone relay utility. |

---

## 2. Build System & Cross-Compilation

All binaries are compiled into standalone static executables (`-static` / `-static-pie`) using the AArch64 Musl cross-compiler so they have zero dependencies on Android's Bionic `libc`:

```makefile
PROJECT_ROOT ?= $(abspath $(CURDIR)/../../../..)
TOOLCHAIN ?= $(PROJECT_ROOT)/tools/aarch64-linux-musl-cross
CROSS_COMPILE ?= $(TOOLCHAIN)/bin/aarch64-linux-musl-
CC = $(CROSS_COMPILE)gcc
STRIP = $(CROSS_COMPILE)strip
CFLAGS = -O2 -Wall -Wextra -static -pie -D_GNU_SOURCE
```

### Build and install into the local module tree

From the repository root, use a subshell so subsequent commands still run at the repository root.

```bash
(
    set -e
    cd panel/realme-bengal/bin
    for dir in */; do
        make -C "$dir" clean
        make -C "$dir" all
        make -C "$dir" install
    done
)
```

For a compatible RMX2195 panel, use `python3 tools/sync_module.py --target realme-bengal` from the repository root. See the [module guide](../modul/README.md).

---

## 3. Licensing & Open-Source Compliance Notice

- **Custom & Adapted Utilities (`amp-status`, `aplay`, `audio-test`, `clear`, `esputil`, `jacktor-api`, `jacktor-motd`, `otg-trigger`, `serial-bridge`)**: Authored and adapted by **Ardo Zapp** for the Jacktor Audio Framework and licensed under **[GNU GPLv3 (GPL-3.0-or-later)](../../../LICENSE)**. (Note: `esputil` is adapted from the original codebase by Cesanta Software Limited / Sergey Lyubka [`cpq/esputil`](https://github.com/cpq/esputil) under the permissive terms of the MIT License; the adaptation is licensed under GPL-3.0-or-later).
- **Ported Open-Source Utility (`socat`)**: Originally authored by **Gerhard Rieger and contributors** ([`dest-unreach.org`](http://www.dest-unreach.org/socat/)), licensed under the **GNU General Public License v2.0 (GPL-2.0-only)**. Ported, configured, and compiled for standalone AArch64 Musl static target on Android by **Ardo Zapp**. In full compliance with GPL v2.0 Section 3, the complete corresponding Linux/Android C source code and custom `Makefile` used to build the bundled `system/bin/socat` binary are maintained in [`socat/`](socat/). The serial daemon implements its own multiplexing loop.
