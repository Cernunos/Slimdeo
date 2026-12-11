#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Qualify exact distributable files on a fresh Windows or Ubuntu runner."""

import argparse
import configparser
import hashlib
import json
import os
import platform
import shutil
import subprocess
import sys
import tempfile
import uuid
from decimal import Decimal
from pathlib import Path


VERSION = "0.1.4"
PREVIOUS_VERSION = "0.1.0"
ROOT = Path(__file__).resolve().parent
DEB_MENU_ENTRY = Path("/usr/share/applications/slimdeo-Slimdeo.desktop")
DEB_MENU_ICON = Path("/opt/slimdeo/lib/Slimdeo.png")
FULL_RANGE_VIDEO = {"pix_fmt": "yuv420p10le", "color_range": "pc", "color_space": "bt709",
                    "color_primaries": "bt709", "color_transfer": "bt709"}


def check(condition, message):
    if not condition:
        raise RuntimeError(message)


def run(*arguments, require_success=True, **options):
    return subprocess.run(arguments, check=require_success, timeout=300, **options)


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


class Desktop:
    def __init__(self):
        self.windows = os.name == "nt"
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
        expected = version if self.windows else run(
            "dpkg-deb", "-f", installer, "Version", capture_output=True, text=True
        ).stdout.strip()
        if self.windows:
            try:
                run(installer, "/quiet", "/norestart", "/l*v", log)
            except subprocess.SubprocessError:
                print_msi_failure(log)
                raise
        else:
            run("sudo", "apt-get", "install", "-y", "--no-install-recommends", installer)
        check(self.installed_versions() == [expected], f"Expected a single installed Slimdeo {expected}")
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

    def launch(self, launcher, *args, graphical=False, require_success=True):
        env = os.environ.copy()
        host_environment = ("JAVA_HOME", "JDK_HOME", "JRE_HOME", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS",
                            "_JAVA_OPTIONS", "LD_LIBRARY_PATH", "FFMPEG_DATADIR")
        for variable in host_environment:
            env.pop(variable, None)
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
        if graphical and not self.windows:
            return run("xvfb-run", "-a", "/usr/bin/env", f"PATH={isolated_path}", launcher, *args,
                       env=env | {"PATH": os.environ["PATH"]}, require_success=require_success)
        return run(launcher, *args, env=env, require_success=require_success)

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


def prepare_full_range_sample(work, ffmpeg):
    source = work / "Original 10 bits pleine plage.mkv"
    video = ("testsrc2=size=320x180:rate=25,format=yuv420p10le,"
             "setparams=range=full:colorspace=bt709:color_primaries=bt709:color_trc=bt709")
    run(ffmpeg, "-nostdin", "-v", "error", "-n", "-f", "lavfi", "-i", video,
        "-f", "lavfi", "-i", "sine=frequency=350:sample_rate=48000", "-t", "4",
        "-c:v", "ffv1", "-pix_fmt", "+yuv420p10le", "-color_range", "pc", "-c:a", "pcm_s16le", source)
    return source


def prepare_media(work, ffmpeg):
    sample = prepare_sample(work, ffmpeg)
    filmed = work / "Original filmé.mkv"
    run(sys.executable, ROOT / "prepare-real-media.py", filmed, "--ffmpeg", ffmpeg)
    return sample, filmed


def smoke(desktop, launcher, state, report, language):
    desktop.launch(launcher, f"--state-dir={state}", f"--language={language}", f"--smoke-window={report}",
                   graphical=True)
    receipt = desktop.app_receipt(launcher, report, "ready")
    check(receipt["language"] == language, f"The packaged window did not use locale {language}")
    return receipt


