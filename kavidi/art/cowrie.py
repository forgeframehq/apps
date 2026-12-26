"""One cowrie: a formula for the shape, with outline, mouth and colours taken from the two photo-like
pictures Sudhi made (art/shell/back.jpg, mouth.jpg). Blender renders it for the title and icon; the game throws the mesh.

    python3 art/cowrie.py      writes app/assets/shell/cowrie.obj and cowrie.png

surface(u, v): u runs tip to tip, v runs round the shell. Long axis X (2 units), back +Z, mouth -Z,
centred in height so that the shell can be turned over without shifting.
"""
import math
import os

import numpy as np


def smoothstep(a, b, x):
    t = np.clip((x - a) / (b - a), 0, 1)
    return t * t * (3 - 2 * t)


HERE = os.path.dirname(os.path.abspath(__file__))
_photos = {}


def photo(name):
    """A photo squared up to the shell: rows run tip to tip, columns edge to edge (each row stretched to
    fill), highlights evened out because the game adds its own. Returns (linear colours, half widths)."""
    if name in _photos:
        return _photos[name]
    from PIL import Image
    from scipy import ndimage as nd
    im = np.asarray(Image.open(f"{HERE}/shell/{name}.jpg").convert("RGB")).astype(np.float32)
    mask = nd.binary_fill_holes(nd.binary_opening(im.min(-1) < 246, iterations=2))
    lab, n = nd.label(mask)
    mask = lab == 1 + np.argmax(nd.sum(mask, lab, range(1, n + 1)))
    rows = np.where(mask.any(1))[0]
    top, bottom = rows[0] + 1, rows[-1] - 1
    left = nd.gaussian_filter1d(np.array([np.argmax(mask[r]) for r in range(top, bottom)], float), 2)
    right = nd.gaussian_filter1d(np.array([mask.shape[1] - 1 - np.argmax(mask[r][::-1]) for r in range(top, bottom)], float), 2)
    # even out the lighting: divide by the wide blur of the brightness inside the shell
    lum = im.mean(-1)
    pale = mask & (lum > 150)
    wide = nd.gaussian_filter(np.where(pale, lum, 0), 22) / (nd.gaussian_filter(pale.astype(np.float32), 22) + 1e-4)
    level = 204.0
    gain = np.where(lum > 110, level / np.clip(wide, 150, 255), 1.0)
    im = np.clip(im * nd.gaussian_filter(gain, 3)[..., None], 0, 255)
    S = 700
    yy = np.linspace(top + 3, bottom - 3, S)
    k = np.clip(yy - top, 0, len(left) - 1)
    l, r = np.interp(k, range(len(left)), left), np.interp(k, range(len(right)), right)
    pad = np.minimum(7.0, (r - l) * 0.06)
    xx = (l + pad)[:, None] + np.linspace(0, 1, S)[None] * (r - l - 2 * pad)[:, None]
    grid = np.stack([nd.map_coordinates(im[..., c], [np.repeat(yy[:, None], S, 1), xx], order=1) for c in range(3)], -1)
    # a touch warmer and richer than the studio picture, to sit on wood
    grid = 255 * (grid / 255) ** np.array((1.0, 1.12, 1.42))
    g = grid / 255
    lin = np.where(g <= 0.04045, g / 12.92, ((g + 0.055) / 1.055) ** 2.4)
    _photos[name] = lin, (right - left) / (bottom - top)
    return _photos[name]


def sample(img, x, s):
    from scipy import ndimage as nd
    S = img.shape[0] - 1
    at = [np.clip((x + 1) / 2, 0, 1) * S, np.clip((s + 1) / 2, 0, 1) * S]
    return np.stack([nd.map_coordinates(img[..., c], at, order=1) for c in range(3)], -1)


