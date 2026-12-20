# AGENTS.md — AI Agent Operational Instructions & Project Blueprint

> [!IMPORTANT]
> **Persistent AI Context**: Operational document and permanent architecture memory for the **Jacktor Audio Framework & DSP Amplifier** project. Track this file in Git. Keep private credentials and local paths out of it. Update this document whenever there are architectural changes or new rules.

---

## 1. System Architecture & Port Map

The launcher is a shared Android/desktop client. Android panel profiles include Universal Root (native TTY or experimental GKI KPM, HTTP/SSE port 80), Bridge (USB Host API, HTTP/SSE port 8080, authenticated commands, telemetry and experimental classic ESP32 ROM flashing), and Realme Bengal (device-specific kernel and images, port 80). The diagram below describes the Realme profile.

```
+-------------------------------------------------------------------------+
|                              ANDROID PANEL                              |
|   Platform: Realme C15 (Qualcomm Bengal SM4250 / SM6115)                |
|   OS      : Android 14 GSI / Treble (Kernel 4.19.152-perf+)             |
|   Manager : APatch (KernelPatch) / KernelSU / Magisk                    |
|   Module  : Jacktor Audio Framework (/data/adb/modules/...)             |
|   Audio   : Bit-Perfect 384kHz/32-bit + Per-Device Audio Policy         |
+-------------------------------------------------------------------------+
                                     |
                             USB OTG Host Mode
                        Silicon Labs CP2102 Bridge
                  Native TTY: /dev/ttyUSB0 (usb-serial.kpm)
            Multiplexed via serial-bridge (TCP 127.0.0.1:7777)
                       UART0 @ 921,600 bps (STRICT)
                                     |
+-------------------------------------------------------------------------+
|                           AMPLIFIER FIRMWARE                            |
|   MCU     : ESP32-WROOM-32 (Xtensa Dual-Core @ 240 MHz)                 |
|   Path    : firmware/amplifier (Pure ESP-IDF 6.1.0 / espressif32 7.1.3)   |
|   ADC/FFT : KissFFT 8/16/24/32/64-Band (R: GPIO 39, L: GPIO 34)            |
|   RTC/HW  : DS3231 SQW (GPIO 36), ADS1115, DS18B20, TM1637, QCC5125    |
+-------------------------------------------------------------------------+
```

### Dedicated Network Service Ports
| Port | Protocol | Service | Description |
| :---: | :---: | :--- | :--- |
| **8080** | HTTP | Android Bridge | USB Host API, WebUI, authenticated SSE and in-memory ROM flash transactions. |
| **80** | HTTP | BusyBox `httpd` | **Integrated**: WebUI Dashboard (`webroot/`) & REST/SSE API (`/cgi-bin/jacktor-api`). |
| **7777** | TCP | `serial-bridge` | Raw UART Telemetry Multiplexer (`/dev/ttyUSB0` @ 921,600 bps). |
| **22** | SSH | `opensshd` (`sshd`) | Module synchronization & system administration. |
| **42424** | UDP | `busybox nc` (Beacon) | Auto-discovery of Android Panel IP on LAN. |

---

## 2. Immutable Rules & Core Policies

1. **Communication Language**:
   - All conversation, discussion, and explanations to the user **must use Indonesian**.
   - Program code, variables, functions, comments, log/error messages, and `README.md` / `LICENSE` documents use **English**.

2. **UART Baud Rate (Strict 921,600 bps)**:
   - JSON telemetry communication and DSP control between ESP32 and Android Panel run strictly at **921,600 bps**. The `usb-serial.kpm` driver supports dynamic negotiation up to 3,000,000 bps.

