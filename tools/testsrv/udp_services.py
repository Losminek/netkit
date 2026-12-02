#!/usr/bin/env python3
"""Minimal loopback UDP responders for NetKit's "Identify services" probe (assignment 39).

SNMPv2c GetRequest -> GetResponse with synthetic sysDescr/sysName (only for the configured
community; anything else is silently dropped like a real agent), NTP mode 3 -> mode 4
(stratum 2, reference 192.0.2.1) and DNS ``version.bind CH TXT`` -> "netkit-fixture".
Standard library only; binds 127.0.0.1 exclusively. Prints one ``READY`` line with the ports.
"""

from __future__ import annotations

import argparse
import selectors
import socket
import sys
import time

HOST = "127.0.0.1"
SYS_DESCR_OID = (1, 3, 6, 1, 2, 1, 1, 1, 0)
SYS_NAME_OID = (1, 3, 6, 1, 2, 1, 1, 5, 0)
SYS_DESCR = b"NetKit fixture SNMP agent (synthetic)"
SYS_NAME = b"netkit-fixture"
NTP_REFERENCE = bytes((192, 0, 2, 1))
DNS_VERSION = b"netkit-fixture"
MAX_DATAGRAM = 4096


class BerError(ValueError):
    pass


def ber_read(data: bytes, offset: int, limit: int) -> tuple[int, int, int]:
    """Return (tag, content_start, content_end) of one definite-length element."""
    if offset + 2 > limit:
        raise BerError("short")
    tag = data[offset]
    first = data[offset + 1]
    cursor = offset + 2
    if first < 0x80:
        size = first
    elif first in (0x81, 0x82):
        count = first - 0x80
        if cursor + count > limit:
            raise BerError("short length")
        size = int.from_bytes(data[cursor:cursor + count], "big")
        cursor += count
    else:
        raise BerError("unsupported length")
    end = cursor + size
    if end > limit:
        raise BerError("element beyond parent")
    return tag, cursor, end


def ber_children(data: bytes, start: int, end: int) -> list[tuple[int, int, int]]:
    out = []
    cursor = start
    while cursor < end:
        child = ber_read(data, cursor, end)
        out.append(child)
        cursor = child[2]
        if len(out) > 16:
            raise BerError("too many children")
    return out


def tlv(tag: int, content: bytes) -> bytes:
    size = len(content)
    if size < 0x80:
        header = bytes((tag, size))
    elif size <= 0xFF:
        header = bytes((tag, 0x81, size))
    else:
        header = bytes((tag, 0x82)) + size.to_bytes(2, "big")
    return header + content


