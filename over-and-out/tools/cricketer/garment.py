"""Stage 3b: turns the draped cloth into finished garments: finer grid, turned hems, a collar, and the maps the game colours by."""
from rig import *
from clothes import *

def raw(n):
    z = np.load(f'{WORK}/raw_{n}.npz', allow_pickle=True); return z, [tuple(int(i) for i in f) for f in z['f']]
def finer(P, F, W, chans, soft=0, reach=8):
    if soft:                                                 # the simulator ruffles free edges; press them, most at the edge and not at all a hand's width in
        e, d = adjacency(F, len(P)); k = np.zeros(len(P)); L = [l for l in boundary(F) if len(l) > 8 and np.mean([P[i][2] for i in l]) < CLAV - .02]
        for l in L:
            for i in l: k[i] = 1
        for _ in range(reach): s = k.copy(); np.maximum.at(s, e[:, 0], k[e[:, 1]] - 1 / reach); np.maximum.at(s, e[:, 1], k[e[:, 0]] - 1 / reach); k = s
        ring = {}
        for l in L:
            for a, i in enumerate(l): ring[i] = (l[a - 1], l[(a + 1) % len(l)])
        for _ in range(soft):
            Q = relax(P, e, d, 1, .5)
            for i, (a, b) in ring.items(): Q[i] = P[i] * .5 + (P[a] + P[b]) * .25      # an edge is smoothed along itself, so it does not shrink back
            P = P + (Q - P) * k[:, None]
    P2, F2, _, ch = subdivide(P, F, None, [W] + chans, 1); return P2, F2, trim(ch[0], 6), ch[1:]
def shell(P, F, pal=None):
    n = len(P); return n

def calm(P, F, w, n):
    """Softer creases where w is 1: under the name and number."""
    e, d = adjacency(F, len(P))
    for _ in range(n): P = P + (relax(P, e, d, 1, .5) - P) * w[:, None]
    return P
def collar(P, F, W, th):
    """A soft fold-down collar, open at the throat, grown from the neck edge."""
    loops = sorted(boundary(F), key=lambda l: -np.mean([P[i][2] for i in l])); l = loops[0]; p = P[l]; c = p.mean(0); a = np.arctan2(p[:, 0] - c[0], -(p[:, 1] - c[1])); o = np.argsort(a); a, p = a[o], p[o]; w = W[l][o]
    T = np.linspace(-math.pi, math.pi, 97)[:-1]; per = lambda x: np.stack([np.interp(T, np.concatenate([a - 2 * math.pi, a, a + 2 * math.pi]), np.tile(x[:, k], 3)) for k in range(x.shape[1])], 1)
    p, w = per(p), per(w); ker = np.array([1, 2, 3, 2, 1]) / 9; sm = lambda x: np.stack([np.convolve(np.pad(x[:, k], 2, 'wrap'), ker, 'valid') for k in range(x.shape[1])], 1); p = sm(sm(p)); w = sm(w)
    neck = np.array((c[0], c[1], 0)); out = np.column_stack([np.sin(T), -np.cos(T), 0 * T]); front = np.exp(-(T / .55) ** 2); gap = np.exp(-(T / .20) ** 2)
    rows = []
    for dz, r, thr in ((-.006, .0012, 0), (.004, -.002, 0), (.012, -.006, 0), (.017, -.007, 0), (.0195, -.004, 0), (.018, -.0005, 0), (.010, .0035, 1), (.000, .0075, 1), (-.010, .0115, 1), (-.0105, .0098, 1), (.000, .0056, 1), (.009, .0018, 1)):
        q = p + out * r + np.array((0, 0, 1)) * (dz * (1 - .30 * front) - (.012 * front if thr else 0))[:, None]; q[:, 2] -= .016 * gap; rows.append(q)
    n = len(T); G = [(j * n + i, (j + 1) * n + i, (j + 1) * n + (i + 1) % n, j * n + (i + 1) % n) for j in range(len(rows) - 1) for i in range(n)]
    return np.vstack(rows), G, np.vstack([w] * len(rows))

