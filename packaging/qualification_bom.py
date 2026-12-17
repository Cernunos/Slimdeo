#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Generate a CycloneDX component inventory from the qualified app image."""

import hashlib
import json
from pathlib import Path, PurePosixPath
import re
import subprocess
import tarfile


MEDIA_LOCK = Path(__file__).with_name("media") / "sources.lock"
JAVAFX_MODULES = ("base", "controls", "graphics")


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def property_value(name, value):
    return {"name": name, "value": value}


def file_hash(digest):
    return [{"alg": "SHA-256", "content": digest}]


def archived_file(archive, members, name):
    member = members.get(name)
    if member is None or not member.isfile():
        raise ValueError(f"Expected a regular file in the corresponding media sources: {name}")
    return archive.extractfile(member)


def media_components(directory, sources, classifier):
    build_info = (directory / "BUILD-INFO.txt").read_bytes()
    text = build_info.decode("utf-8")
    inventory = next((line for line in text.splitlines() if line.startswith("Components: ")), "")
    if not inventory:
        raise ValueError("Missing component list in the media build inventory.")
    versions = {name.casefold(): version for name, version in
                (entry.split(" ") for entry in inventory.removeprefix("Components: ").split(", "))}
    lock = MEDIA_LOCK.read_bytes()
    components = []
    with tarfile.open(sources, "r:xz") as archive:
        archived = archive.getmembers()
        members = {PurePosixPath(member.name).as_posix(): member for member in archived}
        if len(members) != len(archived):
            raise ValueError("Duplicate entries in the corresponding media sources.")
        for name, expected in (("sources.lock", lock), ("BUILD-INFO.txt", build_info)):
            with archived_file(archive, members, name) as stream:
                if stream.read() != expected:
                    raise ValueError(f"Corresponding media sources disagree with {name}.")
        for entry in lock.decode("utf-8").splitlines():
            if not entry or entry.startswith("#"):
                continue
            filename, expected, url = entry.split()
            match = re.fullmatch(r"([a-zA-Z0-9.-]+?)-v?(\d+(?:\.\d+)+)\.tar\.(?:gz|xz)", filename)
            if match is None:
                raise ValueError(f"Unrecognized media source filename: {filename}")
            name, version = match.groups()
            ref = name.casefold()
            if versions.pop(ref, None) != version:
                raise ValueError(f"Media build-inventory version mismatch for {name}.")
            with archived_file(archive, members, f"sources/{filename}") as stream:
                if hashlib.file_digest(stream, "sha256").hexdigest() != expected:
                    raise ValueError(f"Media source checksum mismatch for {filename}.")
            component = {
                "type": "application" if ref == "ffmpeg" else "library",
                "bom-ref": ref, "name": name, "version": version,
                "externalReferences": [{
                    "type": "distribution", "url": url, "comment": "Corresponding upstream source archive",
                    "hashes": file_hash(expected),
                }],
            }
            components.append(component)
    if versions or not any(component["bom-ref"] == "ffmpeg" for component in components):
        raise ValueError("Incomplete media component inventory.")

    if classifier == "win":
        licenses = directory / "LICENSES"
        for name in ("MinGW-w64-notices.txt", "GCC-runtime-notices.txt"):
            if not (licenses / name).is_file():
                raise ValueError(f"Missing packaged toolchain notice: {name}")
        runtime = directory / "libwinpthread-1.dll"
        components.extend([
            {"type": "library", "bom-ref": "winpthreads", "name": "MinGW-w64 winpthreads",
             "hashes": file_hash(sha256(runtime))},
            {"type": "library", "bom-ref": "gcc-runtime", "name": "GCC C/C++ runtime",
             "properties": [property_value("slimdeo:compiler", text.split("Toolchain:\n", 1)[1].splitlines()[0])]},
        ])
    return components


