"""Loopback HTTP/TLS fixture. Prints HTTP and HTTPS ports; Enter or stdin EOF stops it."""
import argparse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import ssl
import subprocess
import sys
import tempfile
import threading
import time


class DiagnosticHandler(BaseHTTPRequestHandler):
    def do_HEAD(self) -> None:
        if self.path == "/local-location":
            self.send_response(302)
            assert isinstance(self.server, ThreadingHTTPServer)
            self.send_header("Location", f"http://127.0.0.1:{self.server.server_port}/fallback")
        elif self.path == "/user-agent":
            self.send_response_only(200)
            self.send_header("Server", self.headers.get("User-Agent", ""))
        elif self.path in ("/redirect", "/loop"):
            self.send_response(302)
            self.send_header("Location", "/fallback" if self.path == "/redirect" else "/loop")
        elif self.path == "/fallback":
            self.send_response(405)
        else:
            self.send_response(200)
        self.end_headers()

    def do_GET(self) -> None:
        time.sleep(0.03)
        self.send_response(200)
        self.send_header("Strict-Transport-Security", "max-age=300")
        self.send_header("Content-Length", "65537")
        self.end_headers()
        try:
            self.wfile.write(bytes(65537))
        except (BrokenPipeError, ConnectionResetError):
            pass  # The diagnostic closes the connection after reading metadata.

    def log_message(self, format: str, *args: object) -> None:
        pass


def serve(http_port: int) -> None:
    with tempfile.TemporaryDirectory() as directory:
        cert = Path(directory) / "cert.pem"
        key = Path(directory) / "key.pem"
        subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1",
                        "-subj", "/CN=example.test", "-addext", "subjectAltName=DNS:example.test",
                        "-keyout", str(key), "-out", str(cert)], check=True,
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        tls.load_cert_chain(cert, key)
        with (ThreadingHTTPServer(("127.0.0.1", http_port), DiagnosticHandler) as plain,
              ThreadingHTTPServer(("127.0.0.1", 0), DiagnosticHandler) as secure):
            secure.socket = tls.wrap_socket(secure.socket, server_side=True)
            for server in (plain, secure):
                threading.Thread(target=server.serve_forever, daemon=True).start()
            print(plain.server_port, secure.server_port, cert, flush=True)
            sys.stdin.readline()
            plain.shutdown()
            secure.shutdown()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--http-port", type=int, default=0)
    serve(parser.parse_args().http_port)
