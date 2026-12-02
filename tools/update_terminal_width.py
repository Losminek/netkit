#!/usr/bin/env python3
"""Regenerate the cell-width tables in TerminalWidth.kt from local Unicode UCD files (no network access).

Usage: python3 -I tools/update_terminal_width.py EastAsianWidth.txt DerivedGeneralCategory.txt [TerminalWidth.kt]
Download the two files from https://www.unicode.org/Public/UCD/latest/ucd/ (the second one is under
extracted/) and record version, date and SHA-256 in docs/zavislosti.md (terminal section).
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

TARGET = Path(__file__).resolve().parent.parent / "shared/src/commonMain/kotlin/cz/netkit/shared/ssh/TerminalWidth.kt"
WIDE_VALUES = frozenset({"W", "F"})
ZERO_CATEGORIES = frozenset({"Mn", "Me", "Cf"})
# Hangul medial vowels and final consonants join the preceding syllable (zero width in wcwidth-style tables).
EXTRA_ZERO = [(0x1160, 0x11FF), (0xD7B0, 0xD7FF)]
# Soft hyphen is Cf but terminals print it with width 1.
NOT_ZERO = (0x00AD,)

Ranges = list[tuple[int, int]]


def parse(text: str, accept: frozenset[str]) -> Ranges:
    ranges: Ranges = []
    for raw in text.splitlines():
        line = raw.split("#", 1)[0].strip()
        if not line:
            continue
        codes, value = (part.strip() for part in line.split(";", 1))
        if value not in accept:
            continue
        start, _, end = codes.partition("..")
        ranges.append((int(start, 16), int(end or start, 16)))
    return merge(ranges)


def merge(ranges: Ranges) -> Ranges:
    merged: Ranges = []
    for start, end in sorted(ranges):
        if merged and start <= merged[-1][1] + 1:
            merged[-1] = (merged[-1][0], max(merged[-1][1], end))
        else:
            merged.append((start, end))
    return merged


def without(ranges: Ranges, code: int) -> Ranges:
    result: Ranges = []
    for start, end in ranges:
        if start <= code <= end:
            if start < code:
                result.append((start, code - 1))
            if code < end:
                result.append((code + 1, end))
        else:
            result.append((start, end))
    return result


def kotlin_table(name: str, ranges: Ranges) -> str:
    values = [f"0x{value:X}" for pair in ranges for value in pair]
    lines = ["        " + ", ".join(values[i:i + 12]) + "," for i in range(0, len(values), 12)]
    return f"    private val {name} = intArrayOf(\n" + "\n".join(lines) + "\n    )\n"


def tables(east_asian_width: str, general_category: str) -> str:
    wide = parse(east_asian_width, WIDE_VALUES)
    zero = merge(parse(general_category, ZERO_CATEGORIES) + EXTRA_ZERO)
    for code in NOT_ZERO:
        zero = without(zero, code)
    return kotlin_table("WIDE", wide) + "\n" + kotlin_table("ZERO", zero)


def replace_tables(source: str, generated: str) -> str:
    pattern = re.compile(r"    private val WIDE = intArrayOf\(.*?\n    \)\n\n    private val ZERO = intArrayOf\(.*?\n    \)\n", re.S)
    if len(pattern.findall(source)) != 1:
        raise ValueError("TerminalWidth.kt does not contain exactly one WIDE/ZERO table block")
    return pattern.sub(lambda _: generated, source)


def main(argv: list[str]) -> int:
    if len(argv) not in (2, 3):
        print(__doc__, file=sys.stderr)
        return 2
    east, category = (Path(value).read_text(encoding="utf-8") for value in argv[:2])
    target = Path(argv[2]) if len(argv) == 3 else TARGET
    target.write_text(replace_tables(target.read_text(encoding="utf-8"), tables(east, category)), encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
