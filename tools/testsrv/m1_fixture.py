#!/usr/bin/env python3
"""Private, loopback-only TCP/SSH test fixture for NetKit M1."""

from __future__ import annotations

import argparse
import errno
import hashlib
import hmac
import io
import json
import os
import posixpath
import queue
import secrets
import select
import shutil
import signal
import socket
import socketserver
import stat
import struct
import sys
import tempfile
import threading
import time
from pathlib import Path
from typing import Any

import paramiko  # pyright: ignore[reportMissingModuleSource]
from paramiko.common import AUTH_FAILED, AUTH_SUCCESSFUL, OPEN_FAILED_ADMINISTRATIVELY_PROHIBITED, OPEN_SUCCEEDED  # pyright: ignore[reportMissingModuleSource]
from paramiko.server import InteractiveQuery  # pyright: ignore[reportMissingModuleSource]
from paramiko.message import Message  # pyright: ignore[reportMissingModuleSource]
from paramiko.sftp import (CMD_EXTENDED, CMD_INIT, CMD_NAME, CMD_REALPATH, CMD_VERSION, SFTP_FAILURE,  # pyright: ignore[reportMissingModuleSource]
                           SFTP_OK, SFTP_OP_UNSUPPORTED, SFTPError)
from paramiko.sftp_attr import SFTPAttributes  # pyright: ignore[reportMissingModuleSource]
from paramiko.sftp_handle import SFTPHandle  # pyright: ignore[reportMissingModuleSource]
from paramiko.sftp_server import SFTPServer  # pyright: ignore[reportMissingModuleSource]
from paramiko.sftp_si import SFTPServerInterface  # pyright: ignore[reportMissingModuleSource]
from cryptography.hazmat.primitives import serialization  # pyright: ignore[reportMissingImports]
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey  # pyright: ignore[reportMissingImports]

BIND_ADDRESS = "127.0.0.1"
EMULATOR_HOST = "10.0.2.2"
TCP_BANNER_PORT = 18081
TCP_CLOSED_PORT = 18082
TCP_SILENT_PORT = 18083
SSH_PORT = 22222
# Zadání 41: loopback TCP echo (target of -L/-D) and a second SSH server reachable through ProxyJump.
TCP_ECHO_PORT = 18084
SSH_JUMP_TARGET_PORT = 22223
FORWARD_ALLOWED_PORTS = frozenset({TCP_ECHO_PORT, SSH_JUMP_TARGET_PORT})
FORWARD_ALLOWED_HOSTS = frozenset({"127.0.0.1", "localhost"})
FORWARD_MAX_SECONDS = 300.0
FORWARD_MAX_BYTES = 8 * 1024 * 1024
MAX_FORWARDS_PER_TRANSPORT = 16
ECHO_MAX_BYTES = 64 * 1024
MAX_DURATION_SECONDS = 600
MAX_ACTIVE_SESSIONS = 8
SSH_CHANNEL_ACCEPT_SECONDS = 120.0
USERNAME = "netkit-test"
TCP_BANNER = b"NETKIT_TCP\r\n"
READY_LINE = b"\x1b[1;32mNETKIT_FIXTURE_READY\x1b[0m\r\nfixture> "
SUCCESS_LINE = b"\r\n\x1b[1;32mNETKIT_TEST_OK\x1b[0m\r\nfixture> "
INTERRUPT_LINE = b"\r\n^C\r\nNETKIT_INTERRUPT_OK\r\nfixture> "
DISABLED_LINE = b"\r\nCommand disabled in NetKit fixture.\r\nfixture> "
RESIZE_PREFIX = b"\r\nNETKIT_RESIZE_OK "
# Zadání 42: SFTP sandbox (see seed_sftp_root); limits keep a test from filling the host disk.
SFTP_ROOT_NAME = "sftp-root"
SFTP_HOME = "/home/netkit-test"
SFTP_HELLO = b"NETKIT_SFTP_HELLO\n"
SFTP_DATA_SIZE = 300_000
SFTP_MAX_FILE_BYTES = 8 * 1024 * 1024
SFTP_MAX_LIST = 1000
SFTP_MAX_CHANNELS_PER_TRANSPORT = 4  # open at the same time; closed ones are not counted
# Review round 1: reading `hang.bin` blocks like a stuck peer (bounded so the fixture never leaks a thread).
SFTP_HANG_NAME = "hang.bin"
SFTP_HANG_SECONDS = 45.0
SFTP_SUBSYSTEM_WAIT_SECONDS = 5.0


def _xterm_colors() -> bytes:
    """Zadani 43: canned output equivalent to printf of 256 SGR 48;5 swatches; byte-identical to
    xtermColorDemo() in shared/src/commonTest/.../TerminalXtermTest.kt. Nothing is executed."""
    parts = ["\r\n256 colors\r\n"]
    for line in range(16):
        parts.extend(f"\x1b[48;5;{line * 16 + column}m  " for column in range(16))
        parts.append("\x1b[0m\r\n")
    parts.append("\x1b[38;2;255;100;0mTRUE\x1b[0m \x1b[1mBOLD\x1b[0m \x1b[2mDIM\x1b[0m \x1b[3mITAL\x1b[0m ")
    parts.append("\x1b[4mUNDER\x1b[0m \x1b[7mINV\x1b[0m \u4e2d\u6587\r\n")
    parts.append("NETKIT_XTERM_COLORS_OK\r\nfixture> ")
    return "".join(parts).encode("utf-8")


XTERM_COLORS = _xterm_colors()
# Full-screen style output: alternate screen, OSC 2 title, DEC line drawing, scroll region and wide characters.
XTERM_ALT = ("\x1b[?1049h\x1b[H\x1b[2J\x1b]2;NetKit alt\x07"
             "\x1b(0lqqqqqqqqqqqqqqqqk\x1b(B\r\n"
             "\x1b(0x\x1b(B \x1b[1;33mALT SCREEN\x1b[0m     \x1b(0x\x1b(B\r\n"
             "\x1b(0x\x1b(B \u5bbd\u5b57\u7b26 \U0001F600       \x1b(0x\x1b(B\r\n"
             "\x1b(0mqqqqqqqqqqqqqqqqj\x1b(B\r\n"
             "\x1b[6;8r\x1b[6;1Hregion-1\r\nregion-2\r\nregion-3\r\nregion-4\x1b[r"
             "\x1b[10;1HNETKIT_XTERM_ALT_OK\r\n").encode("utf-8")
