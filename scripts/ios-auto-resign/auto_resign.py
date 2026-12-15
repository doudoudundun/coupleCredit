#!/opt/homebrew/bin/python3
"""Automatic 7-day iOS development provisioning renewal and device re-install CLI."""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
import fcntl
import json
import os
from pathlib import Path
import plistlib
import shutil
import subprocess
import sys
import tempfile
from typing import Any, Callable

UTC = timezone.utc
CST = timezone(timedelta(hours=8))
XCODEBUILD_PATH = "/Applications/Xcode.app/Contents/Developer/usr/bin/xcodebuild"
DEFAULT_PROFILE_DIRS = (
    Path.home() / "Library/Developer/Xcode/UserData/Provisioning Profiles",
    Path.home() / "Library/MobileDevice/Provisioning Profiles",
)


@dataclass(frozen=True)
class ProfileInfo:
    """Decoded fields from a .mobileprovision CMS envelope."""

    app_id: str
    creation_date: datetime
    expiration_date: datetime
    provisioned_devices: tuple[str, ...]
    uuid: str
    name: str


@dataclass(frozen=True)
class Decision:
    """Computed renewal and device install actions for the current check."""

    should_renew: bool
    should_install: bool
    remaining_hours: float | None
    effective_expiry: datetime | None
    reason: str


@dataclass(frozen=True)
class DeviceStatus:
    """Reachability snapshot for a target iOS device in devicectl."""

    found: bool
    paired: bool
    reachable: bool
    name: str
    transport_type: str
    tunnel_state: str


def ensure_utc(dt: datetime) -> datetime:
    """Normalize naive plist datetimes (which Apple encodes as UTC) to aware UTC."""
    if dt.tzinfo is None:
        return dt.replace(tzinfo=UTC)
    return dt.astimezone(UTC)


def parse_iso_utc(value: Any) -> datetime | None:
    """Parse an ISO-8601 timestamp string into an aware UTC datetime."""
    if not isinstance(value, str) or not value.strip():
        return None
    text = value.strip()
    if text.endswith("Z"):
        text = text[:-1] + "+00:00"
    try:
        return ensure_utc(datetime.fromisoformat(text))
    except ValueError:
        return None


def format_iso_utc(dt: datetime | None) -> str | None:
    """Format an aware datetime as canonical UTC ISO string with Z suffix."""
    if dt is None:
        return None
    return ensure_utc(dt).strftime("%Y-%m-%dT%H:%M:%SZ")


def format_cst(dt: datetime | None) -> str:
    """Format a datetime in Asia/Shanghai (UTC+8) for human-readable status."""
    if dt is None:
        return "未知"
    return ensure_utc(dt).astimezone(CST).strftime("%Y-%m-%d %H:%M:%S CST")


def parse_profile_plist(plist_bytes: bytes) -> ProfileInfo:
    """Parse decoded XML plist bytes from a .mobileprovision file."""
    data = plistlib.loads(plist_bytes)
    entitlements = data.get("Entitlements") or {}
    app_id = str(entitlements.get("application-identifier") or "")
    creation = data.get("CreationDate")
    expiration = data.get("ExpirationDate")
    if not isinstance(creation, datetime) or not isinstance(expiration, datetime):
        raise ValueError("Provisioning profile missing CreationDate or ExpirationDate")
    devices = tuple(str(item) for item in (data.get("ProvisionedDevices") or []))
    return ProfileInfo(
        app_id=app_id,
        creation_date=ensure_utc(creation),
        expiration_date=ensure_utc(expiration),
        provisioned_devices=devices,
        uuid=str(data.get("UUID") or ""),
        name=str(data.get("Name") or ""),
    )


def decode_mobileprovision(path: Path) -> bytes:
    """Extract the inner plist XML from a signed .mobileprovision file."""
    return subprocess.check_output(
        ["security", "cms", "-D", "-i", str(path)],
        stderr=subprocess.DEVNULL,
    )


def select_matching_profiles(
    profile_paths: list[Path],
    app_id: str,
    decode_fn: Callable[[Path], bytes] | None = None,
) -> list[tuple[Path, ProfileInfo]]:
    """Return all profiles in profile_paths whose application-identifier matches app_id."""
    decoder = decode_fn or decode_mobileprovision
    matches: list[tuple[Path, ProfileInfo]] = []
    for path in profile_paths:
        if not path.is_file():
            continue
        try:
            info = parse_profile_plist(decoder(path))
        except (subprocess.SubprocessError, plistlib.InvalidFileException, ValueError, OSError):
            continue
        if info.app_id == app_id:
            matches.append((path, info))
    return matches


def list_profile_files(profile_dirs: tuple[Path, ...] = DEFAULT_PROFILE_DIRS) -> list[Path]:
    """Collect .mobileprovision files across Xcode and MobileDevice profile directories."""
    paths: list[Path] = []
    for directory in profile_dirs:
        if directory.is_dir():
            paths.extend(sorted(directory.glob("*.mobileprovision")))
    return paths


