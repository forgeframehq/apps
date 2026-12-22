"""Fits the Meshy cricketers to our own skeleton and packs them as game/models/squad.glb.

Each model arrives as a still figure with its arms out. It is given joints (LANDMARKS, read off a front view),
borrows skin weights from the MakeHuman body that build_player.py uses, and is then moved into that body's rest pose,
so every movement in the game works on it unchanged.

Usage: python build_squad.py <mpfb data dir> <player.glb> <folder with batter, bowler, fielder, keeper, umpire .glb> <game dir>
"""
import bpy, bmesh, sys, math, os
import numpy as np
from scipy.spatial import cKDTree
from PIL import Image

DATA, PLAYER, SRC, GAME = sys.argv[1:5]
HERE = os.path.dirname(os.path.abspath(__file__))
top = open(HERE + '/build_player.py').read().split('# ---------------------------------------------------------------- blender helpers')[0]
sys.argv = ['', DATA, '', '']; exec(top)                      # V, WM, NAMES, IDX, HEAD, TAIL of the reference body (metres, -y is the front)

SIDES = ('l', 'r')
# front view, model units (the figure is about 1.9 tall, 0 is the middle): x and z for the left side; right is mirrored about cx
LANDMARKS = {
    'bowler':  dict(cx=0, tall=1.90, sh=(.19, .57), el=(.30, .29), wr=(.40, -.005), tip=(.455, -.195), hip=(.10, .00), kn=(.145, -.44), an=(.165, -.865), neck=.70, head=.765, thumb=(0, -1, 0)),
    'fielder': dict(cx=0, tall=1.84, sh=(.19, .53), el=(.293, .26), wr=(.39, -.005), tip=(.448, -.18), hip=(.10, -.02), kn=(.145, -.445), an=(.17, -.86), neck=.655, head=.73, thumb=(0, -1, 0)),
    'keeper':  dict(cx=-.012, tall=1.80, sh=(.19, .55), el=(.292, .345), wr=(.415, .155), tip=(.58, -.05), hip=(.10, .01), kn=(.19, -.42), an=(.245, -.85), neck=.67, head=.75, thumb=(1, -.2, .5)),
    'umpire':  dict(cx=0, tall=1.86, sh=(.19, .525), el=(.30, .26), wr=(.39, -.01), tip=(.455, -.19), hip=(.10, .00), kn=(.14, -.43), an=(.16, -.855), neck=.66, head=.735, thumb=(1, -.2, .3)),
    'batter':  dict(cx=0, tall=1.86, sh=(.19, .52), el=(.335, .335), wr=(.47, .148), tip=(.58, -.05), hip=(.10, .03), kn=(.155, -.40), an=(.193, -.83), neck=.66, head=.745, thumb=(1, -.2, .5)),
}
PADS = ('batter', 'keeper')
n_ = lambda v: v / np.linalg.norm(v)
def frame(d, side): d = n_(d); side = n_(side - d * np.dot(side, d)); return np.column_stack((d, side, np.cross(d, side)))
def turn(a, b):                                              # smallest rotation taking a to b
    a, b = n_(a), n_(b); v = np.cross(a, b); c = np.dot(a, b); K = np.array([[0, -v[2], v[1]], [v[2], 0, -v[0]], [-v[1], v[0], 0]]); return np.eye(3) + K + K @ K / (1 + c)
def twist(ax, a): ax = n_(ax); K = np.array([[0, -ax[2], ax[1]], [ax[2], 0, -ax[0]], [-ax[1], ax[0], 0]]); return np.eye(3) + math.sin(a) * K + (1 - math.cos(a)) * K @ K

