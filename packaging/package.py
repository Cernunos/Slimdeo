#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Build a native Slimdeo application image and installer with the host's JDK 25."""

import argparse
import hashlib
import os
from pathlib import Path, PurePosixPath
import platform
import re
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from zipfile import BadZipFile, ZipFile

sys.dont_write_bytecode = True
from icon import write_icons


ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / "target"
NAME = "Slimdeo"
JAVA_NAMESPACE = "cernunos.slimdeo"
MAIN_CLASS = f"{JAVA_NAMESPACE}.bootstrap.SlimdeoLauncher"
UPGRADE_UUID = "e8c0f451-93f6-4e98-99d7-413c64bb4171"
APP_DESCRIPTION = "Desktop video compression with quality verification"
RUNTIME_MODULES = "java.desktop,java.logging,java.xml,jdk.localedata,jdk.unsupported"
MAVEN_NAMESPACE = {"pom": "http://maven.apache.org/POM/4.0.0"}


def project_coordinates():
    project = ET.parse(ROOT / "pom.xml").getroot()
    artifact = project.findtext("pom:artifactId", namespaces=MAVEN_NAMESPACE)
    version = project.findtext("pom:version", namespaces=MAVEN_NAMESPACE)
    if not artifact or not version:
        raise ValueError("The Maven project must declare an artifact ID and version.")
    return artifact, version


def package_version(value):
    if not re.fullmatch(r"(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,4})", value):
        raise ValueError("Use a three-part numeric version, for example 0.1.0.")
    major, minor, patch = (int(part) for part in value.split("."))
    if major > 255 or minor > 255 or patch > 65535:
        raise ValueError("The version is outside the Windows Installer range.")
    return value


def source_revision(value, root=ROOT):
    if value is not None and not re.fullmatch(r"(?:[0-9a-f]{40}|[0-9a-f]{64})", value):
        raise ValueError("Give the complete hexadecimal Git source revision.")
    if not (root / ".git").exists():
        if value is None:
            raise ValueError("Give --source-revision when building from an exported source tree.")
        return value

    def git(*args):
        return subprocess.run(["git", *args], cwd=root, check=True, capture_output=True, text=True).stdout.strip()

    head = git("rev-parse", "--verify", "HEAD^{commit}")
    if value is not None and value != head:
        raise ValueError("The supplied source revision does not match the Git checkout HEAD.")
    if git("status", "--porcelain=v1", "--untracked-files=normal"):
        raise ValueError("Build the package from a clean Git checkout or an exported source tree.")
    return head


def host_platform(package_type):
    host = platform.system()
    if host not in ("Linux", "Windows") or platform.machine().lower() not in ("amd64", "x86_64"):
        raise ValueError("Build on an x64 Linux or Windows host.")
    if package_type == "deb" and host != "Linux":
        raise ValueError("Build the .deb on Linux.")
    if package_type == "exe" and host != "Windows":
        raise ValueError("Build the .exe on Windows.")
    return host


def find_jpackage(host):
    executable = "jpackage.exe" if host == "Windows" else "jpackage"
    java_home = os.environ.get("JAVA_HOME")
    candidate = Path(java_home, "bin", executable) if java_home else shutil.which(executable)
    if not candidate or not Path(candidate).is_file():
        raise ValueError("Set JAVA_HOME to a JDK 25 installation or put jpackage on PATH.")
    version = subprocess.run([str(candidate), "--version"], check=True, capture_output=True, text=True).stdout.strip()
    if version != "25" and not version.startswith(("25.", "25-")):
        raise ValueError(f"Use JDK 25 for packaging. Found jpackage {version}.")
    return Path(candidate)


def run(command):
    subprocess.run([str(argument) for argument in command], cwd=ROOT, check=True)


