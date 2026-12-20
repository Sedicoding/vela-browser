#!/usr/bin/env python3
"""Small local test server for manually exercising Vela Browser.

Usage:
    python scripts/test_server.py --root /path/to/fixtures [--port 8765]

The fixture root needs:
    media/flower.mp4                (any small MP4; the 1.1 MB MDN flower.mp4 works well)
    hls/plain/index.m3u8 + seg*.ts  (optional, plain HLS)
    hls/master.m3u8                 (optional, master playlist)
    hls/enc/...                     (optional, AES-128 HLS; see docs/TESTING.md)

From the Android emulator, open http://10.0.2.2:8765/ . Requests to media/flower.mp4
can be throttled with ?slow=1&rate=55000 to exercise pause/resume.
"""
import argparse
import mimetypes
import os
import re
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PAGE = """<!doctype html>
<html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Vela Test Page</title>
<style>
body{{font-family:sans-serif;margin:0;padding:16px;background:#101114;color:#f2f3f5}}
h1{{font-size:20px}} a{{color:#ff6b47;display:block;padding:10px 0}}
video{{width:100%;border-radius:12px;background:#000}}
button{{font-family:inherit;font-size:15px;padding:10px 16px;border-radius:10px;border:0;background:#e8471f;color:#fff;margin:8px 0 14px}}
.note{{color:#9ca3af;font-size:13px;line-height:1.45}}
</style></head><body>
<h1>Vela Test Page</h1>
<p class="note">Visible video for playback, speed, fullscreen and PiP tests. Hidden sources feed the video sheet.</p>
<button id="fsBtn" onclick="document.getElementById('mainVideo').requestFullscreen()">Go fullscreen</button>
<video id="mainVideo" controls playsinline loop preload="metadata" src="/media/flower.mp4"></video>
<video hidden preload="none"><source src="/hls/master.m3u8" type="application/x-mpegURL"></video>
<video hidden preload="none"><source src="/hls/plain/index.m3u8" type="application/x-mpegURL"></video>
<video hidden preload="none"><source src="/media/flower.mp4?slow=1&rate=55000&d=slow" type="video/mp4"></video>
<h2>Links</h2>
<a href="/page2.html">Open page 2 (navigation + history)</a>
<a href="/media/flower.mp4?slow=1&rate=200000&d=link">Open an MP4 link in Vela Player</a>
<a href="/docs/notes.txt">Download a text file (WebView download listener)</a>
<a href="mailto:test@example.com">External mailto link</a>
<script>
(function(){{
  var v = document.getElementById('mainVideo');
  v.addEventListener('error', function(){{ document.title = 'Video error'; }});
  window.__testEvents = [];
  ['play','playing','pause','ratechange','enterpictureinpicture'].forEach(function(n){{
    v.addEventListener(n, function(){{ window.__testEvents.push(n + '@' + v.playbackRate); }});
  }});
}})();
</script>
</body></html>
"""

PAGE2 = """<!doctype html>
<html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Vela Test Page 2</title>
<style>body{font-family:sans-serif;padding:16px;background:#101114;color:#f2f3f5}a{color:#ff6b47}</style>
</head><body><h1>Vela Test Page 2</h1>
<p>Second page for back/forward, tabs, bookmarks and history.</p>
<a href="/">Back to test page 1</a></body></html>
"""


class Handler(BaseHTTPRequestHandler):
    server_version = "VelaTestServer/1.0"

    def log_message(self, fmt, *args):
        print("[test-server] " + (fmt % args), flush=True)

    def do_GET(self):
        self.serve(send_body=True)

    def do_HEAD(self):
        self.serve(send_body=False)

    def serve(self, send_body):
        parsed = urllib.parse.urlparse(self.path)
        path = urllib.parse.unquote(parsed.path)
        query = urllib.parse.parse_qs(parsed.query)
        if path in ("/", "/index.html"):
            return self.send_bytes(PAGE.encode("utf-8"), "text/html; charset=utf-8", send_body)
        if path == "/page2.html":
            return self.send_bytes(PAGE2.encode("utf-8"), "text/html; charset=utf-8", send_body)

        root = os.path.abspath(self.server.root)
        rel = path.lstrip("/")
        full = os.path.abspath(os.path.join(root, rel))
        if not full.startswith(root + os.sep) or not os.path.isfile(full):
            return self.send_bytes(b"not found", "text/plain", send_body, status=404)

        size = os.path.getsize(full)
        ctype = mimetypes.guess_type(full)[0] or "application/octet-stream"
        if full.endswith(".m3u8"):
            ctype = "application/vnd.apple.mpegurl"
        elif full.endswith(".ts"):
            ctype = "video/mp2t"
        elif full.endswith(".bin"):
            ctype = "application/octet-stream"

        start, end = 0, size - 1
        status = 200
        range_header = self.headers.get("Range")
        if range_header:
            match = re.match(r"bytes=(\d*)-(\d*)$", range_header.strip())
            if match:
                if match.group(1):
                    start = int(match.group(1))
                if match.group(2):
                    end = int(match.group(2))
                if not match.group(1) and match.group(2):
                    start = max(0, size - int(match.group(2)))
                if start >= size or start > end:
                    self.send_response(416)
                    self.send_header("Content-Range", f"bytes */{size}")
                    self.end_headers()
                    return
                status = 206

        length = end - start + 1
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(length))
        self.send_header("Accept-Ranges", "bytes")
        if status == 206:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        if path == "/docs/notes.txt":
            self.send_header("Content-Disposition", 'attachment; filename="vela-test-notes.txt"')
        self.end_headers()
        if not send_body:
            return

        slow = query.get("slow", ["0"])[0] == "1"
        rate = int(query.get("rate", ["60000"])[0]) if slow else 0
        chunk = 8192
        try:
            with open(full, "rb") as f:
                f.seek(start)
                remaining = length
                while remaining > 0:
                    data = f.read(min(chunk, remaining))
                    if not data:
                        break
                    self.wfile.write(data)
                    remaining -= len(data)
                    if rate > 0:
                        time.sleep(len(data) / float(rate))
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            pass

    def send_bytes(self, data, ctype, send_body, status=200):
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        if send_body:
            self.wfile.write(data)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", required=True, help="Fixture directory served at /")
    parser.add_argument("--port", type=int, default=8765)
    args = parser.parse_args()
    server = ThreadingHTTPServer(("0.0.0.0", args.port), Handler)
    server.root = args.root
    print(f"[test-server] serving {os.path.abspath(args.root)} on http://0.0.0.0:{args.port}/", flush=True)
    server.serve_forever()


if __name__ == "__main__":
    main()
