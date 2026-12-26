"""One money cowrie, as a formula. Blender renders it for the title and icon; the game throws the mesh.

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


def value_noise(x, y, seed, cells=64):
    g = np.random.default_rng(seed).random((cells, cells))
    xi, yi = np.floor(x).astype(int), np.floor(y).astype(int)
    fx, fy = x - xi, y - yi
    fx, fy = fx * fx * (3 - 2 * fx), fy * fy * (3 - 2 * fy)
    a, b = g[yi % cells, xi % cells], g[yi % cells, (xi + 1) % cells]
    c, d = g[(yi + 1) % cells, xi % cells], g[(yi + 1) % cells, (xi + 1) % cells]
    return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy


def surface(u, v):
    """u, v in 0..1 (arrays). Returns positions (..., 3) and linear colours (..., 3)."""
    U, V = u * math.pi, v * 2 * math.pi
    x = -np.cos(U)
    r = np.sin(U) ** 0.86
    wide = 0.64 * (1 - 0.15 * x)
    y = np.cos(V) * r * wide
    z = np.sin(V) * r
    z = np.where(z > 0, z * 0.60, -0.34 * np.tanh(np.maximum(-z, 0) * 1.32))
    under = smoothstep(0.02, -0.12, z)
    yc = 0.05 * np.sin(x * 2.0) - 0.01
    d = y - yc
    side = np.sign(d)
    taper = smoothstep(1.0, 0.86, np.abs(x))
    teeth = 0.5 + 0.5 * np.cos((x + 0.02 * np.sin(x * 11)) * 2 * math.pi * 7.5 + side * 0.9)
    teeth = teeth ** 0.8
    # the mouth: a dark slot whose edge the teeth bite into
    half = (0.105 + 0.030 * x) * (1 - 0.52 * teeth)
    slot = smoothstep(half + 0.022, half - 0.022, np.abs(d)) * taper * under
    reach = 0.30 + 0.03 * np.sin(x * 4 + side)
    band = smoothstep(reach, 0.10, np.abs(d)) * taper * under
    lip = np.exp(-((np.abs(d) - 0.17) / 0.11) ** 2) * taper * under
    z = z - lip * 0.030 + slot * 0.20 + band * (1 - teeth) * 0.035

    def mix(a, b, t):
        return a * (1 - t[..., None]) + np.array(b) * t[..., None]

    col = np.ones(x.shape + (3,)) * np.array((0.86, 0.74, 0.56))
    col = mix(col, (0.93, 0.85, 0.71), under * 0.85)
    # honey-brown speckles on the back
    top = smoothstep(-0.02, 0.16, z)
    col = mix(col, (0.84, 0.66, 0.42), top * 0.55 * value_noise(x * 3 + 9, y * 3 + 9, 3))
    n = value_noise(x * 8.5 + 20, y * 8.5 + 20, 5) * 0.72 + value_noise(x * 19 + 40, y * 19 + 40, 6) * 0.28
    spots = smoothstep(0.585, 0.66, n) * top
    col = mix(col, (0.30, 0.105, 0.028), spots * 0.82)
    # mouth colours
    col = mix(col, (0.50, 0.31, 0.17), band * (1 - teeth) * 0.62)
    col = mix(col, (0.97, 0.92, 0.82), band * teeth * 0.7)
    col = mix(col, (0.035, 0.011, 0.006), slot)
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


if __name__ == "__main__":
    export("app/assets/shell")
