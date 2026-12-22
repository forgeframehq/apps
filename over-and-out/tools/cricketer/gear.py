"""Stage 4, the gear. Each item is modelled on its own, to real measurements, and worn on the shared skeleton:
helmet, cap and hat turn with the head; pads strap to the shin and stay with it, so a bent thigh leaves the top flap standing; gloves follow every finger; shoes the foot.
All designs are ours. Points carry a palette number, not a colour (see PAL), so any team can have any colours.
"""
from rig import *
from body import EYE_Z, EYE_Y, HEAD_TOP
import sys
MAIN, TRIM, PAD, STRAP, STEEL, DARK, GLOVE, PALM, SHOE, SOLE, ACCENT, GRIP, CAP = range(13)
smooth = lambda a, b, x: (lambda t: t * t * (3 - 2 * t))(np.clip((np.asarray(x, float) - a) / (b - a), 0, 1))

class Item:
    """Collects surfaces into one mesh."""
    def __init__(s): s.v, s.f, s.w, s.pal = [], [], [], []
    def add(s, pts, faces, pal, w):
        n = len(s.v); s.v += [np.asarray(p, float) for p in pts]; s.f += [tuple(n + i for i in f) for f in faces]; s.pal += [pal] * len(pts) if np.isscalar(pal) else list(pal)
        w = np.asarray(w); s.w += [w] * len(pts) if w.ndim == 1 else list(w)
    def grid(s, rows, pal, w, close=False, flip=False):
        r, c = len(rows), len(rows[0]); q = range(c if close else c - 1); F = [(j * c + i, (j + 1) * c + i, (j + 1) * c + (i + 1) % c, j * c + (i + 1) % c) for j in range(r - 1) for i in q]
        s.add([p for a in rows for p in a], [f[::-1] for f in F] if flip else F, pal, w)
    def tube(s, pts, rad, pal, w, n=10, flat=1.0, up=None, loop=False, cap=True):
        """A round or flattened bar along pts. rad may vary along it; up says which way the flat side faces."""
        pts = [np.asarray(p, float) for p in pts]; m = len(pts); rad = np.broadcast_to(rad, m); rows, u = [], None
        for i, p in enumerate(pts):
            d = pts[(i + 1) % m if loop else min(i + 1, m - 1)] - pts[(i - 1) % m if loop else max(i - 1, 0)]; d /= np.linalg.norm(d)
            k = np.asarray(up[i] if np.ndim(up) == 2 else up, float) if up is not None else (u if u is not None else np.cross(d, (0.3, .5, .8))); u = k - d * (k @ d); u /= np.linalg.norm(u); x = np.cross(d, u)
            rows.append([p + (u * math.sin(a) * flat + x * math.cos(a)) * rad[i] for a in np.linspace(0, 2 * math.pi, n, endpoint=False)])
        if loop: rows.append(rows[0])
        elif cap:                                            # rounded ends
            for e, o in ((0, 1), (-1, -2)):
                d = pts[e] - pts[o]; d /= np.linalg.norm(d); c = pts[e]; r = rad[e]; ex = []
                for a in (.5, 1.0, 1.45): ex.append([c + (q - c) * math.cos(a) + d * r * min(1, flat * 1.2) * math.sin(a) * .8 for q in rows[e]])
                rows = ex[::-1] + rows if e == 0 else rows + ex
        W = w if np.ndim(w) == 1 else np.repeat(w if loop or not cap else np.vstack([w[:1]] * 3 + [w] + [w[-1:]] * 3), n, 0)
        s.grid(rows, pal, W, close=True)
    def done(s, name, morphs=None, fields=None):
        P = np.array(s.v); bm = bmesh.new(); vs = [bm.verts.new(p) for p in P]; bm.verts.index_update()
        for f in s.f:
            f = tuple(dict.fromkeys(f))
            if len(f) > 2:
                try: bm.faces.new([vs[i] for i in f])
                except ValueError: pass
        bmesh.ops.recalc_face_normals(bm, faces=bm.faces[:]); F = [tuple(v.index for v in f.verts) for f in bm.faces]; bm.free()
        col = np.column_stack([np.ones(len(P)), np.array(s.pal) / 15.0, np.zeros(len(P)), np.ones(len(P))]); save(name, P, F, np.array(s.w), uv=fields, col=col, morphs=morphs)
