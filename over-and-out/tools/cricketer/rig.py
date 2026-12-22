"""Stage 1, the shared skeleton, and the helpers every other stage uses.

Every cricketer in the game has this one skeleton: the same bone names, lengths and resting pose, so any movement plays on any
player and any item fits any player. Players differ by height (a scale on the whole player), by body and face shapes (morphs
that never move a joint) and by colours, which the game sets.

Body data: MakeHuman / MPFB (CC0). Space: metres, +Z up, the player faces -Y, the player's left is +X.
"""
import bpy, bmesh, gzip, json, math, os
import numpy as np
from mathutils import Vector, Matrix, Quaternion
from mathutils.bvhtree import BVHTree

DATA = os.environ['MPFB'].rstrip('/') + '/'
WORK = os.environ.get('WORK', '/tmp/ck')
SIDES = ('l', 'r')
BODY_N = 13380                                               # vertices of the base mesh that are the body itself

# ---------------------------------------------------------------- the base mesh
def load_base():
    verts, faces, uvs, group = [], [], [], None
    for line in open(DATA + '3dobjs/base.obj'):
        p = line.split()
        if not p: continue
        if p[0] == 'v': x, y, z = map(float, p[1:4]); verts.append((x * .1, -z * .1, y * .1))
        elif p[0] == 'vt': uvs.append((float(p[1]), float(p[2])))
        elif p[0] == 'g': group = p[1]
        elif p[0] == 'f':
            c = [q.split('/') for q in p[1:]]; faces.append((group, [int(q[0]) - 1 for q in c], [int(q[1]) - 1 for q in c]))
    return np.array(verts), faces, np.array(uvs)
BASE, FACES, UVS = load_base()

def target(path):
    d = np.zeros_like(BASE)
    with gzip.open(DATA + 'targets/' + path + '.target.gz', 'rt') as f:
        for line in f:
            p = line.split()
            if len(p) == 4 and line[0] != '#': x, y, z = map(float, p[1:]); d[int(p[0])] = (x * .1, -z * .1, y * .1)
    return d
def mix(recipe): return sum(target(k) * a for k, a in recipe.items())
def both(name, a): d, n = name.split('/'); return {f'{d}/l-{n}': a, f'{d}/r-{n}': a}

M = 'macrodetails/'; UNI = M + 'universal-male-young-'
ATHLETE = {M + 'asian-male-young': .30, M + 'caucasian-male-young': .38, M + 'african-male-young': .32,
           UNI + 'averagemuscle-averageweight': .30, UNI + 'maxmuscle-averageweight': .62, UNI + 'maxmuscle-minweight': .08,
           M + 'height/male-young-averagemuscle-averageweight-maxheight': .28,
           'chin/chin-width-incr': .25}
# Shapes a player can have, each from 0 to 1. Body shapes move clothes and gear with them; face shapes move only the head.
BUILDS = {
    'heavy': {UNI + 'maxmuscle-averageweight': -.45, UNI + 'maxmuscle-maxweight': .55, UNI + 'averagemuscle-maxweight': .28, UNI + 'averagemuscle-averageweight': -.30},
    'lean': {UNI + 'maxmuscle-averageweight': -.62, UNI + 'averagemuscle-minweight': .50, UNI + 'maxmuscle-minweight': .32, UNI + 'averagemuscle-averageweight': -.12},
}
FACES_ = {
    'face_long': {M + 'asian-male-young': -.30, M + 'caucasian-male-young': .52, M + 'african-male-young': -.22, 'chin/chin-height-incr': .35, 'nose/nose-scale-vert-incr': .3,
                  **both('cheek/cheek-bones-incr', .5), 'head/head-rectangular': .3},
    'face_broad': {M + 'asian-male-young': -.25, M + 'caucasian-male-young': -.33, M + 'african-male-young': .58, 'chin/chin-width-incr': .45, 'head/head-square': .35, **both('cheek/cheek-volume-incr', .3)},
    'face_round': {M + 'asian-male-young': .55, M + 'caucasian-male-young': -.30, M + 'african-male-young': -.25, 'head/head-round': .45, 'chin/chin-height-decr': .25},
}

GROUPS = json.load(open(DATA + 'mesh_metadata/basemesh_vertex_groups.json'))
_rig = json.load(open(DATA + 'rigs/standard/rig.game_engine.json')); RIG = _rig.get('bones', _rig)
def _joint(V, e):
    if e.get('strategy') == 'CUBE' and 'cube_name' in e: a, b = GROUPS[e['cube_name']][0]; return V[a:b + 1].mean(0)
    if e.get('strategy') == 'VERTEX': return V[e['vertex_index']]
    if e.get('strategy') == 'MEAN': return V[e['vertex_indices']].mean(0)
    return np.array(e['default_position'])

