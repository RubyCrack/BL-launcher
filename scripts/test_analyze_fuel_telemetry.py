import importlib.util
import pathlib
import tempfile
import unittest


MODULE = pathlib.Path(__file__).with_name("analyze-fuel-telemetry.py")
SPEC = importlib.util.spec_from_file_location("fuel_telemetry", MODULE)
fuel_telemetry = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(fuel_telemetry)


class EventTimestampTest(unittest.TestCase):
    def events(self, *lines):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory, "can.txt")
            path.write_text("\n".join(lines), encoding="utf-8")
            return fuel_telemetry.read_events(path)

    def test_legacy_and_queue_delay_headers_keep_monotonic_time(self):
        old, _, _, _ = self.events("12:00:00.000 +123ms CALLBACK_DASHBOARD speed=0")
        new, _, _, _ = self.events("12:00:00.000 +123ms queueDelayMs=456 CALLBACK_DASHBOARD speed=0")
        self.assertEqual(123, old[0][0])
        self.assertEqual(123, new[0][0])

    def test_wall_clock_and_sample_clock_remain_supported(self):
        trips, samples, _, _ = self.events(
            "01:02:03.004 CALLBACK_DASHBOARD speed=0",
            "12:00:00.000 +123ms queueDelayMs=456 PSA_TRIP_SAMPLE sampleElapsedMs=777",
        )
        self.assertEqual(3_723_004, trips[0][0])
        self.assertEqual(777, samples[0][0])

    def test_compact_samples_inherit_contract_without_inventing_gear_or_average(self):
        trips, samples, _, _ = self.events(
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
        _, samples, _, _ = self.events(
            "12:00:00.000 +1ms queueDelayMs=0 PSA_TRIP_SAMPLE sampleElapsedMs=1001 avgFuelSample=0.0 instFuelSample=4.8 fuelUnit=L/100km",
        )
        self.assertEqual("0.0", samples[0][1]["avgFuelSample"])
        self.assertEqual("L/100km", samples[0][1]["fuelUnit"])


class EstimatedConsumptionTest(unittest.TestCase):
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
        import contextlib
        import io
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

    def test_session_marker_resets_contract_and_prevents_cross_session_pairing(self):
        import contextlib
        import io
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

    def test_compare_launcher_interval_reports_window_and_unavailable_reason(self):
        import contextlib
        import io
        can = [(1000, {"fuelUnit": "L/100km", "instFuelSample": "8"}),
               (2000, {"fuelUnit": "L/100km", "instFuelSample": "8"})]
        channels = {"010D": [(1000, 50.0), (2000, 50.0)], "015E": [(1000, 3.0), (2000, 3.0)]}
        display = [(1000, {"epoch": "1", "distanceKm": "10.0", "fuelLiters": "0.5"}),
                   (2000, {"epoch": "1", "distanceKm": "10.0138889", "fuelLiters": "0.5011111"})]
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            fuel_telemetry.compare_launcher_interval(can, channels, display, 500)
        self.assertIn("Capture window averages:", out.getvalue())

        out_bad = io.StringIO()
        with contextlib.redirect_stdout(out_bad):
            fuel_telemetry.compare_launcher_interval(can, channels, display[:1], 500)
        self.assertIn("unavailable", out_bad.getvalue())

    def test_summarize_obd_without_speed_samples_does_not_raise_keyerror(self):
        import contextlib
        import io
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