def copy_media_bundle(host, media_directory, destination):
    media_directory = media_directory.resolve(strict=True)
    manifest = media_directory / "SHA256SUMS"
    if not manifest.is_file() or manifest.is_symlink():
        raise ValueError(f"The media bundle must provide its SHA256SUMS manifest: {media_directory}")
    manifest_content = manifest.read_bytes()
    files = {}
    for line in manifest_content.decode("utf-8").splitlines():
        match = re.fullmatch(r"([0-9a-f]{64}) [ *](.+)", line)
        if not match:
            raise ValueError("Invalid media bundle checksum entry")
        digest, name = match.groups()
        relative = PurePosixPath(name)
        if (relative.as_posix() != name or relative.is_absolute() or ".." in relative.parts
                or "\\" in name or ":" in name or name.casefold() == "sha256sums"):
            raise ValueError(f"Invalid media bundle path: {name}")
        key = name.casefold()
        if key in files:
            raise ValueError(f"Duplicate media bundle path: {name}")
        files[key] = (relative, digest)

    extension = ".exe" if host == "Windows" else ""
    executables = (f"ffmpeg{extension}", f"ffprobe{extension}")
    for name in (*executables, "BUILD-INFO.txt"):
        entry = files.get(name.casefold())
        if entry is None or entry[0].as_posix() != name:
            raise ValueError(f"Missing {name} in the media bundle manifest")
    if not any(path.parts[0] == "LICENSES" and len(path.parts) > 1 for path, _ in files.values() if path.parts):
        raise ValueError("Missing license notices in the media bundle manifest")

    destination.mkdir()
    for relative, expected in files.values():
        source = media_directory.joinpath(*relative.parts)
        if source.resolve(strict=True) != source or not source.is_file():
            raise ValueError(f"Expected a regular payload file in the media bundle: {relative}")
        target = destination.joinpath(*relative.parts)
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source, target)
        with target.open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != expected:
                raise ValueError(f"Media bundle checksum mismatch: {relative}")
        if host == "Linux" and relative.as_posix() in executables:
            target.chmod(0o755)
    (destination / manifest.name).write_bytes(manifest_content)


def validate_application_jar(path):
    with ZipFile(path) as jar:
        classes = [name for name in jar.namelist() if name.endswith(".class")]
    namespace_prefix = JAVA_NAMESPACE.replace(".", "/") + "/"
    launcher = MAIN_CLASS.replace(".", "/") + ".class"
    if launcher not in classes:
        raise ValueError(f"{path.name} is missing {MAIN_CLASS}. Run a clean Maven build.")
    for name in classes:
        if not name.startswith(namespace_prefix):
            raise ValueError(f"{path.name} contains a class outside {JAVA_NAMESPACE}: {name}. Run a clean Maven build.")


def build_input(host, staging, artifact, project_version, media_directory):
    input_directory = staging / "input"
    input_directory.mkdir()
    copy_media_bundle(host, media_directory, input_directory / "media")
    wrapper = ["cmd.exe", "/d", "/c", "mvnw.cmd"] if host == "Windows" else ["./mvnw"]
    relative_input = input_directory.relative_to(ROOT).as_posix()
    run(wrapper + ["--batch-mode", "--no-transfer-progress", "-Ppackaging", "-DskipTests",
                   f"-Dslimdeo.packaging.dependencies={relative_input}", "package"])

    classifier = "win" if host == "Windows" else "linux"
    if not list(input_directory.glob(f"javafx-graphics-*-{classifier}.jar")):
        raise ValueError(f"Maven did not collect the JavaFX native libraries for {host}.")
    modules = input_directory / "javafx"
    modules.mkdir()
    for module in input_directory.glob(f"javafx-*-{classifier}.jar"):
        module.rename(modules / module.name)

    jar_name = f"{artifact}-{project_version}.jar"
    validate_application_jar(BUILD / jar_name)
    shutil.copy2(BUILD / jar_name, input_directory / jar_name)
    for notice in ("LICENSE", "THIRD_PARTY_NOTICES.md"):
        shutil.copy2(ROOT / notice, input_directory / notice)
    shutil.copytree(ROOT / "LICENSES", input_directory / "LICENSES")
    return input_directory, jar_name


def build_native(jpackage, package_type, version, icon, image, installers, staging, deb_maintainer):
    arguments = [jpackage, "--verbose", "--type", package_type, "--name", NAME, "--app-version", version,
                 "--vendor", "Cernunos", "--description", APP_DESCRIPTION, "--app-image", image,
                 "--license-file", ROOT / "LICENSE"]
    if package_type == "deb":
        build_deb(arguments, version, installers, staging, deb_maintainer)
    else:
        from windows.locale_detector import compile_locale_detector
        from windows.resources import prepare_windows_resources

        detector = compile_locale_detector(staging / "windows-locale")
        resources = prepare_windows_resources(staging / "windows-resources", detector)
        run(arguments + ["--dest", installers, "--icon", icon, "--resource-dir", resources,
                         "--win-per-user-install", "--install-dir", "Slimdeo-Desktop",
                         "--win-shortcut", "--win-menu", "--win-menu-group", "Slimdeo",
                         "--win-upgrade-uuid", UPGRADE_UUID])


