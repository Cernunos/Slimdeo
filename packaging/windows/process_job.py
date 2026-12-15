# SPDX-License-Identifier: AGPL-3.0-only

"""Contain a qualification launcher and its native descendants in one Windows job.

The bootstrap waits for a one-byte gate before launching any child. Assign it
to the job first; this avoids the process-enumeration race of taskkill /T.
Only the isolated qualification process tree is ever assigned to the job.
"""

import ctypes
from ctypes import wintypes
import os
import subprocess
import sys
import time


# Run the actual installed launcher with the original isolated environment.
GATED_LAUNCHER = """import subprocess, sys
if sys.stdin.buffer.read(1) != b"1":
    sys.exit(126)
sys.exit(subprocess.call(sys.argv[1:], stdin=subprocess.DEVNULL))
"""
INTERRUPTED = 125
PROCESS_TERMINATE = 0x0001
PROCESS_SET_QUOTA = 0x0100
JOB_OBJECT_BASIC_ACCOUNTING_INFORMATION = 1


class BasicAccounting(ctypes.Structure):
    """JOBOBJECT_BASIC_ACCOUNTING_INFORMATION."""

    _fields_ = [
        ("total_user_time", ctypes.c_longlong),
        ("total_kernel_time", ctypes.c_longlong),
        ("period_user_time", ctypes.c_longlong),
        ("period_kernel_time", ctypes.c_longlong),
        ("page_faults", wintypes.DWORD),
        ("total_processes", wintypes.DWORD),
        ("active_processes", wintypes.DWORD),
        ("terminated_processes", wintypes.DWORD),
    ]


def _function(kernel, name, result, *arguments):
    function = getattr(kernel, name)
    function.restype = result
    function.argtypes = arguments
    return function


class WindowsProcessJob:
    """A narrowly scoped native job used only by the Windows installer test."""

    def __init__(self):
        kernel = ctypes.WinDLL("kernel32", use_last_error=True)
        self._create = _function(kernel, "CreateJobObjectW", wintypes.HANDLE,
                                 ctypes.c_void_p, wintypes.LPCWSTR)
        self._open = _function(kernel, "OpenProcess", wintypes.HANDLE,
                               wintypes.DWORD, wintypes.BOOL, wintypes.DWORD)
        self._assign = _function(kernel, "AssignProcessToJobObject", wintypes.BOOL,
                                 wintypes.HANDLE, wintypes.HANDLE)
        self._terminate = _function(kernel, "TerminateJobObject", wintypes.BOOL,
                                    wintypes.HANDLE, wintypes.UINT)
        self._query = _function(kernel, "QueryInformationJobObject", wintypes.BOOL,
                                wintypes.HANDLE, ctypes.c_int, ctypes.c_void_p,
                                wintypes.DWORD, ctypes.POINTER(wintypes.DWORD))
        self._close = _function(kernel, "CloseHandle", wintypes.BOOL, wintypes.HANDLE)
        self._job = self._create(None, None)
        if not self._job:
            raise ctypes.WinError(ctypes.get_last_error())

    def __enter__(self):
        return self

    def __exit__(self, *_):
        try:
            if self.active_processes():
                self._terminate_all()
        finally:
            self._close(self._job)

    def start(self, arguments, **options):
        process = subprocess.Popen(
            (sys.executable, "-I", "-c", GATED_LAUNCHER, *map(os.fspath, arguments)),
            stdin=subprocess.PIPE, **options)
        try:
            handle = self._open(PROCESS_TERMINATE | PROCESS_SET_QUOTA, False, process.pid)
            if not handle:
                raise ctypes.WinError(ctypes.get_last_error())
            try:
                if not self._assign(self._job, handle):
                    raise ctypes.WinError(ctypes.get_last_error())
            finally:
                self._close(handle)
            # No installed application or media child can have started before this point.
            process.stdin.write(b"1")
            process.stdin.close()
            return process
        except BaseException:
            process.stdin.close()
            if process.poll() is None:
                process.kill()
            process.wait(timeout=15)
            raise

    def active_processes(self):
        accounting = BasicAccounting()
        if not self._query(self._job, JOB_OBJECT_BASIC_ACCOUNTING_INFORMATION,
                           ctypes.byref(accounting), ctypes.sizeof(accounting), None):
            raise ctypes.WinError(ctypes.get_last_error())
        return accounting.active_processes

    def _terminate_all(self):
        if not self._terminate(self._job, INTERRUPTED):
            raise ctypes.WinError(ctypes.get_last_error())
        deadline = time.monotonic() + 15
        while self.active_processes():
            if time.monotonic() >= deadline:
                raise RuntimeError("The qualification job still has live processes after termination")
            time.sleep(0.01)

    def stop(self, process):
        if process.poll() is not None:
            raise RuntimeError("The installed conversion exited before interruption")
        self._terminate_all()
        if process.wait(timeout=15) != INTERRUPTED:
            raise RuntimeError("The installed conversion did not exit with the job interruption code")
