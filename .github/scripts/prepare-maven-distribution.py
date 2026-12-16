#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only
"""Transfer the pinned Maven Wrapper distribution, not a runner-specific wrapper cache."""

import argparse
import hashlib
import os
from pathlib import Path
import platform
import shutil
import tempfile
from urllib.error import HTTPError
from urllib.request import urlopen
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
PRIMARY = "https://repo.maven.apache.org/maven2/"
ALTERNATE = "https://repo1.maven.org/maven2/"


def pin(root=ROOT):
    props = dict(line.split("=", 1) for line in
                 (root / ".mvn/wrapper/maven-wrapper.properties").read_text().splitlines()
                 if "=" in line and not line.startswith("#"))
    url, digest = props["distributionUrl"], props["distributionSha256Sum"]
    if not url.startswith(PRIMARY) or not url.endswith("-bin.zip") or len(digest) != 64:
        raise ValueError("Expected an official Maven Central ZIP and a pinned SHA-256.")
    return url, digest


def verify(archive, digest):
    with archive.open("rb") as stream:
        actual = hashlib.file_digest(stream, "sha256").hexdigest()
    if actual != digest:
        raise ValueError(f"Maven distribution SHA-256 mismatch: {actual}")


def fetch(archive, url, digest, opener=urlopen):
    archive.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=archive.parent) as temp:
        downloaded = Path(temp) / archive.name
        try:
            with opener(url, timeout=90) as response, downloaded.open("wb") as stream:
                shutil.copyfileobj(response, stream)
        except HTTPError as error:
            if error.code != 429:
                raise
            print("Maven distribution: Central rate limit; try its alternate official hostname once.", flush=True)
            with opener(ALTERNATE + url.removeprefix(PRIMARY), timeout=90) as response, downloaded.open("wb") as stream:
                shutil.copyfileobj(response, stream)
        verify(downloaded, digest)
        downloaded.replace(archive)


def wrapper_home(home, url, host):
    name = url.rsplit("/", 1)[-1].removesuffix("-bin.zip")
    # The checked-in only-script wrappers use different cache keys on Windows and POSIX.
    if host == "Windows":
        key = hashlib.sha256(url.encode("ascii")).hexdigest()
    elif host == "Linux":
        value = 0
        for byte in url.encode("ascii"):
            value = (31 * value + byte) & 0xFFFFFFFF
        key = format(value, "x")
    else:
        raise ValueError(f"Unsupported qualification runner: {host}")
    return home / "wrapper/dists" / name / key


def install(archive, home, url, digest, host):
    verify(archive, digest)
    destination = wrapper_home(home, url, host)
    destination.parent.mkdir(parents=True, exist_ok=True)
    if destination.exists():
        raise ValueError("Expected a fresh isolated Maven wrapper home.")
    with tempfile.TemporaryDirectory(dir=destination.parent) as temp:
        with ZipFile(archive) as distribution:
            distribution.extractall(temp)
        source = Path(temp) / destination.parent.name
        if not all((source / "bin" / executable).is_file() for executable in ("mvn", "mvn.cmd")):
            raise ValueError("Pinned Maven ZIP lacks its expected launchers.")
        if host == "Linux":
            for executable in ("mvn", "mvnDebug", "mvnyjp"):
                path = source / "bin" / executable
                if path.is_file():
                    path.chmod(0o755)
        source.rename(destination)
    print(f"Verified Maven distribution SHA-256: {digest}", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fetch", action="store_true", help="Only the seed may retrieve the pinned ZIP.")
    parser.add_argument("--archive", type=Path, required=True)
    parser.add_argument("--home", type=Path, required=True)
    args = parser.parse_args()
    url, digest = pin()
    if os.environ.get("MVNW_REPOURL"):
        raise ValueError("The isolated distribution requires the checked-in wrapper URL.")
    if args.fetch:
        fetch(args.archive, url, digest)
    install(args.archive, args.home.resolve(), url, digest, platform.system())
    if os.environ.get("GITHUB_ENV"):
        with open(os.environ["GITHUB_ENV"], "a", encoding="utf-8") as env:
            print(f"MAVEN_USER_HOME={args.home.resolve()}", file=env)
