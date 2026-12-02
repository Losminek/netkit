import json
import shutil
import stat
import threading
import time
import unittest
from pathlib import Path
from typing import Any

try:
    import m1_fixture as fixture
except ModuleNotFoundError:
    from testsrv import m1_fixture as fixture


class FixturePolicyTests(unittest.TestCase):
    def test_fixed_ports_and_loopback_policy(self) -> None:
        self.assertEqual(fixture.BIND_ADDRESS, "127.0.0.1")
        self.assertEqual((fixture.TCP_BANNER_PORT, fixture.TCP_CLOSED_PORT, fixture.TCP_SILENT_PORT),
                         (18081, 18082, 18083))
        self.assertEqual(fixture.SSH_PORT, 22222)
        self.assertEqual(fixture.EMULATOR_HOST, "10.0.2.2")
        self.assertEqual(fixture.MAX_DURATION_SECONDS, 600)
        self.assertEqual(fixture.MAX_ACTIVE_SESSIONS, 8)
        self.assertEqual(fixture.SSH_CHANNEL_ACCEPT_SECONDS, 120.0)

    def test_forward_policy_allows_only_own_loopback_ports(self) -> None:
        self.assertEqual((fixture.TCP_ECHO_PORT, fixture.SSH_JUMP_TARGET_PORT), (18084, 22223))
        self.assertTrue(fixture.forward_allowed(("127.0.0.1", 18084)))
        self.assertTrue(fixture.forward_allowed(("localhost", 22223)))
        for destination in (("127.0.0.1", 22), ("127.0.0.1", 18081), ("10.0.2.2", 18084), ("0.0.0.0", 18084),
                            ("192.0.2.1", 22223), ("::1", 18084)):
            self.assertFalse(fixture.forward_allowed(destination), destination)

    def test_shell_policy_never_executes_arbitrary_input(self) -> None:
        self.assertIn(b"NETKIT_TEST_OK", fixture.shell_response("netkit-check"))
        self.assertIn(b"Command disabled", fixture.shell_response("uname -a"))
        self.assertIn(b"Command disabled", fixture.shell_response("netkit-check; id"))
        self.assertEqual(fixture.shell_response(""), b"\r\nfixture> ")

    def test_xterm_demo_responses_are_canned_bytes(self) -> None:
        # Zadání 43: printf-equivalent output, byte-identical to xtermColorDemo() in TerminalXtermTest.kt
        # (both pin the same FNV-1a checksum); the alternate-screen demo restores the primary screen.
        def fnv1a(data: bytes) -> int:
            value = 0x811C9DC5
            for byte in data:
                value = ((value ^ byte) * 0x01000193) & 0xFFFFFFFF
            return value

        colors = fixture.shell_response("netkit-xterm-colors")
        self.assertEqual((fnv1a(colors), len(colors)), (0x9A12C5C8, 3459))
        self.assertEqual(colors.count(b"\x1b[48;5;"), 256)
        self.assertIn(b"\x1b[48;5;255m  ", colors)
        alternate = fixture.shell_response("netkit-xterm-alt")
        self.assertTrue(alternate.startswith(b"\x1b[?1049h"))
        self.assertIn(b"\x1b]2;NetKit alt\x07", alternate)
        self.assertNotIn(b"\x1b]52", alternate)
        self.assertTrue(fixture.shell_response("netkit-xterm-main").startswith(b"\x1b[?1049l"))
        self.assertIn(b"Command disabled", fixture.shell_response("netkit-xterm-colors; id"))

    def test_generated_config_and_private_material_are_only_under_private_tmp_dir(self) -> None:
        output = fixture.create_fixture(None, include_rotated_host_key=False)
        directory = Path(output["fixtureDir"])
        try:
            self.assertEqual(directory.parent, Path("/tmp"))
            self.assertEqual(stat.S_IMODE(directory.stat().st_mode), 0o700)
            config_file = Path(output["configPath"])
            self.assertEqual(stat.S_IMODE(config_file.stat().st_mode), 0o600)
            config = json.loads(config_file.read_text(encoding="utf-8"))
            self.assertEqual(config["server"]["bindAddress"], "127.0.0.1")
            self.assertEqual(config["client"]["profiles"][0]["host"], "10.0.2.2")
            self.assertEqual(config["client"]["profiles"][0]["port"], 22222)
            self.assertEqual(config["client"]["profiles"][2]["authentication"], "KEY")
            self.assertTrue(Path(config["client"]["clientPrivateKeyPath"]).is_relative_to(directory))
            self.assertTrue(Path(config["server"]["hostKeyPath"]).is_relative_to(directory))
            for key_path in (Path(output["hostKeyPath"]), Path(output["clientKeyPath"])):
                self.assertEqual(stat.S_IMODE(key_path.stat().st_mode), 0o600)
                self.assertTrue(key_path.is_relative_to(directory))
            password = config["client"]["password"]
            self.assertTrue(password)
            self.assertNotIn("password", output)
            self.assertNotIn("clientPublicKey", output)
        finally:
            shutil.rmtree(directory)

    def test_session_cap_closes_excess_connection(self) -> None:
        class Request:
            closed = False

            def close(self) -> None:
                self.closed = True

            def shutdown(self, _how: int) -> None:
                raise OSError("test request is not a network socket")

        server = object.__new__(fixture.BannerServer)
        server._session_slots = threading.BoundedSemaphore(fixture.MAX_ACTIVE_SESSIONS)
        server.daemon_threads = True
        request = Request()
        try:
            for _ in range(fixture.MAX_ACTIVE_SESSIONS):
                self.assertTrue(server._session_slots.acquire(blocking=False))
            server.process_request(request, ("127.0.0.1", 12345))
            self.assertTrue(request.closed)
            self.assertFalse(server._session_slots.acquire(blocking=False))
        finally:
            for _ in range(fixture.MAX_ACTIVE_SESSIONS):
                server._session_slots.release()

    def test_session_slot_released_after_handler_exception(self) -> None:
        finished = threading.Event()

        class Request:
            def close(self) -> None:
                pass

            def shutdown(self, _how: int) -> None:
                raise OSError("test request is not a network socket")

        class RaisingHandler(fixture.socketserver.BaseRequestHandler):
            def handle(self) -> None:
                raise RuntimeError("synthetic test exception")

        class TestServer(fixture.BannerServer):
            def handle_error(self, request: Any, client_address: Any) -> None:
                super().handle_error(request, client_address)

            def process_request_thread(self, request: Any, client_address: Any) -> None:
                try:
                    super().process_request_thread(request, client_address)
                finally:
                    finished.set()

        server = object.__new__(TestServer)
        server._session_slots = threading.BoundedSemaphore(fixture.MAX_ACTIVE_SESSIONS)
        server.daemon_threads = True
        server.process_request(Request(), ("127.0.0.1", 12345))
        self.assertTrue(finished.wait(timeout=2))
        self.assertTrue(server._session_slots.acquire(blocking=False))
        server._session_slots.release()