3. **Centralized Jacktor API (Port 80)**:
   - Client `tools/auth_client.py` (`JacktorApiClient`) stores machine-encrypted AES credentials locally in `tools/config/credentials.enc`.
   - Telemetry streaming (`tools/cmd.py panel`) uses HTTP Server-Sent Events (`action=stream`).
   - Firmware upload & flashing (`tools/upload.py panel`) uses HTTP POST (`action=upload_file`) and real-time flashing streaming (`action=flash_firmware`) at 921,600 bps.
   - **RAM-Only Flash Staging (`tmpfs`)**: `jacktor-api.c` stages uploaded binaries in `/tmp/jacktor-upload-<tx>` (NEVER `/data/adb`), with lock `/tmp/jacktor_flashing.lock`, status `/tmp/jacktor_flash_status.json`, and live terminal log `/tmp/jacktor_flash_live.log`. `cleanup_staging_dir()` runs on EVERY exit path (success or failure), `cleanup_stale_ram_uploads()` cleans orphaned dirs, and status/log files auto-unlink 5s after completion.
   - `action=flash_status` returns lightweight `flash_progress` JSON for 250ms polling during active flash; `action=status` also includes `flash_progress`.
   - Android Application (`panel/launcher/`) connects directly to `jacktor-api` (Port 80) or `panel/bridge/` (Port 8080).

4. **Symlink Architecture & Build vs Sync Policy**:
   - **Development Workflow (Sync Only, No Zip Build)**: During development / module code changes (`webroot/`, native ARM64 binaries, scripts, and APK launcher), **ZIP packaging is PROHIBITED** (`tools/build.py` or `--module-only`). Simply use `python3 tools/sync_module.py [IP]` to perform differential sync via SSH directly to the Android Panel instantly and safely. Module ZIP creation (`tools/build.py`) is **ONLY** permitted for public release / final distribution.
   - **Local Repository**: Maintains complete symlinks (`webroot/cgi-bin/jacktor-api -> ../../system/bin/jacktor-api`, OpenSSH wrapper `system/bin/* -> /system/usr/libexec/ssh-core/wrapper`, and BusyBox applets).
   - **Public Module ZIP Build**: Symlinks are **excluded** from the public ZIP archive because `customize.sh` creates symlinks dynamically on the target device during installation on APatch/KernelSU/Magisk.
   - **Module Synchronization (`tools/sync_module.py`)**: Function `fix_all_module_symlinks()` automatically validates and repairs missing/broken symlinks on the Android Panel on every sync session.

5. **Native Binaries ARM64 Musl (`panel/realme-bengal/bin/`)**:
   - All first-party binaries & adaptations by Ardo Zapp are licensed under **GNU GPLv3 (GPL-3.0-or-later)**: `amp-status`, `aplay`, `audio-test`, `clear`, `esputil`, `jacktor-api`, `jacktor-motd`, `otg-trigger`, `serial-bridge`. (Specifically `esputil` adapted from `cpq/esputil` by Cesanta Software Limited under the MIT License; the adaptation is licensed under GPL-3.0-or-later).
   - Third-party ported binaries: `socat` (**GPL-2.0-only**, ported to AArch64 Musl static by Ardo Zapp from original code by Gerhard Rieger). Kernel driver `usb-serial.kpm` (**GPL-2.0-or-later**).
   - Clean source policy: no object files (`*.o`) or compiled binaries left in source folders `bin/*/`.

6. **Unified Hardware NVS Settings (Single Source of Truth)**:
   - All settings in Webroot Dashboard and Android Panel Application (buttons, switches, toggles, sliders, dropdowns, timers, relays) **must read and display configuration stored in ESP32 amplifier flash NVS (`hz.nvs`)**.
   - Strictly prohibited to use assumed / hardcoded / local default values if NVS data is available from hardware telemetry, to ensure UI status remains 100% aligned with current firmware conditions.

