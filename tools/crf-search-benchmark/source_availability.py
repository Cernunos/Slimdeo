# SPDX-License-Identifier: AGPL-3.0-only
"""Metadata-only Windows guard for the independent Python integrity pass.

Keep the flags in parity with WindowsCloudFiles.status. A lookup failure is unknown,
not evidence of a cloud placeholder or a local file.
"""
import ctypes
import os
from ctypes import wintypes

DIRECTORY = 0x10
REPARSE_POINT = 0x400
OFFLINE = 0x1000
RECALL_ON_OPEN = 0x40000
RECALL_ON_DATA_ACCESS = 0x400000
CLOUD_TAG = 0x9000001a
CLOUD_VARIANT = 0xf000


def classify(attributes, tag):
    if attributes & DIRECTORY:
        return "OTHER"
    cloud = bool(attributes & REPARSE_POINT) and tag & ~CLOUD_VARIANT == CLOUD_TAG
    if attributes & (OFFLINE | RECALL_ON_DATA_ACCESS) or cloud and attributes & RECALL_ON_OPEN:
        return "DOWNLOAD_REQUIRED"
    return "LOCAL_CLOUD_FILE" if cloud else "OTHER"


class FindData(ctypes.Structure):
    _fields_ = [("attributes", wintypes.DWORD),
                ("created", wintypes.FILETIME), ("accessed", wintypes.FILETIME), ("modified", wintypes.FILETIME),
                ("size_high", wintypes.DWORD), ("size_low", wintypes.DWORD),
                ("tag", wintypes.DWORD), ("reserved", wintypes.DWORD),
                ("name", wintypes.WCHAR * 260), ("alternate", wintypes.WCHAR * 14)]


def extended_path(path):
    if path.startswith("\\\\?\\"):
        return path
    return "\\\\?\\UNC\\" + path[2:] if path.startswith("\\\\") else "\\\\?\\" + path


def windows_status(path):
    if os.name != "nt":
        return "OTHER"
    try:
        kernel = ctypes.WinDLL("kernel32", use_last_error=True)
        find = kernel.FindFirstFileW
        find.argtypes = [wintypes.LPCWSTR, ctypes.POINTER(FindData)]
        find.restype = wintypes.HANDLE
        close = kernel.FindClose
        close.argtypes = [wintypes.HANDLE]
        close.restype = wintypes.BOOL
        data = FindData()
        handle = find(extended_path(os.path.abspath(path)), ctypes.byref(data))
        if handle in (None, ctypes.c_void_p(-1).value):
            return "UNKNOWN"
        try:
            return classify(data.attributes, data.tag)
        finally:
            close(handle)
    except (OSError, AttributeError, ValueError):
        return "UNKNOWN"