XTERM_MAIN = b"\x1b[?1049l\r\nNETKIT_XTERM_MAIN_OK\r\nfixture> "
XTERM_RESPONSES = {"netkit-xterm-colors": XTERM_COLORS, "netkit-xterm-alt": XTERM_ALT, "netkit-xterm-main": XTERM_MAIN}


def config_path(fixture_dir: Path) -> Path:
    return fixture_dir / "m1-fixture.json"


def create_private_directory(requested: str | None) -> Path:
    if requested is None:
        directory = Path(tempfile.mkdtemp(prefix="netkit-fixture-", dir="/tmp"))
    else:
        candidate = Path(requested).absolute()
        if candidate.parent.resolve() != Path("/tmp").resolve():
            raise ValueError("Fixture directory must be a new direct child of /tmp")
        candidate.mkdir(mode=0o700, parents=False, exist_ok=False)
        directory = candidate
    directory.chmod(0o700)
    if directory.is_symlink() or directory.resolve().parent != Path("/tmp").resolve():
        raise ValueError("Unsafe fixture directory")
    return directory


def write_private_key(key: paramiko.PKey, path: Path) -> None:
    previous_umask = os.umask(0o077)
    try:
        key.write_private_key_file(str(path))
    finally:
        os.umask(previous_umask)
    path.chmod(0o600)


def write_private_bytes(content: bytes, path: Path) -> None:
    descriptor = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(descriptor, "wb") as stream:
        stream.write(content)
    path.chmod(0o600)


def fingerprint(key: paramiko.PKey) -> str:
    import base64
    import hashlib

    digest = hashlib.sha256(key.asbytes()).digest()
    return "SHA256:" + base64.b64encode(digest).decode("ascii").rstrip("=")


def shell_response(command: str) -> bytes:
    """Pure response policy; never converts user input into an OS command."""
    if command == "netkit-check":
        return SUCCESS_LINE
    if command in XTERM_RESPONSES:
        return XTERM_RESPONSES[command]
    if command:
        return DISABLED_LINE
    return b"\r\nfixture> "


