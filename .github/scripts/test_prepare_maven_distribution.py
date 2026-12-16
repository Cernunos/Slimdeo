# SPDX-License-Identifier: AGPL-3.0-only

import hashlib
import importlib.util
import io
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock
from urllib.error import HTTPError
from zipfile import ZipFile

spec = importlib.util.spec_from_file_location(
    "prepare_maven_distribution", Path(__file__).with_name("prepare-maven-distribution.py"))
distribution = importlib.util.module_from_spec(spec)
spec.loader.exec_module(distribution)


class MavenDistributionTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.url = distribution.PRIMARY + "org/apache/maven/apache-maven/3.10.3/apache-maven-3.10.3-bin.zip"
        self.name = "apache-maven-3.10.3"
        self.archive = self.root / "archive.zip"
        with ZipFile(self.archive, "w") as archive:
            for name in ("mvn", "mvn.cmd", "mvnDebug", "mvnyjp"):
                archive.writestr(f"{self.name}/bin/{name}", "test launcher\n")
        self.payload = self.archive.read_bytes()
        self.digest = hashlib.sha256(self.payload).hexdigest()

    def test_both_wrapper_cache_layouts(self):
        home = self.root / "home"
        for host, key in (("Linux", "13a69af3"), ("Windows", hashlib.sha256(self.url.encode()).hexdigest())):
            distribution.install(self.archive, home, self.url, self.digest, host)
            target = home / "wrapper/dists" / self.name / key
            self.assertTrue((target / "bin/mvn").is_file())
            self.assertTrue((target / "bin/mvn.cmd").is_file())
            if host == "Linux" and os.name != "nt":
                self.assertEqual(0o755, (target / "bin/mvn").stat().st_mode & 0o777)

    def test_invalid_archive_never_creates_cache(self):
        home = self.root / "home"
        with self.assertRaisesRegex(ValueError, "SHA-256 mismatch"):
            distribution.install(self.archive, home, self.url, "0" * 64, "Linux")
        self.assertFalse(home.exists())

    def test_warm_cache_is_not_silently_trusted(self):
        home = self.root / "home"
        distribution.install(self.archive, home, self.url, self.digest, "Windows")
        with self.assertRaisesRegex(ValueError, "fresh isolated"):
            distribution.install(self.archive, home, self.url, self.digest, "Windows")

    def test_verified_primary_download(self):
        opener = Mock(return_value=io.BytesIO(self.payload))
        output = self.root / "download.zip"
        distribution.fetch(output, self.url, self.digest, opener)
        self.assertEqual(self.payload, output.read_bytes())
        opener.assert_called_once_with(self.url, timeout=90)

    def test_only_rate_limit_uses_alternate(self):
        opener = Mock(side_effect=[HTTPError(self.url, 429, "rate limit", {}, None), io.BytesIO(self.payload)])
        output = self.root / "download.zip"
        distribution.fetch(output, self.url, self.digest, opener)
        self.assertEqual(self.payload, output.read_bytes())
        self.assertEqual(distribution.ALTERNATE + self.url.removeprefix(distribution.PRIMARY), opener.call_args.args[0])
        self.assertEqual(2, opener.call_count)

    def test_integrity_failure_has_no_fallback_or_published_archive(self):
        opener = Mock(return_value=io.BytesIO(b"invalid"))
        output = self.root / "download.zip"
        with self.assertRaisesRegex(ValueError, "SHA-256 mismatch"):
            distribution.fetch(output, self.url, self.digest, opener)
        self.assertFalse(output.exists())
        self.assertEqual(1, opener.call_count)

    def test_unclassified_download_failure_is_not_retried(self):
        opener = Mock(side_effect=HTTPError(self.url, 403, "forbidden", {}, None))
        output = self.root / "download.zip"
        with self.assertRaises(HTTPError):
            distribution.fetch(output, self.url, self.digest, opener)
        self.assertFalse(output.exists())
        self.assertEqual(1, opener.call_count)
