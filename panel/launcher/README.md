# Jacktor Audio Launcher

The [Compose Multiplatform](composeApp/) client displays ESP32 telemetry on Android and desktop. A [panel transport](../README.md) connects to the serial adapter.

## Repository layout

| Gradle module or source set | Responsibility |
| --- | --- |
| [composeApp/src/commonMain/](composeApp/src/commonMain/) | Shared UI, settings, translations, telemetry models, parser, repository and Ktor connections |
| [composeApp/src/commonTest/](composeApp/src/commonTest/) | Media routing and telemetry transition tests |
| [composeApp/src/androidMain/](composeApp/src/androidMain/) | Android platform services, Ktor, preferences and media listener |
| [composeApp/src/desktopMain/](composeApp/src/desktopMain/) | JVM services, OkHttp, TCP client and local preferences |
| [androidApp/](androidApp/) | Android HOME launcher entry point for `com.jacktor.audiopanel` |
| [desktopApp/](desktopApp/) | Compose desktop entry point |
| [gradle/libs.versions.toml](gradle/libs.versions.toml) | SDK, Kotlin, Compose and library versions |

## Build

Run from the repository root. Gradle uses [SDK detection](../android-sdk.gradle) for the Android build.

```bash
(cd panel/launcher && ./gradlew :androidApp:assembleDebug)
(cd panel/launcher && ./gradlew :composeApp:desktopTest :desktopApp:assemble)
```

The debug APK appears under `androidApp/build/outputs/apk/debug/`. Desktop artifacts appear under `desktopApp/build/`.

## Endpoint selection

In Settings, choose **Root** for a local native module on port 80, **Bridge** for the local Android USB Host server on port 8080, or specify the panel URL for a remote client. The TCP fallback uses the separately configured serial host and port 7777.

Telemetry uses SSE. The status client polls `status` and `flash_status`. The launcher uses form-encoded `auth_login` and `amp_cmd` requests. Tokens are stored per endpoint. Local profiles try the default credentials. For a remote server or a changed password, select the URL, apply it, then sign in under Settings. The client marks data stale after five seconds without an amplifier telemetry frame and resets the POWER button to red until live MCU telemetry verifies the amplifier is ON (`!initializing`).

## Key launcher features

- **Silent System Overlay (`PanelOverlayService`)**: Displays `SetupTerminalFragment` and `FirmwareFlashDialog` over any app using `TYPE_APPLICATION_OVERLAY` without posting a status bar notification.
- **4-Tier Permission Elevation (`PanelPermissionManager`)**: Module (`service.sh`) → Root (`su`) → Shizuku (`dev.rikka.shizuku:api:13.1.5`) → Guided manual UI (`PermissionGuideDialog`).
- **Panel-Only Settings (`SettingsScreen`)**: Hardware NVS settings remain in Webroot Dashboard. The launcher manages API endpoint/auth/password reset, language, overlay, 24/7 standby screen-on, permission guide/auto-grant, `RUN SELF-TEST`, `REBOOT MCU`, `SYNC RTC NOW`, `RESTART BRIDGE`, and Android/Home settings.
- **Fullscreen App Drawer (`AppDrawerDialog`)**: Supports native `LauncherApps` shortcuts with adaptive circular contrast backgrounds for transparent dark/light icons.
- **Boot & Flash Terminals**: `cmd.py`-parity log formatting, smart auto-scroll, red/yellow/green status progress, and 8s auto-close countdown on success (cancelled only on real user scroll/drag or tap/long-press).

## Media controls

[MediaControls.kt](composeApp/src/commonMain/kotlin/com/jacktor/audiopanel/service/MediaControls.kt) routes each tap to one backend. The ESP32 reports its debounced input in `rt.bt_state`, `rt.input` and `hz1.inputs.bt`. A powered QCC module with an SPP link can still be on AUX. The firmware does not publish a continuous A2DP playback flag. The Bluetooth play/pause icon follows the requested action and optional GAIA device status events.

| Control | BT input with SPP | Local input |
| --- | --- | --- |
| Transport and volume | QCC AVRCP | Android media keys and music stream volume |
| Channel | `setchannel` | Authenticated native `channel_mode` when advertised in `status` |
| EQ preset | `setpreset` cycles 0 (flat) through 6 | Disabled |
| Bass boost and 3D | `setbass` and `set3d` | Disabled |

The native channel handler sets Android mono and balance, persists the mode and forwards `setchannel` to the ESP32. Direct ALSA clients may ignore Android mixer settings. The non-root Bridge has no local channel handler. Bluetooth controls wait for SPP, and DSP settings wait for their NVS fields. The reserved `StereoLabAdapter` has no network implementation.
