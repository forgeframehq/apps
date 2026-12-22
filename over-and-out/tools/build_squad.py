"""Fits the Meshy cricketers to our own skeleton and packs them as game/models/squad.glb.

Each model arrives as a still figure with its arms out. It is given joints (LANDMARKS, read off a front view). A watertight
copy of it is weighted to those joints by Blender's bone heat, the weights are carried over to the detailed mesh, and the
figure is moved into the rest pose of the body in build_player.py, so every movement in the game works on it unchanged.
Kits are repainted in the model's own texture: the cloth's light and shade are kept, colours, trims and numbers are ours.

Usage: python build_squad.py <mpfb data dir> <player.glb> <folder with batter, bowler, fielder, keeper, umpire .glb> <game dir>
"""
import bpy, bmesh, sys, math, os, json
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


# more bones: a twist bone halfway down each forearm, so a turned wrist does not wring the arm
bpy.context.view_layer.objects.active = arm; bpy.ops.object.mode_set(mode='EDIT')
for s in SIDES:
    e = arm.data.edit_bones.new('twist_' + s); low = arm.data.edit_bones['lowerarm_' + s]
    e.head = (low.head + low.tail) / 2; e.tail = low.tail; e.roll = low.roll; e.parent = low
bpy.ops.object.mode_set(mode='OBJECT')
MAIN = ['pelvis', 'spine_01', 'spine_02', 'spine_03', 'neck_01', 'head'] + [f'{b}_{s}' for s in SIDES for b in ('clavicle', 'upperarm', 'lowerarm', 'hand', 'thigh', 'calf', 'foot', 'ball')]
FACES_WANTED = {'batter': 60000, 'bowler': 60000, 'fielder': 26000, 'keeper': 20000, 'umpire': 20000}
ALL = NAMES + ['twist_l', 'twist_r']

def bring(name):
    old = set(bpy.data.objects); bpy.ops.import_scene.gltf(filepath=f'{SRC}/{name}.glb'); new = [o for o in bpy.data.objects if o not in old]
    ob = [o for o in new if o.type == 'MESH'][0]; bpy.context.view_layer.objects.active = ob
    ob.data.transform(ob.matrix_world); ob.parent = None; ob.matrix_world.identity()
    mat = ob.data.materials[0]; img = {}
    for n in mat.node_tree.nodes:
        if n.type == 'TEX_IMAGE':
            to = {l.to_node.type for l in n.outputs['Color'].links}; img['normal' if 'NORMAL_MAP' in to else ('rough' if to & {'SEPARATE_COLOR', 'SEPRGB'} else 'color')] = n.image
    if ob.data.has_custom_normals: bpy.ops.object.select_all(action='DESELECT'); ob.select_set(True); bpy.ops.mesh.customdata_custom_splitnormals_clear()
    bm = bmesh.new(); bm.from_mesh(ob.data); bmesh.ops.remove_doubles(bm, verts=bm.verts[:], dist=1e-5)
    for f in bm.faces: f.smooth = True
    bm.normal_update()
    if len(bm.faces) < 20000:                                # a coarse model: cut finer, rounding the soft surfaces and leaving creases alone
        soft = [e for e in bm.edges if len(e.link_faces) == 2 and e.calc_face_angle(0) < .75]
        bmesh.ops.subdivide_edges(bm, edges=soft, cuts=1, use_grid_fill=True, smooth=1.0); bmesh.ops.triangulate(bm, faces=bm.faces[:])
    bm.to_mesh(ob.data); bm.free(); want = FACES_WANTED[name]
    if len(ob.data.polygons) > want * 1.05:
        d = ob.modifiers.new('d', 'DECIMATE'); d.ratio = want / len(ob.data.polygons); ob.select_set(True); bpy.ops.object.modifier_apply(modifier='d')
    return ob, img

def heat(P, F, J):
    for size in (.013, .010, .017, .022, .008):              # now and then the solver gives up; another grain gets it through
        W = _heat(P, F, J, size)
        if W is not None: return W
    raise SystemExit('no weights')
