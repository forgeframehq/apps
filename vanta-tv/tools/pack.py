"""Zip the tree, sign it (v1 via jarsigner, v2 here), write the final APK."""
import sys, os, struct, zipfile, hashlib, subprocess, shutil

TREE, ORIG_APK, KEYSTORE, OUT = sys.argv[1:5]
PW = os.environ["VANTA_KEYSTORE_PASSWORD"]
ALIAS = os.environ.get("VANTA_KEY_ALIAS", "vanta")
TMP = OUT + ".tmp"


def make_zip(path, entries):
    """entries: iterable of (name, bytes, compress_type). Stored entries are 4-byte aligned."""
    with zipfile.ZipFile(path, "w") as z:
        for name, data, ctype in entries:
            zi = zipfile.ZipInfo(name, date_time=(2026, 11, 29, 0, 0, 0))
            zi.compress_type = ctype
            zi.external_attr = 0o644 << 16
            zi.create_system = 0
            if ctype == zipfile.ZIP_STORED:
                base = z.fp.tell() + 30 + len(name.encode("utf-8"))
                pad = (-(base + 6)) % 4
                zi.extra = struct.pack("<HHH", 0xD935, 2 + pad, 4) + b"\0" * pad
                assert (base + len(zi.extra)) % 4 == 0
            z.writestr(zi, data, compresslevel=9)


def tree_entries():
    orig = zipfile.ZipFile(ORIG_APK)
    ctype = {i.filename: i.compress_type for i in orig.infolist()}
    order = [i.filename for i in orig.infolist()]
    files = []
    for root, _, names in os.walk(TREE):
        for n in names:
            full = os.path.join(root, n)
            files.append(os.path.relpath(full, TREE).replace(os.sep, "/"))
    fileset = set(files)
    seq = [n for n in order if n in fileset] + sorted(fileset - set(order))
    for name in seq:
        with open(os.path.join(TREE, name), "rb") as f:
            data = f.read()
        yield name, data, ctype.get(name, zipfile.ZIP_DEFLATED)


# ---- 1. unsigned zip, 2. v1 signature
make_zip(TMP, tree_entries())
if not os.path.exists(KEYSTORE):
    subprocess.check_call(["keytool", "-genkeypair", "-keystore", KEYSTORE, "-storetype", "PKCS12", "-storepass", PW,
                           "-keypass", PW, "-alias", ALIAS, "-keyalg", "RSA", "-keysize", "2048", "-validity", "10950",
                           "-dname", "CN=Vanta"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
subprocess.check_call(["jarsigner", "-keystore", KEYSTORE, "-storetype", "PKCS12", "-storepass", PW, "-keypass", PW,
                       "-sigalg", "SHA256withRSA", "-digestalg", "SHA-256", "-sigfile", "CERT", TMP, ALIAS],
                      stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

# ---- 3. re-align (jarsigner rewrites the zip), META-INF signature files first like apksigner does
src = zipfile.ZipFile(TMP)
infos = src.infolist()
meta = [i for i in infos if i.filename in ("META-INF/MANIFEST.MF", "META-INF/CERT.SF", "META-INF/CERT.RSA")]
assert len(meta) == 3, [i.filename for i in meta]
rest = [i for i in infos if i not in meta]
ALIGNED = OUT + ".aligned"
make_zip(ALIGNED, ((i.filename, src.read(i), i.compress_type) for i in rest + meta))
src.close()
os.remove(TMP)

# ---- 4. APK Signature Scheme v2
from cryptography.hazmat.primitives.serialization import pkcs12, Encoding, PublicFormat
from cryptography.hazmat.primitives.asymmetric import padding
from cryptography.hazmat.primitives import hashes

with open(KEYSTORE, "rb") as f:
    key, cert, _ = pkcs12.load_key_and_certificates(f.read(), PW.encode())

data = open(ALIGNED, "rb").read()
eocd_off = data.rfind(b"PK\x05\x06")
assert eocd_off >= 0 and len(data) - eocd_off == 22, "unexpected zip comment"
cd_size, cd_off = struct.unpack_from("<II", data, eocd_off + 12)
assert cd_off + cd_size == eocd_off
sections = [data[:cd_off], data[cd_off:eocd_off], data[eocd_off:]]


def lp(b):
    return struct.pack("<I", len(b)) + b


chunk_digests = []
for sec in sections:
    for i in range(0, len(sec), 1 << 20):
        c = sec[i:i + (1 << 20)]
        chunk_digests.append(hashlib.sha256(b"\xa5" + struct.pack("<I", len(c)) + c).digest())
top = hashlib.sha256(b"\x5a" + struct.pack("<I", len(chunk_digests)) + b"".join(chunk_digests)).digest()

ALG = 0x0103  # RSASSA-PKCS1-v1_5 with SHA2-256
digests = lp(lp(struct.pack("<I", ALG) + lp(top)))
certs = lp(lp(cert.public_bytes(Encoding.DER)))
attrs = lp(b"")
signed_data = digests + certs + attrs
sig = key.sign(signed_data, padding.PKCS1v15(), hashes.SHA256())
signatures = lp(lp(struct.pack("<I", ALG) + lp(sig)))
pub = key.public_key().public_bytes(Encoding.DER, PublicFormat.SubjectPublicKeyInfo)
signer = lp(signed_data) + signatures + lp(pub)
v2 = lp(lp(signer))
pair = struct.pack("<QI", 4 + len(v2), 0x7109871A) + v2
size = len(pair) + 8 + 16
block = struct.pack("<Q", size) + pair + struct.pack("<Q", size) + b"APK Sig Block 42"
eocd = bytearray(sections[2])
struct.pack_into("<I", eocd, 16, cd_off + len(block))
with open(OUT, "wb") as f:
    f.write(sections[0] + block + sections[1] + bytes(eocd))
os.remove(ALIGNED)
print("signed", OUT, os.path.getsize(OUT))
