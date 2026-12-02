"""Loopback checks for wol_listener.py, including the SecureOn variant (assignment 39)."""

from __future__ import annotations

import socket
import subprocess
import sys
import time
import unittest
from pathlib import Path

try:
    import wol_listener as listener
except ModuleNotFoundError:
    from testsrv import wol_listener as listener

SCRIPT = Path(__file__).with_name("wol_listener.py")


def free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
        probe.bind(("127.0.0.1", 0))
        return probe.getsockname()[1]


class ListenerTests(unittest.TestCase):
    def test_expected_packet_lengths(self) -> None:
        self.assertEqual(len(listener.expected_packet()), 102)
        self.assertEqual(len(listener.expected_packet(bytes(6))), 108)
        self.assertEqual(len(listener.expected_packet(bytes(4))), 106)
        with self.assertRaises(ValueError):
            listener.expected_packet(bytes(5))
        self.assertEqual(listener.parse_secureon("11:22:33:44:55:66"), bytes.fromhex("112233445566"))

    def run_listener(self, secureon: str, packet: bytes) -> tuple[int, str]:
        port = free_port()
        process = subprocess.Popen([sys.executable, "-I", str(SCRIPT), "--timeout", "5", "--count", "1", "--port", str(port),
                                    "--secureon", secureon], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        try:
            assert process.stdout is not None
            self.assertIn("LISTENING", process.stdout.readline())
            time.sleep(0.05)
            with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sender:
                sender.sendto(packet, ("127.0.0.1", port))
            output, _ = process.communicate(timeout=10)
            return process.returncode, output
        finally:
            if process.poll() is None:
                process.kill()
                process.wait(timeout=5)

    def test_secureon_packet_of_108_bytes_passes(self) -> None:
        code, output = self.run_listener("112233445566", listener.expected_packet(bytes.fromhex("112233445566")))
        self.assertEqual(code, 0, output)
        self.assertIn("length=108", output)
        self.assertNotIn("112233445566", output)

    def test_plain_packet_fails_when_secureon_is_expected(self) -> None:
        code, output = self.run_listener("112233445566", listener.expected_packet())
        self.assertEqual(code, 1, output)
        self.assertIn("102 B", output)


if __name__ == "__main__":
    unittest.main()
