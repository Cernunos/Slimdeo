#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Wrap the complete Slimdeo Windows x64 app-image in an MSIX for Store submission."""

import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from zipfile import BadZipFile, ZipFile

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from icon import render_png


FOUNDATION = "http://schemas.microsoft.com/appx/manifest/foundation/windows10"
UAP = "http://schemas.microsoft.com/appx/manifest/uap/windows10"
RESTRICTED = "http://schemas.microsoft.com/appx/manifest/foundation/windows10/restrictedcapabilities"
WINDOWS_11 = "10.0.22000.0"
LAUNCHER = "Slimdeo.exe"
REQUIRED_FILES = (
    LAUNCHER,
    "app/Slimdeo.cfg",
    "app/media/ffmpeg.exe",
    "app/media/ffprobe.exe",
    "runtime/release",
)
LOGOS = (("StoreLogo.png", 50), ("Square150x150Logo.png", 150), ("Square44x44Logo.png", 44))


def manifest_version(value):
    if not re.fullmatch(r"[1-9][0-9]{0,4}\.(0|[1-9][0-9]{0,4})\.(0|[1-9][0-9]{0,4})\.0", value):
        raise ValueError("Use a four-part Store version with a nonzero major and a final zero, such as 1.0.0.0.")
    if any(int(part) > 65535 for part in value.split(".")):
        raise ValueError("Each version component must fit in an unsigned 16-bit integer.")
    return value


def write_manifest(path, name, publisher, publisher_display_name, version):
    if not re.fullmatch(r"[A-Za-z0-9.-]{3,50}", name):
        raise ValueError("Use the Package/Identity/Name from Partner Center.")
    if not publisher.strip() or not publisher_display_name.strip():
        raise ValueError("Use the publisher identity and display name from Partner Center.")
    ET.register_namespace("", FOUNDATION)
    ET.register_namespace("uap", UAP)
    ET.register_namespace("rescap", RESTRICTED)
    package = ET.Element(f"{{{FOUNDATION}}}Package", {"IgnorableNamespaces": "uap rescap"})
    ET.SubElement(package, f"{{{FOUNDATION}}}Identity", {
        "Name": name, "Publisher": publisher, "Version": manifest_version(version), "ProcessorArchitecture": "x64"
    })

    properties = ET.SubElement(package, f"{{{FOUNDATION}}}Properties")
    ET.SubElement(properties, f"{{{FOUNDATION}}}DisplayName").text = "Slimdeo"
    ET.SubElement(properties, f"{{{FOUNDATION}}}PublisherDisplayName").text = publisher_display_name
    ET.SubElement(properties, f"{{{FOUNDATION}}}Logo").text = r"Assets\StoreLogo.png"

    dependencies = ET.SubElement(package, f"{{{FOUNDATION}}}Dependencies")
    ET.SubElement(dependencies, f"{{{FOUNDATION}}}TargetDeviceFamily", {
        "Name": "Windows.Desktop", "MinVersion": WINDOWS_11, "MaxVersionTested": WINDOWS_11
    })
    resources = ET.SubElement(package, f"{{{FOUNDATION}}}Resources")
    for language in ("en-us", "fr-fr"):
        ET.SubElement(resources, f"{{{FOUNDATION}}}Resource", {"Language": language})

    applications = ET.SubElement(package, f"{{{FOUNDATION}}}Applications")
    application = ET.SubElement(applications, f"{{{FOUNDATION}}}Application", {
        "Id": "Slimdeo", "Executable": LAUNCHER, "EntryPoint": "Windows.FullTrustApplication"
    })
    ET.SubElement(application, f"{{{UAP}}}VisualElements", {
        "DisplayName": "Slimdeo", "Description": "Desktop video compression with quality verification",
        "Square150x150Logo": r"Assets\Square150x150Logo.png", "Square44x44Logo": r"Assets\Square44x44Logo.png",
        "BackgroundColor": "transparent"
    })

    capabilities = ET.SubElement(package, f"{{{FOUNDATION}}}Capabilities")
    ET.SubElement(capabilities, f"{{{RESTRICTED}}}Capability", {"Name": "runFullTrust"})
    ET.indent(package)
    ET.ElementTree(package).write(path, encoding="utf-8", xml_declaration=True)


