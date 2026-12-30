# -*- coding: utf-8 -*-
"""Tiny web pages for a phone on the same Wi-Fi: type or paste a playlist, download a backup, or send one back.

It runs only while the matching dialog is open on the TV, listens on the home network only for that time,
and accepts a submission only with the 4-digit code shown on the TV. No Kodi imports, so it can be tested alone.
"""
import html
import json
import random
import threading
import urllib.parse
from http.server import BaseHTTPRequestHandler, HTTPServer

import core

PORTS = range(8765, 8775)

PAGE = """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Add playlist</title>
<style>
body{background:#000;color:#e8ecf0;font-family:system-ui,sans-serif;margin:0;padding:20px;max-width:560px;margin:auto}
h1{font-size:22px;margin:8px 0 4px}p{color:#a9b4c0;margin:4px 0 16px}
label{display:block;margin:14px 0 6px;color:#a9b4c0;font-size:14px}
input[type=text],input[type=url],input[type=password],input[type=tel]{width:100%%;box-sizing:border-box;padding:14px;border-radius:12px;
border:1px solid #2a3340;background:#0a0d12;color:#fff;font-size:16px}
.tabs{display:flex;gap:8px;margin:16px 0}.tabs label{flex:1;margin:0;text-align:center;padding:12px;border-radius:12px;
border:1px solid #2a3340;color:#e8ecf0;font-size:15px}
input[type=radio]{display:none}#x:checked~.tabs label[for=x],#m:checked~.tabs label[for=m]{border-color:#8b3dff;color:#c2a6ff}
.x,.m{display:none}#x:checked~.x,#m:checked~.m{display:block}
button{width:100%%;margin-top:24px;padding:16px;border:0;border-radius:12px;background:#8b3dff;color:#fff;font-size:17px;font-weight:700}
.msg{padding:14px;border-radius:12px;margin:12px 0;background:#2a0d12;color:#ff8fa3}.ok{background:#06281f;color:#7dffb0}
</style></head><body>
<h1>Add a playlist</h1><p>Fill this in and it appears on your TV.</p>%(message)s
<form method="post" action="/add">
<label>Code shown on the TV</label><input type="tel" name="code" value="%(code)s" maxlength="4" autocomplete="off">
<label>Name</label><input type="text" name="name" value="%(name)s" placeholder="My TV">
<input type="radio" name="kind" id="x" value="xtream" %(xsel)s><input type="radio" name="kind" id="m" value="m3u" %(msel)s>
<div class="tabs"><label for="x">Xtream Codes</label><label for="m">M3U link</label></div>
<div class="x">
<label>Server address (or paste the whole link)</label><input type="text" name="server" value="%(server)s" placeholder="http://example.com:8080" autocapitalize="off" autocorrect="off">
<label>Username</label><input type="text" name="username" value="%(username)s" autocapitalize="off" autocorrect="off">
<label>Password</label><input type="text" name="password" value="%(password)s" autocapitalize="off" autocorrect="off">
</div>
<div class="m">
<label>Playlist link</label><input type="text" name="url" value="%(url)s" placeholder="http://..." autocapitalize="off" autocorrect="off">
<label>Programme guide link (optional)</label><input type="text" name="guide" value="%(guide)s" placeholder="http://..." autocapitalize="off" autocorrect="off">
</div>
<button type="submit">Send to TV</button>
</form></body></html>"""

DONE = """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Sent</title><style>body{background:#000;color:#e8ecf0;font-family:system-ui,sans-serif;padding:40px 20px;text-align:center}
h1{color:#c2a6ff}</style></head><body><h1>Sent</h1><p>Look at your TV. You can close this page.</p></body></html>"""


STYLE = """body{background:#000;color:#e8ecf0;font-family:system-ui,sans-serif;margin:0;padding:20px;max-width:560px;margin:auto}
h1{font-size:22px;margin:8px 0 4px}p{color:#a9b4c0;margin:4px 0 16px}
label{display:block;margin:14px 0 6px;color:#a9b4c0;font-size:14px}
input[type=tel],textarea{width:100%;box-sizing:border-box;padding:14px;border-radius:12px;border:1px solid #2a3340;background:#0a0d12;color:#fff;font-size:16px}
textarea{height:140px;font-family:monospace;font-size:12px}input[type=file]{color:#a9b4c0;margin:6px 0}
button{width:100%;margin-top:24px;padding:16px;border:0;border-radius:12px;background:#8b3dff;color:#fff;font-size:17px;font-weight:700}
.msg{padding:14px;border-radius:12px;margin:12px 0;background:#2a0d12;color:#ff8fa3}"""

BACKUP_PAGE = """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Backup</title><style>%(style)s</style></head><body>
<h1>Save your Live TV setup</h1><p>Downloads a file with your playlists, favourites and settings. It contains your playlist logins, so keep it private.</p>%(message)s
<form method="get" action="/download">
<label>Code shown on the TV</label><input type="tel" name="code" maxlength="4" autocomplete="off">
<button type="submit">Download backup</button></form></body></html>"""

RESTORE_PAGE = """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Restore</title><style>%(style)s</style></head><body>
<h1>Restore your Live TV setup</h1><p>Choose the backup file you saved earlier, or paste its contents.</p>%(message)s
<form method="post" action="/restore">
<label>Code shown on the TV</label><input type="tel" name="code" maxlength="4" autocomplete="off">
<label>Backup file</label><input type="file" id="f" accept=".json,application/json,text/plain">
<label>Backup contents</label><textarea name="data" id="d"></textarea>
<button type="submit">Send to TV</button></form>
<script>document.getElementById('f').addEventListener('change',function(e){var r=new FileReader();
r.onload=function(){document.getElementById('d').value=r.result};if(e.target.files[0])r.readAsText(e.target.files[0])});</script>
</body></html>"""


