#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Qualify exact distributable files on a fresh Windows or Ubuntu runner."""

import argparse
import base64
import configparser
import gzip
import hashlib
import json
import os
import platform
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import time
import uuid
from contextlib import nullcontext
from decimal import Decimal
from pathlib import Path, PurePosixPath
from struct import pack_into, unpack_from
from unittest.mock import patch
from xml.etree import ElementTree
from zipfile import ZipFile

from package import package_version, project_coordinates
from qualification_bom import write_bom
from qualification_verdicts import QUALITY_SOURCE, SIZE_SOURCE, prepare_refusal_sources
from windows.process_job import WindowsProcessJob


VERSION = package_version(project_coordinates()[1].removesuffix("-SNAPSHOT"))
PREVIOUS_VERSION = "0.1.6"
ROOT = Path(__file__).resolve().parent
MEDIA_FIXTURES = ROOT.parent / "src" / "test" / "resources" / "media"
DEB_MENU_ENTRY = Path("/usr/share/applications/slimdeo-Slimdeo.desktop")
DEB_MENU_ICON = Path("/opt/slimdeo/lib/Slimdeo.png")
FULL_RANGE_VIDEO = {"pix_fmt": "yuv420p10le", "color_range": "pc", "color_space": "bt709",
                    "color_primaries": "bt709", "color_transfer": "bt709"}
PROFESSIONAL_VIDEO = {"profile": "Professional", "pix_fmt": "yuv422p10le", "color_range": "tv",
                      "color_space": "bt709", "color_primaries": "bt709", "color_transfer": "bt709",
                      "avg_frame_rate": "25/1"}
PROFESSIONAL_FIXTURE_FILTER = ("testsrc2=size=320x180:rate=25,format=yuv422p10le,"
                               "setparams=range=limited:colorspace=bt709:color_primaries=bt709:color_trc=bt709")
SAMPLE_TIMECODE = "01:02:03:04"
CAPTURE_TAG = "capture_gamma"
CAPTURE_GAMMA = "S-Log3"


def check(condition, message):
    if not condition:
        raise RuntimeError(message)


def run(*arguments, require_success=True, timeout=300, **options):
    return subprocess.run(arguments, check=require_success, timeout=timeout, **options)


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def read_receipt(path):
    data = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        if line.strip() and not line.startswith(("#", "!")):
            key, value = line.split("=", 1)
            check(key not in data, f"Duplicate receipt key {key}")
            data[key] = value
    return data


def find_single(directory, glob):
    paths = sorted(directory.glob(glob))
    check(len(paths) == 1, f"Expected exactly one {glob} in {directory}, found {paths}")
    return paths[0]


def catalog_languages(desktop, launcher):
    root = ROOT.parent / "src/main/resources/i18n"
    expected = {path.name for path in root.glob("messages*.properties")}
    application = find_single(desktop.media_directory(launcher).parent, "slimdeo-*.jar")
    with ZipFile(application) as archive:
        packaged = {
            entry.name for name in archive.namelist()
            if (entry := PurePosixPath(name)).parent == PurePosixPath("i18n")
            and entry.name.startswith("messages") and entry.suffix == ".properties"
        }
    check("messages.properties" in packaged and packaged == expected, "The installed app has unexpected catalogs")
    return ["en", *(name.removeprefix("messages_").removesuffix(".properties").replace("_", "-")
                    for name in sorted(packaged - {"messages.properties"}))]


class IsolatedProfile:
    """Use the application's default state resolution inside a temporary test home."""

    def __init__(self, home, windows):
        check(home.is_absolute(), "The qualification profile must be an absolute path")
        home.mkdir()
        self.home = home
        self.windows = windows
        self.local_data = home / "AppData/Local"
        self.state = self.local_data / "Slimdeo" if windows else home / ".local/state/slimdeo"

    def configure(self, env):
        env["HOME"] = str(self.home)
        if self.windows:
            env["USERPROFILE"] = str(self.home)
            env["APPDATA"] = str(self.home / "AppData/Roaming")
            env["LOCALAPPDATA"] = str(self.local_data)
        else:
            env.pop("XDG_STATE_HOME", None)
        return f'-Duser.home="{self.home}"'


