# SPDX-License-Identifier: AGPL-3.0-only

import importlib.util
import re
import tempfile
import shutil
from pathlib import Path
import unittest
from unittest.mock import Mock

spec = importlib.util.spec_from_file_location(
    "prepare_maven_package", Path(__file__).with_name("prepare-maven-package.py"))
preflight = importlib.util.module_from_spec(spec)
spec.loader.exec_module(preflight)

MISSING = ("[ERROR] Plugin org.apache.maven.plugins:maven-dependency-plugin:3.9.0 "
           "could not be resolved: Cannot access central in offline mode and the artifact has not been downloaded.")
RATE_LIMIT = ("[ERROR] Plugin org.apache.maven.plugins:maven-dependency-plugin:3.9.0 "
              "could not be resolved: Could not transfer artifact from/to central "
              "(https://repo.maven.apache.org/maven2): HTTP Status: 429")
COMPILE_ERROR = "[ERROR] COMPILATION ERROR"


class MavenPackagingPreflightTest(unittest.TestCase):
    def assert_prepare(self, results, expected, host="Linux", **kwargs):
        run = Mock(side_effect=results)
        self.assertEqual(expected, preflight.prepare(host, run, **kwargs))
        for call in run.call_args_list:
            self.assertIn("--strict-checksums", call.args[0])
            self.assertTrue("package" in call.args[0]
                            or any(arg.endswith(":get") for arg in call.args[0]))
        self.assertEqual(len(results), run.call_count)
        return [call.args[0] for call in run.call_args_list]

    def test_warm_cache_is_offline_only(self):
        calls = self.assert_prepare([(0, "")], 0)
        self.assertIn("--offline", calls[0])

    def test_cold_cache_resolves_on_primary(self):
        calls = self.assert_prepare([(1, MISSING), (0, ""), (0, "")], 0)
        self.assertIn("--offline", calls[0])
        self.assertNotIn("--offline", calls[1])
        self.assertNotIn("--settings", calls[1])
        self.assertIn("--offline", calls[2])

    def test_rate_limit_uses_alternate_exactly_once(self):
        calls = self.assert_prepare([(1, MISSING), (1, RATE_LIMIT), (0, ""), (0, "")], 0)
        self.assertIn(preflight.ALTERNATE, calls[2])
        self.assertIn("--update-snapshots", calls[2])
        self.assertIn("--offline", calls[3])

    def test_successful_download_is_not_enough_if_offline_build_fails(self):
        self.assert_prepare([(1, MISSING), (0, ""), (1, MISSING)], 1)

    def test_both_endpoints_failed_is_a_real_failure(self):
        self.assert_prepare([(1, MISSING), (1, RATE_LIMIT), (2, RATE_LIMIT)], 2)

    def test_compilation_error_is_not_retried(self):
        self.assert_prepare([(1, COMPILE_ERROR)], 1)
        self.assert_prepare([(1, MISSING), (1, COMPILE_ERROR)], 1)

    def test_checksum_error_and_unrelated_429_are_not_retried(self):
        self.assert_prepare([(1, MISSING), (1, "[ERROR] Checksum validation failed")], 1)
        self.assert_prepare([(1, MISSING), (1, RATE_LIMIT + "\n[ERROR] Checksum validation failed")], 1)
        self.assert_prepare([(1, MISSING), (1, RATE_LIMIT.replace("repo.maven.apache.org", "example.org"))], 1)

    def test_seed_resolves_linux_classifiers_explicitly_and_real_test_provider(self):
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            shutil.copyfile(preflight.ROOT / "pom.xml", root / "pom.xml")
            deps = root / "target/packaging-dependencies"
            deps.mkdir(parents=True)
            version = preflight.ET.parse(root / "pom.xml").findtext(
                "m:properties/m:javafx.version", namespaces={"m": "http://maven.apache.org/POM/4.0.0"})
            modules = ["javafx-base", "javafx-controls", "javafx-graphics"]
            for module in modules:
                (deps / f"{module}-{version}-win.jar").touch()
            calls = self.assert_prepare([(0, "")] * 4, 0, "Windows", linux_seed=True, root=root)
            self.assertIn("-Dtest=JavaQualityTest", calls[0])
            self.assertNotIn("-DskipTests", calls[0])
            for module, call in zip(modules, calls[1:]):
                self.assertIn(f"-Dartifact=org.openjfx:{module}:{version}:jar:linux", call)
                self.assertIn("-Dtransitive=false", call)
                self.assertNotIn("-Djavafx.platform=linux", call)
            (deps / f"javafx-graphics-{version}-win.jar").unlink()
            with self.assertRaisesRegex(ValueError, "required JavaFX modules"):
                preflight.linux_classifier_commands("Windows", root)

    def test_offline_consumer_never_contacts_central(self):
        self.assert_prepare([(1, MISSING)], 1, offline_only=True)

    def test_windows_uses_native_wrapper(self):
        calls = self.assert_prepare([(0, "")], 0, "Windows")
        self.assertEqual(["cmd.exe", "/d", "/c", "mvnw.cmd"], calls[0][:4])


class WorkflowActionPinsTest(unittest.TestCase):
    def test_delivery_workflows_use_the_same_complete_immutable_action_pins(self):
        workflows = Path(__file__).resolve().parents[1] / "workflows"
        pins = {}
        for file in ("ci.yml", "packaging.yml", "maven-seed.yml"):
            for action, ref in re.findall(r"^\s*uses:\s+(actions/[^@\s]+)@([^\s#]+)",
                                          (workflows / file).read_text(encoding="utf-8"), re.MULTILINE):
                with self.subTest(workflow=file, action=action):
                    self.assertRegex(ref, r"^[0-9a-f]{40}$")
                    self.assertEqual(pins.setdefault(action, ref), ref)
        self.assertIn("actions/checkout", pins)
        self.assertIn("actions/setup-java", pins)
        self.assertIn("actions/upload-artifact", pins)
        self.assertIn("actions/download-artifact", pins)


if __name__ == "__main__":
    unittest.main()
