import contextlib
import importlib.util
import io
import pathlib
import subprocess
import sys
import tempfile
import unittest


MODULE = pathlib.Path(__file__).with_name("analyze-fuel-telemetry.py")
SPEC = importlib.util.spec_from_file_location("fuel_telemetry", MODULE)
fuel_telemetry = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(fuel_telemetry)


class EventTimestampTest(unittest.TestCase):
    def test_event_names_in_free_text_do_not_create_samples_or_reset_the_session(self):
        _, samples, _, _, loss = self.events(
            "+0ms SESSION_START",
            "+1ms FUEL_CONTRACT fuelUnit=L/100km",
            "12:00:00.001 +2ms MEDIA title=Test SESSION_START",
            "12:00:00.002 +3ms MEDIA title=Test PSA_TRIP_SAMPLE sampleElapsedMs=450 instFuelSample=50",
            "12:00:00.003 +4ms MEDIA title=Test LOGGER_BACKPRESSURE dropped=5",
            "12:00:00.004 +5ms PSA_TRIP_SAMPLE sampleElapsedMs=500 instFuelSample=7",
        )
        self.assertEqual([500], [time for time, _ in samples])
        self.assertEqual("L/100km", samples[0][1]["fuelUnit"])
        self.assertEqual({}, loss)

    def events(self, *lines):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory, "can.txt")
            path.write_text("\n".join(lines), encoding="utf-8")
            return fuel_telemetry.read_events(path)

    def test_legacy_and_queue_delay_headers_keep_monotonic_time(self):
        old, *_ = self.events("12:00:00.000 +123ms CALLBACK_DASHBOARD speed=0")
        new, *_ = self.events("12:00:00.000 +123ms queueDelayMs=456 CALLBACK_DASHBOARD speed=0")
        self.assertEqual(123, old[0][0])
        self.assertEqual(123, new[0][0])

    def test_relative_clock_uses_each_recording_start_and_never_adds_queue_delay(self):
        _, samples, gps, *_ = self.events(
            "+0ms SESSION_START",
            "+1ms diagnosticSessionId=abc startedAtElapsedMs=20000",
            "+100ms queueDelayMs=900 PSA_TRIP_SAMPLE instFuelSample=6",
            "+101ms GPS_SAMPLE sampleElapsedMs=20101 speedKmh=40",
            "+0ms SESSION_START",
            "+200ms PSA_TRIP_SAMPLE instFuelSample=5",
        )
        self.assertEqual([200, 20100], [t for t, _ in samples])
        self.assertEqual(20101, gps[0][0])

    def test_wall_clock_and_sample_clock_remain_supported(self):
        trips, samples, *_ = self.events(
            "01:02:03.004 CALLBACK_DASHBOARD speed=0",
            "12:00:00.000 +123ms queueDelayMs=456 PSA_TRIP_SAMPLE sampleElapsedMs=777",
        )
        self.assertEqual(3_723_004, trips[0][0])
        self.assertEqual(777, samples[0][0])

    def test_gap_summary_counts_only_intervals_within_each_session(self):
        lines = []
        for start_ms, gap_ms, low_speed in [(1000, 4100, 20), (30_000, 5200, 30)]:
            lines.append("+0ms SESSION_START")
            for offset, speed, fuel in [(0, 40, "5.0"), (2000, low_speed, "--"),
                                        (4000, 45, "5.5"), (4000 + gap_ms, 50, "6.0")]:
                fields = f"sampleElapsedMs={start_ms + offset} speedKmh={speed}"
                lines.append(f"+{offset}ms PSA_TRIP_SAMPLE {fields} instFuelSample={fuel}")
                lines.append(f"+{offset}ms GPS_SAMPLE {fields}")
        trips, samples, gps, *_ = self.events(*lines)
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            fuel_telemetry.summarize(trips, samples, gps, 1000)
        self.assertIn("Fuel sample gaps >3000 ms: 2; max: 5200 ms", output.getvalue())
        self.assertIn("GPS gaps >3000 ms: 2; max: 5200 ms", output.getvalue())
        self.assertIn("Pairs with GPS >30 km/h: 6", output.getvalue())
        self.assertIn("Nonnegative instFuelSample: 6; range 5.0..6.0", output.getvalue())

    def test_compact_samples_inherit_contract_without_inventing_gear_or_average(self):
        trips, samples, *_ = self.events(
            "12:00:00.000 +1ms queueDelayMs=0 FUEL_CONTRACT fuelUnit=L/100km fuelValidation=unvalidated",
            "12:00:00.001 +2ms queueDelayMs=0 PSA_TRIP trip1Km=9999 rangeKm=620 ambientC=17.0",
            "12:00:00.002 +3ms queueDelayMs=0 PSA_TRIP_SAMPLE sampleElapsedMs=1003 instFuelSample=4.8",
            "12:00:01.000 +1001ms queueDelayMs=0 FUEL_CONTRACT fuelUnit=unknown fuelValidation=unvalidated",
            "12:00:01.001 +1002ms queueDelayMs=0 PSA_TRIP_SAMPLE sampleElapsedMs=2002 instFuelSample=-0.1",
        )
        self.assertNotIn("instFuelSample", trips[0][1])
        self.assertNotIn("avgFuelSample", samples[0][1])
        self.assertNotIn("gear", samples[0][1])
        self.assertEqual("L/100km", samples[0][1]["fuelUnit"])
        self.assertEqual("unknown", samples[1][1]["fuelUnit"])
        self.assertEqual("-0.1", samples[1][1]["instFuelSample"])

    def test_legacy_samples_keep_per_line_contract(self):
        _, samples, *_ = self.events(
            "12:00:00.000 +1ms queueDelayMs=0 PSA_TRIP_SAMPLE sampleElapsedMs=1001 avgFuelSample=0.0 instFuelSample=4.8 fuelUnit=L/100km",
        )
        self.assertEqual("0.0", samples[0][1]["avgFuelSample"])
        self.assertEqual("L/100km", samples[0][1]["fuelUnit"])

    def test_oem_average_report_keeps_zeros_separate_from_positive_and_invalid_values(self):
        trips, samples, gps, *_ = self.events(
            "+1000ms PSA_TRIP_SAMPLE avgFuelSample=0.0",
            "+2000ms PSA_TRIP_SAMPLE avgFuelSample=5.8",
            "+3000ms PSA_TRIP_SAMPLE avgFuelSample=6.2",
            "+4000ms PSA_TRIP_SAMPLE avgFuelSample=-0.1",
            "+5000ms PSA_TRIP_SAMPLE avgFuelSample=NaN",
            "+6000ms PSA_TRIP_SAMPLE instFuelSample=4.8",
        )
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            fuel_telemetry.summarize(trips, samples, gps, 1000)
        self.assertIn("OEM average fuel (unvalidated): samples=5 zero=1 invalid=2", output.getvalue())
        self.assertIn("Positive OEM average fuel: 2; range 5.8..6.2", output.getvalue())

    def test_oem_average_falls_back_to_trip_state_per_session(self):
        trips, samples, gps, *_ = self.events(
            "+0ms SESSION_START",
            "+1000ms PSA_TRIP avgFuel=12.0 instFuel=4.8",
            "+2000ms PSA_TRIP_SAMPLE avgFuelSample=5.8 instFuelSample=5.2",
            "+0ms SESSION_START",
            "+1000ms PSA_TRIP avgFuel=7.1",
            "+2000ms PSA_TRIP_SAMPLE instFuelSample=6.4",
        )
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            fuel_telemetry.summarize(trips, samples, gps, 1000)
        self.assertIn("OEM average fuel (unvalidated): samples=2 zero=0 invalid=0", output.getvalue())
        self.assertIn("Positive OEM average fuel: 2; range 5.8..7.1", output.getvalue())
        self.assertIn("Fuel observations used for pairing: 2 PSA_TRIP_SAMPLE, 0 trip state fallback", output.getvalue())

    def test_queue_footer_confirms_drops_without_double_counting_backpressure(self):
        *_, dropped = self.events(
            "12:00:00.001 +1ms SESSION_START",
            "12:00:01.000 +1000ms LOGGER_BACKPRESSURE dropped=1",
            "12:00:02.000 +2000ms LOGGER_QUEUE admitted=42 dropped=4 highWater=256 limit=256",
            "12:01:00.001 +1ms SESSION_START",
            "12:01:01.000 +1000ms LOGGER_BACKPRESSURE dropped=2",
            "12:01:01.050 +1050ms LOGGER_BACKPRESSURE dropped=3",
            "12:01:02.000 +2000ms LOGGER_QUEUE admitted=45 dropped=5 highWater=256 limit=256",
            "12:02:00.001 +1ms SESSION_START",
            "12:02:02.000 +2000ms LOGGER_QUEUE admitted=-1 dropped=-1 highWater=-1 limit=256",
        )
        self.assertEqual({1: 4, 2: 5}, dropped)


