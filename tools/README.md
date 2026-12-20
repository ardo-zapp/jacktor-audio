# Jacktor Audio - Developer Tools & Utilities

This directory contains the automation build engines, interactive telemetry TUI monitors, firmware flashers, and network synchronization utilities for the **Jacktor Audio** ecosystem.

---

## 1. Tool Summary

| Tool | Target Environment | Description |
| :--- | :--- | :--- |
| **[`build.py`](build.py)** | Linux Host | **Realme release and ESP32 build engine**: Compiles the KPM kernel driver (`usb-serial.kpm`), all ARM64 native binaries ([`panel/realme-bengal/bin/`](../panel/realme-bengal/bin/): `jacktor-api`, `serial-bridge`, `esputil`, `socat`, etc.), ESP32 firmware (`amplifier.bin`), and packages the Android root framework module (`jacktor-framework.zip`) into `/build/`. |
| **[`jacktor_config.py`](jacktor_config.py)** | Linux, macOS, Windows | Fills missing settings in `tools/config/local_config.json` automatically and applies environment overrides at runtime. |
| **[`auth_client.py`](auth_client.py)** | Linux, macOS, Windows | **Jacktor API Client & Crypto Engine**: High-performance HTTP client for Jacktor API (Port 80) with auto-generated machine-unique encrypted credential storage (`tools/config/credentials.enc`), LAN discovery, real-time SSE telemetry streaming, firmware uploading, and remote flashing control. |
| **[`cmd.py`](cmd.py)** | Linux, macOS, Windows | **Interactive 3-Zone Curses TUI Monitor**: 20 Hz telemetry console, Dual Stereo 8/16/24/32/64-band KissFFT Spectrum Analyzer (`ana-page`), segmented LED VU meters, `factory-reset` (with `y/N` confirmation or `--yes`), direct Jacktor API streaming (`ApiSerialBridge` Port 80) or local USB, and live amplifier command dispatching. |
| **[`upload.py`](upload.py)** | Linux, macOS, Windows | **Firmware Flasher**: Compiles and flashes ESP32 Amplifier firmware either via **Direct USB** or **over Jacktor API (Port 80)** at 921,600 bps with real-time byte-level progress streaming, coordinating device locks and `serial-bridge` lifecycle automatically. |
| **[`sync_module.py`](sync_module.py)** | Host PC (via SSH) | **Unified Framework & BusyBox Synchronizer**: Differential rsync (with SCP fallback) pushing modified module assets (WebUI, configs, daemons, system overlays) to `/data/adb/modules/jacktor-audio-framework/`, excluding `META-INF`, restarting `httpd` on changes, and managing BusyBox NDK symlinks (`--busybox`). |
| **[`discover.py`](discover.py)** | Host PC | **LAN Auto-Discovery Engine**: Detects the Android panel automatically via UDP broadcast beacons (Port 42424) and multi-subnet sweeps (HTTP Port 80), providing authenticated OpenSSH sessions (`SshSession`). |
| **[`install_pio.py`](install_pio.py)** | Linux & Windows | **PlatformIO Core Installer**: Standalone script downloading official `get-platformio.py` and setting up the PlatformIO CLI toolchain. |
| **[`run.sh`](run.sh)** | Linux / macOS | **Console Launcher**: Shell shortcut to launch `cmd.py`. |
| [test_first_run.py](test_first_run.py) | Python host | Tests automatic configuration and API login using temporary files and a mock client. |
| [aarch64-linux-musl-cross/](aarch64-linux-musl-cross/) | Linux host | Bundled ARM64 cross-toolchain used by the native and driver Makefiles. |

## 2. Port and profile guide

| Port | Service | Availability |
| --- | --- | --- |
| 80/TCP | BusyBox HTTP, native CGI and SSE | Root modules |
| 8080/TCP | Android USB Host HTTP and SSE | [Bridge](../panel/bridge/README.md) |
| 7777/TCP | Local serial multiplexer | Root modules |
| 22/TCP | SSH for sync | Requires a running SSH service |
| 42424/UDP | Panel discovery beacon | Root module services |

The Bridge profile selects port 8080 for discovery, login and firmware transfer. Both servers accept the same login, command and telemetry actions.

## 3. Python Dependency Graph

