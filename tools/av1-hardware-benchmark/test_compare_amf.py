# SPDX-License-Identifier: AGPL-3.0-only

import subprocess
from pathlib import Path
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import compare_amf as amf


def native_result(text, code=0):
    return subprocess.CompletedProcess([], code, text)


ENCODERS = native_result(" V..... av1_amf AMD\n")


class OverlayTest(unittest.TestCase):
    def test_patch_applies_to_crlf_inputs_inside_a_git_checkout(self):
        with TemporaryDirectory() as work:
            root = Path(work)
            subprocess.run(["git", "init", "--quiet"], cwd=root, check=True, timeout=30)
            source = root / "Source.java"
            change = root / "trial.patch"
            source.write_bytes((amf.ROOT / amf.SOURCE).read_text(encoding="utf-8").replace("\n", "\r\n").encode("utf-8"))
            change.write_bytes((amf.HERE / "FfmpegAv1Encoder.patch").read_text(encoding="utf-8").replace("\n", "\r\n").encode("utf-8"))
            original = source.read_bytes()
            generated = amf.create_overlay(source, change, root / "overlay")
            result = generated.read_bytes()
            self.assertIn(b"return AmfTrial.recipe(source);", result)
            self.assertIn(b"command = AmfTrial.encodingCommand(command);", result)
            self.assertEqual(original, source.read_bytes())


class EngineIdentityTest(unittest.TestCase):
    def test_prepared_identity_does_not_require_git(self):
        with TemporaryDirectory() as work:
            path = Path(work)
            (path / "revision.json").write_text('{"revision":"' + 'a' * 40 + '"}', encoding="utf-8")
            with patch.object(amf.subprocess, "check_output") as git:
                self.assertEqual({"revision": "a" * 40, "prepared": True}, amf.engine_identity(path))
                git.assert_not_called()

    @patch.object(amf.subprocess, "check_output", side_effect=["a" * 40 + "\n", b" M private-name.py\n"])
    def test_engine_identity_does_not_export_worktree_paths(self, output):
        self.assertEqual({"revision": "a" * 40, "tracked_worktree_clean": False}, amf.engine_identity())


class CapabilityTest(unittest.TestCase):
    args = SimpleNamespace(driver_version="32.0.1.2", adapter=2, expected_gpu=None)

    @patch.object(amf, "native", return_value=native_result(" V..... libsvtav1 SVT\n"))
    def test_encoder_absent(self, native):
        self.assertEqual("ENCODER_NOT_IN_BUILD", amf.capability(self.args)["status"])
        native.assert_called_once()

    @patch.object(amf.platform, "system", return_value="Linux")
    @patch.object(amf, "native", side_effect=[ENCODERS, native_result("Runtime unavailable", 1)])
    def test_encoder_present_without_windows_device(self, native, system):
        result = amf.capability(self.args)
        self.assertEqual("WINDOWS_DEVICE_UNAVAILABLE", result["status"])
        self.assertEqual("FAILED", result["native_session"])
        self.assertEqual(2, native.call_count)

    @patch.object(amf.platform, "system", return_value="Windows")
    @patch.object(amf, "native", side_effect=[ENCODERS, native_result("Failed to create Direct3D device", 1)])
    def test_device_open_failure(self, native, system):
        self.assertEqual("DEVICE_OPEN_FAILED", amf.capability(self.args)["status"])

    @patch.object(amf.platform, "system", return_value="Windows")
    @patch.object(amf, "native", side_effect=[ENCODERS, native_result("Using device 10de:1234 (Other GPU).")])
    def test_wrong_adapter(self, native, system):
        self.assertEqual("ADAPTER_NOT_AMD", amf.capability(self.args)["status"])

    @patch.object(amf.platform, "system", return_value="Windows")
    @patch.object(amf, "native", side_effect=[ENCODERS, native_result("Using device 1002:744c (AMD Radeon RX 7900 XTX).")])
    @patch.object(amf, "driver_inventory", return_value=[
        {"Name": "AMD Radeon RX 7900 XTX", "DriverVersion": "32.0.1.3"}])
    def test_driver_update_requires_new_confirmation(self, inventory, native, system):
        self.assertEqual("DRIVER_UNCONFIRMED", amf.capability(self.args)["status"])

    @patch.object(amf.platform, "system", return_value="Windows")
    @patch.object(amf, "native", side_effect=[ENCODERS, native_result("Using device 1002:744c (AMD Radeon RX 7900 XTX).")])
    @patch.object(amf, "driver_inventory", return_value=[
        {"Name": "Other GPU", "DriverVersion": "1"}, {"Name": "AMD Radeon RX 7900 XTX", "DriverVersion": "32.0.1.2"}])
    def test_device_open_is_not_a_verified_encode(self, inventory, native, system):
        result = amf.capability(self.args)
        self.assertEqual("DEVICE_OPENED", result["status"])
        self.assertEqual(2, result["adapter_count"])
        self.assertIn("d3d11va=slimdeo:2", native.call_args.args[1])
        self.assertFalse(amf.hardware_allowed([]))