def javafx_components(application, classifier):
    declared = set(JAVAFX_MODULES)
    components = []
    for location, suffix in ((application, ""), (application / "javafx", f"-{classifier}")):
        seen = set()
        for jar in sorted(location.glob("javafx-*.jar")):
            match = re.fullmatch(r"javafx-([a-z]+)-([0-9][0-9.]+)" + suffix + r"\.jar", jar.name)
            if match is None or match[1] not in declared or match[1] in seen:
                raise ValueError(f"Unrecognized or duplicate JavaFX artifact: {jar.name}")
            module, version = match.groups()
            seen.add(module)
            name = f"javafx-{module}"
            purl = f"pkg:maven/org.openjfx/{name}@{version}"
            if suffix:
                purl += f"?classifier={classifier}"
            components.append({
                "type": "library", "bom-ref": purl, "group": "org.openjfx", "name": name,
                "version": version, "purl": purl, "hashes": file_hash(sha256(jar)),
            })
        if seen != declared:
            raise ValueError(f"Incomplete JavaFX artifacts in {location.name}.")
    if len({component["version"] for component in components}) != 1:
        raise ValueError("Packaged JavaFX artifacts report different versions.")
    return components


def write_bom(image, sources, revision, version, output, *, installer=None):
    """Write the SBOM beside the checksummed release artifacts."""
    classifier = "win" if (image / "Slimdeo.exe").is_file() else "linux"
    root = image if classifier == "win" else image / "lib"
    application = root / "app"
    config = (application / "Slimdeo.cfg").read_text(encoding="utf-8").splitlines()
    for key, value in (("version", version), ("source.revision", revision)):
        if f"java-options=-Dslimdeo.{key}={value}" not in config:
            raise ValueError(f"Qualified app image and candidate disagree on {key}.")
    jars = list(application.glob("slimdeo-*.jar"))
    if len(jars) != 1:
        raise ValueError("Expected one Slimdeo application JAR.")

    embedded_runtime = root / "runtime"
    release = dict(line.split("=", 1) for line in
                   (embedded_runtime / "release").read_text(encoding="utf-8").splitlines())
    runtime = {
        "type": "framework", "bom-ref": "embedded-java", "name": "OpenJDK runtime",
        "version": release["JAVA_VERSION"].strip('"'),
        "properties": [
            property_value("slimdeo:jlink-modules", release["MODULES"].strip('"')),
            property_value("slimdeo:jlink-modules-sha256", sha256(embedded_runtime / "lib" / "modules")),
        ],
    }

    media = media_components(application / "media", sources, classifier)
    javafx = javafx_components(application, classifier)
    properties = [
        property_value("slimdeo:source-revision", revision),
        property_value("slimdeo:target", "windows-x64" if classifier == "win" else "linux-amd64"),
        property_value("slimdeo:corresponding-sources-sha256", sha256(sources)),
        property_value("slimdeo:media-payload-manifest-sha256", sha256(application / "media" / "SHA256SUMS")),
    ]
    if installer is not None and classifier == "linux":
        dependencies = subprocess.run(["dpkg-deb", "--field", installer, "Depends"], check=True,
                                      capture_output=True, text=True).stdout.strip()
        properties.append(property_value("slimdeo:os-provided-deb-dependencies", dependencies))
    components = [runtime, *javafx, *media]
    bom = {
        "$schema": "http://cyclonedx.org/schema/bom-1.6.schema.json",
        "bomFormat": "CycloneDX", "specVersion": "1.6", "version": 1,
        "metadata": {
            "component": {"type": "application", "bom-ref": "slimdeo", "name": "Slimdeo",
                          "version": version, "hashes": file_hash(sha256(jars[0]))},
            "properties": properties,
        },
        "components": components,
        "dependencies": [
            {"ref": "slimdeo", "dependsOn": ["embedded-java", *(module["bom-ref"] for module in javafx), "ffmpeg"]},
            {"ref": "ffmpeg", "dependsOn": [component["bom-ref"] for component in media
                                           if component["bom-ref"] != "ffmpeg"]},
        ],
    }
    with output.open("x", encoding="utf-8", newline="\n") as stream:
        json.dump(bom, stream, indent=2)
        stream.write("\n")