one = lambda b: rigid(1, b)[0]

# ---------------------------------------------------------------- on the head
_sk = V[:BODY_N][(share(['head'])[:BODY_N] > .9) & (V[:BODY_N, 2] > EYE_Z + .02) & (np.abs(V[:BODY_N, 0]) < .083)]
C = np.array((0, (_sk[:, 1].max() + _sk[:, 1].min()) / 2, EYE_Z + .035)); RX, RY, RZ = .080, (_sk[:, 1].max() - _sk[:, 1].min()) / 2, HEAD_TOP - EYE_Z - .035
H = one('head')
def shell(t, lam, g, tuck=.19, sq=.86):
    """A point on a head-shaped shell g metres outside the skull; t runs round from the face, lam runs from the crown down."""
    down = lam > math.pi / 2; r = 1 - tuck * ((lam - math.pi / 2) ** 2) * (.4 + .6 * max(0, -math.cos(t))) if down else math.sin(lam) ** sq
    z = -(lam - math.pi / 2) * (RZ + g) if down else math.cos(lam) * (RZ + g)
    return C + np.array(((RX + g) * r * math.sin(t), -(RY + g) * r * math.cos(t), z))
def lam_at(z, g): h = z - C[2]; return math.acos(min(1, h / (RZ + g))) if h > 0 else math.pi / 2 - h / (RZ + g)
wrap = lambda t: abs((t + math.pi) % (2 * math.pi) - math.pi)

