#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

import unittest
from contextlib import redirect_stdout
from io import BytesIO, StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import subprocess
import sys

from compare_batches import mirror_progress, wait_with_progress, BenchError, REASON_LABEL, compare_pair, label, measurement_summary, pair_order, scenarios


def published(output_bytes=50, frames=30):
    return {"id": "sample", "state": "PUBLISHED", "original_unchanged": True, "source_bytes": 100,
            "published_bytes": output_bytes, "full_vmaf": 97.0, "chroma_frames": frames,
            "chroma_min_cb_psnr": 26.0, "chroma_min_cr_psnr": 27.0, "chroma_required_psnr": 20.0,
            "attempts": [{"coverage": "FULL_FILE", "outcome": "PASSED", "frames": frames}]}


def complete(row, milliseconds):
    return {"status": "complete", "batch": {"elapsed_ms": milliseconds}, "rows": [row]}


class SearchOverlayTest(unittest.TestCase):
    def test_research_overlays_apply_to_current_production_source(self):
        benchmark = Path(__file__).resolve().parent
        with TemporaryDirectory() as work:
            subprocess.run(["git", "init", "--quiet"], cwd=work, timeout=60, check=True)
            for variant in ("adaptive", "history"):
                with self.subTest(variant=variant):
                    result = subprocess.run(
                        [sys.executable, benchmark / "adaptive/prepare.py", "--output", Path(work) / variant,
                         "--patch", benchmark / variant / "Av1SettingSearch.patch"],
                        capture_output=True, encoding="utf-8", timeout=60, check=False,
                    )
                    self.assertEqual(0, result.returncode, result.stderr)
                    self.assertTrue(Path(result.stdout.strip()).is_file())


class CompareBatchesTest(unittest.TestCase):
    def test_reads_structured_failure_codes_without_accepting_paths(self):
        self.assertEqual("FAILURE:SAMPLING:PROCESSING", label("FAILURE:SAMPLING:PROCESSING", REASON_LABEL))
        with self.assertRaises(BenchError):
            label(r"C:\Users\private.mp4", REASON_LABEL)

    def test_orders_reverse_between_repeats_and_scenarios(self):
        baseline_first = ("baseline", "adaptive")
        for scenario, repeat in ((0, 0), (1, 1), (2, 0), (3, 5)):
            self.assertEqual(baseline_first, pair_order(scenario, repeat))
            self.assertEqual(baseline_first[::-1], pair_order(scenario, repeat + 1))
        self.assertEqual(
            [("individual", ("one",), 95), ("individual", ("two",), 95), ("mixed_batch", ("one", "two"), 95)],
            list(scenarios(["one", "two"], [95], mixed_batch=True)),
        )

    def test_faster_run_may_have_a_lost_publication(self):
        rejected = {**published(), "state": "REJECTED", "published_bytes": None}
        result = compare_pair(complete(published(), 100), complete(rejected, 60), 95)
        self.assertEqual(40, result["wall_saved_percent"])
        self.assertEqual(1, result["lost_publications"])
        self.assertEqual(0, result["invariant_violations"])

    def test_faster_run_may_publish_some_files_larger(self):
        result = compare_pair(complete(published(50), 100), complete(published(65), 60), 95)
        self.assertEqual(1, result["larger_outputs"])
        self.assertEqual(15, result["extra_output_bytes"])
        self.assertEqual(0, result["lost_publications"])

    def test_keeps_measured_gain_and_same_output_without_guardrail_violation(self):
        result = compare_pair(complete(published(), 100), complete(published(), 70), 95)
        self.assertEqual(30, result["wall_saved_ms"])
        self.assertEqual(30, result["wall_saved_percent"])
        self.assertEqual(0, result["invariant_violations"])
        self.assertEqual(0, result["extra_output_bytes"])

    def test_checks_every_published_candidate_against_quality_and_integrity(self):
        changed = {**published(100, 25), "original_unchanged": False, "full_vmaf": 94,
                   "chroma_min_cr_psnr": 19}
        result = compare_pair(complete(published(), 100), complete(changed, 100), 95)
        self.assertEqual({"source_identity", "publication_quality", "publication_size", "publication_chroma",
                          "different_measurement_coverage"}, set(result["rows"][0]["issues"]["adaptive"]))

    def test_incomplete_pairs_have_no_speed_estimate(self):
        missing = {"status": "timeout"}
        result = compare_pair(complete(published(), 100), missing, 95)
        self.assertEqual([], result["rows"])
        self.assertIsNone(result["wall_saved_percent"])

    def test_chroma_and_vmaf_must_cover_the_same_frames(self):
        partial = {**published(), "chroma_frames": 20}
        result = compare_pair(complete(published(), 100), complete(partial, 100), 95)
        self.assertIn("publication_chroma", result["rows"][0]["issues"]["adaptive"])

    def test_reports_nearest_rank_p90_only_with_enough_observations(self):
        self.assertIsNone(measurement_summary(range(1, 10))["p90"])
        self.assertEqual({"n": 10, "median": 5.5, "p90": 9}, measurement_summary(range(1, 11)))