class SftpSandboxTests(unittest.TestCase):
    """Zadání 42: the SFTP subsystem stays inside its sandbox and keeps SFTP v3 rename semantics."""

    @classmethod
    def setUpClass(cls) -> None:
        output = fixture.create_fixture(None, include_rotated_host_key=False)
        cls.directory = Path(output["fixtureDir"])
        cls.config = json.loads(Path(output["configPath"]).read_text(encoding="utf-8"))
        cls.stop = threading.Event()
        cls.server = fixture.SshServer(("127.0.0.1", 0), cls.config, cls.config["server"]["hostKeyPath"], cls.stop)
        cls.server.sftp_root = fixture.seed_sftp_root(cls.directory)
        cls.worker = threading.Thread(target=cls.server.serve_forever, kwargs={"poll_interval": 0.1}, daemon=True)
        cls.worker.start()

    @classmethod
    def tearDownClass(cls) -> None:
        cls.stop.set()
        cls.server.shutdown()
        cls.server.server_close()
        shutil.rmtree(cls.directory)

    def open(self) -> tuple[Any, Any, Any]:
        client = fixture.paramiko.SSHClient()
        client.set_missing_host_key_policy(fixture.paramiko.AutoAddPolicy())
        client.connect("127.0.0.1", port=self.server.server_address[1], username=fixture.USERNAME,
                       password=self.config["client"]["password"], look_for_keys=False, allow_agent=False, timeout=10)
        shell = client.invoke_shell()  # The fixture's first channel is the shell, as in the app.
        return client, shell, client.open_sftp()

    def test_seed_realpath_and_sandbox(self) -> None:
        client, _shell, sftp = self.open()
        try:
            home = self.config["sftp"]["home"]
            self.assertEqual(sftp.normalize("."), home)
            self.assertEqual(sftp.normalize(home + "/.."), "/home")
            self.assertEqual(sftp.normalize("/.."), "/")
            self.assertEqual(sftp.normalize("/../../etc/.."), "/")
            self.assertEqual(sftp.normalize("link-docs"), home + "/docs")
            names = set(sftp.listdir(home))
            self.assertTrue({"hello.txt", "data.bin", "docs", "empty", "link-docs", "link-hello", "escape", "bad\nname",
                             "star*.txt", "starfish.txt"} <= names)
            with sftp.open("data.bin") as stream:
                self.assertEqual(fixture.hashlib.sha256(stream.read()).hexdigest(), self.config["sftp"]["dataSha256"])
            for operation in (lambda: sftp.normalize("escape"), lambda: sftp.stat("escape"),
                              lambda: sftp.listdir("escape"), lambda: sftp.open("escape/m1-fixture.json")):
                with self.assertRaises(PermissionError):
                    operation()
            self.assertTrue(stat.S_ISLNK(sftp.lstat("escape").st_mode))  # the link itself is visible
            with self.assertRaises(FileNotFoundError):
                sftp.normalize("missing")
        finally:
            client.close()

    def test_plain_rename_never_replaces(self) -> None:
        client, _shell, sftp = self.open()
        try:
            for name, data in (("r-a.txt", b"A"), ("r-b.txt", b"B")):
                with sftp.open(name, "wb") as stream:
                    stream.write(data)
            with self.assertRaises(OSError):
                sftp.rename("r-a.txt", "r-b.txt")  # SSH_FXP_RENAME (SFTP v3)
            with sftp.open("r-b.txt") as stream:
                self.assertEqual(stream.read(), b"B")
            sftp.rename("r-a.txt", "r-c.txt")
            self.assertEqual(sorted(n for n in sftp.listdir() if n.startswith("r-")), ["r-b.txt", "r-c.txt"])
        finally:
            client.close()

    def test_hardlink_refuses_existing_target(self) -> None:
        client, _shell, sftp = self.open()
        try:
            for name, data in (("h-a.txt", b"A"), ("h-b.txt", b"B")):
                with sftp.open(name, "wb") as stream:
                    stream.write(data)
            with self.assertRaises(OSError):
                sftp._request(fixture.CMD_EXTENDED, "hardlink@openssh.com", "h-a.txt", "h-b.txt")
            with sftp.open("h-b.txt") as stream:
                self.assertEqual(stream.read(), b"B")
            sftp._request(fixture.CMD_EXTENDED, "hardlink@openssh.com", "h-a.txt", "h-c.txt")
            with sftp.open("h-c.txt") as stream:
                self.assertEqual(stream.read(), b"A")
            sftp.posix_rename("h-a.txt", "h-b.txt")  # the overwriting extension the app avoids
            with sftp.open("h-b.txt") as stream:
                self.assertEqual(stream.read(), b"A")
        finally:
            client.close()

    def test_hanging_file_blocks_reads(self) -> None:
        client, _shell, sftp = self.open()
        previous = fixture.SFTP_HANG_SECONDS
        fixture.SFTP_HANG_SECONDS = 1.0
        try:
            started = time.monotonic()
            with sftp.open(fixture.SFTP_HANG_NAME) as stream:
                self.assertEqual(len(stream.read(10)), 10)
            self.assertGreaterEqual(time.monotonic() - started, 0.9)
        finally:
            fixture.SFTP_HANG_SECONDS = previous
            client.close()

    def test_closed_sftp_channels_free_their_slot(self) -> None:
        client, _shell, sftp = self.open()
        try:
            sftp.close()
            for _ in range(fixture.SFTP_MAX_CHANNELS_PER_TRANSPORT + 2):
                extra = client.open_sftp()
                self.assertEqual(extra.normalize("."), self.config["sftp"]["home"])
                extra.close()
                time.sleep(0.1)
        finally:
            client.close()

    def test_write_limit_and_extra_channels(self) -> None:
        client, _shell, sftp = self.open()
        try:
            with self.assertRaises(OSError):
                with sftp.open("big.bin", "wb") as stream:
                    stream.write(b"x" * 1024)
                    stream.seek(fixture.SFTP_MAX_FILE_BYTES)
                    stream.write(b"y")
            extra = [client.open_sftp() for _ in range(fixture.SFTP_MAX_CHANNELS_PER_TRANSPORT - 1)]
            with self.assertRaises(Exception):
                client.open_sftp()
            for channel in extra:
                channel.close()
        finally:
            client.close()


if __name__ == "__main__":
    unittest.main()