class Desktop:
    def __init__(self, *, isolated_network=False):
        self.windows = os.name == "nt"
        self.isolated_network = isolated_network
        self.extension = "exe" if self.windows else "deb"
        self.architecture = "windows-x64" if self.windows else "ubuntu-amd64"

    def candidate(self, directory):
        return find_single(directory / "installers", f"*.{self.extension}")

    def image_launcher(self, image):
        return image / ("Slimdeo.exe" if self.windows else "bin/Slimdeo")

    def installed_launcher(self):
        if self.windows:
            return Path(os.environ["LOCALAPPDATA"]) / "Slimdeo-Desktop" / "Slimdeo.exe"
        files = run("dpkg-query", "-L", "slimdeo", capture_output=True, text=True).stdout.splitlines()
        paths = [Path(file) for file in files if file.endswith("/bin/Slimdeo")]
        check(len(paths) == 1, "The installed DEB does not contain a unique Slimdeo launcher")
        return paths[0]

    def windows_shortcut(self):
        import winreg

        folders = r"Software\Microsoft\Windows\CurrentVersion\Explorer\Shell Folders"
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, folders) as key:
            directory, _ = winreg.QueryValueEx(key, "Desktop")
        return Path(directory) / "Slimdeo.lnk"

    def desktop_files(self):
        return (self.windows_shortcut(),) if self.windows else (DEB_MENU_ENTRY, DEB_MENU_ICON)

    def verify_deb_menu(self, launcher):
        ownership = run("dpkg-query", "-S", *self.desktop_files(), capture_output=True, text=True).stdout.splitlines()
        check(set(ownership) == {f"slimdeo: {path}" for path in self.desktop_files()},
              "dpkg does not own the Slimdeo menu and icon")
        desktop_file = configparser.ConfigParser(interpolation=None)
        desktop_file.read(DEB_MENU_ENTRY, encoding="utf-8")
        entry = desktop_file["Desktop Entry"]
        check(entry["Exec"] == str(launcher) and entry["Icon"] == str(DEB_MENU_ICON),
              "The Slimdeo menu entry points outside the installed launcher and icon")

    def windows_installations(self):
        import winreg

        uninstall = r"Software\Microsoft\Windows\CurrentVersion\Uninstall"
        found = {}
        for root in (winreg.HKEY_CURRENT_USER, winreg.HKEY_LOCAL_MACHINE):
            for view in (winreg.KEY_WOW64_64KEY, winreg.KEY_WOW64_32KEY):
                access = winreg.KEY_READ | view
                try:
                    with winreg.OpenKey(root, uninstall, access=access) as keys:
                        names = [winreg.EnumKey(keys, i) for i in range(winreg.QueryInfoKey(keys)[0])]
                except FileNotFoundError:
                    continue
                for name in names:
                    try:
                        with winreg.OpenKey(root, uninstall + "\\" + name, access=access) as entry:
                            display, _ = winreg.QueryValueEx(entry, "DisplayName")
                            if display == "Slimdeo":
                                version, _ = winreg.QueryValueEx(entry, "DisplayVersion")
                                found[name] = version
                    except FileNotFoundError:
                        continue
        return found

    def installed_versions(self):
        if self.windows:
            return list(self.windows_installations().values())
        query = subprocess.run(
            ("dpkg-query", "-W", "-f=${db:Status-Abbrev}\t${Version}", "slimdeo"),
            capture_output=True, text=True, timeout=30
        )
        return [query.stdout.split("\t", 1)[1]] if query.returncode == 0 and query.stdout.startswith("ii") else []

    def package_registered(self):
        if self.windows:
            return bool(self.windows_installations())
        query = subprocess.run(
            ("dpkg-query", "-W", "-f=${db:Status-Status}", "slimdeo"),
            capture_output=True, text=True, timeout=30
        )
        check(query.returncode in (0, 1), f"Could not query Slimdeo package status: {query.stderr.strip()}")
        return query.returncode == 0 and query.stdout.strip() != "not-installed"

    def install(self, installer, version, log):
        if self.windows:
            try:
                run(installer, "/quiet", "/norestart", "/l*v", log)
            except subprocess.SubprocessError:
                print_msi_failure(log)
                raise
        else:
            packaged_version = run("dpkg-deb", "-f", installer, "Version", capture_output=True, text=True).stdout.strip()
            check(packaged_version == version, f"Expected a DEB {version}, found {packaged_version}")
            run("sudo", "apt-get", "install", "-y", "--no-install-recommends", installer)
        check(self.installed_versions() == [version], f"Expected a single installed Slimdeo {version}")
        launcher = self.installed_launcher()
        check(launcher.is_file(), "The installed launcher is missing")
        check(all(path.is_file() for path in self.desktop_files()), "The installed desktop integration is missing")
        if not self.windows:
            self.verify_deb_menu(launcher)

    def uninstall(self, log):
        launcher = self.installed_launcher()
        installed_files = (launcher, self.media_directory(launcher), *self.desktop_files())
        if self.windows:
            product_codes = list(self.windows_installations())
            check(len(product_codes) == 1, "Expected one Slimdeo Windows Installer registration")
            product_code = product_codes[0]
            uuid.UUID(product_code)
            msi = Path(os.environ["SystemRoot"]) / "System32" / "msiexec.exe"
            try:
                run(msi, "/x", product_code, "/quiet", "/norestart", "/l*v", log)
            except subprocess.SubprocessError:
                print_msi_failure(log)
                raise
        else:
            run("sudo", "apt-get", "remove", "-y", "slimdeo")
            check(not any(os.path.lexists(path) for path in installed_files),
                  "apt remove left the installed Slimdeo launcher or desktop integration")
            run("sudo", "apt-get", "purge", "-y", "slimdeo")
        check(not self.package_registered(), "Slimdeo is still registered after uninstalling")
        check(not any(os.path.lexists(path) for path in installed_files),
              "Uninstalling left the installed Slimdeo launcher or desktop integration")

    def cleanup(self, log):
        if not self.package_registered():
            return
        if self.windows:
            self.uninstall(log)
        else:
            # A failed postinst can leave the package registered before it is fully installed.
            run("sudo", "apt-get", "purge", "-y", "slimdeo")
            check(not self.package_registered(), "Cleanup left the temporary Slimdeo package registered")

    def launch_arguments(self, launcher, args, state, missing_media):
        env = os.environ.copy()
        host_environment = ("JAVA_HOME", "JDK_HOME", "JRE_HOME", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS",
                            "_JAVA_OPTIONS", "LD_LIBRARY_PATH", "FFMPEG_DATADIR")
        for variable in host_environment:
            env.pop(variable, None)
        java_options = []
        if isinstance(state, IsolatedProfile):
            check(not any(argument.startswith("--state-dir=") for argument in args),
                  "Default state qualification received an explicit state directory")
            java_options.append(state.configure(env))
        elif state is not None:
            args = (f"--state-dir={state}", *args)
        if missing_media is not None:
            # Simulate unavailable media tools for this invocation without replacing any installed file.
            java_options.append(f'-Dslimdeo.media.dir="{missing_media}"')
        if java_options:
            env["_JAVA_OPTIONS"] = " ".join(java_options)
        check(launcher.is_file(), f"Launcher not found: {launcher}")
        check((self.runtime_path(launcher) / "release").is_file(), "No Java runtime is bundled with the launcher")
        paths = []
        if self.windows:
            system = Path(os.environ["SystemRoot"])
            paths.extend((str(system / "System32"), str(system)))
        # Keep Xvfb's own environment intact. Only the application receives the isolated PATH.
        isolated_path = os.pathsep.join(paths)
        env["PATH"] = isolated_path
        for tool in ("java", "ffmpeg", "ffprobe"):
            check(shutil.which(tool, path=isolated_path) is None, f"Host {tool} is visible on the isolated PATH")
        return args, env

    def launch(self, launcher, *args, state=None, graphical=False, require_success=True, missing_media=None, **options):
        args, env = self.launch_arguments(launcher, args, state, missing_media)
        command = (launcher, *args)
        if graphical and not self.windows:
            command = ("xvfb-run", "-a", "/usr/bin/env", f"PATH={env['PATH']}", *command)
            env["PATH"] = os.environ["PATH"]
        if self.isolated_network:
            return launch_in_linux_network_namespace(command, env, require_success, **options)
        return run(*command, env=env, require_success=require_success, **options)

    def media_directory(self, launcher):
        return launcher.parent / "app/media" if self.windows else launcher.parent.parent / "lib/app/media"

    def media_executable(self, launcher, tool):
        executable = self.media_directory(launcher) / (tool + ".exe" if self.windows else tool)
        check(executable.is_file(), f"The bundled {tool} is missing: {executable}")
        return executable

    def runtime_path(self, launcher):
        return launcher.parent / "runtime" if self.windows else launcher.parent.parent / "lib" / "runtime"

    def app_receipt(self, launcher, path, status):
        data = read_receipt(path)
        check(data["status"] == status, f"Unexpected receipt status in {path.name}")
        check(data["javaVersion"].split(".")[0] == "25", "The installed app did not use Java 25")
        if "javaHome" in data:
            observed = Path(data["javaHome"])
            check(observed.samefile(self.runtime_path(launcher)), "The app did not run with the bundled Java")
        return data


def launch_in_linux_network_namespace(command, env, require_success, **options):
    check(sys.platform == "linux", "Isolated network qualification requires Linux")
    # Keep the runner connected. Drop back to its unprivileged user before launching any app code.
    verify_and_run = """
import os
import socket
import sys

if {name for _, name in socket.if_nameindex()} != {"lo"}:
    sys.exit("The qualification network namespace has an external interface")
os.execvpe(sys.argv[1], sys.argv[1:], os.environ)
"""
    environment = [f"{key}={env[key]}" for key in ("HOME", "PATH", "LANG", "_JAVA_OPTIONS") if key in env]
    return run("sudo", "--non-interactive", "unshare", "--net", f"--setgid={os.getgid()}",
               f"--setuid={os.getuid()}", "--", "/usr/bin/env", "-i", *environment,
               sys.executable, "-c", verify_and_run, *command, require_success=require_success, **options)


def print_msi_failure(log):
    if log.is_file():
        raw = log.read_bytes()
        encoding = "utf-16" if raw.startswith((b"\xff\xfe", b"\xfe\xff")) else "utf-8"
        print("\n".join(raw.decode(encoding, errors="replace").splitlines()[-100:]))


def prepare_sample(work, ffmpeg):
    source = work / "Original avec audio.mkv"
    run(ffmpeg, "-nostdin", "-v", "error", "-n",
        "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=25",
        "-f", "lavfi", "-i", "sine=frequency=350:sample_rate=48000",
        "-t", "4", "-c:v", "ffv1", "-pix_fmt", "yuv420p", "-c:a", "pcm_s16le", source)
    return source


def verify_float_audio_pipe(ffmpeg):
    source = "aevalsrc=0.1*sin(2*PI*370*t)|0.1*sin(2*PI*613*t):s=48000:d=0.1:c=stereo"
    pcm = run(ffmpeg, "-nostdin", "-v", "error", "-xerror", "-f", "lavfi", "-i", source,
              "-map", "0:a:0", "-c:a", "pcm_f32le", "-f", "f32le", "pipe:1", capture_output=True).stdout
    check(len(pcm) == 4_800 * 2 * 4, "The installed FFmpeg did not write the complete F32LE stereo signal")