def find_makeappx(explicit):
    if explicit:
        if not explicit.is_file():
            raise ValueError(f"MakeAppx.exe was not found at {explicit}.")
        return explicit.resolve()

    on_path = shutil.which("MakeAppx.exe")
    if on_path:
        return Path(on_path)
    program_files = os.environ.get("ProgramFiles(x86)")
    if program_files:
        sdk = Path(program_files) / "Windows Kits" / "10" / "bin"
        versioned = (entry for entry in sdk.glob("*") if re.fullmatch(r"\d+(\.\d+){3}", entry.name))
        for version in sorted(versioned, key=lambda entry: tuple(map(int, entry.name.split("."))), reverse=True):
            candidate = version / "x64" / "MakeAppx.exe"
            if candidate.is_file():
                return candidate
    raise ValueError("Install the Windows SDK with MakeAppx.exe or give its path with --makeappx.")


def checksum(path):
    with path.open("rb") as file:
        return hashlib.file_digest(file, "sha256").hexdigest()


def verify_package(msix, staged):
    with ZipFile(msix) as archive:
        entries = {name.replace("\\", "/").casefold(): name for name in archive.namelist()}
        if "appxblockmap.xml" not in entries or "appxsignature.p7x" in entries:
            raise ValueError("Expected an unsigned package with an Appx block map.")
        for relative in (*REQUIRED_FILES, "AppxManifest.xml", *(f"Assets/{name}" for name, _ in LOGOS)):
            archived = entries.get(relative.casefold())
            if archived is None:
                raise ValueError(f"The MSIX is missing {relative}.")
            with archive.open(archived) as file:
                if hashlib.file_digest(file, "sha256").hexdigest() != checksum(staged / relative):
                    raise ValueError(f"The MSIX payload does not match the app-image: {relative}.")


def package(args):
    image = args.app_image.resolve(strict=True)
    output = args.output.resolve()
    if output.suffix.lower() != ".msix" or output == image or image in output.parents:
        raise ValueError("Choose a .msix output path outside the app-image.")
    if output.exists():
        raise ValueError(f"The output already exists: {output}.")
    for relative in REQUIRED_FILES:
        file = image / relative
        if not file.is_file() or file.stat().st_size == 0:
            raise ValueError(f"The app-image is missing {relative}.")
    for reserved in ("Assets", "AppxManifest.xml"):
        if (image / reserved).exists():
            raise ValueError(f"The input app-image already contains {reserved}.")
    makeappx = find_makeappx(args.makeappx)

    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="slimdeo-msix-", dir=output.parent) as temp:
        staging = Path(temp)
        payload = staging / "payload"
        shutil.copytree(image, payload)
        assets = payload / "Assets"
        assets.mkdir()
        for name, size in LOGOS:
            (assets / name).write_bytes(render_png(size))
        write_manifest(payload / "AppxManifest.xml", args.name, args.publisher,
                       args.publisher_display_name, args.version)

        candidate = staging / output.name
        subprocess.run([str(makeappx), "pack", "/d", str(payload), "/p", str(candidate), "/no"], check=True)
        verify_package(candidate, payload)
        os.link(candidate, output)
    print(f"Unsigned MSIX submission package: {output}", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--app-image", type=Path, required=True)
    parser.add_argument("--name", required=True, help="Package identity name from Partner Center")
    parser.add_argument("--publisher", required=True, help="Package publisher identity from Partner Center")
    parser.add_argument("--publisher-display-name", required=True)
    parser.add_argument("--version", required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--makeappx", type=Path)
    try:
        package(parser.parse_args())
    except (OSError, ValueError, BadZipFile, subprocess.CalledProcessError) as failure:
        print(f"MSIX packaging failed: {failure}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
