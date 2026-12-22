"""Stage 2, the body: head, neck, arms and hands, eyes, hair, and the skin map. Everything the clothes always hide is left off."""
from rig import *
from PIL import Image

def head_marks():
    c = [V[GROUPS[f'helper-{s}-eye'][0][0]:GROUPS[f'helper-{s}-eye'][0][1] + 1] for s in SIDES]; m = (c[0].mean(0) + c[1].mean(0)) / 2
    return float(m[2]), float(m[1])
EYE_Z, EYE_Y = head_marks(); HEAD_TOP = float(V[:BODY_N, 2].max())

def build():
    sh_head, arm = share(['head', 'neck_01']), share(UPPER + LOWER + HANDS); keep = np.zeros(len(V), bool)
    keep[:BODY_N] = ((sh_head > .15) | (arm > .45) | ((V[:, 2] > HEAD['clavicle_l'][2] - .05) & (np.abs(V[:, 0]) < .16)))[:BODY_N]
    ids, F, U = part('body', keep)
    P, F2, U2, ch = subdivide(V[ids], F, U, [WM[ids]] + [MORPH[k][ids] for k in MORPH])
    # the hands are an item too, left off when gloves cover them; both keep the normals of the whole so the join does not show
    t = new_mesh('t', P, F2); N = nor(t.data); bpy.data.objects.remove(t); inside = share(HANDS, ch[0]) > .90; hand = [all(inside[i] for i in f) for f in F2]; k0 = 0; at = []
    for f in F2: at.append(range(k0, k0 + len(f))); k0 += len(f)
    for name, want in (('Body', False), ('Hands', True)):
        fs = [i for i, h in enumerate(hand) if h == want]; use = np.unique([v for i in fs for v in F2[i]]); m = np.full(len(P), -1); m[use] = np.arange(len(use))
        save(name, P[use], [tuple(m[v] for v in F2[i]) for i in fs], ch[0][use], U2[[c for i in fs for c in at[i]]], morphs={k: a[use] for k, a in zip(MORPH, ch[1:])}, normals=N[use])
    # eyes: white, iris and pupil are drawn by angle from the line of sight, so they stay round and sharp
    vs, fs, uv, mo = [], [], [], {k: [] for k in MORPH}
    for s in SIDES:
        a, b = GROUPS[f'helper-{s}-eye'][0]; e = V[a:b + 1]; c = e.mean(0); r = (e.max(0) - e.min(0)).max() / 2 * .985; n0 = len(vs); seg, ring = 24, 14
        for j in range(ring + 1):
            t = math.pi * j / ring
            for i in range(seg):
                p = 2 * math.pi * i / seg; d = np.array((math.sin(t) * math.cos(p), -math.cos(t), math.sin(t) * math.sin(p))); vs.append(c + d * r); uv.append((t / math.pi, 0))
        fs += [(n0 + j * seg + i, n0 + (j + 1) * seg + i, n0 + (j + 1) * seg + (i + 1) % seg, n0 + j * seg + (i + 1) % seg) for j in range(ring) for i in range(seg)]
        for k in MORPH: mo[k] += [MORPH[k][a:b + 1].mean(0)] * ((ring + 1) * seg)
    save('Eyes', vs, fs, rigid(len(vs), 'head'), uv, morphs={k: np.array(v) for k, v in mo.items()})
    hair(sh_head)

def hairline(y): return np.interp(y - EYE_Y, [-.02, .010, .028, .042, .056, .070, .082, .110, .150], [.064, .066, .063, .052, .034, .013, -.006, -.034, -.070])
def hair(sh_head):
    """Two cuts, both grown out of the scalp: Hair_crop, short all over, and Hair_top, longer and textured on top with short sides."""
    ear = (np.abs(V[:, 0]) > .064) & (V[:, 2] < EYE_Z + .036) & (V[:, 1] - EYE_Y > .042) & (V[:, 1] - EYE_Y < .128)
    keep = np.zeros(len(V), bool); up = V[:, 2] - EYE_Z - hairline(V[:, 1]); eh = np.where(np.abs(V[:, 0]) > .055, (np.hypot((V[:, 1] - EYE_Y - .088) / .030, (V[:, 2] - EYE_Z + .005) / .042) - 1) * .034, 1); up = np.minimum(up, eh)      # and round the ear
    keep[:BODY_N] = ((sh_head > .7) & (up > -.016) & (V[:, 2] > EYE_Z - .105))[:BODY_N]
    ids, F, U = part('body', keep)
    P, F2, U2, ch = subdivide(V[ids], F, U, [WM[ids], up[ids]] + [MORPH[k][ids] for k in MORPH], level=2)
    ob = new_mesh('h', P, F2); N = nor(ob.data); edge = np.clip((ch[1][:, 0] + .002) / .034, 0, 1) ** .8; top = np.clip((P[:, 2] - EYE_Z - .055) / .05, 0, 1); from mathutils import noise
    nz = lambda f, k=0: np.array([noise.noise(Vector(p * f) + Vector((k, k, k))) for p in P])
    clump = nz(170) * .6 + nz(330, 3) * .4; m = dict(zip(MORPH, ch[2:])); shade = lambda c: np.column_stack([np.clip(.72 + .75 * c, .25, 1), np.zeros(len(P)), edge, np.ones(len(P))])
    save('Hair_crop', P + N * (-.003 + .0095 * edge + .0045 * top * edge + .0016 * clump * edge)[:, None], F2, ch[0], U2, col=shade(clump), morphs=m)
    lift = -.003 + .0065 * edge + edge * top ** 1.3 * (.022 + .010 * nz(38, 5)); c2 = nz(95, 1) * .7 + nz(210, 2) * .3
    save('Hair_top', P + N * (lift + .0055 * c2 * edge * (.25 + top))[:, None], F2, ch[0], U2, col=shade(c2), morphs=m)
    bpy.data.objects.remove(ob)