def _heat(P, F, J, size):
    """Bone-heat weights on a watertight copy, carried to the points P."""
    me = bpy.data.meshes.new('shell'); me.from_pydata(P.tolist(), [], F); sh = bpy.data.objects.new('shell', me); bpy.context.scene.collection.objects.link(sh)
    bpy.ops.object.select_all(action='DESELECT'); bpy.context.view_layer.objects.active = sh; sh.select_set(True)
    r = sh.modifiers.new('r', 'REMESH'); r.mode = 'VOXEL'; r.voxel_size = size; bpy.ops.object.modifier_apply(modifier='r')
    bm = bmesh.new(); bm.from_mesh(sh.data); left = set(bm.verts); best = []
    while left:                                              # the one big piece, without loose crumbs inside it
        todo = [left.pop()]; part = list(todo)
        while todo:
            for ed in todo.pop().link_edges:
                for v in ed.verts:
                    if v in left: left.discard(v); todo.append(v); part.append(v)
        if len(part) > len(best): best = part
    best = set(best); bmesh.ops.delete(bm, geom=[v for v in bm.verts if v not in best], context='VERTS'); bm.to_mesh(sh.data); bm.free()
    ad = bpy.data.armatures.new('j'); ao = bpy.data.objects.new('j', ad); bpy.context.scene.collection.objects.link(ao); bpy.context.view_layer.objects.active = ao
    bpy.ops.object.mode_set(mode='EDIT')
    for n in MAIN:
        e = ad.edit_bones.new(n); e.head = J[n]; e.tail = J[NEXT[n]] if n in NEXT else J[n] + np.array((0, -.07, -.01))
    e = ad.edit_bones; 
    for n in MAIN:
        p = {'spine_01': 'pelvis', 'spine_02': 'spine_01', 'spine_03': 'spine_02', 'neck_01': 'spine_03', 'head': 'neck_01'}.get(n)
        if n[-2:] in ('_l', '_r'): p = {'clavicle': 'spine_03', 'upperarm': 'clavicle_', 'lowerarm': 'upperarm_', 'hand': 'lowerarm_', 'thigh': 'pelvis', 'calf': 'thigh_', 'foot': 'calf_', 'ball': 'foot_'}[n[:-2]]; p = p + n[-1] if p.endswith('_') else p
        if p: e[n].parent = e[p]
    e['pelvis'].tail = J['spine_01']; bpy.ops.object.mode_set(mode='OBJECT')
    bpy.ops.object.select_all(action='DESELECT'); sh.select_set(True); ao.select_set(True); bpy.context.view_layer.objects.active = ao; bpy.ops.object.parent_set(type='ARMATURE_AUTO')
    Q = np.array([v.co[:] for v in sh.data.vertices]); WQ = np.zeros((len(Q), len(ALL))); nm = {g.index: ALL.index(g.name) for g in sh.vertex_groups}
    for v in sh.data.vertices:
        for g in v.groups: WQ[v.index, nm[g.group]] = g.weight
    good = WQ.sum(1) > .2; print('   shell', len(Q), 'unweighted', int((~good).sum()))
    if good.mean() < .9: [bpy.data.objects.remove(o) for o in (sh, ao)]; return None
    Q, WQ = Q[good], WQ[good]
    d, i = cKDTree(Q).query(P, k=8); w = 1 / (d ** 2 + 2e-5); W = np.einsum('ij,ijk->ik', w, WQ[i]); W /= W.sum(1, keepdims=True)
    for o in (sh, ao): bpy.data.objects.remove(o)
    return W

