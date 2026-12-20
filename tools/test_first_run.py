"""Exercise first use without touching real credentials or contacting a panel."""

import json
import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import auth_client
import jacktor_config as config


class FirstRunTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.addCleanup(config._refresh_globals, config._LOCAL)
        directory = Path(tmp.name) / "config"
        self.settings = directory / "local_config.json"
        self.credentials = directory / "credentials.enc"
        for override in (
            patch.multiple(config, CONFIG_DIR=directory, LOCAL_CONFIG_FILE=self.settings),
            patch.multiple(auth_client, CONFIG_DIR=directory, CRED_FILE=self.credentials,
                           DEFAULT_USERNAME="test", DEFAULT_PASSWORD="example"),
            patch.dict(os.environ, {}, clear=True),
            patch("builtins.input", side_effect=AssertionError("Unexpected setup prompt")),
            patch("getpass.getpass", side_effect=AssertionError("Unexpected login prompt")),
            patch("sys.stdin.isatty", return_value=True),
        ):
            override.start()
            self.addCleanup(override.stop)

    def test_first_login(self):
        client = auth_client.JacktorApiClient
        with patch.object(client, "login", return_value=True) as login:
            client.authenticate(host="panel.invalid")
            login.assert_called_once_with("test", "example")
        self.assertEqual(json.loads(self.settings.read_text())["baud_rate"], 921600)
        self.assertEqual(client.load_saved_credentials()["password"], "example")
        for path in (self.settings, self.credentials):
            self.assertNotIn("example", path.read_text())
            if os.name == "posix":
                self.assertEqual(path.stat().st_mode & 0o777, 0o600)

    def test_bridge_uses_selected_port_and_separate_session(self):
        client = auth_client.JacktorApiClient
        config.save_local_config({"username": "test"})
        client.save_credentials({"host": "panel.invalid", "port": 80,
                                 "token": "native-token", "password": "native-only"})
        with patch.object(auth_client, "discover_jacktor_panel", return_value="panel.invalid") as discover, \
                patch.object(client, "login", return_value=True) as login, \
                patch.object(client, "check_auth", side_effect=AssertionError("Wrong token")):
            bridge = client.authenticate(port=8080, interactive=False)
        discover.assert_called_once_with(interactive=False, port=8080)
        login.assert_called_once_with("test", "example")
        self.assertEqual(bridge.port, 8080)
        self.assertEqual(client.load_saved_credentials()["port"], 8080)

    def test_partial_settings_and_transient_overrides(self):
        config.save_local_config({"http_port": 8080, "username": "custom"})
        with patch.dict(os.environ, JACKTOR_HTTP_PORT="8081"):
            self.assertEqual(config.ensure_config()["http_port"], 8081)
        saved = self.settings.read_bytes()
        settings = config.ensure_config()
        self.assertEqual(settings["http_port"], 8080)
        self.assertEqual(settings["username"], "custom")
        self.assertEqual(settings["ssh_port"], 22)
        self.assertEqual(self.settings.read_bytes(), saved)


if __name__ == "__main__":
    unittest.main()
