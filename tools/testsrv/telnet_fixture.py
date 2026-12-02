"""Single-session Telnet peer for the NetKit JVM test. TCP binds only to localhost."""

import argparse
import socket
import sys
from typing import BinaryIO


def exchange(reader: BinaryIO, writer: BinaryIO) -> None:
    def send(data: bytes) -> None:
        writer.write(data)
        writer.flush()

    def expect(data: bytes) -> None:
        if reader.read(len(data)) != data:
            raise ValueError("Unexpected client frame")

    # Remote ECHO, client TTYPE and NAWS, unknown DO. Split across IAC boundaries.
    for fragment in ("ff", "fb01fffd18ff", "fd1ffffd55fffa1801ff", "f0"):
        send(bytes.fromhex(fragment))
    send("Připraven\r\n".encode())
    expect(bytes.fromhex("fffd01 fffb18 fffb1f fffa1f00500018fff0 fffc55 fffa1800"))
    expect(b"xterm-256color" + bytes.fromhex("fff0"))
    expect(bytes.fromhex("fffa1f00780028fff0"))
    expect(b"ok\r\n")
    send(b"OK\r\n")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--stdio", action="store_true", help="use pipes for socket-restricted test hosts")
    args = parser.parse_args()
    if args.stdio:
        exchange(sys.stdin.buffer, sys.stdout.buffer)
        return
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        listener.listen(1)
        listener.settimeout(10)
        print(listener.getsockname()[1], flush=True)
        client, _ = listener.accept()
        with client:
            client.settimeout(10)
            with client.makefile("rb") as reader, client.makefile("wb") as writer:
                exchange(reader, writer)


if __name__ == "__main__":
    main()