class RoutingTest(unittest.TestCase):
    @staticmethod
    def cases():
        return [SimpleNamespace(id="clip"), SimpleNamespace(id="sony")]

    @patch.object(amf, "profile", side_effect=["ELIGIBLE", "PROFILE_OUTSIDE_TRIAL"])
    def test_fallback_diagnostic_is_recorded_before_software_arm(self, profile):
        seen = []
        checkpoint = SimpleNamespace(cpu_fallback=lambda reasons: seen.append(list(reasons)))
        args = SimpleNamespace(checkpoint=checkpoint)
        with TemporaryDirectory() as work, patch.object(amf, "arm") as arm:
            def software(*unused):
                self.assertEqual([["ENCODER_NOT_IN_BUILD", "PROFILE_OUTSIDE_TRIAL"]], seen)
                return {"status": "complete", "rows": [{"id": "clip"}, {"id": "sony"}]}
            arm.side_effect = software
            result = amf.candidate(args, {"amf": "overlay"}, Path(work) / "candidate",
                                   self.cases(), "ENCODER_NOT_IN_BUILD")
        self.assertEqual("complete", result["status"])

    @patch.object(amf, "profile", side_effect=["ELIGIBLE", "PROFILE_OUTSIDE_TRIAL"])
    @patch.object(amf, "arm", return_value={"status": "complete", "rows": [{"id": "clip"}, {"id": "sony"}]})
    def test_cpu_fallback_is_one_batch(self, arm, profile):
        with TemporaryDirectory() as work:
            result = amf.candidate(None, {"amf": "overlay"}, Path(work) / "candidate",
                                   self.cases(), "ENCODER_NOT_IN_BUILD")
        self.assertEqual("complete", result["status"])
        self.assertEqual({"clip": "ENCODER_NOT_IN_BUILD", "sony": "PROFILE_OUTSIDE_TRIAL"}, result["fallback_reasons"])
        arm.assert_called_once()
        self.assertEqual(self.cases(), arm.call_args.args[3])

    @patch.object(amf, "profile", side_effect=["ELIGIBLE", "PROFILE_OUTSIDE_TRIAL"])
    @patch.object(amf, "arm", return_value={"status": "timeout"})
    def test_interrupted_hardware_does_not_start_fallback(self, arm, profile):
        with TemporaryDirectory() as work:
            result = amf.candidate(None, {"amf": "overlay"}, Path(work) / "candidate", self.cases(), "PROVEN")
        self.assertEqual("incomplete", result["status"])
        self.assertIsNone(result["fallback"])
        arm.assert_called_once()

    @patch.object(amf, "profile", side_effect=["ELIGIBLE", "PROFILE_OUTSIDE_TRIAL"])
    @patch.object(amf, "arm", side_effect=[
        {"status": "complete", "rows": [{"id": "clip", "state": "FAILED", "original_unchanged": True,
                                         "published_bytes": 0, "reason": "FAILURE:SAMPLING:PROCESSING"}]},
        {"status": "complete", "rows": [{"id": "clip"}, {"id": "sony"}]}])
    def test_failed_encoding_restarts_on_cpu_without_mixing_settings(self, arm, profile):
        with TemporaryDirectory() as work:
            result = amf.candidate(None, {"amf": "overlay"}, Path(work) / "candidate", self.cases(), "PROVEN")
        self.assertEqual("complete", result["status"])
        self.assertEqual("FAILURE:SAMPLING:PROCESSING", result["fallback_reasons"]["clip"])
        self.assertEqual(self.cases(), arm.call_args.args[3])

    def test_source_destination_and_timeout_failures_are_not_retried(self):
        for reason in ("SOURCE_CHANGED", "INSUFFICIENT_SPACE", "FAILURE:PUBLISHING:PROCESSING",
                       "FAILURE:SAMPLING:TIMEOUT"):
            self.assertFalse(amf.retryable({"state": "FAILED", "reason": reason,
                                          "published_bytes": 0, "original_unchanged": True}))

    def test_receipt_translates_slots_to_native_q_indices(self):
        value = {"rows": [{"crf": 40, "attempts": [{"crf": 48}]}],
                 "diagnostic": {"rows": [{"result": {"crf": 40}}]}}
        amf.translate_settings(value, {40: 160, 48: 192})
        self.assertEqual({"rows": [{"amf_q_index": 160, "attempts": [{"amf_q_index": 192}]}],
                          "diagnostic": {"rows": [{"result": {"amf_q_index": 160}}],
                                         "experimental_encoder": "AMF_CQP"}}, value)


if __name__ == "__main__":
    unittest.main()
