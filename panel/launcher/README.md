# Jacktor Audio Launcher

The [Compose Multiplatform](composeApp/) client displays ESP32 telemetry on Android and desktop. A [panel transport](../README.md) connects to the serial adapter.

## Repository layout

| Gradle module or source set | Responsibility |
| --- | --- |
| [composeApp/src/commonMain/](composeApp/src/commonMain/) | Shared UI, settings, translations, telemetry models, parser, repository and Ktor connections |
| [composeApp/src/androidMain/](composeApp/src/androidMain/) | Android platform services, Ktor, preferences and media listener |
| [composeApp/src/desktopMain/](composeApp/src/desktopMain/) | JVM services, OkHttp, TCP client and local preferences |
| [androidApp/](androidApp/) | Android HOME launcher entry point for `com.jacktor.audiopanel` |
| [desktopApp/](desktopApp/) | Compose desktop entry point |
| [gradle/libs.versions.toml](gradle/libs.versions.toml) | SDK, Kotlin, Compose and library versions |

## Build

Run from the repository root. Gradle uses [SDK detection](../android-sdk.gradle) for the Android build.

```bash
(cd panel/launcher && ./gradlew :androidApp:assembleDebug)
(cd panel/launcher && ./gradlew :desktopApp:assemble)
```

The debug APK appears under `androidApp/build/outputs/apk/debug/`. Desktop artifacts appear under `desktopApp/build/`.

## Endpoint selection

In Settings, choose **Root** for a local native module on port 80, **Bridge** for the local Android USB Host server on port 8080, or specify the panel URL for a remote client. The TCP fallback uses the separately configured serial host and port 7777.

Telemetry uses SSE. The status client polls `status` and `flash_status`. The launcher uses form-encoded `auth_login` and `amp_cmd` requests. Tokens are stored per endpoint. Local profiles try the default credentials. For a remote server or a changed password, select the URL, apply it, then sign in under Settings. NVS controls wait for `hz1.nvs` and the duty slider requires custom fan mode. The client marks data stale after five seconds without an amplifier telemetry frame.
