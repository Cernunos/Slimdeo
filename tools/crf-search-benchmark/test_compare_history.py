#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

from itertools import permutations
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from contextlib import redirect_stdout
from io import StringIO
import hashlib

from compare_batches import BenchError, Case
from compare_history import (ADVICE_COLUMNS, STRATEGIES, parse_advice, partition, read_chronology,
                             timing_summary, trial_order, source_digests)


def source(identity, group, cohort):
    return Case(identity, group, Path(identity), "test-profile", cohort)


def sampled(identity, crfs):
    return {"id": identity, "excerpt_attempts": len(crfs),
            "attempts": [{"crf": crf, "scope": "EXCERPTS", "outcome": "PASSED"} for crf in crfs]}


class CompareHistoryTest(unittest.TestCase):
    def test_corpus_fingerprint_reads_existing_bytes_and_never_prints_paths_or_hashes(self):
        with TemporaryDirectory() as work:
            path = Path(work) / "private-name.mp4"
            content = b"video" * 100_000
            path.write_bytes(content)
            case = Case("one", "group", path, "profile", "reserve")
            output = StringIO()
            with redirect_stdout(output):
                result = source_digests([case])
            self.assertEqual(hashlib.sha256(content).digest(), result["one"])
            self.assertIn(f"{len(content)}/{len(content)} bytes read", output.getvalue())
            self.assertNotIn(path.name, output.getvalue())
            self.assertNotIn(result["one"].hex(), output.getvalue())

    def test_orders_balance_position_and_predecessors(self):
        for scenario in range(6):
            orders = [trial_order(scenario, repeat) for repeat in range(6)]
            self.assertEqual(set(permutations(STRATEGIES)), set(orders))
            for position in range(3):
                self.assertEqual(set(STRATEGIES), {trial_order(scenario, repeat)[position] for repeat in range(3)})

    def test_requires_strictly_older_groups(self):
        old = source("old", "group-a", "history")
        new = source("new", "group-b", "reserve")
        self.assertEqual(([old], [new]), partition([old, new], {"group-a": 1, "group-b": 2}))
        for ranks in ({"group-a": 2, "group-b": 2}, {"group-a": 3, "group-b": 2}, {"group-a": 1}):
            with self.assertRaises(BenchError):
                partition([old, new], ranks)

    def test_chronology_has_only_one_rank_per_group(self):
        with TemporaryDirectory() as work:
            path = Path(work) / "chronology.tsv"
            path.write_text("group\tcapture_order\nold\t1\nnew\t2\n", encoding="utf-8")
            self.assertEqual({"old": 1, "new": 2}, read_chronology(path))
            path.write_text("group\tcapture_order\nold\t1\nold\t2\n", encoding="utf-8")
            with self.assertRaises(BenchError):
                read_chronology(path)

    def test_ready_receipt_must_be_an_actual_probe(self):
        with TemporaryDirectory() as work:
            path = Path(work) / "advice.tsv"
            path.write_text("\t".join(ADVICE_COLUMNS) + "\nknown\tADVISED\t2\t27\ttrue\t1.5\n",
                            encoding="utf-8")
            files = [sampled("known", [38, 32, 27]), sampled("prefix", [38, 32])]
            known, prefix = parse_advice(path, files)
            self.assertTrue(known["available"])
            self.assertTrue(known["used"])
            self.assertTrue(known["probe_passed"])
            self.assertFalse(prefix["requested"])
            with self.assertRaises(BenchError):
                parse_advice(path, [sampled("known", [38, 32, 26])])

    def test_distinguishes_no_advice_from_missing_receipt(self):
        with TemporaryDirectory() as work:
            path = Path(work) / "missing.tsv"
            self.assertEqual("NOT_REQUESTED", parse_advice(path, [sampled("prefix", [38])])[0]["reason"])
            with self.assertRaises(BenchError):
                parse_advice(path, [sampled("tail", [38, 32, 26])])

    def test_repetitions_do_not_increase_independent_p90_sample(self):
        repeated = [{"kind": "individual", "ids": ["same"], "duration": n} for n in range(10)]
        metric = lambda row: row["duration"]
        result = timing_summary(repeated, metric, {"same": "group"})
        self.assertEqual(4.5, result["median"])
        self.assertIsNone(result["p90"])
        self.assertEqual(1, result["independent_groups"])


if __name__ == "__main__":
    unittest.main()