def joints(name, P, S):
    """Landmarks to joints in metres; depth is the middle of the figure there."""
    L = LANDMARKS[name]; J = {}; k = S; cx = L['cx']
    def depth(x, z, r=.035):
        m = (np.abs(P[:, 0] - x) < r) & (np.abs(P[:, 2] - z) < r); q = P[m, 1]; return (q.min() + q.max()) / 2
    for s, g in (('l', 1), ('r', -1)):
        for b, key in (('upperarm', 'sh'), ('lowerarm', 'el'), ('hand', 'wr'), ('tip', 'tip'), ('thigh', 'hip'), ('calf', 'kn'), ('foot', 'an')):
            x, z = L[key]; x = cx + g * x; J[f'{b}_{s}'] = np.array((x, depth(x, z, .05 if b == 'tip' else .035), z))
        if name in PADS: J[f'calf_{s}'][1] = .5 * J[f'thigh_{s}'][1] + .5 * J[f'foot_{s}'][1] - .01
        J[f'ball_{s}'] = J[f'foot_{s}'] + np.array((.004 * g, -.14, -.07))
    J['pelvis'] = (J['thigh_l'] + J['thigh_r']) / 2 + np.array((0, .008, .008))
    ny = depth(cx, L['neck'] + .02, .05) + .005
    J['neck_01'] = np.array((cx, ny, L['neck'])); J['head'] = np.array((cx, ny - .02, L['head'])); J['crown'] = np.array((cx, ny - .02, .93))
    a, b = HEAD['pelvis'], HEAD['neck_01']
    for n in ('spine_01', 'spine_02', 'spine_03'):
        t = (HEAD[n][2] - a[2]) / (b[2] - a[2]); off = HEAD[n] - (a + (b - a) * t); J[n] = J['pelvis'] + (J['neck_01'] - J['pelvis']) * t + off / S
    for s in SIDES:
        t = (HEAD['clavicle_l'][2] - a[2]) / (b[2] - a[2]); J['clavicle_' + s] = J['pelvis'] + (J['neck_01'] - J['pelvis']) * t + (HEAD['clavicle_' + s] - (a + (b - a) * t)) / S
    base = P[:, 2].min(); return {n: (p - np.array((cx, 0, base))) * k for n, p in J.items()}, np.array((cx, 0, base))

NEXT = {'pelvis': 'neck_01', 'spine_01': 'spine_02', 'spine_02': 'spine_03', 'spine_03': 'neck_01', 'neck_01': 'head', 'head': 'crown',
        **{f'{a}_{s}': f'{b}_{s}' for s in SIDES for a, b in (('clavicle', 'upperarm'), ('upperarm', 'lowerarm'), ('lowerarm', 'hand'), ('hand', 'tip'), ('thigh', 'calf'), ('calf', 'foot'), ('foot', 'ball'))}}
REST = {n: np.array(p) for n, p in HEAD.items()}; REST['crown'] = np.array((0, HEAD['head'][1], 1.80))
for s in SIDES: REST['tip_' + s] = np.array(TAIL['middle_03_' + s])
FING = [n for n in NAMES if n.split('_')[0] in ('thumb', 'index', 'middle', 'ring', 'pinky')]

def moves(name, J):
    """Per bone: the affine move from the reference rest pose to this model's pose, as (A, from, to)."""
    M = {}
    for n, m in NEXT.items():
        a, b = REST[m] - REST[n], J[m] - J[n]; L = np.linalg.norm(b) / np.linalg.norm(a)
        s = n[-1]; g = 1 if s == 'l' else -1
        if n.startswith('hand'):
            t = np.array(LANDMARKS[name]['thumb'], float); t[0] *= g
            R = frame(b, t) @ frame(a, REST['index_01_' + s] - REST['pinky_01_' + s]).T
        elif n in ('pelvis', 'spine_01', 'spine_02', 'spine_03', 'head', 'neck_01'): R = np.eye(3)
        else: R = turn(a, b)
        M[n] = [R, L, n_(a), REST[n], J[n]]
    for s in SIDES:                                          # the forearm takes half of the wrist's twist
        ax = n_(J['hand_' + s] - J['lowerarm_' + s]); Q = M['hand_' + s][0] @ M['lowerarm_' + s][0].T
        tw = math.atan2(np.dot(ax, [Q[2, 1] - Q[1, 2], Q[0, 2] - Q[2, 0], Q[1, 0] - Q[0, 1]]), np.trace(Q) - 1 + 1e-9)
        M['lowerarm_' + s][0] = twist(ax, .5 * tw) @ M['lowerarm_' + s][0]
        M['ball_' + s] = [np.eye(3), 1.0, np.array((0, -1., 0)), REST['ball_' + s], J['ball_' + s]]
        for f in FING:
            if f.endswith(s): M[f] = M['hand_' + s]
    out = {}
    for n, (R, L, ax, p, q) in M.items(): out[n] = (R @ (np.eye(3) + (L - 1) * np.outer(ax, ax)), p, q)
    return out

def skin(P, W, M, back=False):
    out = np.zeros_like(P); As = []
    for i, n in enumerate(NAMES):
        A, p, q = M[n]
        if back: A, p, q = np.linalg.inv(A), q, p
        w = W[:, i:i + 1]; m = w[:, 0] > 0
        if m.any(): out[m] += w[m] * ((P[m] - p) @ A.T + q)
    return out

bpy.ops.wm.read_factory_settings(use_empty=True)
bpy.ops.import_scene.gltf(filepath=PLAYER)
arm = [o for o in bpy.data.objects if o.type == 'ARMATURE'][0]
for o in [o for o in bpy.data.objects if o.type == 'MESH' and o.name not in ('BatGloves',)]: bpy.data.objects.remove(o)
arm.data.pose_position = 'REST'

