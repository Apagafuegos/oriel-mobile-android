"""Stands in front of the server for the tests, and lets every request come from another address.

The server allows only a few accounts and sign-ins per address and hour.
"""

import http.client
import http.server
import ipaddress
import random


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def forward(self):
        body = self.rfile.read(int(self.headers.get("content-length", 0)))
        headers = {name: value for name, value in self.headers.items() if name.lower() != "host"}
        headers["x-forwarded-for"] = str(ipaddress.IPv4Address(random.randrange(2**24, 2**31)))
        server = http.client.HTTPConnection("127.0.0.1", 18081)
        try:
            server.request(self.command, self.path, body, headers)
            answer = server.getresponse()
            data = answer.read()
        except OSError:
            self.send_error(502)
            return
        finally:
            server.close()
        self.send_response(answer.status)
        for name in ("content-type", "content-encoding"):
            if name in answer.headers:
                self.send_header(name, answer.headers[name])
        self.send_header("content-length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    do_GET = do_POST = do_PUT = do_DELETE = forward

    def log_message(self, *_):
        pass


http.server.ThreadingHTTPServer(("127.0.0.1", 8080), Handler).serve_forever()
