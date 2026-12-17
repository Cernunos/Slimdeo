# SPDX-License-Identifier: AGPL-3.0-only

import hashlib
import io
import json
from pathlib import Path
import tarfile
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

from qualification_bom import write_bom


class QualificationBomTest(unittest.TestCase):
    revision = "a" * 40
    version = "0.2.0"
    native_source = b"original upstream source"
    media_info = b"Components: FFmpeg 8.1.4\n\nToolchain:\nGCC 13-posix\n"

    def setUp(self):
        self.root = Path(self.enterContext(TemporaryDirectory()))
        self.image = self.root / "Slimdeo"
        self.app = self.image / "lib" / "app"
        runtime = self.image / "lib" / "runtime"
        self.sources = self.root / "sources.tar.xz"
        self.output = self.root / "sbom.cdx.json"
        self.lock = (f"ffmpeg-8.1.4.tar.xz {hashlib.sha256(self.native_source).hexdigest()} "
                     "https://ffmpeg.org/releases/ffmpeg-8.1.4.tar.xz\n").encode()
        lock_file = self.root / "sources.lock"
        lock_file.write_bytes(self.lock)
        self.enterContext(patch("qualification_bom.MEDIA_LOCK", lock_file))
        (self.app / "javafx").mkdir(parents=True)
        (self.app / "media").mkdir()
        (runtime / "lib").mkdir(parents=True)
        (self.app / "Slimdeo.cfg").write_text(f"java-options=-Dslimdeo.version={self.version}\n"
                                             f"java-options=-Dslimdeo.source.revision={self.revision}\n",
                                             encoding="utf-8")
        (self.app / "slimdeo-0.2.0.jar").write_bytes(b"packaged app")
        for module in ("base", "controls", "graphics"):
            (self.app / f"javafx-{module}-25.0.5.1.jar").write_bytes(b"metadata jar")
            (self.app / "javafx" / f"javafx-{module}-25.0.5.1-linux.jar").write_bytes(b"native jar")
        (self.app / "media" / "BUILD-INFO.txt").write_bytes(self.media_info)
        (self.app / "media" / "SHA256SUMS").write_bytes(b"media payload manifest")
        (runtime / "release").write_text('JAVA_VERSION="25.0.5.1"\nMODULES="java.base"\n', encoding="utf-8")
        (runtime / "lib" / "modules").write_bytes(b"runtime modules")

    def archive(self, source, build_info=None):
        with tarfile.open(self.sources, "w:xz") as archive:
            for name, value in (("./sources.lock", self.lock),
                                ("./BUILD-INFO.txt", build_info or self.media_info),
                                ("./sources/ffmpeg-8.1.4.tar.xz", source)):
                member = tarfile.TarInfo(name)
                member.size = len(value)
                archive.addfile(member, io.BytesIO(value))

    def test_inventory_contains_actual_runtime_and_classifier_artifacts(self):
        self.archive(self.native_source)
        write_bom(self.image, self.sources, self.revision, self.version, self.output)
        bom = json.loads(self.output.read_text(encoding="utf-8"))
        self.assertEqual(self.version, bom["metadata"]["component"]["version"])
        components = {component["bom-ref"]: component for component in bom["components"]}
        self.assertEqual("25.0.5.1", components["embedded-java"]["version"])
        graphics = components["pkg:maven/org.openjfx/javafx-graphics@25.0.5.1?classifier=linux"]
        self.assertEqual(hashlib.sha256(b"native jar").hexdigest(), graphics["hashes"][0]["content"])
        upstream = components["ffmpeg"]["externalReferences"][0]
        self.assertEqual(hashlib.sha256(self.native_source).hexdigest(), upstream["hashes"][0]["content"])

    def test_source_archive_must_match_image_and_checkout(self):
        for source, info, message in (
                (b"tampered upstream archive", self.media_info, "Media source checksum mismatch"),
                (self.native_source, b"wrong build inventory", "disagree with BUILD-INFO.txt")):
            with self.subTest(message=message):
                self.archive(source, info)
                with self.assertRaisesRegex(ValueError, message):
                    write_bom(self.image, self.sources, self.revision, self.version, self.output)
                self.assertFalse(self.output.exists())

    def test_image_must_match_the_frozen_revision(self):
        self.archive(self.native_source)
        with self.assertRaisesRegex(ValueError, "disagree on source.revision"):
            write_bom(self.image, self.sources, "b" * 40, self.version, self.output)
        self.assertFalse(self.output.exists())
