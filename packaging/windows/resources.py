# SPDX-License-Identifier: AGPL-3.0-only

"""Prepare the artwork and native WiX resource for the Windows installer."""

from pathlib import Path
import struct
from xml.sax.saxutils import escape
import xml.etree.ElementTree as ET

from icon import pixel as icon_pixel, rounded_rectangle


TEMPLATES = Path(__file__).resolve().parent
ILLUSTRATION_WIDTH = 260
ILLUSTRATION_HEIGHT = 472
NAVY = (14, 25, 45)
BLUE = (31, 58, 93)
MINT = (127, 246, 209)
LOCALIZATION = "http://schemas.microsoft.com/wix/2006/localization"


def blend(start, end, amount):
    return tuple(round(a + (b - a) * amount) for a, b in zip(start, end))


def artwork_color(x, y):
    light = max(0, 1 - ((x - 116) / 220) ** 2 - ((y - 227) / 282) ** 2)
    background = blend(NAVY, BLUE, light)
    center_x, center_y = x - 130, y - 234
    radius = (center_x ** 2 + center_y ** 2) ** 0.5

    # Quiet outlines behind the application mark echo stacked video frames.
    for left, top, right, bottom in ((42, 139, 218, 314), (26, 123, 234, 330), (8, 105, 252, 348)):
        if rounded_rectangle(x, y, left, top, right, bottom, 33) and not rounded_rectangle(
                x, y, left + 1.5, top + 1.5, right - 1.5, bottom - 1.5, 31.5):
            background = blend(background, MINT, 0.20)

    if 164 < radius < 214 and x % 14 < 1 and y % 14 < 1:
        background = blend(background, MINT, 0.26)
    if 55 <= x <= 205 and 159 <= y <= 309:
        scale = 256 / 150
        red, green, blue, alpha = icon_pixel((x - 55) * scale, (y - 159) * scale)
        background = blend(background, (red, green, blue), alpha / 255)
    return background


def files_in_use_banner_color(x, y):
    background = blend((249, 252, 254), (220, 236, 249), x / 493)
    if 436 <= x <= 488 and 3 <= y <= 55:
        scale = 256 / 52
        red, green, blue, alpha = icon_pixel((x - 436) * scale, (y - 3) * scale)
        return blend(background, (red, green, blue), alpha / 255)
    return background


def write_bitmap(path, width, height, color_at):
    """Write a 24-bit BMP, with the rows in the order expected by Windows Installer."""
    row_padding = bytes((-3 * width) % 4)
    pixels = bytearray()
    for row in reversed(range(height)):
        for column in range(width):
            colors = [color_at(column + dx, row + dy)
                      for dy in (0.25, 0.75) for dx in (0.25, 0.75)]
            pixels.extend(round(sum(color[channel] for color in colors) / 4) for channel in (2, 1, 0))
        pixels.extend(row_padding)
    file_header = struct.pack("<2sIHHI", b"BM", 54 + len(pixels), 0, 0, 54)
    image_header = struct.pack("<IiiHHIIiiII", 40, width, height, 1, 24, 0, len(pixels), 0, 0, 0, 0)
    path.write_bytes(file_header + image_header + pixels)


def installer_strings(language):
    translation = ET.parse(TEMPLATES / f"setup-{language}.wxl").getroot()
    return {element.attrib["Id"]: element.text for element in translation.findall(f"{{{LOCALIZATION}}}String")}


def add_localization(template, output):
    english, french = installer_strings("en"), installer_strings("fr")
    if english.keys() != french.keys():
        raise ValueError("The Windows installer needs both translations for every string.")
    translations = ET.Element("WixLocalization", {
        "xmlns": LOCALIZATION, "Culture": "en-us", "Codepage": "1252",
    })
    actions = []
    for label in english:
        ET.SubElement(translations, "String", {"Id": f"{label}En"}).text = english[label]
        ET.SubElement(translations, "String", {"Id": f"{label}Fr"}).text = french[label]
        actions.append(f'<Property Id="{label}" Value="!(loc.{label}En)" />')
        actions.append(f'<CustomAction Id="Set{label}Fr" Property="{label}" Value="!(loc.{label}Fr)" />')
    ET.ElementTree(translations).write(output, encoding="utf-8", xml_declaration=True)

    # End the translation actions before costing, which precedes the welcome dialog.
    before = "CostInitialize"
    sequence = []
    for label in reversed(english):
        setter = f"Set{label}Fr"
        sequence.append(f'<Custom Action="{setter}" Before="{before}">SLIMDEO_WIZARD_LANGUAGE = "fr"</Custom>')
        before = setter
    sequence.append(f'<Custom Action="SlimdeoDetectLanguage" Before="{before}">'
                    'SLIMDEO_WIZARD_LANGUAGE &lt;&gt; "fr" AND SLIMDEO_WIZARD_LANGUAGE &lt;&gt; "en"</Custom>')
    return template.replace("<!-- @SLIMDEO_LOCALIZED_PROPERTIES@ -->", "\n    ".join(actions)).replace(
        "<!-- @SLIMDEO_LANGUAGE_SEQUENCE@ -->", "\n        ".join(reversed(sequence)))


def prepare_windows_resources(directory, language_detector):
    directory = directory.resolve()
    directory.mkdir()
    artwork = directory / "slimdeo-install.bmp"
    banner = directory / "slimdeo-files-in-use.bmp"
    write_bitmap(artwork, ILLUSTRATION_WIDTH, ILLUSTRATION_HEIGHT, artwork_color)
    write_bitmap(banner, 493, 58, files_in_use_banner_color)
    template = (TEMPLATES / "ui.wxf").read_text(encoding="utf-8")
    for token, path in (("@SLIMDEO_ARTWORK@", artwork), ("@SLIMDEO_BANNER@", banner),
                        ("@SLIMDEO_LANGUAGE_DETECTOR@", language_detector.resolve(strict=True))):
        template = template.replace(token, escape(str(path).replace("$", "$$"), {'"': "&quot;"}))
    template = add_localization(template, directory / "SlimdeoSetup.wxl")
    (directory / "ui.wxf").write_text(template, encoding="utf-8")
    return directory
