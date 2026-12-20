# Jacktor Audio Launcher (`panel/launcher/`)

Full Kotlin Multiplatform (KMP) Compose Multiplatform control panel launcher for Jacktor Audio.

## Module Structure
- **`:composeApp`** (`commonMain` / `androidMain` / `desktopMain`)
  - `commonMain`: Pure KMP UI (Material 3 `1.9.0`), `IndustrialTheme`, `AmplifierRepository`, `TelemetryParser`, Ktor `3.6.3` HTTP/SSE client, `StatusFetcher`, `TelemetryConnectionManager`, `PanelStrings` (ID/EN). **Zero `android.*` or `java.*` imports.**
  - `androidMain`: Android `actual` implementations (`OkHttp` engine, `SharedPreferences`, `su` root token lookup, `LocalSocket`, `MediaNotificationListenerService`, App Drawer).
  - `desktopMain`: JVM Desktop `actual` implementations (`CIO` engine, `~/.config/jacktor-launcher/prefs.properties`, TCP `:7777` fallback).
- **`:androidApp`**: Thin Android HOME launcher shell (`com.jacktor.audiopanel`).
- **`:desktopApp`**: Thin Compose Desktop shell.

## Build Targets
```bash
cd panel/launcher
./gradlew :androidApp:assembleDebug   # Android APK
./gradlew :desktopApp:assemble        # Desktop JVM JAR
```

## API Endpoint Configuration
Open **Settings -> Endpoint Jacktor API** to switch between:
- **Root `:80`** (`http://127.0.0.1:80` — `panel/realme-bengal/` & `panel/universal/`)
- **Bridge `:8080`** (`http://127.0.0.1:8080` — `panel/bridge/`)
- **Custom LAN URL** (useful for Desktop JVM)