def fit_model(name):
    ob, img = bring(name); me = ob.data
    P = np.empty(len(me.vertices) * 3); me.vertices.foreach_get('co', P); P = P.reshape(-1, 3)
    S = LANDMARKS[name]['tall'] / (P[:, 2].max() - P[:, 2].min()); J, org = joints(name, P, S); P = (P - org) * S
    M = moves(name, J); F = [list(p.vertices) for p in me.polygons]
    W = heat(P, F, J)
    e = np.empty(len(me.edges) * 2, int); me.edges.foreach_get('vertices', e); e = e.reshape(-1, 2)
    def along(p, a, b): return ((p - a) @ (b - a)) / np.dot(b - a, b - a)
    def by_hand(s):                                          # distance from the line of the hand, so a wide-set foot is not taken for one
        a, b = J['hand_' + s], J['tip_' + s]; return np.linalg.norm(P - a - np.clip(along(P, a, b), 0, 1.3)[:, None] * (b - a), axis=1) < .15
    def even(W, times, keep=None):
        for _ in range(times):
            A = W.copy(); c = np.ones(len(P)); np.add.at(A, e[:, 0], W[e[:, 1]]); np.add.at(A, e[:, 1], W[e[:, 0]]); np.add.at(c, e[:, 0], 1); np.add.at(c, e[:, 1], 1)
            A /= c[:, None]; W = A if keep is None else np.where(keep[:, None], W, A)
        return W
    hd = P[:, 2] > J['head'][2] + .035; W[hd] = 0; W[hd, ALL.index('head')] = 1      # helmet and skull stay stiff
    W = even(W, 5)
    for s, g in (('l', 1), ('r', -1)):
        side = P[:, 0] * g > 0; lo, tw = ALL.index('lowerarm_' + s), ALL.index('twist_' + s)
        t = along(P, J['lowerarm_' + s], J['hand_' + s]); k = np.clip((t - .30) / .50, 0, 1); k = k * k * (3 - 2 * k)
        W[:, tw] = W[:, lo] * k; W[:, lo] *= 1 - k
        t = along(P, J['hand_' + s], J['tip_' + s]); m = side & by_hand(s) & (t > .10); W[m] = 0; W[m, ALL.index('hand_' + s)] = 1
        if name in PADS:                                     # pads move with the shin, as one stiff piece
            K, A, T = J['calf_' + s], J['foot_' + s], J['thigh_' + s]; z = P[:, 2]; ax = K[1] + (T[1] - K[1]) * np.clip((z - K[2]) / (T[2] - K[2]), 0, 1)
            pad = side & (z > A[2] + .03) & (z < K[2] + .20) & ((P[:, 1] < ax - .055) | (z < K[2] - .06)); k = .7 * np.clip((z[pad] - K[2] - .02) / .15, 0, 1); W[pad] = 0; W[pad, ALL.index('calf_' + s)] = 1 - k; W[pad, ALL.index('thigh_' + s)] = k      # the flap above the knee gives with the thigh
    top4 = np.argsort(-W, 1)[:, :4]; K4 = np.zeros_like(W); np.put_along_axis(K4, top4, np.take_along_axis(W, top4, 1), 1); W = K4 / K4.sum(1, keepdims=True)
    Wm = W[:, :len(NAMES)].copy()
    for s in SIDES: Wm[:, IDX['lowerarm_' + s]] += W[:, ALL.index('twist_' + s)]
    R = skin(P, Wm, M, back=True)
    N = np.empty(len(me.vertices) * 3); me.vertices.foreach_get('normal', N); N = N.reshape(-1, 3)
    paint(name, img, me, P, N, J)
    me.vertices.foreach_set('co', R.ravel())
    if name == 'batter':                                     # hands come from our own batting gloves, whose fingers close
        bm = bmesh.new(); bm.from_mesh(me); bm.verts.ensure_lookup_table(); cut = []
        for s, g in (('l', 1), ('r', -1)):
            t = along(P, J['hand_' + s], J['tip_' + s]); cut += [bm.verts[i] for i in np.nonzero((P[:, 0] * g > .2) & by_hand(s) & (t > .04))[0]]
        keep = np.ones(len(P), bool); keep[[v.index for v in cut]] = False; bmesh.ops.delete(bm, geom=cut, context='VERTS'); bm.to_mesh(me); bm.free(); W = W[keep]
    ob.name = me.name = name.capitalize(); ob.vertex_groups.clear()
    for i, n in enumerate(ALL):
        v = np.nonzero(W[:, i] > .002)[0]
        if len(v):
            g = ob.vertex_groups.new(name=n)
            for q in v: g.add([int(q)], float(W[q, i]), 'REPLACE')
    for p in me.polygons: p.use_smooth = True
    ob.parent = arm; ob.modifiers.new('Armature', 'ARMATURE').object = arm
    m = bpy.data.materials.new('Squad_' + name); me.materials.clear(); me.materials.append(m)
    print(name, len(me.polygons), 'faces, moved by', round(float(np.linalg.norm(R - P, axis=1).mean()), 3), flush=True)

