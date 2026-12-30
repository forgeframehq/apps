"""knock.py [start-command...] : joins the room open on 127.0.0.1:47777 like another phone would, using only
Python. Runs the command (which presses Start on the host), then waits for the game and throws or waits its turn."""
import base64
import json
import os
import socket
import struct
import subprocess
import sys
import time

s = socket.create_connection(("127.0.0.1", 47777), 10)
s.settimeout(40)
s.sendall(("GET / HTTP/1.1\r\nHost: 127.0.0.1:47777\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
           f"Sec-WebSocket-Key: {base64.b64encode(os.urandom(16)).decode()}\r\nSec-WebSocket-Version: 13\r\n\r\n").encode())
buf = b""
while b"\r\n\r\n" not in buf:
    got = s.recv(4096)
    if not got:
        sys.exit("the room hung up")
    buf += got
head, buf = buf.split(b"\r\n\r\n", 1)
assert b" 101 " in head.split(b"\r\n")[0], head


def need(n):
    global buf
    while len(buf) < n:
        got = s.recv(65536)
        if not got:
            sys.exit("the room hung up")
        buf += got
    out, buf = buf[:n], buf[n:]
    return out


def hear():
    a, b = need(2)
    n = b & 127
    n = struct.unpack(">H", need(2))[0] if n == 126 else struct.unpack(">Q", need(8))[0] if n == 127 else n
    body = need(n)
    return json.loads(body) if a & 15 == 1 else {}


def say(**m):
    d = json.dumps(m).encode()
    mask = os.urandom(4)
    size = bytes([0x80 | len(d)]) if len(d) < 126 else b"\xfe" + struct.pack(">H", len(d))
    s.sendall(b"\x81" + size + mask + bytes(c ^ mask[i % 4] for i, c in enumerate(d)))


def wait(kind, sec=40):
    end = time.time() + sec
    while time.time() < end:
        m = hear()
        if m.get("t") == "ping":
            say(t="pong")
        elif m.get("t") == kind:
            return m
    sys.exit(f"no '{kind}' came")


say(t="hi", v=1, id="knock", name="Tester", color="green")
room = wait("room")
print("In the room", room["code"], [m["name"] for m in room["members"]])
time.sleep(1)
subprocess.run(sys.argv[1:], check=True)
game = wait("game")
print("Game began for", [p["name"] for p in game["players"]])
time.sleep(4)
say(t="bye")
print("KNOCK OK")
