#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Fail the build if hardcoded user-facing string literals appear in UI/Chooser files."""

from __future__ import annotations

import pathlib
import re
import sys

RULES: list[tuple[str, re.Pattern[str]]] = [
    (
        "Text(...) literal",
        re.compile(r'\bText\s*\(\s*(?:text\s*=\s*)?"([^"\n]+)"', re.MULTILINE),
    ),
    (
        "contentDescription literal",
        re.compile(r'\bcontentDescription\s*=\s*"([^"\n]+)"', re.MULTILINE),
    ),
    (
        "stateDescription literal",
        re.compile(r'\bstateDescription\s*=\s*"([^"\n]+)"', re.MULTILINE),
    ),
    (
        "SwitchRow title/subtitle literal",
        re.compile(
            r'\bSwitchRow\s*\([^)]*?\b(?:title|subtitle)\s*=\s*"([^"\n]+)"',
            re.DOTALL,
        ),
    ),
    (
        "showSnackbar(...) literal",
        re.compile(r'\bshowSnackbar\s*\(\s*(?:message\s*=\s*)?"([^"\n]+)"', re.MULTILINE),
    ),
    (
        "Intent.createChooser(...) title literal",
        re.compile(
            r'\bIntent\.createChooser\s*\([^,]+,\s*(?:title\s*=\s*)?"([^"\n]+)"',
            re.DOTALL,
        ),
    ),
    (
        "UiText.DynamicString(...) literal",
        re.compile(r'\bDynamicString\s*\(\s*"([^"\n]+)"', re.MULTILINE),
    ),
    (
        "ConversionProgress(...) statusText literal",
        re.compile(
            r'\bConversionProgress\s*\([^,]+,[^,]+,\s*(?:statusText\s*=\s*)?"([^"\n]+)"',
            re.DOTALL,
        ),
    ),
]


def strip_comments_preserving_lines(source: str) -> str:
    """Replace /*...*/ and //... comments with spaces while keeping newlines intact."""
    block_re = re.compile(r"/\*.*?\*/", re.DOTALL)

    def _blank_block(match: re.Match[str]) -> str:
        return "".join("\n" if ch == "\n" else " " for ch in match.group(0))

    no_blocks = block_re.sub(_blank_block, source)
    out_lines: list[str] = []
    for line in no_blocks.splitlines(keepends=True):
        if "non-translatable" in line:
            # Skip opted-out lines while keeping newline count intact.
            out_lines.append("\n" if line.endswith("\n") else "")
            continue
        comment_idx = line.find("//")
        if comment_idx >= 0 and "://" not in line[: comment_idx + 3]:
            ending = "\n" if line.endswith("\n") else ""
            out_lines.append(line[:comment_idx] + ending)
        else:
            out_lines.append(line)
    return "".join(out_lines)


def find_violations_in_text(text: str, rel_path: str) -> list[tuple[str, int, str, str]]:
    """Return list of (rel_path, line_num, rule_name, literal) violations in Kotlin source."""
    cleaned = strip_comments_preserving_lines(text)
    violations: list[tuple[str, int, str, str]] = []
    for rule_name, pattern in RULES:
        for match in pattern.finditer(cleaned):
            literal = match.group(1)
            if not literal:
                continue
            line_num = cleaned.count("\n", 0, match.start()) + 1
            violations.append((rel_path, line_num, rule_name, literal))
    return violations


def collect_target_files(repo_root: pathlib.Path) -> list[pathlib.Path]:
    ui_dir = repo_root / "app" / "src" / "main" / "kotlin" / "dev" / "mowery" / "cliploop" / "ui"
    targets = [
        p
        for p in sorted(ui_dir.rglob("*.kt"))
        if "theme" not in p.relative_to(ui_dir).parts
    ]
    share_helper = (
        repo_root
        / "app"
        / "src"
        / "main"
        / "kotlin"
        / "dev"
        / "mowery"
        / "cliploop"
        / "storage"
        / "ShareHelper.kt"
    )
    if share_helper.is_file():
        targets.append(share_helper)
    return targets


def main() -> int:
    repo_root = pathlib.Path(__file__).resolve().parent.parent
    targets = collect_target_files(repo_root)
    all_violations: list[tuple[str, int, str, str]] = []
    for path in targets:
        rel_path = path.relative_to(repo_root).as_posix()
        text = path.read_text(encoding="utf-8")
        all_violations.extend(find_violations_in_text(text, rel_path))

    if all_violations:
        print(
            f"Error: Found {len(all_violations)} hardcoded user-facing string(s):",
            file=sys.stderr,
        )
        for rel_path, line_num, rule_name, literal in all_violations:
            print(f"  {rel_path}:{line_num} [{rule_name}]: \"{literal}\"", file=sys.stderr)
        return 1

    print(f"Hardcoded UI string check passed ({len(targets)} files scanned).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
