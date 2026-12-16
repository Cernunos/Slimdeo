#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only

"""Preflight the real Maven packaging lifecycle before native installer qualification."""

from pathlib import Path
import platform
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
ALTERNATE = ".github/maven-packaging-settings.xml"
CENTRAL = ("https://repo.maven.apache.org/maven2", "https://repo1.maven.org/maven2")


def maven_command(host):
    wrapper = ["cmd.exe", "/d", "/c", "mvnw.cmd"] if host == "Windows" else ["./mvnw"]
    return wrapper + ["--batch-mode", "--no-transfer-progress", "--strict-checksums",
                      "-Ppackaging", "-DskipTests", "package"]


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


def prepare(host, run=run_maven):
    command = maven_command(host)
    print("Preflight: try the exact packaging profile from the local Maven cache.", flush=True)
    code, errors = run(command + ["--offline"])
    if code == 0 or not missing_offline_artifacts(errors):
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


if __name__ == "__main__":
    sys.exit(prepare(platform.system()))