def ber_int(value: int) -> bytes:
    length = max(1, (value.bit_length() + 8) // 8)
    return tlv(0x02, value.to_bytes(length, "big", signed=True))


def decode_oid(content: bytes) -> tuple[int, ...]:
    if not content:
        raise BerError("empty oid")
    arcs = [min(content[0] // 40, 2)]
    arcs.append(content[0] - arcs[0] * 40)
    value = 0
    for byte in content[1:]:
        value = (value << 7) | (byte & 0x7F)
        if not byte & 0x80:
            arcs.append(value)
            value = 0
    return tuple(arcs)


def encode_oid(arcs: tuple[int, ...]) -> bytes:
    body = bytearray([arcs[0] * 40 + arcs[1]])
    for arc in arcs[2:]:
        groups = [arc & 0x7F]
        arc >>= 7
        while arc:
            groups.append(0x80 | (arc & 0x7F))
            arc >>= 7
        body.extend(reversed(groups))
    return tlv(0x06, bytes(body))


def snmp_response(request: bytes, community: bytes) -> bytes | None:
    """GetResponse for a v2c GetRequest with [community]; None means stay silent."""
    try:
        tag, start, end = ber_read(request, 0, len(request))
        if tag != 0x30 or end != len(request):
            return None
        version, given, pdu = ber_children(request, start, end)
        if version[0] != 0x02 or request[version[1]:version[2]] != b"\x01":
            return None
        if given[0] != 0x04 or request[given[1]:given[2]] != community:
            return None
        if pdu[0] != 0xA0:
            return None
        request_id, _status, _index, bindings = ber_children(request, pdu[1], pdu[2])
        oids = []
        for _tag, b_start, b_end in ber_children(request, bindings[1], bindings[2]):
            oid, _value = ber_children(request, b_start, b_end)
            oids.append(decode_oid(request[oid[1]:oid[2]]))
    except (BerError, ValueError):
        return None
    values = {SYS_DESCR_OID: SYS_DESCR, SYS_NAME_OID: SYS_NAME}
    out = b"".join(
        tlv(0x30, encode_oid(oid) + (tlv(0x04, values[oid]) if oid in values else tlv(0x80, b"")))
        for oid in oids
    )
    pdu_out = tlv(0xA2, tlv(0x02, request[request_id[1]:request_id[2]]) + ber_int(0) + ber_int(0) + tlv(0x30, out))
    return tlv(0x30, ber_int(1) + tlv(0x04, community) + pdu_out)


def ntp_response(request: bytes) -> bytes | None:
    if len(request) < 48 or request[0] & 0x07 != 3:
        return None
    reply = bytearray(48)
    reply[0] = (0 << 6) | (4 << 3) | 4
    reply[1] = 2
    reply[12:16] = NTP_REFERENCE
    reply[24:32] = request[40:48]
    return bytes(reply)


def dns_response(request: bytes) -> bytes | None:
    if len(request) < 12 or request[2] & 0x80:
        return None
    cursor = 12
    labels = []
    while cursor < len(request) and request[cursor] != 0:
        size = request[cursor]
        if size > 63 or cursor + 1 + size > len(request):
            return None
        labels.append(request[cursor + 1:cursor + 1 + size].lower())
        cursor += 1 + size
    if cursor + 5 > len(request):
        return None
    qtype = int.from_bytes(request[cursor + 1:cursor + 3], "big")
    qclass = int.from_bytes(request[cursor + 3:cursor + 5], "big")
    question = request[12:cursor + 5]
    match = labels == [b"version", b"bind"] and qtype == 16 and qclass == 3
    rcode = 0 if match else 5
    header = request[0:2] + bytes((0x84, rcode)) + b"\x00\x01" + (b"\x00\x01" if match else b"\x00\x00") + b"\x00\x00\x00\x00"
    answer = b""
    if match:
        data = bytes((len(DNS_VERSION),)) + DNS_VERSION
        answer = b"\xc0\x0c\x00\x10\x00\x03\x00\x00\x00\x00" + len(data).to_bytes(2, "big") + data
    return header + question + answer


def open_socket(port: int) -> socket.socket:
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.bind((HOST, port))
    sock.setblocking(False)
    return sock


def serve(community: bytes, ports: tuple[int, int, int], duration: float) -> int:
    handlers = {}
    selector = selectors.DefaultSelector()
    sockets = []
    try:
        for port, handler in zip(ports, (lambda data: snmp_response(data, community), ntp_response, dns_response)):
            sock = open_socket(port)
            sockets.append(sock)
            handlers[sock.fileno()] = handler
            selector.register(sock, selectors.EVENT_READ)
        actual = [sock.getsockname()[1] for sock in sockets]
        print(f"READY snmp={actual[0]} ntp={actual[1]} dns={actual[2]}", flush=True)
        deadline = time.monotonic() + duration
        while (remaining := deadline - time.monotonic()) > 0:
            for key, _events in selector.select(timeout=min(remaining, 0.5)):
                sock = key.fileobj
                assert isinstance(sock, socket.socket)
                data, peer = sock.recvfrom(MAX_DATAGRAM + 1)
                if peer[0] != HOST or len(data) > MAX_DATAGRAM:
                    continue
                reply = handlers[sock.fileno()](data)
                if reply is not None:
                    sock.sendto(reply, peer)
        return 0
    finally:
        selector.close()
        for sock in sockets:
            sock.close()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--community", required=True, help="synthetic SNMP community the agent accepts")
    parser.add_argument("--snmp-port", type=int, default=0)
    parser.add_argument("--ntp-port", type=int, default=0)
    parser.add_argument("--dns-port", type=int, default=0)
    parser.add_argument("--duration", type=float, default=60.0, help="seconds to serve (default 60)")
    args = parser.parse_args(argv)
    ports = (args.snmp_port, args.ntp_port, args.dns_port)
    if any(port < 0 or port > 65535 for port in ports) or not 0 < args.duration <= 3600:
        parser.error("ports must be 0..65535 and duration 0..3600 s")
    community = args.community.encode()
    if not 1 <= len(community) <= 255:
        parser.error("community must be 1..255 bytes")
    return serve(community, ports, args.duration)


if __name__ == "__main__":
    sys.exit(main())