def pick_best_profile(
    matches: list[tuple[Path, ProfileInfo]],
    device_udid: str,
    now_utc: datetime,
) -> tuple[Path, ProfileInfo] | None:
    """Select the longest-lived valid profile covering device_udid, or latest match if all expired."""
    eligible = [
        (path, info)
        for path, info in matches
        if not device_udid or device_udid in info.provisioned_devices
    ]
    if not eligible:
        return None
    valid = [(path, info) for path, info in eligible if info.expiration_date > now_utc]
    pool = valid or eligible
    return max(pool, key=lambda item: item[1].expiration_date)


def decide_action(
    now_utc: datetime,
    active_profile_expiry: datetime | None,
    state: dict[str, Any],
    renew_before_hours: float,
    force: bool = False,
) -> Decision:
    """Decide whether to rebuild/resign and/or install onto the target device."""
    last_installed_expiry = parse_iso_utc(state.get("lastInstalledExpiresAt"))
    latest_built_expiry = parse_iso_utc(state.get("latestBuiltExpiresAt"))
    effective_expiry = last_installed_expiry or active_profile_expiry
    remaining_hours = (
        (effective_expiry - now_utc).total_seconds() / 3600.0
        if effective_expiry is not None
        else None
    )
    pending_install = bool(state.get("pendingInstall"))
    cutoff = now_utc + timedelta(hours=renew_before_hours)

    if force:
        return Decision(
            should_renew=True,
            should_install=True,
            remaining_hours=remaining_hours,
            effective_expiry=effective_expiry,
            reason="force",
        )

    has_fresh_built = latest_built_expiry is not None and latest_built_expiry > cutoff
    if has_fresh_built:
        should_renew = False
        reason = "built_app_already_fresh"
    elif remaining_hours is None or remaining_hours <= renew_before_hours:
        should_renew = True
        reason = "expiring_or_missing"
    else:
        should_renew = False
        reason = "valid_above_threshold"

    should_install = (
        should_renew
        or pending_install
        or (
            latest_built_expiry is not None
            and (last_installed_expiry is None or latest_built_expiry > last_installed_expiry)
        )
    )
    if not should_renew and should_install:
        reason = "pending_install" if pending_install else "newer_build_available"

    return Decision(
        should_renew=should_renew,
        should_install=should_install,
        remaining_hours=remaining_hours,
        effective_expiry=effective_expiry,
        reason=reason,
    )


def next_build_number(
    installed_build: int | None,
    state_last_build: int | None,
    fallback_build: int,
) -> int:
    """Compute a strictly monotonically increasing CFBundleVersion."""
    candidates = [
        value
        for value in (installed_build, state_last_build, fallback_build)
        if value is not None and value >= 0
    ]
    return max(candidates, default=0) + 1


def evaluate_device_reachability(devicectl_json: dict[str, Any], udid: str) -> DeviceStatus:
    """Inspect devicectl `device list` JSON to decide whether install can proceed."""
    devices = devicectl_json.get("result", {}).get("devices", [])
    for dev in devices:
        hw = dev.get("hardwareProperties") or {}
        if hw.get("udid") != udid and dev.get("identifier") != udid:
            continue
        conn = dev.get("connectionProperties") or {}
        pairing_state = str(conn.get("pairingState") or "")
        tunnel_state = str(conn.get("tunnelState") or "")
        transport_type = str(conn.get("transportType") or "")
        name = str((dev.get("deviceProperties") or {}).get("name") or "")
        paired = pairing_state == "paired"
        reachable = paired and (
            tunnel_state == "connected"
            or (tunnel_state == "disconnected" and transport_type in ("wired", "localNetwork", "wireless"))
        )
        return DeviceStatus(
            found=True,
            paired=paired,
            reachable=reachable,
            name=name,
            transport_type=transport_type,
            tunnel_state=tunnel_state,
        )
    return DeviceStatus(
        found=False,
        paired=False,
        reachable=False,
        name="",
        transport_type="",
        tunnel_state="",
    )


def backup_and_remove_profiles(
    matching_paths: list[Path],
    backup_dir: Path,
) -> list[tuple[Path, Path]]:
    """Copy matching provisioning profiles into backup_dir before removing originals."""
    backup_dir.mkdir(parents=True, exist_ok=True)
    backed_up: list[tuple[Path, Path]] = []
    for index, src in enumerate(matching_paths):
        dst = backup_dir / src.name
        if dst.exists():
            dst = backup_dir / f"{index}_{src.name}"
        shutil.copy2(src, dst)
        src.unlink()
        backed_up.append((src, dst))
    return backed_up


def restore_profiles(backed_up: list[tuple[Path, Path]]) -> None:
    """Restore backed-up provisioning profiles back to their original paths."""
    for src, dst in backed_up:
        if dst.exists():
            src.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(dst, src)


