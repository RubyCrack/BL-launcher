import unittest
import contextlib
import io
import tempfile
import struct
from itertools import chain, repeat
from types import SimpleNamespace
import xml.etree.ElementTree as ET
from pathlib import Path
from unittest.mock import Mock, call, patch
import zipfile

import benchmark_music as bench


def stat(tid=42, name="main (test)", cpu=100, started=123):
    fields = ["S"] + ["0"] * 49
    fields[11] = str(cpu - 10)
    fields[12] = "10"
    fields[19] = str(started)
    return f"{tid} ({name}) " + " ".join(fields)


class MusicBenchmarkTest(unittest.TestCase):
    def test_clock_ticks_come_from_the_device_for_32_and_64_bit_processes(self):
        self.assertEqual(100, bench.clock_ticks(struct.pack("<QQQQ", 17, 100, 0, 0)))
        self.assertEqual(250, bench.clock_ticks(struct.pack("<IIII", 17, 250, 0, 0)))
        for data in (b"", b"invalid", struct.pack("<QQ", 17, 0)):
            with self.assertRaises(ValueError):
                bench.clock_ticks(data)

    def test_stat_uses_android_fields_and_handles_spaces_and_parentheses(self):
        self.assertEqual((42, "main (test)", 100, 123), bench.parse_stat(stat()))
        with self.assertRaises(ValueError):
            bench.parse_stat("garbage")

    def test_process_delta_includes_exited_workers_and_zero_samples(self):
        render = bench.parse_stat(stat(tid=43, name="RenderThread", cpu=30))
        worker = bench.parse_stat(stat(tid=44, name="worker", cpu=30))
        before = (10., bench.parse_stat(stat(cpu=100)), [bench.parse_stat(stat(cpu=30)), render, worker])
        after = (12., bench.parse_stat(stat(cpu=200)), [bench.parse_stat(stat(cpu=50)), render])
        self.assertEqual({"process": 50., "main": 10., "render": 0.}, bench.cpu_delta(before, after, 100))
        zero = (14., after[1], after[2])
        self.assertEqual({"process": 0., "main": 0., "render": 0.}, bench.cpu_delta(after, zero, 100))

    def test_restarted_process_missing_main_and_reused_thread_are_not_false_cpu(self):
        before = (10., bench.parse_stat(stat()), [bench.parse_stat(stat())])
        restarted = (12., bench.parse_stat(stat(started=124)), [bench.parse_stat(stat(started=124))])
        with self.assertRaises(ValueError):
            bench.cpu_delta(before, restarted, 100)
        with self.assertRaises(ValueError):
            bench.cpu_delta(before, (12., before[1], []), 100)
        worker = bench.parse_stat(stat(tid=43, name="RenderThread", cpu=1000, started=124))
        after = (12., before[1], [before[2][0], worker])
        self.assertIsNone(bench.cpu_delta(before, after, 100)["render"])
        self.assertIsNone(bench.cpu_delta(before, (12., before[1], before[2]), 100)["render"])
        reused = (14., before[1], [before[2][0], bench.parse_stat(stat(tid=43, name="RenderThread", started=125))])
        self.assertIsNone(bench.cpu_delta(after, reused, 100)["render"])

    def test_scenarios_are_complete_off_is_off_and_unrelated_keys_survive(self):
        original = b'<map><string name="other">keep</string><boolean name="vinyl_effect" value="true"/></map>'
        for name in bench.SCENARIOS:
            root = ET.fromstring(bench.scenario_prefs(original, name))
            self.assertEqual("keep", root.find("*[@name='other']").text)
            self.assertEqual(1, len(root.findall("*[@name='vinyl_effect']")))
            self.assertEqual(len(bench.BASE) + 2, len(root))
            self.assertEqual("com.spotify.music", root.find("*[@name='musica_paquete_preferido']").text)
        root = ET.fromstring(bench.scenario_prefs(original, "off"))
        self.assertEqual("0", root.find("*[@name='animated_bg_mode']").get("value"))
        self.assertEqual("false", root.find("*[@name='motion_custom_ambient']").get("value"))
        self.assertTrue(bench.SCENARIOS["gradient"]["motion_custom_ambient"])
        self.assertEqual(bench.SCENARIOS["equalizer"] | {"vinyl_effect": True}, bench.SCENARIOS["vinyl"])
        gradient = bench.SCENARIOS["gradient"]
        self.assertEqual(gradient | {"vinyl_effect": True}, bench.SCENARIOS["gradient_vinyl"])
        self.assertEqual(gradient | {"music_background_style": "artwork"}, bench.SCENARIOS["artwork_ambient"])
        self.assertEqual(bench.SCENARIOS["artwork_ambient"] | {"vinyl_effect": True}, bench.SCENARIOS["artwork_vinyl"])
        alternate = ET.fromstring(bench.scenario_prefs(original, "off", "another.player"))
        self.assertEqual("another.player", alternate.find("*[@name='musica_paquete_preferido']").text)
        with self.assertRaises(ET.ParseError):
            bench.scenario_prefs(b"invalid", "off")
        with self.assertRaises(ValueError):
            bench.scenario_prefs(b"<root/>", "off")

    def test_scenario_keys_exist_in_the_canonical_preferences(self):
        source = (Path(__file__).resolve().parents[1] / "app/src/main/java/com/ruben/launcherruby/core/prefs/Prefs.kt").read_text()
        for key in bench.BASE:
            self.assertIn(f'"{key}"', source)

    def test_media_validation_is_package_specific_and_rejects_ambiguous_sessions(self):
        output = "package=other\n state=PlaybackState {state=2, position=0}\npackage=com.spotify.music\n state=PlaybackState {state=3, position=100}"
        self.assertEqual((3, 100), bench.media_state(output, "com.spotify.music"))
        with self.assertRaises(ValueError):
            bench.media_state(output, "missing")
        with self.assertRaises(ValueError):
            bench.media_state(output + "\npackage=com.spotify.music\n state=PlaybackState {state=3, position=100}", "com.spotify.music")

    def test_gfxinfo_preserves_zero_frames_and_requires_a_summary(self):
        self.assertEqual({"frames": 0, "janky_frames": 0, "p50_ms": None, "p90_ms": None,
                          "p95_ms": None, "p99_ms": None, "jank_pct": None},
                         bench.frame_summary("Total frames rendered: 0\nJanky frames: 0 (0%)\n"
                                             "50th percentile: 4950ms\n90th percentile: 4950ms\n"
                                             "95th percentile: 4950ms\n99th percentile: 4950ms"))
        summary = bench.frame_summary("Total frames rendered: 20\nJanky frames: 4 (20%)\n90th percentile: 20ms\n99th percentile: 70ms")
        self.assertEqual({"frames": 20, "janky_frames": 4, "p90_ms": 20, "p99_ms": 70, "jank_pct": 20.0}, summary)
        with self.assertRaises(ValueError):
            bench.frame_summary("unavailable")

    def test_graphics_rejects_mixed_windows_and_impossible_jank_counts(self):
        for output in ("Total frames rendered: 2\nJanky frames: 3",
                       "Total frames rendered: 10\nTotal frames rendered: 20\nJanky frames: 1"):
            with self.subTest(output=output), self.assertRaises(ValueError):
                bench.frame_summary(output)

    def test_preference_write_checks_adb_failure_and_readback(self):
        adb = bench.Adb("adb", "emulator-5554")
        with patch.object(adb, "shell", side_effect=RuntimeError("failed")):
            with self.assertRaises(RuntimeError):
                adb.write_prefs("shared_prefs/test.xml", b"<map/>")
        with patch.object(adb, "shell", return_value="different"):
            with self.assertRaises(RuntimeError):
                adb.write_prefs("shared_prefs/test.xml", b"<map/>")

    def test_measure_reports_actual_duration_and_checks_playback_at_lower_cadence(self):
        adb = Mock()
        args = SimpleNamespace(music_package="music", warmup=1, duration=30, clock_ticks=100)
        original = b"<map/>"
        adb.playback.return_value = (3, 0)
        adb.read_prefs.return_value = bench.scenario_prefs(original, "gradient", "music")
        clock = [0.0]

        def sleep(seconds):
            clock[0] += seconds

        def shell(*command):
            if command[0] == "pidof":
                return "42"
            if command == ("dumpsys", "gfxinfo", bench.PKG):
                sleep(0.1)
                return "Total frames rendered: 600\nJanky frames: 30 (5%)\n90th percentile: 14ms\n99th percentile: 22ms"
            return ""

        adb.shell.side_effect = shell
        adb.snapshot.side_effect = lambda _: (clock[0], (42, "main", 100, 1), [(42, "main", 100, 1)])
        with patch.object(bench.time, "monotonic", side_effect=lambda: clock[0]), patch.object(bench.time, "sleep", side_effect=sleep):
            with contextlib.redirect_stdout(io.StringIO()):
                result = bench.measure(adb, args, "gradient", original, "prefs.xml")

        self.assertEqual(4, adb.playback.call_count)
        self.assertEqual(30, result["cpu_wall_seconds"])
        self.assertAlmostEqual(30.1, result["graphics_wall_seconds"])
        self.assertIsNone(result["mean_cpu"]["render"])
        self.assertEqual(5, result["graphics"]["jank_pct"])
        self.assertLess(adb.mock_calls.index(call.shell("dumpsys", "gfxinfo", bench.PKG)),
                        adb.mock_calls.index(call.read_prefs("prefs.xml")))

    def test_measure_skips_sub_100ms_tail_sample_to_avoid_zero_uptime_delta(self):
        adb = Mock()
        args = SimpleNamespace(music_package="music", warmup=1, duration=4, clock_ticks=100)
        original = b"<map/>"
        adb.playback.return_value = (3, 0)
        adb.read_prefs.return_value = bench.scenario_prefs(original, "gradient", "music")
        clock = [0.0]

        def sleep(seconds):
            clock[0] += seconds

        def shell(*command):
            if command[0] == "pidof":
                return "42"
            if command == ("dumpsys", "gfxinfo", bench.PKG):
                return "Total frames rendered: 120\nJanky frames: 0 (0%)\n90th percentile: 10ms\n99th percentile: 16ms"
            return ""

        def snapshot(_):
            # Snapshot overhead leaves 0.002s before deadline on the second iteration (below /proc/uptime 10ms granularity).
            clock[0] += 0.02
            uptime = int(clock[0] * 100) / 100.0
            return uptime, (42, "main", 100, 1), [(42, "main", 100, 1)]

        adb.shell.side_effect = shell
        adb.snapshot.side_effect = snapshot
        with patch.object(bench.time, "monotonic", side_effect=lambda: clock[0]), patch.object(bench.time, "sleep", side_effect=sleep):
            with contextlib.redirect_stdout(io.StringIO()):
                result = bench.measure(adb, args, "gradient", original, "prefs.xml")

        self.assertGreaterEqual(len(result["samples"]), 1)
        self.assertTrue(all(sample["wall_seconds"] > 0 for sample in result["samples"]))

    def test_failed_window_restores_original_profile_and_playback(self):
        original = b'<map><string name="unchanged">keep</string></map>'
        writes = []
        calls = []

        class FakeAdb:
            def __init__(self, *_):
                pass

            def shell(self, *args):
                calls.append(args)
                if args[:2] == ("getprop", "ro.kernel.qemu"):
                    return "1"
                if args[:2] == ("pm", "path"):
                    return "package:/data/app/test/base.apk"
                if args[:2] == ("dumpsys", "SurfaceFlinger"):
                    return "GLES: software test"
                return "28"

            def run(self, *args):
                if args[0] == "shell":
                    return struct.pack("<QQQQ", 17, 100, 0, 0)
                with zipfile.ZipFile(args[2], "w") as apk:
                    apk.writestr("classes.dex", b"test fixture")

            def playback(self, *_):
                return 2, 100

            def stop(self):
                pass

            def read_prefs(self, path):
                return (b'<map><string name="perfil_activo">PAPA</string></map>'
                        if path == "shared_prefs/launcher_prefs.xml" else original)

            def write_prefs(self, path, data):
                writes.append((path, data))

        with tempfile.TemporaryDirectory() as directory:
            args = SimpleNamespace(adb="adb", serial="emulator-5554", output=f"{directory}/result.json",
                                   music_package="music", clock_ticks=100, warmup=30, duration=60,
                                   repeats=3, scenarios=["off", "vinyl"])
            with patch.object(bench, "Adb", FakeAdb), patch.object(bench, "measure", side_effect=RuntimeError("window failed")):
                with contextlib.redirect_stdout(io.StringIO()), self.assertRaises(RuntimeError):
                    bench.run(args)
            self.assertEqual([("shared_prefs/launcher_prefs_profile_papa.xml", original)], writes)
            self.assertIn(("input", "keyevent", "127"), calls)
            self.assertIn('"restored": true', Path(args.output).read_text())

            args.output = f"{directory}/ignored-key.json"
            ignored_pause = Mock(side_effect=chain([(2, 100)], repeat((3, 100))))
            with patch.object(bench, "Adb", FakeAdb), patch.object(FakeAdb, "playback", ignored_pause), \
                    patch.object(bench, "measure", return_value={"mean_cpu": {}}), \
                    patch.object(tempfile, "tempdir", directory), \
                    patch.object(bench.time, "sleep"), contextlib.redirect_stdout(io.StringIO()):
                with self.assertRaisesRegex(RuntimeError, "playback"):
                    bench.run(args)
            self.assertIn('"restored": false', Path(args.output).read_text())
            recovery, = Path(directory).glob("bl-music-prefs-*")
            self.assertEqual(original, (recovery / "launcher_prefs_profile_papa.xml").read_bytes())


if __name__ == "__main__":
    unittest.main()