# ---------------------------------------------------------------- kits
from PIL import ImageDraw, ImageFont, ImageFilter
KITS = {  # shirt, dark, trim, pads and helmet, back name, number
    'herons': ((38, 74, 134), (20, 40, 80), (250, 204, 72), (27, 44, 88), 'ADEBO', 63), 'kites': ((112, 28, 44), (64, 16, 27), (246, 214, 160), (70, 16, 32), 'TALLIS', 52),
    'otters': ((20, 112, 74), (10, 62, 46), (240, 244, 226), (14, 74, 54), 'LINDQVIST', 71), 'embers': ((56, 58, 68), (30, 31, 38), (240, 122, 32), (36, 37, 46), 'MARLOWE', 84)}
FONT = GAME + '/art/BarlowCondensed-ExtraBold.ttf'
def spread(me, n, cols):
    """Lays per-point values out on the texture, a little past every seam."""
    uv = me.uv_layers.active.data; me.calc_loop_triangles(); out = np.zeros((n, n, cols.shape[1]), np.float32); got = np.zeros((n, n), bool)
    for tri in me.loop_triangles:
        q = np.array([uv[l].uv[:] for l in tri.loops]) * (n, -n) + (0, n); c = cols[list(tri.vertices)]
        x0, y0 = np.maximum(np.floor(q.min(0)).astype(int) - 1, 0); x1, y1 = np.minimum(np.ceil(q.max(0)).astype(int) + 2, n)
        if x1 <= x0 or y1 <= y0: continue
        gx, gy = np.meshgrid(np.arange(x0, x1) + .5, np.arange(y0, y1) + .5); (ax, ay), (bx, by), (cx, cy) = q; den = (by - cy) * (ax - cx) + (cx - bx) * (ay - cy)
        if abs(den) < 1e-9: continue
        l1 = ((by - cy) * (gx - cx) + (cx - bx) * (gy - cy)) / den; l2 = ((cy - ay) * (gx - cx) + (ax - cx) * (gy - cy)) / den; l3 = 1 - l1 - l2
        inside = (l1 >= -.001) & (l2 >= -.001) & (l3 >= -.001); m = inside
        out[y0:y1, x0:x1][m] = (l1[..., None] * c[0] + l2[..., None] * c[1] + l3[..., None] * c[2])[m]; got[y0:y1, x0:x1] |= inside
    from scipy.ndimage import distance_transform_edt
    ix = distance_transform_edt(~got, return_distances=False, return_indices=True); return out[ix[0], ix[1]], got