def build_subprocess_env(config: dict[str, Any]) -> dict[str, str]:
    """Construct PATH, NODE_BINARY, and EXPO_PUBLIC_API_BASE_URL for builds and launchd."""
    env = os.environ.copy()
    path_parts = []
    node_bin_dir = str(config.get("nodeBinDir") or "").strip()
    if node_bin_dir:
        path_parts.append(node_bin_dir)
        node_bin = Path(node_bin_dir) / "node"
        env["NODE_BINARY"] = str(node_bin) if node_bin.exists() else str(node_bin)
    api_base_url = str(config.get("apiBaseUrl") or "").strip()
    if api_base_url:
        env["EXPO_PUBLIC_API_BASE_URL"] = api_base_url
    for segment in (
        "/opt/homebrew/bin",
        "/usr/local/bin",
        "/usr/bin",
        "/bin",
        "/usr/sbin",
        "/sbin",
    ):
        if segment not in path_parts:
            path_parts.append(segment)
    existing = env.get("PATH", "")
    if existing:
        for segment in existing.split(":"):
            if segment and segment not in path_parts:
                path_parts.append(segment)
    env["PATH"] = ":".join(path_parts)
    env["HOME"] = str(Path.home())
    return env


def render_launchd_plist(config: dict[str, Any], script_path: Path, config_path: Path) -> bytes:
    """Generate the macOS LaunchAgent plist for periodic signature checks."""
    label = str(config["label"])
    python_path = str(config.get("pythonPath") or "/opt/homebrew/bin/python3")
    env = build_subprocess_env(config)
    plist_env: dict[str, str] = {
        "HOME": env["HOME"],
        "PATH": env["PATH"],
    }
    for extra_key in ("NODE_BINARY", "EXPO_PUBLIC_API_BASE_URL"):
        if extra_key in env:
            plist_env[extra_key] = env[extra_key]

    payload = {
        "Label": label,
        "ProgramArguments": [
            python_path,
            str(script_path.resolve()),
            "--config",
            str(config_path.resolve()),
            "check",
        ],
        "StartInterval": int(config.get("checkIntervalSeconds", 7200)),
        "RunAtLoad": True,
        "LimitLoadToSessionType": "Aqua",
        "EnvironmentVariables": plist_env,
        "StandardOutPath": f"/tmp/{label}.stdout.log",
        "StandardErrorPath": f"/tmp/{label}.stderr.log",
    }
    return plistlib.dumps(payload, fmt=plistlib.FMT_XML, sort_keys=False)


def load_config(config_path: Path) -> dict[str, Any]:
    """Load configuration JSON and expand ~ paths."""
    raw = json.loads(config_path.read_text(encoding="utf-8"))
    for key in ("projectDir", "fallbackAppPath", "stateDir", "nodeBinDir", "pythonPath"):
        if isinstance(raw.get(key), str) and raw[key]:
            raw[key] = str(Path(raw[key]).expanduser())
    return raw