7. **Voltage Sensor, SMPS Protection, 5-Step Self-Test & Speaker Protector**:
   - **ADS1115 (4 Channel)**: Ch0 = SMPS 65V Rail, Ch1 = Standby Rail, Ch2 = Logic 3.3V VDD, Ch3 = System 5.0V ESP32.
   - **Diagnostic override**: Only explicit Step 5 Bluetooth failures can be skipped. Never bypass supply, speaker or thermal protection.
   - **SMPS Calibration & Protection**: Nominal divider scaling `SMPS_VOLT_CAL_SCALE = 1.0f` (`R1_OHMS=201200.0f`, `R2_OHMS=10030.0f`), cutoff `50.0V`, recovery `52.0V`, soft OV `SMPS_OV_V = 80.0f`, hard OV `SMPS_HARD_OV_V = 85.0f`. Do not emit `smps_curve` or `raw_adc` spam logs.
   - **Stereo Audio Analyzer DC Bias**: Virtual ground resistor divider on ADC1 GPIO 34 (Left) and GPIO 39 (Right) lifting unipolar AC signal to ~1.65V.
   - **Under-Voltage Warning**: `SMPS_LOW_VOLTAGE` warning and cutoff **ONLY** apply to SMPS voltage when amplifier is active (`powerIsOn()`). Standby power path (4.3V - 12V) is continuous standby supply and **MUST NOT** trigger cutoff or `STBY_LOW_VOLTAGE` warning alarm, to prevent false alarms on USB/5V power supply.
   - **5-Step Boot Self-Test**: Board has NO audio input relay; self-test is strictly 5 steps (`TOTAL_SETUP_STEPS = 5` synced across `state.cpp`, `SetupTerminalFragment.kt`, and `AmplifierRepository.kt`).
   - **Speaker Protector Delay**: `SPK_PROTECT_ARM_MS = 10000` ms (10s stabilization in Step 4) + `SPK_PROTECT_GRACE_MS = 500` ms runtime fault grace margin in `power.cpp` (`10500 ms` total) so GPIO 35 checks never false-trip during stabilization.

8. **Audio Policy & Fixed Quality Format**:
   - Fixed quality dropdown in Webroot and Panel must cleanly display only sample rate and bit-depth numbers (e.g., `44.1 kHz / 16-bit`, `192.0 kHz / 24-bit`) without marketing embellishments like `(Master Studio)`, `(CD Standard)`, etc.

9. **Font Readability & Screen Power Launcher**:
   - Text font size on Realme C15 Android Panel UI (labels, status, gauge, buttons) must be large and comfortable to read (minimum 9.5-10sp for secondary labels, 11-12.5sp for primary text/buttons, 14-15sp for numeric gauge values) without clipping on 720x1460 resolution.
   - Application `com.jacktor.audiopanel` acts as Default Home Launcher. When amplifier is on (`pwr-on`), screen turns on and locks always-on (`stay_on_mode=always`). Displays boot terminal (`SetupTerminalFragment.kt`) without latency and automatically returns to dashboard once self-test passes.
   - During firmware upload/flashing via `tools/upload.py panel`, `FirmwareFlashDialog.kt` displays a **non-dismissible modal** (`dismissOnBackPress=false`, `dismissOnClickOutside=false`) with progress bar and real-time auto-scrolling `esputil` terminal output.
   - **SELinux Liveness (`TelemetryConnectionManager.kt`)**: Android 14 SELinux Enforcing denies `untrusted_app` direct reads of `/sys/class/tty`. Never gate `ampAlive` solely on `SerialBridgeShell.checkUsbHardwarePresent()` — derive `ampAlive` and `usbEffective` from recent parsed MCU telemetry (`<= 5000 ms`).
   - App drawer supports search, quick launch, and contextual launcher menu on long-press, including App Shortcuts (dynamic & manifest via `LauncherApps`), Open App, App Info (`ACTION_APPLICATION_DETAILS_SETTINGS`), Uninstall (`ACTION_DELETE`), and Force Stop via root.
   - When amplifier standby (`pwr-off`), screen sleeps normally after 1 minute, unless 24/7 standby option is enabled.