class ProgressStreamTest(unittest.TestCase):
    RECORD = b"SLIMDEO_PROGRESS row=1 state=RUNNING stage=VALIDATING attempt=- fraction=0.5000 bytes=512 total=1024 average_bps=512 elapsed_ms=1000\n"

    def test_only_fixed_schema_records_are_mirrored_and_partial_line_is_retained(self):
        content = b"private C:\\home\\test.mp4\n" + self.RECORD + self.RECORD[:-1]
        reader = BytesIO(content)
        captured = StringIO()
        with redirect_stdout(captured):
            mirror_progress(reader)
        self.assertEqual(self.RECORD.decode(), captured.getvalue())
        self.assertEqual(len(content) - len(self.RECORD) + 1, reader.tell())

    def test_native_launch_fields_are_allowlisted_and_old_records_still_work(self):
        record = self.RECORD.rstrip(b"\n") + b" max_attempts=3 encoder=av1_amf setting_kind=Q_INDEX setting=160\n"
        invalid = record.replace(b"av1_amf", b"C:\\private\\ffmpeg")
        captured = StringIO()
        with redirect_stdout(captured):
            mirror_progress(BytesIO(record + invalid + self.RECORD))
        self.assertEqual((record + self.RECORD).decode(), captured.getvalue())

    def test_timing_heartbeat_schema_allows_only_declared_activity(self):
        record = self.RECORD.rstrip(b"\n") + b" batch_ms=10000 row_ms=10000 stage_ms=8000 since_change_ms=500 activity=MEASURED eta_ms=2000 heartbeat=1\n"
        invalid = record.replace(b"MEASURED", b"C:\\private")
        captured = StringIO()
        with redirect_stdout(captured):
            mirror_progress(BytesIO(record + invalid + self.RECORD))
        self.assertEqual((record + self.RECORD).decode(), captured.getvalue())

    def test_pending_operation_fields_are_allowlisted_and_read_purpose_is_unchanged(self):
        from compare_batches import read_purpose
        record = self.RECORD.rstrip(b"\n") + b" batch_ms=12000 row_ms=12000 stage_ms=12000 since_change_ms=11000 activity=NO_RECENT_PROGRESS eta_ms=- heartbeat=1 read_purpose=SOURCE pending_operation=FILE_READ pending_ms=10000\n"
        invalid = record.replace(b"FILE_READ", b"C:\\private")
        missing_duration = record.replace(b" pending_ms=10000", b"")
        captured = StringIO()
        with redirect_stdout(captured):
            measured = record.replace(b"NO_RECENT_PROGRESS", b"MEASURED")
            terminal = record.replace(b"state=RUNNING", b"state=FAILED")
            mirror_progress(BytesIO(record + invalid + missing_duration + measured + terminal + self.RECORD))
        self.assertEqual((record + self.RECORD).decode(), captured.getvalue())
        self.assertEqual("SOURCE", read_purpose(record.decode().strip()))

    def test_wait_mirrors_records_written_by_a_real_process(self):
        with TemporaryDirectory() as work:
            path = Path(work) / "run.log"
            captured = StringIO()
            with path.open("wb") as writer, redirect_stdout(captured):
                command = [sys.executable, "-c", "import sys; sys.stdout.buffer.write(" + repr(self.RECORD) + ")"]
                with subprocess.Popen(command, stdout=writer, stderr=subprocess.STDOUT) as process:
                    self.assertEqual(0, wait_with_progress(process, path, 10))
            self.assertEqual(self.RECORD.decode(), captured.getvalue())


if __name__ == "__main__":
    unittest.main()
