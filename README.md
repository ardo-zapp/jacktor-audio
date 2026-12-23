# Jacktor Audio - Smart Amplifier Ecosystem

Jacktor Audio pairs an ESP32 amplifier with an Android device that supports USB host mode. The ESP32 runs audio analysis, temperature monitoring, power sequencing, and hardware protection. Android provides the USB link and serves telemetry to the launcher and WebUI. **A Realme C15 is optional.** Choose a panel profile based on the device and its USB support.

---

## 1. System Architecture

| Panel profile | Intended device | USB serial path | HTTP and SSE |
| --- | --- | --- | --- |
| [Universal Root](panel/universal/) | Rooted ARM64 Android device with USB OTG | Native CP210x TTY preferred. The APatch GKI driver is experimental. | Port 80 |
| [Android Bridge](panel/bridge/) | Android device with USB Host API and permission to access the adapter. Root is optional. | The Bridge app reads and writes USB endpoints directly. | Port 8080 |
| [Realme Bengal](panel/realme-bengal/) | Realme C15 Qualcomm Edition (RMX2195) with Realme UI 2.0 C.06 base firmware | Device-specific Linux 4.19 USB serial driver and OTG configuration | Port 80 |

The [Compose Multiplatform launcher](panel/launcher/) is a client for Android and desktop. Select the endpoint for the active panel profile. The panel connected to the amplifier owns the serial link.

```mermaid
flowchart TD
    UI["Launcher or WebUI"]
    UI <-->|HTTP and SSE on port 80| Root["Universal Root or Realme Bengal"]
    UI <-->|HTTP and SSE on port 8080| Bridge["Android Bridge"]
    Root <--> API["BusyBox httpd and jacktor-api"]
    API <-->|Local TCP 7777| Serial["serial-bridge"]
    Serial <--> TTY["Native TTY or compatible KernelPatch driver"]
    Bridge <--> Host["Android USB Host API"]
    TTY <--> Adapter["USB OTG and CP2102 adapter"]
    Host <--> Adapter
    Adapter <-->|UART0 at 921600 bps| MCU["ESP32-WROOM-32 running ESP-IDF"]
    MCU --> FFT["Stereo ADC and KissFFT"]
    MCU <--> HW["Power relays, sensors, fan, RTC and QCC5125"]
```

### 1.1 Compatibility and deployment

- **Universal Root** uses the device's own kernel and partition images. Confirm that the connected CP210x adapter exposes a usable TTY. GKI build targets cover 5.10, 5.15, 6.1, and 6.6. Each kernel build still needs runtime validation.
- **Android Bridge** can stream serial telemetry without a kernel module. The Bridge API supports authenticated commands and ESP32 firmware writes. The on-device sync test only checks the bootloader handshake. Flashing has been tested with a simulated ROM.
- **Realme Bengal** includes device-specific partition images, OTG handling, and audio tuning. Use those images only on the matching RMX2195 variant.
- **Shared firmware** sends FFT frames (`rt`) at 12 Hz (with `round1()` formatting) and hardware status (`hz1`) at 1 Hz. The ESP32 stores persistent amplifier settings in NVS.

See the [panel directory](panel/) for the individual projects. The launcher, WebUI and Python tools share the `auth_login`, `amp_cmd` and `stream` actions. Root-only system controls require a native module.

---

## 2. Subsystem Details

### 2.1 Amplifier firmware (ESP32-WROOM-32)
* **Deterministic Dual-Core Task Segregation**: Core 1 is strictly dedicated to audio signal processing, continuously acquiring analog audio samples via DMA-driven ADC (GPIO 34 and GPIO 39) at 44.1 kHz, feeding into a 8/16/24/32/64-band KissFFT pipeline with Hann windowing and peak decay estimation. Core 0 runs the supervisory safety state machine, communication handlers, thermal automation, and display pacing.
* **Bluetooth power**. GPIO 4 controls QCC5125 power. GPIO 5 reports readiness and GPIO 23 reports LED activity. See the [Bluetooth integration notes](firmware/qcc5125/README.md) for startup behavior.
* **Multi-Sensor Bus Architectures**:
  - **I2C Bus**: Interfaces with an **ADS1115 16-bit 4-channel ADC** for continuous rail voltage telemetry (SMPS 65V rail, Standby rail, Logic 3.3V, and 5V rail) and an **RTC DS3231** high-precision temperature-compensated clock.
  - **1-Wire Bus (GPIO 27)**: Communicates with multi-drop **DS18B20 digital temperature sensors** mapped dynamically via unique 64-bit hardware ROM addresses to measure Stereo Amplifier, Subwoofer Amplifier, and SMPS power supply temperatures independently.
  - **Hardware SQW 1 Hz Colon Pacing**: Eliminates timer jitter by utilizing physical SQW square-wave interrupt pulses (GPIO 36) from the DS3231 RTC to drive the TM1637 7-segment display clock colon without software drift.