def prepare_full_range_sample(work, ffmpeg):
    source = work / "Original 10 bits pleine plage.mkv"
    video = ("testsrc2=size=320x180:rate=25,format=yuv420p10le,"
             "setparams=range=full:colorspace=bt709:color_primaries=bt709:color_trc=bt709")
    run(ffmpeg, "-nostdin", "-v", "error", "-n", "-f", "lavfi", "-i", video,
        "-f", "lavfi", "-i", "sine=frequency=350:sample_rate=48000", "-t", "4",
        "-c:v", "ffv1", "-pix_fmt", "+yuv420p10le", "-color_range", "pc", "-c:a", "pcm_s16le", source)
    return source


def prepare_camera_sample(work, ffmpeg):
    source = work / "Original 4-2-2 avec timecode.mp4"
    # MP4 writes the explicit signal range in nclx and a single QuickTime timecode stream.
    run(ffmpeg, "-nostdin", "-v", "error", "-n", "-f", "lavfi", "-i", PROFESSIONAL_FIXTURE_FILTER,
        "-f", "lavfi", "-i", "sine=frequency=350:sample_rate=48000", "-t", "4",
        "-c:v", "ffv1", "-pix_fmt", "+yuv422p10le", "-color_range", "tv", "-c:a", "pcm_s16le",
        "-strict", "experimental", "-timecode", SAMPLE_TIMECODE, "-movflags", "+use_metadata_tags",
        "-metadata", f"{CAPTURE_TAG}={CAPTURE_GAMMA}", source)
    return source


def prepare_lut_sample(work, ffmpeg):
    source = work / "Original 4-2-2 pour LUT.mkv"
    lut = work / "LUT de recette.cube"
    run(ffmpeg, "-nostdin", "-v", "error", "-n", "-f", "lavfi", "-i", PROFESSIONAL_FIXTURE_FILTER, "-t", "4",
        "-c:v", "ffv1", "-pix_fmt", "+yuv422p10le", "-color_range", "tv", "-chroma_sample_location", "left",
        "-metadata:s:v:0", f"{CAPTURE_TAG}={CAPTURE_GAMMA}", source)
    # A test transform that reduces RGB levels, independent of any camera LUT.
    lut.write_text("""LUT_3D_SIZE 2
0 0 0
0.6 0 0
0 0.6 0
0.6 0.6 0
0 0 0.6
0.6 0 0.6
0 0.6 0.6
0.6 0.6 0.6
""", encoding="ascii")
    return source, lut


def prepare_media(work, ffmpeg):
    sample = prepare_sample(work, ffmpeg)
    filmed = work / "Original filmé.mkv"
    run(sys.executable, ROOT / "prepare-real-media.py", filmed, "--ffmpeg", ffmpeg)
    return sample, filmed


def smoke(desktop, launcher, state, report, language, *, use_saved_language=False):
    state_directory = state.state if isinstance(state, IsolatedProfile) else state
    conversion = state_directory / "execution-checkpoint.json"
    previous_conversion = conversion.read_bytes() if conversion.exists() else None
    language_options = [] if use_saved_language else [f"--language={language}"]
    desktop.launch(launcher, *language_options, f"--smoke-window={report}", state=state, graphical=True)
    receipt = desktop.app_receipt(launcher, report, "ready")
    check(receipt["languageTag"] == language, f"The packaged window did not use locale {language}")
    launch = preparation_receipt(state_directory / "launch-checkpoint.json", "LAUNCH")
    check(launch["status"] == "COMPLETE", "The packaged startup diagnostic did not complete")
    restore = preparation_receipt(state_directory / "restore-checkpoint.json", "RESTORE")
    check(restore["status"] in ("COMPLETE", "CANCELLED"), "The packaged restore diagnostic was not resolved")
    current_conversion = conversion.read_bytes() if conversion.exists() else None
    check(current_conversion == previous_conversion, "Opening the window altered the conversion diagnostic")
    return receipt


def preparation_receipt(path, scope):
    check(path.is_file() and 0 < path.stat().st_size <= 16 * 1024,
          "Missing or oversized preparation diagnostic")
    data = json.loads(path.read_text(encoding="utf-8"))
    check(data["format"] == "slimdeo-preparation-checkpoint" and data["schema"] == 1
          and data["scope"] == scope, "Unexpected preparation diagnostic schema or scope")
    permitted = {"format", "schema", "scope", "receipt", "status", "elapsed_ms", "phase",
                 "read_purpose", "bytes", "total_bytes", "read_elapsed_ms", "average_bps",
                 "batch_ms", "stage_ms", "since_change_ms", "activity", "operation_eta_ms",
                 "directories", "files", "candidates", "completed", "total"}
    check(set(data) <= permitted, "Unexpected field in anonymous preparation diagnostic")
    return data


def verify_failed_startup(desktop, launcher, state, report):
    report.write_text("occupied report\n", encoding="utf-8")
    before = report.read_bytes()
    result = desktop.launch(launcher, f"--smoke-window={report}", state=state,
                            require_success=False, timeout=30, capture_output=True, text=True)
    check(result.returncode != 0 and report.read_bytes() == before,
          "The packaged startup accepted an occupied report path")
    launch = preparation_receipt(state / "launch-checkpoint.json", "LAUNCH")
    check(launch["status"] == "FAILED", "Early startup failure was not recorded anonymously")
    check(not (state / "restore-checkpoint.json").exists(), "Invalid startup reached queue restoration")


def convert(desktop, launcher, state, source, output, report, previous,
            *, expected_video=None, lut=None, require_passage_scores=True, target=95):
    before = digest(source)
    arguments = [f"--qualify-input={source}", f"--qualify-output={output}", f"--qualify-report={report}"]
    if target != 95:
        arguments.append(f"--qualify-target={target}")
    if lut is not None:
        lut_hash = digest(lut)
        arguments.append(f"--qualify-lut={lut}")
    desktop.launch(launcher, *arguments, state=state)
    receipt = desktop.app_receipt(launcher, report, "published")
    check(receipt["bundledMedia"] == "true", "The application did not select its private media runtime")
    for tool in ("ffmpeg", "ffprobe"):
        check(Path(receipt[f"{tool}Path"]).samefile(desktop.media_executable(launcher, tool)),
              f"The application did not use bundled {tool}")
    check(before == digest(source), "The original media was modified")
    if lut is not None:
        check(digest(lut) == lut_hash == receipt.get("lutSha256"), "The approved LUT changed during conversion")
    check(receipt["targetVmaf"] == str(target), "The installed app used the wrong VMAF threshold")
    check(Decimal(target) <= Decimal(receipt["vmaf"]) <= Decimal("100"), f"Whole-video VMAF did not reach {target}")
    if require_passage_scores:
        check(all(Decimal("0") <= Decimal(receipt[key]) <= Decimal("100") for key in ("vmafP5", "weakestVmaf")),
              "The installed app did not report valid passage scores")
    check(0 < output.stat().st_size == int(receipt["candidateBytes"]) < source.stat().st_size
          == int(receipt["sourceBytes"]), "The published output must be smaller and match its report")
    fields = "codec_name,profile,width,height,pix_fmt,color_range,color_space,color_primaries,color_transfer,avg_frame_rate"
    output_streams = run(desktop.media_executable(launcher, "ffprobe"), "-v", "error", "-select_streams", "v:0",
                         "-show_entries", f"stream={fields}", "-of", "json", output,
                         capture_output=True, text=True).stdout
    video = json.loads(output_streams)["streams"]
    check(len(video) == 1 and video[0].get("codec_name") == "av1", "The published video is not AV1")
    if expected_video:
        check(all(video[0].get(key) == value for key, value in expected_video.items()),
              f"The published video changed the qualified picture format: {video[0]}")
    check(bool(receipt["previousBatch"]) == previous, "The local batch state was not carried forward as expected")
    if previous:
        uuid.UUID(receipt["previousBatch"])
    return receipt


