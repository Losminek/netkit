#!/usr/bin/env python3
"""Receive and validate NetKit WoL magic packets on loopback.

By default exactly three 102-byte packets for AA:BB:CC:DD:EE:FF on 127.0.0.1:9009 (the WoL E2E
contract). ``--secureon`` (assignment 39) expects the 4- or 6-byte SecureOn password appended,
i.e. 106 or 108 bytes; ``--count`` changes the number of packets.
"""

import argparse
import socket
import sys
import time


HOST = "127.0.0.1"
PORT = 9009
EXPECTED_MAC = bytes.fromhex("aabbccddeeff")
EXPECTED_PACKET = b"\xff" * 6 + EXPECTED_MAC * 16


def expected_packet(secureon: bytes = b"") -> bytes:
    """Magic packet for EXPECTED_MAC, followed by the optional SecureOn password."""
    if len(secureon) not in (0, 4, 6):
        raise ValueError("SecureOn password must be 4 or 6 bytes")
    return EXPECTED_PACKET + secureon


def parse_secureon(text: str) -> bytes:
    value = bytes.fromhex(text.replace(":", "").replace("-", ""))
    expected_packet(value)
    return value


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--timeout",
        type=float,
        default=60.0,
        help="seconds to wait for one datagram (default: 60)",
    )
    parser.add_argument("--count", type=int, default=3, help="packets expected (default: 3)")
    parser.add_argument("--port", type=int, default=PORT, help=f"UDP port on {HOST} (default: {PORT})")
    parser.add_argument("--secureon", default="", help="expected SecureOn password as hex (4 or 6 bytes)")
    args = parser.parse_args()
    if args.timeout <= 0:
        parser.error("--timeout must be greater than zero")
    if not 1 <= args.count <= 10 or not 1 <= args.port <= 65535:
        parser.error("--count must be 1..10 and --port 1..65535")
    try:
        secureon = parse_secureon(args.secureon) if args.secureon else b""
    except ValueError as error:
        parser.error(f"--secureon: {error}")
    expected = expected_packet(secureon)

    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as listener:
        listener.settimeout(args.timeout)
        listener.bind((HOST, args.port))
        print(f"LISTENING {HOST}:{args.port} timeout={args.timeout:g}s", flush=True)
        packets = []
        times = []
        try:
            for _ in range(args.count):
                packet, peer = listener.recvfrom(2048)
                if packet != expected or peer[0] != HOST:
                    print(f"FAIL: invalid packet ({len(packet)} B) or non-loopback peer", flush=True)
                    return 1
                packets.append((packet, peer))
                times.append(time.monotonic())
            listener.settimeout(0.5)
            try:
                listener.recvfrom(2048)
            except TimeoutError:
                pass  # Exactly the configured number of datagrams; no extra packet.
            else:
                print("FAIL: unexpected extra WoL packet", flush=True)
                return 1
        except TimeoutError:
            print(f"FAIL: timeout waiting for all {args.count} WoL packets", flush=True)
            return 1
        print(f"packet_count={args.count}", flush=True)
        print("interval_ms=" + ",".join(str(round((b-a)*1000,3)) for a,b in zip(times,times[1:])), flush=True)

    packet, peer = packets[-1]
    print(f"peer={peer[0]}:{peer[1]}")
    print(f"length={len(packet)}")
    # The SecureOn password stays out of the log even in a test: only its length is printed.
    print(f"payload_hex={packet[:102].hex()}" + (f"+secureon[{len(secureon)}B]" if secureon else ""))
    if packet != expected:
        print(f"FAIL: expected exactly 6*ff + 16*aa:bb:cc:dd:ee:ff ({len(expected)} bytes)")
        return 1

    print(f"PASS: exact {len(expected)}-byte WoL packet for AA:BB:CC:DD:EE:FF" + (" with SecureOn" if secureon else ""))
    return 0


if __name__ == "__main__":
    sys.exit(main())
