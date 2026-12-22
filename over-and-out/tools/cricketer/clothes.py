"""Stage 3, the clothes. Shirt and trousers are cut a little loose, then dropped onto the body in Blender's cloth simulator while it
moves into a half-crouch, so the creases are where real cloth has them. The result is carried back to the resting pose and skinned.

No colours are baked in. Each point knows how far it is from a hem or a seam, and the game draws trims, stripes, name and number.
"""
from rig import *
import sys
HIP, ANK, KNEE = float(HEAD['thigh_l'][2]), float(HEAD['foot_l'][2]), float(HEAD['calf_l'][2]); MID_Y = float(HEAD['spine_02'][1]); CLAV = float(HEAD['clavicle_l'][2])
SLEEVE = .74; SELF = os.environ.get('SELFCOL', '1') == '1'
POSE = {'pelvis': (10, 0, 0), 'spine_01': (7, 0, 0), 'spine_02': (7, 0, 0), 'spine_03': (6, 0, 0), 'neck_01': (-8, 0, 0), 'head': (-10, 0, 0),
        'thigh_l': (-30, -6, -8), 'thigh_r': (-30, 6, 8), 'calf_l': (34, 0, 0), 'calf_r': (34, 0, 0), 'foot_l': (-10, 0, 0), 'foot_r': (-10, 0, 0),
        'upperarm_l': (0, 14, -46), 'upperarm_r': (0, -14, 46), 'lowerarm_l': (0, 0, -40), 'lowerarm_r': (0, 0, 40)}
R3 = lambda a: (Matrix.Rotation(math.radians(a[2]), 3, 'Z') @ Matrix.Rotation(math.radians(a[1]), 3, 'Y') @ Matrix.Rotation(math.radians(a[0]), 3, 'X'))
SHIRT = {'thigh_l': (-14, -5, -6), 'thigh_r': (-14, 5, 6)}
def key_pose(arm, f0, f1, extra):
    for n, a in {**POSE, **extra}.items():
        pb = arm.pose.bones[n]; r = arm.data.bones[n].matrix_local.to_3x3(); pb.rotation_mode = 'QUATERNION'
        pb.rotation_quaternion = (1, 0, 0, 0); pb.keyframe_insert('rotation_quaternion', frame=f0)
        pb.rotation_quaternion = (r.inverted() @ R3(a) @ r).to_quaternion(); pb.keyframe_insert('rotation_quaternion', frame=f1)
def bone_mats(arm):
    return np.array([np.array(arm.pose.bones[n].matrix @ arm.data.bones[n].matrix_local.inverted()) for n in NAMES])
def unpose(P, W, B): M4 = np.tensordot(W, B, 1); q = np.hstack([P, np.ones((len(P), 1))]); return np.einsum('nij,nj->ni', np.linalg.inv(M4), q)[:, :3]
def groups(ob, W):
    for i, n in enumerate(NAMES):
        g = ob.vertex_groups.new(name=n)
        for v in np.nonzero(W[:, i] > .005)[0]: g.add([int(v)], float(W[v, i]), 'REPLACE')
def adjacency(F, n):
    from collections import defaultdict
    e = {tuple(sorted((f[i], f[(i + 1) % len(f)]))) for f in F for i in range(len(f))}; e = np.array(sorted(e)); return e, np.bincount(e.ravel(), minlength=n)
def relax(X, e, deg, n, f=.5, hold=None):
    X = X.copy()
    for _ in range(n):
        s = np.zeros_like(X); np.add.at(s, e[:, 0], X[e[:, 1]]); np.add.at(s, e[:, 1], X[e[:, 0]]); d = (s / deg[:, None] - X) * f
        if hold is not None: d[hold] = 0
        X += d
    return X

