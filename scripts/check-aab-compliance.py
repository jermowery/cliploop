#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Verify Play Store release AAB compliance (16 KB ELF alignment, R8 map, symbols, permissions)."""

from __future__ import annotations

import argparse
import os
import pathlib
import struct
import sys
import xml.etree.ElementTree as ET
import zipfile

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
DEFAULT_AAB_PATH = str(REPO_ROOT / "app/build/outputs/bundle/release/app-release.aab")
DEFAULT_MANIFEST_PATH = str(
    REPO_ROOT / "app/build/intermediates/merged_manifests/release/processReleaseManifest/AndroidManifest.xml"
)
DEFAULT_FALLBACK_LIB_DIR = str(
    REPO_ROOT / "app/build/intermediates/merged_native_libs/release/mergeReleaseNativeLibs/out/lib"
)
ALLOWED_SO_SUFFIX = "/libandroidx.graphics.path.so"
FORBIDDEN_PERMISSIONS = (
    "android.permission.INTERNET",
    "READ_MEDIA_VIDEO",
    "WRITE_EXTERNAL_STORAGE",
)


def check_aab(aab_path: str, fallback_lib_dir: str) -> tuple[int, int]:
    """Verify AAB native libraries, 16 KB ELF alignment, R8 proguard.map, and debug symbols."""
    if not os.path.isfile(aab_path):
        print(f"Error: Release AAB not found: {aab_path}", file=sys.stderr)
        sys.exit(1)

    aab_so_relpaths: list[str] = []
    sym_entries: list[str] = []
    has_proguard_map = False

    with zipfile.ZipFile(aab_path) as zf:
        for name in zf.namelist():
            if name == "BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map":
                has_proguard_map = True
            if name.startswith("BUNDLE-METADATA/com.android.tools.build.debugsymbols/") and not name.endswith("/"):
                sym_entries.append(name)
            if name.endswith(".so"):
                if not name.endswith(ALLOWED_SO_SUFFIX):
                    print(f"Unexpected native library in AAB: {name}", file=sys.stderr)
                    sys.exit(1)
                if name.startswith("base/lib/"):
                    aab_so_relpaths.append(name[len("base/lib/") :])
                data = zf.read(name)
                if data[:4] == b"\x7fELF" and data[4] == 2:
                    e_phoff = struct.unpack_from("<Q", data, 32)[0]
                    e_phentsize, e_phnum = struct.unpack_from("<HH", data, 54)
                    for i in range(e_phnum):
                        off = e_phoff + i * e_phentsize
                        if struct.unpack_from("<I", data, off)[0] == 1:
                            p_align = struct.unpack_from("<Q", data, off + 48)[0]
                            if p_align < 0x4000:
                                print(
                                    f"{name} PT_LOAD p_align {hex(p_align)} < 16 KB",
                                    file=sys.stderr,
                                )
                                sys.exit(1)

    if not has_proguard_map:
        print("Missing R8 proguard.map in AAB BUNDLE-METADATA", file=sys.stderr)
        sys.exit(1)

    missing_fallback = [
        rel
        for rel in aab_so_relpaths
        if not os.path.isfile(os.path.join(fallback_lib_dir, rel))
    ]
    if aab_so_relpaths and not sym_entries and missing_fallback:
        print(
            f"Missing both embedded symbols and merged_native_libs fallback for: {missing_fallback}",
            file=sys.stderr,
        )
        sys.exit(1)

    return len(sym_entries), len(aab_so_relpaths)


def check_manifest(manifest_path: str) -> list[str]:
    """Verify merged release AndroidManifest.xml declares zero forbidden permissions."""
    if not os.path.isfile(manifest_path):
        print(f"Error: Merged release manifest not found: {manifest_path}", file=sys.stderr)
        sys.exit(1)

    root = ET.parse(manifest_path).getroot()
    ns = "{http://schemas.android.com/apk/res/android}"
    perms = [el.attrib.get(f"{ns}name", "") for el in root.findall("uses-permission")]
    for perm in perms:
        for forbidden in FORBIDDEN_PERMISSIONS:
            if forbidden in perm:
                print(f"Forbidden permission in merged manifest: {perm}", file=sys.stderr)
                sys.exit(1)
    return perms


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--aab", default=DEFAULT_AAB_PATH, help="Path to release AAB.")
    parser.add_argument(
        "--manifest",
        default=DEFAULT_MANIFEST_PATH,
        help="Path to merged release AndroidManifest.xml.",
    )
    parser.add_argument(
        "--fallback-lib-dir",
        default=DEFAULT_FALLBACK_LIB_DIR,
        help="Path to merged_native_libs fallback directory.",
    )
    args = parser.parse_args()

    sym_count, so_count = check_aab(args.aab, args.fallback_lib_dir)
    perms = check_manifest(args.manifest)
    print(
        "Compliance checks passed: 16KB aligned, proguard_map=True, "
        f"embedded_symbols={sym_count}, fallback_so={so_count}, "
        f"manifest uses-permissions={perms}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