def exercise_publication_refusals(desktop, launcher, work, state):
    cases = work / "refusal-media"
    prepare_refusal_sources(cases, desktop.media_executable(launcher, "ffmpeg"))
    scenarios = ((QUALITY_SOURCE, 99, "BELOW_QUALITY_TARGET"), (SIZE_SOURCE, 95, "NO_SIZE_GAIN"))
    protected = file_hashes(cases / name for name, _, _ in scenarios)
    lines = []
    for name, target, expected in scenarios:
        source = cases / name
        source_bytes = source.stat().st_size
        output = cases / f"output-{name}"
        report = cases / f"{name}.txt"
        case_state = state / source.stem
        process = desktop.launch(launcher, f"--qualify-input={source}", f"--qualify-output={output}",
                                 f"--qualify-target={target}", f"--qualify-report={report}", state=case_state,
                                 require_success=False)
        receipt = desktop.app_receipt(launcher, report, "rejected")
        check(process.returncode != 0 and not output.exists()
              and receipt["detail"] in {"NO_SIZE_GAIN", "BELOW_QUALITY_TARGET"},
              f"Unexpected verdict for {name}: {receipt.get('detail')}")
        check(receipt["bundledMedia"] == "true" and receipt["targetVmaf"] == str(target),
              f"Unexpected recipe or media tools for {name}")
        evidence = refusal_evidence(case_state, target, source_bytes)
        final = receipt["detail"], Decimal(receipt["vmaf"]), int(receipt["candidateBytes"])
        check(int(receipt["sourceBytes"]) == source_bytes and final in evidence,
              f"Final refusal for {name} has no matching full-file attempt")
        observed = next((entry for entry in evidence if entry[0] == expected
                         and (expected != "BELOW_QUALITY_TARGET" or entry[2] < source_bytes)), None)
        check(observed is not None, f"Missing measured {expected} refusal for {name}")
        lines.append(f"{name}: {observed[0]} at target {target}, whole-video VMAF {observed[1]}, "
                     f"{source_bytes} to {observed[2]} candidate bytes.")
    verify_preserved(protected)
    check(not list(cases.glob(".slimdeo-*")), "A rejected conversion left a workspace")
    return lines


def refusal_evidence(state, target, source_bytes):
    observed = []
    for path in sorted(state.glob("attempt-*.properties")):
        attempt = read_receipt(path)
        if attempt.get("scope") != "FULL_FILE":
            continue
        check(attempt["outcome"] == "REJECTED" and attempt["target_vmaf"] == str(target)
              and attempt["vmaf_coverage"] == "FULL_FILE" and int(attempt["measured_source_bytes"]) == source_bytes,
              "Unexpected full-file attempt in refusal qualification")
        score = Decimal(attempt["vmaf_score"])
        candidate = int(attempt["candidate_bytes"])
        reason = "BELOW_QUALITY_TARGET" if score < target else "NO_SIZE_GAIN"
        check(0 <= score <= 100 and candidate > 0 and (score < target or candidate >= source_bytes)
              and attempt["outcome_code"] == reason, "The refusal contradicts the measured quality or size")
        observed.append((reason, score, candidate))
    return observed


def restore_media_fixture(work, name):
    source = work / name
    resource = MEDIA_FIXTURES / f"{name}.gz.b64"
    source.write_bytes(gzip.decompress(base64.b64decode(resource.read_bytes())))
    return source


def refuse_source_metadata(desktop, launcher, state, source, output, report, reason):
    process = desktop.launch(launcher, f"--qualify-input={source}", f"--qualify-output={output}",
                             f"--qualify-report={report}", state=state, require_success=False)
    desktop.app_receipt(launcher, report, "rejected")
    generation = uuid.UUID(read_receipt(state / "batch.properties")["batch.generation"])
    row = read_receipt(state / f"row-{generation}-0.properties")
    check(process.returncode != 0 and not output.exists()
          and row.get("row.issue.videoMetadataReason") == f"UNSUPPORTED_SOURCE_{reason}",
          f"The installed app did not refuse the source as {reason}")
    return row


def exercise_h264_camera_clock(desktop, launcher, work):
    marker = restore_media_fixture(work, "sony-empty-clock.mp4")
    midnight = restore_media_fixture(work, "sony-midnight.mp4")
    state = work / "h264-camera-state"
    output = work / "h264-camera-AV1.mkv"
    receipt = convert(desktop, launcher, state, marker, output, work / "h264-camera.txt", previous=False)
    verify_camera_data(desktop.media_executable(launcher, "ffmpeg"),
                       desktop.media_executable(launcher, "ffprobe"), marker, output)

    protected = file_hashes((midnight, output))
    refuse_source_metadata(desktop, launcher, state, midnight, work / "h264-midnight-AV1.mkv",
                           work / "h264-midnight.txt", "UNSUPPORTED_VIDEO_FRAME_METADATA")
    verify_preserved(protected)
    return (f"The installed app qualified H.264 Picture Timing with VMAF {receipt['vmaf']} and unchanged rtmd packet data. "
            "It refused a complete midnight clock before publication and preserved both the source and the prior output.")


def exercise_pixel_slow_motion(desktop, launcher, work):
    source = restore_media_fixture(work, "pixel-single-mett-slow-motion.mp4")
    missing = restore_media_fixture(work, "pixel-single-mett-missing-sample.mp4")
    state = work / "pixel-slow-motion-state"
    output = work / "pixel-slow-motion-AV1.mkv"
    expected_video = {"width": 72, "height": 96, "pix_fmt": "yuv420p", "color_range": "pc",
                      "color_space": "bt709", "color_primaries": "bt709", "color_transfer": "bt709"}
    receipt = convert(desktop, launcher, state, source, output, work / "pixel-slow-motion.txt",
                      previous=False, expected_video=expected_video, require_passage_scores=False)
    ffmpeg = desktop.media_executable(launcher, "ffmpeg")
    ffprobe = desktop.media_executable(launcher, "ffprobe")
    rotation = run(ffprobe, "-v", "error", "-select_streams", "v:0", "-show_entries",
                   "stream_side_data=side_data_type", "-of", "json", output,
                   capture_output=True, text=True).stdout
    check(not json.loads(rotation)["streams"][0].get("side_data_list"),
          "The portrait MKV still relies on stream-side display instructions")
    verify_camera_data(ffmpeg, ffprobe, source, output, packet_hashes=True)
    movie = read_camera_archive(ffmpeg, output, "source-mp4-moov.mp4box")
    check(movie[4:8] == b"moov" and source.read_bytes().endswith(movie),
          "The camera archive changed the fixture's trailing MP4 movie box")
    protected = file_hashes((source, missing, output))
    refuse_source_metadata(desktop, launcher, state, missing, work / "pixel-missing-sample-AV1.mkv",
                           work / "pixel-missing-sample.txt", "METT_SAMPLE_TIMELINE")
    exercise_pixel_transfer_conflict(desktop, launcher, state, source, work)
    verify_preserved(protected)
    return (f"The installed app published the single-mett slow-motion fixture in portrait at VMAF {receipt['vmaf']}, "
            "with full-range BT.709 and unchanged mett packet data and timing. It refused a missing sample and a "
            "BT.709/sRGB transfer conflict, recorded both transfers, and preserved the originals and first export.")


def exercise_pixel_transfer_conflict(desktop, launcher, state, source, work):
    conflicting = work / "pixel-transfer-conflict.mp4"
    coherent = bytes.fromhex("6e636c7800010001000180")  # Full-range BT.709 nclx in the synthetic fixture.
    data = source.read_bytes()
    check(data.count(coherent) == 1, "Expected one full-range BT.709 declaration in the Pixel fixture")
    srgb = bytes.fromhex("6e636c780001000d000180")
    conflicting.write_bytes(data.replace(coherent, srgb))
    protected = file_hashes((conflicting,))
    row = refuse_source_metadata(desktop, launcher, state, conflicting, work / "pixel-transfer-conflict-AV1.mkv",
                                 work / "pixel-transfer-conflict.txt", "MP4_COLOR_DECLARATION")
    check(row.get("row.issue.mp4TransferConflict") == "true"
          and row.get("row.media.video.container_color_transfer") == "iec61966-2-1"
          and row.get("row.media.video.bitstream_color_transfer") == "bt709",
          "The installed app did not record the two independent MP4 transfer declarations")
    verify_preserved(protected)