def cut(keep, planes):
    """A piece of the body suit, cut along planes: (point, normal pointing away from the part kept, which vertices the cut is for)."""
    ids, F, _ = part('helper-tights', keep); bm = bmesh.new(); dl = bm.verts.layers.deform.new(); vs = []
    for i in ids:
        v = bm.verts.new(V[i]); vs.append(v)
        for k in np.nonzero(WM[i] > .004)[0]: v[dl][int(k)] = float(WM[i, k])
    for f in F:
        try: bm.faces.new([vs[i] for i in f])
        except ValueError: pass
    for p, n, who in planes:
        fs = [f for f in bm.faces if who(f.calc_center_median(), sum(sum(v[dl].get(IDX[b], 0) for b in UPPER + LOWER) for v in f.verts) / len(f.verts))]
        geom = list({e for f in fs for e in f.edges} | {v for f in fs for v in f.verts}) + fs; bmesh.ops.bisect_plane(bm, geom=geom, plane_co=p, plane_no=n, clear_outer=True)
    bmesh.ops.remove_doubles(bm, verts=bm.verts[:], dist=.002)
    parts, seen = [], set()                                  # keep the main piece only
    for v in bm.verts:
        if v in seen: continue
        st, g = [v], {v}
        while st:
            for e in st.pop().link_edges:
                for o in e.verts:
                    if o not in g: g.add(o); st.append(o)
        seen |= g; parts.append(g)
    big = max(parts, key=len); bmesh.ops.delete(bm, geom=[v for v in bm.verts if v not in big], context='VERTS')
    bm.verts.index_update(); P = np.array([v.co for v in bm.verts]); W = np.zeros((len(P), len(NAMES)))
    for v in bm.verts:
        for k, x in v[dl].items(): W[v.index, k] = x
    F = [tuple(v.index for v in f.verts) for f in bm.faces]; bm.free(); return P, F, W / np.maximum(W.sum(1, keepdims=True), 1e-6)

def simulate(name, P, F, W, pin, settle=70, **kw):
    arm = fresh(); sc = bpy.context.scene; sc.frame_start, sc.frame_end = 1, 40 + settle; key_pose(arm, 1, 40, SHIRT if name == 'shirt' else {})
    keep = np.zeros(len(V), bool); keep[:BODY_N] = True if name == 'shirt' else share(UPPER + LOWER + HANDS)[:BODY_N] < .3; ids, BF, _ = part('body', keep)
    S_ = V[ids].copy()
    if name == 'shirt':                                       # the shirt hangs outside the trousers, so leave room for them
        t = new_mesh('t', S_, BF); S_ += nor(t.data) * (.013 * np.clip((HIP + .16 - S_[:, 2]) / .05, 0, 1) * (share(UPPER + LOWER + HANDS)[ids] < .2))[:, None]; bpy.data.objects.remove(t)
    b = new_mesh('body', S_, BF); groups(b, trim(WM[ids])); b.modifiers.new('a', 'ARMATURE').object = arm; b.modifiers.new('c', 'COLLISION')
    b.collision.thickness_outer = .004; b.collision.cloth_friction = 6; b.collision.damping = .6
    o = new_mesh(name, P, F); groups(o, W); g = o.vertex_groups.new(name='pin')
    for i in np.nonzero(pin > .01)[0]: g.add([int(i)], float(pin[i]), 'REPLACE')
    o.modifiers.new('a', 'ARMATURE').object = arm; m = o.modifiers.new('cloth', 'CLOTH'); s = m.settings; s.quality = 8; s.mass = .22; s.air_damping = 1.5
    s.tension_stiffness = s.compression_stiffness = 14; s.shear_stiffness = 6; s.bending_stiffness = .12; s.tension_damping = s.compression_damping = 8; s.shear_damping = 6; s.bending_damping = .6
    s.vertex_group_mass = 'pin'; s.pin_stiffness = 1.0
    for k, v in kw.items(): setattr(s, k, v)
    c = m.collision_settings; c.collision_quality = 4; c.distance_min = .005; c.use_self_collision = SELF; c.self_distance_min = .005
    m.point_cache.frame_end = sc.frame_end
    for f in range(1, sc.frame_end + 1): sc.frame_set(f); (f % 20 == 0) and print('frame', f, flush=True)
    dg = bpy.context.evaluated_depsgraph_get(); me = bpy.data.meshes.new_from_object(o.evaluated_get(dg)); Q = co(me); B = bone_mats(arm)
    np.savez(f'{WORK}/sim_{name}.npz', p=Q, f=np.array(F, dtype=object), b=B); return unpose(Q, W, B)

def boundary(F):
    from collections import Counter
    c = Counter(tuple(sorted((f[i], f[(i + 1) % len(f)]))) for f in F for i in range(len(f))); nx = {}
    for (a, b), k in c.items():
        if k == 1: nx.setdefault(a, []).append(b); nx.setdefault(b, []).append(a)
    loops, seen = [], set()
    for s in nx:
        if s in seen: continue
        l, p = [s], None; seen.add(s)
        while True:
            q = [i for i in nx[l[-1]] if i != p and i not in seen]; p = l[-1]
            if not q: break
            l.append(q[0]); seen.add(q[0])
        loops.append(l)
    return loops

