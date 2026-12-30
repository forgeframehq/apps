"""Turn the unpacked Kodi 21.3 APK tree into the unsigned Vanta tree (in place on a copy)."""
import sys, os, re, shutil, struct, hashlib, zlib, subprocess

SRC, DST, WORK = sys.argv[1], sys.argv[2], sys.argv[3]
OLD_PKG, NEW_PKG = "org.xbmc.kodi", "org.vanta.app"   # same length on purpose (dex patch)
APP = "Vanta"
VERSION = "1.7"            # shown in Android's app details
BUILD = 8                  # raised on every build so Android always treats a new APK as an update
BASE_CODE = 2103000        # what the Kodi APK carries
NEW_CODE = 100             # this app counts from here
PLAIN = os.environ.get("KODIX_PLAIN") == "1"   # test build: rename + icons only, Kodi otherwise untouched


def read(p, mode="r"):
    with open(p, mode, **({} if "b" in mode else {"encoding": "utf-8"})) as f:
        return f.read()


def write(p, data, mode="w"):
    with open(p, mode, **({} if "b" in mode else {"encoding": "utf-8"})) as f:
        f.write(data)


def sub_once(text, old, new, count=1):
    assert text.count(old) == count, (old, text.count(old))
    return text.replace(old, new)


# ---------------------------------------------------------------- string pools
def pool_parse(buf, off):
    typ, hsz, size, nstr, nsty, flags, sstart, ystart = struct.unpack_from("<HHIIIIII", buf, off)
    assert typ == 1 and hsz == 28
    utf8 = bool(flags & 0x100)
    offs = list(struct.unpack_from("<%dI" % nstr, buf, off + 28))
    sty_offs = buf[off + 28 + 4 * nstr: off + 28 + 4 * nstr + 4 * nsty]
    data_start = off + sstart
    data_end = off + (ystart if nsty else size)
    order = sorted(range(nstr), key=lambda i: offs[i])
    raw = {}
    for n, i in enumerate(order):
        a = data_start + offs[i]
        b = data_start + offs[order[n + 1]] if n + 1 < nstr else data_end
        raw[i] = bytes(buf[a:b])
    styles = bytes(buf[off + ystart: off + size]) if nsty else b""
    return dict(off=off, size=size, nstr=nstr, nsty=nsty, flags=flags, utf8=utf8, raw=raw, order=order,
                sty_offs=bytes(sty_offs), styles=styles)


def _len8(n):
    return bytes([n]) if n < 0x80 else bytes([0x80 | (n >> 8), n & 0xFF])


def _len16(n):
    return struct.pack("<H", n) if n < 0x8000 else struct.pack("<HH", 0x8000 | (n >> 16), n & 0xFFFF)