def slot_edges():
    """Where the dark mouth begins and ends across the shell, for each row of the squared-up photo."""
    from scipy import ndimage as nd
    img, _ = photo("mouth")
    dark = nd.gaussian_filter(img.mean(-1), (9, 2)) < 0.20
    S = dark.shape[0]
    lo, hi = np.zeros(S), np.zeros(S)
    for r in range(S):
        c = np.where(dark[r, S // 4:3 * S // 4])[0]
        if len(c):
            lo[r], hi[r] = (c[0] + S // 4) / S * 2 - 1, (c[-1] + S // 4) / S * 2 - 1
    return nd.gaussian_filter1d(lo, 10), nd.gaussian_filter1d(hi, 10)


def surface(u, v):
    """u, v in 0..1 (arrays). Returns positions (..., 3) and linear colours (..., 3)."""
    U, V = u * math.pi, v * 2 * math.pi
    x = -np.cos(U)
    back, wb = photo("back")
    mouth, wm = photo("mouth")
    n = min(len(wb), len(wm))
    grid = np.linspace(-1, 1, n)
    wide = (np.interp(np.linspace(0, 1, n), np.linspace(0, 1, len(wb)), wb)
            + np.interp(np.linspace(0, 1, n), np.linspace(0, 1, len(wm)), wm)) / 2
    # rounded off at the very tips, where the photos end square
    w = np.interp(x, grid, wide) * np.minimum(1, np.sin(U) / 0.30) ** 0.55 * 1.04
    r = (w / wide.max()) ** 0.92
    c, s = np.cos(V), np.sin(V)
    y = c * w
    z = np.where(s > 0, s * 0.60 * r, -0.34 * np.tanh(np.maximum(-s, 0) * 1.32) * r)
    # how far across the photo: by angle, not straight down, so the flanks do not smear
    across = np.arcsin(np.clip(c, -1, 1)) / (math.pi / 2)
    top = across * 0.45 + c * 0.55
    low = across * 0.25 + c * 0.75
    lo, hi = slot_edges()
    rows = np.linspace(-1, 1, len(lo))
    a, b = np.interp(x, rows, lo), np.interp(x, rows, hi)
    under = smoothstep(-0.05, -0.35, s)
    mid, half = (a + b) / 2, np.maximum((b - a) / 2, 1e-3)
    d = np.abs(low - mid)
    open_ = smoothstep(0.015, 0.05, half)
    slot = smoothstep(half + 0.03, half - 0.05, d) * under * open_
    lip = np.exp(-((d - half - 0.17) / 0.14) ** 2) * under * open_
    z = z - lip * 0.035 + slot * 0.17
    col = sample(mouth, x, low)
    t = smoothstep(-0.30, 0.10, s)[..., None]
    col = col * (1 - t) + sample(back, x, top) * t
    col = col * (1 - 0.72 * slot[..., None])
    return np.stack([x, y, z - 0.13], -1), col


def export(folder):
    os.makedirs(folder, exist_ok=True)
    from PIL import Image
    # rings bunch up nowhere special along u; round the shell, half of them sit on the toothed side
    nu, nv = 121, 97
    u = np.linspace(0.004, 0.996, nu)
    t = np.linspace(0, 1, nv)
    v = t - 0.030 * np.sin(4 * math.pi * t) / 2  # denser at the back and the mouth
    U, V = np.meshgrid(u, v, indexing="ij")
    p, _ = surface(U, V)
    e = 1e-3
    pu = surface(U + e, V)[0] - surface(U - e, V)[0]
    pv = surface(U, V + e)[0] - surface(U, V - e)[0]
    n = np.cross(pu, pv)
    n /= np.linalg.norm(n, axis=-1, keepdims=True) + 1e-12
    if (n * p).sum(-1).mean() < 0:
        n = -n
        flip = True
    else:
        flip = False
    # Blender's Z-up to Godot's Y-up
    conv = lambda a: np.stack([a[..., 0], a[..., 2], -a[..., 1]], -1)
    P, N = conv(p).reshape(-1, 3), conv(n).reshape(-1, 3)
    with open(f"{folder}/cowrie.obj", "w") as f:
        f.write("o cowrie\n")
        for a in P:
            f.write("v %.4f %.4f %.4f\n" % tuple(a))
        for a, b in zip(U.ravel(), V.ravel()):
            f.write("vt %.4f %.4f\n" % (a, 1 - b))
        for a in N:
            f.write("vn %.3f %.3f %.3f\n" % tuple(a))
        f.write("s 1\n")
        for i in range(nu - 1):
            for j in range(nv - 1):
                a, b, c, d = i * nv + j, (i + 1) * nv + j, (i + 1) * nv + j + 1, i * nv + j + 1
                q = (a, d, c, b) if flip else (a, b, c, d)
                for tri in ((q[0], q[1], q[2]), (q[0], q[2], q[3])):
                    f.write("f " + " ".join(f"{k + 1}/{k + 1}/{k + 1}" for k in tri) + "\n")
    S = 1024
    uu, vv = np.meshgrid((np.arange(S) + .5) / S, (np.arange(S) + .5) / S)
    _, c = surface(uu, vv)
    srgb = np.where(c <= 0.0031308, c * 12.92, 1.055 * np.clip(c, 0, 1) ** (1 / 2.4) - 0.055)
    Image.fromarray((np.clip(srgb, 0, 1) * 255).astype(np.uint8)).save(f"{folder}/cowrie.png")
    # polished everywhere but inside the mouth, which must not catch the light
    dull = np.where(c.mean(-1) < 0.10, 250, 66).astype(np.uint8)
    Image.fromarray(dull).resize((256, 256), Image.BILINEAR).save(f"{folder}/cowrie_rough.png")


if __name__ == "__main__":
    export("app/assets/shell")