def helmet():
    it = Item(); n, m = 96, 40; T = np.linspace(0, 2 * math.pi, n, endpoint=False); G = .024
    def rim(t):                                              # over the brow, down in front of the ear, round under it and along the nape
        a = math.degrees(wrap(t)); return EYE_Z + .046 - .012 * float(smooth(20, 55, a)) - .100 * float(smooth(56, 76, a)) - .016 * float(smooth(100, 170, a)) + .012 * float(smooth(84, 118, a)) * float(1 - smooth(118, 150, a))
    def out(t, j, g):
        e = lam_at(rim(t), g); lam = e * j / m; a = wrap(t); x = abs(shell(t, lam, g)[0]); up = lam < math.pi * .62
        ridge = .0030 * float(1 - smooth(.020, .026, x)) * float(smooth(.05, .25, lam)) if up else 0          # raised strip over the crown
        brow = .0035 * float(smooth(.86, .90, j / m))              # thicker lip round the edge
        return shell(t, lam, g + ridge + brow)
    rows = [[out(t, j, G) for t in T] for j in range(1, m + 1)]; top = out(0, 0, G) + (0, 0, .0030); rows = [[top] * n] + rows
    vent = lambda i, j: 7 <= j <= 17 and any(abs(wrap(T[i]) - c) < .055 for c in (.78, 1.13, 1.98, 2.33))
    for j in range(8, 18):                                   # air slots, pressed in
        for i in range(n):
            if vent(i, j): rows[j][i] = shell(T[i], lam_at(rim(T[i]), G) * j / m, G - .007)
    it.grid(rows, MAIN, H, close=True)
    for c in (.78, 1.13, 1.98, 2.33):
        for sg in (-1, 1): it.grid([[shell(sg * (c + d), lam_at(rim(c), G) * j / m, G - .0055) for d in np.linspace(-.075, .075, 5)] for j in np.linspace(7.2, 17.8, 12)], DARK, H)
    inner = [[shell(t, lam_at(rim(t), G) * j / 12, G - .011) for t in T] for j in range(0, 13)]
    it.grid(inner, DARK, H, close=True, flip=True); it.grid([rows[-1], [(a + b) / 2 - (0, 0, .002) for a, b in zip(rows[-1], inner[-1])], inner[-1]], DARK, H, close=True)
    it.tube([shell(t, lam_at(rim(t), G), G + .0022) for t in T], .0032, TRIM, H, n=8, loop=True)
    # peak: springs from the brow, dips a little, thin at the lip
    A = np.linspace(-1.08, 1.08, 41); top_, bot = [], []
    for k in np.linspace(0, 1, 12):
        r1, r2 = [], []
        for a in A:
            b = shell(a, lam_at(rim(a) + .006, G), G + .001); e = max(0, 1 - (abs(a) / 1.09) ** 2.6); L = .060 * e ** .55; d = np.array((math.sin(a) * .45, -1.0, 0)); d /= np.linalg.norm(d)
            p = b + d * L * k + np.array((0, 0, -.004 - .016 * k ** 1.3 * e - .10 * L * k)); th = .0036 * (1 - .55 * k ** 3); r1.append(p + (0, 0, th)); r2.append(p - (0, 0, th))
        top_.append(r1); bot.append(r2)
    it.grid(top_, MAIN, H); it.grid(bot, DARK, H, flip=True); it.grid([top_[-1], [(a + b) / 2 + np.array((0, -.0022, 0)) for a, b in zip(top_[-1], bot[-1])], bot[-1]], MAIN, H)
    # grille: four bars that sweep round from the temple, two uprights, a frame each side
    sw, sy = RX + G + .0065, C[1] - .012
    def bar(z0, reach, a): k = abs(math.sin(a)); return np.array((sw * math.sin(a) ** 1 , sy - reach * math.cos(a) ** .82, z0 + (EYE_Z - .040 - z0) * .42 * k ** 5))
    bars = [(EYE_Z - .026, .128), (EYE_Z - .050, .134), (EYE_Z - .074, .135), (EYE_Z - .098, .130), (EYE_Z - .120, .118)]
    for z0, r in bars: it.tube([bar(z0, r, a) for a in np.linspace(-1.5, 1.5, 49)], .0024, STEEL, H, n=8)
    for x in (-.036, .036): it.tube([bar(z0, r + .001, math.asin(x / sw)) for z0, r in bars], .0024, STEEL, H, n=8)
    for a in (-1.36, 1.36, -1.47, 1.47): it.tube([bar(z0, r, a) for z0, r in bars], .0030, STEEL, H, n=8)
    for sg in (-1, 1):                                       # screws that hold it
        for z in (EYE_Z - .034, EYE_Z - .052): p = np.array((sg * (sw - .004), sy + .010, z)); it.tube([p, p + (sg * .006, 0, 0)], .0055, STEEL, H, n=12)
    # chin strap, laid on the jaw
    tr = BVHTree.FromPolygons([tuple(p) for p in V[:BODY_N]], [f for g, f, _ in FACES if g == 'body']); o = np.array((0, EYE_Y + .030, EYE_Z - .055)); pts = []
    for b in np.linspace(-1.75, 1.75, 41):
        d = np.array((math.sin(b), -.18 * math.cos(b), -math.cos(b))); d /= np.linalg.norm(d); h = tr.ray_cast(Vector(o + d * .3), Vector(-d)); pts.append(np.array(h[0]) + d * .0035)
    pts = np.array(pts); pts[1:-1] = (pts[:-2] + 2 * pts[1:-1] + pts[2:]) / 4; it.tube(pts, .0075, DARK, H, n=8, flat=.22, up=pts - o)
    # a small round badge above the peak, left plain
    b = [[shell(r * math.cos(a) / .11, 1.13 + r * math.sin(a) / .11, G + .0045 - .0008 * (r > .012)) for a in np.linspace(0, 2 * math.pi, 28, endpoint=False)] for r in (0, .006, .012, .0135)]; it.grid(b, TRIM, H, close=True)
    it.done('Helmet')

