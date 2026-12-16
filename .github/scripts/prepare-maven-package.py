#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Preflight the real Maven packaging lifecycle before native installer qualification."""

import argparse
from pathlib import Path
import platform
import subprocess
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
ALTERNATE = ".github/maven-packaging-settings.xml"
CENTRAL = ("https://repo.maven.apache.org/maven2", "https://repo1.maven.org/maven2")


def maven_prefix(host):
    wrapper = ["cmd.exe", "/d", "/c", "mvnw.cmd"] if host == "Windows" else ["./mvnw"]
    return wrapper + ["--batch-mode", "--no-transfer-progress", "--strict-checksums"]


def maven_command(host, resolve_test_provider=False):
    args = ["-Dtest=JavaQualityTest"] if resolve_test_provider else ["-DskipTests"]
    return maven_prefix(host) + ["-Ppackaging", *args, "package"]


def linux_classifier_commands(host, root=ROOT):
    # Resolve exact classifiers explicitly: overriding javafx.platform across OSes in
    # the OpenJFX parent POM can produce a recursive expression and retain the host classifier.
    ns = {"m": "http://maven.apache.org/POM/4.0.0"}
    pom = ET.parse(root / "pom.xml")
    version = pom.findtext("m:properties/m:javafx.version", namespaces=ns)
    plugin = pom.findtext(
        ".//m:plugin[m:artifactId='maven-dependency-plugin']/m:version", namespaces=ns)
    if not version or not plugin:
        raise ValueError("The packaging profile must pin JavaFX and the Maven dependency plugin.")
    suffix = f"-{version}-" + ("win.jar" if host == "Windows" else "linux.jar")
    native = root / "target/packaging-dependencies"
    modules = sorted(path.name.removesuffix(suffix) for path in native.glob(f"javafx-*{suffix}"))
    if not {"javafx-base", "javafx-controls", "javafx-graphics"}.issubset(modules):
        raise ValueError("The native packaging profile did not collect the required JavaFX modules.")
    return [maven_prefix(host) + [
        f"org.apache.maven.plugins:maven-dependency-plugin:{plugin}:get",
        f"-Dartifact=org.openjfx:{module}:{version}:jar:linux", "-Dtransitive=false"]
        for module in modules]


def run_maven(command):
    errors = []
    with subprocess.Popen(command, cwd=ROOT, stdout=subprocess.PIPE,
                          stderr=subprocess.STDOUT, text=True, errors="replace") as process:
        assert process.stdout is not None
        for line in process.stdout:
            print(line, end="", flush=True)
            if "[ERROR]" in line:
                errors.append(line)
    return process.returncode, "\n".join(errors)


def missing_offline_artifacts(errors):
    return "in offline mode" in errors and ("could not be resolved" in errors
                                            or "has not been downloaded" in errors)


def central_rate_limited(errors):
    return ("checksum" not in errors.lower() and "COMPILATION ERROR" not in errors
            and any(host in errors for host in CENTRAL)
            and ("could not be resolved" in errors or "Could not transfer artifact" in errors)
            and ("HTTP Status: 429" in errors or "status code: 429" in errors
                 or "status: 429" in errors))


def prepare_command(command, run, offline_only=False):
    print("Preflight: try the Maven operation from the local cache.", flush=True)
    code, errors = run(command + ["--offline"])
    if code == 0 or offline_only or not missing_offline_artifacts(errors):
        return code

    print("Preflight: missing cached artifacts; resolve from Maven Central.", flush=True)
    code, errors = run(command)
    if code != 0 and central_rate_limited(errors):
        # A narrowly classified network failure, not a second chance for a failed build or test.
        # -U bypasses the cached failed transfer; strict checksums remain enabled.
        print("Preflight: Maven Central rate limit; try its alternate official hostname once.", flush=True)
        code, _ = run(command + ["--settings", ALTERNATE, "--update-snapshots"])
    if code != 0:
        return code

    # Prove that the actual installer build can use the same local repository without a download.
    print("Preflight: verify that the resolved packaging profile now works offline.", flush=True)
    code, _ = run(command + ["--offline"])
    return code


def prepare(host, run=run_maven, linux_seed=False, offline_only=False, root=ROOT):
    code = prepare_command(maven_command(host, resolve_test_provider=linux_seed), run, offline_only)
    if code != 0 or not linux_seed:
        return code
    for command in linux_classifier_commands(host, root):
        code = prepare_command(command, run, offline_only)
        if code != 0:
            return code
    return 0


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--linux-seed", action="store_true", help="Resolve Linux JavaFX and the real test provider.")
    mode.add_argument("--offline-only", action="store_true", help="Require a complete pre-resolved Maven repository.")
    args = parser.parse_args()
    sys.exit(prepare(platform.system(), linux_seed=args.linux_seed, offline_only=args.offline_only))
