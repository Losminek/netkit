import tempfile
import unittest
from pathlib import Path

import update_terminal_width as width

EAST = """# EastAsianWidth-test.txt
0000..001F;N # Cc
1100..115F;W # Lo HANGUL CHOSEONG
3000;F # Zs IDEOGRAPHIC SPACE
3001..3003;W
4E00..9FFF;W
"""
CATEGORY = """# DerivedGeneralCategory-test.txt
00AD ; Cf # SOFT HYPHEN
0300..036F ; Mn
200B..200F ; Cf
20DD..20E0 ; Me
0041..005A ; Lu
"""


class TerminalWidthGeneratorTests(unittest.TestCase):
    def test_parse_merges_adjacent_wide_ranges(self) -> None:
        self.assertEqual(width.parse(EAST, width.WIDE_VALUES), [(0x1100, 0x115F), (0x3000, 0x3003), (0x4E00, 0x9FFF)])

    def test_zero_width_keeps_soft_hyphen_and_adds_hangul_jamo(self) -> None:
        generated = width.tables(EAST, CATEGORY)
        self.assertIn("0x300, 0x36F", generated)
        self.assertIn("0x1160, 0x11FF", generated)
        self.assertNotIn("0xAD", generated)
        self.assertEqual(width.without([(1, 5)], 3), [(1, 2), (4, 5)])

    def test_replace_requires_one_table_block(self) -> None:
        source = ("object TerminalWidth {\n    private val WIDE = intArrayOf(\n        0x1, 0x2,\n    )\n\n"
                  "    private val ZERO = intArrayOf(\n        0x3, 0x4,\n    )\n}\n")
        result = width.replace_tables(source, width.tables(EAST, CATEGORY))
        self.assertIn("0x4E00, 0x9FFF", result)
        self.assertTrue(result.endswith("    )\n}\n"))
        with self.assertRaises(ValueError):
            width.replace_tables("object TerminalWidth {}\n", "")

    def test_main_rewrites_target_file(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "east.txt").write_text(EAST, encoding="utf-8")
            (root / "category.txt").write_text(CATEGORY, encoding="utf-8")
            target = root / "TerminalWidth.kt"
            target.write_text(width.TARGET.read_text(encoding="utf-8"), encoding="utf-8")
            self.assertEqual(width.main([str(root / "east.txt"), str(root / "category.txt"), str(target)]), 0)
            self.assertIn("0x3000, 0x3003", target.read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
