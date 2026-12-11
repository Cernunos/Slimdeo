# SPDX-License-Identifier: AGPL-3.0-only

import re
import struct
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import xml.etree.ElementTree as ET

from windows.resources import prepare_windows_resources


class InstallerResourcesTest(unittest.TestCase):
    def test_builds_both_locales_and_all_referenced_resources(self):
        wix = {"w": "http://schemas.microsoft.com/wix/2006/wi"}
        loc = {"l": "http://schemas.microsoft.com/wix/2006/localization"}
        with TemporaryDirectory() as work:
            for language in ("fr", "en"):
                with self.subTest(language=language):
                    resources = prepare_windows_resources(Path(work) / f"A & B {language}", language)
                    wizard = ET.parse(resources / "ui.wxf").getroot()
                    translation = ET.parse(resources / "SlimdeoSetup.wxl").getroot()
                    self.assertTrue(translation.attrib["Culture"].startswith(language))
                    self.assertEqual("JpUI", wizard.find(".//w:UI", wix).attrib["Id"])
                    references = set(re.findall(r"!\(loc\.(\w+)\)", ET.tostring(wizard, encoding="unicode")))
                    self.assertEqual(references, {node.attrib["Id"] for node in translation.findall("l:String", loc)})
                    local_dialog_ids = {dialog.attrib["Id"] for dialog in wizard.findall(".//w:Dialog", wix)}
                    self.assertTrue({show.attrib["Dialog"] for show in wizard.findall(".//w:Show", wix)}
                                    .issubset(local_dialog_ids))
                    for event in wizard.findall(".//w:Publish[@Event='SpawnDialog']", wix):
                        self.assertIn(event.attrib["Value"], local_dialog_ids)

                    artwork = Path(wizard.find(".//w:Binary", wix).attrib["SourceFile"])
                    self.assertEqual(resources / "slimdeo-install.bmp", artwork)
                    self.assert_bitmap(artwork, 260, 472)
                    self.assert_bitmap(resources / "slimdeo-files-in-use.bmp", 493, 58)

    def assert_bitmap(self, path, width, height):
        bitmap = path.read_bytes()
        self.assertEqual(b"BM", bitmap[:2])
        self.assertEqual((40, width, height, 1, 24), struct.unpack_from("<IiiHH", bitmap, 14))
        self.assertEqual(54 + height * (width * 3 + (-width * 3) % 4), len(bitmap))


if __name__ == "__main__":
    unittest.main()
