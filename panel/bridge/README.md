# Android USB Host Bridge

Bridge connects an Android USB host to the amplifier without a root module, kernel patch or partition image. It serves the bundled dashboard and an HTTP/SSE API on port **8080**. For the rooted profiles see the [panel guide](../README.md).

## Repository layout

Paths below are relative to [app/src/main/](app/src/main/). Kotlin sources live in [com.jacktor.audiobridge](app/src/main/java/com/jacktor/audiobridge/).

| Path | Responsibility |
| --- | --- |
| `AndroidManifest.xml` and `res/xml/usb_device_filter.xml` | Service declarations and USB attachment filters |
| `MainActivity.kt` | Connection controls, capability checks and bootloader sync test |
| `usb/UsbSerialManager.kt` | USB permission, bulk endpoints and adapter configuration |
| `service/BridgeForegroundService.kt` | USB read loop, wake lock and telemetry broadcast |
| `server/JacktorBridgeServer.kt` | Static files, SSE and JSON actions |
| `flash/Esp32Flasher.kt` | DTR/RTS reset, ROM synchronization, image writes, verification and UART restoration |
| `privilege/PrivilegeManager.kt` | Optional Shizuku and root capability checks |
| [assets/webroot/](app/src/main/assets/webroot/) | Packaged dashboard and [translations](app/src/main/assets/webroot/i18n/README.md) |

## Build and connect

From the repository root, with the Android SDK installed, run

```bash
(cd panel/bridge && ./gradlew :app:assembleDebug)
```

Install the APK from `app/build/outputs/apk/debug/`. Attach the USB adapter, open Bridge and grant USB access. Bridge starts the connected-device service after permission is granted. Select **CONNECT USB** to retry. Point the [launcher](../launcher/README.md) at port 8080.

## API and firmware

The WebUI, launcher and Python tools use `auth_login`, `auth_check`, `amp_cmd`, `status` and `stream`. A valid token is required for telemetry, control and firmware operations. Use a trusted network because the server uses HTTP. Change the project default password in the dashboard. The password change invalidates active sessions.

**TEST FLASH SYNC** performs a reset and handshake only. To write firmware, use `python3 tools/upload.py panel --profile bridge` from the repository root. The server stages three images in RAM under a transaction ID. Incomplete uploads expire after two minutes. The flasher checks the ESP32 ROM identifier, switches to 921,600 bps and verifies each written region using the [ESP32 ROM protocol](https://docs.espressif.com/projects/esptool/en/latest/esp32/advanced-topics/serial-protocol.html). It targets the [4 MiB factory layout](../../firmware/amplifier/partitions/jacktor_audio_factory.csv).

This path is experimental. [Simulated ROM tests](app/src/test/java/com/jacktor/audiobridge/flash/Esp32FlasherTest.kt) cover transfer integrity, chip mismatch and invalid partitions. Device validation is still required. Run `(cd panel/bridge && ./gradlew :app:testDebugUnitTest)` to repeat the tests.