def bring(name):
    old = set(bpy.data.objects); bpy.ops.import_scene.gltf(filepath=f'{SRC}/{name}.glb'); new = [o for o in bpy.data.objects if o not in old]
    ob = [o for o in new if o.type == 'MESH'][0]; bpy.context.view_layer.objects.active = ob
    ob.data.transform(ob.matrix_world); ob.parent = None; ob.matrix_world.identity()
    mat = ob.data.materials[0]; img = {}
    for n in mat.node_tree.nodes:
        if n.type == 'TEX_IMAGE':
            to = {l.to_node.type for l in n.outputs['Color'].links}; img['normal' if 'NORMAL_MAP' in to else ('rough' if to & {'SEPARATE_COLOR', 'SEPRGB'} else 'color')] = n.image
    bm = bmesh.new(); bm.from_mesh(ob.data); bmesh.ops.remove_doubles(bm, verts=bm.verts[:], dist=1e-5); bm.to_mesh(ob.data); bm.free()
    if len(ob.data.polygons) > 13000:
        d = ob.modifiers.new('d', 'DECIMATE'); d.ratio = 12000 / len(ob.data.polygons); ob.select_set(True); bpy.ops.object.modifier_apply(modifier='d')
    return ob, img

def fit_model(name):
    ob, img = bring(name); me = ob.data
    P = np.empty(len(me.vertices) * 3); me.vertices.foreach_get('co', P); P = P.reshape(-1, 3)
    S = LANDMARKS[name]['tall'] / (P[:, 2].max() - P[:, 2].min()); J, org = joints(name, P, S); P = (P - org) * S
    M = moves(name, J)
    body = V[:13380]; bw = WM[:13380]; B = skin(body, bw, M)
    # neighbours on the reference body, near and facing the same way
    N = np.empty(len(me.vertices) * 3); me.vertices.foreach_get('normal', N); N = N.reshape(-1, 3)
    fa = [f for g, f, t in FACES if g == 'body']; BN = np.zeros_like(B)
    for f in fa:
        if max(f) < 13380:
            q = np.cross(B[f[2]] - B[f[0]], B[f[-1]] - B[f[1]])
            for i in f: BN[i] += q
    BN /= np.maximum(np.linalg.norm(BN, axis=1, keepdims=True), 1e-9)
    if np.mean(np.sum(BN * (B - B.mean(0)), 1)) < 0: BN = -BN
    d, idx = cKDTree(B).query(P, k=24)
    ok = np.clip(np.einsum('ijk,ik->ij', BN[idx], N) + .15, .02, 1); w = ok / (d ** 2 + 1e-5)
    W = np.einsum('ij,ijk->ik', w, bw[idx]); W /= W.sum(1, keepdims=True)
    e = np.empty(len(me.edges) * 2, int); me.edges.foreach_get('vertices', e); e = e.reshape(-1, 2)
    hand = np.zeros(len(P), bool)
    def along(p, a, b): return ((p - a) @ (b - a)) / np.dot(b - a, b - a)
    for s, g in (('l', 1), ('r', -1)):
        side = P[:, 0] * g > .02; t = along(P, J['hand_' + s], J['tip_' + s]); near = np.linalg.norm(P - J['hand_' + s] - np.clip(t, 0, 1.2)[:, None] * (J['tip_' + s] - J['hand_' + s]), axis=1) < .16
        hand |= side & near & (t > .02)
    for _ in range(4):                                       # even out the weights, but leave the fingers alone
        A = W.copy(); c = np.ones(len(P)); np.add.at(A, e[:, 0], W[e[:, 1]]); np.add.at(A, e[:, 1], W[e[:, 0]]); np.add.at(c, e[:, 0], 1); np.add.at(c, e[:, 1], 1)
        A /= c[:, None]; W[~hand] = A[~hand]
    gear = np.zeros((len(P), 4))
    gear[:, 3] = 1             # vertex colour: distances to the pad's top, back and bottom edges; alpha 0 is a keeper's glove
    for s, g in (('l', 1), ('r', -1)):
        side = P[:, 0] * g > 0
        if name in PADS:                                     # pads move with the shin, as one stiff piece
            K, A = J['calf_' + s], J['foot_' + s]; T = J['thigh_' + s]; z = P[:, 2]; ax = K[1] + (T[1] - K[1]) * np.clip((z - K[2]) / (T[2] - K[2]), 0, 1)
            pad = side & (z > A[2] + .03) & (z < K[2] + .16) & ((P[:, 1] < ax - .052) | (z < K[2] - .05))
            W[pad] = 0; W[pad, IDX['calf_' + s]] = 1; 
            far = lambda v: np.clip(.5 + v / .6, 0, 1); top = K[2] + (.205 if name == 'batter' else .135)      # distances from the edges of the pad, so the line drawn is straight
            gear[side, 0] = far(top - z)[side]; gear[side, 1] = far(ax + .012 - P[:, 1])[side]; gear[side, 2] = far(z - A[2] - .035)[side]
        if name == 'keeper': m = hand & side; W[m] = 0; W[m, IDX['hand_' + s]] = 1; gear[m, 3] = 0
    top4 = np.argsort(-W, 1)[:, :4]; K4 = np.zeros_like(W); np.put_along_axis(K4, top4, np.take_along_axis(W, top4, 1), 1); W = K4 / K4.sum(1, keepdims=True)
    R = skin(P, W, M, back=True)
    me.vertices.foreach_set('co', R.ravel())
    ca = me.color_attributes.new('gear', 'FLOAT_COLOR', 'POINT'); ca.data.foreach_set('color', gear.ravel()); me.color_attributes.active_color = ca
    if name == 'batter':                                     # hands come from our own batting gloves
        bm = bmesh.new(); bm.from_mesh(me); bm.verts.ensure_lookup_table(); cut = []
        for s, g in (('l', 1), ('r', -1)):
            t = along(P, J['hand_' + s], J['tip_' + s]); cut += [bm.verts[i] for i in np.nonzero((P[:, 0] * g > .2) & (t > .06))[0]]
        keep = np.ones(len(P), bool); keep[[v.index for v in cut]] = False; bmesh.ops.delete(bm, geom=cut, context='VERTS'); bm.to_mesh(me); bm.free(); W = W[keep]
    ob.name = me.name = name.capitalize(); ob.vertex_groups.clear()
    for i, n in enumerate(NAMES):
        v = np.nonzero(W[:, i] > .002)[0]
        if len(v):
            g = ob.vertex_groups.new(name=n)
            for q in v: g.add([int(q)], float(W[q, i]), 'REPLACE')
    for p in me.polygons: p.use_smooth = True
    if me.has_custom_normals: me.normals_split_custom_set([(0, 0, 0)] * len(me.loops))
    ob.parent = arm; ob.modifiers.new('Armature', 'ARMATURE').object = arm
    m = bpy.data.materials.new('Squad_' + name); m.use_nodes = True; me.materials.clear(); me.materials.append(m)
    print(name, len(me.polygons), 'faces, height', round(R[:, 2].max() - R[:, 2].min(), 3), 'moved by', round(float(np.linalg.norm(R - P, axis=1).mean()), 3))
    paint(name, img)