```mermaid
graph TD
    subgraph Toolchain & Network Core
        CONFIG["tools/jacktor_config.py<br/>(Automatic Local Configuration)"]
        DISCOVER["tools/discover.py<br/>(LAN Auto-Discovery UDP 42424 & SshSession)"]
        AUTH["tools/auth_client.py<br/>(Jacktor API Client & Crypto Engine Port 80)"]
        INSTALL_PIO["tools/install_pio.py<br/>(PlatformIO Core Bootstrapper)"]
    end

    subgraph Build Automation
        BUILD["tools/build.py<br/>(Unified Build Automation Engine)"]
    end

    subgraph Remote Operations & Diagnostic Monitoring
        SYNC["tools/sync_module.py<br/>(Framework & BusyBox Synchronizer via SSH)"]
        UPLOAD["tools/upload.py<br/>(ESP32 Firmware Flasher via API/USB)"]
        CMD["tools/cmd.py<br/>(Interactive TUI Monitor via API/USB)"]
    end

    INSTALL_PIO -.->|Provides pio CLI| BUILD
    BUILD -->|Produces amplifier.bin & native binaries| UPLOAD
    CONFIG -->|Provides defaults & local_config.json| DISCOVER
    CONFIG -->|Provides defaults & local_config.json| AUTH
    CONFIG -->|Provides defaults & local_config.json| SYNC
    CONFIG -->|Provides defaults & local_config.json| UPLOAD
    CONFIG -->|Provides defaults & local_config.json| CMD
    DISCOVER -->|Imports discover_jacktor_panel & SshSession| SYNC
    DISCOVER -->|Imports discover_jacktor_panel| AUTH
    AUTH -->|Provides JacktorApiClient| UPLOAD
    AUTH -->|Provides JacktorApiClient & SSE stream| CMD
```

---

## 4. Unified Build Engine ([`build.py`](build.py))

Run examples below from the repository root. `build.py` builds the Realme Bengal release and ESP32 firmware under `build/`. Build the [Universal utilities](../panel/universal/bin/README.md) and [Android projects](../panel/README.md) separately. Reserve full ZIP packaging for public releases.
1. **[1/4] KernelPatch Module Driver**: `panel/realme-bengal/kpm/usb-serial/` -> `build/usb-serial.kpm`
2. **[2/4] Native ARM64 System Binaries**: All tools in `panel/realme-bengal/bin/` (`jacktor-api`, `serial-bridge`, `esputil`, `socat`, `amp-status`, etc.) compiled via Musl AArch64 toolchain, installed to module `system/bin/`, and mirrored to `/build/`.
3. **[3/4] Amplifier Firmware**: `firmware/amplifier/` -> `build/amplifier.bin` (via PlatformIO).
4. **[4/4] Android System Module**: `panel/realme-bengal/modul/jacktor-audio-framework/` -> `build/jacktor-framework.zip`.

### CLI Usage:
```bash
# Build complete project:
python3 tools/build.py

# Clean rebuild:
python3 tools/build.py --clean

# Build specific components:
python3 tools/build.py --kpm-only      # Only usb-serial.kpm driver
python3 tools/build.py --bin-only      # All native ARM64 system binaries
python3 tools/build.py --api-only      # Only jacktor-api binary
python3 tools/build.py --esputil-only  # Only esputil ARM64 binary
python3 tools/build.py --bridge-only   # Only serial-bridge ARM64 binary
python3 tools/build.py --fw-only       # Only ESP32 amplifier.bin firmware
python3 tools/build.py --module-only   # Public release packaging only
python3 tools/build.py --target universal --bin-only
python3 tools/build.py --target universal --kpm-only
```

---

## 5. TUI Telemetry & Diagnostic Monitor ([`cmd.py`](cmd.py))

An interactive 3-zone curses console monitor optimized for standard and mobile/Termux screens:
- **Fixed Header**: Power status (ON/OFF), SMPS voltage, temperatures, rail health, and TX/RX data rates.
- **Scrollable Log Area**: Auto-scroll of live TX, RX, and ACK frames.
- **Clean Segmented VU Meter**: Footer stereo VU meter with discrete segment blocks (`■`) and independent Left vs Right channel rendering without distracting vertical divider lines.
- **Audio Spectrum Analyzer (`ana-page`)**: 8/16/24/32/64-band KissFFT real-time visualizer with gravity decay, peak-hold decay, and stereo balance monitoring. Only active in amplifier runtime mode.
- **Direct Jacktor API Streaming (`ApiSerialBridge`)**: Streams telemetry over HTTP Server-Sent Events (SSE) `/cgi-bin/jacktor-api?action=stream` at Port 80, eliminating port lock contention with automatic reconnection.
- **Explicit Connection Targets**:
  - `1. USB (Direct USB serial) [DEFAULT]`
  - `2. Panel (Android Panel via High-Speed Jacktor API Port 80)`

### CLI Usage:
```bash
# Interactive menu (Default: 1 = USB):
python3 tools/cmd.py

# Direct selection via CLI argument:
python3 tools/cmd.py usb                # Connects to local USB serial port
python3 tools/cmd.py panel              # Connects to Android Panel via Jacktor API (Port 80)

# Direct connection via explicit address/device:
python3 tools/cmd.py /dev/ttyUSB0
```

---

## 6. Firmware Flasher ([`upload.py`](upload.py))

Compiles and flashes the ESP32 firmware strictly at 921,600 bps with safety protections:
- **Explicit Target Selection**:
  - `1. USB (Direct USB serial port) [DEFAULT]`
  - `2. Panel (Android Panel via High-Speed Jacktor API: Upload & Real-Time Flash @ 921600)`
