# Changelog

All notable changes to the Jacktor Audio Smart Amplifier Ecosystem project are documented in this file.

---

## [1.4.1] - 2026-12-20

### Added & Enhanced
- **Silent System Overlay for Terminals (`PanelOverlayService.kt`)**: Renders Amplifier Boot Terminal and ESP32 Flash Terminal over any app via `TYPE_APPLICATION_OVERLAY` using a shared `PanelSharedRuntime` holder, running silently without a status bar notification.
- **4-Tier Permission Elevation (`PanelPermissionManager.kt`)**: Automatically resolves permissions in order: APatch/KernelSU/Magisk module (`service.sh` + `tools/sync_module.py`) → direct root (`su`) → Shizuku (`dev.rikka.shizuku:api:13.1.5`) → guided manual checklist (`PermissionGuideDialog.kt`) shown only on non-rooted devices missing grants.
- **Panel-Focused `SettingsScreen.kt`**: Removed Webroot-handled hardware NVS controls and `CALIBRATE ADC`; consolidated API & Connection, Panel Behavior & Overlay (language, overlay toggle, 24/7 standby screen-on, permission tier/guide), and Panel/Amplifier actions (`RUN SELF-TEST`, `REBOOT MCU`, `SYNC RTC NOW`, `RESTART BRIDGE`, Android/Home Settings).
- **Adaptive Shortcut Icon Contrast**: `AndroidPlatform.loadShortcutIcon()` detects transparent shortcut icons and composites a contrasting circular background (light `#E5E7EB` for dark icons, dark slate `#252D3A` for light icons) filling the badge cleanly.
- **ESP32 Post-Write Flash Verification (`esputil.c`)**: Added `verifybin()` sampling start/middle/end 64-byte blocks via `READ_FLASH_SLOW` (op 14) with 3 retries after writing each image.

### Fixes & Stability
- **USB Serial RX Reliability (`usb-serial.kpm`)**: Increased `RX_BUF_SIZE` from 512B to 2048B, tightened bulk-IN timeout from 50ms to 10ms, and delivered partial `-ETIMEDOUT` (`-110`) reads instead of discarding valid bytes.
- **Flasher Anti-Stuck & SLIP Fixes (`esputil.c` / `jacktor-api.c`)**: Added hard monotonic deadlines, RFC 1055 `slip_recv()` phase-flip fix, `drain_serial()`, `VMIN=1`, `EINTR`/`EAGAIN`/`0`-byte read retry, 1.5ms TX chunk pacing per 256B, retry loops on `SET_BAUD`/`SPI_ATTACH`/`SPI_SET_PARAMS`/`FLASH_BEGIN`/`FLASH_DATA`, and a 25s stall watchdog / 120s total timeout in `jacktor-api.c` (with stale lock >180s cleanup).
- **Strict Verified-ON Power Button**: `AmplifierRepository` clears power state on `markStale()` / `NO AMP -> AMP` and during self-test/fail so the POWER button stays red until live MCU telemetry verifies the amplifier is ON and not initializing.
- **`FirmwareFlashDialog.kt` Auto-Close Countdown**: Fixed programmatic auto-scrolling during active flashing from cancelling the 8s post-flash countdown; auto-close now cancels only on real user drag/scroll or tap/long-press while `done`.
- **ESP32 Telemetry & BT Stability**: Lowered `TELEM_HZ_REALTIME` to 12 Hz with `round1()` formatting to prevent CP2102 FIFO overrun, raised low-noise BT TX power one safe step to `-9..-6 dBm`, added Step 4 late pre-warm and honest Step 5 RSSI reporting, and added one-way Panel → ESP32 RTC auto-sync.

---

## [1.4.0] - 2026-12-20