RAW = BASE + mix(ATHLETE)
_lo, _hi = RAW[:BODY_N, 2].min(), RAW[:BODY_N, 2].max()
S = 1.82 / (_hi - _lo); OFF = np.array((0, 0, _lo - .020 / S))                       # 20 mm of shoe sole under the foot
fit = lambda p: (p - OFF) * S
V = fit(RAW)
HEAD = {n: fit(_joint(RAW, b['head'])) for n, b in RIG.items()}
TAIL = {n: fit(_joint(RAW, b['tail'])) for n, b in RIG.items()}
_w = json.load(open(DATA + 'rigs/standard/weights.game_engine.json')); _w = _w.get('weights', _w)
NAMES = [n for n in RIG if n != 'Root'] + ['twist_l', 'twist_r']
IDX = {n: i for i, n in enumerate(NAMES)}
WM = np.zeros((len(V), len(NAMES)))
for _i, _n in enumerate(NAMES):
    for _v, _x in _w.get(_n, []): WM[_v, _i] = _x
WM /= np.maximum(WM.sum(1, keepdims=True), 1e-6)

def along(p, bone):
    a, b = HEAD[bone], TAIL[bone]; d = b - a; return (np.asarray(p) - a) @ d / (d @ d)
for _s in SIDES:                                             # the lower half of the forearm turns with the wrist
    _t = np.clip((along(V, 'lowerarm_' + _s) - .15) / .75, 0, 1); _m = WM[:, IDX['lowerarm_' + _s]] * _t
    WM[:, IDX['twist_' + _s]] = _m; WM[:, IDX['lowerarm_' + _s]] -= _m
    HEAD['twist_' + _s] = (HEAD['lowerarm_' + _s] + TAIL['lowerarm_' + _s]) / 2; TAIL['twist_' + _s] = TAIL['lowerarm_' + _s]
PARENT = {n: (RIG[n].get('parent') if n in RIG else 'lowerarm_' + n[-1]) for n in NAMES}
PARENT = {n: (p if p and p != 'Root' else None) for n, p in PARENT.items()}

def share(names, W=WM): return W[..., [IDX[n] for n in names]].sum(-1)
FINGERS = [n for n in NAMES if n.split('_')[0] in ('thumb', 'index', 'middle', 'ring', 'pinky')]
HANDS = ['hand_l', 'hand_r'] + FINGERS
LOWER = ['lowerarm_l', 'lowerarm_r', 'twist_l', 'twist_r']; UPPER = ['upperarm_l', 'upperarm_r']
LEGS = [f'{b}_{s}' for b in ('thigh', 'calf', 'foot', 'ball') for s in SIDES]; FEET = [n for n in LEGS if n[:4] in ('foot', 'ball')]

def _morph(recipe):
    """A shape as movements of the base vertices, with the joints' own movement taken out so that the skeleton stays the same."""
    d = mix(recipe); r2 = RAW + d; J = np.zeros((len(NAMES), 3))
    for n in NAMES:
        if n in RIG: J[IDX[n]] = _joint(r2, RIG[n]['head']) - _joint(RAW, RIG[n]['head'])
    for s in SIDES: J[IDX['twist_' + s]] = (J[IDX['lowerarm_' + s]] + J[IDX['hand_' + s]]) / 2
    return (d - WM @ J) * S
MORPH = {k: _morph(r) for k, r in {**BUILDS, **FACES_}.items()}
_hd = np.clip(share(['head', 'neck_01']) * 1.6 - .3, 0, 1)[:, None]
for _k in FACES_: MORPH[_k] *= _hd
for _k in BUILDS: MORPH[_k] *= 1 - .55 * _hd * (V[:, 2:3] > HEAD['head'][2])          # the same helmet has to fit them all

# ---------------------------------------------------------------- scene helpers
def fresh():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    a = bpy.data.armatures.new('Rig'); arm = bpy.data.objects.new('Rig', a); bpy.context.scene.collection.objects.link(arm)
    bpy.context.view_layer.objects.active = arm; bpy.ops.object.mode_set(mode='EDIT')
    for n in NAMES:
        e = a.edit_bones.new(n); e.head = HEAD[n]; e.tail = TAIL[n]; e.roll = (RIG[n].get('roll') or 0) if n in RIG else 0
    for n in NAMES:
        if PARENT[n]: a.edit_bones[n].parent = a.edit_bones[PARENT[n]]
    bpy.ops.object.mode_set(mode='OBJECT'); return arm

def new_mesh(name, verts, faces):
    me = bpy.data.meshes.new(name); me.from_pydata([tuple(v) for v in verts], [], [tuple(int(i) for i in f) for f in faces]); me.update()
    ob = bpy.data.objects.new(name, me); bpy.context.scene.collection.objects.link(ob); return ob
