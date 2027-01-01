#!/usr/bin/env python3
"""Isolated music scenarios on an emulator; restore preferences and playback on exit."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shlex
import shutil
import signal
import struct
import subprocess
import tempfile
import time
import xml.etree.ElementTree as ET
import zipfile

PKG = "com.ruben.launcherruby"
HOME_COMPONENT = f"{PKG}/.ui.activities.HomeActivity"
VALIDATION_INTERVAL_SECONDS = 10
BASE = {
    "dashboard_tipo": "classic", "classic_minimal": True, "graphics_quality": "minimal",
    "show_music_widget": True, "card_map_enabled": False,
    "vinyl_effect": False, "animated_bg_mode": 0, "global_dynamic_background": False,
    "music_background_style": "gradient", "music_canvas_background": False,
    "music_canvas_intensity": "medium", "music_progress_style": "line",
    "motion_mode": "custom", "motion_custom_touch": False,
    "motion_custom_transitions": False, "motion_custom_ambient": False,
    "motion_custom_canvas": False, "motion_custom_map": False,
    "reduce_motion_while_driving": False,
}
ANIMATED_PANEL = {"animated_bg_mode": 2, "motion_custom_ambient": True}
SCENARIOS = {
    "paused": {}, "off": {},
    "vinyl": {"vinyl_effect": True, "motion_custom_ambient": True},
    "equalizer": {"motion_custom_ambient": True},
    # Ambient enables the equalizer too: use equalizer as the baseline for vinyl and gradient.
    "gradient": ANIMATED_PANEL,
    "gradient_vinyl": ANIMATED_PANEL | {"vinyl_effect": True},
    "artwork_ambient": ANIMATED_PANEL | {"music_background_style": "artwork"},
    "artwork_vinyl": ANIMATED_PANEL | {"music_background_style": "artwork", "vinyl_effect": True},
    "palette": {"animated_bg_mode": 2, "music_background_style": "palette"},
    "artwork": {"animated_bg_mode": 2, "music_background_style": "artwork"},
    "canvas": ANIMATED_PANEL | {"music_canvas_background": True, "motion_custom_canvas": True},
    "block": {"music_progress_style": "block"},
    "ring": {"music_progress_style": "ring"},
    "combo": ANIMATED_PANEL | {"music_canvas_background": True, "motion_custom_canvas": True, "vinyl_effect": True},
}


def scenario_prefs(original, name, music_package="com.spotify.music"):
    root = ET.fromstring(original)
    if root.tag != "map":
        raise ValueError("Preferences must be an Android map")
    values = BASE | SCENARIOS[name] | {"musica_paquete_preferido": music_package}
    for child in list(root):
        if child.get("name") in values:
            root.remove(child)
    for key, value in values.items():
        if isinstance(value, bool):
            ET.SubElement(root, "boolean", name=key, value=str(value).lower())
        elif isinstance(value, int):
            ET.SubElement(root, "int", name=key, value=str(value))
        else:
            ET.SubElement(root, "string", name=key).text = value
    return ET.tostring(root, encoding="utf-8", xml_declaration=True)


def parse_stat(line):
    end = line.rfind(")")
    start = line.find("(")
    if start < 0 or end <= start:
        raise ValueError("Invalid proc stat")
    fields = line[end + 1:].split()
    return (int(line[:start]), line[start + 1:end],
            int(fields[11]) + int(fields[12]), int(fields[19]))


def cpu_delta(before, after, ticks):
    wall = after[0] - before[0]
    if wall <= 0 or ticks <= 0 or (before[1][0], before[1][3]) != (after[1][0], after[1][3]):
        raise ValueError("Process restarted or invalid CPU interval")
    total = after[1][2] - before[1][2]
    if total < 0:
        raise ValueError("CPU counter moved backwards")
    thread_cpu = {}
    previous_threads = {(tid, started): cpu for tid, _, cpu, started in before[2]}
    for tid, name, cpu, started in after[2]:
        previous = previous_threads.get((tid, started))
        if previous is not None and cpu >= previous:
            thread_cpu[tid] = (name, (cpu - previous) * 100 / ticks / wall)
    main = thread_cpu.get(after[1][0], ("", 0))[1]
    if after[1][0] not in thread_cpu:
        raise ValueError("Main thread counter unavailable")
    before_render = {(tid, started) for tid, name, _, started in before[2] if name == "RenderThread"}
    after_render = {(tid, started) for tid, name, _, started in after[2] if name == "RenderThread"}
    render = None
    if after_render and before_render == after_render and all(tid in thread_cpu for tid, _ in after_render):
        render = sum(thread_cpu[tid][1] for tid, _ in after_render)
    return {"process": total * 100 / ticks / wall, "main": main, "render": render}


def clock_ticks(auxv):
    # AT_CLKTCK=17 in the device process's ELF auxiliary vector (32/64-bit Android).
    for width, format in ((16, "<QQ"), (8, "<II")):
        if auxv and len(auxv) % width == 0:
            for key, value in struct.iter_unpack(format, auxv):
                if key == 17 and 0 < value <= 1_000_000:
                    return value
    raise ValueError("Device clock ticks unavailable")


def media_state(output, package):
    states = []
    selected = False
    for line in output.splitlines():
        match = re.search(r"\bpackage=(\S+)", line)
        if match:
            selected = match[1] == package
        elif selected and "state=PlaybackState" in line:
            state = re.search(r"PlaybackState\s*\{state=(\d+)", line)
            position = re.search(r"\bposition=(-?\d+)", line)
            if state and position:
                states.append((int(state[1]), int(position[1])))
    if len(states) != 1:
        raise ValueError("Expected exactly one playback session for the selected package")
    return states[0]


def frame_summary(output):
    result = {}
    for key, pattern in {
        "frames": r"Total frames rendered:\s*(\d+)",
        "janky_frames": r"Janky frames:\s*(\d+)",
        "p50_ms": r"50th percentile:\s*(\d+)ms",
        "p90_ms": r"90th percentile:\s*(\d+)ms",
        "p95_ms": r"95th percentile:\s*(\d+)ms",
        "p99_ms": r"99th percentile:\s*(\d+)ms",
    }.items():
        matches = re.findall(pattern, output)
        if len(matches) > 1:
            raise ValueError(f"Ambiguous gfxinfo summary for {key}")
        if matches:
            result[key] = int(matches[0])
    if "frames" not in result:
        raise ValueError("No gfxinfo frame summary")
    if result.get("janky_frames", 0) > result["frames"]:
        raise ValueError("Janky frames exceed total frames")
    if result["frames"] == 0:
        # AOSP can print the last histogram bucket for an empty frame window.
        for key in result:
            if key.startswith("p"):
                result[key] = None
    if "janky_frames" in result:
        result["jank_pct"] = 100 * result["janky_frames"] / result["frames"] if result["frames"] else None
    return result


class Adb:
    def __init__(self, executable, serial):
        self.command = [executable, "-s", serial]

    def run(self, *args, data=None):
        result = subprocess.run(self.command + list(args), input=data,
                                capture_output=True, timeout=30)
        if result.returncode:
            # Never echo commands or device output: preference data can contain credentials.
            raise RuntimeError(f"adb {args[0]} failed ({result.returncode})")
        return result.stdout

    def shell(self, *args, data=None):
        return self.run("shell", shlex.join(args), data=data).decode()

    def stop(self):
        self.shell("am", "force-stop", PKG)

    def read_prefs(self, path):
        return self.shell("run-as", PKG, "cat", path).encode()

    def write_prefs(self, path, data):
        script = f"cat > {path}.benchmark-tmp && mv {path}.benchmark-tmp {path}"
        self.shell("run-as", PKG, "sh", "-c", script, data=data)
        if self.read_prefs(path) != data:
            raise RuntimeError("Preference write verification failed")

    def playback(self, package):
        return media_state(self.shell("dumpsys", "media_session"), package)

    def check_home(self):
        output = self.shell("dumpsys", "activity", "activities")
        if not any("mResumedActivity" in line and HOME_COMPONENT in line for line in output.splitlines()):
            raise RuntimeError("HomeActivity is not in the foreground; resolve startup screens first")

    def snapshot(self, pid):
        script = (f"cat /proc/uptime || exit 1; cat /proc/{pid}/stat || exit 1; "
                  f'for t in /proc/{pid}/task/*; do cat "$t/stat" 2>/dev/null || true; done')
        lines = self.shell("sh", "-c", script).splitlines()
        return float(lines[0].split()[0]), parse_stat(lines[1]), [parse_stat(row) for row in lines[2:]]


def measure(adb, args, scenario, original, path):
    adb.stop()
    expected = scenario_prefs(original, scenario, args.music_package)
    adb.write_prefs(path, expected)
    adb.shell("am", "start", "-n", HOME_COMPONENT)
    expected_state = 2 if scenario == "paused" else 3
    adb.shell("input", "keyevent", "127" if expected_state == 2 else "126")
    print(f"{scenario}: warming up {args.warmup}s", flush=True)
    time.sleep(args.warmup)
    adb.check_home()
    if adb.playback(args.music_package)[0] != expected_state:
        raise RuntimeError("Requested playback state was not applied")
    pid_text = adb.shell("pidof", PKG).strip()
    if not pid_text.isdecimal():
        raise RuntimeError("Expected exactly one launcher process")
    pid = int(pid_text)
    adb.shell("dumpsys", "gfxinfo", PKG, "reset")
    graphics_start = time.monotonic()
    samples = []
    before = adb.snapshot(pid)
    start = time.monotonic()
    deadline = start + args.duration
    next_validation = start + VALIDATION_INTERVAL_SECONDS
    validation_seconds = 0.0
    while True:
        remaining = deadline - time.monotonic()
        if samples and remaining <= 0.1:
            break
        time.sleep(min(2, max(0, remaining)))
        after = adb.snapshot(pid)
        samples.append(cpu_delta(before, after, args.clock_ticks) |
                       {"wall_seconds": after[0] - before[0], "uptime_seconds": after[0]})
        before = after
        now = time.monotonic()
        if now >= deadline:
            break
        if next_validation <= now < deadline - 2:
            adb.check_home()
            if adb.playback(args.music_package)[0] != expected_state:
                raise RuntimeError("Playback changed during the CPU window")
            validation_seconds += time.monotonic() - now
            next_validation = now + VALIDATION_INTERVAL_SECONDS
    frames = frame_summary(adb.shell("dumpsys", "gfxinfo", PKG))
    graphics_wall_seconds = time.monotonic() - graphics_start
    adb.check_home()
    if adb.playback(args.music_package)[0] != expected_state:
        raise RuntimeError("Playback changed during the CPU window")
    # Compare only controlled keys: the app may legitimately update unrelated preferences.
    applied = ET.fromstring(adb.read_prefs(path))
    wanted = ET.fromstring(expected)
    for key in BASE.keys() | {"musica_paquete_preferido"}:
        actual = applied.find(f"*[@name='{key}']")
        desired = wanted.find(f"*[@name='{key}']")
        if actual is None or (actual.tag, actual.get("value"), actual.text) != (desired.tag, desired.get("value"), desired.text):
            raise RuntimeError(f"Scenario preference changed: {key}")
    cpu_wall_seconds = sum(row["wall_seconds"] for row in samples)
    mean_cpu = {}
    for key in ("process", "main", "render"):
        mean_cpu[key] = (sum(row[key] * row["wall_seconds"] for row in samples) / cpu_wall_seconds
                         if all(row[key] is not None for row in samples) else None)
    return {"scenario": scenario, "preferences": BASE | SCENARIOS[scenario] | {"musica_paquete_preferido": args.music_package},
            "cpu_unit": "one_core", "samples": samples,
            "mean_cpu": mean_cpu, "cpu_wall_seconds": cpu_wall_seconds,
            "graphics": frames, "graphics_wall_seconds": graphics_wall_seconds,
            "validation_seconds": validation_seconds}


def run(args):
    adb = Adb(args.adb, args.serial)
    if adb.shell("getprop", "ro.kernel.qemu").strip() != "1":
        raise RuntimeError("This preference-changing benchmark is restricted to an emulator")
    args.clock_ticks = clock_ticks(adb.run("shell", shlex.join(["run-as", PKG, "cat", "/proc/self/auxv"])))
    output = Path(args.output)
    output.parent.mkdir(parents=True, exist_ok=True)
    if output.exists():
        raise FileExistsError("Choose a new output path")
    initial_state = adb.playback(args.music_package)[0]
    if initial_state not in (2, 3):
        raise RuntimeError("Select a loaded, paused or playing music session first")
    with tempfile.TemporaryDirectory(prefix="bl-benchmark-apk-") as directory:
        remote = adb.shell("pm", "path", PKG).strip().removeprefix("package:")
        if "\n" in remote or not remote.endswith(".apk"):
            raise RuntimeError("Expected one installed APK")
        apk = Path(directory) / "base.apk"
        adb.run("pull", remote, str(apk))
        with zipfile.ZipFile(apk) as archive:
            if any(b"leakcanary/" in archive.read(name) for name in archive.namelist() if name.endswith(".dex")):
                raise RuntimeError("Use the APK built by assembleBenchmark (without LeakCanary)")
        apk_hash = hashlib.sha256(apk.read_bytes()).hexdigest()
    renderer = next((line.strip() for line in adb.shell("dumpsys", "SurfaceFlinger").splitlines()
                     if line.strip().startswith("GLES:")), "unavailable")
    api = adb.shell("getprop", "ro.build.version.sdk").strip()
    device_config = {
        "fingerprint": adb.shell("getprop", "ro.build.fingerprint").strip(),
        "cpu_online": adb.shell("cat", "/sys/devices/system/cpu/online").strip(),
        "size": adb.shell("wm", "size").strip(),
        "density": adb.shell("wm", "density").strip(),
        "animation_scales": {key: adb.shell("settings", "get", "global", key).strip() for key in (
            "window_animation_scale", "transition_animation_scale", "animator_duration_scale")},
    }
    adb.stop()
    try:
        global_prefs = ET.fromstring(adb.read_prefs("shared_prefs/launcher_prefs.xml"))
        profile = global_prefs.find("*[@name='perfil_activo']")
        if profile is None or profile.text not in ("PAPA", "RUBEN"):
            raise RuntimeError("Select PAPA or RUBEN before running")
        path = f"shared_prefs/launcher_prefs_profile_{profile.text.lower()}.xml"
        original = adb.read_prefs(path)  # Missing or corrupt data aborts; never synthesize an empty profile.
        scenario_prefs(original, "off")
        backup_dir = Path(tempfile.mkdtemp(prefix="bl-music-prefs-"))
        backup = backup_dir / Path(path).name
        backup.write_bytes(original)
        backup.chmod(0o600)
    except BaseException:
        adb.shell("am", "start", "-n", HOME_COMPONENT)
        raise
    report = {"apk_sha256": apk_hash, "renderer": renderer, "api": api, "device_config": device_config,
              "profile": profile.text, "clock_ticks": args.clock_ticks,
              "warmup_seconds": args.warmup, "window_seconds": args.duration,
              "music_package": args.music_package, "runs": [], "restored": False}
    print(f"Preference recovery file: {backup}", flush=True)
    try:
        for repeat in range(args.repeats):
            order = args.scenarios if repeat % 2 == 0 else list(reversed(args.scenarios))
            for scenario in order:
                result = measure(adb, args, scenario, original, path)
                result["repeat"] = repeat + 1
                report["runs"].append(result)
                output.write_text(json.dumps(report, indent=2) + "\n")
                print(f"{scenario}: {result['mean_cpu']}", flush=True)
    except (Exception, KeyboardInterrupt) as error:
        report["error"] = str(error) or "Interrupted"
        raise
    finally:
        try:
            adb.stop()
            adb.write_prefs(path, original)
            adb.shell("input", "keyevent", "126" if initial_state == 3 else "127")
            adb.shell("am", "start", "-n", HOME_COMPONENT)
            # A successful keyevent does not mean the selected player handled it.
            for attempt in range(6):
                if attempt:
                    time.sleep(0.5)
                if adb.playback(args.music_package)[0] == initial_state:
                    break
            else:
                raise RuntimeError("Could not verify restoration of the original playback state")
            report["restored"] = True
            shutil.rmtree(backup_dir)
        except (Exception, KeyboardInterrupt) as error:
            report["restore_error"] = str(error) or "Interrupted during restoration"
            raise
        finally:
            output.write_text(json.dumps(report, indent=2) + "\n")
        print("Preferences and playback restored", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", default="emulator-5554")
    parser.add_argument("--music-package", default="com.spotify.music")
    parser.add_argument("--scenarios", nargs="+", choices=SCENARIOS, default=["equalizer", "vinyl"])
    parser.add_argument("--warmup", type=int, default=30)
    parser.add_argument("--duration", type=int, default=60)
    parser.add_argument("--repeats", type=int, default=3)
    parser.add_argument("--output", required=True)
    args = parser.parse_args()
    if min(args.warmup, args.duration, args.repeats) <= 0:
        parser.error("Durations and repeat count must be positive")
    def interrupted(*_):
        raise KeyboardInterrupt()
    signal.signal(signal.SIGTERM, interrupted)
    run(args)


if __name__ == "__main__":
    main()
