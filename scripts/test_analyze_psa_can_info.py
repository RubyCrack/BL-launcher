import importlib.util
import pathlib
import subprocess
import sys
import tempfile
import unittest


MODULE = pathlib.Path(__file__).with_name("analyze-psa-can-info.py")
SPEC = importlib.util.spec_from_file_location("psa_can_info", MODULE)
psa_can_info = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(psa_can_info)


class CanInfoTest(unittest.TestCase):
    def test_display_distinguishes_fault_code_from_show_hide_or_clear(self):
        decode = psa_can_info.decode_line
        self.assertIn("display=show messageCode=0x7E message=engine management fault",
                      decode("(123.3) can0 1A1#807E80FFFFFFFFFF"))
        self.assertIn("display=hide messageCode=0x7E",
                      decode("(123.4) can0 1A1#7F7E00FFFFFFFFFF"))
        self.assertNotIn(" message=", decode("(123.4) can0 1A1#7F7E00FFFFFFFFFF"))
        self.assertIn("display=clear messageCode=0xFF",
                      decode("(123.5) can0 1A1#FFFF00FFFFFFFFFF"))
        self.assertIn("display=show messageCode=0xFE",
                      decode("(123.6) can0 1A1#80FE80FFFFFFFFFF"))

    def test_trip_variants_expose_candidate_and_preserve_unsigned_bytes(self):
        decode = psa_can_info.decode_line
        self.assertIn("trip=1 avgFuelCandidateLPer100Km=5.8", decode("(123.0) can0 2a1#3c00003aff"))
        self.assertIn("trip=2 avgFuelCandidateLPer100Km=15.0", decode("(123.0) can0 261#3C000096FF"))
        self.assertIn("trip=2 avgFuelCandidateLPer100Km=--", decode("(123.0) can0 261#000000FFFF"))

    def test_rejects_other_formats_and_wrong_lengths(self):
        for line in (
            "12:45:47.217 PSA_ALERTS group=diagnostics title=Información",
            "(123.0) can0 000002A1#3C00003AFF",
            "(123.0) can0 2A1##03C00003AFF",
            "(123.0) can0 2A1#3C00003AFF00",
            "(123.0) can0 1A1#807E80FFFF",
            "(123.0) can0 2A1#3C00003AXX",
        ):
            with self.subTest(line=line):
                self.assertIsNone(psa_can_info.decode_line(line))

    def test_cli_explains_the_reference_and_reports_searched_ids(self):
        command = [sys.executable, "-B", str(MODULE)]
        help_result = subprocess.run([*command, "--help"], capture_output=True, text=True, check=True)
        help_text = " ".join(help_result.stdout.split())
        self.assertIn("https://autowp.github.io/", help_text)
        self.assertIn("'--' means the candidate fuel byte is 0xFF", help_text)

        with tempfile.TemporaryDirectory() as directory:
            capture = pathlib.Path(directory, "capture.log")
            capture.write_text(
                "(123.0) can0 123#01\n(123.0) can0 2A1#3C00003AFF001122\n(123.0) can0 261#3C00003AFF00\n"
                "(123.0) can0 1A1#001122334455667788\n(123.0) can0 1A1#\n",
                encoding="utf-8",
            )
            no_matches = subprocess.run([*command, str(capture)], capture_output=True, text=True)
            self.assertEqual(1, no_matches.returncode)
            self.assertEqual("", no_matches.stdout)
            self.assertIn("0x1A1, 0x2A1, 0x261", no_matches.stderr)
            self.assertIn("0x1A1(0B)x1", no_matches.stderr)
            self.assertIn("0x2A1(8B)x1", no_matches.stderr)
            self.assertIn("0x261(6B)x1", no_matches.stderr)
            self.assertNotIn("0x1A1(9B)", no_matches.stderr)
            self.assertIn("candump -L", no_matches.stderr)

            with capture.open("a", encoding="utf-8") as log:
                log.write("(123.1) can0 1A1#807E80FFFFFFFFFF R\n(123.2) can0 261#000000FFFF T\n")
            matches = subprocess.run([*command, str(capture)], capture_output=True, text=True, check=True)
        self.assertIn("messageCode=0x7E message=engine management fault direction=R", matches.stdout)
        self.assertIn("data=000000FFFF trip=2 avgFuelCandidateLPer100Km=-- direction=T", matches.stdout)
        self.assertEqual("", matches.stderr)


if __name__ == "__main__":
    unittest.main()
