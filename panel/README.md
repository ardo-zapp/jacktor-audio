# Android panel projects

The Android device connected to the ESP32 runs one USB transport. The launcher can run on that device or on a separate Android or desktop client. The [system diagram](../README.md#1-system-architecture) shows both paths.

## Choose a transport

| Profile | USB access | HTTP and SSE | Scope |
| --- | --- | --- | --- |
| [Bridge](bridge/README.md) | Android USB Host permission | 8080 | Standalone APK. Root is optional. Telemetry, commands and experimental ESP32 flashing. |
| [Universal Root](universal/README.md) | Linux TTY on rooted ARM64 Android | 80 | Generic root module. Prefer a working native CP210x driver. GKI support is experimental. |
| [Realme Bengal](realme-bengal/README.md) | RMX2195-specific Linux 4.19 driver | 80 | Realme C15 Qualcomm Edition with C.06 base firmware. This is the only profile with partition images. |

## Repository layout

| Directory | Contents |
| --- | --- |
| [launcher/](launcher/README.md) | Shared Compose client, Android HOME app and desktop JVM app |
| [bridge/app/](bridge/app/) | USB Host service, HTTP server, ROM sync helper and bundled WebUI |
| [universal/](universal/) | `bin/`, `kpm/`, `modul/` and `scripts/` for the generic root profile |
| [realme-bengal/](realme-bengal/) | Device-specific versions of those four directories plus `image/` |
| [android-sdk.gradle](android-sdk.gradle) | Shared SDK detection for both Gradle projects |

Gradle looks for an installed SDK using `ANDROID_HOME`, `ANDROID_SDK_ROOT` and common user directories. It creates a missing `local.properties` and preserves existing files. Keep both projects under `panel/` so their settings scripts can load the shared file.

## Build from the repository root

```bash
(cd panel/bridge && ./gradlew :app:assembleDebug)
(cd panel/launcher && ./gradlew :androidApp:assembleDebug)
(cd panel/launcher && ./gradlew :desktopApp:assemble)
```

## Integration status

- Both servers accept `auth_login` and `amp_cmd` and deliver telemetry via `stream`. Bridge retains the `login` and `send_cmd` aliases. Native system controls require root.
- Root profiles use `serial-bridge` on local TCP port 7777. Bridge accesses USB directly. Run only one owner of the adapter at a time.
- See the [firmware upload options](../tools/README.md) for direct USB, rooted panel and experimental Bridge flashing.
- [Realme builds](realme-bengal/README.md) and [Universal builds](universal/README.md) use separate module trees. Check the target and installed module ID before syncing.