### Added & Architecture Enhancements
- **Centralized Configuration & Auto-Generated Secrets**:
  - Added [`tools/jacktor_config.py`](tools/jacktor_config.py) with `ensure_config()`: prompts interactively in TTY terminals when `tools/config/local_config.json` is missing or incomplete and auto-saves with `chmod 600` (plaintext passwords are never written to `local_config.json`), or silently auto-generates defaults in non-interactive/CI runs.
  - Updated [`tools/auth_client.py`](tools/auth_client.py) to auto-generate gitignored `tools/config/credentials.enc` (`chmod 600`) with PBKDF2-HMAC-SHA256 + Fernet encryption (and HMAC-SHA256 fallback if `cryptography` is absent).
  - Updated `panel/realme-bengal/modul/jacktor-audio-framework/service.sh` to auto-generate gitignored `config/auth.conf` (`chmod 600`) on boot if missing, and untracked `config/auth.conf` and `tools/config/credentials.enc` from git.
  - Added optional gitignored `firmware/amplifier/include/config_local.h` override support (`__has_include`) with `#ifndef` guards on hardware/secret macros (`QCC_BT_*`, `DS18B20_ADDR_*`, `R1_OHMS`/`R2_OHMS`), including optional empty `QCC_BT_SPP_PIN` (`""`) when the QCC5125 does not require a PIN.
  - Added centralized `AppConfig.kt` in the Android Panel app and shared `jacktor_defaults.h` for native ARM64 binaries (`jacktor-api`, `serial-bridge`).
- **Firmware Directory Reorganization (`firmware/amplifier/`)**:
  - Consolidated comms headers into `include/comms/`, moved `power_hw` / `power_fault` into `power/` (`include/power/` & `src/power/`), moved `status_lock.h` into `include/state/`, and moved `jacktor_audio_factory.csv` into `firmware/amplifier/partitions/`.
  - Removed stale duplicate `include/comms/comms_handlers.h`, obsolete `include/comms_internal.tpp`, and duplicate root `idf_component.yml`.
  - Updated `platformio.ini`, `src/CMakeLists.txt` (explicit `*.c` / `*.cpp` globs and cleaned `INCLUDE_DIRS`), and `test/run_tests.sh`.

### Fixes & Stability
- **5-Step Boot Self-Test & Buzzer Fix**: Removed dummy audio input relay check (synchronized 5-step sequence across firmware and Android Panel), removed `smps_curve` / `raw_adc` log spam, and fixed continuous boot buzzer via non-blocking `buzzTick()` + `ledc_stop()`.
- **SMPS Calibration & Protection**: Restored nominal divider scaling (`SMPS_VOLT_CAL_SCALE = 1.0f`) with `SMPS_OV_V = 80.0f` / `SMPS_HARD_OV_V = 85.0f` over-voltage thresholds.
- **DS18B20 Stability & Android UI**: Added 4x consecutive failure debounce, 6s TTL, and 85°C power-on-reset guard in firmware, plus 5s hold-last-valid grace period and partial state merge in `AmplifierRepository.kt`.
- **QCC5125 Power Lifecycle**: Enforced `GPIO 4` strictly `LOW` in `STANDBY` or on any `SETUP_FAIL`/runtime fault, and continuously `HIGH` while `RUNNING` with `GPIO 5` auto-recovery (no idle auto-off or permanent lockout).
- **CLI Factory Reset**: Added `factory-reset` command with `y/N` confirmation (or `--yes`) to `tools/cmd.py`.

---

## [1.3.0] - 2026-11-10

### Added & Architecture Enhancements
- **Direct ALSA Bit-Perfect Pipeline & AudioFlinger Bypass**:
  - Implemented direct hardware PCM audio output via ALSA (`/dev/snd/pcmC*D*p`), completely bypassing Android's software mixing layer (**AudioFlinger**).
  - Delivers uncompressed, low-latency audio transmission up to **384 kHz / 32-bit**.
  - Documented strict architectural prohibition against third-party audio mod modules (Dolby Atmos, ViPER4Android, JamesDSP) which depend on AudioFlinger and are incompatible with direct ALSA routing.
