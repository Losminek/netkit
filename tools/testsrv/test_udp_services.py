"""Unit and loopback checks for the synthetic SNMP/NTP/DNS UDP fixture."""

from __future__ import annotations

import socket
import subprocess
import sys
import unittest
from pathlib import Path

try:
    import udp_services as fixture
except ModuleNotFoundError:
    from testsrv import udp_services as fixture

COMMUNITY = b"fixture-community"


def snmp_get(request_id: int, community: bytes = COMMUNITY) -> bytes:
    bindings = b"".join(fixture.tlv(0x30, fixture.encode_oid(oid) + b"\x05\x00")
                        for oid in (fixture.SYS_DESCR_OID, fixture.SYS_NAME_OID))
    pdu = fixture.tlv(0xA0, fixture.ber_int(request_id) + fixture.ber_int(0) + fixture.ber_int(0) + fixture.tlv(0x30, bindings))
    return fixture.tlv(0x30, fixture.ber_int(1) + fixture.tlv(0x04, community) + pdu)


class HandlerTests(unittest.TestCase):
    def test_snmp_answers_only_matching_community(self) -> None:
        reply = fixture.snmp_response(snmp_get(300), COMMUNITY)
        assert reply is not None
        self.assertIn(fixture.SYS_DESCR, reply)
        self.assertIn(fixture.SYS_NAME, reply)
        self.assertIn(fixture.ber_int(300), reply)
        self.assertIsNone(fixture.snmp_response(snmp_get(300, b"wrong"), COMMUNITY))
        self.assertIsNone(fixture.snmp_response(b"\x30\x80\x00\x00", COMMUNITY))
        self.assertIsNone(fixture.snmp_response(snmp_get(300)[:-3], COMMUNITY))

    def test_ntp_copies_transmit_into_origin(self) -> None:
        request = bytearray(48)
        request[0] = 0x23
        request[40:48] = bytes(range(1, 9))
        reply = fixture.ntp_response(bytes(request))
        assert reply is not None
        self.assertEqual(reply[0] & 7, 4)
        self.assertEqual(reply[1], 2)
        self.assertEqual(reply[12:16], fixture.NTP_REFERENCE)
        self.assertEqual(reply[24:32], bytes(range(1, 9)))
        self.assertIsNone(fixture.ntp_response(bytes(47)))

    def test_dns_version_bind_and_refusal(self) -> None:
        question = b"\x07version\x04bind\x00\x00\x10\x00\x03"
        reply = fixture.dns_response(b"\x12\x34\x00\x00\x00\x01\x00\x00\x00\x00\x00\x00" + question)
        assert reply is not None
        self.assertEqual(reply[:2], b"\x12\x34")
        self.assertEqual(reply[3] & 0x0F, 0)
        self.assertTrue(reply.endswith(fixture.DNS_VERSION))
        other = fixture.dns_response(b"\x12\x34\x00\x00\x00\x01\x00\x00\x00\x00\x00\x00" + b"\x07example\x00\x00\x01\x00\x01")
        assert other is not None
        self.assertEqual(other[3] & 0x0F, 5)


class LoopbackTests(unittest.TestCase):
    def test_server_binds_loopback_and_answers(self) -> None:
        script = Path(__file__).with_name("udp_services.py")
        process = subprocess.Popen([sys.executable, "-I", str(script), "--community", COMMUNITY.decode(), "--duration", "20"],
                                   stdout=subprocess.PIPE, text=True)
        try:
            assert process.stdout is not None
            line = process.stdout.readline().split()
            self.assertEqual(line[0], "READY")
            ports = {key: int(value) for key, value in (part.split("=") for part in line[1:])}
            with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as client:
                client.settimeout(3)
                client.sendto(snmp_get(7), ("127.0.0.1", ports["snmp"]))
                data, peer = client.recvfrom(4096)
                self.assertEqual(peer[0], "127.0.0.1")
                self.assertIn(fixture.SYS_NAME, data)
        finally:
            process.terminate()
            process.wait(timeout=5)


if __name__ == "__main__":
    unittest.main()