def skin_map(path, size=1024):
    """No skin colour here, only what every skin has: R light and dark, G redness, B brows and scalp hair, A beard. The game adds the tone."""
    pos = np.zeros((size, size, 3), np.float32); got = np.zeros((size, size), bool); sh = share(['head', 'neck_01']); arm = share(UPPER + LOWER + HANDS + ['spine_03', 'clavicle_l', 'clavicle_r'])
    for g, f, t in FACES:
        if g != 'body' or not all(sh[i] > .02 or arm[i] > .2 for i in f): continue
        for tri in ((0, 1, 2), (0, 2, 3))[:len(f) - 2]:
            q = UVS[[t[k] for k in tri]] * (size, -size) + (0, size); p3 = V[[f[k] for k in tri]]
            x0, y0 = np.maximum(np.floor(q.min(0)).astype(int) - 2, 0); x1, y1 = np.minimum(np.ceil(q.max(0)).astype(int) + 3, size)
            gx, gy = np.meshgrid(np.arange(x0, x1) + .5, np.arange(y0, y1) + .5); (ax, ay), (bx, by), (cx, cy) = q; den = (by - cy) * (ax - cx) + (cx - bx) * (ay - cy)
            if abs(den) < 1e-9 or gx.size == 0: continue
            l1 = ((by - cy) * (gx - cx) + (cx - bx) * (gy - cy)) / den; l2 = ((cy - ay) * (gx - cx) + (ax - cx) * (gy - cy)) / den; l3 = 1 - l1 - l2; e = -.02
            m = (np.minimum(np.minimum(l1, l2), l3) > e) | ((np.minimum(np.minimum(l1, l2), l3) > -.25) & ~got[y0:y1, x0:x1])
            pos[y0:y1, x0:x1][m] = (l1[..., None] * p3[0] + l2[..., None] * p3[1] + l3[..., None] * p3[2])[m]; got[y0:y1, x0:x1] |= m
    X, Y, Z = np.abs(pos[..., 0]), pos[..., 1] - EYE_Y, pos[..., 2] - EYE_Z; r = np.random.default_rng(7)
    def noise(n): return np.asarray(Image.fromarray((r.random((n, n)) * 255).astype(np.uint8)).resize((size, size), Image.BICUBIC), np.float32) / 255 - .5
    n1, n2, n3 = noise(24), noise(128), noise(512); step = lambda a, b, x: (lambda t: t * t * (3 - 2 * t))(np.clip((x - a) / (b - a), 0, 1))
    mask = lambda n: np.asarray(Image.open(DATA + f'textures/mpfb_{n}.jpg').convert('L').resize((size, size)), np.float32) / 255
    front = step(.05, .02, Y); lips = mask('lips'); headm = step(-.15, -.12, Z)
    mid = .0185 + .006 * step(.012, .034, X) - .010 * step(.036, .056, X)
    brow = .80 * step(.0052, .0016, np.abs(Z - mid) + n2 * .003 + n3 * .002) * step(.010, .016, X) * step(.060, .050, X) * step(.045, .02, Y)
    scalp = step(-.011, .010, Z - hairline(pos[..., 1]) + n3 * .003) * step(-.12, -.09, Z) * (1 - ((X > .064) & (Z < .036) & (Y > .042) & (Y < .128)))
    beard = step(-.038, -.060, Z + .25 * np.maximum(0, .05 - X)) * step(.088, .062, Y) * step(-.128, -.105, Z); tache = step(.011, .005, np.abs(Z + .052)) * step(.032, .022, X) * front
    beard = np.clip(np.maximum(beard, tache), 0, 1) * (1 - lips) * (.75 + .5 * n3 + .25 * n2)
    cheek = np.exp(-((X - .042) ** 2 + (Z + .035) ** 2) / .0005) * front; nose = np.exp(-(X ** 2 / .0002 + (Z + .034) ** 2 / .0002)) * front
    socket = np.exp(-((X - .032) ** 2 / .0004 + (Z - .002) ** 2 / .00016)) * front; nail = mask('fingernails')
    light = (.80 + .10 * n1 + .05 * n2 + .05 * n3) * (1 - .22 * socket) * (1 - .22 * lips) * (1 + .16 * nail)
    red = .12 + .35 * cheek + .30 * nose + .30 * mask('ears') + .34 * lips + .10 * nail + .10 * n1 * headm
    out = np.stack([light, red, np.maximum(brow * (.95 + .4 * n3), scalp), beard], -1); out[~got] = (.8, .12, 0, 0)
    Image.fromarray((np.clip(out, 0, 1) * 255).astype(np.uint8), 'RGBA').save(path)

if __name__ == '__main__': fresh(); build(); skin_map(WORK + '/skin.png')