def cap():
    it = Item(); n, m = 72, 18; T = np.linspace(0, 2 * math.pi, n, endpoint=False); G = .011; rim = lambda t: EYE_Z + .046 - .022 * float(smooth(60, 150, math.degrees(wrap(t))))
    seam = lambda t: .0009 * math.exp(-((((t / (math.pi / 3)) + .5) % 1 - .5) / .035) ** 2)
    for g, pal, fl in ((G, CAP, False), (G - .003, DARK, True)): it.grid([[shell(t, lam_at(rim(t), g) * j / m, g + (.004 * math.sin(math.pi * min(1, j / m * 1.05)) + seam(t) if not fl else 0), sq=.80) for t in T] for j in range(m + 1)], pal, H, close=True, flip=fl)
    it.tube([shell(0, .06, G + .004) + (0, 0, z) for z in (0, .003)], .007, TRIM, H, n=12)
    A = np.linspace(-1.22, 1.22, 37); rows = {1: [], -1: []}
    for k in np.linspace(0, 1, 12):
        for sg in rows:
            r = []
            for a in A:
                b = shell(a, lam_at(rim(a) + .001, G), G + .001); e = max(0, 1 - (abs(a) / 1.23) ** 2.6); L = .072 * e ** .6; p = b + np.array((math.sin(a) * .25 * L * k, -L * k, -.020 * k ** 1.4 * e - .020 * (b[0] / .085) ** 2 * k)); r.append(p + (0, 0, sg * .0016))
            rows[sg].append(r)
    it.grid(rows[1], CAP, H); it.grid(rows[-1], DARK, H, flip=True); it.grid([rows[1][-1], rows[-1][-1]], TRIM, H); it.done('Cap')

def hat():
    """The umpire's hat: a pinched crown and a wide brim."""
    it = Item(); n = 80; T = np.linspace(0, 2 * math.pi, n, endpoint=False); G = .013; z0 = EYE_Z + .050
    rows = []
    for j in range(17):
        lam = lam_at(z0, G) * j / 16; rows.append([shell(t, lam, G, sq=.62) + np.array((0, 0, .012 - .020 * math.exp(-(shell(t, lam, G)[0] / .022) ** 2) * (lam < 1.0) * math.cos(min(1, lam) * 1.5)))for t in T])
    brim = lambda out, dz: [np.array((C[0] + (RX + G + out) * math.sin(t), C[1] - (RY + G + out) * math.cos(t), z0 + dz - .014 * (out / .07) ** 2 * math.cos(2 * t) * -1)) for t in T]
    it.grid(rows + [brim(o, d) for o, d in ((.004, .001), (.020, -.004), (.045, -.008), (.066, -.007), (.072, -.005))], CAP, H, close=True); it.grid([brim(o, d) for o, d in ((.072, -.005), (.071, -.009), (.045, -.011), (.020, -.008), (-.004, -.002))], CAP, H, close=True)
    it.grid([[shell(t, lam_at(z, G), G + .0018, sq=.62) + (0, 0, .012 * (z > z0 + .01) * 0) for t in T] for z in (z0 + .024, z0 + .002)], TRIM, H, close=True); it.done('Hat')