def paint(name, img):
    """Colour picture, plus a mask of what is kit (red), trim (green) and skin (blue) so the game can dress any team."""
    def get(i, mode='RGB'):
        i.filepath_raw = f'/tmp/sq_{name}.png'; i.file_format = 'PNG'; i.save(); return Image.open(i.filepath_raw).convert(mode)
    n = 1024; c = get(img['color']).resize((n, n), Image.LANCZOS); a = np.asarray(c, np.float32) / 255
    mx, mn = a.max(2), a.min(2); sat = (mx - mn) / np.maximum(mx, 1e-3); r, g, b = a[..., 0], a[..., 1], a[..., 2]
    st = lambda lo, hi, x: np.clip((x - lo) / (hi - lo), 0, 1)
    if name == 'umpire': kit = trim = np.zeros((n, n), np.float32)
    else:
        trim = st(.10, .22, g - r) * st(.40, .55, b) * st(.3, .5, sat)
        kit = st(.02, .06, b - r) * st(.52, .40, mx) * st(.12, .25, sat) * (1 - trim)
    skinm = st(.05, .12, r - b) * st(.16, .28, sat) * st(.12, .22, mx) * st(-.02, .03, r - g)
    m = np.dstack((kit, trim, skinm)); Image.fromarray((m * 255).astype(np.uint8)).resize((n // 2, n // 2), Image.BOX).save(f'{GAME}/art/sq_{name}_mask.png')
    c.save(f'{GAME}/art/sq_{name}.png')
    if 'normal' in img: get(img['normal']).resize((n, n), Image.LANCZOS).save(f'{GAME}/art/sq_{name}_n.png')

for k in LANDMARKS: fit_model(k)
arm.data.pose_position = 'POSE'
for i in list(bpy.data.images): bpy.data.images.remove(i)
bpy.ops.export_scene.gltf(filepath=f'{GAME}/models/squad.glb', export_animations=True, export_yup=True, export_apply=False, export_vertex_color='ACTIVE')
