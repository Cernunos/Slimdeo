# SPDX-License-Identifier: AGPL-3.0-only

import hashlib
import os
from pathlib import Path
import shutil
import stat
import subprocess
import tempfile
import unittest
from zipfile import ZipFile

from package import copy_media_bundle, source_revision, validate_application_jar


class ApplicationJarTest(unittest.TestCase):
    LAUNCHER = "cernunos/slimdeo/bootstrap/SlimdeoLauncher.class"

    def write_jar(self, names):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        path = Path(work.name) / "slimdeo.jar"
        with ZipFile(path, "w") as jar:
            for name in names:
                jar.writestr(name, b"")
        return path

    def test_application_jar_accepts_the_launcher_and_application_classes(self):
        path = self.write_jar([self.LAUNCHER, "cernunos/slimdeo/domain/Video.class", "i18n/messages.properties"])
        validate_application_jar(path)

    def test_application_jar_rejects_a_missing_launcher(self):
        path = self.write_jar(["cernunos/slimdeo/bootstrap/SlimdeoApplication.class"])
        with self.assertRaisesRegex(ValueError, "is missing cernunos.slimdeo.bootstrap.SlimdeoLauncher"):
            validate_application_jar(path)

    def test_application_jar_rejects_classes_left_over_from_an_older_build(self):
        path = self.write_jar([self.LAUNCHER, "old/package/SlimdeoLauncher.class"])
        with self.assertRaisesRegex(ValueError, "contains a class outside cernunos.slimdeo"):
            validate_application_jar(path)


class SourceRevisionTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.root = Path(work.name)

    def git(self, *args):
        return subprocess.run(["git", *args], cwd=self.root, check=True, capture_output=True, text=True).stdout.strip()

    def test_building_from_an_export_requires_the_full_revision(self):
        with self.assertRaisesRegex(ValueError, "Give --source-revision"):
            source_revision(None, self.root)
        with self.assertRaisesRegex(ValueError, "complete hexadecimal Git source revision"):
            source_revision("1234567", self.root)
        self.assertEqual("a" * 40, source_revision("a" * 40, self.root))

    @unittest.skipUnless(shutil.which("git"), "Checking a Git checkout requires Git")
    def test_checkout_matches_the_claimed_revision_and_rejects_modified_sources(self):
        self.git("init")
        self.git("-c", "user.name=Slimdeo Fixture", "-c", "user.email=fixture@example.invalid",
                 "-c", "commit.gpgsign=false", "commit", "--allow-empty", "-m", "Test snapshot")
        head = self.git("rev-parse", "HEAD")
        self.assertEqual(head, source_revision(None, self.root))
        self.assertEqual(head, source_revision(head, self.root))
        with self.assertRaisesRegex(ValueError, "does not match the Git checkout HEAD"):
            source_revision("0" * len(head), self.root)
        (self.root / "Untracked.java").touch()
        with self.assertRaisesRegex(ValueError, "clean Git checkout"):
            source_revision(head, self.root)


class MediaBundlePermissionsTest(unittest.TestCase):
    @unittest.skipUnless(os.name == "posix", "Linux packaging requires POSIX file modes")
    def test_artifact_copy_makes_only_the_private_executables_launchable(self):
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            payload = root / "payload"
            media = root / "media"
            (payload / "LICENSES").mkdir(parents=True)
            files = ("ffmpeg", "ffprobe", "BUILD-INFO.txt", "libavutil.so.60", "LICENSES/NOTICE.txt")
            checksums = []
            for name in files:
                path = payload / name
                content = name.encode("utf-8")
                path.write_bytes(content)
                path.chmod(0o644)
                checksums.append(f"{hashlib.sha256(content).hexdigest()}  {name}\n")
            (payload / "SHA256SUMS").write_text("".join(checksums), encoding="utf-8")

            copy_media_bundle("Linux", payload, media)

            for name in files:
                expected_mode = 0o755 if name in ("ffmpeg", "ffprobe") else 0o644
                self.assertEqual(expected_mode, stat.S_IMODE((media / name).stat().st_mode), name)
                self.assertEqual(0o644, stat.S_IMODE((payload / name).stat().st_mode), name)


if __name__ == "__main__":
    unittest.main()
