# AGENTS.md — Mandatory AI Agent Rules & Invariants

Strict operational rules, prohibitions, and non-obvious invariants for AI agents working in this repository. For architecture, paths, CLI workflows, pinouts, and licenses, refer to `README.md`, subsystem `README.md` files, `docs/`, and `LICENSE`.

## 1. Git Hygiene
- **Clean tree & secrets**: Never commit credentials, plaintext passwords, local machine paths, build artifacts (`*.o`, compiled binaries inside `bin/*/` source dirs, `.pio/`, `managed_components/`), or gitignored local files (`config_local.h`, `auth.conf`, `credentials.enc`, `local_config.json`).

## 2. Build, Sync & Panel Deployment
- **No dev ZIP builds**: Never run ZIP packaging (`tools/build.py` full or `--module-only`) during development. Use `python3 tools/sync_module.py` for differential SSH sync; ZIP builds are for release only.
- **Symlink policy**: Keep module symlinks intact in the local repo (`webroot/cgi-bin/jacktor-api`, OpenSSH wrappers, BusyBox applets), exclude them from release ZIPs (`customize.sh` recreates them on-device), and rely on `sync_module.py` to repair them on sync.
- **Panel reboot policy**: Reboot the Android panel **only** when required (kernel/KPM updates like `usb-serial.kpm`, boot hooks, or non-hot-reloadable system changes). Never reboot for launcher APK, userspace binary, runtime script, or Webroot changes — hot-swap via `sync_module.py`.

## 3. Networking, Serial & Flash Staging
- **No hardcoded IPs**: Never hardcode static LAN IPs (`192.168.x.x`) or `127.0.0.1` WebUI fallbacks in code, scripts, HTML, or docs; use `tools/discover.py` auto-discovery.
- **Strict UART & SSE**: Runtime ESP32–Panel UART is strictly **921,600 bps**. UI telemetry must stream via SSE (`action=stream`), not polling loops.
- **RAM-only flash staging**: Stage uploaded firmware strictly in `tmpfs` (`/tmp/jacktor-upload-*`), never `/data/adb`, and clean staging dirs/locks on every exit path (`jacktor-api.c`).

## 4. Firmware Safety & Hardware Invariants
- **Non-bypassable protections**: Never bypass supply, speaker, or thermal protections (`smps_bypass` must remain rejected); only explicit Step 5 Bluetooth failures may be skipped (`state.cpp`, `power.cpp`, `comms_system.cpp`).
- **UVLO scope**: Under-voltage alarm/cutoff (`SMPS_LOW_VOLTAGE`) applies **only** to active SMPS (`powerIsOn()`); standby rail supply must never trigger UVLO.
- **5-step self-test**: Board has no audio-input relay; keep self-test strictly 5 steps synced across `state.cpp`, `AmplifierRepository.kt`, and `tools/cmd.py`.
- **QCC5125 lifecycle & RF**: Keep `GPIO 4` strictly `LOW` in `STANDBY` or on any `SETUP_FAIL`/runtime fault, and continuously `HIGH` while `RUNNING` (no idle auto-off or permanent lockout; `power.cpp`, `gaia.cpp`). Never re-add manual `QCC_BT_TARGET_MAC_BYTES` (`gaia.cpp` derives bytes from `QCC_BT_TARGET_MAC_STR` via `constexpr`). Note `ESP_PWR_LVL_N15` does not exist on classic ESP32 (`ESP_PWR_LVL_N12` is the hardware minimum).
- **No diagnostic spam**: Do not re-introduce `smps_curve` or `raw_adc` UART log spam.
- **UART power command format**: Use `pwr-on`/`pwr-off` or `{"cmd":{"power":true|false}}` — never `{"type":"power","on":true}`.
- **RTC auto-sync**: Keep Panel → ESP32 RTC sync one-way from a single writer (`TelemetryConnectionManager.kt`) using local wall-clock epoch without double timezone offset.

## 5. UI, Security & Android Panel Invariants
- **NVS single source of truth**: Never display assumed/hardcoded hardware defaults when `hz1.nvs` telemetry is available. Keep hardware NVS controls in Webroot and panel-only controls in `SettingsScreen.kt`.
- **Destructive action confirmation**: High-risk actions (`factory-reset`, QCC reboot, Clear PDL) **must** require root password confirmation in Webroot/Panel (`y/N` or `--yes` in `tools/cmd.py`). MCU reboot (`reboot`/`mcu_reboot`) must **not** require a password and must never wipe NVS.
- **Clean UI labels**: Fixed audio quality dropdowns must show numeric rate/bit-depth only (no marketing suffixes like `(Master Studio)`). Thermal labels must use plain role names (Stereo, Subwoofer, SMPS) without amplifier class terms.
- **Android 14 SELinux pitfall**: Never gate `ampAlive` solely on direct `/sys/class/tty` reads (`untrusted_app` is denied); derive liveness from recent parsed MCU telemetry (`TelemetryConnectionManager.kt`).
- **Media routing pitfall**: Never infer Bluetooth audio input from SPP state or Android metadata; use ESP32 `rt.bt_state`/`rt.input`/`hz1.inputs.bt` (`MediaControls.kt`). Keep `STEREOLAB_API` reserved with no network calls.
- **Power button & stay-on contracts**: Power button defaults red and turns green only when live telemetry verifies `isAmpAlive && isPowerOn && !initializing` (`AmplifierRepository.kt`, `DashboardApp.kt`). Sync `stay_on_mode` (`always`/`auto`) with Webroot (`action=apply_tweak&tweak=stayon`) when the root module is installed (auto-waking/locking while `RUNNING` must not flip the switch); fall back to `FLAG_KEEP_SCREEN_ON` when no module is installed.

## 6. Device & Audio Pipeline Prohibitions
- **No AudioFlinger mods**: Never install Dolby Atmos, ViPER4Android, JamesDSP, AudioFX, or similar mods on the panel; they break direct ALSA bit-perfect playback and FFT visualization.
- **Exclusive partition images**: `panel/realme-bengal/image/` targets **RMX2195** (Realme C15 Qualcomm Edition, Realme UI 2.0 C.06) exclusively — never flash to other devices.
