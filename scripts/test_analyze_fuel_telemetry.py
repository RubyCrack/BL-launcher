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


if __name__ == "__main__":
    unittest.main()