# ---------------------------------------------------------------- pads
def pads():
    from clothes import cloth_morphs
    it = Item()
    for s in SIDES:
        sg = 1 if s == 'l' else -1; K, A, T = (HEAD[b + s] for b in ('calf_', 'foot_', 'thigh_')); z0, z1 = A[2] - .012, K[2] + .140; nu, nv = 57, 74
        axis = lambda z: A + (K - A) * ((z - A[2]) / (K[2] - A[2])) if z < K[2] else K + (T - K) * ((z - K[2]) / (T[2] - K[2]))
        rin = lambda z: float(np.interp(z, [z0, A[2] + .10, A[2] + .26, K[2], z1], [.076, .079, .086, .088, .098]))
        def flap(u, z, d):                                   # above the knee the pad is a board that carries straight on up from the shin: it stands in front of the thigh and never wraps it
            c = K + (axis(z) - K) * np.array((.6, .3, 1)); return np.array((c[0] + sg * u * (.092 - .10 * max(0, z - K[2] - .07)), c[1] - rin(K[2]) + .002 - d + .030 * u * u, z))
        def at(u, z, d): c = axis(z); a = u; r = rin(z) + d; return np.array((c[0] + sg * math.sin(a) * r, c[1] - math.cos(a) * r - .004, z))
        U = np.linspace(-1, 1, nu); fr, bk, wt = [], [], []
        for zq in np.linspace(0, 1, nv):
            end = min(1, zq / .055, (1 - zq) / .050); rnd = math.sqrt(max(0, 1 - (1 - end) ** 2)); z = z0 + (z1 - z0) * zq; h = z - K[2]
            wide = float(np.interp(h, [z0 - K[2], -.20, -.05, .02, .20], [.92, 1.08, 1.14, 1.12, 1.00])); r1, r2 = [], []
            knee = float(smooth(-.085, -.070, h) * (1 - smooth(.062, .076, h)))
            for u in U:
                ed = max(0, 1 - ((abs(u) - .93) / .07) ** 2) ** .5 if abs(u) > .93 else 1
                shin = abs(math.sin((u * .5 + .5) * 7 * math.pi)) ** .42; roll = abs(math.sin((h + .070) / .132 * 3 * math.pi)) ** .45; wing = abs(math.sin((u * .5 + .5) * 5 * math.pi)) ** .42 if h > 0 else shin
                d = .010 + (.011 * (shin if h < 0 else wing)) * (1 - knee) + knee * (.013 + .009 * roll) * (1 - .35 * u * u); a = u * wide * (1 - .13 * (1 - rnd)) + .10
                q = float(smooth(-.05, .125, h)); uu = u * (1 - .10 * (1 - rnd))
                r1.append(at(a, z, .002 + d * ed * max(.12, rnd)) * (1 - q) + flap(uu, z, .002 + d * ed * max(.12, rnd)) * q); r2.append(at(a, z, .0) * (1 - q) + flap(uu, z, 0) * q)
            fr.append(r1); bk.append(r2); w = one('calf_' + s); f = float(smooth(.03, 0, z - z0)) * .25; wt += [w * (1 - f) + one('foot_' + s) * f] * nu
        W = np.array(wt); it.grid(fr, PAD, W); it.grid(bk, STRAP, W, flip=True)
        rim = [(j, 0) for j in range(nv)] + [(nv - 1, i) for i in range(1, nu)] + [(j, nu - 1) for j in range(nv - 2, -1, -1)] + [(0, i) for i in range(nu - 2, 0, -1)]      # the bound edge
        it.tube([(fr[j][i] * .45 + bk[j][i] * .55) for j, i in rim], .0042, TRIM, np.array([W[j * nu + i] for j, i in rim] + [W[0]]), n=8, loop=True)
        for h, wd in ((-.055, .019), (-.190, .019), (-.315, .018)):                                      # straps right round the back, with a buckle
            z = K[2] + h; a0 = 1.02; pts = [at(a, z + .010 * math.sin(a) * 0, .0035 - .006 * smooth(1.2, 2.2, wrap(a))) for a in np.linspace(a0, 2 * math.pi - a0 + .2, 40)]; up = [p - axis(z) for p in pts]
            it.tube(pts, wd, STRAP, one('calf_' + s), n=12, flat=.16, up=up)
            it.tube([at(a, z, .0065) for a in np.linspace(1.42, 1.62, 6)], wd * 1.12, DARK, one('calf_' + s), n=12, flat=.13, up=[at(a, z, 1) - at(a, z, 0) for a in np.linspace(1.42, 1.62, 6)])
    P = np.array(it.v); it.done('Pads', morphs=cloth_morphs(P))

