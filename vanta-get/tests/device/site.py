#!/usr/bin/env python3
"""A pretend download site for the on-device test.

It behaves like the sites that are hard on a download manager: a countdown page whose button first pops an
advert from another site and only then gives the file, a file that is served slowly (so it can be paused),
a link that works exactly once, and a site that allows one connection.

usage: site.py PORT OTHER      OTHER is this same server as the phone sees it under a second address,
                               which makes it "another site" for the pop-up and the mirror link.
"""
import hashlib
import http.server
import io
import json
import random
import sys
import threading
import time
import zipfile

PORT = int(sys.argv[1])
OTHER = sys.argv[2].rstrip("/")

rnd = random.Random(7)


def blob(n):
    return rnd.getrandbits(n * 8).to_bytes(n, "little")


def make_zip():
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", zipfile.ZIP_STORED) as z:
        for i in range(3):
            z.writestr(f"part{i}.bin", blob(2 * 1024 * 1024))
    return out.getvalue()


#            body, bytes per second per connection (0 = as fast as possible)
FILES = {
    "/files/big.zip": (make_zip(), 0),
    "/files/slow.bin": (blob(24 * 1024 * 1024), 450_000),
    "/files/once.bin": (blob(9 * 1024 * 1024), 3_000_000),
    "/files/single.bin": (blob(14 * 1024 * 1024), 3_000_000),
}
lock = threading.Lock()
stats = {"once_served": 0, "once_refused": 0, "single_refused": 0, "single_live": 0, "single_served": 0, "requests": 0}

TIMER = """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Timer page</title>
<style>body{font:20px sans-serif;padding:16px} button,a.big{display:block;font-size:26px;padding:22px;margin:18px 0;width:100%;box-sizing:border-box}</style>
</head><body>
<h1>Timer page</h1>
<p>Session <b id="tok"></b></p>
<p id="state">Wait <span id="n">4</span></p>
<p id="pop">no window asked for yet</p>
<button id="get" style="display:none">Get file</button>
<a class="big" id="mirror" target="_blank" href="OTHER/mirror.html">Mirror link</a>
<a class="big" id="direct" href="/files/big.zip">Plain file link</a>
<a class="big" id="hijack" href="OTHER/ad.html">Advert that takes over this tab</a>
<script>
document.getElementById('tok').textContent = 'S' + Math.floor(Math.random() * 900000 + 100000);
var n = 4, clicks = 0;
var t = setInterval(function () {
  n--;
  if (n > 0) { document.getElementById('n').textContent = n; return; }
  clearInterval(t);
  document.getElementById('state').textContent = 'Countdown finished';
  document.getElementById('get').style.display = 'block';
}, 1000);
document.getElementById('get').onclick = function () {
  clicks++;
  if (clicks === 1) {
    // What these sites do: the first press opens an advert from somewhere else.
    var w = window.open('OTHER/ad.html');
    document.getElementById('pop').textContent = w ? 'page believes its window opened' : 'page saw its window refused';
  } else {
    location.href = '/files/big.zip';
  }
};
</script></body></html>""".replace("OTHER", OTHER)

AD = """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><title>ADVERT</title></head>
<body style="background:#c00;color:#fff;font:30px sans-serif;padding:20px"><h1>ADVERT PAGE</h1><p>You should never see this.</p></body></html>"""

# Things a page asks the browser to draw for it, and two more kinds of window.
EXTRAS = """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Extras page</title>
<style>body{font:18px sans-serif;padding:12px} button,a.big,select{display:block;font-size:22px;padding:14px;margin:10px 0;width:100%;box-sizing:border-box} p{margin:8px 0}</style>
</head><body>
<h1>Extras page</h1>
<select id="pick"><option>Quality low</option><option>Quality medium</option><option>Quality high</option></select>
<p id="picked">picked nothing yet</p>
<button id="say">Show a message</button>
<p id="said">no message yet</p>
<button id="blank">Advert in an empty window</button>
<p id="blankpop">no empty window yet</p>
<a class="big" target="_blank" href="/mirror.html?same">Same-site new tab</a>
<script>
document.getElementById('pick').onchange = function () { document.getElementById('picked').textContent = 'picked: ' + this.value; };
document.getElementById('say').onclick = function () { alert('Message from the page'); document.getElementById('said').textContent = 'message was closed'; };
document.getElementById('blank').onclick = function () {
  // Another thing these sites do: open an empty window first, then send it to the advert.
  var w = window.open('', '_blank');
  document.getElementById('blankpop').textContent = w ? 'page believes its empty window opened' : 'page saw its empty window refused';
  if (w) w.location = 'OTHER/ad.html';
};
</script></body></html>""".replace("OTHER", OTHER)

