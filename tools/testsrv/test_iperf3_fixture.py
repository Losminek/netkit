import importlib.util
import io
from pathlib import Path
import struct
import unittest

spec = importlib.util.spec_from_file_location("iperf3_fixture", Path(__file__).with_name("iperf3_fixture.py"))
assert spec is not None and spec.loader is not None
fixture = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fixture)


class FragmentedReader(io.BytesIO):
    def read(self, size: int | None = -1) -> bytes:
        return super().read(2 if size is None or size < 0 else min(size, 2))


class FrameTests(unittest.TestCase):
    def test_fragmentation_and_coalescing(self) -> None:
        obj = {"name": "měření", "streams": [1, 3]}
        stream = FragmentedReader(fixture.frame(obj) + b'\x0e')
        self.assertEqual(fixture.read_json(stream), obj)
        self.assertEqual(stream.read(1), b'\x0e')

    def test_rejects_bad_lengths_before_payload(self) -> None:
        for size in (0, 65537, 0xFFFFFFFF):
            with self.assertRaises(ValueError):
                fixture.read_json(io.BytesIO(struct.pack("!I", size)))

    def test_truncated_and_non_object(self) -> None:
        with self.assertRaises(EOFError):
            fixture.read_json(FragmentedReader(b'\x00\x00\x00\x05{}'))
        with self.assertRaises(ValueError):
            fixture.read_json(FragmentedReader(b'\x00\x00\x00\x02[]'))


if __name__ == "__main__":
    unittest.main()
