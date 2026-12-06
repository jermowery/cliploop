#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Verify SPDX-License-Identifier headers across Kotlin, TypeScript, shell, and Python sources."""

from __future__ import annotations

import argparse
import os
import pathlib
import re
import subprocess
import sys

SPDX_RE = re.compile(r"SPDX-License-Identifier:\s*(?:GPL-3\.0-or-later|Apache-2\.0)")
WEB_IGNORED_PARTS = {"node_modules", "dist", "playwright-report", "test-results", ".vite"}


def is_spdx_checked_path(rel_path: str) -> bool:
    """Return True if repo-relative path requires an SPDX license header."""
    parts = pathlib.PurePosixPath(rel_path).parts
    if not parts:
        return False

    top = parts[0]
    if top in {"app", "shared"}:
        return len(parts) >= 2 and parts[1] == "src" and rel_path.endswith(".kt")

    if top == "web":
        if any(part in WEB_IGNORED_PARTS for part in parts[1:]):
            return False
        if rel_path.endswith((".d.ts", ".d.mts")):
            return False
        return rel_path.endswith(".ts")

    if top == "scripts":
        if "__pycache__" in parts[1:]:
            return False
        if len(parts) >= 2 and parts[1] == "hooks":
            return True
        return rel_path.endswith((".sh", ".py"))

    return False


def collect_repo_files(repo_root: pathlib.Path) -> list[str]:
    """Collect all repo-relative files under app/, shared/, web/, and scripts/ requiring SPDX."""
    candidates: list[str] = []
    pruned_dirs = WEB_IGNORED_PARTS | {"__pycache__"}
    for sub in ("app/src", "shared/src", "web", "scripts"):
        base = repo_root / sub
        if not base.exists():
            continue
        for root, dirs, files in os.walk(base):
            dirs[:] = sorted(d for d in dirs if d not in pruned_dirs)
            root_path = pathlib.Path(root)
            for filename in sorted(files):
                rel = (root_path / filename).relative_to(repo_root).as_posix()
                if is_spdx_checked_path(rel):
                    candidates.append(rel)
    return sorted(candidates)


def collect_staged_files(repo_root: pathlib.Path) -> list[str]:
    """Return staged Added/Copied/Modified/Renamed paths matching SPDX rules."""
    proc = subprocess.run(
        ["git", "diff", "--cached", "--name-only", "--diff-filter=ACMR"],
        cwd=repo_root,
        check=True,
        capture_output=True,
        text=True,
    )
    return sorted(
        line for line in proc.stdout.splitlines() if line and is_spdx_checked_path(line)
    )


def read_file_content(repo_root: pathlib.Path, rel_path: str, staged: bool) -> str:
    """Read file content from git index when staged=True, else from disk."""
    if staged:
        proc = subprocess.run(
            ["git", "show", f":{rel_path}"],
            cwd=repo_root,
            check=True,
            capture_output=True,
        )
        return proc.stdout.decode("utf-8", errors="replace")
    return (repo_root / rel_path).read_text(encoding="utf-8", errors="replace")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--staged",
        action="store_true",
        help="Check only staged files (reading exact staged git index contents).",
    )
    parser.add_argument(
        "paths",
        nargs="*",
        help="Optional explicit repo-relative paths to check.",
    )
    args = parser.parse_args()

    repo_root = pathlib.Path(__file__).resolve().parent.parent
    if args.staged:
        targets = collect_staged_files(repo_root)
    elif args.paths:
        targets = sorted(p for p in args.paths if is_spdx_checked_path(p))
    else:
        targets = collect_repo_files(repo_root)

    missing: list[str] = []
    for rel_path in targets:
        content = read_file_content(repo_root, rel_path, staged=args.staged)
        if not SPDX_RE.search(content):
            missing.append(rel_path)

    if missing:
        print("Error: Missing SPDX-License-Identifier header in:", file=sys.stderr)
        for rel_path in missing:
            print(f"  {rel_path}", file=sys.stderr)
        return 1

    scope = "staged file(s)" if args.staged else "file(s)"
    print(f"SPDX header check passed ({len(targets)} {scope} scanned).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