MIRROR = """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><title>Mirror page</title></head>
<body style="font:22px sans-serif;padding:20px"><h1>Mirror page content</h1><p>A real link opened this in its own tab.</p></body></html>"""


class Site(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        sys.stdout.write("%s %s %s\n" % (time.strftime("%H:%M:%S"), self.client_address[0], fmt % args))
        sys.stdout.flush()

    def page(self, html, code=200, kind="text/html; charset=utf-8"):
        body = html.encode() if isinstance(html, str) else html
        self.send_response(code)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def refuse(self, code):
        self.send_response(code)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def do_GET(self):
        with lock:
            stats["requests"] += 1
        path = self.path.split("?")[0]
        if path == "/timer.html":
            return self.page(TIMER)
        if path == "/ad.html":
            return self.page(AD)
        if path == "/mirror.html":
            return self.page(MIRROR)
        if path == "/extras.html":
            return self.page(EXTRAS)
        if path == "/sha":
            return self.page(json.dumps({p: [len(b), hashlib.sha256(b).hexdigest()] for p, (b, _) in FILES.items()}), kind="application/json")
        if path == "/stats":
            with lock:
                return self.page(json.dumps(stats), kind="application/json")
        if path not in FILES:
            return self.page("<h1>Not here</h1>", 404)
        body, rate = FILES[path]

        if path == "/files/once.bin":  # a link that works exactly once
            with lock:
                first = stats["once_served"] == 0
                stats["once_served" if first else "once_refused"] += 1
            if not first:
                return self.refuse(403)
        single = path == "/files/single.bin"  # a site that allows one connection at a time
        if single:
            with lock:
                if stats["single_live"] >= 1:
                    stats["single_refused"] += 1
                    return self.refuse(403)
                stats["single_live"] += 1
                stats["single_served"] += 1
        try:
            start, end, code = 0, len(body) - 1, 200
            rng = self.headers.get("Range")
            if rng and rng.startswith("bytes="):
                a, _, b = rng[6:].partition("-")
                start = int(a)
                if b:
                    end = min(end, int(b))
                if start >= len(body):
                    self.send_response(416)
                    self.send_header("Content-Range", "bytes */%d" % len(body))
                    self.send_header("Content-Length", "0")
                    self.end_headers()
                    return
                code = 206
            self.send_response(code)
            self.send_header("Content-Type", "application/zip" if path.endswith(".zip") else "application/octet-stream")
            self.send_header("Content-Disposition", 'attachment; filename="%s"' % path.rsplit("/", 1)[1])
            self.send_header("Accept-Ranges", "bytes")
            self.send_header("ETag", '"%s"' % hashlib.md5(body[:4096]).hexdigest())
            self.send_header("Last-Modified", "Mon, 01 Jun 2026 00:00:00 GMT")
            if code == 206:
                self.send_header("Content-Range", "bytes %d-%d/%d" % (start, end, len(body)))
            self.send_header("Content-Length", str(end - start + 1))
            self.end_headers()
            step = 32 * 1024
            pos = start
            while pos <= end:
                chunk = body[pos:min(end + 1, pos + step)]
                self.wfile.write(chunk)
                pos += len(chunk)
                if rate:
                    time.sleep(len(chunk) / rate)
        except (BrokenPipeError, ConnectionResetError):
            pass  # the phone paused or took what it needed
        finally:
            if single:
                with lock:
                    stats["single_live"] -= 1


class Server(http.server.ThreadingHTTPServer):
    daemon_threads = True
    request_queue_size = 64


if __name__ == "__main__":
    print("serving on", PORT, "other site is", OTHER, flush=True)
    Server(("0.0.0.0", PORT), Site).serve_forever()
