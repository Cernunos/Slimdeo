# SPDX-License-Identifier: AGPL-3.0-only

import re
import struct
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import xml.etree.ElementTree as ET

from windows.resources import installer_strings, prepare_windows_resources


class InstallerResourcesTest(unittest.TestCase):
    def test_builds_both_locales_and_all_referenced_resources(self):
        wix = {"w": "http://schemas.microsoft.com/wix/2006/wi"}
        loc = {"l": "http://schemas.microsoft.com/wix/2006/localization"}
        with TemporaryDirectory() as work:
            detector = Path(work) / "A & B $ detector.dll"
            detector.touch()
            resources = prepare_windows_resources(Path(work) / "A & B wizard", detector)
            wizard = ET.parse(resources / "ui.wxf").getroot()
            translation = ET.parse(resources / "SlimdeoSetup.wxl").getroot()
            self.assertEqual("en-us", translation.attrib["Culture"])
            self.assertEqual("JpUI", wizard.find(".//w:UI", wix).attrib["Id"])
            strings = {node.attrib["Id"]: node.text for node in translation.findall("l:String", loc)}
            references = set(re.findall(r"!\(loc\.(\w+)\)", ET.tostring(wizard, encoding="unicode")))
            self.assertEqual(references, strings.keys())
            english, french = installer_strings("en"), installer_strings("fr")
            for label, english_text in english.items():
                with self.subTest(label=label):
                    self.assertEqual(english_text, strings[f"{label}En"])
                    self.assertEqual(french[label], strings[f"{label}Fr"])
                    default = wizard.find(f".//w:Property[@Id='{label}']", wix)
                    self.assertEqual(f"!(loc.{label}En)", default.attrib["Value"])
                    translate = wizard.find(f".//w:CustomAction[@Property='{label}']", wix)
                    self.assertEqual(f"!(loc.{label}Fr)", translate.attrib["Value"])
            for sequence in ("InstallUISequence", "AdminUISequence"):
                actions = wizard.findall(f".//w:{sequence}/w:Custom", wix)
                self.assertEqual("SlimdeoDetectLanguage", actions[0].attrib["Action"])
                self.assertEqual('SLIMDEO_WIZARD_LANGUAGE <> "fr" AND SLIMDEO_WIZARD_LANGUAGE <> "en"', actions[0].text)
                self.assertEqual([f"Set{label}Fr" for label in english], [node.attrib["Action"] for node in actions[1:]])
                self.assertTrue(all(node.text == 'SLIMDEO_WIZARD_LANGUAGE = "fr"' for node in actions[1:]))
                self.assertEqual([node.attrib["Action"] for node in actions[1:]] + ["CostInitialize"],
                                 [node.attrib["Before"] for node in actions])
            local_dialog_ids = {dialog.attrib["Id"] for dialog in wizard.findall(".//w:Dialog", wix)}
            self.assertTrue({show.attrib["Dialog"] for show in wizard.findall(".//w:Show", wix)}
                            .issubset(local_dialog_ids))
            for event in wizard.findall(".//w:Publish[@Event='SpawnDialog']", wix):
                self.assertIn(event.attrib["Value"], local_dialog_ids)

            artwork = Path(wizard.find(".//w:Binary[@Id='SlimdeoArtwork']", wix).attrib["SourceFile"])
            language_detector = wizard.find(".//w:Binary[@Id='SlimdeoLanguageDetector']", wix)
            self.assertEqual(str(detector.resolve()).replace("$", "$$"), language_detector.attrib["SourceFile"])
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