# ---------------------------------------------------------------- hands
BACK, ACROSS = {}, {}
for _s in SIDES:
    h = HEAD['hand_' + _s]; a, b = HEAD['index_01_' + _s] - h, HEAD['pinky_01_' + _s] - h; n_ = np.cross(a, b); n_ /= np.linalg.norm(n_); d = HEAD['middle_01_' + _s] - h; cu = TAIL['middle_03_' + _s] - HEAD['middle_01_' + _s]
    BACK[_s] = -n_ if n_ @ (cu - d * (cu @ d) / (d @ d)) > 0 else n_; ACROSS[_s] = (HEAD['index_01_' + _s] - HEAD['pinky_01_' + _s]) / np.linalg.norm(HEAD['index_01_' + _s] - HEAD['pinky_01_' + _s])

def hand_skin(it, cuff, grow, fgrow, back_pal, palm_pal):
    low = share(LOWER); keep = np.zeros(len(V), bool)
    for s in SIDES: keep |= ((share(HANDS) > .5) | ((low > .4) & (along(V, 'lowerarm_' + s) > 1 - cuff))) & ((V[:, 0] > 0) == (s == 'l'))
    keep[BODY_N:] = False; ids, F, _ = part('body', keep); P, F, _, (W,) = subdivide(V[ids], F, None, [WM[ids]], 1); from clothes import relax, adjacency, boundary
    e, d = adjacency(F, len(P)); hold = np.zeros(len(P), bool)
    for l in boundary(F): hold[l] = True
    P = relax(P, e, d, 5, .5, hold); me = new_mesh('t', P, F); N = nor(me.data); bpy.data.objects.remove(me); f = share(FINGERS, W); P = P + N * (grow * (1 - f) + fgrow * f)[:, None]
    side = {True: [], False: []}
    for q in F: c = P[list(q)].mean(0); s = 'l' if c[0] > 0 else 'r'; side[N[list(q)].mean(0) @ BACK[s] > -.10].append(q)
    for k, pal in ((True, back_pal), (False, palm_pal)):
        u = sorted({i for q in side[k] for i in q}); m = {i: j for j, i in enumerate(u)}; it.add(P[u], [tuple(m[i] for i in q) for q in side[k]], pal, W[u])

def cuff(it, s, r0, r1, L, pal, band):
    """The wrist of a glove. It starts under the leather of the hand and ends on the forearm, and bends with both, so there is never a gap."""
    e, d = HEAD['hand_' + s], HEAD['lowerarm_' + s] - HEAD['hand_' + s]; d = d / np.linalg.norm(d); x = ACROSS[s] - d * (ACROSS[s] @ d); x /= np.linalg.norm(x); y = np.cross(d, x); n = 40
    at = lambda t: one('hand_' + s) * (1 - float(smooth(-.020, .030, t))) + one('twist_' + s) * float(smooth(-.020, .030, t))
    ring = lambda t, r: [e + d * t + (x * math.cos(a) * 1.10 + y * math.sin(a) * .86) * r for a in np.linspace(0, 2 * math.pi, n, endpoint=False)]
    prof = [(-.030, r0 - .006), (-.026, r0 + .0005)] + [(-.026 + (L + .026) * k, r0 + (r1 - r0) * k + .0010 * math.sin(k * math.pi)) for k in np.linspace(.06, .95, 17)] + [(L, r1 - .001), (L + .0015, r1 - .004), (L - .001, r1 - .008), (L - .015, r1 - .011)]
    it.grid([ring(t, r) for t, r in prof], pal, np.repeat([at(t) for t, r in prof], n, 0), close=True)
    m = L * .62; k = (m + .026) / (L + .026); c = [e + d * m + (x * math.cos(a) * 1.10 + y * math.sin(a) * .86) * (r0 + (r1 - r0) * k + .0012) for a in np.linspace(0, 2 * math.pi, 48, endpoint=False)]; it.tube(c, .0100, band, at(m), n=10, flat=.16, up=np.array(c) - (e + d * m), loop=True)