10. **Bluetooth SPP (GAIA), Power Lifecycle, Compile-Time MAC & Low-Noise RF**:
    - `GPIO 4` (`BT_ENABLE_PIN`) MUST be `LOW` in `STANDBY` or on any `SETUP_FAIL` / runtime fault, and stay continuously `HIGH` while `RUNNING` (no idle auto-off or permanent lockout) with automatic `GPIO 5` recovery pulse if QCC5125 drops out.
    - If GPIO 5 (QCC5125 Power Detect) reads LOW during startup/connection, fail SPP attempt cleanly (Step 5 `FAIL` / `E-04`) and allow auto-recovery while running. Wait up to 3500 ms during initial readiness before reporting E-04.
    - Centralized target config in `firmware/amplifier/include/config.h` (overridable via gitignored `include/config_local.h`): `QCC_BT_TARGET_NAME`, `QCC_BT_TARGET_MAC_STR` (automatically converted & validated to `uint8_t targetAddress[6]` via C++17 `constexpr` + `static_assert` in `gaia.cpp`; do NOT re-add manual `QCC_BT_TARGET_MAC_BYTES`), optional `QCC_BT_SPP_PIN` (`""` when no PIN is required), and `QCC_BT_DEFAULT_SCN`.
    - Dynamic TX Power: maximum power (`+3 dBm .. +9 dBm`) during pairing/connecting, then reduced to **`-12 dBm .. -9 dBm`** (`ESP_PWR_LVL_N12`..`ESP_PWR_LVL_N9`) after 3 seconds stable to avoid triggering analog amplifier noise. (`ESP_PWR_LVL_N12` is the hardware minimum on classic ESP32 in `esp_bt.h`; `ESP_PWR_LVL_N15` does not exist.)

11. **Mandatory Auto-Discovery, Anti-Hardcode IP & Real-Time SSE Stream**:
    - **Hardcode IP Prohibited**: Strictly forbidden to place static IPs (like `192.168.x.x` or `127.0.0.1` in WebUI fallback) in source code, HTML, Python scripts, or command examples. All scripts (`tools/sync_module.py`, `tools/upload.py`, `tools/cmd.py`) must use auto-discovery (`tools/discover.py` via UDP 42424 beacon + HTTP probe) transparently.
    - **Real-Time SSE Telemetry Stream**: Webroot Dashboard (`app.js`) and Android Panel Application must use Server-Sent Events (`/cgi-bin/jacktor-api?action=stream`) to stream ESP32 serial telemetry (audio FFT `rt` 20 Hz and hardware `hz1` 1 FPS) directly from `serial-bridge` instantly, persistently, and with auto-reconnect without burdening server with repeated polling. In `StatusFetcher.kt`, `action=status` runs every `2.5s` normally and switches to lightweight `action=flash_status` every `250ms` during active firmware flash.