* **Fail-Safe Hardware Protection**: Active over-temperature trip (OTP 85°C), under-voltage lockout (UVLO), DC offset fault detection, sequential soft-start SMPS relay control, and speaker disconnect muting.
* **High-Speed Telemetry Link**: Continuous serialization of real-time audio FFT frames (`rt` at 12 Hz) and hardware health telemetry (`hz1` at 1 FPS) across UART0 strictly at **921,600 bps**, with one-way Panel → ESP32 RTC auto-sync.

### 2.2 USB serial transport

The root profiles use a Linux TTY. Universal Root can use an existing kernel driver, while the Realme profile includes a [device-specific CP210x driver](panel/realme-bengal/kpm/usb-serial/). The [GKI port](panel/universal/kpm/usb-serial/) has separate build targets. Android Bridge uses the Android USB Host API with user permission and does not require a TTY.

### 2.3 Native services on rooted Android

- The module ships ARM64 Musl tools for audio, USB, telemetry, and ESP32 flashing.
- `serial-bridge` shares the UART stream at 921,600 bps through local TCP port 7777 and the `/dev/ttyESP` pseudo-terminal.
- BusyBox `httpd` serves the WebUI on port 80. The `jacktor-api` CGI program handles authentication, commands, SSE telemetry, and RAM-staged ESP32 firmware updates (25s stall watchdog, 120s total deadline, and `esputil` post-write readback verification). Use these HTTP services only on a trusted network.
- The Android launcher (`panel/launcher/`) includes a silent `TYPE_APPLICATION_OVERLAY` service for Boot/Flash terminals over any app, 4-tier permission elevation (Module → Root → Shizuku → Guided Manual UI), panel-focused settings, fullscreen app drawer with adaptive shortcut icon contrast, and strict verified-ON Power button behavior.

---

## 3. Direct ALSA playback on Realme Bengal

The Realme profile supports direct PCM playback through ALSA devices (`/dev/snd/pcmC*D*p`). This path bypasses AudioFlinger. The PCM device and playback client determine which formats work, up to 384 kHz / 32-bit on compatible hardware. Check the negotiated format before assuming bit-perfect playback.

Do not install third-party audio mods such as Dolby Atmos, ViPER4Android or JamesDSP on the panel. Effects inserted into AudioFlinger cannot process a direct ALSA stream. Routing playback through the Android mixer can change the sample rate and latency.

Universal Root depends on the target's own ALSA configuration. Android Bridge provides USB serial access and leaves the device's audio routing unchanged.

---

## 4. Repository Layout & Component Documentation

The [panel guide](panel/README.md) compares the Android profiles. Paths below describe a fresh checkout. Build outputs, device credentials, and local settings are generated separately.

```text
jacktor-audio/
├── firmware/
│   ├── amplifier/       ESP32 sources, configuration, partitions and tests
│   └── qcc5125/         Bluetooth integration notes
├── panel/
│   ├── android-sdk.gradle
│   ├── launcher/        composeApp, androidApp and desktopApp
│   ├── bridge/          Android USB Host app with embedded WebUI
│   ├── universal/       ARM64 root module and experimental GKI driver
│   └── realme-bengal/   RMX2195 module, Linux 4.19 driver and images
├── tools/               Python utilities and AArch64 Musl cross-toolchain
├── docs/                Error codes and FFT implementation
├── img/                 Audio input schematic
├── AGENTS.md            Project development instructions
├── CHANGELOG.md
├── LICENSE
└── README.md
```