def limited_srgb_fixture(full_range_fixture, portrait):
    data = bytearray(full_range_fixture)
    full_bt709 = bytes.fromhex("6e636c7800010001000180")
    check(data.count(full_bt709) == 1, "Expected the synthetic full-range BT.709 declaration")
    data = data.replace(full_bt709, bytes.fromhex("6e636c780001000d000100"))
    vps = data.index(b"hvcC") + 4 + 23
    check(data[vps] & 63 == 32 and unpack_from(">H", data, vps + 1)[0] == 1, "Unexpected synthetic VPS")
    sps = vps + 5 + unpack_from(">H", data, vps + 3)[0]
    vui = sps + 5 + 28
    check(data[sps] & 63 == 33 and data[vui:vui + 4] == bytes.fromhex("6e020202"), "Unexpected synthetic SPS")
    data[vui] = 0x6a
    data[vui + 2] = 0x1a
    if not portrait:
        metadata, audio, video = (match.start() for match in re.finditer(rb"tkhd", data))
        check(metadata < audio < video and data[video + 44:video + 52] == bytes.fromhex("0000000000010000"),
              "Unexpected synthetic video display matrix")
        pack_into(">9i", data, video + 44, 1 << 16, 0, 0, 0, 1 << 16, 0, 0, 0, 1 << 30)
    return data


def exercise_pixel_limited_srgb(desktop, launcher, work, portrait, target):
    label = "portrait" if portrait else "landscape"
    test_name = f"pixel-limited-srgb-{label}-{target}"
    original = work / "pixel-single-mett-slow-motion.mp4"
    source = work / f"{test_name}.mp4"
    source.write_bytes(limited_srgb_fixture(original.read_bytes(), portrait))
    state = work / f"{test_name}-state"
    output = work / f"{test_name}-AV1.mkv"
    width, height = (72, 96) if portrait else (96, 72)
    expected_video = dict(width=width, height=height, pix_fmt="yuv420p", color_range="tv",
                          color_space="bt709", color_primaries="bt709", color_transfer="iec61966-2-1")
    receipt = convert(desktop, launcher, state, source, output, work / f"{test_name}.txt",
                      previous=False, expected_video=expected_video, require_passage_scores=False, target=target)
    verify_camera_data(desktop.media_executable(launcher, "ffmpeg"),
                       desktop.media_executable(launcher, "ffprobe"), source, output, packet_hashes=True)
    generation = uuid.UUID(read_receipt(state / "batch.properties")["batch.generation"])
    row = read_receipt(state / f"row-{generation}-0.properties")
    proof = "row.result.receipt."
    check(row[proof + "coverage"] == "FULL_FILE" and row[proof + "expectedFrames"] == row[proof + "measuredFrames"] == "30",
          "The installed app did not retain the complete Pixel publication proof")
    return (f"The installed app published the limited sRGB single-mett {label} fixture at VMAF {receipt['vmaf']} "
            f"(target {target}) with preserved color, camera data and full-frame proof under a colored host environment.")


def verify_camera_timecode(ffmpeg, ffprobe, source, output):
    raw = run(ffprobe, "-v", "error", "-show_entries",
              f"stream=codec_type:stream_tags=TIMECODE,filename,mimetype:format_tags={CAPTURE_TAG}",
              "-of", "json", output, capture_output=True, text=True).stdout
    media = json.loads(raw)
    tracks = media["streams"]
    video = next(track for track in tracks if track["codec_type"] == "video")
    tags = {key.lower(): value for key, value in video.get("tags", {}).items()}
    check(tags.get("timecode") == SAMPLE_TIMECODE, "The published video did not preserve the timecode label")
    metadata = {key.lower(): value for key, value in media["format"].get("tags", {}).items()}
    check(metadata.get(CAPTURE_TAG) == CAPTURE_GAMMA, "The preservation mode changed the source's capture tag")
    attachments = [track.get("tags", {}) for track in tracks if track.get("codec_type") == "attachment"]
    check(attachments == [{"filename": "slimdeo-camera-data.zip", "mimetype": "application/zip"}],
          "The published video is missing its camera data attachment")
    verify_camera_data(ffmpeg, ffprobe, source, output)


def verify_camera_data(ffmpeg, ffprobe, source, output, *, packet_hashes=False):
    hashes = ("-show_data_hash", "SHA256") if packet_hashes else ()
    original_data = run(ffprobe, "-v", "error", "-show_optional_fields", "always", "-select_streams", "d",
                        "-show_streams", "-show_packets", "-show_data", *hashes, "-of", "xml", source,
                        capture_output=True).stdout
    check(read_camera_archive(ffmpeg, output, "data-tracks.xml") == original_data,
          "The archived report changed the camera data packets or stream metadata")


def read_camera_archive(ffmpeg, output, member):
    with tempfile.TemporaryDirectory(prefix="camera-attachment-", dir=output.parent) as temp:
        archive = Path(temp) / "archive.zip"
        run(ffmpeg, "-nostdin", "-v", "error", "-n", "-dump_attachment:t:0", archive, "-i", output,
            "-map", "0:v:0", "-c", "copy", "-frames:v", "1", "-f", "null", "-")
        with ZipFile(archive) as saved:
            return saved.read(member)


def first_frame_luma(ffmpeg, media):
    data = run(ffmpeg, "-nostdin", "-v", "error", "-i", media, "-an", "-frames:v", "1", "-vf",
               "signalstats,metadata=mode=print:key=lavfi.signalstats.YAVG:file=-", "-f", "null", "-",
               capture_output=True, text=True).stdout.splitlines()
    value = next((line.split("=", 1)[1] for line in data if line.startswith("lavfi.signalstats.YAVG=")), None)
    check(value is not None, f"The first frame of {media.name} had no measured luma")
    return Decimal(value)


def verify_lut_rendering(ffmpeg, ffprobe, source, output):
    check(first_frame_luma(ffmpeg, output) < first_frame_luma(ffmpeg, source) * Decimal("0.8"),
          "The published output did not visibly apply the selected test LUT")
    tags = run(ffprobe, "-v", "error", "-select_streams", "v:0", "-show_entries", f"stream_tags={CAPTURE_TAG}",
               "-of", "json", output, capture_output=True, text=True).stdout
    check(not json.loads(tags)["streams"][0].get("tags"), "The rendered video still claims the source's capture tag")
    metadata = ElementTree.fromstring(read_camera_archive(ffmpeg, output, "source-metadata.xml"))
    check(any(tag.get("key", "").lower() == CAPTURE_TAG and tag.get("value") == CAPTURE_GAMMA
              for tag in metadata.iter("tag")), "The rendered video did not archive the source's capture tag")


def approve_retry(desktop, launcher, state, source, output, report, empty_media):
    process = desktop.launch(launcher, f"--qualify-input={source}", f"--qualify-output={output}",
                             f"--qualify-report={report}", state=state, require_success=False,
                             missing_media=empty_media)
    receipt = desktop.app_receipt(launcher, report, "failed")
    check(process.returncode != 0 and not output.exists() and "FFMPEG_MISSING" in receipt["detail"],
          "Qualification did not save a retryable batch before producing a video")
    directory = state.state if isinstance(state, IsolatedProfile) else state
    plan = read_receipt(directory / "batch.properties")
    check(plan["batch.target"] == "95" and plan["batch.audio"] == "AUTO" and plan["batch.rows"] == "1",
          "The approved qualification batch has unexpected settings")
    return str(uuid.UUID(plan["batch.id"]))


