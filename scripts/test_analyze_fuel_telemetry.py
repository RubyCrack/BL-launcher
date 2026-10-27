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


if __name__ == "__main__":
    unittest.main()