| Component | Source and documentation |
| --- | --- |
| ESP32 | [Firmware guide](firmware/amplifier/README.md) · [Sources](firmware/amplifier/src/) · [Headers](firmware/amplifier/include/) · [Partition table](firmware/amplifier/partitions/jacktor_audio_factory.csv) |
| QCC5125 | [Integration and firmware status](firmware/qcc5125/README.md) |
| Launcher | [Android and desktop builds](panel/launcher/README.md) · [Shared UI and client](panel/launcher/composeApp/src/commonMain/) |
| USB Host Bridge | [Bridge guide](panel/bridge/README.md) · [Android app](panel/bridge/app/) · [WebUI languages](panel/bridge/app/src/main/assets/webroot/i18n/README.md) |
| Universal Root | [Profile guide](panel/universal/README.md) · [Native utilities](panel/universal/bin/README.md) · [GKI sources](panel/universal/kpm/usb-serial/) · [Module](panel/universal/modul/jacktor-audio-framework/) · [WebUI languages](panel/universal/modul/jacktor-audio-framework/webroot/i18n/README.md) |
| Realme Bengal | [Profile and images](panel/realme-bengal/README.md) · [Native utilities](panel/realme-bengal/bin/README.md) · [Kernel driver](panel/realme-bengal/kpm/README.md) · [Module](panel/realme-bengal/modul/README.md) · [WebUI languages](panel/realme-bengal/modul/jacktor-audio-framework/webroot/i18n/README.md) |
| Development | [Project instructions](AGENTS.md) · [Host tools](tools/README.md) · [Android SDK detection](panel/android-sdk.gradle) · [Changelog](CHANGELOG.md) · [License](LICENSE) |
| Diagnostics | [Error codes](docs/ERROR_CODES.md) · [FFT implementation](docs/FFT_IMPLEMENTATION.md) · [Audio input schematic](img/audio_input_schematic.png) |

---

## 5. Realme Bengal Kernel Driver: `usb-serial.kpm` (v1.0.0)

The Realme C15 panel communicates with the amplifier over USB OTG via the KernelPatch Module driver located in [`panel/realme-bengal/kpm/usb-serial/`](panel/realme-bengal/kpm/usb-serial/).

### Driver Characteristics
1. **Default Baud Rate (115,200 bps)**:
   - Matches standard Linux serial port behavior (`0x1cb2` on `init_termios`, `c_ispeed = 115200`, `c_ospeed = 115200`).
2. **Dynamic Line & Flow Configuration**:
   - **Baud Rate**: Decodes POSIX `CBAUD` (50 to 3,000,000 bps) and non-standard rates via `c_ospeed`. Directly dispatches `CP210X_SET_BAUDRATE` control packets.
   - **Data Bits**: Supports CS5, CS6, CS7, and CS8.
   - **Parity**: Supports None, Even, Odd, Mark, and Space (`PARENB`, `PARODD`, `CMSPAR`).
   - **Stop Bits**: Supports 1, 1.5, and 2 stop bits (`CSTOPB`).
   - **Flow Control**: Supports RTS/CTS hardware flow control (`CRTSCTS` -> `CP210X_SET_FLOW`).
   - **Break & Flush**: Implements `break_ctl` (`CP210X_SET_BREAK`) and `flush_buffer` (`CP210X_PURGE`).
3. **Dynamic Termios Offset Resolution**:
   - Scans for the 6-byte fingerprint of `tty_std_termios` (`c_line=0, VINTR=3, VQUIT=28, VERASE=127, VKILL=21, VEOF=4`) within safe memory bounds (`0x100`..`0x2c0`).
   - On the Realme Bengal kernel (`4.19.152-perf+`), resolved at offset `0x140` and cached for $O(1)$ runtime access.
4. **Multi-Device & Hotplug Safety**:
   - Supports up to 8 concurrent USB serial ports (`/dev/ttyUSB0` through `/dev/ttyUSB7`).
   - Uses exact Linux 4.19 slab flags (`GFP_KERNEL = 0x6000c0u`, `GFP_ATOMIC = 0x280020u`) and atomic in-flight I/O counters to avoid kernel panics during sudden physical cable disconnection.

---

## 6. Build Automation ([`tools/build.py`](tools/build.py))

The default public release targets Realme Bengal. Use `--target universal` for the separate Universal Root tree under `build/universal/`. GKI drivers are optional and built explicitly. The [Android projects](panel/README.md) use Gradle.

```bash
python3 tools/build.py
```

