"""Meeting point for phone and laptop. It only passes encrypted bytes it cannot read."""
import os, queue, re, threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

MAX = 12 * 1024 * 1024
inboxes: dict = {}          # one per laptop, created when that laptop connects
MAX_LAPTOPS = 50
waiting: dict = {}


class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    timeout = 60

    def log_message(self, *a): pass

    def send(self, code, body=b"", rid=""):
        self.send_response(code)
        self.send_header("Content-Length", str(len(body)))
        if rid:
            self.send_header("X-Id", rid)
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path == "/":
            return self.send(200, b"ok")
        m = re.fullmatch(r"/c/([0-9a-f]{32})/next", self.path)
        if not m or (m[1] not in inboxes and len(inboxes) >= MAX_LAPTOPS):
            return self.send(404)
        inbox = inboxes.setdefault(m[1], queue.Queue(maxsize=16))
        try:
            while True:
                rid, body = inbox.get(timeout=20)
                if rid in waiting:                  # skip requests the phone gave up on
                    return self.send(200, body, rid)
        except queue.Empty:
            self.send(204)

    def do_POST(self):
        m = re.fullmatch(r"/c/(\w+)/(call|reply)/([0-9a-f]{32})", self.path)
        size = int(self.headers.get("Content-Length") or 0)
        if not m or m[1] not in inboxes or not 0 < size <= MAX:
            self.close_connection = True
            return self.send(404)
        channel, kind, rid = m.groups()
        body = self.rfile.read(size)
        if kind == "reply":
            slot = waiting.get(rid)
            if slot:
                slot.put(body)
            return self.send(200)
        slot = waiting[rid] = queue.Queue()
        try:
            inboxes[channel].put_nowait((rid, body))
            self.send(200, slot.get(timeout=25))
        except (queue.Full, queue.Empty):
            self.send(504)
        finally:
            waiting.pop(rid, None)


ThreadingHTTPServer(("0.0.0.0", int(os.environ.get("PORT", 10000))), H).serve_forever()