def load_state(state_path: Path) -> dict[str, Any]:
    """Read state.json if present, otherwise return an empty dict."""
    if not state_path.is_file():
        return {}
    try:
        data = json.loads(state_path.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except (json.JSONDecodeError, OSError):
        return {}


def save_state(state_path: Path, state: dict[str, Any]) -> None:
    """Atomically write state.json inside stateDir."""
    state_path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(dir=str(state_path.parent), prefix=".state-", suffix=".json")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            json.dump(state, handle, ensure_ascii=False, indent=2)
            handle.write("\n")
        os.replace(tmp_name, state_path)
    except Exception:
        Path(tmp_name).unlink(missing_ok=True)
        raise


def log_line(message: str) -> None:
    """Emit timestamped log line in local time."""
    stamp = datetime.now(CST).strftime("%Y-%m-%d %H:%M:%S")
    print(f"[{stamp}] {message}", flush=True)


def run_devicectl_json(args: list[str], timeout: int = 30) -> tuple[int, dict[str, Any], str]:
    """Invoke `xcrun devicectl` with a temporary JSON output file."""
    with tempfile.NamedTemporaryFile(prefix="devicectl-", suffix=".json", delete=False) as tmp:
        tmp_path = Path(tmp.name)
    try:
        proc = subprocess.run(
            ["xcrun", "devicectl", *args, "--json-output", str(tmp_path)],
            capture_output=True,
            text=True,
            timeout=timeout,
        )
        data: dict[str, Any] = {}
        if tmp_path.is_file() and tmp_path.stat().st_size > 0:
            try:
                data = json.loads(tmp_path.read_text(encoding="utf-8"))
            except json.JSONDecodeError:
                data = {}
        return proc.returncode, data, (proc.stderr or proc.stdout or "").strip()
    finally:
        tmp_path.unlink(missing_ok=True)


def query_device_status(udid: str) -> DeviceStatus:
    """Query devicectl for target device reachability."""
    rc, data, _ = run_devicectl_json(["list", "devices"], timeout=25)
    if rc != 0 and not data:
        return DeviceStatus(False, False, False, "", "", "")
    return evaluate_device_reachability(data, udid)


def query_installed_build(udid: str, bundle_id: str) -> int | None:
    """Return installed CFBundleVersion int from the connected device, or None if unavailable."""
    rc, data, _ = run_devicectl_json(
        ["device", "info", "apps", "--device", udid, "--filter", f'bundleIdentifier == "{bundle_id}"'],
        timeout=30,
    )
    if rc != 0:
        return None
    apps = data.get("result", {}).get("apps", [])
    for app in apps:
        if app.get("bundleIdentifier") == bundle_id:
            try:
                return int(str(app.get("bundleVersion") or "").strip())
            except ValueError:
                return None
    return None


def inspect_app_bundle(app_path: Path, expected_bundle_id: str) -> tuple[int, ProfileInfo]:
    """Read CFBundleVersion and embedded.mobileprovision from a built .app bundle."""
    info_plist_path = app_path / "Info.plist"
    if not info_plist_path.is_file():
        raise FileNotFoundError(f"Missing Info.plist in {app_path}")
    with info_plist_path.open("rb") as handle:
        info_plist = plistlib.load(handle)
    bundle_id = str(info_plist.get("CFBundleIdentifier") or "")
    if bundle_id != expected_bundle_id:
        raise ValueError(f"Bundle identifier mismatch: {bundle_id} != {expected_bundle_id}")
    build_num = int(str(info_plist.get("CFBundleVersion") or "").strip())
    embedded = app_path / "embedded.mobileprovision"
    if not embedded.is_file():
        raise FileNotFoundError(f"Missing embedded.mobileprovision in {app_path}")
    profile = parse_profile_plist(decode_mobileprovision(embedded))
    return build_num, profile


def read_app_api_base_url(app_path: Path) -> str | None:
    """Read extra.apiBaseUrl from EXConstants.bundle/app.config inside a built .app."""
    app_config = app_path / "EXConstants.bundle" / "app.config"
    if not app_config.is_file():
        return None
    try:
        data = json.loads(app_config.read_text(encoding="utf-8"))
    except (json.JSONDecodeError, OSError):
        return None
    extra = data.get("extra") if isinstance(data, dict) else None
    if not isinstance(extra, dict):
        return None
    value = extra.get("apiBaseUrl")
    return str(value).strip() if isinstance(value, str) and value.strip() else None


def send_notification(config: dict[str, Any], title: str, message: str) -> None:
    """Show a macOS Notification Center alert via osascript."""
    if not config.get("notifications", True):
        return
    try:
        subprocess.run(
            [
                "osascript",
                "-e",
                "on run argv",
                "-e",
                "display notification (item 1 of argv) with title (item 2 of argv)",
                "-e",
                "end run",
                message,
                title,
            ],
            capture_output=True,
            timeout=10,
        )
    except (subprocess.SubprocessError, OSError):
        pass


def maybe_notify_warning(
    config: dict[str, Any],
    state: dict[str, Any],
    now_utc: datetime,
    remaining_hours: float | None,
    message: str,
) -> None:
    """Send a throttled warning notification when expiry is critical."""
    notify_before = float(config.get("notifyBeforeHours", 12))
    cooldown = float(config.get("notifyCooldownHours", 6))
    if remaining_hours is not None and remaining_hours > notify_before:
        return
    last_notified = parse_iso_utc(state.get("lastNotifiedAt"))
    if last_notified is not None and (now_utc - last_notified).total_seconds() < cooldown * 3600.0:
        return
    send_notification(config, f"{config.get('appName', 'iOS App')} 续签提醒", message)
    state["lastNotifiedAt"] = format_iso_utc(now_utc)


def bootstrap_state(
    config: dict[str, Any],
    state: dict[str, Any],
    active_profile: tuple[Path, ProfileInfo] | None,
    device_status: DeviceStatus | None,
) -> dict[str, Any]:
    """Initialize state.json on first run from device/fallback app/profile without rebuilding."""
    if state.get("lastInstalledExpiresAt") or state.get("latestBuiltExpiresAt"):
        return state

    bundle_id = str(config["bundleId"])
    udid = str(config["deviceUdid"])
    fallback_build = int(config.get("initialBuildNumber", 1))
    installed_build: int | None = None
    if device_status and device_status.reachable:
        installed_build = query_installed_build(udid, bundle_id)

    fallback_app_str = str(config.get("fallbackAppPath") or "").strip()
    fallback_app = Path(fallback_app_str) if fallback_app_str else None
    built_build: int | None = None
    built_expiry: datetime | None = None
    if fallback_app and fallback_app.is_dir():
        try:
            built_build, embedded_profile = inspect_app_bundle(fallback_app, bundle_id)
            built_expiry = embedded_profile.expiration_date
        except (OSError, ValueError, subprocess.SubprocessError, plistlib.InvalidFileException):
            built_build = None
            built_expiry = None

    effective_build = installed_build or built_build or fallback_build
    effective_expiry = (
        built_expiry
        if (built_expiry is not None and (installed_build is None or installed_build == built_build))
        else (active_profile[1].expiration_date if active_profile else built_expiry)
    )
    if effective_expiry is not None:
        state["lastInstalledBuild"] = effective_build
        state["lastInstalledExpiresAt"] = format_iso_utc(effective_expiry)
        if fallback_app and fallback_app.is_dir() and built_build is not None and built_expiry is not None:
            state["latestBuiltAppPath"] = str(fallback_app)
            state["latestBuiltBuildNumber"] = built_build
            state["latestBuiltExpiresAt"] = format_iso_utc(built_expiry)
        state["pendingInstall"] = False
    return state


def run_build_and_refresh(
    config: dict[str, Any],
    state: dict[str, Any],
    now_utc: datetime,
    installed_build: int | None,
) -> tuple[Path, int, ProfileInfo]:
    """Back up matching profiles, run xcodebuild -allowProvisioningUpdates, verify output."""
    team_id = str(config["teamId"])
    bundle_id = str(config["bundleId"])
    app_id = f"{team_id}.{bundle_id}"
    udid = str(config["deviceUdid"])
    state_dir = Path(config["stateDir"])
    derived_data = state_dir / "DerivedData"
    build_logs = state_dir / "build-logs"
    build_logs.mkdir(parents=True, exist_ok=True)
    ts_tag = now_utc.strftime("%Y%m%d-%H%M%SZ")
    backup_dir = state_dir / "profile-backups" / ts_tag

    next_build = next_build_number(
        installed_build,
        int(state["lastInstalledBuild"]) if state.get("lastInstalledBuild") is not None else None,
        int(config.get("initialBuildNumber", 1)),
    )
    if state.get("latestBuiltBuildNumber") is not None:
        next_build = max(next_build, int(state["latestBuiltBuildNumber"]) + 1)

    matching = select_matching_profiles(list_profile_files(), app_id)
    backed_up = backup_and_remove_profiles([path for path, _ in matching], backup_dir)
    log_path = build_logs / f"build-{next_build}-{ts_tag}.log"

    cmd = [
        XCODEBUILD_PATH,
        "-workspace",
        str(config["workspace"]),
        "-scheme",
        str(config["scheme"]),
        "-configuration",
        str(config.get("configuration", "Release")),
        "-sdk",
        "iphoneos",
        "-destination",
        "generic/platform=iOS",
        "-derivedDataPath",
        str(derived_data),
        "-allowProvisioningUpdates",
        "-jobs",
        str(int(config.get("buildJobs", 4))),
        "ARCHS=arm64",
        "ONLY_ACTIVE_ARCH=NO",
        f"CURRENT_PROJECT_VERSION={next_build}",
    ]
    log_line(f"Refreshing provisioning profile and building Build {next_build} -> {log_path}")
    try:
        with log_path.open("w", encoding="utf-8") as log_file:
            proc = subprocess.run(
                cmd,
                cwd=str(config["projectDir"]),
                env=build_subprocess_env(config),
                stdout=log_file,
                stderr=subprocess.STDOUT,
                timeout=900,
            )
        if proc.returncode != 0:
            raise RuntimeError(f"xcodebuild exited with code {proc.returncode}; see {log_path}")

        app_path = (
            derived_data
            / "Build/Products"
            / f"{config.get('configuration', 'Release')}-iphoneos"
            / f"{config['scheme']}.app"
        )
        verify_proc = subprocess.run(
            ["codesign", "--verify", "--deep", "--strict", str(app_path)],
            capture_output=True,
            text=True,
            timeout=60,
        )
        if verify_proc.returncode != 0:
            raise RuntimeError(f"codesign verify failed: {verify_proc.stderr.strip()}")

        built_build, profile = inspect_app_bundle(app_path, bundle_id)
        if built_build != next_build:
            raise RuntimeError(f"Expected CFBundleVersion={next_build}, got {built_build}")
        expected_api = str(config.get("apiBaseUrl") or "").strip()
        if expected_api:
            actual_api = read_app_api_base_url(app_path)
            if actual_api != expected_api:
                raise RuntimeError(
                    f"EXConstants apiBaseUrl mismatch: expected {expected_api!r}, got {actual_api!r}"
                )
        if profile.app_id != app_id:
            raise RuntimeError(f"Embedded profile app-id mismatch: {profile.app_id}")
        if udid and udid not in profile.provisioned_devices:
            raise RuntimeError(f"Device {udid} missing from refreshed profile ProvisionedDevices")
        renew_before = float(config.get("renewBeforeHours", 48))
        if profile.expiration_date <= now_utc + timedelta(hours=renew_before):
            raise RuntimeError(
                f"Refreshed profile expiry {format_iso_utc(profile.expiration_date)} is not sufficiently renewed"
            )
        return app_path, built_build, profile
    except Exception:
        restore_profiles(backed_up)
        raise


def install_app_to_device(
    config: dict[str, Any],
    app_path: Path,
    expected_build: int,
) -> tuple[bool, str]:
    """Install .app onto target iPhone and verify CFBundleVersion via devicectl."""
    udid = str(config["deviceUdid"])
    bundle_id = str(config["bundleId"])
    timeout = int(config.get("installTimeoutSeconds", 75))
    rc, _, err = run_devicectl_json(
        ["device", "install", "app", "--device", udid, str(app_path), "--timeout", str(timeout)],
        timeout=timeout + 20,
    )
    if rc != 0:
        return False, err or f"devicectl install exited {rc}"
    installed = query_installed_build(udid, bundle_id)
    if installed != expected_build:
        return False, f"Installed bundleVersion={installed}, expected {expected_build}"
    return True, ""


def print_status(config: dict[str, Any], state_path: Path, as_json: bool) -> int:
    """Print or emit JSON summary of profile expiry, device status, and LaunchAgent."""
    now_utc = datetime.now(UTC)
    app_id = f"{config['teamId']}.{config['bundleId']}"
    matches = select_matching_profiles(list_profile_files(), app_id)
    active = pick_best_profile(matches, str(config["deviceUdid"]), now_utc)
    state = load_state(state_path)
    device = query_device_status(str(config["deviceUdid"]))
    installed_build = query_installed_build(str(config["deviceUdid"]), str(config["bundleId"])) if device.reachable else None
    decision = decide_action(
        now_utc=now_utc,
        active_profile_expiry=active[1].expiration_date if active else None,
        state=state,
        renew_before_hours=float(config.get("renewBeforeHours", 48)),
    )
    agent_plist = Path.home() / "Library/LaunchAgents" / f"{config['label']}.plist"
    launchctl_check = subprocess.run(["launchctl", "list"], capture_output=True, text=True)
    agent_loaded = any(
        line.split("\t")[-1].strip() == config["label"]
        for line in launchctl_check.stdout.splitlines()
        if line.strip()
    )

    payload = {
        "appName": config.get("appName"),
        "bundleId": config.get("bundleId"),
        "deviceUdid": config.get("deviceUdid"),
        "deviceName": device.name or config.get("deviceName"),
        "deviceReachable": device.reachable,
        "devicePaired": device.paired,
        "transportType": device.transport_type or None,
        "tunnelState": device.tunnel_state or None,
        "installedBuild": installed_build or state.get("lastInstalledBuild"),
        "activeProfilePath": str(active[0]) if active else None,
        "activeProfileExpiresUtc": format_iso_utc(active[1].expiration_date) if active else None,
        "activeProfileExpiresCst": format_cst(active[1].expiration_date) if active else None,
        "effectiveExpiryUtc": format_iso_utc(decision.effective_expiry),
        "effectiveExpiryCst": format_cst(decision.effective_expiry),
        "remainingHours": round(decision.remaining_hours, 2) if decision.remaining_hours is not None else None,
        "shouldRenew": decision.should_renew,
        "shouldInstall": decision.should_install,
        "pendingInstall": bool(state.get("pendingInstall")),
        "latestBuiltBuildNumber": state.get("latestBuiltBuildNumber"),
        "latestBuiltAppPath": state.get("latestBuiltAppPath"),
        "agentPlistExists": agent_plist.is_file(),
        "agentLoaded": agent_loaded,
        "lastError": state.get("lastError"),
    }
    if as_json:
        print(json.dumps(payload, ensure_ascii=False, indent=2))
        return 0

    rem = f"{payload['remainingHours']} 小时" if payload["remainingHours"] is not None else "未知"
    print(f"应用: {payload['appName']} ({payload['bundleId']})")
    print(f"设备: {payload['deviceName']} ({payload['deviceUdid']}) | 在线={payload['deviceReachable']} ({payload['transportType'] or 'offline'}/{payload['tunnelState'] or 'unknown'})")
    print(f"当前已装版本: Build {payload['installedBuild'] or '未知'}")
    print(f"有效到期时间: {payload['effectiveExpiryCst']} (剩余 {rem})")
    print(f"待安装队列: {'是 (Build ' + str(payload['latestBuiltBuildNumber']) + ')' if payload['pendingInstall'] else '否'}")
    print(f"定时任务: {'已加载' if agent_loaded else '未加载'} ({agent_plist})")
    if payload["lastError"]:
        print(f"最近错误: {payload['lastError']}")
    return 0


def cmd_check(config: dict[str, Any], state_path: Path, force: bool, no_install: bool) -> int:
    """Execute locked check -> optional renew -> optional install flow."""
    state_dir = Path(config["stateDir"])
    state_dir.mkdir(parents=True, exist_ok=True)
    lock_path = state_dir / "run.lock"
    with lock_path.open("w", encoding="utf-8") as lock_file:
        try:
            fcntl.flock(lock_file.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            log_line("Another auto-resign process holds run.lock; skipping.")
            return 0

        now_utc = datetime.now(UTC)
        app_id = f"{config['teamId']}.{config['bundleId']}"
        matches = select_matching_profiles(list_profile_files(), app_id)
        active = pick_best_profile(matches, str(config["deviceUdid"]), now_utc)
        device = query_device_status(str(config["deviceUdid"]))

        state = load_state(state_path)
        if not state:
            state = bootstrap_state(config, state, active, device)
            if state:
                save_state(state_path, state)

        decision = decide_action(
            now_utc=now_utc,
            active_profile_expiry=active[1].expiration_date if active else None,
            state=state,
            renew_before_hours=float(config.get("renewBeforeHours", 48)),
            force=force,
        )
        rem_text = f"{decision.remaining_hours:.1f}h" if decision.remaining_hours is not None else "unknown"
        log_line(
            f"Check: reason={decision.reason} remaining={rem_text} "
            f"should_renew={decision.should_renew} should_install={decision.should_install} "
            f"device_reachable={device.reachable}"
        )

        if not decision.should_renew and not decision.should_install:
            return 0

        if decision.should_renew:
            installed_build = (
                query_installed_build(str(config["deviceUdid"]), str(config["bundleId"]))
                if device.reachable
                else None
            )
            try:
                app_path, built_build, profile = run_build_and_refresh(config, state, now_utc, installed_build)
            except Exception as exc:
                state["lastError"] = str(exc)
                state["lastCheckedAt"] = format_iso_utc(now_utc)
                maybe_notify_warning(
                    config,
                    state,
                    now_utc,
                    decision.remaining_hours,
                    f"自动续签失败（剩余 {rem_text}）：{exc}",
                )
                save_state(state_path, state)
                log_line(f"Renewal FAILED: {exc}")
                return 1

            state["latestBuiltAppPath"] = str(app_path)
            state["latestBuiltBuildNumber"] = built_build
            state["latestBuiltExpiresAt"] = format_iso_utc(profile.expiration_date)
            state["pendingInstall"] = True
            state["lastError"] = None
            state["lastRenewedAt"] = format_iso_utc(now_utc)
            save_state(state_path, state)
            log_line(
                f"Build {built_build} signed cleanly; new profile expires {format_cst(profile.expiration_date)}"
            )

        if no_install:
            return 0

        app_str = str(state.get("latestBuiltAppPath") or config.get("fallbackAppPath") or "").strip()
        target_app = Path(app_str) if app_str else None
        if not target_app or not target_app.is_dir():
            log_line("No built .app bundle available for install.")
            return 1

        try:
            built_build, built_profile = inspect_app_bundle(target_app, str(config["bundleId"]))
        except Exception as exc:
            log_line(f"Cannot inspect app for install ({target_app}): {exc}")
            return 1

        if not device.reachable:
            device = query_device_status(str(config["deviceUdid"]))

        if not device.reachable:
            state["lastInstallAttemptError"] = f"device offline ({device.transport_type or 'none'}/{device.tunnel_state or 'none'})"
            maybe_notify_warning(
                config,
                state,
                now_utc,
                decision.remaining_hours,
                f"签名已准备就绪（Build {built_build}），请将 {config.get('deviceName', 'iPhone')} 接入同一 Wi-Fi 或 USB 以完成自动覆盖安装。",
            )
            save_state(state_path, state)
            log_line("Target iPhone offline; pendingInstall preserved for next automatic check.")
            return 0

        ok, install_err = install_app_to_device(config, target_app, built_build)
        if not ok:
            state["lastInstallAttemptError"] = install_err
            maybe_notify_warning(
                config,
                state,
                now_utc,
                decision.remaining_hours,
                f"Build {built_build} 安装未完成：{install_err}",
            )
            save_state(state_path, state)
            log_line(f"Install deferred due to device error: {install_err}")
            return 0

        state["pendingInstall"] = False
        state["lastInstalledBuild"] = built_build
        state["lastInstalledExpiresAt"] = format_iso_utc(built_profile.expiration_date)
        state["lastInstalledAt"] = format_iso_utc(datetime.now(UTC))
        state["lastInstallAttemptError"] = None
        save_state(state_path, state)
        msg = f"已自动续签并覆盖安装 Build {built_build}，有效期至 {format_cst(built_profile.expiration_date)}"
        send_notification(config, f"{config.get('appName', 'iOS App')} 自动续签完成", msg)
        log_line(msg)
        return 0


def cmd_install_only(config: dict[str, Any], state_path: Path) -> int:
    """Install the latest built .app onto the connected iPhone without rebuilding."""
    state = load_state(state_path)
    app_str = str(state.get("latestBuiltAppPath") or config.get("fallbackAppPath") or "").strip()
    if not app_str:
        log_line("No latestBuiltAppPath or fallbackAppPath configured.")
        return 1
    target_app = Path(app_str)
    built_build, built_profile = inspect_app_bundle(target_app, str(config["bundleId"]))
    device = query_device_status(str(config["deviceUdid"]))
    if not device.reachable:
        log_line(f"Target iPhone ({config['deviceUdid']}) is currently offline.")
        return 1
    ok, err = install_app_to_device(config, target_app, built_build)
    if not ok:
        log_line(f"Install failed: {err}")
        return 1
    state["pendingInstall"] = False
    state["lastInstalledBuild"] = built_build
    state["lastInstalledExpiresAt"] = format_iso_utc(built_profile.expiration_date)
    state["lastInstalledAt"] = format_iso_utc(datetime.now(UTC))
    state["lastInstallAttemptError"] = None
    save_state(state_path, state)
    log_line(f"Installed Build {built_build} cleanly (expires {format_cst(built_profile.expiration_date)}).")
    return 0


def cmd_install_agent(config: dict[str, Any], script_path: Path, config_path: Path) -> int:
    """Write the LaunchAgent plist, lint it, and bootstrap it into the user's Aqua domain."""
    label = str(config["label"])
    agents_dir = Path.home() / "Library/LaunchAgents"
    agents_dir.mkdir(parents=True, exist_ok=True)
    plist_path = agents_dir / f"{label}.plist"
    plist_bytes = render_launchd_plist(config, script_path, config_path)
    plist_path.write_bytes(plist_bytes)

    lint = subprocess.run(["plutil", "-lint", str(plist_path)], capture_output=True, text=True)
    if lint.returncode != 0:
        raise RuntimeError(f"plutil -lint failed: {lint.stderr or lint.stdout}")

    domain = f"gui/{os.getuid()}"
    subprocess.run(["launchctl", "bootout", f"{domain}/{label}"], capture_output=True, text=True)
    boot = subprocess.run(["launchctl", "bootstrap", domain, str(plist_path)], capture_output=True, text=True)
    if boot.returncode != 0:
        raise RuntimeError(f"launchctl bootstrap failed: {boot.stderr or boot.stdout}")
    log_line(f"LaunchAgent installed and loaded: {plist_path} ({domain}/{label})")
    return 0


def cmd_uninstall_agent(config: dict[str, Any]) -> int:
    """Unload and remove the LaunchAgent plist."""
    label = str(config["label"])
    plist_path = Path.home() / "Library/LaunchAgents" / f"{label}.plist"
    domain = f"gui/{os.getuid()}"
    subprocess.run(["launchctl", "bootout", f"{domain}/{label}"], capture_output=True, text=True)
    plist_path.unlink(missing_ok=True)
    log_line(f"LaunchAgent unloaded and removed: {plist_path}")
    return 0


def build_parser() -> argparse.ArgumentParser:
    """Create the CLI argument parser."""
    default_config = Path(__file__).resolve().with_name("config.json")
    parser = argparse.ArgumentParser(description="macOS iOS development auto-resign manager")
    parser.add_argument("--config", type=Path, default=default_config, help="Path to config.json")
    sub = parser.add_subparsers(dest="command", required=True)

    p_status = sub.add_parser("status", help="Show current signing and device status")
    p_status.add_argument("--json", action="store_true", help="Print status as JSON")

    p_check = sub.add_parser("check", help="Check expiry and renew/install when needed")
    p_check.add_argument("--force", action="store_true", help="Force renewal even if above threshold")
    p_check.add_argument("--no-install", action="store_true", help="Build/resign only, skip device install")

    sub.add_parser("renew", help="Force immediate renewal and install")
    sub.add_parser("install-only", help="Install the latest built .app without rebuilding")
    sub.add_parser("install-agent", help="Install and load macOS LaunchAgent")
    sub.add_parser("uninstall-agent", help="Unload and remove macOS LaunchAgent")
    return parser


def main(argv: list[str] | None = None) -> int:
    """CLI entrypoint."""
    parser = build_parser()
    args = parser.parse_args(argv)
    config_path = args.config.expanduser().resolve()
    config = load_config(config_path)
    state_path = Path(config["stateDir"]) / "state.json"

    if args.command == "status":
        return print_status(config, state_path, as_json=args.json)
    if args.command == "check":
        return cmd_check(config, state_path, force=args.force, no_install=args.no_install)
    if args.command == "renew":
        return cmd_check(config, state_path, force=True, no_install=False)
    if args.command == "install-only":
        return cmd_install_only(config, state_path)
    if args.command == "install-agent":
        return cmd_install_agent(config, Path(__file__), config_path)
    if args.command == "uninstall-agent":
        return cmd_uninstall_agent(config)
    return 1


if __name__ == "__main__":
    sys.exit(main())