### Build Workflow
1. **Compiles Kernel Driver**: Builds [`panel/realme-bengal/kpm/usb-serial/`](panel/realme-bengal/kpm/usb-serial/) using the AArch64 Musl toolchain (`build/usb-serial.kpm`).
2. **Compiles Native ARM64 Binaries**: Builds all command-line and daemon tools in [`panel/realme-bengal/bin/`](panel/realme-bengal/bin/) (`jacktor-api`, `serial-bridge`, `esputil`, `socat`, `amp-status`, etc.), installing them into `$MODDIR/system/bin/` and mirroring to `/build/`.
3. **Compiles ESP32 Firmware**: Runs PlatformIO to compile [`firmware/amplifier/`](firmware/amplifier/) and outputs `build/amplifier.bin` along with partition tables and bootloaders.
4. **Packages Root Module**: Packages the unified [`panel/realme-bengal/modul/jacktor-audio-framework/`](panel/realme-bengal/modul/jacktor-audio-framework/) directory into standard flashable ZIP archives: `build/jacktor-framework.zip` and `build/jacktor-audio-framework.zip`.

### Target Build Options
```bash
python3 tools/build.py --clean        # Clean all intermediate objects before building
python3 tools/build.py --kpm-only     # Build only usb-serial.kpm
python3 tools/build.py --bin-only     # Build all native ARM64 system binaries
python3 tools/build.py --api-only     # Build only jacktor-api
python3 tools/build.py --esputil-only # Build only esputil ARM64 binary
python3 tools/build.py --bridge-only  # Build only serial-bridge daemon
python3 tools/build.py --fw-only      # Build only amplifier.bin
python3 tools/build.py --module-only  # Public release packaging only
python3 tools/build.py --target universal --bin-only
python3 tools/build.py --target universal --kpm-only
```

---

## 7. Firmware Flashing ([`tools/upload.py`](tools/upload.py))

Choose direct USB, the native API on port 80, or the experimental Android Bridge on port 8080. Bridge requires a classic ESP32 with the project’s 4 MiB partition layout.

```bash
# Interactive selection (1 = USB [DEFAULT], 2 = Panel - builds then uploads):
python3 tools/upload.py

# Build firmware only (skip upload):
python3 tools/upload.py --build-only
python3 tools/upload.py -b

# Upload only (skip compilation, use existing binary):
python3 tools/upload.py --upload-only
python3 tools/upload.py -u

# Flash to ESP32 over Android Panel via High-Speed Jacktor API @ 921600 bps:
python3 tools/upload.py panel
python3 tools/upload.py panel --upload-only

# Direct USB to host machine @ 921600 bps:
python3 tools/upload.py usb
python3 tools/upload.py usb --upload-only
```

