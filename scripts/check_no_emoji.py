#!/usr/bin/env python3
"""CI lint gate enforcing CatChessCoach zero-emoji policy across source, resources, and docs."""

from __future__ import annotations

import os
import re
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
ALLOWED_EXT = {".kt", ".kts", ".xml", ".json", ".md", ".properties", ".yml", ".yaml", ".cpp", ".h"}
SKIP_DIRS = {".git", ".gradle", "build", ".idea", "node_modules"}

# Disallow pictographs, emoji blocks, variation selectors (U+FE0F), ZWJ (U+200D).
# Note: U+2605 (BLACK STAR used as BEST classification badge text glyph) and U+00D7 (multiplication sign) are allowed.
EMOJI_RE = re.compile(
    r"[\U0001F000-\U0001FAFF"
    r"\U0001F1E6-\U0001F1FF"
    r"\u2600-\u2604\u2606-\u26FF"
    r"\u2700-\u27BF"
    r"\u2300-\u23FF"
    r"\u2B00-\u2BFF"
    r"\uFE0F\u200D]"
)


def main() -> int:
    violations: list[tuple[str, int, str, str]] = []
    scanned = 0
    for dirpath, dirnames, filenames in os.walk(ROOT):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS]
        for fname in filenames:
            _, ext = os.path.splitext(fname)
            if ext.lower() not in ALLOWED_EXT:
                continue
            path = os.path.join(dirpath, fname)
            if fname == "check_no_emoji.py":
                continue
            scanned += 1
            try:
                with open(path, encoding="utf-8") as f:
                    for lineno, line in enumerate(f, 1):
                        for m in EMOJI_RE.finditer(line):
                            ch = m.group(0)
                            violations.append((os.path.relpath(path, ROOT), lineno, ch, f"U+{ord(ch):04X}"))
            except UnicodeDecodeError:
                continue

    if violations:
        print(f"FAIL: found {len(violations)} disallowed emoji/pictograph character(s) across {scanned} files:")
        for rel, ln, ch, code in violations[:50]:
            print(f"  {rel}:{ln}: {code} ({ch!r})")
        return 1

    print(f"OK: 0 emoji violations across {scanned} scanned files.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