- **Build & Upload Flexibility**:
  - Default: Automatically compiles firmware, then uploads to chosen target.
  - `--build-only` (`-b`): Compile firmware only without uploading.
  - `--upload-only` (`-u`): Upload pre-built binaries without recompiling.
- **Strict 921,600 bps Baud Rate**: Flashing is performed strictly at 921,600 bps using `esputil` on the rooted panel.
- **Real-Time Progress Display**: Streams flash progress byte-by-byte and percentage in real-time identical to a direct local USB flash.
- **Automatic Bridge & Lock Coordination**: The Jacktor API automatically holds `/tmp/jacktor_flashing.lock`, suspends `serial-bridge`, flashes via `esputil`, and restarts `serial-bridge` once complete.

### CLI Usage:
```bash
# Interactive menu (Default: 1 = USB, builds then uploads):
python3 tools/upload.py

# Build firmware only:
python3 tools/upload.py --build-only
python3 tools/upload.py -b

# Upload only without recompiling:
python3 tools/upload.py --upload-only
python3 tools/upload.py -u

# Flashing via Android Panel (High-Speed Jacktor API @ 921600):
python3 tools/upload.py panel
python3 tools/upload.py panel --upload-only

# Experimental Android USB Host Bridge, classic ESP32 only
python3 tools/upload.py panel --profile bridge

# Flashing via direct local USB port:
python3 tools/upload.py usb
python3 tools/upload.py usb --upload-only
```

---

## 7. Live Framework & BusyBox Synchronizer ([`sync_module.py`](sync_module.py))

The default target is `realme-bengal`. The `--target universal` option selects the [Universal module](../panel/universal/README.md#build-and-deployment) and verifies its installed ID before sync. The `--target bridge` option prints APK build instructions only.

For a compatible Realme panel, the synchronizer performs the following steps over SSH.
- Pushes only modified files to `/data/adb/modules/jacktor-audio-framework/`.
- Excludes `META-INF` installer files from being synced to live device.
- Automatic fallback from rsync to streaming SCP if rsync is not available on the target device.
- Re-generates BusyBox applet symlinks dynamically without colliding with ROM binaries in `/system/bin`.
- Selectively restarts the Port 80 WebUI daemon (`httpd`) only when `webroot/` or `httpd.conf` files change, gracefully handling streaming instances.

### CLI Usage:
```bash
# Synchronize modified module files:
python3 tools/sync_module.py
python3 tools/sync_module.py --target universal

# Force full re-sync of all module files:
python3 tools/sync_module.py --force

# Sync BusyBox NDK binary and re-generate symlinks:
python3 tools/sync_module.py --busybox
```


## First-run tests

```bash
python3 -m unittest discover -s tools -p test_first_run.py
```

## Transport and credentials

`tools/config/local_config.json` and `tools/config/credentials.enc` are both **gitignored** and **auto-generated** (`chmod 600`) so fresh clones work out of the box without manual setup:
- **Non-secret host settings (`local_config.json`)**: Managed by [`jacktor_config.py`](jacktor_config.py) via `ensure_config()`. Missing settings are filled silently. Existing values are preserved. Environment variables (`JACKTOR_API_USER`, `JACKTOR_HTTP_PORT`, `JACKTOR_SSH_PORT`, `JACKTOR_BEACON_PORT`, `JACKTOR_TCP_PORT`, `JACKTOR_BAUD`, `JACKTOR_TTY_PORT`, `JACKTOR_MODULE_DIR`, `JACKTOR_APP_PACKAGE`) always take precedence.
- **Encrypted credentials (`credentials.enc`)**: Managed by [`auth_client.py`](auth_client.py). Uses PBKDF2-HMAC-SHA256 (600,000 iterations) + Fernet when `cryptography` is installed (with an HMAC-SHA256 fallback if `cryptography` is unavailable). First use creates the encrypted file automatically. Interactive authentication asks for a password only if saved and default credentials fail. Valid legacy files migrate on read. Machine identifiers are reproducible by local users with sufficient access; restrict access to the account and credentials file.

The panel client authenticates with HTTP `jacktor-api` on port 80. The same 32-character random hexadecimal transaction ID accompanies each upload and the final flash request. The bridge resumes at 921,600 bps with no automatic power-on. SSE carries the 20 Hz `rt` stream and 1 Hz `hz1` diagnostics. The CLI merges indexed command categories, renders the newest spectrum and marks readings unknown after three seconds of silence.

Development sync preserves runtime configuration. Only `httpd.conf`, `audio-deviceidle.xml` and `jitter-reducer-functions.shlib` are distributed from `config/`. Release signing uses `JACKTOR_RELEASE_STORE_FILE`, `JACKTOR_RELEASE_STORE_PASSWORD`, `JACKTOR_RELEASE_KEY_ALIAS` and `JACKTOR_RELEASE_KEY_PASSWORD`. Without the release store, the release APK remains unsigned and sync skips it.