For Android Bridge use `python3 tools/upload.py panel --profile bridge`. The APK keeps the three files in memory, checks the chip ID and verifies each image after writing. The [ROM protocol](https://docs.espressif.com/projects/esptool/en/latest/esp32/advanced-topics/serial-protocol.html) uses an initial bootloader handshake before switching to 921,600 bps.

### Remote Panel Flash Procedure (native Jacktor API)
1. Discovers the Android panel dynamically on the local network (UDP beacon / subnet sweep via [`tools/discover.py`](tools/discover.py)).
2. Authenticates with auto-generated encrypted credentials stored in gitignored `tools/config/credentials.enc` (`JacktorApiClient`). Local host settings in gitignored `tools/config/local_config.json` are auto-generated without prompts. The API requests a password only if saved and default credentials fail.
3. Uploads `bootloader.bin`, `partitions.bin`, and `amplifier.bin` via HTTP POST (`action=upload_file`) with a shared random transaction ID. The API stages the files under `/tmp/jacktor-upload-<transaction>` and reuses the transaction ID for the flash request.
4. Executes real-time flash streaming via `action=flash_firmware`:
   - Jacktor API acquires exclusive port lock (`/tmp/jacktor_flashing.lock`).
   - Temporarily stops the `serial-bridge` daemon to free `/dev/ttyUSB0`.
   - Runs `esputil` strictly at **921,600 bps**, streaming byte-by-byte and percentage progress in real-time.
   - Releases the lock and restarts `serial-bridge`. The amplifier stays in standby until an explicit power command.

---

## 8. Diagnostic Console & TUI Monitor ([`tools/cmd.py`](tools/cmd.py))

`tools/cmd.py` is a terminal interface for telemetry observation and amplifier parameter adjustment at **921,600 bps**:

```bash
# Interactive selection (1 = USB [DEFAULT], 2 = Panel):
python3 tools/cmd.py

# Connect via Panel (High-Speed Jacktor API Server-Sent Events Port 80):
python3 tools/cmd.py panel

# Connect via direct local USB port:
python3 tools/cmd.py usb

# Connect directly to specific TCP port or serial node:
python3 tools/cmd.py tcp:<panel_ip>:7777
python3 tools/cmd.py /dev/ttyUSB0
```

* **Header**: Real-time power state, input mode (Bluetooth/AUX/USB), rail voltages, heatsink temperature, fan status, and runtime counter.
* **Telemetry Feed**: Continuous display of `rt` (20 Hz) and `hz1` (~1 Hz) JSON data frames.
* **Clean Segmented VU Meter**: Clear horizontal stereo LED bars (`■`) with independent Left vs Right channel styling without confusing vertical divider lines.
* **FFT Analyzer**: Type `ana-page` to open the 8/16/24/32/64-band KissFFT Spectrum Analyzer overlay with stereo channel separation (active exclusively during runtime mode).
* **High-Speed Jacktor API Streaming (`ApiSerialBridge`)**: Streams telemetry via HTTP SSE (`/cgi-bin/jacktor-api?action=stream`) over Port 80, eliminating serial port contention and allowing WebUI, Android apps, and developer consoles to stream telemetry simultaneously.
* **Boot Logs**: Type `rtos-log` inside the console to switch to 115,200 bps and view raw ESP-IDF boot logs.
* **Factory Reset**: Type `factory-reset` (prompts `y/N` confirmation, or pass `--yes`) to wipe ESP32 NVS back to defaults and reboot cleanly.

---

## 9. Realme Bengal Module Installation & Live Sync

### Flashing via Magisk / APatch
The following commands apply only to the RMX2195 release package. Transfer `build/jacktor-framework.zip` to the matching Realme panel before installation.
```bash
# On Magisk:
su -c 'magisk --install-module /data/local/tmp/jacktor-framework.zip'

# Or on APatch:
su -c '/data/adb/ap/bin/apd --install /data/local/tmp/jacktor-framework.zip'
```

### Live Module & BusyBox Synchronization ([`tools/sync_module.py`](tools/sync_module.py))
To update scripts, WebUI files, binaries, or configurations on the active device over SSH without reflashing the ZIP or rebooting:
```bash
# Push modified module files & WebUI:
python3 tools/sync_module.py

# Force re-sync all module files:
python3 tools/sync_module.py --force

# Sync BusyBox NDK binary and re-generate symlinks safely:
python3 tools/sync_module.py --busybox
```

### Audio Engine & System Policy Highlights
* **Fixed Quality with Hardware Bit-Depth**: WebUI supports high-resolution audio formats labeled with bit-depth (e.g., `48.0 kHz / 16-bit`, `48.0 kHz / 24-bit`, `96.0 kHz / 24-bit`).
* **Per-Device Audio Profiles**: Internal Speaker, 3.5mm Headset, and USB DAC endpoints retain independent resampler modes and fixed quality settings.
* **Master Volume Stream Isolation**: Hardware master volume slider exclusively controls `STREAM_MUSIC` (stream 3), leaving notification, ringtone, and alarm volume levels untouched.
* **Standby Track Display**: When no media is playing, track details display cleanly as `"-"` (retaining track information when paused).

---

## 10. License
* **Core Ecosystem, Firmware & Native Android Binaries (`amp-status`, `aplay`, `audio-test`, `clear`, `esputil`, `jacktor-api`, `jacktor-motd`, `otg-trigger`, `serial-bridge`)**: **GNU General Public License v3.0 or later (GPL-3.0-or-later)** — Authored or adapted by Ardo Zapp. (`esputil` adapted from `cpq/esputil` by Cesanta Software Limited under the MIT License; the adaptation is licensed under GPL-3.0-or-later).
* **KernelPatch Driver (`usb-serial.kpm`)**: Authored by Ardo Zapp under **GNU General Public License v2.0 or later (GPL-2.0-or-later)** for Linux kernel compliance.
* **Ported Third-Party Utilities (`socat`, `busybox`)**: `socat` originally authored by Gerhard Rieger and contributors ([`dest-unreach.org`](http://www.dest-unreach.org/socat/)), ported and compiled for standalone AArch64 Musl static target by Ardo Zapp under **GNU General Public License v2.0 (GPL-2.0-only)**. `busybox` subject to GPL-2.0-only by upstream authors (see [LICENSE](LICENSE) and [`panel/realme-bengal/bin/README.md`](panel/realme-bengal/bin/README.md)).
* **Copyright**: © 2026 Ardo Zapp & Jacktor Audio Team.