def hemmed(P, F, W, uv, uv2, depth=.022, thick=.0022, skip=()):
    """Turns every open edge under, so the cloth has a thickness you can see."""
    P, W, uv, uv2, F = list(P), list(W), list(uv), list(uv2), list(F); me = new_mesh('n', P, [f for f in F]); N = nor(me.data); bpy.data.objects.remove(me)
    face_of = {}; P0 = np.array(P)
    for f in F:
        for i in range(len(f)): face_of[(f[i], f[(i + 1) % len(f)])] = f
    for k, l in enumerate(boundary(F)):
        if len(l) < 12 or k in skip: continue
        pts = np.array([P[i] for i in l]); c = pts.mean(0); inw = {}
        nb = {i: [j for f in F for j in f if i in f and j not in l] for i in l[:0]}
        ax = np.linalg.svd(pts - c)[2][2]; body = np.mean([P[i] for f in F[::7] for i in f], 0); ax = ax if (body - c) @ ax > 0 else -ax
        rows = [l]
        for d, t in ((0.0, thick), (depth, thick * 1.6)):
            r = []
            for i in l:
                q = P[i] + ax * d; j = i if d == 0 else int(np.argmin(((P0 - q) ** 2).sum(1))); q = q - N[j] * (float((q - P0[j]) @ N[j]) + t)      # the turned-in edge follows the inside of the cloth
                r.append(len(P)); P.append(q); W.append(W[j]); uv.append(uv[i]); uv2.append(uv2[i])
            rows.append(r)
        for a, b in zip(rows, rows[1:]):
            for i in range(len(l)):
                j = (i + 1) % len(l); q = (l[i], l[j]) in face_of; F.append((a[j], a[i], b[i], b[j]) if q else (a[i], a[j], b[j], b[i]))
    return np.array(P), F, np.array(W), np.array(uv), np.array(uv2)

TIGHT = np.arange(GROUPS['helper-tights'][0][0], GROUPS['helper-tights'][0][1] + 1)
def cloth_morphs(P): return {k: nearest(P, V[TIGHT], np.array(MORPH[k])[TIGHT], 8) for k in BUILDS}

def shirt():
    keep = np.zeros(len(V), bool); keep[TIGHT] = (V[TIGHT, 2] > HIP - .18) & (share(LOWER + HANDS)[TIGHT] < .9)
    planes = [(HEAD['upperarm_' + s] + (TAIL['upperarm_' + s] - HEAD['upperarm_' + s]) * SLEEVE, TAIL['upperarm_' + s] - HEAD['upperarm_' + s], (lambda c, a, s=s: a > .4 and (c.x > 0) == (s == 'l'))) for s in SIDES]
    planes += [((0, 0, HIP - .075), (0, 0, -1), lambda c, a: a < .5), ((0, 0, HEAD['neck_01'][2] + .016), (0, -.50, 1), lambda c, a: a < .3)]
    P, F, W = cut(keep, planes); e, d = adjacency(F, len(P)); edge = d < 0
    bl = boundary(F); hold = np.zeros(len(P), bool)
    for l in bl: hold[l] = True
    P = relax(P, e, d, 8, .5, hold); me = new_mesh('t', P, F); N = nor(me.data); bpy.data.objects.remove(me); arm = share(UPPER + LOWER, W)
    P += N * .012
    for s in SIDES:                                          # a sleeve is a tube, wider than the arm
        sel = np.nonzero((arm > .5) & ((P[:, 0] > 0) == (s == 'l')))[0]; a, b = HEAD['upperarm_' + s], TAIL['upperarm_' + s]; t = np.clip(along(P[sel], 'upperarm_' + s), 0, 1); ax = a + (b - a) * t[:, None]
        r = P[sel] - ax; L = np.linalg.norm(r, axis=1); want = .066 + .020 * t; P[sel] = ax + r / L[:, None] * np.maximum(L, want)[:, None]
    z = P[:, 2]; k = np.clip((HEAD['spine_03'][2] + .12 - z) / .16, 0, 1) * (arm < .5); q = np.column_stack([P[:, 0] / .190, (P[:, 1] - MID_Y) / .142]); L = np.linalg.norm(q, axis=1)
    f = np.where((L < 1) & (L > .05), (L + (1 - L) * k) / np.maximum(L, 1e-6), 1); P[:, 0] *= f; P[:, 1] = MID_Y + (P[:, 1] - MID_Y) * f
    P = relax(P, e, d, 2, .4, hold)
    P, F, _, (W,) = subdivide(P, F, None, [W], 1); e, d = adjacency(F, len(P)); W = relax(W, e, d, 5, .5); arm = share(UPPER + LOWER, W)
    # where everything is on the flat cloth, before it creases
    th = np.arctan2(P[:, 0], -(P[:, 1] - MID_Y)); u = th * .172; back = np.where(th > 0, th - math.pi, th + math.pi) * -.172
    hem = np.full(len(P), .30); side = np.abs(np.abs(th) - math.pi / 2) * .172
    for s in SIDES:
        m = (arm > .35) & ((P[:, 0] > 0) == (s == 'l')); a, b = HEAD['upperarm_' + s], TAIL['upperarm_' + s]; hem[m] = (SLEEVE - along(P[m], 'upperarm_' + s)) * np.linalg.norm(b - a); side[m] = .3
    print('shirt grid', len(P)); pin = np.clip((P[:, 2] - (HEAD['neck_01'][2] - .035)) / .03, 0, 1) * (np.abs(P[:, 0]) < .13)
    pin = np.maximum(pin, .0)
    Q = simulate('shirt', P, F, W, pin); fields = np.column_stack([hem, side]); front = (np.abs(th) < math.pi / 2)
    uv = np.column_stack([np.where(front, u, back + 2), P[:, 2]])
    np.savez(f'{WORK}/raw_shirt.npz', q=Q, f=np.array(F, dtype=object), w=W, u=u, back=back, z=P[:, 2], fields=fields, th=th, arm=arm)