def verify_occupied_resume(desktop, launcher, state, source, output, report, expected_batch):
    process = desktop.launch(launcher, f"--qualify-input={source}", f"--qualify-output={output}",
                             f"--qualify-report={report}", state=state, require_success=False)
    receipt = desktop.app_receipt(launcher, report, "conflict")
    check(process.returncode != 0 and receipt["batchResumed"] == "true" and receipt["previousBatch"] == expected_batch,
          "The upgraded application did not report the occupied destination on the approved batch")


def qualification_state(desktop, launcher, state, mode, archived_ids=()):
    java = shutil.which("java")
    check(java is not None, "The qualification state helper requires the CI JDK")
    application = find_single(desktop.media_directory(launcher).parent, "slimdeo-*.jar")
    run(java, "--class-path", application, ROOT / "QualificationState.java", state, mode, *sorted(archived_ids))


def record_environment(desktop, windows_arm=False):
    lines = [f"Host: {platform.platform()} ({platform.machine()})"]
    if desktop.windows:
        host = run("pwsh", "-NoProfile", "-Command",
                   "(Get-CimInstance Win32_OperatingSystem).Caption", capture_output=True, text=True).stdout.strip()
        lines.append(host)
    if windows_arm:
        lines.append("Windows 11 Arm. Exact Windows x64 package tested with emulation.")
    if revision := os.environ.get("SLIMDEO_SOURCE_REVISION"):
        lines.append(f"Source revision: {revision}")
    return lines


def verify_preserved(hashes):
    for path, expected in hashes.items():
        check(path.is_file() and digest(path) == expected, f"Qualification file changed: {path.name}")


def file_hashes(paths):
    return {path: digest(path) for path in paths}


def build_revision(receipt):
    check(receipt.get("version") == VERSION, "The installed app reports an unexpected build version")
    revision = receipt.get("revision", "")
    check(re.fullmatch(r"(?:[0-9a-f]{40}|[0-9a-f]{64})", revision),
          "The installed app did not report a full Git revision")
    expected = os.environ.get("SLIMDEO_SOURCE_REVISION")
    check(not expected or revision == expected, "The installed app and build receipt reference different revisions")
    return revision


def signature_status(desktop, installer):
    if desktop.windows:
        env = os.environ | {"SLIMDEO_SIGNATURE_TARGET": str(installer)}
        details = run("pwsh", "-NoProfile", "-Command", """
            $ErrorActionPreference = 'Stop'
            $signature = Get-AuthenticodeSignature -LiteralPath $env:SLIMDEO_SIGNATURE_TARGET
            Write-Output ($signature.Status.ToString())
            if ($signature.SignerCertificate) { Write-Output $signature.SignerCertificate.Thumbprint }
            """, env=env, capture_output=True, text=True).stdout.splitlines()
        check(details and details[0], "Authenticode returned no signature status")
        return f"EXE Authenticode: {' '.join(details)}"
    members = run("ar", "t", installer, capture_output=True, text=True).stdout.splitlines()
    signing_members = [name for name in members if name.startswith("_gpg")]
    return f"DEB embedded signature members: {', '.join(signing_members) or 'none'}"


def rollback_copy(desktop, previous, profile, source, work):
    rollback = IsolatedProfile(work / "rollback-profile", desktop.windows)
    shutil.copytree(profile.state, rollback.state)
    candidate_hashes = file_hashes(path for path in profile.state.rglob("*") if path.is_file())
    copied_hashes = {rollback.state / path.relative_to(profile.state): value
                     for path, value in candidate_hashes.items()}
    verify_preserved(copied_hashes)
    schema = read_receipt(rollback.state / "batch.properties")["schema"]
    check(int(schema) >= 4, "The rollback fixture does not exercise a state newer than the public beta")

    desktop.install(previous, PREVIOUS_VERSION, work / "install-rollback.log")
    launcher = desktop.installed_launcher()
    control = IsolatedProfile(work / "rollback-control-profile", desktop.windows)
    control_report = work / "rollback-control.txt"
    desktop.launch(launcher, "--language=en", f"--smoke-window={control_report}", state=control, graphical=True)
    check(desktop.app_receipt(launcher, control_report, "ready")["language"] == "en",
          "The public beta failed its English smoke test before the rollback attempt")
    report, output = work / "rollback-not-written.txt", work / "rollback-not-published.mkv"
    attempt = desktop.launch(launcher, f"--qualify-input={source}", f"--qualify-output={output}",
                             f"--qualify-report={report}", state=rollback, require_success=False,
                             capture_output=True, text=True)
    check(attempt.returncode != 0 and not output.exists() and not report.exists(),
          "The public beta accepted an unsupported candidate state")
    diagnostic = next((line for line in attempt.stderr.splitlines() if line.startswith("Slimdeo: ")), None)
    check(diagnostic is None or "CORRUPT" in diagnostic, "The public beta exited for an unrelated error")
    check(copied_hashes == file_hashes(path for path in rollback.state.rglob("*") if path.is_file()),
          "The public beta changed the unsupported copy of the state")
    desktop.uninstall(work / "uninstall-rollback.log")
    verify_preserved(candidate_hashes | copied_hashes)
    code = "CORRUPT" if diagnostic is not None else f"exit {attempt.returncode}, no launcher diagnostic"
    return (f"The public beta launched on a fresh profile and refused copied schema {schema} ({code}) "
            "without changing it or publishing a file.")


def wait_for_native_conversion(process, row, output):
    deadline = time.monotonic() + 30
    while process.poll() is None and time.monotonic() < deadline:
        for marker in output.parent.glob(".slimdeo-*/.media-command"):
            try:
                # The complete marker confirms that FFmpeg or ffprobe has started in the private workspace.
                if (re.fullmatch(r"starting\n[1-9][0-9]*", marker.read_text(encoding="utf-8"))
                        and read_receipt(row)["row.phase"] == "RUNNING"):
                    return
            except (FileNotFoundError, PermissionError):
                # The native command may finish while its staging marker is being sampled.
                continue
        time.sleep(0.01)
    raise RuntimeError("The installed conversion did not reach an interruptible native command")


def stop_launched_conversion(process):
    check(process.poll() is None, "The installed conversion exited before interruption")
    os.killpg(process.pid, signal.SIGKILL)
    check(process.wait(timeout=15) == -signal.SIGKILL,
          "The installed conversion did not exit with the interruption signal")


def interrupt_conversion(desktop, launcher, profile, source, output, report, work):
    plan = read_receipt(profile.state / "batch.properties")
    generation = str(uuid.UUID(plan["batch.generation"]))
    row_id = str(uuid.UUID(plan["0.entry.id"]))
    row = profile.state / f"row-{generation}-0.properties"
    arguments = (f"--qualify-input={source}", f"--qualify-output={output}", f"--qualify-report={report}")
    arguments, env = desktop.launch_arguments(launcher, arguments, profile, None)
    check(not output.exists() and not list(output.parent.glob(".slimdeo-*")),
          "The crash scenario requires an unused destination directory")
    with (work / "interruption.log").open("wb") as log, (
            WindowsProcessJob() if desktop.windows else nullcontext()) as job:
        options = dict(env=env, stdout=log, stderr=subprocess.STDOUT)
        process = (job.start((launcher, *arguments), **options) if job is not None
                   else subprocess.Popen((launcher, *arguments), start_new_session=True, **options))
        try:
            wait_for_native_conversion(process, row, output)
            if job is not None:
                job.stop(process)
            else:
                stop_launched_conversion(process)
        finally:
            # The Windows job owns cleanup even if the native marker check fails.
            if job is None and process.poll() is None:
                stop_launched_conversion(process)
    stored = read_receipt(row)
    check(stored["row.phase"] == "RUNNING" and stored["row.id"] == row_id
          and stored["batch.id"] == plan["batch.id"] and not report.exists() and not output.exists(),
          "The installed process did not leave the expected interrupted row")
    return row_id


