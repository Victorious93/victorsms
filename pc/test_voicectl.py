import contextlib
import io
import json
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import voicectl


class VoicectlConsentGate(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.data = Path(self.tmp.name) / "voices"
        p = mock.patch.object(voicectl, "DATA", self.data)
        p.start()
        self.addCleanup(p.stop)
        self.wav = Path(self.tmp.name) / "ref.wav"
        self.wav.write_bytes(b"RIFFdata")

    def add(self, *args, answer="YES"):
        out = io.StringIO()
        with mock.patch("builtins.input", return_value=answer), contextlib.redirect_stdout(out):
            rc = voicectl.main(["add", "--wav", str(self.wav), *args])
        return rc, out.getvalue()

    def test_own_voice_is_registered_with_consent_record(self):
        rc, out = self.add("--id", "alex", "--own")
        self.assertEqual(rc, 0)
        self.assertIn("registered alex", out)
        c = json.loads((self.data / "alex" / "consent.json").read_text())
        self.assertIs(c["consent"], True)
        self.assertEqual(c["ownership"], "own")
        self.assertEqual(c["consent_from"], "")
        self.assertTrue(c["recorded_at"])
        self.assertEqual((self.data / "alex" / "reference.wav").read_bytes(), b"RIFFdata")

    def test_consented_voice_records_who_and_how(self):
        self.add("--id", "mom", "--consent-from", " Mom ", "--consent-note", " Verbal ")
        c = json.loads((self.data / "mom" / "consent.json").read_text())
        self.assertEqual((c["ownership"], c["consent_from"], c["consent_note"]), ("consented", "Mom", "Verbal"))

    def test_anything_but_exact_yes_registers_nothing(self):
        for answer in ("yes", "no", "", "Y"):
            with self.subTest(answer=answer), self.assertRaises(SystemExit):
                self.add("--id", "alex", "--own", answer=answer)
            self.assertFalse((self.data / "alex").exists())

    def test_consent_from_needs_a_note_and_a_name(self):
        for args in (["--consent-from", "Mom"], ["--consent-from", "Mom", "--consent-note", "  "],
                     ["--consent-from", " ", "--consent-note", "Verbal"]):
            with self.subTest(args=args), self.assertRaises(SystemExit):
                self.add("--id", "mom", *args)
            self.assertFalse((self.data / "mom").exists())

    def test_own_and_consent_from_are_mutually_exclusive_and_one_is_required(self):
        with contextlib.redirect_stderr(io.StringIO()):
            with self.assertRaises(SystemExit):
                self.add("--id", "x", "--own", "--consent-from", "Mom")
            with self.assertRaises(SystemExit):
                self.add("--id", "x")

    def test_bad_ids_are_refused_before_touching_disk(self):
        for bad in ("../evil", "a/b", "", "has space", "x" * 65, "dot.dot"):
            with self.subTest(id=bad), self.assertRaises(SystemExit):
                self.add("--id", bad, "--own")
        self.assertFalse(self.data.exists())

    def test_missing_wav_is_refused(self):
        self.wav.unlink()
        with self.assertRaises(SystemExit):
            self.add("--id", "alex", "--own")
        self.assertFalse((self.data / "alex").exists())

    def test_declaration_prompt_is_not_asked_when_inputs_are_invalid(self):
        with mock.patch("builtins.input") as asked, self.assertRaises(SystemExit):
            voicectl.main(["add", "--id", "bad/id", "--wav", str(self.wav), "--own"])
        asked.assert_not_called()

    def test_list_and_remove(self):
        self.add("--id", "alex", "--own")
        self.add("--id", "mom", "--consent-from", "Mom", "--consent-note", "Verbal")
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            self.assertEqual(voicectl.main(["list"]), 0)
        lines = out.getvalue().splitlines()
        self.assertEqual(lines, ["alex own ", "mom consented Mom"])
        self.assertEqual(voicectl.main(["remove", "--id", "mom"]), 0)
        self.assertFalse((self.data / "mom").exists())
        self.assertTrue((self.data / "alex").exists())

    def test_remove_cannot_escape_the_voices_directory(self):
        with self.assertRaises(SystemExit):
            voicectl.main(["remove", "--id", "../.."])
        self.assertTrue(Path(self.tmp.name).exists())

    def test_list_with_no_voices_prints_nothing(self):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            self.assertEqual(voicectl.main(["list"]), 0)
        self.assertEqual(out.getvalue(), "")


if __name__ == "__main__":
    unittest.main()