12. **System Security, Integrated Password & Dangerous Action Protection**:
    - **Integrated Default Password & Auto-Generated Secrets**: System default password for root, SSH, Web Dashboard, and Jacktor API is **the project default defined in `tools/jacktor_config.py`** (User: `root`). All secret/local files are gitignored and auto-generated with safe defaults (`chmod 600`): `tools/config/credentials.enc` (encrypted by `tools/auth_client.py`), `tools/config/local_config.json` (automatic defaults without prompts via `tools/jacktor_config.py`), `panel/realme-bengal/modul/jacktor-audio-framework/config/auth.conf` (auto-generated on boot by `service.sh`), and `firmware/amplifier/include/config_local.h` (created by CMake without overwriting local overrides). Both panel Gradle projects discover an installed SDK via `panel/android-sdk.gradle` and create missing `local.properties`.
    - **Dangerous Action Password Protection**: All destructive/high-risk actions (**Factory Reset ESP32** / `factory-reset` which wipes entire NVS to defaults then auto-reboots, Reboot QCC5125, Clear PDL) **MUST** display confirmation dialog requesting root password before execution, both in Webroot and Android Panel. In `tools/cmd.py`, `factory-reset` prompts `y/N` (or accepts `--yes`). **Reboot ESP32 MCU** button (`reboot` / `mcu_reboot`) **does not use password** and is guaranteed to only restart the ESP32 microcontroller without wiping NVS or entering factory mode.
    - **UART Power Command Format**: Shell commands `pwr-on` / `pwr-off`, or JSON `{"cmd":{"power":true}}` / `{"cmd":{"power":false}}` (NOT `{"type":"power","on":true}`).
    - **Forgot Password Option (Physical Panel)**: Android Panel Application provides "Forgot Password" recovery feature that resets password to the project default defined in `tools/jacktor_config.py` instantly and securely via local physical root access authorization (`su`).
    - **Typography & Cohesive Industrial Design**: Webroot and Android Panel use cohesive industrial fonts: **`JetBrains Mono`** for telemetry, numeric values, status, badges, registers, and commands, and **`Inter`** for clean UI text. SMPS gauge labeled officially **`SMPS 65V (CH0)`** and temperature gauge labeled **`TEMPERATURE`**.

13. **Multi-Sensor 1-Wire Temperature DS18B20 (GPIO 27 — Stereo, Subwoofer, SMPS)**:
    - Supports up to 3 DS18B20 temperature sensors on 1-Wire bus GPIO 27 differentiated by 64-bit ROM addresses in NVS (`temp_ab_rom`, `temp_d_rom`, `temp_smps_rom`) with fallback in `config.h` (Physical **Stereo** sensor currently installed: **`0x1024020001892428`**).
    - Firmware stability (`sensors.cpp`): 4x consecutive failure debounce, 6s TTL, and 85°C power-on-reset spike guard. Android Panel (`AmplifierRepository.kt`): 5s hold-last-valid grace period + partial merge so `rt` frames never overwrite valid `hz1` thermal readings.
    - UI labels use simple terms without mentioning technical classes: **Stereo Amplifier Temperature** (`amp_stereo_temp`), **Subwoofer Amplifier Temperature** (`amp_sub_temp`), and **SMPS Power Supply Temperature** (`amp_smps_temp`).
    - Webroot and Android Panel support address scan (`temp-scan`), role assignment (`temp-assign`), and role swap (`temp-swap`) directly to NVS without firmware reflash.

14. **Direct ALSA Hardware Bypass & Audio Mod Prohibition (Dolby, ViPER4Android, etc.)**:
    - Audio on Android Panel flows directly to ALSA hardware node (`/dev/snd/pcmC*D*p`) bit-perfect (up to 384 kHz / 32-bit), completely bypassing AudioFlinger.
    - Strictly prohibited to install third-party audio mod modules (Dolby Atmos, ViPER4Android, JamesDSP, AudioFX, etc.) as these modules will not function on pure ALSA pipeline. Forcing audio back to AudioFlinger degrades sound quality (forced downsampling, distortion, latency) and breaks real-time FFT visualization.

15. **Exclusive Target Device & Partition Images (`panel/realme-bengal/image/`)**:
    - The Realme Bengal profile and its partition images exclusively target Realme C15 Qualcomm Edition (`RMX2195`, Bengal SM4250/SM6115) with mandatory base firmware Realme UI 2.0 C.06.
    - Pre-patched partition images (`boot.img.xz`, `vbmeta.img.xz`) available in `panel/realme-bengal/image/`. Use only the matching RMX2195 images.

---

## 3. Key Paths & Components