def co(me): a = np.empty(len(me.vertices) * 3); me.vertices.foreach_get('co', a); return a.reshape(-1, 3)
def nor(me): a = np.empty(len(me.vertices) * 3); me.vertices.foreach_get('normal', a); return a.reshape(-1, 3)

def subdivide(verts, faces, uvs=None, channels=(), level=1, kind='CATMULL_CLARK'):
    """Subdivision-surface version of a mesh; channels are extra per-vertex arrays (weights, morphs) carried through the same maths."""
    ob = new_mesh('tmp', verts, faces); me = ob.data
    if uvs is not None: me.uv_layers.new(name='UVMap').data.foreach_set('uv', np.asarray(uvs, float).ravel())
    m = ob.modifiers.new('s', 'SUBSURF'); m.levels = level; m.subdivision_type = kind; m.uv_smooth = 'PRESERVE_BOUNDARIES'
    def ev():
        bpy.context.view_layer.update(); return bpy.data.meshes.new_from_object(ob.evaluated_get(bpy.context.evaluated_depsgraph_get()))
    r = ev(); P = co(r); F = [tuple(p.vertices) for p in r.polygons]; U = None
    if uvs is not None: U = np.empty(len(r.loops) * 2); r.uv_layers[0].data.foreach_get('uv', U); U = U.reshape(-1, 2)
    out = []
    for c in channels:                                       # subdivision is linear, so carry each three columns as if they were positions
        c = np.asarray(c, float); c = c[:, None] if c.ndim == 1 else c; k = c.shape[1]; pad = np.hstack([c, np.zeros((len(c), -k % 3))]); res = []
        for i in range(0, pad.shape[1], 3):
            if not pad[:, i:i + 3].any(): res.append(np.zeros((len(P), 3))); continue
            me.vertices.foreach_set('co', pad[:, i:i + 3].ravel()); me.update(); res.append(co(ev()))
        out.append(np.hstack(res)[:, :k])
    bpy.data.objects.remove(ob); return P, F, U, out

def part(group, keep):
    """The faces of one group of the base mesh whose corners all pass keep: vertex ids used, faces, uv per corner."""
    use, F, U = {}, [], []
    for g, f, t in FACES:
        if g == group and all(keep[i] for i in f): F.append([use.setdefault(i, len(use)) for i in f]); U += [UVS[k] for k in t]
    return np.array(list(use)), F, np.array(U)

def nearest(points, src, vals, k=6):
    """Values carried over from the closest source points, weighted by distance."""
    from mathutils.kdtree import KDTree
    t = KDTree(len(src)); [t.insert(p, i) for i, p in enumerate(src)]; t.balance(); out = np.zeros((len(points),) + vals.shape[1:])
    for i, p in enumerate(points):
        n = t.find_n(p, k); w = np.array([1 / (d + 1e-4) ** 2 for _, _, d in n]); out[i] = np.tensordot(w / w.sum(), vals[[j for _, j, _ in n]], 1)
    return out

def trim(W, n=4):
    W = np.array(W, float); W[W < .01] = 0; o = np.argsort(-W, 1)[:, n:]; np.put_along_axis(W, o, 0, 1); return W / np.maximum(W.sum(1, keepdims=True), 1e-9)

def rigid(n, bone): W = np.zeros((n, len(NAMES))); W[:, IDX[bone]] = 1; return W

def save(name, verts, faces, W, uv=None, uv2=None, col=None, morphs=None, normals=None):
    """One finished item, kept as plain arrays. uv/uv2 are per corner (or per vertex); col per vertex: (shade, palette/15, spare, spare)."""
    faces = [tuple(int(i) for i in f) for f in faces]; lo = np.array([i for f in faces for i in f])
    per = lambda a: None if a is None else (np.asarray(a)[lo] if len(a) == len(verts) else np.asarray(a))
    col = np.ones((len(verts), 4)) if col is None else np.asarray(col)
    np.savez(f'{WORK}/{name}.npz', v=np.asarray(verts), n=np.array([len(f) for f in faces]), f=lo, w=trim(W), uv=per(uv) if uv is not None else np.zeros((len(lo), 2)),
             uv2=per(uv2) if uv2 is not None else np.zeros((len(lo), 2)), col=col, nor=np.zeros((0, 3)) if normals is None else normals, **{'m_' + k: v for k, v in (morphs or {}).items() if np.abs(v).max() > 1e-4})
    print(f'{name}: {len(verts)} points, {sum(len(f) - 2 for f in faces)} triangles')
def load(name):
    z = np.load(f'{WORK}/{name}.npz'); f = np.split(z['f'], np.cumsum(z['n'])[:-1]); return z, [tuple(int(i) for i in q) for q in f]