- **Partition Image Archives & Custom Kernel Deployment**:
  - Dumped and packaged pre-patched partition images from the physical Realme C15 Qualcomm Edition device into `panel/realme-bengal/image/`:
    - `boot.img.xz`: Linux kernel `4.19.152-perf+` authored by Ardo Zapp, pre-patched with APatch (KernelPatch) using SuperKey **`ArdoZapp2026`** to automatically trigger USB OTG host mode post-boot.
    - `vbmeta.img.xz`: Partition image configured with verification and verity disabled for fastboot deployment.
- **Multi-Sensor 1-Wire Thermal Architecture (GPIO 27)**:
  - Added support for up to 3 multi-drop DS18B20 digital sensors on GPIO 27, mapped dynamically via 64-bit ROM hardware addresses in NVS (`temp_ab_rom`, `temp_d_rom`, `temp_smps_rom`).
  - Supported dynamic address scanning (`temp-scan`), role assignment (`temp-assign`), and role swapping (`temp-swap`).
- **TM1637 Display Clock Colon Timing Stabilization**:
  - Fixed dual-clock phase beat race condition where the 1000ms watchdog competed against 1000ms hardware SQW ticks, causing microsecond double-updates.
  - Locked display colon blinking strictly to the physical falling-edge interrupt pulses of the DS3231 RTC 1 Hz SQW pin (GPIO 36).
- **High-Speed Auto-Discovery Engine Optimization (`tools/discover.py`)**:
  - Streamlined socket verification timeouts (0.25s – 0.5s) to eliminate LAN stalls during IP collision, achieving discovery resolution in under 360ms.
- **License & Architecture Documentation Updates**:
  - Updated root `LICENSE` and subsystem documentation across all modules to reflect first-party GNU GPLv3 (GPL-3.0-or-later) authorship, custom kernel GPL-2.0-or-later distribution, and typography licensing.

---

## [1.2.0] - Recent Release Updates

### Added & Enhanced Features
- **Hardware SQW 1 Hz Timekeeping & Synchronized Digital Clock**:
  - Implemented monotonic epoch timekeeping driven directly by the DS3231 physical 1 Hz SQW falling edge on GPIO 36.
  - Standardized TM1637 7-segment display standby colon (`:`) blinking with a 500ms ON / 500ms OFF cycle locked to SQW phase.
  - Integrated real-time ISO 8601 hardware timestamps into `commsLog()` frames, diagnostic packets, and host TUI logs.
- **Audio Analyzer Industrial Calibration & Diagnostic Telemetry**:
  - Calibrated ADC1 continuous sampling on GPIO 34 (Left Channel / `ADC1_CH6`) and GPIO 39 (Right Channel / `ADC1_CH3`).
  - Integrated 1-Pole IIR DC Blocker ($R = 0.996\text{f}$) and dynamic leaky baseline noise estimator for true silence noise gating and responsive low-level signal capture (-40 dBFS).
  - Added real-time `adc_audio` telemetry object to `deviceinfo` command reporting DC bias voltages and raw digital ADC values for both channels.
- **Setup Diagnostics Sequence & Standby Thermal Safety**:
  - Refactored boot self-test into a structured setup diagnostics sequence with a steady 500ms `"  on"` indicator on the TM1637 display.
  - Implemented dynamic standby thermal cooling: fan engages during standby only when heatsink temperature is elevated and shuts off completely once cooled.
  - Persisted module power states (e.g. QCC5125, Speaker Protector) in NVS to prevent false-positive optocoupler error trips across reboots.
- **Dynamic Termios & USB OTG Kernel Driver (`usb-serial.kpm`)**:
  - Created standalone KernelPatch Module exposing `/dev/ttyUSB0..7` with dynamic termios baud rates up to 3,000,000 bps (including 921,600 bps).
  - Added dynamic fingerprint scanning for `tty_std_termios` memory offset resolution.
