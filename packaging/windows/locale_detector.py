# SPDX-License-Identifier: AGPL-3.0-only

"""Compile the small native language selector embedded in the MSI."""

import os
from pathlib import Path
import shutil
import subprocess


SOURCE = Path(__file__).with_name("detect_language.c")
COMPILER_ARGUMENTS = (
    "/nologo", "/LD", "/O2", "/W4", "/WX", "/GS-", SOURCE.name,
    "/link", "/NOENTRY", "/NODEFAULTLIB", "/INCREMENTAL:NO", "/MACHINE:X64", "/OUT:language.dll",
    "kernel32.lib", "msi.lib",
)


def visual_studio_environment():
    program_files = os.environ.get("ProgramFiles(x86)")
    if program_files:
        vswhere = Path(program_files) / "Microsoft Visual Studio" / "Installer" / "vswhere.exe"
        if vswhere.is_file():
            installations = subprocess.run(
                [vswhere, "-utf8", "-latest", "-products", "*", "-requires", "Microsoft.VisualStudio.Component.VC.Tools.x86.x64",
                 "-find", r"VC\Auxiliary\Build\vcvars64.bat"],
                capture_output=True, encoding="utf-8", check=True,
            )
            for path in installations.stdout.splitlines():
                environment = Path(path.strip())
                if environment.is_file():
                    return environment
    raise ValueError("Build the Windows installer with the Visual Studio x64 C++ Build Tools and Windows SDK.")


def compile_locale_detector(directory):
    directory.mkdir()
    shutil.copyfile(SOURCE, directory / SOURCE.name)
    compiler = shutil.which("cl.exe")
    if compiler:
        subprocess.run([compiler, *COMPILER_ARGUMENTS], cwd=directory, check=True)
    else:
        script = directory / "build-language.cmd"
        script.write_text(
            '@echo off\ncall "%SLIMDEO_VCVARS64%"\nif errorlevel 1 exit /b %errorlevel%\n'
            f"cl.exe {' '.join(COMPILER_ARGUMENTS)}\n",
            encoding="ascii",
        )
        environment = dict(os.environ, SLIMDEO_VCVARS64=str(visual_studio_environment()))
        subprocess.run(["cmd.exe", "/d", "/c", script.name], cwd=directory, env=environment, check=True)
    return directory / "language.dll"