class EstimatedConsumptionTest(unittest.TestCase):
    def test_one_fix_cannot_supply_both_ends_of_a_moving_interval(self):
        first = self.pair(1000, 6)
        self.assertEqual([], fuel_telemetry.estimated_consumption([first, (2000, first[1], first[2])]))

    def test_verified_endpoints_do_not_bridge_a_stop_or_a_hole_in_gps_coverage(self):
        rows = [(at, {"instFuelSample": "6", "fuelUnit": "L/100km"}) for at in (1000, 5000)]
        for middle, expected in [([], False), ([0], False), ([60, 0], False), ([60], True)]:
            with self.subTest(middle=middle):
                fixes = [(1000, 60)] + [(3000, speed) for speed in middle] + [(5000, 60)]
                gps = [(at, speed, {"fixAgeMs": "0", "accuracyM": "2", "provider": "gps",
                                   "fixElapsedMs": str(at)}) for at, speed in fixes]
                output = io.StringIO()
                with contextlib.redirect_stdout(output):
                    fuel_telemetry.summarize([], rows, gps, 1000)
                self.assertEqual(expected, "Estimated average fuel: 6.00" in output.getvalue())

    def test_implausible_speed_or_inconsistent_fix_clock_cannot_verify_a_pair(self):
        for speed, fix in [(301, 1000), (50, 1001), (50, 900)]:
            with self.subTest(speed=speed, fix=fix):
                gps = [(1000, speed, {"sampleElapsedMs": "1000", "fixAgeMs": "0",
                                      "accuracyM": "1", "provider": "gps", "fixElapsedMs": str(fix)})]
                output = io.StringIO()
                with contextlib.redirect_stdout(output):
                    fuel_telemetry.summarize([], [(1000, {})], gps, 1000)
                self.assertIn("quality/timing-verified GPS: 0", output.getvalue())

    def test_unavailable_explains_units_and_gps_separately_and_excludes_sentinel(self):
        for unit, reason in [("unknown", "no confirmed L/100km unit"), ("L/100km", "no verified GPS pairs")]:
            rows = [(at, {"instFuelSample": value, "avgFuelSample": value, "fuelUnit": unit})
                    for at, value in enumerate(("6", "6553.5"))]
            output = io.StringIO()
            with contextlib.redirect_stdout(output):
                fuel_telemetry.summarize([], rows, [], 1000)
            self.assertIn(reason, output.getvalue())
            self.assertIn("Positive OEM average fuel: 1; range 6..6", output.getvalue())
            self.assertIn("Nonnegative instFuelSample: 1; range 6.0..6.0", output.getvalue())

    def pair(self, at, consumption, speed=60, unit="L/100km", session=0, source="PSA_TRIP_SAMPLE"):
        fields = {"instFuelSample": str(consumption), "fuelUnit": unit,
                  "_session": session, "_source": source}
        fix = (at, speed, {"_session": session})
        return at, fields, fix

    def test_integrates_fuel_rate_not_arithmetic_mean(self):
        result = fuel_telemetry.estimated_consumption([
            self.pair(0, 4, 30), self.pair(1000, 10, 90), self.pair(2000, 10, 90)])
        _, distance, liters, average = result[0]
        self.assertAlmostEqual(150 / 3600, distance)
        self.assertAlmostEqual((5.1 + 9) / 3600, liters)
        self.assertAlmostEqual(9.4, average)

    def test_constant_consumption_keeps_its_value(self):
        result = fuel_telemetry.estimated_consumption([self.pair(0, 5), self.pair(5000, 5)])
        self.assertAlmostEqual(5, result[0][3])

    def test_gap_stationary_and_nonpositive_intervals_are_unavailable(self):
        for first, second in [(self.pair(0, 5), self.pair(5001, 5)),
                              (self.pair(0, 5, 0), self.pair(1000, 5, 0)),
                              (self.pair(0, 5), self.pair(0, 5)),
                              (self.pair(1000, 5), self.pair(0, 5))]:
            with self.subTest(second=second):
                self.assertEqual([], fuel_telemetry.estimated_consumption([first, second]))

    def test_invalid_observation_breaks_interval_without_bridging(self):
        invalid = [self.pair(1000, -0.1), self.pair(1000, "nan"),
                   self.pair(1000, "inf"), self.pair(1000, 6553.5),
                   self.pair(1000, "garbage"), self.pair(1000, 5, unit="unknown"),
                   self.pair(1000, 5, speed=-1),
                   (1000, self.pair(1000, 5)[1], None)]
        for sample in invalid:
            with self.subTest(sample=sample):
                self.assertEqual([], fuel_telemetry.estimated_consumption([
                    self.pair(0, 5), sample, self.pair(2000, 5)]))

    def test_never_crosses_source_or_session(self):
        for changed in [self.pair(1000, 5, session=1), self.pair(1000, 5, source="CALLBACK_DASHBOARD")]:
            self.assertEqual([], fuel_telemetry.estimated_consumption([self.pair(0, 5), changed]))

    def test_summary_requires_verified_gps_and_reports_partial_estimate(self):
        rows = [(0, {"instFuelSample": "5", "fuelUnit": "L/100km"}),
                (1000, {"instFuelSample": "5", "fuelUnit": "L/100km"})]
        for quality, available in [({}, False),
                                   ({"fixAgeMs": "2001", "accuracyM": "5", "provider": "gps"}, False),
                                   ({"fixAgeMs": "1", "accuracyM": "31", "provider": "gps"}, False),
                                   ({"fixAgeMs": "1", "accuracyM": "5", "provider": "network"}, False),
                                   ({"fixAgeMs": "1", "accuracyM": "5", "provider": "gps"}, True)]:
            gps = [(at, 60, {**quality, "fixElapsedMs": str(at)}) for at in [0, 1000]]
            output = io.StringIO()
            with contextlib.redirect_stdout(output):
                fuel_telemetry.summarize([], rows, gps, 100)
            self.assertIn("estimated/partial, excludes idle" if available else "Estimated average fuel: unavailable", output.getvalue())

    def test_can_loss_does_not_hide_a_separate_clean_sessions_estimate(self):
        for clean_tag, clean_field in [("PSA_TRIP_SAMPLE", "instFuelSample"), ("PSA_TRIP", "instFuel")]:
            with self.subTest(clean_tag=clean_tag):
                lines = []
                for session, value in [(1, 5), (2, 8)]:
                    tag, field = ("PSA_TRIP_SAMPLE", "instFuelSample") if session == 1 else (clean_tag, clean_field)
                    lines += [
                        f"12:0{session}:00.000 +0ms SESSION_START",
                        f"12:0{session}:00.001 +1ms FUEL_CONTRACT fuelUnit=L/100km",
                    ]
                    for at in (1000, 2000):
                        lines += [
                            f"12:0{session}:00.002 +2ms GPS_SAMPLE speedKmh=60 fixElapsedMs={at} fixAgeMs=1 accuracyM=5 provider=gps",
                            f"12:0{session}:00.003 +3ms {tag} sampleElapsedMs={at} {field}={value}",
                        ]
                    if session == 1:
                        lines.append("12:01:00.004 +4ms LOGGER_BACKPRESSURE dropped=1")
                trips, samples, gps, summaries, loss = EventTimestampTest().events(*lines)
                output = io.StringIO()
                with contextlib.redirect_stdout(output):
                    fuel_telemetry.summarize(trips, samples, gps, 100, summaries, loss)
                self.assertIn("Estimated average fuel: 8.00 L/100km", output.getvalue())
                self.assertNotIn("Estimated average fuel: 5.00 L/100km", output.getvalue())

    def test_exploratory_pairing_does_not_borrow_gps_from_another_session(self):
        trips, samples, gps, summaries, loss = EventTimestampTest().events(
            "12:00:00.000 +0ms SESSION_START",
            "12:00:00.001 +1000ms GPS_SAMPLE speedKmh=60 fixElapsedMs=1000 fixAgeMs=1 accuracyM=5 provider=gps",
            "12:00:00.002 +1000ms PSA_TRIP_SAMPLE sampleElapsedMs=1000 instFuelSample=5",
            "12:01:00.000 +0ms SESSION_START",
            "12:01:00.001 +1000ms PSA_TRIP sampleElapsedMs=1000 instFuel=8",
        )
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            fuel_telemetry.summarize(trips, samples, gps, 100, summaries, loss)
        self.assertIn("Pairs within 100 ms: 1", output.getvalue())
        self.assertIn("Pairs with GPS >30 km/h: 1", output.getvalue())

    def test_session_marker_resets_contract_and_prevents_cross_session_pairing(self):
        rows = EventTimestampTest().events(
            "12:00:00.000 +0ms SESSION_START",
            "12:00:00.001 +1ms FUEL_CONTRACT fuelUnit=L/100km",
            "12:00:00.002 +2ms GPS_SAMPLE speedKmh=60 fixElapsedMs=1000 fixAgeMs=1 accuracyM=5 provider=gps",
            "12:00:00.003 +3ms SESSION_START",
            "12:00:00.004 +4ms PSA_TRIP_SAMPLE sampleElapsedMs=1000 instFuelSample=5",
            "12:00:00.005 +5ms PSA_TRIP_SAMPLE sampleElapsedMs=2000 instFuelSample=5")
        self.assertNotIn("fuelUnit", rows[1][0][1])
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            fuel_telemetry.summarize(rows[0], rows[1], rows[2], 2000)
        self.assertIn("Estimated average fuel: unavailable", output.getvalue())



