#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
tools/jacktor_config.py
Centralized default configuration for Jacktor Audio host tools.

Override any value without editing source files by either:
  1. Setting the corresponding environment variable, or
  2. Creating `tools/config/local_config.json` (gitignored).
"""

import json
import os
import sys
import tempfile
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
CONFIG_DIR = TOOLS_DIR / "config"
LOCAL_CONFIG_FILE = CONFIG_DIR / "local_config.json"

# Ordered schema: (json_key, env_key, prompt_label, default_value, is_int)
CONFIG_SCHEMA = (
    ("username", "JACKTOR_API_USER", "API/SSH Username", "root", False),
    ("http_port", "JACKTOR_HTTP_PORT", "Panel HTTP Port", 80, True),
    ("ssh_port", "JACKTOR_SSH_PORT", "Panel SSH Port", 22, True),
    ("beacon_port", "JACKTOR_BEACON_PORT", "Discovery UDP Beacon Port", 42424, True),
    ("serial_bridge_port", "JACKTOR_TCP_PORT", "Serial Bridge TCP Port", 7777, True),
    ("baud_rate", "JACKTOR_BAUD", "ESP32 UART Baud Rate", 921600, True),
    ("tty_port", "JACKTOR_TTY_PORT", "Local USB Serial Port", "/dev/ttyUSB0", False),
    ("remote_moddir", "JACKTOR_MODULE_DIR", "Remote Module Directory", "/data/adb/modules/jacktor-audio-framework", False),
    ("app_package", "JACKTOR_APP_PACKAGE", "Android App Package", "com.jacktor.audiopanel", False),
)

# Concise subset prompted interactively when local_config.json is missing/incomplete.
# Remaining keys are auto-filled with their defaults unless explicitly listed in required_keys.
INTERACTIVE_PROMPT_KEYS = ("username", "http_port", "ssh_port", "baud_rate", "tty_port")

_SCHEMA_BY_KEY = {row[0]: row for row in CONFIG_SCHEMA}


def _load_local_config() -> dict:
    if not LOCAL_CONFIG_FILE.is_file():
        return {}
    try:
        data = json.loads(LOCAL_CONFIG_FILE.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except Exception:
        return {}


_LOCAL = _load_local_config()


def _get_str(env_key: str, json_key: str, default: str) -> str:
    val = os.getenv(env_key)
    if val is not None and val != "":
        return val
    jval = _LOCAL.get(json_key)
    if isinstance(jval, str) and jval != "":
        return jval
    return default


def _get_int(env_key: str, json_key: str, default: int) -> int:
    val = os.getenv(env_key)
    if val is not None and val != "":
        try:
            return int(val)
        except ValueError:
            pass
    jval = _LOCAL.get(json_key)
    if isinstance(jval, int):
        return jval
    if isinstance(jval, str):
        try:
            return int(jval)
        except ValueError:
            pass
    return default


DEFAULT_USERNAME = _get_str("JACKTOR_API_USER", "username", "root")
DEFAULT_PASSWORD = _get_str("JACKTOR_API_PASSWORD", "password", "furry2026")
DEFAULT_HTTP_PORT = _get_int("JACKTOR_HTTP_PORT", "http_port", 80)
DEFAULT_SSH_PORT = _get_int("JACKTOR_SSH_PORT", "ssh_port", 22)
DEFAULT_BEACON_PORT = _get_int("JACKTOR_BEACON_PORT", "beacon_port", 42424)
DEFAULT_SERIAL_BRIDGE_PORT = _get_int("JACKTOR_TCP_PORT", "serial_bridge_port", 7777)
DEFAULT_BAUD_RATE = _get_int("JACKTOR_BAUD", "baud_rate", 921600)
DEFAULT_TTY_PORT = _get_str("JACKTOR_TTY_PORT", "tty_port", "/dev/ttyUSB0")
DEFAULT_REMOTE_MODDIR = _get_str(
    "JACKTOR_MODULE_DIR", "remote_moddir", "/data/adb/modules/jacktor-audio-framework"
)
DEFAULT_APP_PACKAGE = _get_str(
    "JACKTOR_APP_PACKAGE", "app_package", "com.jacktor.audiopanel"
)


def _refresh_globals(cfg: dict) -> None:
    global _LOCAL
    global DEFAULT_USERNAME, DEFAULT_HTTP_PORT, DEFAULT_SSH_PORT
    global DEFAULT_BEACON_PORT, DEFAULT_SERIAL_BRIDGE_PORT
    global DEFAULT_BAUD_RATE, DEFAULT_TTY_PORT
    global DEFAULT_REMOTE_MODDIR, DEFAULT_APP_PACKAGE

    _LOCAL = dict(cfg)
    DEFAULT_USERNAME = _get_str("JACKTOR_API_USER", "username", "root")
    DEFAULT_HTTP_PORT = _get_int("JACKTOR_HTTP_PORT", "http_port", 80)
    DEFAULT_SSH_PORT = _get_int("JACKTOR_SSH_PORT", "ssh_port", 22)
    DEFAULT_BEACON_PORT = _get_int("JACKTOR_BEACON_PORT", "beacon_port", 42424)
    DEFAULT_SERIAL_BRIDGE_PORT = _get_int("JACKTOR_TCP_PORT", "serial_bridge_port", 7777)
    DEFAULT_BAUD_RATE = _get_int("JACKTOR_BAUD", "baud_rate", 921600)
    DEFAULT_TTY_PORT = _get_str("JACKTOR_TTY_PORT", "tty_port", "/dev/ttyUSB0")
    DEFAULT_REMOTE_MODDIR = _get_str(
        "JACKTOR_MODULE_DIR", "remote_moddir", "/data/adb/modules/jacktor-audio-framework"
    )
    DEFAULT_APP_PACKAGE = _get_str(
        "JACKTOR_APP_PACKAGE", "app_package", "com.jacktor.audiopanel"
    )


def save_local_config(data: dict) -> None:
    """Atomically save non-secret local config to tools/config/local_config.json (0600)."""
    CONFIG_DIR.mkdir(parents=True, exist_ok=True)
    clean_data = {k: v for k, v in data.items() if k != "password"}
    payload = json.dumps(clean_data, indent=2, ensure_ascii=False) + "\n"
    with tempfile.NamedTemporaryFile(
        mode="w", encoding="utf-8", dir=CONFIG_DIR, delete=False
    ) as tmp:
        tmp_path = Path(tmp.name)
        try:
            tmp.write(payload)
            tmp.flush()
            os.fsync(tmp.fileno())
            tmp.close()
            os.chmod(tmp_path, 0o600)
            os.replace(tmp_path, LOCAL_CONFIG_FILE)
        finally:
            if tmp_path.exists():
                tmp_path.unlink(missing_ok=True)


def _has_valid_value(cfg: dict, json_key: str) -> bool:
    if json_key not in cfg:
        return False
    val = cfg.get(json_key)
    if val is None or val == "":
        return False
    spec = _SCHEMA_BY_KEY.get(json_key)
    if spec and spec[4]:
        if isinstance(val, bool):
            return False
        if isinstance(val, int):
            return True
        if isinstance(val, str):
            try:
                int(val)
                return True
            except ValueError:
                return False
        return False
    return isinstance(val, str)


def ensure_config(required_keys=None, interactive: bool = True) -> dict:
    """
    Ensure tools/config/local_config.json exists and contains all required keys.

    - Interactive TTY: prompts user for missing keys (Enter accepts default) and auto-saves.
    - Non-interactive: auto-generates missing keys from env vars or defaults silently.
    """
    cfg = _load_local_config()
    keys_to_check = (
        tuple(row[0] for row in CONFIG_SCHEMA)
        if required_keys is None
        else tuple(required_keys)
    )
    missing = [k for k in keys_to_check if not _has_valid_value(cfg, k)]

    if LOCAL_CONFIG_FILE.is_file() and not missing:
        _refresh_globals(cfg)
        return cfg

    use_prompt = bool(interactive and sys.stdin.isatty())
    if use_prompt:
        print("[CONFIG] Konfigurasi lokal belum lengkap (tools/config/local_config.json).")
        print("[CONFIG] Tekan Enter untuk menggunakan nilai default.")

    for json_key, env_key, label, default_val, is_int in CONFIG_SCHEMA:
        if _has_valid_value(cfg, json_key):
            if is_int and isinstance(cfg[json_key], str):
                cfg[json_key] = int(cfg[json_key])
            continue

        env_val = os.getenv(env_key)
        if env_val is not None and env_val != "":
            if is_int:
                try:
                    cfg[json_key] = int(env_val)
                    continue
                except ValueError:
                    pass
            else:
                cfg[json_key] = env_val
                continue

        should_prompt = use_prompt and json_key in missing and (
            required_keys is not None or json_key in INTERACTIVE_PROMPT_KEYS
        )
        if should_prompt:
            while True:
                try:
                    raw = input(f"  {label} [{default_val}]: ").strip()
                except (EOFError, KeyboardInterrupt):
                    print()
                    cfg[json_key] = default_val
                    break

                if not raw:
                    cfg[json_key] = default_val
                    break

                if is_int:
                    try:
                        cfg[json_key] = int(raw)
                        break
                    except ValueError:
                        print("  [!] Masukkan angka bulat yang valid.")
                        continue
                cfg[json_key] = raw
                break
        else:
            cfg[json_key] = default_val

    # Never persist plaintext password in local_config.json
    cfg.pop("password", None)
    try:
        save_local_config(cfg)
        if use_prompt:
            print("[CONFIG] Konfigurasi disimpan ke tools/config/local_config.json")
    except OSError:
        pass

    _refresh_globals(cfg)
    return cfg