def shirt():
    z, F = raw('shirt'); P, F, W, (u, bk, zz, fl, th) = finer(z['q'], F, z['w'], [z['u'], z['back'], z['z'], z['fields'], np.column_stack([np.sin(z['th']), np.cos(z['th'])])], 14)
    front = th[:, 1] > 0; bz = lambda x, a, b: np.clip((x - a) / (b - a), 0, 1)
    P = calm(P, F, np.where(front, 0, bz(zz[:, 0], 1.00, 1.08) * bz(np.abs(bk[:, 0]), .21, .15)) + np.where(front, bz(zz[:, 0], 1.18, 1.23) * bz(np.abs(u[:, 0]), .16, .11), 0), 26); uv_f = np.column_stack([u[:, 0], zz[:, 0]]); uv_b = np.column_stack([bk[:, 0] + 2, zz[:, 0]]); n0 = len(P)
    kc = collar(P, F, W, th); l = sorted(boundary(F), key=lambda l: -np.mean([P[i][2] for i in l]))[0]; c = P[l].mean(0); P[l] += (c - P[l]) * (.10, .10, 0) - (0, 0, .012)      # the neck edge is tucked under the collar
    P, F, W, idx, _ = hemmed(P, F, W, np.arange(n0), np.arange(n0)); idx = idx.astype(int); uv_f, uv_b, fl, front, sth = uv_f[idx], uv_b[idx], fl[idx], th[idx, 1], th[idx, 0]
    # a face is drawn wholly from the front map or wholly from the back one; near the side seam the angle is worked out again on its own side
    ang = np.arctan2(sth, front); U, U2 = [], []
    for f in F:
        fr = np.mean([front[i] for i in f]) > 0
        for i in f:
            a = ang[i]; x = a * .172 if fr else ((a - math.pi if a > 0 else a + math.pi) * .172 + 2); U.append((x, uv_f[i, 1])); U2.append(fl[i])
    cp, cf, cw = kc; n = len(P); F = list(F) + [tuple(n + i for i in f) for f in cf]; U += [(4.0, 0)] * (4 * len(cf)); U2 += [(.3, .3)] * (4 * len(cf)); P = np.vstack([P, cp]); W = np.vstack([W, cw]); save_out('Shirt', P, F, W, U, U2)
def trousers():
    z, F = raw('trousers'); P, F, W, (u, zz, fl) = finer(z['q'], F, z['w'], [z['u'], z['z'], z['fields']], 110, 14); n0 = len(P)
    for s in SIDES:                                          # the last hand's width hangs as a round, level cuff over the shoe
        A = HEAD['foot_' + s]; m = (P[:, 0] > 0) == (s == 'l'); low = P[m, 2].min(); level = float(np.median(P[m, 2][P[m, 2] < low + .03])); k = np.clip((ANK + .085 - P[:, 2]) / .085, 0, 1) ** 1.2 * .88 * m
        r = P[:, :2] - (A[:2] + (0, -.012)); L = np.linalg.norm(r, axis=1); P[:, :2] = A[:2] + (0, -.012) + r * (1 + k * (.070 / np.maximum(L, .01) - 1))[:, None]
        for l in boundary(F):
            if len(l) > 8 and np.mean([P[i, 2] for i in l]) < ANK + .1 and m[l[0]]: P[l, 2] = ANK - .040 + .20 * (P[l, 2] - np.mean(P[l, 2]))
    e_, d_ = adjacency(F, n0); P = calm(P, F, np.clip((ANK + .06 - P[:, 2]) / .05, 0, 1) * (np.bincount([i for l in boundary(F) for i in l], minlength=n0) == 0), 12)
    P, F, W, idx, _ = hemmed(P, F, W, np.arange(n0), np.arange(n0)); idx = idx.astype(int); save_out('Trousers', P, F, W, np.column_stack([u[idx, 0], zz[idx, 0]]), fl[idx])
def save_out(name, P, F, W, uv, uv2):
    me = new_mesh('t', P, F); bm = bmesh.new(); bm.from_mesh(me.data); bm.normal_update(); v = sum((f.calc_center_median() - Vector((f.calc_center_median().x * .8, MID_Y, f.calc_center_median().z))).dot(f.normal) * f.calc_area() for f in bm.faces); print(name, 'outward', v > 0); bm.free(); bpy.data.objects.remove(me)
    if v < 0:
        lo, k = [], 0
        uv, uv2 = np.asarray(uv), np.asarray(uv2); corner = len(uv) != len(P); order = []
        for f in F: order += list(range(k + len(f) - 1, k - 1, -1)); k += len(f)
        F = [f[::-1] for f in F]
        if corner: uv, uv2 = uv[order], uv2[order]
    mo = cloth_morphs(P)
    if name == 'Trousers':                                   # strapped: the lower leg gathered in under the pads
        d = np.zeros_like(P)
        for s in SIDES:
            K, A, T = (HEAD[b + s] for b in ('calf_', 'foot_', 'thigh_')); z = P[:, 2]; m = (P[:, 0] > 0) == (s == 'l'); c = np.where((z < K[2])[:, None], A + (K - A) * ((z - A[2]) / (K[2] - A[2]))[:, None], K + (T - K) * ((z - K[2]) / (T[2] - K[2]))[:, None])
            r = (P - c)[:, :2]; L = np.linalg.norm(r, axis=1); most = np.interp(z, [A[2], A[2] + .10, A[2] + .26, K[2], K[2] + .2], [.060, .066, .076, .078, .088]); hug = most + (L - most) * .22; k = np.where(L > most, np.interp(z, [A[2] - .01, A[2] + .03, K[2] + .02, K[2] + .20], [.3, 1, 1, 0]), 0); d[m, :2] = (r * ((hug / np.maximum(L, 1e-6) - 1) * k)[:, None])[m]
        mo['strapped'] = d
    save(name, P, F, W, uv, uv2, morphs=mo)
if __name__ == '__main__': fresh(); shirt(); trousers()