def pool_encode(s, utf8):
    if utf8:
        b = s.encode("utf-8")
        return _len8(len(s)) + _len8(len(b)) + b + b"\0"
    b = s.encode("utf-16-le")
    return _len16(len(b) // 2) + b + b"\0\0"


def pool_decode(raw, utf8):
    if utf8:
        p = 0
        p += 2 if raw[p] & 0x80 else 1
        if raw[p] & 0x80:
            n = ((raw[p] & 0x7F) << 8) | raw[p + 1]; p += 2
        else:
            n = raw[p]; p += 1
        return raw[p:p + n].decode("utf-8", "replace")
    n = struct.unpack_from("<H", raw, 0)[0]
    p = 2
    if n & 0x8000:
        n = ((n & 0x7FFF) << 16) | struct.unpack_from("<H", raw, 2)[0]; p = 4
    return raw[p:p + 2 * n].decode("utf-16-le", "replace")


def pool_build(pool, replace, rename_all=False):
    """replace: {old string: new string}. Returns new chunk bytes. Untouched strings keep their bytes."""
    strings = {i: pool_decode(r, pool["utf8"]) for i, r in pool["raw"].items() if r}
    hits = {k: 0 for k in replace}
    raw = dict(pool["raw"])
    for i, s in strings.items():
        if s in replace:
            raw[i] = pool_encode(replace[s], pool["utf8"])
            hits[s] += 1
        elif rename_all and OLD_PKG in s:
            raw[i] = pool_encode(s.replace(OLD_PKG, NEW_PKG), pool["utf8"])
            hits["*"] = hits.get("*", 0) + 1
    data = bytearray()
    offs = [0] * pool["nstr"]
    for i in pool["order"]:
        offs[i] = len(data)
        data += raw[i]
    while len(data) % 4:
        data += b"\0"
    nstr, nsty = pool["nstr"], pool["nsty"]
    sstart = 28 + 4 * nstr + 4 * nsty
    ystart = sstart + len(data) if nsty else 0
    size = sstart + len(data) + len(pool["styles"])
    out = struct.pack("<HHIIIIII", 1, 28, size, nstr, nsty, pool["flags"], sstart, ystart)
    out += struct.pack("<%dI" % nstr, *offs) + pool["sty_offs"] + bytes(data) + pool["styles"]
    return out, hits


def patch_container(path, replace, expect, rename_all=False):
    """AXML (type 3) or ARSC (type 2): rebuild the first string pool and fix the outer size."""
    buf = bytearray(read(path, "rb"))
    typ, hsz, total = struct.unpack_from("<HHI", buf, 0)
    assert typ in (2, 3) and total == len(buf)
    pool = pool_parse(buf, hsz)
    new, hits = pool_build(pool, replace, rename_all)
    for k, n in expect.items():
        assert hits[k] == n, (path, k, hits[k])
    out = bytearray(buf[:hsz]) + new + buf[hsz + pool["size"]:]
    struct.pack_into("<I", out, 4, len(out))
    write(path, bytes(out), "wb")
    return hits


# ---------------------------------------------------------------- dex
WORDING = {
    b"Preparing for first run. Please wait...": b"Preparing, one moment please...",
    b"Starting Kodi...": b"Starting up...",
    b"Kodi requires access to your device media and files to function. Please allow this via the following dialogue box or Kodi will exit.":
        b"Kindly allow access to your media and files in the next box, or the app will close.",
    b"Kodi": b"Kiln",                  # log tag only
    b"Kodi Search": b"Kiln search",    # unused label
}


def patch_dex(path):
    buf = bytearray(read(path, "rb"))
    assert buf[:4] == b"dex\n"
    pairs = [(OLD_PKG.encode(), NEW_PKG.encode()), (OLD_PKG.replace(".", "/").encode(), NEW_PKG.replace(".", "/").encode())]
    n_ids, ids_off = struct.unpack_from("<II", buf, 56)
    changed = 0
    strings = []
    for i in range(n_ids):
        off = struct.unpack_from("<I", buf, ids_off + 4 * i)[0]
        p = off
        while buf[p] & 0x80:
            p += 1
        p += 1
        e = buf.index(0, p)
        s = bytes(buf[p:e])
        t = s
        for old, new in pairs:
            t = t.replace(old, new)
        if t in WORDING:
            new = WORDING[t]
            if len(new) <= len(t):
                t = new.ljust(len(t))
        if t != s:
            assert len(t) == len(s)
            buf[p:e] = t
            changed += 1
            s = t
        strings.append(s)
    assert changed > 85, changed
    assert all(strings[i] < strings[i + 1] for i in range(len(strings) - 1)), "dex string order broken"
    buf[12:32] = hashlib.sha1(bytes(buf[32:])).digest()
    struct.pack_into("<I", buf, 8, zlib.adler32(bytes(buf[12:])) & 0xFFFFFFFF)
    write(path, bytes(buf), "wb")
    return changed


# ---------------------------------------------------------------- main
if os.path.exists(DST):
    shutil.rmtree(DST)
shutil.copytree(SRC, DST)
for f in os.listdir(os.path.join(DST, "META-INF")):
    if f.upper().endswith((".SF", ".RSA", ".DSA", ".EC")) or f.upper() == "MANIFEST.MF":
        os.remove(os.path.join(DST, "META-INF", f))

A = os.path.join(DST, "assets")
SK = os.path.join(A, "addons", "skin.estuary")

if not PLAIN:
    _c = os.path.join(WORK, "tools", "content.py")
    exec(compile(read(_c), _c, "exec"))

# The finished 1.7 artwork is in artwork/. With the original logo files in brand/, art.py draws it again instead.
if not os.path.exists(os.path.join(WORK, "brand", "logo.png")):
    shutil.copytree(os.path.join(WORK, "artwork"), DST, dirs_exist_ok=True)
else:
    subprocess.check_call([sys.executable, os.path.join(WORK, "tools", "art.py"),
                       os.path.join(DST, "res"), os.path.join(A, "media"), os.path.join(SK, "media"),
                       os.path.join(A, "addons", "script.vanta.livetv")]
                      + (["android-only"] if PLAIN else []))

# 4. Android identity
print("manifest", patch_container(os.path.join(DST, "AndroidManifest.xml"), {}, {}, rename_all=True))
def patch_version(path):
    """Set versionName and a rising versionCode in the binary manifest."""
    patch_container(path, {"21.3": VERSION}, {"21.3": 1})
    buf = bytearray(read(path, "rb"))
    pool = pool_parse(buf, struct.unpack_from("<H", buf, 2)[0])
    names = dict((pool_decode(r, pool["utf8"]), i) for i, r in pool["raw"].items() if r)
    record = struct.pack("<IIHBBI", names["versionCode"], 0xFFFFFFFF, 8, 0, 0x10, BASE_CODE)
    assert buf.count(record) == 1, buf.count(record)
    at = buf.index(record)
    struct.pack_into("<I", buf, at + 12, NEW_CODE + BUILD)
    write(path, bytes(buf), "wb")
    return "%s (%d)" % (VERSION, NEW_CODE + BUILD)


print("version", patch_version(os.path.join(DST, "AndroidManifest.xml")))
print("searchable", patch_container(os.path.join(DST, "res", "qG.xml"), {}, {}, rename_all=True))
print("arsc", patch_container(os.path.join(DST, "resources.arsc"), {"Kodi": APP}, {"Kodi": 1}))
def patch_arsc_package(path):
    buf = bytearray(read(path, "rb"))
    hsz = struct.unpack_from("<H", buf, 2)[0]
    off = hsz + struct.unpack_from("<I", buf, hsz + 4)[0]          # chunk after the global string pool
    typ, phs, psz, pid = struct.unpack_from("<HHII", buf, off)
    assert typ == 0x0200 and pid == 0x7F, (hex(typ), pid)
    name = bytes(buf[off + 12: off + 12 + 256]).decode("utf-16-le").split("\0")[0]
    assert name == OLD_PKG, name
    buf[off + 12: off + 12 + 256] = NEW_PKG.encode("utf-16-le").ljust(256, b"\0")
    write(path, bytes(buf), "wb")
    return name + " -> " + NEW_PKG


print("arsc package", patch_arsc_package(os.path.join(DST, "resources.arsc")))
print("dex strings patched", patch_dex(os.path.join(DST, "classes.dex")))
def patch_native(path):
    buf = read(path, "rb")
    old, new = OLD_PKG.encode() + b"\0", NEW_PKG.encode() + b"\0"
    assert buf.count(OLD_PKG.encode()) == 1 and buf.count(old) == 1
    assert OLD_PKG.replace(".", "/").encode() not in buf
    write(path, buf.replace(old, new), "wb")
    return "1 string"


print("libkodi.so", patch_native(os.path.join(DST, "lib", "armeabi-v7a", "libkodi.so")))
print("tree ok")