class ObdComparisonTest(unittest.TestCase):
    def test_identity_rejects_malformed_and_spliced_recordings(self):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory, "obd.txt")
            for content in ("diagnosticSessionId= startedAtElapsedMs=1",
                            "diagnosticSessionId=x startedAtElapsedMs=--",
                            "diagnosticSessionId=x diagnosticSessionId=y startedAtElapsedMs=1",
                            "SESSION_START\ndiagnosticSessionId=x startedAtElapsedMs=1\nSESSION_START",
                            "diagnosticSessionId=x startedAtElapsedMs=1\ndiagnosticSessionId=y"):
                with self.subTest(content=content):
                    path.write_text(content, encoding="utf-8")
                    self.assertIsNone(fuel_telemetry.recording_identity(path))

    def test_obd_gap_and_impossible_decoded_pid_values_break_coverage(self):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory, "obd.txt")
            rows = ["OBD_GAP state=start sampleElapsedMs=1500"]
            for pid, unit, maximum in (("010D", "km/h", 255), ("015E", "L/h", 3276.75),
                                      ("0110", "g/s", 655.35), ("0150", "g/s", 2550)):
                for t, value in [(1000, maximum), (2000, maximum), (3000, maximum + 1)]:
                    rows.append(f"OBD_PID pid={pid} sampleElapsedMs={t} status=ok value={value} unit={unit}")
            path.write_text("\n".join(rows), encoding="utf-8")
            channels, *_ = fuel_telemetry.read_obd(path)
        self.assertEqual((0, 0, 0), fuel_telemetry.obd_average(channels, 1000))
        for pid in ("010D", "015E", "0110", "0150"):
            self.assertIsNotNone(channels[pid][0][1])
            self.assertIsNone(channels[pid][-1][1])

    def test_cli_obd_only_supports_automatic_recordings_without_inventing_can(self):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory, "obd.txt")
            path.write_text("SESSION_START schema=1\ndiagnosticSessionId=x startedAtElapsedMs=10 sources=OBD\n" +
                "".join(f"OBD_PID pid=010D sampleElapsedMs={t} status=ok value=60 unit=km/h\n"
                        f"OBD_PID pid=015E sampleElapsedMs={t} status=ok value=3 unit=L/h\n"
                        for t in (1000, 2000, 3000)), encoding="utf-8")
            command = [sys.executable, str(MODULE), "--obd-log", str(path)]
            result = subprocess.run(command, capture_output=True, text=True)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertIn("OBD-only average: 5.00 L/100km", result.stdout)
            self.assertNotIn("CAN vs OBD", result.stdout)
            self.assertNotIn("Logged PSA_TRIP", result.stdout)

    def test_obd_only_explains_missing_direct_fuel_without_assuming_a_diesel_calibration(self):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory, "obd.txt")
            path.write_text("diagnosticSessionId=x startedAtElapsedMs=10\n" +
                "".join(f"OBD_PID pid=010D sampleElapsedMs={t} status=ok value=60 unit=km/h\n"
                        f"OBD_PID pid=0110 sampleElapsedMs={t} status=ok value=10 unit=g/s\n"
                        for t in (1000, 2000)), encoding="utf-8")
            output = io.StringIO()
            with contextlib.redirect_stdout(output):
                fuel_telemetry.summarize_obd(None, path, 1000)
            self.assertIn("OBD-only average: unavailable (no usable fuel rate", output.getvalue())
            self.assertIn("MAF was captured", output.getvalue())
            self.assertNotIn("OBD fuel source: MAF", output.getvalue())

    def test_matched_totals_exclude_speed_crossing_the_threshold_at_a_boundary(self):
        samples = [(at, {"fuelUnit": "L/100km", "instFuelSample": "8"}) for at in (1000, 2000)]
        channels = {"010D": [(1000, 40), (1700, 40), (2300, 10)],
                    "015E": [(1000, 3), (2000, 3)]}
        _, distance, _, _, coverage = fuel_telemetry.compare_obd(samples, channels, 1000)
        self.assertEqual((0, []), (distance, coverage))

    def test_matched_totals_use_speed_samples_between_can_readings(self):
        samples = [(at, {"fuelUnit": "L/100km", "instFuelSample": "8"}) for at in (1000, 3000)]
        channels = {"010D": [(1000, 60), (2000, 100), (3000, 60)],
                    "015E": [(1000, 4.8), (2000, 8), (3000, 4.8)]}
        _, distance, can_liters, obd_liters, _ = fuel_telemetry.compare_obd(samples, channels, 1000)
        self.assertAlmostEqual(160 / 3600, distance)
        self.assertAlmostEqual(8, 100 * can_liters / distance)
        self.assertAlmostEqual(8, 100 * obd_liters / distance)

    def test_obd_average_uses_fuel_from_the_same_connection(self):
        channels = {"010D": [(1000, 60), (1500, 60)],
                    "015E": [(990, 9), (1100, 3), (1500, 3)],
                    "discontinuity": [(995, None)]}
        distance, liters, covered_ms = fuel_telemetry.obd_average(channels, 1000)
        self.assertEqual(500, covered_ms)
        self.assertAlmostEqual(5, 100 * liters / distance)

    def test_obd_fuel_integral_is_independent_of_speed_sample_frequency(self):
        channels = {"010D": [(0, 60), (2000, 60)], "015E": [(0, 0), (2000, 10)]}
        whole = fuel_telemetry.obd_average(channels, 1000)
        self.assertAlmostEqual(whole[1], 10 / 3600)
        for at in (500, 1000, 1500):
            channels["010D"] = [(0, 60), (at, 60), (2000, 60)]
            split = fuel_telemetry.obd_average(channels, 1000)
            self.assertAlmostEqual(whole[0], split[0])
            self.assertAlmostEqual(whole[1], split[1])

    def test_comparison_does_not_bridge_low_speed_between_can_samples(self):
        can = [(t, {"fuelUnit": "L/100km", "instFuelSample": "8"}) for t in (1000, 3000)]
        channels = {"010D": [(1000, 60), (2000, 20), (3000, 60)],
                    "015E": [(1000, 3), (2000, 3), (3000, 3)]}
        pairs, distance, _, _, coverage = fuel_telemetry.compare_obd(can, channels, 1000)
        self.assertEqual(len(pairs), 2)
        self.assertEqual((distance, coverage), (0, []))

    def test_intermediate_fuel_samples_contribute_to_both_averages(self):
        channels = {"010D": [(0, 60), (4000, 60)],
                    "015E": [(0, 1), (2000, 9), (4000, 1)]}
        can = [(t, {"fuelUnit": "L/100km", "instFuelSample": "8"}) for t in (0, 4000)]
        _, distance, _, matched_liters, _ = fuel_telemetry.compare_obd(can, channels, 2000)
        obd_distance, obd_liters, _ = fuel_telemetry.obd_average(channels, 2000)
        self.assertAlmostEqual(100 * matched_liters / distance, 100 / 12)
        self.assertAlmostEqual(100 * obd_liters / obd_distance, 100 / 12)

    def test_instant_comparison_requires_speed_above_30(self):
        can = [(t, {"fuelUnit": "L/100km", "instFuelSample": "8"}) for t in (1000, 2000, 3000)]
        channels = {"010D": [(1000, 0), (2000, 30), (3000, 31)],
                    "015E": [(t, 3.0) for t in (1000, 2000, 3000)]}
        pairs, distance, _, _, coverage = fuel_telemetry.compare_obd(can, channels, 500)
        self.assertEqual([3000], [pair[0] for pair in pairs])
        self.assertEqual((0, []), (distance, coverage))

    def test_obd_average_includes_idle_and_breaks_on_failures_or_disconnect(self):
        channels = {"010D": [(1000, 0), (2000, 0), (3000, 60), (4000, 60), (5000, 60)],
                    "015E": [(1000, 3), (2000, 3), (3000, 3), (4000, None), (5000, 3)]}
        distance, liters, covered = fuel_telemetry.obd_average(channels, 1000)
        self.assertAlmostEqual(distance, 30 / 3600)
        self.assertAlmostEqual(liters, 6 / 3600)
        self.assertEqual(covered, 2000)
        channels["discontinuity"] = [(1500, None)]
        distance, liters, covered = fuel_telemetry.obd_average(channels, 1000)
        self.assertAlmostEqual(distance, 30 / 3600)
        self.assertAlmostEqual(liters, 3 / 3600)
        self.assertEqual(covered, 1000)
        channels["backpressure_dropped"] = [(0, 1)]
        self.assertEqual((0, 0, 0), fuel_telemetry.obd_average(channels, 1000))

    def test_cli_reports_paired_difference_and_independent_average(self):
        with tempfile.TemporaryDirectory() as directory:
            can_path = pathlib.Path(directory, "can.txt")
            obd_path = pathlib.Path(directory, "obd.txt")
            identity = "diagnosticSessionId=abc startedAtElapsedMs=1\n"
            can_path.write_text(identity +
                "12:00:00.001 +1ms FUEL_CONTRACT fuelUnit=L/100km\n" +
                "".join(f"12:00:0{t}.000 +{t * 1000}ms PSA_TRIP_SAMPLE sampleElapsedMs={t * 1000} instFuelSample=6\n"
                        for t in range(1, 5)), encoding="utf-8")
            obd_path.write_text(identity + "".join(
                f"OBD_PID pid=010D sampleElapsedMs={t * 1000} status=ok value={speed} unit=km/h\n"
                f"OBD_PID pid=015E sampleElapsedMs={t * 1000} status=ok value=3 unit=L/h\n"
                for t, speed in enumerate((0, 0, 60, 60), 1)), encoding="utf-8")
            output = subprocess.run([sys.executable, str(MODULE), str(can_path), "--obd-log", str(obd_path)],
                                    capture_output=True, check=True, text=True).stdout
        self.assertIn("CAN vs OBD instant: 2 pairs, mean absolute difference=1.00", output)
        self.assertIn("Mean signed difference (OBD minus CAN)=-1.00", output)
        self.assertIn("OBD-only average: 10.00 L/100km", output)
        self.assertIn("includes covered idle, excludes gaps", output)

    def test_comparison_uses_shared_distance_and_excludes_explicit_failure(self):
        times = [1000, 2000, 3000, 4000, 5000]
        can = [(t, {"fuelUnit": "L/100km", "instFuelSample": "8"}) for t in times]
        channels = {"010D": [(t, 50.0) for t in times],
                    "015E": [(1000, 3.0), (2000, 3.0), (3000, None), (4000, 3.0), (5000, 3.0)]}
        pairs, distance, can_liters, obd_liters, coverage = fuel_telemetry.compare_obd(can, channels, 500)
        self.assertEqual(len(pairs), 4)
        self.assertAlmostEqual(distance, 50 * 2 / 3600)
        self.assertAlmostEqual(100 * can_liters / distance, 8)
        self.assertAlmostEqual(100 * obd_liters / distance, 6)
        self.assertEqual(coverage, [(1000, 2000), (4000, 5000)])

    def test_does_not_integrate_between_fresh_endpoints_with_a_gap_in_the_middle(self):
        times = [1000, 2000, 3000, 4000]
        can = [(t, {"fuelUnit": "L/100km", "instFuelSample": "8"}) for t in times]
        channels = {"010D": [(1000, 50.0), (4000, 50.0)],
                    "015E": [(1000, 3.0), (4000, 3.0)]}
        _, _, _, _, coverage = fuel_telemetry.compare_obd(can, channels, 1000)
        self.assertEqual(coverage, [(1000, 2000), (3000, 4000)])
        channels["discontinuity"] = [(3500, None)]
        _, _, _, _, coverage = fuel_telemetry.compare_obd(can, channels, 1000)
        self.assertEqual(coverage, [(1000, 2000)])

    def test_an_instant_pair_cannot_borrow_a_pid_across_a_disconnect(self):
        times = [1000, 2000, 3000]
        can = [(t, {"fuelUnit": "L/100km", "instFuelSample": "8"}) for t in times]
        channels = {"010D": [(100, 50.0), (2100, 50.0), (3000, 50.0)],
                    "015E": [(100, 3.0), (2100, 3.0), (3000, 3.0)],
                    "discontinuity": [(500, None)]}
        pairs, _, _, _, coverage = fuel_telemetry.compare_obd(can, channels, 1000)
        self.assertEqual([pair[0] for pair in pairs], [2000, 3000])
        self.assertEqual(coverage, [(2000, 3000)])

    def test_maf_estimate_requires_calibration_and_is_pure(self):
        channels = {"0110": [(1000, 10.0), (2000, None)], "015E": []}
        series, basis = fuel_telemetry.fuel_rate_from_maf(channels, None, None)
        self.assertIsNone(basis)
        self.assertEqual([], series)
        series, basis = fuel_telemetry.fuel_rate_from_maf(channels, 20.0, 900.0)
        self.assertIn("MAF estimate", basis)
        self.assertEqual(series, [(1000, 2.0), (2000, None)])
        self.assertEqual([], channels["015E"])
        channels["015E"] = [(1000, 3.0)]
        series, basis = fuel_telemetry.fuel_rate_from_maf(channels, 20.0, 900.0)
        self.assertEqual(basis, "direct PID 015E")
        self.assertEqual(series, [(1000, 3.0)])

    def test_compare_obd_rejects_can_sentinel_6553_5(self):
        can = [(1000, {"fuelUnit": "L/100km", "instFuelSample": "8"}),
               (2000, {"fuelUnit": "L/100km", "instFuelSample": "6553.5"}),
               (3000, {"fuelUnit": "L/100km", "instFuelSample": "8"})]
        channels = {"010D": [(t, 50.0) for t in (1000, 2000, 3000)],
                    "015E": [(t, 3.0) for t in (1000, 2000, 3000)]}
        pairs, distance, _, _, coverage = fuel_telemetry.compare_obd(can, channels, 500)
        self.assertEqual([1000, 3000], [p[0] for p in pairs])
        self.assertEqual(0.0, distance)
        self.assertEqual([], coverage)

    def test_reads_invalid_response_power_backpressure_and_rejects_mixed_identity(self):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory, "obd.txt")
            path.write_text(
                "diagnosticSessionId=abc startedAtElapsedMs=1\n"
                "LOGGER_BACKPRESSURE dropped=4\n"
                "OBD_POWER state=suspended sampleElapsedMs=2\n"
                "OBD_STATE stage=LIVE sampleElapsedMs=3\n"
                "OBD_PID pid=015E sampleElapsedMs=4 latencyMs=3 status=invalid_response value=0 unit=L/h\n"
                "OBD_PID pid=010D sampleElapsedMs=5 latencyMs=1 status=ok value=60 unit=km/h\n",
                encoding="utf-8",
            )
            channels, _, latencies, _ = fuel_telemetry.read_obd(path)
            self.assertEqual(channels["discontinuity"], [(2, None)])
            self.assertEqual(channels["backpressure_dropped"], [(0, 4)])
            self.assertEqual(channels["015E"], [(4, None)])
            self.assertEqual(channels["010D"], [(5, 60)])
            self.assertEqual(latencies["015E"], [3])
            self.assertEqual(fuel_telemetry.recording_identity(path), ("abc", "1"))
            with path.open("a", encoding="utf-8") as log:
                log.write("diagnosticSessionId=def startedAtElapsedMs=2\n")
            self.assertIsNone(fuel_telemetry.recording_identity(path))

    def test_untimed_logger_loss_invalidates_moving_coverage_but_preserves_observed_pairs(self):
        can = [(t, {"fuelUnit": "L/100km", "instFuelSample": "8"}) for t in (1000, 3000)]
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory, "obd.txt")
            path.write_text(
                "OBD_PID pid=010D sampleElapsedMs=1000 status=ok value=60 unit=km/h\n"
                "OBD_PID pid=015E sampleElapsedMs=1000 status=ok value=3 unit=L/h\n"
                "LOGGER_BACKPRESSURE dropped=1\n"
                "OBD_PID pid=010D sampleElapsedMs=3000 status=ok value=60 unit=km/h\n"
                "OBD_PID pid=015E sampleElapsedMs=3000 status=ok value=3 unit=L/h\n",
                encoding="utf-8",
            )
            channels, _, _, _ = fuel_telemetry.read_obd(path)
        pairs, distance, can_liters, obd_liters, coverage = fuel_telemetry.compare_obd(can, channels, 1000)
        self.assertEqual([1000, 3000], [pair[0] for pair in pairs])
        self.assertEqual((0, 0, 0, []), (distance, can_liters, obd_liters, coverage))

    def test_cli_reports_can_loss_and_suppresses_integrated_comparisons(self):
        with tempfile.TemporaryDirectory() as directory:
            can_path = pathlib.Path(directory, "can.txt")
            obd_path = pathlib.Path(directory, "obd.txt")
            identity = "diagnosticSessionId=abc startedAtElapsedMs=1\n"
            can_path.write_text(identity +
                "12:00:00.001 +1ms queueDelayMs=0 FUEL_CONTRACT fuelUnit=L/100km\n"
                "12:00:01.000 +1000ms queueDelayMs=0 PSA_TRIP_SAMPLE sampleElapsedMs=1000 instFuelSample=8\n"
                "12:00:01.000 +1000ms queueDelayMs=0 GPS_SAMPLE speedKmh=60 fixElapsedMs=1000 fixAgeMs=1 accuracyM=5 provider=gps\n"
                "12:00:02.000 +2000ms queueDelayMs=0 LOGGER_BACKPRESSURE dropped=1\n"
                "12:00:03.000 +3000ms queueDelayMs=0 PSA_TRIP_SAMPLE sampleElapsedMs=3000 instFuelSample=8\n"
                "12:00:03.000 +3000ms queueDelayMs=0 GPS_SAMPLE speedKmh=60 fixElapsedMs=3000 fixAgeMs=1 accuracyM=5 provider=gps\n"
                "12:00:04.000 +4000ms queueDelayMs=0 LOGGER_BACKPRESSURE dropped=2\n",
                encoding="utf-8",
            )
            obd_path.write_text(identity +
                "OBD_PID pid=010D sampleElapsedMs=1000 status=ok value=60 unit=km/h\n"
                "OBD_PID pid=015E sampleElapsedMs=1000 status=ok value=3 unit=L/h\n"
                "FUEL_AVERAGE_DISPLAY sampleElapsedMs=1000 epoch=1 distanceKm=10 fuelLiters=0.5\n"
                "OBD_PID pid=010D sampleElapsedMs=3000 status=ok value=60 unit=km/h\n"
                "OBD_PID pid=015E sampleElapsedMs=3000 status=ok value=3 unit=L/h\n"
                "FUEL_AVERAGE_DISPLAY sampleElapsedMs=3000 epoch=1 distanceKm=11 fuelLiters=0.6 average=5.45\n"
                "FUEL_COMPARISON_AVERAGE sampleElapsedMs=3000 average=8 distanceKm=1\n",
                encoding="utf-8",
            )
            command = [sys.executable, str(MODULE), str(can_path), "--obd-log", str(obd_path)]
            output = subprocess.run(command, capture_output=True, check=True, text=True).stdout
            with obd_path.open("a", encoding="utf-8") as log:
                log.write("LOGGER_BACKPRESSURE dropped=4\n")
            both_lost = subprocess.run(command, capture_output=True, check=True, text=True).stdout
        self.assertIn("CAN logger backpressure: dropped=3 lines", output)
        self.assertNotIn("OBD logger backpressure", output)
        self.assertIn("CAN vs OBD instant: 2 pairs", output)
        self.assertIn("Estimated average fuel: unavailable (CAN logger loss", output)
        self.assertIn("CAN vs OBD averages: unavailable (CAN logger loss", output)
        self.assertIn("Capture window averages: unavailable (CAN logger loss", output)
        self.assertIn("Launcher average: 5.45 L/100km", output)
        self.assertIn("Session-only CAN estimate: 8 L/100km", output)
        self.assertIn("CAN logger backpressure: dropped=3 lines", both_lost)
        self.assertIn("OBD logger backpressure: dropped=4 lines", both_lost)
        self.assertIn("CAN vs OBD instant: 2 pairs", both_lost)
        self.assertIn("CAN vs OBD averages: unavailable (CAN and OBD logger loss", both_lost)

    def test_compare_launcher_interval_reports_window_and_unavailable_reason(self):
        can = [(1000, {"fuelUnit": "L/100km", "instFuelSample": "8"}),
               (2000, {"fuelUnit": "L/100km", "instFuelSample": "8"})]
        channels = {"010D": [(1000, 25.0), (2000, 25.0)], "015E": [(1000, 2.0), (2000, 2.0)]}
        display = [(1000, {"epoch": "1", "distanceKm": "10.0", "fuelLiters": "0.5"}),
                   (2000, {"epoch": "1", "distanceKm": "10.0069444", "fuelLiters": "0.5005556"})]
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            fuel_telemetry.compare_launcher_interval(can, channels, display, 500)
        self.assertIn("Capture window averages: launcher delta=8.00, CAN=8.00, OBD=8.00", out.getvalue())

        out_bad = io.StringIO()
        with contextlib.redirect_stdout(out_bad):
            fuel_telemetry.compare_launcher_interval(can, channels, display[:1], 500)
        self.assertIn("unavailable", out_bad.getvalue())

    def test_compare_launcher_interval_handles_idle_stop_and_rejects_bad_epoch_or_drop(self):
        can = [(t, {"fuelUnit": "L/100km", "instFuelSample": "8"}) for t in (1000, 2000, 3000)]
        channels = {"010D": [(1000, 0.0), (2000, 36.0), (3000, 36.0)],
                    "015E": [(1000, 1.0), (2000, 3.0), (3000, 3.0)]}
        display = [(1000, {"epoch": "1", "distanceKm": "10.0", "fuelLiters": "0.5"}),
                   (3000, {"epoch": "1", "distanceKm": "10.015", "fuelLiters": "0.5015"})]
        out_idle = io.StringIO()
        with contextlib.redirect_stdout(out_idle):
            fuel_telemetry.compare_launcher_interval(can, channels, display, 500)
        self.assertIn("Capture window averages: launcher delta=10.00, CAN=unavailable (includes idle), OBD=", out_idle.getvalue())

        missing_epoch = [(1000, {"distanceKm": "10.0", "fuelLiters": "0.5"}),
                         (3000, {"distanceKm": "10.015", "fuelLiters": "0.5015"})]
        out_epoch = io.StringIO()
        with contextlib.redirect_stdout(out_epoch):
            fuel_telemetry.compare_launcher_interval(can, channels, missing_epoch, 500)
        self.assertIn("missing epoch", out_epoch.getvalue())

        placeholder_epoch = [(1000, {"epoch": "--", "distanceKm": "10.0", "fuelLiters": "0.5"}),
                             (3000, {"epoch": "--", "distanceKm": "10.015", "fuelLiters": "0.5015"})]
        out_placeholder = io.StringIO()
        with contextlib.redirect_stdout(out_placeholder):
            fuel_telemetry.compare_launcher_interval(can, channels, placeholder_epoch, 500)
        self.assertIn("missing epoch", out_placeholder.getvalue())

        negative_fuel = [(1000, {"epoch": "1", "distanceKm": "10.0", "fuelLiters": "0.6"}),
                         (3000, {"epoch": "1", "distanceKm": "10.015", "fuelLiters": "0.5"})]
        out_neg = io.StringIO()
        with contextlib.redirect_stdout(out_neg):
            fuel_telemetry.compare_launcher_interval(can, channels, negative_fuel, 500)
        self.assertIn("negative fuel delta", out_neg.getvalue())

        intermediate_drop = [
            (1000, {"epoch": "1", "distanceKm": "10.0", "fuelLiters": "0.5"}),
            (2000, {"epoch": "1", "distanceKm": "9.9", "fuelLiters": "0.5"}),
            (3000, {"epoch": "1", "distanceKm": "10.015", "fuelLiters": "0.5015"}),
        ]
        out_drop = io.StringIO()
        with contextlib.redirect_stdout(out_drop):
            fuel_telemetry.compare_launcher_interval(can, channels, intermediate_drop, 500)
        self.assertIn("non-monotonic", out_drop.getvalue())

        boundary_gap = {**channels, "discontinuity": [(1000, None)]}
        out_disc = io.StringIO()
        with contextlib.redirect_stdout(out_disc):
            fuel_telemetry.compare_launcher_interval(can, boundary_gap, display, 500)
        self.assertIn("unavailable", out_disc.getvalue())

    def test_channel_continuous_rejects_failed_sample_and_zero_delta_gap(self):
        self.assertFalse(fuel_telemetry.channel_continuous(
            [(900, 3.0), (1500, None), (2100, 3.0)], [900, 1500, 2100], 900, 2100, 1000, 2000, 500, lambda v: v is not None
        ))
        self.assertFalse(fuel_telemetry.channel_continuous(
            [(1000, 3.0), (2000, 3.0)], [1000, 2000], 1000, 2000, 1000, 2000, 0, lambda v: v is not None
        ))
        self.assertTrue(fuel_telemetry.channel_continuous(
            [(1000, 3.0), (1500, 3.0), (2000, 3.0)], [1000, 1500, 2000], 1000, 2000, 1000, 2000, 500, lambda v: v is not None
        ))

    def test_malformed_counts_and_maf_scale_limit_warning(self):
        with tempfile.TemporaryDirectory() as directory:
            can_path = pathlib.Path(directory, "can.txt")
            obd_path = pathlib.Path(directory, "obd.txt")
            identity = "diagnosticSessionId=abc startedAtElapsedMs=1\n"
            can_path.write_text(
                identity +
                "+1000ms PSA_TRIP_SAMPLE sampleElapsedMs=bad instFuelSample=5\n"
                "+2000ms PSA_TRIP_SAMPLE sampleElapsedMs=2000 callbacksSuppressed=-- instFuelSample=5\n",
                encoding="utf-8",
            )
            obd_path.write_text(
                identity +
                "LOGGER_QUEUE dropped=3\n"
                "OBD_PID pid=010D sampleElapsedMs=-100 status=ok value=60 unit=km/h\n"
                "OBD_PID pid=0150 sampleElapsedMs=1000 status=ok value=500 unit=g/s\n"
                "OBD_PID pid=0110 sampleElapsedMs=2000 status=ok value=10 unit=g/s\n",
                encoding="utf-8",
            )
            trips, samples, gps, *_ = fuel_telemetry.read_events(can_path)
            self.assertEqual([2000], [t for t, _ in samples])
            channels, _, _, _ = fuel_telemetry.read_obd(obd_path)
            self.assertEqual([], channels.get("010D", []))
            self.assertEqual([(0, 3)], channels["backpressure_dropped"])
            output = subprocess.run(
                [sys.executable, str(MODULE), str(can_path), "--obd-log", str(obd_path),
                 "--maf-air-fuel-ratio", "14.7", "--fuel-density-g-l", "835"],
                capture_output=True, check=True, text=True,
            ).stdout
        self.assertIn("WARNING: PID 0150 reported positive MAF scale limit (500 g/s)", output)

    def test_boundary_zero_speed_marks_can_liters_incomplete_and_fails_closed(self):
        can = [(1000, {"fuelUnit": "L/100km", "instFuelSample": "100.0"}),
               (2000, {"fuelUnit": "L/100km", "instFuelSample": "8.0"})]
        channels = {"010D": [(900, 0.0), (1100, 36.0), (2000, 36.0)],
                    "015E": [(1000, 1.0), (2000, 3.0)]}
        _, distance, can_liters, _, coverage = fuel_telemetry.compare_obd(can, channels, 500, minimum_speed=0, include_idle=True)
        self.assertGreater(distance, 0)
        self.assertIsNone(can_liters)
        self.assertEqual([(1000, 2000)], coverage)

        display = [(1000, {"epoch": "1", "distanceKm": "10.0", "fuelLiters": "0.5"}),
                   (2000, {"epoch": "1", "distanceKm": "10.01", "fuelLiters": "0.501"})]
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            fuel_telemetry.compare_launcher_interval(can, channels, display, 500)
        self.assertIn("CAN=unavailable (includes idle)", out.getvalue())

        # Equal display timestamps and multi-session CAN splice must be rejected.
        equal_display = [(1000, {"epoch": "1", "distanceKm": "10.0", "fuelLiters": "0.5"}),
                         (1000, {"epoch": "1", "distanceKm": "10.0", "fuelLiters": "0.5"}),
                         (2000, {"epoch": "1", "distanceKm": "10.01", "fuelLiters": "0.501"})]
        out_eq = io.StringIO()
        with contextlib.redirect_stdout(out_eq):
            fuel_telemetry.compare_launcher_interval(can, channels, equal_display, 500)
        self.assertIn("unavailable", out_eq.getvalue())

        spliced = [(1000, {"_session": 1, "fuelUnit": "L/100km", "instFuelSample": "8"}),
                   (2000, {"_session": 1, "fuelUnit": "L/100km", "instFuelSample": "8"}),
                   (2000, {"_session": 2, "fuelUnit": "L/100km", "instFuelSample": "8"}),
                   (3000, {"_session": 2, "fuelUnit": "L/100km", "instFuelSample": "8"})]
        channels3 = {"010D": [(1000, 36.0), (2000, 36.0), (3000, 36.0)],
                     "015E": [(1000, 3.0), (2000, 3.0), (3000, 3.0)]}
        display3 = [(1000, {"epoch": "1", "distanceKm": "10.0", "fuelLiters": "0.5"}),
                    (3000, {"epoch": "1", "distanceKm": "10.02", "fuelLiters": "0.502"})]
        out_splice = io.StringIO()
        with contextlib.redirect_stdout(out_splice):
            fuel_telemetry.compare_launcher_interval(spliced, channels3, display3, 500)
        self.assertIn("incomplete CAN/OBD coverage", out_splice.getvalue())

        boundary_dup_bad = [(1000, {"fuelUnit": "L/100km", "instFuelSample": "-0.1"}),
                            (1000, {"fuelUnit": "L/100km", "instFuelSample": "8"}),
                            (2000, {"fuelUnit": "L/100km", "instFuelSample": "8"})]
        out_dup = io.StringIO()
        with contextlib.redirect_stdout(out_dup):
            fuel_telemetry.compare_launcher_interval(boundary_dup_bad, channels3, display, 500)
        self.assertIn("incomplete CAN/OBD coverage", out_dup.getvalue())

    def test_duplicate_timestamps_fail_closed_across_readers(self):
        self.assertIsNone(fuel_telemetry.nearest_sample([(1000, 3.0), (1000, None)], [1000, 1000], 1000, 500))
        self.assertIsNone(fuel_telemetry.nearest_sample([(1000, 3.0), (1000, 4.0)], [1000, 1000], 1000, 500))
        self.assertEqual((0.0, 0.0, 0), fuel_telemetry.obd_average(
            {"010D": [(1000, None), (1000, 60.0), (2000, 60.0)],
             "015E": [(1000, 3.0), (2000, 3.0)]}, 1000
        ))
        can_dup = [(1000, {"fuelUnit": "L/100km", "instFuelSample": "8"}),
                   (2000, {"fuelUnit": "L/100km", "instFuelSample": "8"}),
                   (2000, {"fuelUnit": "L/100km", "instFuelSample": "12"}),
                   (3000, {"fuelUnit": "L/100km", "instFuelSample": "8"})]
        ch = {"010D": [(1000, 60.0), (2000, 60.0), (3000, 60.0)],
              "015E": [(1000, 3.0), (2000, 3.0), (3000, 3.0)]}
        pairs, _, _, _, coverage = fuel_telemetry.compare_obd(can_dup, ch, 500)
        self.assertEqual([1000, 3000], [p[0] for p in pairs])
        self.assertEqual([], coverage)

        # estimated_consumption skips intervals touching speed == 0 and conflicting duplicates.
        est_pairs = [
            (1000, {"_session": 0, "_source": "PSA_TRIP_SAMPLE", "fuelUnit": "L/100km", "instFuelSample": "8"}, (1000, 0.0, {"_session": 0})),
            (2000, {"_session": 0, "_source": "PSA_TRIP_SAMPLE", "fuelUnit": "L/100km", "instFuelSample": "8"}, (2000, 60.0, {"_session": 0})),
        ]
        self.assertEqual([], fuel_telemetry.estimated_consumption(est_pairs))

    def test_fuel_rate_from_maf_guards_zero_and_subnormal_overflow(self):
        channels = {"0110": [(1000, 10.0)]}
        self.assertEqual(([], None), fuel_telemetry.fuel_rate_from_maf(channels, 0, 835))
        self.assertEqual(([], None), fuel_telemetry.fuel_rate_from_maf(channels, -14.7, -835.0))
        self.assertEqual(([], None), fuel_telemetry.fuel_rate_from_maf(channels, 1e-160, 1e-160))
        rates, basis = fuel_telemetry.fuel_rate_from_maf({"0110": [(1000, 1e308)]}, 1.0, 1.0)
        self.assertIsNotNone(basis)
        self.assertEqual([(1000, None)], rates)

    def test_round4_adversarial_edge_cases(self):
        # Huge digit string and bool must return None without raising.
        self.assertIsNone(fuel_telemetry.nonnegative_int("9" * 5000))
        self.assertFalse(fuel_telemetry.is_nonnegative_finite(int("9" * 4000)))
        self.assertIsNone(fuel_telemetry.number(10**400))
        self.assertIsNone(fuel_telemetry.number(True))
        out_huge = io.StringIO()
        with contextlib.redirect_stdout(out_huge):
            fuel_telemetry.compare_launcher_interval(
                [(int("9" * 4000), {"fuelUnit": "L/100km", "instFuelSample": "8"})],
                {"010D": [(1000, 36.0)], "015E": [(1000, 2.0)]},
                [(1000, {"epoch": "1", "distanceKm": "1.0", "fuelLiters": "0.1"}),
                 (2000, {"epoch": "1", "distanceKm": "2.0", "fuelLiters": "0.2"})],
                500,
            )
        self.assertIn("non-finite timestamp", out_huge.getvalue())
        # Conflicting duplicate interior/bracket samples fail closed.
        self.assertFalse(fuel_telemetry.channel_continuous(
            [(1000, 3.0), (1500, 2.0), (1500, 8.0), (2000, 3.0)],
            [1000, 1500, 1500, 2000], 1000, 2000, 1000, 2000, 500, fuel_telemetry.is_nonnegative_finite,
        ))
        can = [(1000, {"fuelUnit": "L/100km", "instFuelSample": "8.0"}),
               (2000, {"fuelUnit": "L/100km", "instFuelSample": "8.0"})]
        ch_zero_bracket = {"010D": [(899, 0.0), (1099, 62.0), (2000, 62.0)],
                           "015E": [(1000, 3.0), (2000, 3.0)]}
        _, distance, can_liters, _, coverage = fuel_telemetry.compare_obd(can, ch_zero_bracket, 500, include_idle=False)
        self.assertEqual((0.0, 0.0, []), (distance, can_liters, coverage))
        # Identical duplicate CAN timestamps emit a single instant pair.
        dup_same = [(1000, {"fuelUnit": "L/100km", "instFuelSample": "8.0"}),
                    (1000, {"fuelUnit": "L/100km", "instFuelSample": "8.0"})]
        pairs, *_ = fuel_telemetry.compare_obd(dup_same, {"010D": [(1000, 60.0)], "015E": [(1000, 3.0)]}, 500)
        self.assertEqual(1, len(pairs))
        # Missing/skipped 0150 emits unverified MAF scale warning.
        with tempfile.TemporaryDirectory() as directory:
            can_path = pathlib.Path(directory, "can.txt")
            obd_path = pathlib.Path(directory, "obd.txt")
            identity = "diagnosticSessionId=abc startedAtElapsedMs=1\n"
            can_path.write_text(identity + "+1000ms PSA_TRIP_SAMPLE sampleElapsedMs=1000 instFuelSample=5\n", encoding="utf-8")
            obd_path.write_text(
                identity +
                "OBD_SCALE_LIMIT_SKIPPED pid=0150 reason=previous_failure\n"
                "OBD_PID pid=0110 sampleElapsedMs=1000 status=ok value=10 unit=g/s\n",
                encoding="utf-8",
            )
            output = subprocess.run(
                [sys.executable, str(MODULE), str(can_path), "--obd-log", str(obd_path),
                 "--maf-air-fuel-ratio", "14.7", "--fuel-density-g-l", "835"],
                capture_output=True, check=True, text=True,
            ).stdout
        self.assertIn("WARNING: PID 0150 MAF scale limit is missing, failed, or skipped", output)

    def test_summarize_obd_without_speed_samples_does_not_raise_keyerror(self):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory, "obd_no_speed.txt")
            path.write_text(
                "diagnosticSessionId=abc startedAtElapsedMs=1\n"
                "OBD_PID pid=015E sampleElapsedMs=1000 latencyMs=12 status=ok value=2.4 unit=L/h\n",
                encoding="utf-8",
            )
            can = [(1000, {"fuelUnit": "L/100km", "instFuelSample": "6.0"})]
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                fuel_telemetry.summarize_obd(can, path, 500)
            self.assertIn("CAN vs OBD instant: unavailable", out.getvalue())
            self.assertIn("CAN vs OBD averages: unavailable", out.getvalue())


if __name__ == "__main__":
    unittest.main()