def convert(desktop, launcher, state, source, output, report, previous, *, expected_video=None):
    before = digest(source)
    desktop.launch(launcher, f"--state-dir={state}", f"--qualify-input={source}",
                   f"--qualify-output={output}", f"--qualify-report={report}")
    receipt = desktop.app_receipt(launcher, report, "published")
    check(receipt["bundledMedia"] == "true", "The application did not select its private media runtime")
    for tool in ("ffmpeg", "ffprobe"):
        check(Path(receipt[f"{tool}Path"]).samefile(desktop.media_executable(launcher, tool)),
              f"The application did not use bundled {tool}")
    check(before == digest(source), "The original media was modified")
    check(receipt["targetVmaf"] == "95", "The installed app used the wrong VMAF threshold")
    check(Decimal("95") <= Decimal(receipt["vmaf"]) <= Decimal("100"), "Whole-video VMAF did not reach 95")
    check(all(Decimal("0") <= Decimal(receipt[key]) <= Decimal("100") for key in ("vmafP5", "weakestVmaf")),
          "The installed app did not report valid passage scores")
    check(0 < output.stat().st_size == int(receipt["candidateBytes"]) < source.stat().st_size
          == int(receipt["sourceBytes"]), "The published output must be smaller and match its report")
    fields = "codec_name,pix_fmt,color_range,color_space,color_primaries,color_transfer"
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


def reproduce_legacy_failure(desktop, state, source, output, report):
    launcher = desktop.installed_launcher()
    process = desktop.launch(launcher, f"--state-dir={state}", f"--qualify-input={source}",
                             f"--qualify-output={output}", f"--qualify-report={report}", require_success=False)
    receipt = desktop.app_receipt(launcher, report, "failed")
    check(process.returncode != 0 and not output.exists() and "FFMPEG_MISSING" in receipt["detail"],
          "The previous build did not reproduce the missing FFmpeg failure without writing a video")


def record_environment(desktop, windows_arm=False):
    lines = [f"Host: {platform.platform()} ({platform.machine()})"]
    if desktop.windows:
        host = run("pwsh", "-NoProfile", "-Command",
                   "(Get-CimInstance Win32_OperatingSystem).Caption", capture_output=True, text=True).stdout.strip()
        lines.append(host)
    if windows_arm:
        lines.append("Windows 11 Arm. Exact Windows x64 package tested with emulation.")
    if os.environ.get("GITHUB_SHA"):
        lines.append(f"Workflow commit: {os.environ['GITHUB_SHA']}")
    return lines


def verify_preserved(hashes):
    for path, expected in hashes.items():
        check(path.is_file() and digest(path) == expected, f"Qualification file changed: {path.name}")