def parse_form(fields, code):
    """Return (entry, None) or (None, message)."""
    get = lambda key: (fields.get(key) or "").strip()
    if get("code") != code:
        return None, "That code does not match the one on the TV."
    name = get("name")
    if get("kind") == "m3u":
        url = get("url")
        if not url.lower().startswith(("http://", "https://")):
            return None, "The playlist link must start with http:// or https://"
        entry = {"type": "m3u", "url": url}
        if get("guide"):
            entry["guide"] = get("guide")
    else:
        server, username, password = get("server"), get("username"), get("password")
        parts = core.split_xtream_link(server)
        if parts:
            server, username, password = parts
        if not server or not username or not password:
            return None, "Fill in the server address, username and password."
        try:
            entry = {"type": "xtream", "server": core.normalize_server(server), "username": username, "password": password}
        except core.LiveTVError as exc:
            return None, str(exc)
    if name:
        entry["name"] = name[:60]
    return entry, None


class SetupServer(object):
    def __init__(self, mode="add", payload=None):
        self.mode = mode                # "add" a playlist, hand out a "backup", or take one back ("restore")
        self.payload = payload          # the backup, as text, when mode is "backup"
        self.done = False               # backup was downloaded
        self.code = "%04d" % random.randint(0, 9999)
        self.entry = None
        self.httpd = None
        self.port = None

    def start(self):
        owner = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def _send(self, body, status=200):
                data = body.encode("utf-8")
                self.send_response(status)
                self.send_header("Content-Type", "text/html; charset=utf-8")
                self.send_header("Content-Length", str(len(data)))
                self.send_header("Cache-Control", "no-store")
                self.end_headers()
                self.wfile.write(data)

            def _page(self, fields=None, message=""):
                fields = fields or {}
                values = dict((k, html.escape(fields.get(k, ""), quote=True))
                              for k in ("code", "name", "server", "username", "password", "url", "guide"))
                m3u = fields.get("kind") == "m3u"
                values.update(xsel="" if m3u else "checked", msel="checked" if m3u else "",
                              message='<div class="msg">%s</div>' % html.escape(message) if message else "")
                self._send(PAGE % values)

            def _simple(self, template, message=""):
                self._send(template % {"style": STYLE,
                                       "message": '<div class="msg">%s</div>' % html.escape(message) if message else ""})

            def do_GET(self):
                parts = urllib.parse.urlsplit(self.path)
                if parts.path == "/":
                    if owner.mode == "backup":
                        self._simple(BACKUP_PAGE)
                    elif owner.mode == "restore":
                        self._simple(RESTORE_PAGE)
                    else:
                        self._page()
                elif parts.path == "/download" and owner.mode == "backup":
                    code = urllib.parse.parse_qs(parts.query).get("code", [""])[0].strip()
                    if code != owner.code:
                        self._simple(BACKUP_PAGE, "That code does not match the one on the TV.")
                        return
                    data = (owner.payload or "").encode("utf-8")
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json; charset=utf-8")
                    self.send_header("Content-Disposition", 'attachment; filename="livetv-backup.json"')
                    self.send_header("Content-Length", str(len(data)))
                    self.send_header("Cache-Control", "no-store")
                    self.end_headers()
                    self.wfile.write(data)
                    owner.done = True
                else:
                    self._send("Not found", 404)

            def _fields(self, limit):
                try:
                    length = min(int(self.headers.get("Content-Length") or 0), limit)
                except ValueError:
                    length = 0
                raw = self.rfile.read(length).decode("utf-8", "replace")
                return dict((k, v[0]) for k, v in urllib.parse.parse_qs(raw, keep_blank_values=True).items())

            def do_POST(self):
                if self.path == "/restore" and owner.mode == "restore":
                    fields = self._fields(4000000)
                    if (fields.get("code") or "").strip() != owner.code:
                        self._simple(RESTORE_PAGE, "That code does not match the one on the TV.")
                        return
                    try:
                        data = json.loads(fields.get("data") or "")
                        core.Store.check_backup(data)
                    except ValueError:
                        self._simple(RESTORE_PAGE, "That does not look like a backup file.")
                        return
                    except core.LiveTVError as exc:
                        self._simple(RESTORE_PAGE, str(exc))
                        return
                    owner.entry = data
                    self._send(DONE)
                    return
                if self.path != "/add" or owner.mode != "add":
                    self._send("Not found", 404)
                    return
                fields = self._fields(20000)
                entry, message = parse_form(fields, owner.code)
                if entry is None:
                    self._page(fields, message)
                    return
                owner.entry = entry
                self._send(DONE)

        for port in PORTS:
            try:
                self.httpd = HTTPServer(("0.0.0.0", port), Handler)
            except OSError:
                continue
            self.port = port
            threading.Thread(target=self.httpd.serve_forever, kwargs={"poll_interval": 0.2}, daemon=True).start()
            return port
        raise core.LiveTVError("Could not open a page for your phone to connect to.")

    def stop(self):
        if self.httpd is not None:
            try:
                self.httpd.shutdown()
                self.httpd.server_close()
            except Exception:
                pass
            self.httpd = None