def create_fixture(requested_dir: str | None, include_rotated_host_key: bool) -> dict[str, Any]:
    fixture_dir = create_private_directory(requested_dir)
    credential_value = secrets.token_urlsafe(24)
    host_key = paramiko.RSAKey.generate(3072)
    signing_key = Ed25519PrivateKey.generate()
    private_key_bytes = signing_key.private_bytes(
        encoding=serialization.Encoding.PEM,
        format=serialization.PrivateFormat.OpenSSH,
        encryption_algorithm=serialization.NoEncryption(),
    )
    client_key = paramiko.Ed25519Key.from_private_key(io.StringIO(private_key_bytes.decode("ascii")))
    host_path = fixture_dir / "ssh_host_rsa"
    client_key_path = fixture_dir / "ssh_client_ed25519"
    jump_target_key = paramiko.RSAKey.generate(3072)
    jump_target_path = fixture_dir / "ssh_jump_target_rsa"
    write_private_key(host_key, host_path)
    write_private_key(jump_target_key, jump_target_path)
    write_private_bytes(private_key_bytes, client_key_path)
    rotated_host_path: Path | None = None
    rotated_host_fingerprint: str | None = None
    rotated_host_public_key: str | None = None
    if include_rotated_host_key:
        rotated_key = paramiko.RSAKey.generate(3072)
        rotated_host_path = fixture_dir / "ssh_host_rsa_rotated"
        write_private_key(rotated_key, rotated_host_path)
        rotated_host_fingerprint = fingerprint(rotated_key)
        rotated_host_public_key = rotated_key.get_base64()

    public_key = f"{client_key.get_name()} {client_key.get_base64()}"
    cfg: dict[str, Any] = {
        "schema": "netkit-m1-ssh-fixture/v1",
        "server": {
            "bindAddress": BIND_ADDRESS,
            "emulatorHost": EMULATOR_HOST,
            "tcpBannerPort": TCP_BANNER_PORT,
            "tcpClosedPort": TCP_CLOSED_PORT,
            "tcpSilentPort": TCP_SILENT_PORT,
            "sshPort": SSH_PORT,
            "username": USERNAME,
            "hostKeyPath": str(host_path),
            "hostKeyAlgorithm": host_key.get_name(),
            "hostKeyPublicKey": host_key.get_base64(),
            "hostKeyFingerprint": fingerprint(host_key),
            "rotatedHostKeyPath": str(rotated_host_path) if rotated_host_path else None,
            "rotatedHostKeyAlgorithm": "ssh-rsa" if rotated_host_path else None,
            "rotatedHostKeyPublicKey": rotated_host_public_key,
            "rotatedHostKeyFingerprint": rotated_host_fingerprint,
            "tcpEchoPort": TCP_ECHO_PORT,
            "jumpTargetSshPort": SSH_JUMP_TARGET_PORT,
            "jumpTargetHostKeyPath": str(jump_target_path),
            "jumpTargetHostKeyAlgorithm": jump_target_key.get_name(),
            "jumpTargetHostKeyPublicKey": jump_target_key.get_base64(),
            "jumpTargetHostKeyFingerprint": fingerprint(jump_target_key),
            "forwardAllowedPorts": sorted(FORWARD_ALLOWED_PORTS),
        },
        "sftp": {
            "home": SFTP_HOME,
            "helloText": SFTP_HELLO.decode("ascii"),
            "dataSize": SFTP_DATA_SIZE,
            "dataSha256": hashlib.sha256(sftp_seed_data()).hexdigest(),
            "maxFileBytes": SFTP_MAX_FILE_BYTES,
        },
        "client": {
            "profiles": [
                {"id": "fixture-password", "name": "NetKit fixture password", "host": EMULATOR_HOST,
                 "port": SSH_PORT, "username": USERNAME, "authentication": "PASSWORD", "password": credential_value,
                 "secretRef": None, "keyRef": None, "startupCommand": "", "keepaliveSeconds": 10},
                {"id": "fixture-interactive", "name": "NetKit fixture keyboard interactive", "host": EMULATOR_HOST,
                 "port": SSH_PORT, "username": USERNAME, "authentication": "INTERACTIVE", "password": credential_value,
                 "secretRef": None, "keyRef": None, "startupCommand": "", "keepaliveSeconds": 10},
                {"id": "fixture-key", "name": "NetKit fixture public key", "host": EMULATOR_HOST,
                 "port": SSH_PORT, "username": USERNAME, "authentication": "KEY", "password": None,
                 "secretRef": None, "keyRef": None, "privateKeyPath": str(client_key_path),
                 "publicKey": public_key, "startupCommand": "", "keepaliveSeconds": 10},
            ],
            "password": credential_value,
            "clientPrivateKeyPath": str(client_key_path),
            "clientPublicKey": public_key,
        },
        "host": EMULATOR_HOST,
        "sshPort": SSH_PORT,
        "username": USERNAME,
        "password": credential_value,
        "clientPrivateKeyPath": str(client_key_path),
        "hostKeyAlgorithm": host_key.get_name(),
        "hostKeyPublicKey": host_key.get_base64(),
        "hostKeyFingerprint": fingerprint(host_key),
        "expected": {
            "tcpBanner": TCP_BANNER.decode("ascii").strip(),
            "sshReadyMarker": "NETKIT_FIXTURE_READY",
            "command": "netkit-check",
            "commandMarker": "NETKIT_TEST_OK",
            "interruptMarker": "NETKIT_INTERRUPT_OK",
            "resizeMarker": "NETKIT_RESIZE_OK",
            "xtermCommands": sorted(XTERM_RESPONSES),
            "execRequests": "rejected; no commands are executed",
        },
    }
    destination = config_path(fixture_dir)
    flags = os.O_WRONLY | os.O_CREAT | os.O_EXCL
    descriptor = os.open(destination, flags, 0o600)
    with os.fdopen(descriptor, "w", encoding="utf-8") as stream:
        json.dump(cfg, stream, indent=2)
        stream.write("\n")
    destination.chmod(0o600)
    return {
        "fixtureDir": str(fixture_dir),
        "configPath": str(destination),
        "hostKeyPath": str(host_path),
        "clientKeyPath": str(client_key_path),
        "rotatedHostKeyPath": str(rotated_host_path) if rotated_host_path else None,
        "bindAddress": BIND_ADDRESS,
        "emulatorHost": EMULATOR_HOST,
        "tcpBannerPort": TCP_BANNER_PORT,
        "tcpClosedPort": TCP_CLOSED_PORT,
        "tcpSilentPort": TCP_SILENT_PORT,
        "sshPort": SSH_PORT,
        "tcpEchoPort": TCP_ECHO_PORT,
        "jumpTargetSshPort": SSH_JUMP_TARGET_PORT,
        "hostKeyFingerprint": cfg["server"]["hostKeyFingerprint"],
        "rotatedHostKeyFingerprint": rotated_host_fingerprint,
        "username": USERNAME,
        "authModes": ["PASSWORD", "KEY", "INTERACTIVE"],
        "maxServiceDurationSeconds": MAX_DURATION_SECONDS,
    }


class BannerHandler(socketserver.BaseRequestHandler):
    def handle(self) -> None:
        self.request.settimeout(2.0)
        try:
            self.request.sendall(TCP_BANNER)
            print("TCP_BANNER_SENT", flush=True)
            try:
                self.request.recv(256)
            except (TimeoutError, OSError):
                pass
        except OSError:
            pass