def upgrade_cycle(desktop, installer, previous, image, work):
    image_launcher = desktop.image_launcher(image)
    source, real = prepare_media(work, desktop.media_executable(image_launcher, "ffmpeg"))
    state = work / "portable-state"
    lines = record_environment(desktop)
    image_receipt = smoke(desktop, image_launcher, work / "image-state", work / "image.txt", "en")
    lines.append(f"App image launched in English with embedded Java {image_receipt['javaVersion']}")

    desktop.install(previous, PREVIOUS_VERSION, work / "install-prior.log")
    source_hash = digest(source)
    audio_output = work / "audio-AV1.mkv"
    previous_report = work / "previous.txt"
    reproduce_legacy_failure(desktop, state, source, audio_output, previous_report)
    previous_hashes = {source: source_hash, previous_report: digest(previous_report)}
    verify_preserved(previous_hashes)

    desktop.install(installer, VERSION, work / "install-upgrade.log")
    launcher = desktop.installed_launcher()
    verify_preserved(previous_hashes)
    for language in ("fr", "en"):
        smoke(desktop, launcher, state, work / f"installed-{language}.txt", language)
    lines.append(f"Upgraded {PREVIOUS_VERSION} after reproducing the missing FFmpeg failure without host tools.")
    lines.append("Installed GUI launched in French and English with the embedded Java runtime.")

    full_range = prepare_full_range_sample(work, desktop.media_executable(launcher, "ffmpeg"))
    conversions = ((source, audio_output, work / "audio-report.txt"),
                   (real, work / "filmé-AV1.mkv", work / "filmé-report.txt"),
                   (full_range, work / "10-bits-AV1.mkv", work / "10-bits-report.txt"))
    for input_file, output, report in conversions:
        expected = FULL_RANGE_VIDEO if input_file == full_range else None
        receipt = convert(desktop, launcher, state, input_file, output, report, previous=True, expected_video=expected)
        check((receipt["batchResumed"] == "true") == (input_file == source),
              "Expected the previous batch to resume and each other sample to start a new batch")
        lines.append(
            f"{input_file.name}: VMAF {receipt['vmaf']}, {receipt['sourceBytes']} to "
            f"{receipt['candidateBytes']} bytes, p5 {receipt['vmafP5']}, "
            f"weakest window {receipt['weakestVmaf']} at {receipt['weakestStart']}. "
            f"FFmpeg {receipt['ffmpegVersion']}; ffprobe {receipt['ffprobeVersion']}."
        )
    lines.append("Conversions used only the media executables installed by Slimdeo with no host Java or FFmpeg on PATH.")
    lines.append("The 10-bit AV1 output retains the original full signal range and BT.709 color specifications.")
    preserved = previous_hashes | {path: digest(path) for conversion in conversions for path in conversion}

    purge = work / "purge.txt"
    desktop.launch(launcher, f"--state-dir={state}", f"--purge-local-data={purge}")
    check(read_receipt(purge)["status"] == "purged", "The app did not confirm local data purge")
    check(not list(state.glob("*.properties")), "The local state still contains Slimdeo records")
    verify_preserved(preserved)
    desktop.uninstall(work / "uninstall.log")
    verify_preserved(preserved)
    lines.append("Local data purged, package and shortcuts uninstalled, original media and exports preserved.")

    desktop.install(installer, VERSION, work / "reinstall.log")
    smoke(desktop, desktop.installed_launcher(), work / "fresh-state", work / "reinstalled.txt", "en")
    desktop.uninstall(work / "uninstall-reinstalled.log")
    verify_preserved(preserved)
    lines.append("The same installer was reinstalled, launched with fresh state, and uninstalled.")
    return lines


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
            source = prepare_full_range_sample(work, desktop.media_executable(launcher, "ffmpeg"))
            convert(desktop, launcher, work / "state", source, work / "AV1.mkv", work / "conversion.txt",
                    previous=False, expected_video=FULL_RANGE_VIDEO)
        finally:
            desktop.uninstall(work / "uninstall.log")
    lines = record_environment(desktop, windows_arm=True)
    lines.append("Verified SHA-256, installed, launched in French, converted 10-bit full range and uninstalled.")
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
            evidence = upgrade_cycle(desktop, installer, previous, image, work)
        except Exception as failure:
            try:
                desktop.cleanup(work / "cleanup.log")
            except (OSError, RuntimeError, subprocess.SubprocessError) as cleanup_failure:
                failure.add_note(f"The temporary package cleanup also failed: {cleanup_failure}")
            raise

    check(digest(installer) == package_hash, "The installer bytes changed during qualification")
    artifacts.mkdir(parents=True, exist_ok=False)
    shutil.copyfile(installer, artifacts / installer.name)
    archive = Path(shutil.make_archive(str(artifacts / f"Slimdeo-{desktop.architecture}-app-image"),
                                     "zip" if desktop.windows else "gztar", image.parent, image.name))
    sources = artifacts / "sources.tar.xz"
    shutil.copyfile(args.media_sources, sources)
    checksums = [f"{digest(path)}  {path.name}" for path in (artifacts / installer.name, archive, sources)]
    (artifacts / "SHA256SUMS").write_text("\n".join(checksums) + "\n", encoding="utf-8")
    (artifacts / "qualification.txt").write_text("\n".join(evidence) + "\n", encoding="utf-8")
    for line in evidence:
        print(line)


if __name__ == "__main__":
    main()
