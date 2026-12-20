# SPDX-License-Identifier: AGPL-3.0-only

import os
from decimal import Decimal
from pathlib import Path
import subprocess
import sys
import tempfile
import time
import unittest

from windows.process_job import GATED_LAUNCHER, INTERRUPTED, WindowsProcessJob


class PublicationRefusalsTest(unittest.TestCase):
    def test_size_refusal_remains_evidenced_when_a_later_attempt_misses_quality(self):
        from qualify import refusal_evidence
        with tempfile.TemporaryDirectory() as work:
            state = Path(work)
            self.write_attempt(state / "attempt-1.properties", "96", 1_200, "NO_SIZE_GAIN")
            self.write_attempt(state / "attempt-2.properties", "94.96", 900, "BELOW_QUALITY_TARGET")
            self.assertEqual([("NO_SIZE_GAIN", Decimal(96), 1_200),
                              ("BELOW_QUALITY_TARGET", Decimal("94.96"), 900)],
                             refusal_evidence(state, 95, 1_000))

    def test_eligible_measurement_cannot_count_as_a_refusal(self):
        from qualify import refusal_evidence
        with tempfile.TemporaryDirectory() as work:
            state = Path(work)
            self.write_attempt(state / "attempt-1.properties", "95", 900, "NO_SIZE_GAIN")
            with self.assertRaisesRegex(RuntimeError, "contradicts the measured quality or size"):
                refusal_evidence(state, 95, 1_000)

    @staticmethod
    def write_attempt(path, score, candidate, reason):
        path.write_text(f"scope=FULL_FILE\nvmaf_coverage=FULL_FILE\noutcome=REJECTED\ntarget_vmaf=95\n"
                        f"vmaf_score={score}\nmeasured_source_bytes=1000\ncandidate_bytes={candidate}\n"
                        f"outcome_code={reason}\n", encoding="utf-8")


class GatedLauncherTest(unittest.TestCase):
    def launch(self, receipt):
        return subprocess.Popen(
            (sys.executable, "-I", "-c", GATED_LAUNCHER, sys.executable, "-I", "-c",
             "from pathlib import Path; import sys; Path(sys.argv[1]).write_text('launched')", str(receipt)),
            stdin=subprocess.PIPE)

    def test_closed_gate_does_not_launch_application(self):
        with tempfile.TemporaryDirectory() as work:
            receipt = Path(work) / "receipt"
            with self.launch(receipt) as process:
                process.stdin.close()
                self.assertEqual(126, process.wait(timeout=15))
                self.assertFalse(receipt.exists())

    def test_open_gate_launches_application(self):
        with tempfile.TemporaryDirectory() as work:
            receipt = Path(work) / "receipt"
            with self.launch(receipt) as process:
                self.assertFalse(receipt.exists())
                process.stdin.write(b"1")
                process.stdin.close()
                self.assertEqual(0, process.wait(timeout=15))
                self.assertEqual("launched", receipt.read_text())


@unittest.skipUnless(os.name == "posix", "Requires POSIX process groups")
class PosixInterruptionTest(unittest.TestCase):
    def test_isolated_process_exits_with_sigkill(self):
        from qualify import stop_launched_conversion
        import signal
        with subprocess.Popen((sys.executable, "-I", "-c", "import time; time.sleep(120)"),
                              start_new_session=True) as process:
            try:
                stop_launched_conversion(process)
                self.assertEqual(-signal.SIGKILL, process.returncode)
            finally:
                if process.poll() is None:
                    process.kill()

@unittest.skipUnless(os.name == "nt", "Requires native Windows job objects")
class WindowsProcessJobTest(unittest.TestCase):
    def test_job_terminates_running_child_tree_and_checks_exit_code(self):
        with tempfile.TemporaryDirectory() as work, WindowsProcessJob() as job:
            receipt = Path(work) / "started"
            code = ("import subprocess, sys; from pathlib import Path; "
                    "child = subprocess.Popen([sys.executable, '-I', '-c', 'import time; time.sleep(120)']); "
                    "Path(sys.argv[1]).write_text(str(child.pid)); child.wait()")
            process = job.start((sys.executable, "-I", "-c", code, receipt))
            deadline = time.monotonic() + 15
            while not receipt.exists() and time.monotonic() < deadline:
                time.sleep(0.01)
            self.assertTrue(receipt.exists())
            self.assertGreaterEqual(job.active_processes(), 3)
            job.stop(process)
            self.assertEqual(INTERRUPTED, process.returncode)
            self.assertEqual(0, job.active_processes())

    def test_job_context_cleans_up_if_the_qualification_fails(self):
        with self.assertRaisesRegex(RuntimeError, "test failure"):
            with WindowsProcessJob() as job:
                process = job.start((sys.executable, "-I", "-c", "import time; time.sleep(120)"))
                raise RuntimeError("test failure")
        self.assertEqual(INTERRUPTED, process.wait(timeout=15))

    def test_normal_exit_cannot_be_accepted_as_interruption(self):
        with WindowsProcessJob() as job:
            process = job.start((sys.executable, "-I", "-c", "pass"))
            self.assertEqual(0, process.wait(timeout=15))
            with self.assertRaisesRegex(RuntimeError, "exited before interruption"):
                job.stop(process)


if __name__ == "__main__":
    unittest.main()