def upgrade_cycle(desktop, installer, previous, image, work):
    image_launcher = desktop.image_launcher(image)
    source, real = prepare_media(work, desktop.media_executable(image_launcher, "ffmpeg"))
    profile = IsolatedProfile(work / "isolated profile", desktop.windows)
    state = profile.state
    collision_state = work / "occupied-destination-state"
    empty_media = work / "unavailable media tools"
    empty_media.mkdir()
    lines = record_environment(desktop)
    image_receipt = smoke(desktop, image_launcher, work / "image-state", work / "image.txt", "en")
    revision = build_revision(image_receipt)
    verify_failed_startup(desktop, image_launcher, work / "failed-startup-state", work / "occupied-report.txt")
    lines.append(f"App image launched in English with embedded Java {image_receipt['javaVersion']}")
    lines.append(f"App image identity: Slimdeo {image_receipt['version']}, Git {revision}.")
    lines.append(signature_status(desktop, installer))

    desktop.install(previous, PREVIOUS_VERSION, work / "install-prior.log")
    prior_launcher = desktop.installed_launcher()
    previous_output = work / "published-by-beta.mkv"
    previous_report = work / "published-by-beta.txt"
    convert(desktop, prior_launcher, profile, source, previous_output, previous_report, previous=False)
    prior_attempts = file_hashes(state.glob("attempt-*.properties"))
    check(prior_attempts, "The public beta did not save its previous conversion attempts")
    real_output = work / "filmé-AV1.mkv"
    prior_pending_report = work / "pending-in-beta.txt"
    approved_id = approve_retry(desktop, prior_launcher, profile, real, real_output, prior_pending_report, empty_media)
    occupied = work / "occupied-AV1.mkv"
    collision_id = approve_retry(desktop, prior_launcher, collision_state, source, occupied,
                                 work / "occupied-in-beta.txt", empty_media)
    occupied.write_bytes(b"Already occupied before the upgrade\n")
    old_state = file_hashes((*state.glob("*.properties"), *collision_state.glob("*.properties")))
    previous_hashes = file_hashes((source, real, previous_output, previous_report, prior_pending_report, occupied))
    audio_output = work / "audio-AV1.mkv"

    desktop.install(installer, VERSION, work / "install-upgrade.log")
    launcher = desktop.installed_launcher()
    verify_preserved(previous_hashes | old_state | prior_attempts)
    languages = catalog_languages(desktop, launcher)
    for language in languages:
        receipt = smoke(desktop, launcher, profile, work / f"installed-{language}.txt", language)
        check(build_revision(receipt) == revision, "The installed build differs from the qualified app image")
    lines.append(f"Upgraded {previous.name} ({digest(previous)}) to {installer.name} ({digest(installer)}).")
    lines.append("The public beta published with its own tools and saved a retryable approved batch at target 95. "
                 "The exact upgrade preserved the previous output, attempt journal and approved state bytes.")
    relative_state = profile.state.relative_to(profile.home)
    lines.append(f"Default state resolved in an isolated profile at {relative_state}, without --state-dir.")
    lines.append(f"Installed GUI launched with embedded Java in {', '.join(languages)}.")
    verify_occupied_resume(desktop, launcher, collision_state, source, occupied, work / "occupied-after-upgrade.txt",
                           collision_id)
    verify_preserved(previous_hashes)
    lines.append("The upgraded launcher retained the approved batch ID and reported its occupied destination. "
                 "The original and occupied destination SHA-256 stayed unchanged.")

    ffmpeg = desktop.media_executable(launcher, "ffmpeg")
    ffprobe = desktop.media_executable(launcher, "ffprobe")
    verify_float_audio_pipe(ffmpeg)
    lines.append("The installed FFmpeg returned the complete native-rate F32LE stereo signal on stdout.")
    lines.extend(exercise_publication_refusals(desktop, launcher, work, work / "refusals-state"))
    lines.append(exercise_h264_camera_clock(desktop, launcher, work))
    with patch.dict(os.environ, {"AV_LOG_FORCE_COLOR": "1"}):
        os.environ.pop("AV_LOG_FORCE_NOCOLOR", None)
        lines.append(exercise_pixel_slow_motion(desktop, launcher, work))
        lines.extend(exercise_pixel_limited_srgb(desktop, launcher, work, portrait, target)
                     for target in (95, 97) for portrait in (False, True))
    full_range = prepare_full_range_sample(work, ffmpeg)
    camera = prepare_camera_sample(work, ffmpeg)
    lut_source, lut = prepare_lut_sample(work, ffmpeg)
    conversions = ((real, real_output, work / "filmé-report.txt"),
                   (source, audio_output, work / "audio-report.txt"),
                   (full_range, work / "10-bits-AV1.mkv", work / "10-bits-report.txt"),
                   (camera, work / "4-2-2-AV1.mkv", work / "4-2-2-report.txt"),
                   (lut_source, work / "LUT-AV1.mkv", work / "LUT-report.txt"))
    qualified_formats = {full_range: FULL_RANGE_VIDEO, camera: PROFESSIONAL_VIDEO, lut_source: PROFESSIONAL_VIDEO}
    archived_ids = set()
    for input_file, output, report in conversions:
        receipt = convert(desktop, launcher, profile, input_file, output, report, previous=True,
                          expected_video=qualified_formats.get(input_file), lut=lut if input_file == lut_source else None)
        check((receipt["batchResumed"] == "true") == (input_file == real),
              "Expected the previous batch to resume and each other sample to start a new batch")
        if input_file == real:
            check(receipt["previousBatch"] == approved_id, "The resumed batch is not the public beta's approved batch")
        else:
            archived_ids.add(receipt["previousBatch"])
        if input_file == camera:
            verify_camera_timecode(ffmpeg, ffprobe, camera, output)
        elif input_file == lut_source:
            verify_lut_rendering(ffmpeg, ffprobe, lut_source, output)
        lines.append(
            f"{input_file.name}: VMAF {receipt['vmaf']}, {receipt['sourceBytes']} to "
            f"{receipt['candidateBytes']} bytes, p5 {receipt['vmafP5']}, "
            f"weakest window {receipt['weakestVmaf']} at {receipt['weakestStart']}. "
            f"FFmpeg {receipt['ffmpegVersion']}; ffprobe {receipt['ffprobeVersion']}."
        )
    lines.append("Conversions used only the media executables installed by Slimdeo with no host Java or FFmpeg on PATH.")
    lines.append("The 10-bit AV1 output retains the original full signal range and BT.709 color specifications.")
    lines.append("The 4:2:2 conversion retains 10 bits, is encoded as AV1 Professional and archives the timecode track.")
    lines.append("The installed tool applies the selected test LUT and verifies the transformed result.")
    check(len(archived_ids) == len(conversions) - 1
          and {file.stem.removeprefix("archive-") for file in state.glob("archive-*.properties")} == archived_ids
          and {file.stem.removeprefix("report-") for file in state.glob("report-*.properties")} == archived_ids,
          "The installed app did not preserve each previous batch in its history")
    lines.append(f"The installed app retained {len(archived_ids)} previous batches after starting new ones.")
    preserved = previous_hashes | prior_attempts | file_hashes(path for conversion in conversions for path in conversion)
    preserved[lut] = digest(lut)

    # Preferences and archived reports arrived after the public beta. Exercise those data with the new installer.
    qualification_state(desktop, launcher, state, "seed", archived_ids)
    crash_exports = work / "crash-exports"
    crash_exports.mkdir()
    candidate_pending = crash_exports / "pending-reinstall.mkv"
    candidate_pending_id = approve_retry(desktop, launcher, profile, source, candidate_pending,
                                        work / "pending-in-candidate.txt", empty_media)
    candidate_archives = {file.stem.removeprefix("archive-") for file in state.glob("archive-*.properties")}
    check(candidate_archives > archived_ids and len(candidate_archives) == len(archived_ids) + 1,
          "Preparing the candidate's retry did not retain the current report")
    saved_data = file_hashes(state.glob("*.properties"))
    verify_preserved(preserved)
    desktop.uninstall(work / "uninstall.log")
    verify_preserved(preserved | saved_data)
    lines.append(rollback_copy(desktop, previous, profile, source, work))
    verify_preserved(preserved | saved_data)
    desktop.install(installer, VERSION, work / "reinstall.log")
    verify_preserved(preserved | saved_data)
    launcher = desktop.installed_launcher()
    qualification_state(desktop, launcher, state, "verify", candidate_archives)
    smoke(desktop, launcher, profile, work / "reinstalled.txt", "pl", use_saved_language=True)
    candidate_row = interrupt_conversion(desktop, launcher, profile, source, candidate_pending,
                                        work / "interrupted-qualification.txt", work)
    pending_receipt = convert(desktop, launcher, profile, source, candidate_pending, work / "resumed-reinstalled.txt",
                              previous=True)
    check(pending_receipt["batchResumed"] == "true" and pending_receipt["previousBatch"] == candidate_pending_id,
          "The reinstalled candidate lost its pending batch")
    check(read_receipt(state / "batch.properties")["0.entry.id"] == candidate_row
          and not list(crash_exports.glob(".slimdeo-*")) and not list(state.glob("workspaces/*.properties")),
          "Recovery changed the row identity or left the old private workspace")
    preserved[candidate_pending] = digest(candidate_pending)
    lines.append("The same-package reinstall preserved archived reports, the Polish language, the enabled wake "
                 "preference and a retryable job. The reinstalled launcher used Polish and resumed the saved ID.")
    lines.append("The installed process was interrupted during a live native command. Restart resumed the same "
                 "batch and row and removed the private workspace and its recovery record.")

    purge = work / "purge.txt"
    foreign = state / "other-app-data.txt"
    foreign.write_text("Unrelated data in the isolated user profile.\n", encoding="utf-8")
    preserved[foreign] = digest(foreign)
    desktop.launch(launcher, f"--purge-local-data={purge}", state=profile)
    check(read_receipt(purge)["status"] == "purged", "The app did not confirm local data purge")
    check(not list(state.glob("*.properties")), "The local state still contains Slimdeo records")
    check(not list(state.glob("workspaces/*.properties")), "The local state still contains workspace records")
    check(not list(state.glob("*-checkpoint.json")), "The local state still contains anonymous diagnostics")
    # Journal files were checked up to explicit purging. External evidence and unrelated data must survive it.
    preserved = {path: hash_value for path, hash_value in preserved.items()
                 if path == foreign or not path.is_relative_to(state)}
    verify_preserved(preserved)
    desktop.uninstall(work / "uninstall-reinstalled.log")
    verify_preserved(preserved)
    lines.append("Local data purged, package and shortcuts uninstalled, original media and exports preserved.")

    desktop.install(installer, VERSION, work / "install-fresh.log")
    launcher = desktop.installed_launcher()
    if not desktop.windows:
        offline = Desktop(isolated_network=True)
        offline_state = work / "fresh-offline-state"
        offline_output = work / "offline-result.mkv"
        build_revision(smoke(offline, launcher, offline_state, work / "offline-window.txt", "en"))
        convert(offline, launcher, offline_state, source, offline_output,
                work / "offline-conversion.txt", previous=False)
        preserved[offline_output] = digest(offline_output)
        lines.append("The installed DEB opened a fresh desktop profile and published a verified smaller output "
                     "inside a network namespace with only loopback, using its bundled tools.")
    smoke(desktop, launcher, profile, work / "installed-fresh.txt", "en")
    desktop.uninstall(work / "uninstall-fresh.log")
    verify_preserved(preserved)
    lines.append("The same candidate was installed with the purged profile, launched in English and uninstalled.")
    return revision, lines