def gloves():
    """Batting gloves: a leather hand with rolls of padding on the back of every finger, split where the finger bends."""
    it = Item(); hand_skin(it, .10, .0045, .0030, GLOVE, PALM)
    for s in SIDES:
        up, acr = BACK[s], ACROSS[s]
        for fg, w, hgt in (('index', .0122, .0125), ('middle', .0124, .0130), ('ring', .0120, .0125), ('pinky', .0112, .0115)):
            for k in (1, 2, 3):
                b = f'{fg}_0{k}_{s}'; a, e = HEAD[b], TAIL[b]; d = e - a; L = np.linalg.norm(d); n = up - d * (up @ d) / L ** 2; n /= np.linalg.norm(n); parts = ((.04, .47), (.53, .97)) if k == 1 else ((.05, .96),)
                for t0, t1 in parts: pts = [a + d * t + n * .0085 for t in np.linspace(t0 + .012 / L * .35, t1 - .012 / L * .35, 6)]; it.tube(pts, w, GLOVE, one(b), n=14, flat=hgt / w * .78, up=n)
            b = f'hand_{s}'; q = HEAD[f'{fg}_01_{s}']; a = HEAD[b]; d = q - a; n = up - d * (up @ d) / (d @ d); n /= np.linalg.norm(n)
            for t0, t1 in ((.36, .60), (.66, .90)): it.tube([a + d * t + n * (.0135 + .003 * math.sin(math.pi * t)) for t in np.linspace(t0, t1, 7)], .0118, GLOVE, one(b), n=14, flat=.72, up=n)
        for k in (2, 3):
            b = f'thumb_0{k}_{s}'; a, e = HEAD[b], TAIL[b]; d = e - a; m = HEAD[f'middle_01_{s}'] - HEAD[f'hand_{s}']; n = up * .75 + ACROSS[s] * .55; n = n - d * (n @ d) / (d @ d); n /= np.linalg.norm(n)
            it.tube([a + d * t + n * .0085 for t in np.linspace(.12, .90, 7)], .0142, GLOVE, one(b), n=14, flat=.72, up=n)
        cuff(it, s, .0325, .0345, .046, GLOVE, TRIM)
    it.done('BatGloves')
def keeper():
    it = Item(); hand_skin(it, .22, .0095, .0068, MAIN, TRIM)
    for s in SIDES: cuff(it, s, .043, .052, .095, MAIN, STRAP)
    it.done('KeeperGloves')

