from __future__ import annotations

from datetime import datetime, timedelta, timezone
from pathlib import Path
import plistlib
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import auto_resign  # noqa: E402

UTC = timezone.utc


def make_profile_plist(
    app_id: str = "36UQC5VYCL.com.example.couplecredit",
    created: datetime = datetime(2026, 11, 27, 17, 0, 23),
    expires: datetime = datetime(2026, 12, 4, 17, 0, 23),
    devices: list[str] | None = None,
    uuid: str = "4fb66d4e-1067-4640-86e6-5b7cd29dc85a",
    name: str = "iOS Team Provisioning Profile: com.example.couplecredit",
) -> bytes:
    payload = {
        "UUID": uuid,
        "Name": name,
        "CreationDate": created,
        "ExpirationDate": expires,
        "Entitlements": {"application-identifier": app_id},
        "ProvisionedDevices": devices if devices is not None else ["00008150-00027DEC21EBC01C"],
    }
    return plistlib.dumps(payload, fmt=plistlib.FMT_XML)


class AutoResignTests(unittest.TestCase):
    def test_parse_profile_plist_normalizes_naive_utc(self) -> None:
        raw = make_profile_plist()
        info = auto_resign.parse_profile_plist(raw)
        self.assertEqual(info.app_id, "36UQC5VYCL.com.example.couplecredit")
        self.assertEqual(info.expiration_date.tzinfo, UTC)
        self.assertEqual(info.creation_date.tzinfo, UTC)
        self.assertIn("00008150-00027DEC21EBC01C", info.provisioned_devices)

    def test_decide_action_thresholds_and_pending_install(self) -> None:
        now = datetime(2026, 11, 28, 0, 0, 0, tzinfo=UTC)
        far_expiry = now + timedelta(hours=100)
        near_expiry = now + timedelta(hours=36)
        expired = now - timedelta(hours=1)

        # > 48h remaining and no pending install -> no-op
        d1 = auto_resign.decide_action(
            now,
            far_expiry,
            {"lastInstalledExpiresAt": auto_resign.format_iso_utc(far_expiry), "pendingInstall": False},
            renew_before_hours=48,
        )
        self.assertFalse(d1.should_renew)
        self.assertFalse(d1.should_install)

        # <= 48h remaining -> renew & install
        d2 = auto_resign.decide_action(
            now,
            near_expiry,
            {"lastInstalledExpiresAt": auto_resign.format_iso_utc(near_expiry), "pendingInstall": False},
            renew_before_hours=48,
        )
        self.assertTrue(d2.should_renew)
        self.assertTrue(d2.should_install)

        # > 48h freshly built & pendingInstall=True -> skip rebuild, install only
        d3 = auto_resign.decide_action(
            now,
            far_expiry,
            {
                "lastInstalledExpiresAt": auto_resign.format_iso_utc(near_expiry),
                "latestBuiltExpiresAt": auto_resign.format_iso_utc(far_expiry),
                "pendingInstall": True,
            },
            renew_before_hours=48,
        )
        self.assertFalse(d3.should_renew)
        self.assertTrue(d3.should_install)

        # Force always renews and installs
        d4 = auto_resign.decide_action(
            now,
            far_expiry,
            {"lastInstalledExpiresAt": auto_resign.format_iso_utc(far_expiry)},
            renew_before_hours=48,
            force=True,
        )
        self.assertTrue(d4.should_renew)
        self.assertTrue(d4.should_install)

        # Missing or expired profile -> renew & install
        d5 = auto_resign.decide_action(now, None, {}, renew_before_hours=48)
        self.assertTrue(d5.should_renew)
        d6 = auto_resign.decide_action(now, expired, {}, renew_before_hours=48)
        self.assertTrue(d6.should_renew)

    def test_next_build_number_monotonic(self) -> None:
        self.assertEqual(auto_resign.next_build_number(9, 8, 9), 10)
        self.assertEqual(auto_resign.next_build_number(None, 11, 9), 12)
        self.assertEqual(auto_resign.next_build_number(None, None, 9), 10)

    def test_evaluate_device_reachability(self) -> None:
        udid = "00008150-00027DEC21EBC01C"
        wired = {
            "result": {
                "devices": [
                    {
                        "hardwareProperties": {"udid": udid},
                        "deviceProperties": {"name": "芋泥蛋糕"},
                        "connectionProperties": {
                            "pairingState": "paired",
                            "tunnelState": "connected",
                            "transportType": "wired",
                        },
                    }
                ]
            }
        }
        self.assertTrue(auto_resign.evaluate_device_reachability(wired, udid).reachable)

        for transport in ("localNetwork", "wireless"):
            wifi_wakeable = {
                "result": {
                    "devices": [
                        {
                            "hardwareProperties": {"udid": udid},
                            "deviceProperties": {"name": "芋泥蛋糕"},
                            "connectionProperties": {
                                "pairingState": "paired",
                                "tunnelState": "disconnected",
                                "transportType": transport,
                            },
                        }
                    ]
                }
            }
            self.assertTrue(auto_resign.evaluate_device_reachability(wifi_wakeable, udid).reachable)

        offline = {
            "result": {
                "devices": [
                    {
                        "hardwareProperties": {"udid": udid},
                        "deviceProperties": {"name": "芋泥蛋糕"},
                        "connectionProperties": {
                            "pairingState": "paired",
                            "tunnelState": "unavailable",
                            "transportType": "localNetwork",
                        },
                    }
                ]
            }
        }
        self.assertFalse(auto_resign.evaluate_device_reachability(offline, udid).reachable)
        self.assertFalse(auto_resign.evaluate_device_reachability(offline, "MISSING").found)

    def test_backup_and_restore_isolates_target_app(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            prof_dir = root / "profiles"
            prof_dir.mkdir()
            backup_dir = root / "backup"
            target_prof = prof_dir / "target.mobileprovision"
            other_prof = prof_dir / "other.mobileprovision"
            target_bytes = make_profile_plist("36UQC5VYCL.com.example.couplecredit")
            other_bytes = make_profile_plist("36UQC5VYCL.com.example.other")
            target_prof.write_bytes(target_bytes)
            other_prof.write_bytes(other_bytes)

            matches = auto_resign.select_matching_profiles(
                [target_prof, other_prof],
                "36UQC5VYCL.com.example.couplecredit",
                decode_fn=lambda p: p.read_bytes(),
            )
            self.assertEqual([p for p, _ in matches], [target_prof])

            backed_up = auto_resign.backup_and_remove_profiles([p for p, _ in matches], backup_dir)
            self.assertFalse(target_prof.exists())
            self.assertTrue(other_prof.exists())
            self.assertEqual(other_prof.read_bytes(), other_bytes)

            auto_resign.restore_profiles(backed_up)
            self.assertTrue(target_prof.exists())
            self.assertEqual(target_prof.read_bytes(), target_bytes)

    def test_render_launchd_plist(self) -> None:
        config = {
            "label": "com.couplecredit.ios-auto-resign",
            "pythonPath": "/opt/homebrew/bin/python3",
            "nodeBinDir": "/Users/example/.nvm/versions/node/v24.14.0/bin",
            "apiBaseUrl": "https://api.couplecredit.top",
            "checkIntervalSeconds": 7200,
        }
        env = auto_resign.build_subprocess_env(config)
        self.assertEqual(env["EXPO_PUBLIC_API_BASE_URL"], "https://api.couplecredit.top")
        raw = auto_resign.render_launchd_plist(
            config,
            Path("/tmp/scripts/auto_resign.py"),
            Path("/tmp/scripts/config.json"),
        )
        parsed = plistlib.loads(raw)
        self.assertEqual(parsed["Label"], "com.couplecredit.ios-auto-resign")
        self.assertEqual(parsed["StartInterval"], 7200)
        self.assertTrue(parsed["RunAtLoad"])
        self.assertEqual(parsed["LimitLoadToSessionType"], "Aqua")
        self.assertIn("/Users/example/.nvm/versions/node/v24.14.0/bin", parsed["EnvironmentVariables"]["PATH"])
        self.assertTrue(parsed["EnvironmentVariables"]["NODE_BINARY"].endswith("/node"))
        self.assertEqual(
            parsed["EnvironmentVariables"]["EXPO_PUBLIC_API_BASE_URL"],
            "https://api.couplecredit.top",
        )
        self.assertEqual(parsed["ProgramArguments"][-1], "check")

    def test_read_app_api_base_url(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            app_dir = Path(tmp) / "coupleCredit.app"
            self.assertIsNone(auto_resign.read_app_api_base_url(app_dir))
            bundle_dir = app_dir / "EXConstants.bundle"
            bundle_dir.mkdir(parents=True)
            (bundle_dir / "app.config").write_text(
                '{"extra":{"apiBaseUrl":"https://api.couplecredit.top"}}',
                encoding="utf-8",
            )
            self.assertEqual(auto_resign.read_app_api_base_url(app_dir), "https://api.couplecredit.top")


if __name__ == "__main__":
    unittest.main()
