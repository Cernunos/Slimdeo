# SPDX-License-Identifier: AGPL-3.0-only

import argparse
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET
from zipfile import ZipFile

import build


class StorePackagingTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.directory = Path(temporary.name)
        self.image = self.directory / "Image with spaces"
        self.image.mkdir()
        for relative in build.REQUIRED_FILES:
            path = self.image / relative
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(relative.encode())
        self.args = argparse.Namespace(
            app_image=self.image, name="Cernunos.Slimdeo.Test", publisher='CN="Test & Example"',
            publisher_display_name="Test & Example", version="1.42.0.0",
            output=self.directory / "MSIX candidate" / "Slimdeo.msix", makeappx=None
        )

    @staticmethod
    def write_package(command, check):
        if not check or command[1:3] != ["pack", "/d"] or command[-1] != "/no":
            raise AssertionError(f"Expected a validating, non-interactive MakeAppx command: {command}")
        staged = Path(command[3])
        with ZipFile(command[5], "w") as archive:
            archive.writestr("AppxBlockMap.xml", "test block map")
            for path in staged.rglob("*"):
                if path.is_file():
                    archive.write(path, path.relative_to(staged))

    def test_build_keeps_branding_and_complete_app_image_with_explicit_identity(self):
        with patch.object(build, "find_makeappx", return_value=Path("MakeAppx.exe")), \
                patch.object(build.subprocess, "run", side_effect=self.write_package):
            build.package(self.args)

        with ZipFile(self.args.output) as archive:
            published = ET.fromstring(archive.read("AppxManifest.xml"))
            identity = published.find(f"{{{build.FOUNDATION}}}Identity")
            self.assertEqual(identity.get("Name"), self.args.name)
            self.assertEqual(identity.get("Publisher"), self.args.publisher)
            self.assertEqual(identity.get("Version"), self.args.version)
            self.assertEqual(identity.get("ProcessorArchitecture"), "x64")
            application = published.find(f".//{{{build.FOUNDATION}}}Application")
            self.assertEqual(application.get("Executable"), "Slimdeo.exe")
            self.assertEqual(application.get("EntryPoint"), "Windows.FullTrustApplication")
            capabilities = published.findall(f".//{{{build.RESTRICTED}}}Capability")
            self.assertEqual([capability.get("Name") for capability in capabilities], ["runFullTrust"])
            for relative in build.REQUIRED_FILES:
                self.assertEqual(archive.read(relative), (self.image / relative).read_bytes())

        self.assertFalse((self.image / "Assets").exists())
        self.assertFalse((self.image / "AppxManifest.xml").exists())

    def test_refuses_missing_private_tool(self):
        (self.image / "app/media/ffmpeg.exe").unlink()
        with self.assertRaisesRegex(ValueError, "missing app/media/ffmpeg.exe"):
            build.package(self.args)
        self.assertFalse(self.args.output.exists())

    def test_refuses_an_existing_output(self):
        self.args.output.parent.mkdir()
        self.args.output.write_bytes(b"existing package")
        with self.assertRaisesRegex(ValueError, "already exists"):
            build.package(self.args)
        self.assertEqual(self.args.output.read_bytes(), b"existing package")

    def test_rejects_a_packager_that_changes_the_media_tool(self):
        def altered_package(command, check):
            (Path(command[3]) / "app/media/ffmpeg.exe").write_bytes(b"other tool")
            self.write_package(command, check)
            (Path(command[3]) / "app/media/ffmpeg.exe").write_bytes(b"app/media/ffmpeg.exe")

        with patch.object(build, "find_makeappx", return_value=Path("MakeAppx.exe")), \
                patch.object(build.subprocess, "run", side_effect=altered_package):
            with self.assertRaisesRegex(ValueError, "does not match the app-image: app/media/ffmpeg.exe"):
                build.package(self.args)
        self.assertFalse(self.args.output.exists())

    def test_valid_store_version(self):
        self.assertEqual(build.manifest_version("1.65535.12.0"), "1.65535.12.0")
        for rejected in ("1.2.3", "0.1.0.0", "1.2.3.4", "1.65536.3.0", "1.02.3.0"):
            with self.subTest(version=rejected):
                with self.assertRaises(ValueError):
                    build.manifest_version(rejected)


if __name__ == "__main__":
    unittest.main()