def paint(name, img, me, P, N, J):
    def get(i, mode='RGB'):
        i.filepath_raw = f'/tmp/sq_{name}.png'; i.file_format = 'PNG'; i.save(); return Image.open(i.filepath_raw).convert(mode)
    n = 2048 if name in ('batter', 'bowler') else 1024
    a = np.asarray(get(img['color']).resize((n, n), Image.LANCZOS), np.float32) / 255
    if 'normal' in img: get(img['normal']).resize((n, n), Image.LANCZOS).save(f'{GAME}/art/sq_{name}_n.jpg', quality=92)
    st = lambda lo, hi, x: np.clip((x - lo) / (hi - lo), 0, 1); smooth = lambda lo, hi, x: st(lo, hi, x) ** 2 * (3 - 2 * st(lo, hi, x))
    k = 2048 if name == 'batter' else 1024; Q, got = spread(me, k, np.hstack((P, N))); from scipy.ndimage import distance_transform_edt, binary_erosion; full = np.asarray(Image.fromarray(got).resize((n, n))); full = binary_erosion(full, iterations=2) if name == 'batter' else full; ix = distance_transform_edt(~full, return_distances=False, return_indices=True)
    if 'normal' in img: q = np.asarray(Image.open(f'{GAME}/art/sq_{name}_n.jpg')); Image.fromarray(q[ix[0], ix[1]]).save(f'{GAME}/art/sq_{name}_n.jpg', quality=92)
    up = lambda c: np.asarray(Image.fromarray(c).resize((n, n), Image.BILINEAR)) if n != k else c
    X, Y, Z, NX, NY = (up(Q[..., i]) for i in (0, 1, 2, 3, 4)); AX = np.abs(X); sgn = np.sign(X)
    r, g, b = a[..., 0], a[..., 1], a[..., 2]; mx, mn = a.max(2), a.min(2); sat = (mx - mn) / np.maximum(mx, 1e-3); L = a @ np.array((.3, .55, .15), np.float32)
    trim = st(.06, .30, (g - r)) * st(.25, .40, b); navy = st(.0, .045, b - r) * st(.60, .45, mx) * st(.08, .20, sat); kit = np.maximum(trim, navy)
    hand = AX > .5 * (J['hand_l'][0] + J['lowerarm_l'][0]); head = Z > J['neck_01'][2] + (.07 if name in PADS else .05)
    if name == 'umpire':                                     # all black, whatever the sample wore
        cloth = ((Z < J['neck_01'][2] + .01) & ~hand & (Z > J['foot_l'][2] - .01)) | (Z > J['head'][2] + .10) | ((Z > J['head'][2] + .04) & (np.hypot(X, Y - J['head'][1]) > .115))
        ref = np.median(L[cloth & (Z > .9)]); d = np.clip(L / max(ref, .02), .55, 1.5)[..., None]; skinny = st(.06, .16, r - b)
        a = np.where(cloth[..., None] & (skinny[..., None] < .5), np.array((.075, .08, .09)) * (.55 + .5 * d), a)
        Image.fromarray((np.clip(a, 0, 1) * 255).astype(np.uint8)).save(f'{GAME}/art/sq_{name}.jpg', quality=93); return
    kit = kit * ~(hand & (name == 'batter')); kL, tL = np.median(L[(navy > .9) & (trim < .1) & ~head]), np.median(L[trim > .9]) if (trim > .9).any() else .5
    det = np.clip(L / np.maximum(kL * (1 - trim) + tL * trim, .01), .35, 1.7); soft = np.asarray(Image.fromarray(det).resize((n // 32, n // 32), Image.BOX).resize((n, n), Image.BICUBIC))
    det = np.clip(1 + (det - soft) * 1.0 + (soft - 1) * .55, .45, 1.45)
    legs = Z < J['pelvis'][2] - .02; K, A, T = J['calf_l'], J['foot_l'], J['thigh_l']; pad = np.zeros((n, n), bool)
    if name in PADS: ax = K[1] + (T[1] - K[1]) * st(K[2], T[2], Z); pad = legs & (Z < K[2] + .21) & (Y < ax - .045)
    # piping down the leg, on the outside, at a steady distance from the front
    kx = np.where(Z > K[2], K[0] + (T[0] - K[0]) * st(K[2], T[2], Z), K[0] + (A[0] - K[0]) * st(K[2], A[2], Z)); ky = np.where(Z > K[2], K[1] + (T[1] - K[1]) * st(K[2], T[2], Z), K[1] + (A[1] - K[1]) * st(K[2], A[2], Z))
    ang = np.degrees(np.arctan2(Y - ky, AX - kx)); leg = legs & ~pad; line = lambda c, w: smooth(w + 1.6, w, np.abs(ang - c)) * leg * (Z < J['pelvis'][2] - .06) * ((Z > K[2] + .02) if name in PADS else 1)
    sl = ((AX - J['upperarm_l'][0]) * (J['lowerarm_l'][0] - J['upperarm_l'][0]) + (Z - J['upperarm_l'][2]) * (J['lowerarm_l'][2] - J['upperarm_l'][2])) / ((J['lowerarm_l'][0] - J['upperarm_l'][0]) ** 2 + (J['lowerarm_l'][2] - J['upperarm_l'][2]) ** 2)
    sleeve = (AX > J['upperarm_l'][0] + .02) & ~legs & ~hand; end = np.percentile(sl[sleeve & (kit > .8)], 99.3)
    cuff = smooth(end - .085, end - .075, sl) * smooth(end - .035, end - .045, sl) * sleeve; flank = smooth(.42, .30, np.abs(NY)) * (~legs) * (AX < J['upperarm_l'][0] + .02) * (Z < J['upperarm_l'][2] - .10) * (~head) * smooth(J['pelvis'][2] + .10, J['pelvis'][2] + .16, Z)
    for team, (main, dark, trimc, padc, word, num) in KITS.items():
        c = lambda t: np.array(t, np.float32) / 255; base = np.broadcast_to(c(main), a.shape).copy()
        def lay(col, m): base[:] = base * (1 - m[..., None]) + c(col) * m[..., None]
        lay(dark, flank * .85); lay(padc, (pad | head).astype(np.float32)); lay(trimc, np.clip(line(14, 3.2) + line(-2, 3.2), 0, 1)); lay(trimc, cuff)
        def stamp(txt, size, cx, z, back, col=trimc):         # letters, laid flat on the back or the chest
            f = ImageFont.truetype(FONT, 400); w = int(f.getlength(txt)) + 60; t = Image.new('L', (w, 440), 0); ImageDraw.Draw(t).text((w / 2, 220), txt, font=f, fill=255, anchor='mm'); t = np.asarray(t.filter(ImageFilter.GaussianBlur(1)), np.float32) / 255
            s = 290 / size; u = (X - cx) * (1 if back else -1) * -1 * s + w / 2 if False else ((X - cx) * s * (-1 if back else 1) + w / 2); v = 220 - (Z - z) * s
            ok = (u > 0) & (u < w - 1) & (v > 0) & (v < 439) & ((NY > .12) if back else (NY < -.12)) & ~legs & (AX < J['upperarm_l'][0] + .06); m = np.zeros((n, n), np.float32); m[ok] = t[v[ok].astype(int), u[ok].astype(int)]; lay(col, m)
        top = J['upperarm_l'][2]; stamp(str(num), .205, 0, top - .185, True, (244, 244, 240) if team != 'otters' else trimc); stamp(word, .052, 0, top - .035, True); stamp(team.upper(), .050, 0, top - .175, False)
        out = a * (1 - kit[..., None]) + np.clip(base * det[..., None], 0, 1) * kit[..., None]
        if name == 'batter': w = (mx > .55) & (sat < .16) & ~head; out[w] = out[w] * np.array((.80, .80, .78))      # whites that keep their shading in the sun
        else: w = (Z < A[2] + .05) & (mx > .5); out[w] = out[w] * .80
        if name == 'batter':                                 # plain white shoes with grey detail
            w = Z < A[2] + .035; out[w] = (.30 + .50 * np.clip(L[w] / .8, 0, 1))[:, None] * np.array((1, .99, .96))
        if name == 'batter':                                 # a warmer, browner skin than the sample's
            w = (st(.08, .16, r - b) * (kit < .3))[..., None]; out = out * (1 - w) + out * np.array((.70, .60, .53)) * w
        out = out[ix[0], ix[1]]                              # colours run on past each seam, so no pale specks when seen from afar
        Image.fromarray((np.clip(out, 0, 1) * 255).astype(np.uint8)).save(f'{GAME}/art/sq_{name}_{team}.jpg', quality=93)

for k in LANDMARKS: fit_model(k)
arm.data.pose_position = 'POSE'
for i in list(bpy.data.images): bpy.data.images.remove(i)
bpy.ops.export_scene.gltf(filepath=f'{GAME}/models/squad.glb', export_animations=True, export_yup=True, export_apply=False)
