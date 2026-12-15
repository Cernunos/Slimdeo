# SPDX-License-Identifier: AGPL-3.0-only
import json
from pathlib import Path
import tempfile
import subprocess
import sys
import os
import signal
import time
import unittest
from unittest.mock import patch

import compare_batches as batches
from compare_history import source_digests
from source_availability import classify, extended_path


class CampaignCheckpointTest(unittest.TestCase):
    def test_launch_before_first_arm_and_abrupt_stop_retains_last_observation(self):
        with tempfile.TemporaryDirectory() as work:
            path = Path(work)
            now = [0]
            summary = {"schema": 1, "status": "in_progress", "trials": []}
            checkpoint = batches.CampaignCheckpoint(path, summary, lambda: now[0])
            self.assertEqual("in_progress", json.loads((path / "summary.json").read_text())["status"])
            checkpoint.phase("INITIAL_INTEGRITY")
            now[0] = 2
            record = ("SLIMDEO_PROGRESS row=1 state=RUNNING stage=CORPUS_FINGERPRINT "
                      "attempt=- fraction=0.1000 bytes=10 total=100 average_bps=5 elapsed_ms=2000")
            checkpoint.progress(record)
            checkpoint.progress("private C:\\Users\\sample.mov")
            data = json.loads((path / "checkpoint.json").read_text())
            self.assertEqual("RUNNING", data["state"])
            self.assertEqual(record, data["last_progress"])
            self.assertNotIn("sample.mov", str(data))
            self.assertFalse((path / "checkpoint.tmp.json").exists())
            summary["status"] = "incomplete"
            checkpoint.finish(summary, "CANCELLED")
            self.assertEqual("CANCELLED", json.loads((path / "checkpoint.json").read_text())["state"])
            self.assertEqual("CANCELLED", json.loads((path / "summary.json").read_text())["termination"])

    def test_purpose_transition_and_fallback_are_bounded_anonymous_observations(self):
        with tempfile.TemporaryDirectory() as work:
            path = Path(work)
            checkpoint = batches.CampaignCheckpoint(path, {"schema": 1, "status": "in_progress"}, lambda: 0)
            base = ("SLIMDEO_PROGRESS row=1 state=RUNNING stage=PUBLISHING attempt=1 "
                    "fraction=0.1000 bytes=10 total=100 average_bps=5 elapsed_ms=2000")
            checkpoint.progress(base + " read_purpose=CANDIDATE")
            checkpoint.progress(base + " read_purpose=SOURCE")
            checkpoint.progress(base + " read_purpose=private.mov")
            data = json.loads((path / "checkpoint.json").read_text())
            self.assertTrue(data["last_progress"].endswith("read_purpose=SOURCE"))
            checkpoint.cpu_fallback(["ENCODER_NOT_IN_BUILD", "BELOW_QUALITY_TARGET", "private.mov"])
            checkpoint.phase("ARM", "software")
            data = json.loads((path / "checkpoint.json").read_text())
            self.assertEqual({"ENCODER_NOT_IN_BUILD": 1, "BELOW_QUALITY_TARGET": 1, "HARDWARE_NOT_PUBLISHED": 1},
                             data["last_cpu_fallback"]["reason_counts"])
            self.assertNotIn("private.mov", str(data))

    def test_partial_arm_persists_without_fabricating_pair(self):
        with tempfile.TemporaryDirectory() as work:
            path = Path(work)
            summary = {"schema": 1, "status": "in_progress", "trials": []}
            checkpoint = batches.CampaignCheckpoint(path, summary)
            checkpoint.phase("ARM", "cpu")
            checkpoint.arm_completed("cpu", {"status": "complete", "rows": []})
            checkpoint.phase("ARM", "amf")
            snapshot = json.loads((path / "summary.json").read_text())
            self.assertEqual([], snapshot["trials"])
            self.assertEqual("cpu", snapshot["last_completed_arm"]["arm"])
            summary["status"] = "incomplete"
            checkpoint.finish(summary, "FAILED", "SOURCE_DOWNLOAD_REQUIRED")
            self.assertEqual("SOURCE_DOWNLOAD_REQUIRED", json.loads((path / "summary.json").read_text())["termination_reason"])

    def test_atomic_replacement_failure_retains_previous_valid_record(self):
        with tempfile.TemporaryDirectory() as work:
            path = Path(work) / "checkpoint.json"
            batches.atomic_json(path, {"state": "RUNNING"})
            with patch.object(Path, "replace", side_effect=OSError("interrupted replacement")):
                with self.assertRaises(OSError):
                    batches.atomic_json(path, {"state": "CANCELLED"})
            self.assertEqual({"state": "RUNNING"}, json.loads(path.read_text()))

    def test_real_cli_failure_before_first_pair_keeps_anonymous_summary(self):
        with tempfile.TemporaryDirectory() as work:
            path = Path(work) / "run"
            result = subprocess.run([sys.executable, str(batches.HERE / "compare_batches.py"),
                                     str(path), "--corpus", str(Path(work) / "private-missing.tsv")],
                                    capture_output=True, timeout=20)
            self.assertNotEqual(0, result.returncode)
            summary = json.loads((path / "summary.json").read_text())
            checkpoint = json.loads((path / "checkpoint.json").read_text())
            self.assertEqual("FAILED", summary["termination"])
            self.assertEqual([], summary["pairs"])
            self.assertEqual("MANIFEST", checkpoint["phase"])
            self.assertNotIn("private-missing", str(summary) + str(checkpoint))

    @unittest.skipUnless(os.name == "posix", "POSIX controlled blocked manifest")
    def test_external_interrupt_before_first_pair(self):
        with tempfile.TemporaryDirectory() as work:
            folder = Path(work)
            manifest = folder / "manifest.tsv"
            os.mkfifo(manifest)
            path = folder / "run"
            with subprocess.Popen([sys.executable, str(batches.HERE / "compare_batches.py"),
                                   str(path), "--corpus", str(manifest)],
                                  stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL) as proc:
                try:
                    deadline = time.monotonic() + 10
                    while time.monotonic() < deadline:
                        report = path / "checkpoint.json"
                        if report.exists() and json.loads(report.read_text())["phase"] == "MANIFEST":
                            break
                        time.sleep(0.01)
                    else:
                        self.fail("No initial checkpoint before blocked manifest")
                    proc.send_signal(signal.SIGINT)
                    self.assertNotEqual(0, proc.wait(timeout=10))
                    self.assertEqual("CANCELLED", json.loads((path / "checkpoint.json").read_text())["state"])
                    self.assertEqual([], json.loads((path / "summary.json").read_text())["pairs"])
                finally:
                    if proc.poll() is None:
                        proc.kill()
                        proc.wait()

    def test_windows_flag_parity_and_unknown_refused_before_hash_open(self):
        self.assertEqual("LOCAL_CLOUD_FILE", classify(0x400, 0x9000f01a))
        self.assertEqual("DOWNLOAD_REQUIRED", classify(0x400 | 0x40000, 0x9000001a))
        self.assertEqual("OTHER", classify(0x40000, 0))
        self.assertEqual("DOWNLOAD_REQUIRED", classify(0x400000, 0))
        self.assertEqual("OTHER", classify(0x10 | 0x1000, 0))
        self.assertEqual("\\\\?\\UNC\\server\\file", extended_path("\\\\server\\file"))
        case = batches.Case("id", "group", Path("private"), "profile", "reserve")
        for status in ("DOWNLOAD_REQUIRED", "UNKNOWN"):
            with patch.object(batches, "windows_status", return_value=status), patch.object(Path, "open") as opening:
                with self.assertRaises(batches.SourceAvailabilityError):
                    source_digests([case])
                opening.assert_not_called()


if __name__ == "__main__":
    unittest.main()