def arm_cycle(desktop, installer, directory):
    names = {name: checksum for checksum, name in (line.split(None, 1)
             for line in (directory / "SHA256SUMS").read_text(encoding="utf-8").splitlines())}
    check(names[installer.name] == digest(installer), "Downloaded x64 installer SHA-256 mismatch")
    with tempfile.TemporaryDirectory(prefix="slimdeo-windows11-") as tmp:
        work = Path(tmp)
        desktop.install(installer, VERSION, work / "install.log")
        try:
            launcher = desktop.installed_launcher()
            smoke(desktop, launcher, work / "state", work / "window.txt", "fr")
            ffmpeg = desktop.media_executable(launcher, "ffmpeg")
            verify_float_audio_pipe(ffmpeg)
            source = prepare_camera_sample(work, ffmpeg)
            output = work / "AV1.mkv"
            convert(desktop, launcher, work / "state", source, output, work / "conversion.txt",
                    previous=False, expected_video=PROFESSIONAL_VIDEO)
            verify_camera_timecode(desktop.media_executable(launcher, "ffmpeg"),
                                  desktop.media_executable(launcher, "ffprobe"), source, output)
            clock = exercise_h264_camera_clock(desktop, launcher, work)
            slow_motion = exercise_pixel_slow_motion(desktop, launcher, work)
        finally:
            desktop.uninstall(work / "uninstall.log")
    lines = record_environment(desktop, windows_arm=True)
    lines.append("Verified SHA-256, installed, launched in French, converted 4:2:2 10-bit with timecode and uninstalled.")
    lines.append(clock)
    lines.append(slow_motion)
    for line in lines:
        print(line)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--build-dir", type=Path)
    parser.add_argument("--prior-build-dir", type=Path)
    parser.add_argument("--media-sources", type=Path)
    parser.add_argument("--artifacts", type=Path, required=True)
    parser.add_argument("--windows-arm-smoke", action="store_true")
    args = parser.parse_args()
    desktop = Desktop()
    check(not desktop.package_registered(), "Qualification requires a fresh machine without Slimdeo package records")
    artifacts = args.artifacts.resolve()
    if args.windows_arm_smoke:
        check(desktop.windows, "The Windows arm smoke test requires Windows")
        arm_cycle(desktop, find_single(artifacts, "*.exe"), artifacts)
        return
    if args.build_dir is None or args.prior_build_dir is None or args.media_sources is None:
        parser.error("--build-dir, --prior-build-dir and --media-sources are required to qualify a build")

    build = args.build_dir.resolve()
    installer = desktop.candidate(build)
    previous = desktop.candidate(args.prior_build_dir.resolve())
    image = build / "images" / "Slimdeo"
    package_hash = digest(installer)
    with tempfile.TemporaryDirectory(prefix="slimdeo-qualification-") as tmp:
        work = Path(tmp)
        try:
            revision, evidence = upgrade_cycle(desktop, installer, previous, image, work)
        except Exception as failure:
            try:
                desktop.cleanup(work / "cleanup.log")
            except (OSError, RuntimeError, subprocess.SubprocessError) as cleanup_failure:
                failure.add_note(f"The temporary package cleanup also failed: {cleanup_failure}")
            raise

    check(digest(installer) == package_hash, "The installer bytes changed during qualification")
    artifacts.mkdir(parents=True, exist_ok=False)
    staged_installer = artifacts / installer.name
    shutil.copyfile(installer, staged_installer)
    check(digest(staged_installer) == package_hash, "The staged installer differs from the tested installer")
    archive = Path(shutil.make_archive(str(artifacts / f"Slimdeo-{desktop.architecture}-app-image"),
                                     "zip" if desktop.windows else "gztar", image.parent, image.name))
    sources = artifacts / "sources.tar.xz"
    shutil.copyfile(args.media_sources, sources)
    bom = artifacts / "sbom.cdx.json"
    write_bom(image, sources, revision, VERSION, bom, installer=staged_installer)
    checksums = [f"{package_hash}  {installer.name}"]
    checksums.extend(f"{digest(path)}  {path.name}" for path in (archive, sources, bom))
    (artifacts / "SHA256SUMS").write_text("\n".join(checksums) + "\n", encoding="utf-8")
    (artifacts / "qualification.txt").write_text("\n".join(evidence) + "\n", encoding="utf-8")
    for line in evidence:
        print(line)


if __name__ == "__main__":
    main()