def build_deb(arguments, version, installers, staging, maintainer):
    jpackage_output = staging / "deb"
    options = ["--dest", jpackage_output, "--install-dir", "/opt", "--linux-package-name", "slimdeo",
               "--linux-app-category", "video", "--linux-package-deps",
               "libgtk-3-0t64 | libgtk-3-0, libxtst6, libgl1, libxxf86vm1, fonts-noto-core, fonts-noto-cjk"]
    if maintainer:
        options.extend(["--linux-deb-maintainer", maintainer])
    run(arguments + options)

    # Let dpkg own the menu entry so a desktop session is unnecessary during install and removal.
    deb = jpackage_output / f"slimdeo_{version}_amd64.deb"
    contents = staging / "deb-contents"
    run(["dpkg-deb", "--raw-extract", deb, contents])
    applications = contents / "usr/share/applications"
    applications.mkdir(parents=True, exist_ok=True)
    desktop_file = ROOT / "packaging/slimdeo-Slimdeo.desktop"
    shutil.copyfile(desktop_file, applications / desktop_file.name)
    run(["dpkg-deb", "--root-owner-group", "--build", contents, installers / deb.name])


def package(args):
    host = host_platform(args.type)
    artifact, project_version = project_coordinates()
    version = package_version(args.version or project_version.removesuffix("-SNAPSHOT"))
    revision = source_revision(args.source_revision)
    jpackage = find_jpackage(host)
    output = args.output_dir.resolve()
    images = output / "images"
    image = images / NAME
    installers = output / "installers"
    if image.exists() or image.is_symlink() or (args.type != "app-image" and any(installers.glob(f"*.{args.type}"))):
        raise ValueError(f"Choose an output directory that does not contain a Slimdeo build: {output}")

    BUILD.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="slimdeo-package-", dir=BUILD) as temporary:
        staging = Path(temporary)
        input_directory, jar_name = build_input(host, staging, artifact, project_version, args.media_dir)
        write_icons(staging)
        icon = staging / ("slimdeo.ico" if host == "Windows" else "slimdeo.png")

        images.mkdir(parents=True, exist_ok=True)
        run([jpackage, "--type", "app-image", "--name", NAME, "--app-version", version,
             "--vendor", "Cernunos", "--description", APP_DESCRIPTION,
             "--input", input_directory, "--dest", images, "--main-jar", jar_name, "--main-class", MAIN_CLASS,
             "--add-modules", RUNTIME_MODULES, "--icon", icon,
             "--java-options", f"-Dslimdeo.version={version}",
             "--java-options", f"-Dslimdeo.source.revision={revision}", "--java-options", "--module-path=$APPDIR/javafx",
             "--java-options", "-Dslimdeo.media.dir=$APPDIR/media",
             "--java-options", "--add-modules=javafx.controls",
             "--java-options", "--enable-native-access=javafx.graphics,ALL-UNNAMED"])
        launcher = image / ("Slimdeo.exe" if host == "Windows" else "bin/Slimdeo")
        if not launcher.is_file():
            raise ValueError(f"jpackage did not produce the application launcher: {launcher}")
        print(f"Application image: {image}", flush=True)

        if args.type != "app-image":
            installers.mkdir(parents=True, exist_ok=True)
            build_native(jpackage, args.type, version, icon, image, installers, staging, args.deb_maintainer)
            artifacts = list(installers.glob(f"*.{args.type}"))
            if len(artifacts) != 1 or not artifacts[0].is_file():
                raise ValueError(f"Expected one .{args.type} installer in {installers}.")
            print(f"Installer: {artifacts[0]}", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--type", required=True, choices=("app-image", "deb", "exe"))
    parser.add_argument("--media-dir", type=Path, required=True, help="Prepared media bundle with its SHA256SUMS.")
    parser.add_argument("--version", help="Native package version. Defaults to the numeric Maven version.")
    parser.add_argument("--source-revision", default=os.environ.get("SLIMDEO_SOURCE_REVISION"),
                        help="Full Git revision for this build. Defaults to SLIMDEO_SOURCE_REVISION or checkout HEAD.")
    parser.add_argument("--deb-maintainer", default=os.environ.get("SLIMDEO_DEB_MAINTAINER"),
                        help="Debian maintainer email. Also configurable with SLIMDEO_DEB_MAINTAINER.")
    parser.add_argument("--output-dir", type=Path, default=BUILD / "package")
    args = parser.parse_args()
    try:
        package(args)
    except (OSError, ValueError, BadZipFile, subprocess.CalledProcessError) as failure:
        print(f"Packaging failed: {failure}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
