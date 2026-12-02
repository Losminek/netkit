"""One loopback-only TCP measurement. The first stdout line is the selected port."""
import argparse
from contextlib import ExitStack
import json
import io
import selectors
import socket
import struct
import time
from typing import Any

MAX_JSON = 65536
BLOCK = 128 * 1024
COOKIE_SIZE = 37
CLIENT_TERMINATE = 12
DONE = 16


def exact(reader: io.IOBase, size: int) -> bytes:
    data = bytearray()
    while len(data) < size:
        chunk = reader.read(size - len(data))
        if not chunk:
            raise EOFError("short control message")
        data.extend(chunk)
    return bytes(data)


def read_json(reader: io.IOBase) -> dict[str, Any]:
    length, = struct.unpack("!I", exact(reader, 4))
    if not 1 <= length <= MAX_JSON:
        raise ValueError("JSON length")
    value = json.loads(exact(reader, length).decode("utf-8"))
    if not isinstance(value, dict):
        raise ValueError("expected object")
    return value


def frame(value: dict[str, Any]) -> bytes:
    body = json.dumps(value, separators=(",", ":"), allow_nan=False).encode()
    if not 1 <= len(body) <= MAX_JSON:
        raise ValueError("JSON length")
    return struct.pack("!I", len(body)) + body


def stream_id(index: int) -> int:
    return 1 if index == 0 else index + 2


def transfer(control: socket.socket, streams: list[socket.socket], reverse: bool,
             seconds: int, rate: int) -> tuple[list[int], bool]:
    counts = [0] * len(streams)
    payload = memoryview(bytes(BLOCK))
    start = time.monotonic()
    with selectors.DefaultSelector() as selector:
        selector.register(control, selectors.EVENT_READ, None)
        for index, stream in enumerate(streams):
            stream.setblocking(False)
            selector.register(stream, selectors.EVENT_WRITE if reverse else selectors.EVENT_READ, index)
        while time.monotonic() - start < seconds + 10:
            for key, _ in selector.select(0.1):
                if key.data is None:
                    state = control.recv(1)
                    if state == bytes([CLIENT_TERMINATE]):
                        return counts, True
                    if state != b'\x04':
                        raise ValueError("expected TEST_END")
                    return counts, False
                i = int(key.data)
                try:
                    if reverse:
                        limit = BLOCK
                        if rate:
                            credit = int((time.monotonic() - start + 0.002) * rate / 8) - counts[i]
                            if credit <= 0:
                                continue
                            limit = min(BLOCK, credit)
                        counts[i] += streams[i].send(payload[:limit])
                    else:
                        size = len(streams[i].recv(BLOCK))
                        if not size:
                            selector.unregister(streams[i])
                        counts[i] += size
                except BlockingIOError:
                    pass
            if reverse and rate:
                time.sleep(0.001)
    raise TimeoutError("client did not end test")


def serve(listener: socket.socket) -> None:
    with ExitStack() as stack:
        control = stack.enter_context(listener.accept()[0])
        control.settimeout(10)
        reader = stack.enter_context(control.makefile("rb", buffering=0))
        cookie = exact(reader, COOKIE_SIZE)
        if cookie[-1] != 0:
            raise ValueError("cookie")
        control.sendall(bytes([9]))
        params = read_json(reader)
        count = params["parallel"]
        seconds = params["time"]
        rate = params.get("bandwidth", 0)
        if (params.get("tcp") is not True or type(count) is not int or not 1 <= count <= 8
                or type(seconds) is not int or not 3 <= seconds <= 30
                or type(rate) is not int or not 0 <= rate <= 10**12):
            raise ValueError("test parameters")
        reverse = params.get("reverse") is True
        streams = []
        control.sendall(bytes([10]))
        for _ in range(count):
            stream = stack.enter_context(listener.accept()[0])
            stream.settimeout(10)
            with stream.makefile("rb", buffering=0) as handshake:
                if exact(handshake, COOKIE_SIZE) != cookie:
                    raise ValueError("stream cookie")
            streams.append(stream)
        start = time.monotonic()
        control.sendall(bytes([1, 2]))
        counts, cancelled = transfer(control, streams, reverse, seconds, rate)
        end_time = time.monotonic() - start
        if cancelled:
            return
        control.sendall(bytes([13]))
        client = read_json(reader)
        rows = client["streams"]
        if ([row["id"] for row in rows] != [stream_id(i) for i in range(count)]
                or any(row["bytes"] <= 0 for row in rows) or min(counts) <= 0):
            raise ValueError("expected payload in every stream")
        if client["sender_has_retransmits"] != (-1 if reverse else 0):
            raise ValueError("wrong sender")
        results = {"sender_has_retransmits": 1 if reverse else -1, "streams": [
            {"id": stream_id(i), "bytes": size, "end_time": end_time, "retransmits": i + 1 if reverse else -1}
            for i, size in enumerate(counts)]}
        control.sendall(frame(results) + bytes([14]))
        if exact(reader, 1) != bytes([DONE]):
            raise ValueError("expected IPERF_DONE")
        print(sum(counts), end_time, flush=True)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=5201, help="0 selects an ephemeral port")
    args = parser.parse_args()
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as listener:
        listener.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        listener.bind(("127.0.0.1", args.port))
        listener.listen(9)
        listener.settimeout(30)
        print(listener.getsockname()[1], flush=True)
        serve(listener)


if __name__ == "__main__":
    main()