def trousers():
    keep = np.zeros(len(V), bool); keep[TIGHT] = (V[TIGHT, 2] < HIP + .14) & (share(UPPER + LOWER + HANDS)[TIGHT] < .2)
    P, F, W = cut(keep, [((0, 0, ANK - .058), (0, 0, -1), lambda c, a: True), ((0, 0, HIP + .105), (0, 0, 1), lambda c, a: True)])
    e, d = adjacency(F, len(P)); hold = np.zeros(len(P), bool)
    for l in boundary(F): hold[l] = True
    P = relax(P, e, d, 6, .5, hold); me = new_mesh('t', P, F); N = nor(me.data); bpy.data.objects.remove(me); P += N * np.where(P[:, 2] > HIP + .02, .006, .012)[:, None]
    ang = np.zeros(len(P))
    for s in SIDES:
        T, K, A = HEAD['thigh_' + s], HEAD['calf_' + s], HEAD['foot_' + s]; m = (P[:, 0] > 0) == (s == 'l'); z = P[:, 2]
        c = np.where((z > K[2])[:, None], T + (K - T) * ((z - T[2]) / (K[2] - T[2]))[:, None], K + (A - K) * ((z - K[2]) / (A[2] - K[2]))[:, None]); r = (P - c)[:, :2]; L = np.linalg.norm(r, axis=1)
        k = np.clip((HIP - .10 - z) / .12, 0, 1); want = .100 - .022 * np.clip((HIP - .1 - z) / .55, 0, 1); f = np.where(L < want, (L + (want - L) * k) / np.maximum(L, 1e-6), 1); P[m, :2] = (c[:, :2] + r * f[:, None])[m]
    P, F, _, (W,) = subdivide(P, F, None, [W], 1); e, d = adjacency(F, len(P)); W = relax(W, e, d, 5, .5)
    out = np.zeros(len(P)); u = np.zeros(len(P))
    for s in SIDES:
        T, K, A = HEAD['thigh_' + s], HEAD['calf_' + s], HEAD['foot_' + s]; m = (P[:, 0] > 0) == (s == 'l'); z = P[:, 2]; g = 1 if s == 'l' else -1
        c = np.where((z > K[2])[:, None], T + (K - T) * (np.clip(z, 0, T[2]) - T[2])[:, None] / (K[2] - T[2]), K + (A - K) * ((z - K[2]) / (A[2] - K[2]))[:, None])
        hipk = np.clip((z - HIP + .10) / .14, 0, 1); cx = c[:, 0] * (1 - hipk); cy = c[:, 1] * (1 - hipk) + MID_Y * hipk
        a = np.arctan2(P[:, 1] - cy, (P[:, 0] - cx) * g); R = np.hypot(P[:, 0] - cx, P[:, 1] - cy); u[m] = (a * R)[m]; out[m] = (2 * np.abs(np.sin(a / 2)) * np.clip(R, 0, .14))[m]
    pin = np.maximum(np.clip((P[:, 2] - (HIP + .045)) / .03, 0, 1), .10 * (P[:, 2] < ANK + .01)); print('trouser grid', len(P))
    Q = simulate('trousers', P, F, W, pin); np.savez(f'{WORK}/raw_trousers.npz', q=Q, f=np.array(F, dtype=object), w=W, u=u, z=P[:, 2], fields=np.column_stack([out, P[:, 2] - ANK + .058]))

if __name__ == '__main__':
    for n in sys.argv[1:] or ['shirt', 'trousers']: globals()[n]()