| Path | Function |
| :--- | :--- |
| `firmware/amplifier/` | ESP32 Amplifier Firmware (ESP-IDF 6.1.0 / `espressif32 @ 7.1.3` / PlatformIO), organized into `include/{comms,driver,power,state}/`, `src/{comms,driver,power,state}/`, `src/idf_component.yml`, and `partitions/jacktor_audio_factory.csv`. Optional gitignored `include/config_local.h` overrides hardware/secret macros. |
| `firmware/qcc5125/` | Qualcomm QCC5125 Bluetooth Firmware & Configuration (Staging / WIP). |
| `panel/realme-bengal/bin/` | Source code, shared `jacktor_defaults.h`, & Makefile for 10 native ARM64 Musl binaries (incl. RAM-staging `jacktor-api`). |
| `panel/realme-bengal/kpm/usb-serial/` | KernelPatch Module driver `usb-serial.kpm`. |
| `panel/realme-bengal/modul/jacktor-audio-framework/` | Root module Magisk/APatch (`service.sh`, `customize.sh`, `system/bin/`, `webroot/`). |
| `panel/universal/` | ARM64 root profile. Installed ID `jacktor-audio-framework-universal`. Build and sync with `--target universal`. GKI builds require hardware validation. |
| `panel/bridge/` | USB Host API app on port 8080. Use `tools/upload.py panel --profile bridge`. |
| `panel/launcher/` | Full KMP Compose Multiplatform Launcher (`com.jacktor.audiopanel`, `:composeApp`, `:androidApp`, `:desktopApp`). |
| `tools/build.py` | Build automation (KPM, native binaries, firmware, flashable ZIP). |
| `tools/jacktor_config.py` | Centralized tool configuration loader, silent defaults, & `local_config.json` auto-generator. |
| `tools/auth_client.py` | Auto-generated encrypted Jacktor API Client (`tools/config/credentials.enc`). |
| `tools/sync_module.py` | Differential module sync via SSH + symlink validator (`fix_all_module_symlinks`). |
| `tools/upload.py` | ESP32 Firmware Flasher @ 921,600 bps via local USB or Jacktor API. |
| `tools/cmd.py` | 3-Zone TUI Monitor & KissFFT Spectrum Analyzer via Jacktor API Port 80. |
| `tools/discover.py` | LAN Auto-discovery Engine (UDP 42424 beacon + HTTP scan) & OpenSSH session. |

---

## 4. Common Developer Workflows

```bash
# 1. Unified Project Build
python3 tools/build.py                # Complete build: KPM + ARM64 Binaries + Firmware + Module ZIP
python3 tools/build.py --bin-only     # Build all native ARM64 binaries
python3 tools/build.py --api-only     # Build only jacktor-api binary
python3 tools/build.py --kpm-only     # Build only usb-serial.kpm driver
python3 tools/build.py --fw-only      # Build only ESP32 firmware (amplifier.bin)
python3 tools/build.py --module-only  # Package only module ZIP (no symlinks in ZIP)

# 2. Module Sync to Android Panel (Auto-Fix Symlink)
python3 tools/sync_module.py           # Sync changed files & validate symlinks
python3 tools/sync_module.py --force   # Force full file sync
python3 tools/sync_module.py --busybox # Sync BusyBox binary & recreate symlinks

# 3. Flashing ESP32 Firmware @ 921,600 bps
python3 tools/upload.py --build-only        # Build firmware only (0 errors check)
python3 tools/upload.py panel               # Build & flash via Jacktor API RAM staging (/tmp)
python3 tools/upload.py panel --upload-only # Flash pre-built binary via panel (triggers live dialog)
python3 tools/upload.py usb                 # Build & flash via local USB serial

# 4. Android Panel APK Build & Live Deploy
cd panel/launcher && ./gradlew :androidApp:assembleDebug && cd ../..
python3 tools/sync_module.py                # Sync & hot-swap com.jacktor.audiopanel

# 5. Telemetry Monitoring & Audio FFT Analysis
python3 tools/cmd.py panel             # Open TUI Monitor via Jacktor API SSE stream (Port 80)
python3 tools/cmd.py usb               # Open TUI Monitor via local USB serial port
```