# ---------------------------------------------------------------- feet
def shoes():
    it = Item()
    for s in SIDES:
        sg = 1 if s == 'l' else -1; A, B = HEAD['foot_' + s], HEAD['ball_' + s]; ft = V[:BODY_N][(V[:BODY_N, 2] < .10) & (V[:BODY_N, 0] * sg > 0)]; y0, y1 = ft[:, 1].max() + .008, ft[:, 1].min() - .013; L = y0 - y1
        fwd = np.array((B[0] - A[0], B[1] - A[1])); slope = fwd[0] / fwd[1]; cx = lambda y: A[0] + (y - A[1]) * slope + sg * .004 * float(smooth(.55, 1, (y0 - y) / L)) * -1
        k_ = [0, .04, .12, .25, .42, .60, .74, .86, .94, .985, 1]; w_ = [.012, .026, .0345, .0355, .0345, .0430, .0475, .0440, .0350, .0220, .008]
        def wid(k): return float(np.interp(k, np.linspace(0, 1, 201), WF))
        raw = np.interp(np.linspace(0, 1, 201), k_, w_); ker = np.exp(-np.linspace(-2, 2, 13) ** 2); WF = np.convolve(np.pad(raw, 6, 'edge'), ker / ker.sum(), 'valid')
        WF = WF * np.sqrt(np.clip(1 - (1 - np.minimum(1, np.minimum(np.linspace(0, 1, 201), 1 - np.linspace(0, 1, 201)) / .05)) ** 2, 0, 1)).clip(.0, 1)
        top = lambda k: float(np.interp(k, [0, .06, .16, .30, .40, .52, .66, .80, .92, 1], [.070, .098, .112, .112, .098, .080, .064, .054, .046, .034]))
        Ks = np.concatenate([np.linspace(0, .06, 9)[:-1], np.linspace(.06, .92, 44), np.linspace(.92, 1, 11)[1:]]); wt = lambda y: one('ball_' + s) * float(smooth(B[1] + .022, B[1] - .022, y)) + one('foot_' + s) * (1 - float(smooth(B[1] + .022, B[1] - .022, y)))
        zs = lambda k: .024 + .008 * (1 - float(smooth(.10, .55, k))) + .006 * float(smooth(.90, 1, k))                                     # the sole: thicker at the heel, turned up at the toe
        def up(k, a, g=0): y = y0 - k * L; w = wid(k) - .002 + g; h = max(.002, top(k) - zs(k)) + g; narrow = 1 - .30 * math.sin(a) ** 2 * float(1 - smooth(.35, .62, k)); return np.array((cx(y) + w * np.sign(math.cos(a)) * abs(math.cos(a)) ** .80 * narrow, y, zs(k) - .002 + h * math.sin(a) ** .86))
        an = np.linspace(0, math.pi, 33); it.grid([[up(k, a) for a in an] for k in Ks], SHOE, np.repeat([wt(y0 - k * L) for k in Ks], 33, 0))
        rows, pal = [], []
        for dz, o in ((1.0, -.001), (.96, .0018), (.62, .0024), (.56, .0010), (.50, .0024), (.10, .0016), (0, -.002)):
            r = []
            for sd, KK in ((1, Ks), (-1, Ks[::-1][1:-1])):
                for k in KK: y = y0 - k * L; end = .5 - k; r.append(np.array((cx(y) + sd * (wid(k) + o), y + np.sign(end) * o * float(smooth(.42, .5, abs(end))), .004 * float(smooth(.88, 1, k)) + zs(k) * dz)))
            rows.append(r); pal += [SOLE] * len(r)
        KK = np.concatenate([Ks, Ks[::-1][1:-1]]); W = np.array([wt(y0 - k * L) for k in KK]); it.grid(rows, SOLE, np.tile(W, (len(rows), 1)), close=True); lift = lambda r, o: [q + np.array((np.sign(q[0] - cx(q[1])) * o, 0, 0)) for q in r]; it.grid([[a + (b - a) * t for a, b in zip(lift(rows[2], .0006), lift(rows[4], .0006))] for t in (0, 1)], ACCENT, np.tile(W, (2, 1)), close=True)
        q = [cx(y0 - k * L) for k in Ks]; m = len(Ks); base = rows[-1]; pr = [(i, len(KK) - i) for i in range(1, m - 1)]; it.add(base, [(a, a + 1, b - 1, b) for (a, b) in pr[:-1]], SOLE, W)
        saddle = [[up(k + .035 * math.cos(a) ** 2, a, .0011 if 0 < i < 5 else -.0004) for a in np.linspace(.06, math.pi - .06, 41)] for i, k in enumerate(np.linspace(.455, .575, 6))]; it.grid(saddle, ACCENT, one('foot_' + s))          # our mark: one broad band over the middle of the shoe
        it.grid([[up(k, a, .0011 if j else -.0004) for a in np.linspace(.9, math.pi - .9, 17)] for j, k in enumerate((.004, .010, .025, .045))], ACCENT, one('foot_' + s))
        for c in range(6): k = .41 + .052 * c; it.tube([up(k + .018 * (1 if t > 0 else -1) * t * (c % 2 * 2 - 1), math.pi / 2 + t * .62, .0016) for t in np.linspace(-1, 1, 11)], .0027, STRAP, one('foot_' + s), n=8)
        it.tube([up(k, math.pi / 2 - .70, .0004) for k in np.linspace(.36, .72, 14)] + [up(k, math.pi / 2 + .70, .0004) for k in np.linspace(.72, .36, 14)], .0022, ACCENT, one('foot_' + s), n=6)
    P = np.array(it.v); it.done('Shoes')

if __name__ == '__main__':
    fresh()
    for n in sys.argv[1:] or ['helmet', 'cap', 'hat', 'pads', 'gloves', 'keeper', 'shoes']: globals()[n]()
