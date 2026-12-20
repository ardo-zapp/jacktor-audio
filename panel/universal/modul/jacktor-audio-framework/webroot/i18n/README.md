# Universal Root WebUI translations

This directory belongs to the Universal Root dashboard and login page. Other profiles have separate WebUI copies. The Compose launcher uses its own Kotlin strings.

## Files and lookup order

[The WebUI loader](../i18n.js) requests `action=languages` first, then tries [languages.json](languages.json). It defaults to [Indonesian](id.json) and uses [English](en.json) for missing translation keys.

The native [CGI implementation](../../../../bin/jacktor-api/jacktor-api.c) scans the WebUI language directory. It ignores `languages.json` and `manifest.json`. Deploy the updated WebUI to the matching root module.

## Add a language

1. Copy `en.json` to a file named after the language code, such as `ja.json`.
2. Update `lang_code`, `lang_name` and `lang_flag`. Translate values while keeping the existing keys and placeholders.
3. Add a matching entry to `languages.json`. For example, use the following object inside the array.

```json
{"code": "ja", "name": "日本語", "flag": "JP", "file": "ja.json"}
```

4. Verify the selector on both the login page and the dashboard after deployment.