class BannerServer(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True
    request_queue_size = 8
    max_active_sessions = MAX_ACTIVE_SESSIONS

    def __init__(self, address: tuple[str, int], handler: type[socketserver.BaseRequestHandler],
                 bind_and_activate: bool = True) -> None:
        super().__init__(address, handler, bind_and_activate=bind_and_activate)
        self._session_slots = threading.BoundedSemaphore(self.max_active_sessions)

    def process_request(self, request: Any, client_address: Any) -> None:
        if not self._session_slots.acquire(blocking=False):
            self.shutdown_request(request)
            return
        worker = threading.Thread(target=self.process_request_thread,
                                  args=(request, client_address), daemon=self.daemon_threads)
        try:
            worker.start()
        except BaseException:
            self.shutdown_request(request)
            self._session_slots.release()
            raise

    def process_request_thread(self, request: Any, client_address: Any) -> None:
        try:
            try:
                self.finish_request(request, client_address)
            except Exception:
                self.handle_error(request, client_address)
            finally:
                self.shutdown_request(request)
        finally:
            self._session_slots.release()

    def handle_error(self, request: Any, client_address: Any) -> None:
        # The default server handler prints a traceback which could expose Paramiko input data.
        del request, client_address


class EchoHandler(socketserver.BaseRequestHandler):
    """Bounded echo: at most ECHO_MAX_BYTES, 5 s idle timeout; never interprets the data."""

    def handle(self) -> None:
        self.request.settimeout(5.0)
        total = 0
        try:
            while total < ECHO_MAX_BYTES:
                data = self.request.recv(min(4096, ECHO_MAX_BYTES - total))
                if not data:
                    break
                total += len(data)
                self.request.sendall(data)
        except OSError:
            pass
        print(f"TCP_ECHO_BYTES:{total}", flush=True)


def forward_allowed(destination: tuple[str, int]) -> bool:
    """direct-tcpip policy: only the fixture's own loopback echo and jump-target ports."""
    host, port = destination
    return host in FORWARD_ALLOWED_HOSTS and port in FORWARD_ALLOWED_PORTS


def bridge_forward(channel: paramiko.Channel, port: int, stop_event: threading.Event) -> None:
    """Copies a direct-tcpip channel to 127.0.0.1:port; bounded in time and bytes."""
    try:
        upstream = socket.create_connection((BIND_ADDRESS, port), timeout=5)
    except OSError:
        channel.close()
        return
    total = 0
    try:
        upstream.settimeout(5.0)
        deadline = time.monotonic() + FORWARD_MAX_SECONDS
        client_open = upstream_open = True
        # EOF of one direction only half-closes the other, so a reply after the client's EOF still arrives.
        while (client_open or upstream_open) and not stop_event.is_set() and time.monotonic() < deadline \
                and total < FORWARD_MAX_BYTES:
            sources = ([channel] if client_open else []) + ([upstream] if upstream_open else [])
            readable, _, _ = select.select(sources, [], [], 0.2)
            if channel in readable:
                data = channel.recv(16384)
                if not data:
                    client_open = False
                    upstream.shutdown(socket.SHUT_WR)
                else:
                    total += len(data)
                    upstream.sendall(data)
            if upstream in readable:
                data = upstream.recv(16384)
                if not data:
                    upstream_open = False
                    channel.shutdown_write()
                else:
                    total += len(data)
                    channel.sendall(data)
    except (OSError, paramiko.SSHException):
        pass
    finally:
        upstream.close()
        channel.close()
        print(f"SSH_FORWARD_CLOSED:{port}", flush=True)


class SilentHandler(socketserver.BaseRequestHandler):
    def handle(self) -> None:
        print("SILENT_ACCEPTED", flush=True)
        self.request.settimeout(0.2)
        deadline = time.monotonic() + 5.0
        stop_event: threading.Event = self.server.stop_event  # type: ignore[attr-defined]
        while not stop_event.is_set() and time.monotonic() < deadline:
            try:
                if not self.request.recv(256):
                    print("SILENT_EOF", flush=True)
                    return
            except socket.timeout:
                continue
            except OSError:
                return


class SilentServer(BannerServer):
    allow_reuse_address = True
    daemon_threads = True
    request_queue_size = 8

    def __init__(self, address: tuple[str, int], stop_event: threading.Event) -> None:
        super().__init__(address, SilentHandler)
        self.stop_event = stop_event


class FixtureAuth(paramiko.ServerInterface):
    def __init__(self, config: dict[str, Any], stop_event: threading.Event) -> None:
        self.username = config["server"]["username"]
        self.password = config["client"]["password"]
        self.authorized_key = paramiko.Ed25519Key.from_private_key_file(config["client"]["clientPrivateKeyPath"]).asbytes()
        self.stop_event = stop_event
        self.resize_events: queue.Queue[tuple[int, int]] = queue.Queue(maxsize=8)
        self.forward_destinations: dict[int, tuple[str, int]] = {}
        self.forward_lock = threading.Lock()
        self.sftp_channels: set[int] = set()
        self.sftp_open: dict[int, paramiko.Channel] = {}
        self.sftp_started = threading.Condition(self.forward_lock)

    def get_allowed_auths(self, username: str) -> str:
        return "publickey,password,keyboard-interactive" if username == self.username else ""

    def check_auth_password(self, username: str, password: str) -> int:
        if username == self.username and hmac.compare_digest(password, self.password):
            print("AUTH_OK:PASSWORD", flush=True)
            return AUTH_SUCCESSFUL
        print("AUTH_FAILED", flush=True)
        return AUTH_FAILED

    def check_auth_publickey(self, username: str, key: paramiko.PKey) -> int:
        if username == self.username and hmac.compare_digest(key.asbytes(), self.authorized_key):
            print("AUTH_OK:KEY", flush=True)
            return AUTH_SUCCESSFUL
        print("AUTH_FAILED", flush=True)
        return AUTH_FAILED

    def check_auth_interactive(self, username: str, submethods: str) -> InteractiveQuery | int:
        if username != self.username:
            print("AUTH_FAILED", flush=True)
            return AUTH_FAILED
        return InteractiveQuery("NetKit local fixture", "", ("Password: ", False))

    def check_auth_interactive_response(self, responses: list[str]) -> int:
        if len(responses) == 1 and hmac.compare_digest(responses[0], self.password):
            print("AUTH_OK:INTERACTIVE", flush=True)
            return AUTH_SUCCESSFUL
        print("AUTH_FAILED", flush=True)
        return AUTH_FAILED

    def check_channel_request(self, kind: str, chanid: int) -> int:
        if kind == "session":
            print("SSH_SESSION_CHANNEL", flush=True)
            return OPEN_SUCCEEDED
        return OPEN_FAILED_ADMINISTRATIVELY_PROHIBITED

    def check_channel_direct_tcpip_request(self, chanid: int, origin: tuple[str, int],
                                           destination: tuple[str, int]) -> int:
        del origin
        with self.forward_lock:
            if not forward_allowed(destination) or len(self.forward_destinations) >= MAX_FORWARDS_PER_TRANSPORT:
                print("SSH_DIRECT_TCPIP_DENIED", flush=True)
                return OPEN_FAILED_ADMINISTRATIVELY_PROHIBITED
            self.forward_destinations[chanid] = (destination[0], int(destination[1]))
        print(f"SSH_DIRECT_TCPIP:{int(destination[1])}", flush=True)
        return OPEN_SUCCEEDED

    def take_forward(self, chanid: int) -> tuple[str, int] | None:
        with self.forward_lock:
            return self.forward_destinations.pop(chanid, None)

    def check_channel_subsystem_request(self, channel: paramiko.Channel, name: str) -> bool:
        """Only `sftp`, at most SFTP_MAX_CHANNELS_PER_TRANSPORT per connection, on a sandboxed tree."""
        with self.forward_lock:
            for chanid in [chanid for chanid, open_channel in self.sftp_open.items() if open_channel.closed]:
                del self.sftp_open[chanid]
            if name != "sftp" or len(self.sftp_open) >= SFTP_MAX_CHANNELS_PER_TRANSPORT:
                print("SFTP_SUBSYSTEM_DENIED", flush=True)
                return False
            self.sftp_channels.add(channel.get_id())
            self.sftp_open[channel.get_id()] = channel
            self.sftp_started.notify_all()
        return bool(super().check_channel_subsystem_request(channel, name))

    def wait_sftp(self, chanid: int, timeout: float) -> bool:
        with self.forward_lock:
            return self.sftp_started.wait_for(lambda: chanid in self.sftp_channels, timeout)

    def check_channel_exec_request(self, channel: paramiko.Channel, command: bytes) -> bool:
        del channel, command
        return False

    def check_channel_pty_request(self, channel: paramiko.Channel, term: bytes, width: int, height: int,
                                  pixelwidth: int, pixelheight: int, modes: bytes) -> bool:
        del channel, term, width, height, pixelwidth, pixelheight, modes
        return True

    def check_channel_shell_request(self, channel: paramiko.Channel) -> bool:
        del channel
        return True

    def check_channel_window_change_request(self, channel: paramiko.Channel, width: int, height: int,
                                            pixelwidth: int, pixelheight: int) -> bool:
        del channel, pixelwidth, pixelheight
        print("SSH_RESIZE", flush=True)
        try:
            self.resize_events.put_nowait((width, height))
        except queue.Full:
            try:
                self.resize_events.get_nowait()
                self.resize_events.put_nowait((width, height))
            except queue.Empty:
                pass
        return True


# --- Zadání 42: SFTP subsystem over a private, sandboxed directory -----------------------------------
# The browser is tested against this server: a fresh tree under <fixtureDir>/sftp-root is seeded at each
# `serve`. Virtual paths are absolute and clamped at the sandbox root; every OS path is checked with
# os.path.realpath so a symlink can never lead outside the sandbox (it fails with PERMISSION_DENIED).
# It advertises posix-rename@openssh.com and hardlink@openssh.com like OpenSSH, so the app's no-overwrite
# publish (hardlink, never posix-rename) is exercised; plain RENAME refuses an existing target (SFTP v3).


def sftp_seed_data() -> bytes:
    """Deterministic 300000-byte binary file (SHA-256 recorded in the config)."""
    blocks = bytearray()
    counter = 0
    while len(blocks) < SFTP_DATA_SIZE:
        blocks += hashlib.sha256(b"netkit-sftp-%d" % counter).digest()
        counter += 1
    return bytes(blocks[:SFTP_DATA_SIZE])


def seed_sftp_root(fixture_dir: Path) -> Path:
    root = fixture_dir / SFTP_ROOT_NAME
    if root.is_symlink():
        raise ValueError("SFTP root must not be a symlink")
    if root.exists():
        shutil.rmtree(root)
    root.mkdir(mode=0o700)
    home = root / SFTP_HOME.lstrip("/")
    home.mkdir(mode=0o700, parents=True)
    (home / "hello.txt").write_bytes(SFTP_HELLO)
    (home / "data.bin").write_bytes(sftp_seed_data())
    (home / "docs").mkdir(mode=0o700)
    (home / "docs" / "readme.md").write_bytes(b"docs\n")
    (home / "empty").mkdir(mode=0o700)
    (home / "star*.txt").write_bytes(b"star\n")
    (home / "starfish.txt").write_bytes(b"fish\n")
    (home / SFTP_HANG_NAME).write_bytes(b"h" * 65536)
    (home / "bad\nname").write_bytes(b"hidden\n")
    os.symlink("docs", home / "link-docs")
    os.symlink("hello.txt", home / "link-hello")
    os.symlink("../../..", home / "escape")  # Leads out of the sandbox on the host: must be refused.
    return root


class SftpSandbox(SFTPServerInterface):
    """Per-channel SFTP interface; never follows a path outside [root]."""

    def __init__(self, server: Any, root: str, *args: Any, **kwargs: Any) -> None:
        super().__init__(server, *args, **kwargs)
        self.root = os.path.realpath(root)

    def session_started(self) -> None:
        print("SFTP_SESSION_STARTED", flush=True)

    @staticmethod
    def virtual(path: str) -> str:
        if "\x00" in path:
            raise PermissionError(errno.EACCES, "NUL")
        joined = path if path.startswith("/") else posixpath.join(SFTP_HOME, path)
        normal = posixpath.normpath("/" + joined.lstrip("/"))  # `..` above / stays at /
        return "/" if normal in ("/", "//") else normal

    def inside(self, real: str) -> bool:
        return real == self.root or real.startswith(self.root + os.sep)

    def real(self, path: str, follow: bool = True) -> str:
        """OS path of a virtual path; with follow=False the last element itself is not resolved."""
        virtual = self.virtual(path)
        if virtual == "/":
            return self.root
        parent, name = posixpath.split(virtual)
        parent_real = os.path.realpath(self.root + parent)
        if not self.inside(parent_real):
            print("SFTP_ESCAPE_DENIED", flush=True)
            raise PermissionError(errno.EACCES, "outside")
        candidate = os.path.join(parent_real, name)
        if follow:
            resolved = os.path.realpath(candidate)
            if not self.inside(resolved):
                print("SFTP_ESCAPE_DENIED", flush=True)
                raise PermissionError(errno.EACCES, "outside")
            return resolved
        return candidate

    def to_virtual(self, real: str) -> str:
        relative = os.path.relpath(real, self.root)
        return "/" if relative == "." else "/" + relative.replace(os.sep, "/")

    @staticmethod
    def failed(error: OSError) -> int:
        return SFTPServer.convert_errno(error.errno or errno.EIO)

    def canonicalize(self, path: str) -> Any:
        try:
            real = self.real(path)
            os.lstat(real)
            return self.to_virtual(real)
        except OSError as error:
            return self.failed(error)

    def list_folder(self, path: str) -> Any:
        try:
            directory = self.real(path)
            entries = []
            for name in sorted(os.listdir(directory))[:SFTP_MAX_LIST]:
                attributes = SFTPAttributes.from_stat(os.lstat(os.path.join(directory, name)))
                attributes.filename = name
                entries.append(attributes)
            print("SFTP_LIST", flush=True)
            return entries
        except OSError as error:
            return self.failed(error)

    def stat(self, path: str) -> Any:
        try:
            return SFTPAttributes.from_stat(os.stat(self.real(path)))
        except OSError as error:
            return self.failed(error)

    def lstat(self, path: str) -> Any:
        try:
            return SFTPAttributes.from_stat(os.lstat(self.real(path, follow=False)))
        except OSError as error:
            return self.failed(error)

    def open(self, path: str, flags: int, attr: Any) -> Any:
        try:
            writing = flags & (os.O_WRONLY | os.O_RDWR)
            real = self.real(path, follow=not writing)
            descriptor = os.open(real, flags | os.O_NOFOLLOW, 0o600)
        except OSError as error:
            return self.failed(error)
        return SftpSandboxHandle(descriptor, flags, bool(writing), hang=posixpath.basename(self.virtual(path)) == SFTP_HANG_NAME)

    def remove(self, path: str) -> int:
        try:
            os.remove(self.real(path, follow=False))
            print("SFTP_REMOVE", flush=True)
            return SFTP_OK
        except OSError as error:
            return self.failed(error)

    def rename(self, oldpath: str, newpath: str) -> int:
        """SFTP v3 RENAME: never replaces an existing target."""
        try:
            source, target = self.real(oldpath, follow=False), self.real(newpath, follow=False)
            if os.path.lexists(target):
                print("SFTP_RENAME_EXISTS", flush=True)
                return SFTP_FAILURE
            os.rename(source, target)
            print("SFTP_RENAME", flush=True)
            return SFTP_OK
        except OSError as error:
            return self.failed(error)

    def posix_rename(self, oldpath: str, newpath: str) -> int:
        """OpenSSH extension: replaces the target (POSIX rename). The app must never rely on it."""
        try:
            os.rename(self.real(oldpath, follow=False), self.real(newpath, follow=False))
            print("SFTP_POSIX_RENAME", flush=True)
            return SFTP_OK
        except OSError as error:
            return self.failed(error)

    def hardlink(self, oldpath: str, newpath: str) -> int:
        """OpenSSH hardlink@openssh.com: link(2) fails when the target exists."""
        try:
            os.link(self.real(oldpath, follow=False), self.real(newpath, follow=False), follow_symlinks=False)
            print("SFTP_HARDLINK", flush=True)
            return SFTP_OK
        except FileExistsError:
            print("SFTP_HARDLINK_EXISTS", flush=True)
            return SFTP_FAILURE
        except OSError as error:
            return self.failed(error)

    def mkdir(self, path: str, attr: Any) -> int:
        try:
            os.mkdir(self.real(path, follow=False), 0o700)
            print("SFTP_MKDIR", flush=True)
            return SFTP_OK
        except OSError as error:
            return self.failed(error)

    def rmdir(self, path: str) -> int:
        try:
            os.rmdir(self.real(path, follow=False))
            print("SFTP_RMDIR", flush=True)
            return SFTP_OK
        except OSError as error:
            return self.failed(error)

    def chattr(self, path: str, attr: Any) -> int:
        return SFTP_OP_UNSUPPORTED

    def symlink(self, target_path: str, path: str) -> int:
        return SFTP_OP_UNSUPPORTED

    def readlink(self, path: str) -> Any:
        return SFTP_OP_UNSUPPORTED


class SftpSandboxHandle(SFTPHandle):
    def __init__(self, descriptor: int, flags: int, writing: bool, hang: bool = False) -> None:
        super().__init__(flags)
        self.descriptor = descriptor
        self.writing = writing
        self.written = 0
        self.hang = hang

    def read(self, offset: int, length: int) -> Any:
        if self.hang:
            print("SFTP_HANG_READ", flush=True)
            threading.Event().wait(SFTP_HANG_SECONDS)  # the whole subsystem stalls, as with a stuck server
            self.hang = False
        try:
            return os.pread(self.descriptor, min(length, 65536), offset)
        except OSError as error:
            return SFTPServer.convert_errno(error.errno or errno.EIO)

    def write(self, offset: int, data: Any) -> int:
        if offset + len(data) > SFTP_MAX_FILE_BYTES:
            return SFTP_FAILURE
        try:
            os.pwrite(self.descriptor, data, offset)
        except OSError as error:
            return SFTPServer.convert_errno(error.errno or errno.EIO)
        self.written += len(data)
        return SFTP_OK

    def stat(self) -> Any:
        try:
            return SFTPAttributes.from_stat(os.fstat(self.descriptor))
        except OSError as error:
            return SFTPServer.convert_errno(error.errno or errno.EIO)

    def close(self) -> None:
        if self.writing:
            print(f"SFTP_UPLOAD_BYTES:{self.written}", flush=True)
        else:
            print("SFTP_DOWNLOAD", flush=True)
        try:
            os.close(self.descriptor)
        except OSError:
            pass


class SftpSandboxServer(SFTPServer):
    """Adds what paramiko's server lacks: OpenSSH-style extensions and REALPATH errors."""

    def _send_server_version(self) -> int:
        base: Any = self  # BaseSFTP internals are not in paramiko's type stubs
        packet_type, data = base._read_packet()
        if packet_type != CMD_INIT:
            raise SFTPError("Incompatible sftp protocol")
        version = struct.unpack(">I", data[:4])[0]
        message = Message()
        message.add_int(3)
        message.add("posix-rename@openssh.com", "1", "hardlink@openssh.com", "1")
        base._send_packet(CMD_VERSION, message)
        return version

    def _process(self, t: int, request_number: int, msg: Any) -> None:
        base: Any = self
        sandbox: Any = self.server
        if t == CMD_REALPATH:
            path = msg.get_text()
            resolved = sandbox.canonicalize(path)
            if isinstance(resolved, int):
                base._send_status(request_number, resolved)
            else:
                base._response(request_number, CMD_NAME, 1, resolved, "", SFTPAttributes())
            return
        if t == CMD_EXTENDED:
            tag = msg.get_text()
            if tag == "hardlink@openssh.com":
                oldpath, newpath = msg.get_text(), msg.get_text()
                base._send_status(request_number, sandbox.hardlink(oldpath, newpath))
                return
            if tag == "posix-rename@openssh.com":
                oldpath, newpath = msg.get_text(), msg.get_text()
                base._send_status(request_number, sandbox.posix_rename(oldpath, newpath))
                return
            base._send_status(request_number, SFTP_OP_UNSUPPORTED)
            return
        super()._process(t, request_number, msg)  # pyright: ignore[reportAttributeAccessIssue]


class SshHandler(socketserver.BaseRequestHandler):
    def handle(self) -> None:
        stop_event: threading.Event = self.server.stop_event  # type: ignore[attr-defined]
        host_key: paramiko.PKey = self.server.host_key  # type: ignore[attr-defined]
        config: dict[str, Any] = self.server.config  # type: ignore[attr-defined]
        transport = paramiko.Transport(self.request)
        transport.add_server_key(host_key)
        sftp_root = getattr(self.server, "sftp_root", None)
        if sftp_root is not None:
            transport.set_subsystem_handler("sftp", SftpSandboxServer, SftpSandbox, str(sftp_root))
        if getattr(self.server, "legacy_algorithms", False):
            transport.get_security_options().ciphers = ("aes128-cbc",)
        auth = FixtureAuth(config, stop_event)
        try:
            transport.start_server(server=auth)
            deadline = time.monotonic() + SSH_CHANNEL_ACCEPT_SECONDS
            channel = None
            forwarded = False
            # A jump host or forward-only client may never open a shell: keep bridging while it is connected.
            while not stop_event.is_set() and transport.is_active() and (forwarded or time.monotonic() < deadline):
                accepted = transport.accept(timeout=0.2)
                if accepted is None:
                    continue
                destination = auth.take_forward(accepted.get_id())
                if destination is not None:
                    forwarded = True
                    threading.Thread(target=bridge_forward, args=(accepted, destination[1], stop_event), daemon=True).start()
                    continue
                channel = accepted
                break
            if channel is None:
                return
            threading.Thread(target=self.accept_forwards, args=(transport, auth, stop_event), daemon=True).start()
            channel.settimeout(0.2)
            channel.sendall(READY_LINE)
            line_buffer = bytearray()
            skip_line_feed = False
            while not stop_event.is_set() and transport.is_active() and not channel.closed:
                try:
                    data = channel.recv(1024)
                except socket.timeout:
                    data = None
                except OSError:
                    break
                if data == b"":
                    break  # EOF is final even if the peer has not closed its read side.
                if data is not None:
                    print(f"SSH_INPUT_BYTES:{len(data)}", flush=True)
                    for byte in data:
                        if byte == 3:  # Terminal Ctrl+C; do not execute or spawn a process.
                            line_buffer.clear()
                            channel.sendall(INTERRUPT_LINE)
                            skip_line_feed = False
                        elif byte in (10, 13):
                            if byte == 10 and skip_line_feed:
                                skip_line_feed = False
                                continue
                            command = bytes(line_buffer).decode("utf-8", errors="ignore").strip()
                            line_buffer.clear()
                            skip_line_feed = byte == 13
                            channel.sendall(shell_response(command))
                            if command == "netkit-check":
                                print("SSH_COMMAND_OK", flush=True)
                            elif command in XTERM_RESPONSES:
                                print(f"SSH_XTERM_SENT:{command}", flush=True)
                        elif byte >= 32 and byte != 127:
                            if len(line_buffer) < 256:
                                line_buffer.append(byte)
                            channel.send(bytes((byte,)))
                try:
                    width, height = auth.resize_events.get_nowait()
                    # Redraw the edit buffer after the asynchronous acknowledgement.
                    # Keep the command intact and visible before the user presses Enter.
                    channel.sendall(RESIZE_PREFIX + f"{width}x{height}\r\nfixture> ".encode("ascii")
                                    + bytes(line_buffer))
                except queue.Empty:
                    pass
        except (OSError, paramiko.SSHException, EOFError):
            pass
        finally:
            transport.close()
            print("SSH_SESSION_CLOSED", flush=True)

    @staticmethod
    def accept_forwards(transport: paramiko.Transport, auth: "FixtureAuth", stop_event: threading.Event) -> None:
        """While the shell runs, -L/-D channels may arrive at any time; extra session channels are closed."""
        while not stop_event.is_set() and transport.is_active():
            try:
                accepted = transport.accept(timeout=0.2)
            except (OSError, paramiko.SSHException, EOFError):
                return
            if accepted is None:
                continue
            destination = auth.take_forward(accepted.get_id())
            if destination is None:
                # A session channel may still ask for the sftp subsystem (zadání 42); anything else is closed.
                threading.Thread(target=SshHandler.close_unless_sftp, args=(accepted, auth), daemon=True).start()
                continue
            threading.Thread(target=bridge_forward, args=(accepted, destination[1], stop_event), daemon=True).start()

    @staticmethod
    def close_unless_sftp(channel: paramiko.Channel, auth: "FixtureAuth") -> None:
        if not auth.wait_sftp(channel.get_id(), SFTP_SUBSYSTEM_WAIT_SECONDS):
            channel.close()


class SshServer(BannerServer):
    allow_reuse_address = True
    daemon_threads = True
    request_queue_size = 8

    def __init__(self, address: tuple[str, int], config: dict[str, Any], host_key_path: str,
                 stop_event: threading.Event) -> None:
        super().__init__(address, SshHandler)
        self.legacy_algorithms = False
        self.sftp_root: Path | None = None
        self.config = config
        self.host_key = paramiko.RSAKey.from_private_key_file(host_key_path)
        self.stop_event = stop_event


def serve_fixture(fixture_dir_arg: str, host_key_choice: str, duration: int) -> None:
    if not 1 <= duration <= MAX_DURATION_SECONDS:
        raise ValueError(f"Duration must be 1..{MAX_DURATION_SECONDS} seconds")
    fixture_dir = Path(fixture_dir_arg).resolve(strict=True)
    if fixture_dir.parent != Path("/tmp").resolve() or not fixture_dir.name.startswith("netkit-fixture-"):
        raise ValueError("Refusing to read fixture files outside a private NetKit /tmp fixture directory")
    if stat.S_IMODE(fixture_dir.stat().st_mode) != 0o700:
        raise ValueError("Fixture directory must have mode 0700")
    config_file = config_path(fixture_dir)
    if stat.S_IMODE(config_file.stat().st_mode) != 0o600:
        raise ValueError("Fixture config must have mode 0600")
    config = json.loads(config_file.read_text(encoding="utf-8"))
    if config.get("schema") != "netkit-m1-ssh-fixture/v1":
        raise ValueError("Unsupported fixture config")
    if config["server"]["bindAddress"] != BIND_ADDRESS:
        raise ValueError("Fixture bind address must remain loopback-only")
    if host_key_choice == "rotated":
        host_key_path = config["server"].get("rotatedHostKeyPath")
        if not host_key_path:
            raise ValueError("Rotated host key was not generated; create with --generate-rotated-host-key")
    else:
        host_key_path = config["server"]["hostKeyPath"]
    private_files = [Path(host_key_path), Path(config["client"]["clientPrivateKeyPath"])]
    private_files.extend(Path(value) for value in (config["server"].get("rotatedHostKeyPath"),
                                                   config["server"].get("jumpTargetHostKeyPath")) if value)
    for private_file in private_files:
        if private_file.is_symlink() or private_file.resolve(strict=True).parent != fixture_dir:
            raise ValueError("Private fixture key must be a direct file in the fixture directory")
        if stat.S_IMODE(private_file.stat().st_mode) != 0o600:
            raise ValueError("Private fixture keys must have mode 0600")

    stop_event = threading.Event()
    banner_server = BannerServer((BIND_ADDRESS, TCP_BANNER_PORT), BannerHandler)
    closed_port_reservation = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    closed_port_reservation.bind((BIND_ADDRESS, TCP_CLOSED_PORT))  # Bound but deliberately not listening.
    silent_server = SilentServer((BIND_ADDRESS, TCP_SILENT_PORT), stop_event)
    ssh_server = SshServer((BIND_ADDRESS, SSH_PORT), config, host_key_path, stop_event)
    ssh_server.legacy_algorithms = host_key_choice == "legacy"
    ssh_server.sftp_root = seed_sftp_root(fixture_dir)  # fresh tree for every serve
    servers: list[socketserver.ThreadingTCPServer] = [banner_server, silent_server, ssh_server]
    jump_target_key_path = config["server"].get("jumpTargetHostKeyPath")
    if jump_target_key_path:
        servers.append(BannerServer((BIND_ADDRESS, TCP_ECHO_PORT), EchoHandler))
        servers.append(SshServer((BIND_ADDRESS, SSH_JUMP_TARGET_PORT), config, jump_target_key_path, stop_event))
    workers = [threading.Thread(target=server.serve_forever, kwargs={"poll_interval": 0.2}, daemon=True)
               for server in servers]
    for worker in workers:
        worker.start()

    print(json.dumps({"event": "started", "bindAddress": BIND_ADDRESS,
                      "tcpBannerPort": TCP_BANNER_PORT, "sshPort": SSH_PORT,
                      "tcpEchoPort": TCP_ECHO_PORT if jump_target_key_path else None,
                      "jumpTargetSshPort": SSH_JUMP_TARGET_PORT if jump_target_key_path else None,
                          "tcpClosedPort": TCP_CLOSED_PORT, "tcpSilentPort": TCP_SILENT_PORT,
                      "hostKeyChoice": host_key_choice, "maxDurationSeconds": duration}), flush=True)
    stopped = threading.Event()

    def request_stop(_signum: int, _frame: Any) -> None:
        stopped.set()

    previous_sigint = signal.signal(signal.SIGINT, request_stop)
    previous_sigterm = signal.signal(signal.SIGTERM, request_stop)
    try:
        stopped.wait(duration)
    finally:
        stop_event.set()
        for server in servers:
            server.shutdown()
        for server in servers:
            server.server_close()
        closed_port_reservation.close()
        for worker in workers:
            worker.join(timeout=3.0)
        signal.signal(signal.SIGINT, previous_sigint)
        signal.signal(signal.SIGTERM, previous_sigterm)
        print(json.dumps({"event": "stopped", "cleanup": "listeners closed; session workers daemonized"}), flush=True)


def parse_args(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    subparsers = parser.add_subparsers(dest="command", required=True)
    create = subparsers.add_parser("create", help="Create private SSH keys and client config under /tmp")
    create.add_argument("--output-dir", help="New direct child of /tmp; default creates a private temporary directory")
    create.add_argument("--generate-rotated-host-key", action="store_true",
                        help="Also create a separate alternate RSA host key; it never replaces the primary key")
    serve = subparsers.add_parser("serve", help="Start bounded TCP banner and SSH fixture listeners")
    serve.add_argument("--fixture-dir", required=True)
    serve.add_argument("--host-key", choices=("primary", "rotated", "legacy"), default="primary")
    serve.add_argument("--duration", type=int, default=MAX_DURATION_SECONDS)
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(sys.argv[1:] if argv is None else argv)
    try:
        if args.command == "create":
            print(json.dumps(create_fixture(args.output_dir, args.generate_rotated_host_key), indent=2), flush=True)
        elif args.command == "serve":
            serve_fixture(args.fixture_dir, args.host_key, args.duration)
        return 0
    except (OSError, ValueError, KeyError, json.JSONDecodeError) as error:
        print(json.dumps({"error": str(error)}), file=sys.stderr, flush=True)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
