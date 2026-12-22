"""Builds the cricketer model (game/models/player.glb) from CC0 parts.

Body shape, skeleton and skin weights: MakeHuman / MPFB data (CC0).
Clothes, shoes, helmet, pads, gloves, bat: made here.
Running and idle clips: Quaternius Universal Animation Library (CC0), refitted by build_clips().

Usage: python build_player.py <mpfb data dir> <UAL1_Standard.glb> <output.glb>
"""
import bpy, bmesh, sys, json, gzip, math
import numpy as np
from mathutils import Vector, Matrix, Quaternion

DATA, UAL, OUT = sys.argv[1:4]
DATA = DATA.rstrip('/') + '/'
SIDES = ('l', 'r')

# ---------------------------------------------------------------- body data
def load_base():
    verts, faces, uvs, group = [], [], [], None
    for line in open(DATA + '3dobjs/base.obj'):
        p = line.split()
        if not p: continue
        if p[0] == 'v':
            x, y, z = map(float, p[1:4]); verts.append((x * .1, -z * .1, y * .1))
        elif p[0] == 'vt': uvs.append((float(p[1]), float(p[2])))
        elif p[0] == 'g': group = p[1]
        elif p[0] == 'f':
            c = [q.split('/') for q in p[1:]]
            faces.append((group, [int(q[0]) - 1 for q in c], [int(q[1]) - 1 if len(q) > 1 and q[1] else 0 for q in c]))
    return np.array(verts), faces, uvs

def target(v, path, amount):
    with gzip.open(DATA + 'targets/' + path + '.target.gz', 'rt') as f:
        for line in f:
            p = line.split()
            if len(p) == 4 and not line.startswith('#'):
                x, y, z = map(float, p[1:])
                v[int(p[0])] += np.array((x * .1, -z * .1, y * .1)) * amount

V, FACES, UVS = load_base()
for race, a in (('asian', .30), ('caucasian', .40), ('african', .30)):
    target(V, f'macrodetails/{race}-male-young', a)
target(V, 'macrodetails/universal-male-young-averagemuscle-averageweight', .25)
target(V, 'macrodetails/universal-male-young-maxmuscle-averageweight', .40)
target(V, 'macrodetails/universal-male-young-maxmuscle-maxweight', .35)
target(V, 'macrodetails/height/male-young-averagemuscle-averageweight-maxheight', .28)
target(V, 'chin/chin-width-incr', .3)

rig = json.load(open(DATA + 'rigs/standard/rig.game_engine.json')); rig = rig.get('bones', rig)
groups = json.load(open(DATA + 'mesh_metadata/basemesh_vertex_groups.json'))
def joint(e):
    if e.get('strategy') == 'CUBE' and 'cube_name' in e:
        a, b = groups[e['cube_name']][0]; return V[a:b + 1].mean(0)
    if e.get('strategy') == 'VERTEX': return V[e['vertex_index']]
    if e.get('strategy') == 'MEAN': return V[e['vertex_indices']].mean(0)
    return np.array(e['default_position'])
HEAD, TAIL = {}, {}
for n, b in rig.items():
    HEAD[n], TAIL[n] = joint(b['head']), joint(b['tail'])

lo = V[:13380, 2].min(); hi = V[:13380, 2].max()
S = 1.82 / (hi - lo)
OFF = np.array((0, 0, lo - .018 / S))                       # leaves room for the shoe sole
fit = lambda p: (p - OFF) * S
V = fit(V); HEAD = {k: fit(v) for k, v in HEAD.items()}; TAIL = {k: fit(v) for k, v in TAIL.items()}

W = json.load(open(DATA + 'rigs/standard/weights.game_engine.json')); W = W.get('weights', W)
NAMES = [n for n in rig if n != 'Root']
WM = np.zeros((len(V), len(NAMES)))
for i, n in enumerate(NAMES):
    for v, w in W.get(n, []): WM[v, i] = w
WM /= np.maximum(WM.sum(1, keepdims=True), 1e-6)
IDX = {n: i for i, n in enumerate(NAMES)}
def share(names): return WM[:, [IDX[n] for n in names]].sum(1)

# ---------------------------------------------------------------- blender helpers
bpy.ops.wm.read_factory_settings(use_empty=True)
scene = bpy.context.scene

def material(name, rgb=(1, 1, 1), rough=.8, metal=0.0, vcol=False):
    m = bpy.data.materials.get(name)
    if m: return m
    m = bpy.data.materials.new(name); m.use_nodes = True
    b = m.node_tree.nodes['Principled BSDF']
    b.inputs['Base Color'].default_value = (*rgb, 1); b.inputs['Roughness'].default_value = rough
    b.inputs['Metallic'].default_value = metal
    m.use_backface_culling = False
    return m

arm_data = bpy.data.armatures.new('Rig'); arm = bpy.data.objects.new('Rig', arm_data)
scene.collection.objects.link(arm); bpy.context.view_layer.objects.active = arm
bpy.ops.object.mode_set(mode='EDIT')
for n in rig:
    if n == 'Root': continue
    e = arm_data.edit_bones.new(n); e.head = HEAD[n]; e.tail = TAIL[n]; e.roll = rig[n].get('roll') or 0
for n in rig:
    p = rig[n].get('parent')
    if n != 'Root' and p and p != 'Root': arm_data.edit_bones[n].parent = arm_data.edit_bones[p]
bpy.ops.object.mode_set(mode='OBJECT')

def finish(bm, name, mats, smooth=True):
    me = bpy.data.meshes.new(name); bm.to_mesh(me); bm.free()
    ob = bpy.data.objects.new(name, me); scene.collection.objects.link(ob)
    for m in mats: me.materials.append(m)
    for p in me.polygons: p.use_smooth = smooth
    return ob

def bind(ob):
    ob.parent = arm
    ob.modifiers.new('Armature', 'ARMATURE').object = arm

def rigid(ob, bone):
    g = ob.vertex_groups.new(name=bone); g.add(range(len(ob.data.vertices)), 1.0, 'REPLACE'); bind(ob)

def make_bm(group, keep):
    """bmesh of the faces of an obj group whose every corner passes keep; keeps weights and uvs."""
    bm = bmesh.new(); dl = bm.verts.layers.deform.new(); uv = bm.loops.layers.uv.new('UVMap'); src = {}
    for g, f, t in FACES:
        if g != group or not all(keep[i] for i in f): continue
        for i in f:
            if i not in src:
                v = bm.verts.new(V[i]); src[i] = v
                for k in np.nonzero(WM[i] > .004)[0]: v[dl][int(k)] = float(WM[i, k])
        try: face = bm.faces.new([src[i] for i in f])
        except ValueError: continue
        for l, ti in zip(face.loops, t): l[uv].uv = UVS[ti]
    bm.normal_update()
    return bm, dl, uv

def add_groups(ob):
    for n in NAMES: ob.vertex_groups.new(name=n)

def bone_share(v, dl, names): return sum(v[dl].get(IDX[n], 0) for n in names)
def smooth_verts(bm, vs, n, f=.5):
    for _ in range(n): bmesh.ops.smooth_vert(bm, verts=vs, factor=f, use_axis_x=True, use_axis_y=True, use_axis_z=True)

def tube(bm, pts, r, mat=0, n=6):
    rings = []
    for i, p in enumerate(pts):
        d = (pts[min(i + 1, len(pts) - 1)] - pts[max(i - 1, 0)]).normalized(); u = d.orthogonal().normalized(); w = d.cross(u)
        if rings: 
            u = (pu - d * pu.dot(d)).normalized(); w = d.cross(u)
        pu = u; rings.append([bm.verts.new(p + (u * math.cos(2 * math.pi * k / n) + w * math.sin(2 * math.pi * k / n)) * r) for k in range(n)])
    for a, b in zip(rings, rings[1:]):
        for k in range(n): bm.faces.new((a[k], a[(k + 1) % n], b[(k + 1) % n], b[k])).material_index = mat
    for e in (rings[0][::-1], rings[-1]): bm.faces.new(e).material_index = mat

LEG = [f'{b}_{s}' for b in ('thigh', 'calf', 'foot', 'ball') for s in SIDES]
FOOT = [f'{b}_{s}' for b in ('foot', 'ball') for s in SIDES]
UPARM = [f'upperarm_{s}' for s in SIDES]
ARM = UPARM + [f'lowerarm_{s}' for s in SIDES]
FINGERS = [n for n in NAMES if n.split('_')[0] in ('thumb', 'index', 'middle', 'ring', 'pinky')]
HAND = [f'hand_{s}' for s in SIDES] + FINGERS

def frac_along(co, bone):
    a, b = HEAD[bone], TAIL[bone]; d = b - a; return float(np.dot(np.array(co) - a, d) / np.dot(d, d))

# ---------------------------------------------------------------- skin: head, neck, arms
SLEEVE = .70
keep = np.zeros(len(V), bool)
sh_head, sh_arm, sh_low = share(['head', 'neck_01']), share(ARM), share(HAND + ['lowerarm_l', 'lowerarm_r'])
for i in range(13380):
    if sh_head[i] > .2: keep[i] = True
    elif V[i][2] > HEAD['clavicle_l'][2] - .02 and abs(V[i][0]) < .15: keep[i] = True       # neck opening
    elif sh_arm[i] + sh_low[i] > .5:
        s = 'l' if V[i][0] > 0 else 'r'
        keep[i] = sh_low[i] > .3 or frac_along(V[i], 'upperarm_' + s) > SLEEVE - .28
bm, dl, uv = make_bm('body', keep)
skin = finish(bm, 'Skin', [material('Skin', (.45, .27, .18), .62)]); add_groups(skin); bind(skin)

# eyes
bm = bmesh.new(); uv = bm.loops.layers.uv.new('UVMap')
for s in SIDES:
    a, b = groups[f'helper-{s}-eye'][0]; c = V[a:b + 1].mean(0); r = (V[a:b + 1].max(0) - V[a:b + 1].min(0)).max() / 2
    before = set(bm.verts)
    bmesh.ops.create_uvsphere(bm, u_segments=16, v_segments=12, radius=r * .985, matrix=Matrix.Translation(c) @ Matrix.Rotation(math.pi / 2, 4, 'X'))
    for f in {f for v in bm.verts if v not in before for f in v.link_faces}:
        ang = 0
        for v in f.verts: ang = max(ang, math.degrees(math.acos(max(-1, min(1, (c[1] - v.co.y) / (r * .985))))))
        f.material_index = 2 if ang < 16 else (1 if ang < 32 else 0)
eyes = finish(bm, 'Eyes', [material('EyeWhite', (.86, .84, .80), .25), material('Iris', (.12, .055, .02), .2), material('Pupil', (.004, .004, .004), .1)])
rigid(eyes, 'head')

# ---------------------------------------------------------------- clothes
def cloth_uv(bm, uv, dl, skip=lambda f: False):
    """Kit atlas: left half front, right half back, bottom strip sleeves/trousers sides kept inside the same projection."""
    for f in bm.faces:
        if skip(f): continue
        c = f.calc_center_median(); arm_f = sum(bone_share(v, dl, ARM) for v in f.verts) / len(f.verts)
        n = f.normal
        for l in f.loops:
            p = l.vert.co
            if arm_f > .6:
                s = 'l' if c.x > 0 else 'r'
                l[uv].uv = (.02 + .1 * (p.y + .15) / .3, .02 + .16 * max(0, min(1, 1 - frac_along(p, 'upperarm_' + s))))
            else:
                w = .27 * (1 if p.z > .8 else 1)
                x = max(-w, min(w, p.x)) / w
                v = .2 + .8 * max(0, min(1, (p.z - .84) / (1.58 - .84)))
                l[uv].uv = (.25 + .245 * x, v) if n.y < 0 else (.75 - .245 * x, v)

def folds(bm, uv, depth, relay=None):
    """Real folds: one finer cut of the mesh, then each point moves along its normal by depth(point, normal)."""
    bmesh.ops.subdivide_edges(bm, edges=bm.edges[:], cuts=1, use_grid_fill=True, smooth=.6)
    bm.normal_update()
    if relay: relay()                                        # lay the artwork out again before the cloth is creased, so lettering stays straight
    bm.normal_update(); move = [(v, v.normal * depth(v.co, v.normal)) for v in bm.verts]
    for v, m in move: v.co += m
    bm.normal_update()
def wob(p, f, k=0.0):
    from mathutils import noise
    return noise.noise(Vector((p.x * f + k, p.y * f - k, p.z * f + 2 * k)))
ridge = lambda x: 1 - 2 * abs(math.sin(math.pi * x)) ** .7                 # round tops, sharp valleys
bump = lambda x, c, w: math.exp(-((x - c) / w) ** 2)

HIP = float(HEAD['thigh_l'][2])
keep = np.zeros(len(V), bool)
t0, t1 = groups['helper-tights'][0]
sh_leg = share(LEG)
for i in range(t0, t1 + 1): keep[i] = V[i][2] > HIP - .16 and share(['lowerarm_l', 'lowerarm_r'])[i] < .8
bm, dl, uv = make_bm('helper-tights', keep)
# sleeve and hem cuts
for s in SIDES:
    d = Vector(TAIL['upperarm_' + s] - HEAD['upperarm_' + s]); p = Vector(HEAD['upperarm_' + s]) + d * SLEEVE
    sel = [f for f in bm.faces if (f.calc_center_median().x > 0) == (s == 'l') and sum(bone_share(v, dl, ARM) for v in f.verts) / len(f.verts) > .45]
    geom = list({e for f in sel for e in f.edges} | {v for f in sel for v in f.verts}) + sel
    bmesh.ops.bisect_plane(bm, geom=geom, plane_co=p, plane_no=d.normalized(), clear_outer=True)
bmesh.ops.bisect_plane(bm, geom=bm.verts[:] + bm.edges[:] + bm.faces[:], plane_co=(0, 0, HIP - .065), plane_no=(0, 0, -1), clear_outer=True)
bmesh.ops.bisect_plane(bm, geom=bm.verts[:] + bm.edges[:] + bm.faces[:], plane_co=(0, 0, HEAD['neck_01'][2] + .002), plane_no=(0, -.50, 1), clear_outer=True)
bmesh.ops.remove_doubles(bm, verts=bm.verts[:], dist=.0004)
loose = [v for v in bm.verts if not v.link_faces]; bmesh.ops.delete(bm, geom=loose, context='VERTS')
smooth_verts(bm, [v for v in bm.verts if not v.is_boundary], 6)
bm.normal_update()
chest_z = float(HEAD['spine_03'][2]) + .14
mid_y = float(HEAD['spine_02'][1])
for v in bm.verts:
    s = 'l' if v.co.x > 0 else 'r'; a = bone_share(v, dl, ARM)
    push = .012 + (.008 if a < .5 and v.co.z < chest_z else 0)
    v.co += v.normal * push
    if a > .5:                                              # loose sleeve
        t = max(0, frac_along(v.co, 'upperarm_' + s)); ax = Vector(HEAD['upperarm_' + s]) + Vector(TAIL['upperarm_' + s] - HEAD['upperarm_' + s]) * t
        r = v.co - ax
        if r.length > 1e-4: v.co = ax + r.normalized() * max(r.length, .062 + .014 * t)
    elif v.co.z < chest_z:                                  # cloth hangs straight from the chest
        k = min(1, (chest_z - v.co.z) / .12); q = Vector((v.co.x / .168, (v.co.y - mid_y) / .118))
        if q.length < 1 and q.length > .01:
            q = q.normalized() * (q.length + (1 - q.length) * k); v.co.x, v.co.y = q.x * .168, mid_y + q.y * .118
smooth_verts(bm, [v for v in bm.verts if not v.is_boundary], 3, .4)
# collar
neck_edges = [e for e in bm.edges if e.is_boundary and min(v.co.z for v in e.verts) > HEAD['clavicle_l'][2] - .02 and abs(e.verts[0].co.x) < .13]
ring = bmesh.ops.extrude_edge_only(bm, edges=neck_edges)['geom']
nv = [g for g in ring if isinstance(g, bmesh.types.BMVert)]; nc = sum((v.co for v in nv), Vector()) / max(1, len(nv))
collar = [g for g in ring if isinstance(g, bmesh.types.BMFace)]
nr = sum(math.hypot(v.co.x - nc.x, v.co.y - nc.y) for v in nv) / max(1, len(nv))
for v in nv:                                                # an even, slightly forward-dipping ring
    a = math.atan2(v.co.y - nc.y, v.co.x - nc.x); r = .5 * nr + .5 * math.hypot(v.co.x - nc.x, v.co.y - nc.y)
    v.co = Vector((nc.x + r * math.cos(a), nc.y + r * math.sin(a), nc.z + .50 * (v.co.y - nc.y)))
for v in nv:
    o = Vector((v.co.x - nc.x, v.co.y - nc.y, 0)); v.co += Vector((0, 0, .017)) - o * .06
    src = [e.other_vert(v) for e in v.link_edges if e.other_vert(v) not in nv]
    if src:
        for k, w in src[0][dl].items(): v[dl][k] = w
ring2 = bmesh.ops.extrude_edge_only(bm, edges=[e for e in bm.edges if e.is_boundary and all(v in set(nv) for v in e.verts)])['geom']
nv2 = [g for g in ring2 if isinstance(g, bmesh.types.BMVert)]
for v in nv2:
    o = Vector((v.co.x - nc.x, v.co.y - nc.y, 0)); v.co += Vector((0, 0, -.027 - .012 * max(0, -o.normalized().y))) + o.normalized() * .020
    src = [e.other_vert(v) for e in v.link_edges if e.other_vert(v) in nv]
    if src:
        for k, w in src[0][dl].items(): v[dl][k] = w
collar += [g for g in ring2 if isinstance(g, bmesh.types.BMFace)]
bmesh.ops.recalc_face_normals(bm, faces=bm.faces[:]); bm.normal_update()
if sum((f.calc_center_median() - Vector((0, mid_y, f.calc_center_median().z))).dot(f.normal) for f in bm.faces) < 0:
    bmesh.ops.reverse_faces(bm, faces=bm.faces[:])
cloth_uv(bm, uv, dl)
for f in collar:
    if f.is_valid:
        for l in f.loops: l[uv].uv = (.1445, .1)                  # the trim colour
def shirt_fold(p, n):
    side = 1 if p.x > 0 else -1; S = Vector(HEAD['upperarm_l']); ax = abs(p.x)
    if ax > S.x + .015 and p.z > S.z - .20:                                # sleeve: a few rings, most near the armpit
        t = (Vector((ax, p.y, p.z)) - S).length
        return .0045 * ridge(t * 17 + 1.3 * wob(p, 9)) * max(.25, 1 - t * 3)
    if p.z > HEAD['clavicle_l'][2] - .02: return 0.0
    h = p.z - HIP; back = 1 if p.y > mid_y else 0
    pit = Vector((ax - .15, 0, p.z - (S.z - .13))); a = math.atan2(pit.z, -pit.x + .02)      # fans out from the armpit
    fan = .0060 * ridge(a * 3.1 + 1.2 * wob(p, 6, 3)) * bump(pit.length, .13, .09)
    waist = .0075 * ridge(h * 11 + ax * (3.2 if back else 4.5) + 1.7 * wob(p, 5, 7)) * bump(h, .10, .11) * (.45 + min(1, ax * 6))
    drape = .0050 * math.sin(math.atan2(p.y - mid_y, p.x) * 9 + 3 * wob(p, 4, 1)) * max(0, min(1, (.14 - h) / .18))
    return fan + waist + drape - .012 * max(0, min(1, (.02 - h) / .08))
def shirt_uv():
    cloth_uv(bm, uv, dl, lambda f: all(abs(l[uv].uv.x - .1445) < 1e-4 and abs(l[uv].uv.y - .1) < 1e-4 for l in f.loops))
folds(bm, uv, shirt_fold, shirt_uv)
shirt = finish(bm, 'Shirt', [material('Shirt', (.8, .8, .8), .85)]); add_groups(shirt); bind(shirt)

keep = np.zeros(len(V), bool)
for i in range(t0, t1 + 1): keep[i] = V[i][2] < HIP + .12 and share(ARM + HAND)[i] < .3
bm, dl, uv = make_bm('helper-tights', keep)
ANK = float(HEAD['foot_l'][2])
bmesh.ops.bisect_plane(bm, geom=bm.verts[:] + bm.edges[:] + bm.faces[:], plane_co=(0, 0, ANK - .015), plane_no=(0, 0, -1), clear_outer=True)
bmesh.ops.delete(bm, geom=[v for v in bm.verts if not v.link_faces], context='VERTS')
smooth_verts(bm, [v for v in bm.verts if not v.is_boundary], 5); bm.normal_update()
for v in bm.verts:
    v.co += v.normal * (.013 if v.co.z < HIP - .08 else -.004)       # tucked well under the shirt
    s = 'l' if v.co.x > 0 else 'r'; z = v.co.z
    if z < HIP - .12:
        kz = HEAD['calf_' + s][2]
        a, b = (HEAD['thigh_' + s], HEAD['calf_' + s]) if z > kz else (HEAD['calf_' + s], HEAD['foot_' + s])
        t = (z - a[2]) / (b[2] - a[2]); c = Vector(a + (b - a) * t); r = Vector((v.co.x - c.x, v.co.y - c.y, 0))
        want = .086 - .016 * max(0, min(1, (HIP - .12 - z) / .5)) + (.006 if z < ANK + .06 else 0)
        blend = min(1, (HIP - .12 - z) / .12)
        if 1e-4 < r.length < want: v.co += r.normalized() * (want - r.length) * blend
smooth_verts(bm, [v for v in bm.verts if not v.is_boundary], 3, .4)
bm.normal_update()
for f in bm.faces:                                           # the side stripe is a colour step at u = .1515
    for l in f.loops:
        v = l.vert; out = v.normal.x * (1 if v.co.x > 0 else -1) if v.co.z < HIP + .06 else 0
        l[uv].uv = (max(.141, min(.164, .1515 + (.90 - out) * .06)), .02 + .15 * v.co.z)
KNEE = float(HEAD['calf_l'][2])
def leg_fold(p, n):
    if p.z > HIP - .03: return 0.0
    behind = .5 + .5 * max(-1, min(1, n.y * 1.5)); c = float(HEAD['thigh_l'][0]); a = math.atan2(p.y, abs(p.x) - c)
    knee = .0075 * ridge((p.z - KNEE) * 15 + .5 * math.cos(a) + 1.5 * wob(p, 6)) * bump(p.z, KNEE + .01, .11) * (.35 + .65 * behind)
    ankle = .0075 * ridge((p.z - ANK) * 17 + .6 * math.sin(a) + 1.4 * wob(p, 7, 2)) * bump(p.z, ANK + .05, .09)
    groin = .0060 * ridge((p.z - HIP) * 10 + (abs(p.x) - c) * 7 + wob(p, 6, 4)) * bump(p.z, HIP - .10, .08) * (1 - .6 * behind)
    return knee + ankle + groin + .0030 * math.sin(a * 4 + 4 * wob(p, 3, 5))
folds(bm, uv, leg_fold)
trousers = finish(bm, 'Trousers', [material('Trousers', (.8, .8, .8), .85)]); add_groups(trousers); bind(trousers)

# shoes, grown from the foot of the tights
keep = np.zeros(len(V), bool)
sh_foot = share(FOOT)
for i in range(t0, t1 + 1): keep[i] = V[i][2] < ANK + .035 and sh_leg[i] > .5
bm, dl, uv = make_bm('helper-tights', keep)
smooth_verts(bm, [v for v in bm.verts if not v.is_boundary], 4); bm.normal_update()
for v in bm.verts:
    v.co += v.normal * .010
    if v.co.z < .03: v.co += Vector((v.normal.x, v.normal.y, 0)) * .005; v.co.z = max(0.0, v.co.z * .45)
bm.normal_update()
for f in bm.faces:
    c = f.calc_center_median(); f.material_index = 1 if c.z < .026 else (2 if c.z < .05 and abs(f.normal.z) < .55 and f.normal.y > -.3 else 0)
for s_ in SIDES:                                             # laces across the top of the foot
    h, b = Vector(HEAD['foot_' + s_]), Vector(HEAD['ball_' + s_]); up = [v for v in bm.verts if (v.co.x > 0) == (s_ == 'l') and v.normal.z > .1]
    for k in range(5):
        c = h.lerp(b, .42 + .13 * k); old = set(bm.verts); pts = []
        for q in np.linspace(-1, 1, 5):
            x = c.x + q * (.021 + .001 * k); v = min(up, key=lambda v: (v.co.x - x) ** 2 + (v.co.y - c.y) ** 2); pts.append(Vector((x, c.y, v.co.z + .0015)))
        tube(bm, pts, .0030, 3, 5)
        for v in set(bm.verts) - old: v[dl][IDX['foot_' + s_]] = 1.0
shoes = finish(bm, 'Shoes', [material('Shoe', (.74, .75, .77), .5), material('Sole', (.30, .32, .36), .7), material('ShoeTrim', (.1, .1, .1), .5), material('Lace', (.42, .44, .48), .8)]); add_groups(shoes); bind(shoes)

# ---------------------------------------------------------------- hair (short crop) from the scalp
hc = V[13606:13606]; head_top = float(V[:13380, 2].max())
eye_c = (V[slice(*[groups['helper-l-eye'][0][0], groups['helper-l-eye'][0][1] + 1])].mean(0) + V[slice(*[groups['helper-r-eye'][0][0], groups['helper-r-eye'][0][1] + 1])].mean(0)) / 2
eye_z, eye_y = float(eye_c[2]), float(eye_c[1])
back_y = float(max(V[i][1] for i in range(13380) if sh_head[i] > .9 and V[i][2] > eye_z))
def scalp(p, up=.006):
    x, y, z = p; d = (y - eye_y)                                         # metres behind the eyes
    line = eye_z + .068 if d < .035 else eye_z + .068 - (d - .035) * 1.9   # hairline falls behind the temple
    if d > .075: line = min(line, eye_z - .012 - (d - .075) * .75)
    return z > line + up and z > eye_z - .10
ear = lambda p: abs(p[0]) > .066 and p[2] < eye_z + .034 and .045 < p[1] - eye_y < .125
keep = np.array([i < 13380 and sh_head[i] > .75 and scalp(V[i]) and not ear(V[i]) for i in range(len(V))])
bm, dl, uv = make_bm('body', keep)
smooth_verts(bm, [v for v in bm.verts if not v.is_boundary], 2); bm.normal_update()
rng = np.random.default_rng(4)
for v in bm.verts:
    e = .0025 if v.is_boundary else .011 + .007 * max(0, (v.co.z - eye_z) / (head_top - eye_z)) + rng.uniform(-.0022, .0022)
    v.co += v.normal * e
hair = finish(bm, 'Hair', [material('Hair', (.018, .013, .011), .7)]); add_groups(hair); bind(hair)

# ---------------------------------------------------------------- skin textures, painted in 3D and laid out on the body's own UVs
def paint_skin(out_dir, size=1024):
    from PIL import Image, ImageFilter
    pos = np.zeros((size, size, 3), np.float32); got = np.zeros((size, size), bool)
    for g, f, t in FACES:
        if g != 'body' or not all(sh_head[i] > .02 or share_any[i] > .2 for i in f): continue
        for tri in ((0, 1, 2), (0, 2, 3))[:len(f) - 2]:
            uvp = np.array([UVS[t[k]] for k in tri]) * (size, -size) + (0, size); p3 = np.array([V[f[k]] for k in tri])
            x0, y0 = np.maximum(np.floor(uvp.min(0)).astype(int) - 1, 0); x1, y1 = np.minimum(np.ceil(uvp.max(0)).astype(int) + 2, size)
            if x1 <= x0 or y1 <= y0: continue
            gx, gy = np.meshgrid(np.arange(x0, x1) + .5, np.arange(y0, y1) + .5)
            (ax, ay), (bx, by), (cx, cy) = uvp; den = (by - cy) * (ax - cx) + (cx - bx) * (ay - cy)
            if abs(den) < 1e-9: continue
            l1 = ((by - cy) * (gx - cx) + (cx - bx) * (gy - cy)) / den; l2 = ((cy - ay) * (gx - cx) + (ax - cx) * (gy - cy)) / den; l3 = 1 - l1 - l2
            m = (l1 > -.15) & (l2 > -.15) & (l3 > -.15)
            pos[y0:y1, x0:x1][m] = (l1[..., None] * p3[0] + l2[..., None] * p3[1] + l3[..., None] * p3[2])[m]; got[y0:y1, x0:x1] |= m
    X, Y, Z = np.abs(pos[..., 0]), pos[..., 1] - eye_y, pos[..., 2] - eye_z
    r = np.random.default_rng(7)
    def noise(n): return np.asarray(Image.fromarray((r.random((n, n)) * 255).astype(np.uint8)).resize((size, size), Image.BICUBIC), np.float32) / 255 - .5
    n1, n2, n3 = noise(24), noise(128), noise(512)
    def mask(name): return np.asarray(Image.open(DATA + f'textures/mpfb_{name}.jpg').convert('L').resize((size, size)), np.float32) / 255
    step = lambda a, b, x: np.clip((x - a) / (b - a), 0, 1) ** 2 * (3 - 2 * np.clip((x - a) / (b - a), 0, 1))
    front = step(.05, .02, Y); head = step(-.14, -.11, Z)
    brow_mid = .0185 + .006 * step(.012, .034, X) - .010 * step(.036, .056, X)
    brow = step(.0065, .0035, np.abs(Z - brow_mid) + n2 * .004) * step(.011, .017, X) * step(.060, .052, X) * step(.045, .02, Y)
    line = np.where(Y < .035, .068, .068 - (Y - .035) * 1.9); line = np.where(Y > .075, np.minimum(line, -.012 - (Y - .075) * .75), line)
    hairm = step(-.003, .006, Z - line + n2 * .010 + n3 * .008) * step(-.12, -.09, Z) * (1 - ((X > .066) & (Z < .034) & (Y > .045) & (Y < .125)))
    beard = step(-.040, -.062, Z + .25 * np.maximum(0, .05 - X)) * step(.085, .06, Y) * step(-.125, -.105, Z)
    tache = step(.010, .005, np.abs(Z + .052)) * step(.030, .022, X) * front
    beard = np.clip(np.maximum(beard, tache), 0, 1) * (1 - mask('lips'))
    cheek = np.exp(-((X - .042) ** 2 + (Z + .035) ** 2) / .00045) * front
    for k, (tone, blush) in enumerate((((150, 98, 66), (26, 2, -4)), ((106, 64, 41), (18, 2, 0)), ((206, 152, 120), (24, -8, -8)))):
        c = np.ones((size, size, 3), np.float32) * tone
        c *= (1 + .10 * n1 + .05 * n2 + .05 * n3)[..., None]
        c += cheek[..., None] * np.array(blush) * .6 + mask('ears')[..., None] * np.array(blush) * .5
        c = c * (1 - .45 * mask('lips')[..., None]) + np.array(tone) * (.86, .62, .62) * .45 * mask('lips')[..., None]
        socket = np.exp(-((X - .032) ** 2 / .0004 + (Z - .002) ** 2 / .00016)) * front
        c *= (1 - .20 * socket)[..., None]
        dark = np.array((24, 17, 14))
        for m, a in ((beard * (.55 + .5 * n3 + .3 * n2), (.62, .5, .34)[k]), (brow * (.95 + .5 * n3), .92), (hairm, .96)):
            m = np.clip(m * a, 0, 1)[..., None]; c = c * (1 - m) + dark * m
        c[~got] = tone
        Image.fromarray(np.clip(c, 0, 255).astype(np.uint8)).save(f'{out_dir}/skin{k}.png')
share_any = share(ARM + HAND + ['spine_03', 'clavicle_l', 'clavicle_r'])
import os
paint_skin(os.path.join(os.path.dirname(OUT), '..', 'art'))

# ---------------------------------------------------------------- cap and helmet, both built round the measured skull
skull = V[[i for i in range(13380) if sh_head[i] > .9 and V[i][2] > eye_z + .02 and abs(V[i][0]) < .082]]
sc = Vector(((0), (skull[:, 1].max() + skull[:, 1].min()) / 2, eye_z + .035))
srx, sry, srz = .082, (skull[:, 1].max() - skull[:, 1].min()) / 2, head_top - sc.z

def dome(bm, grow, zmin, seg=28, rings=10, squash=1.0, mat=0, shape=None):
    rx, ry, rz = srx + grow, sry + grow, (srz + grow) * squash
    rows = []
    for j in range(rings + 1):
        a = math.pi / 2 * (1 - j / rings); row = []
        for i in range(seg):
            t = 2 * math.pi * i / seg; low = zmin(t) if callable(zmin) else zmin
            zz = low + (rz - low) * math.sin(a) if low < 0 else rz * math.sin(a)
            rad = math.sqrt(max(0, 1 - max(0, zz / rz) ** 2.4))
            p = Vector((sc.x + rx * rad * math.cos(t), sc.y + ry * rad * math.sin(t), sc.z + zz))
            row.append(bm.verts.new(shape(p, t, zz) if shape else p))
        rows.append(row)
    fs = []
    for j in range(rings):
        for i in range(seg):
            q = [rows[j][i], rows[j + 1][i], rows[j + 1][(i + 1) % seg], rows[j][(i + 1) % seg]]
            fs.append(bm.faces.new(q)); fs[-1].material_index = mat
    return rows, fs

def brim(bm, y0, z0, length, half, drop, mat, thick=.004, curve=.018):
    n, m = 15, 5; top = []
    for j in range(m):
        k = j / (m - 1); row = []
        for i in range(n):
            t = -1 + 2 * i / (n - 1); x = half * math.sin(t * 1.35) / math.sin(1.35)
            edge = math.sqrt(max(0, 1 - (x / (half * 1.02)) ** 2))
            row.append(Vector((x, y0 + (1 - edge) * .055 - k * length * (.35 + .65 * edge), z0 - drop * k - curve * (x / half) ** 2)))
        top.append(row)
    for sgn in (0, 1):
        g = [[bm.verts.new(p - Vector((0, 0, thick * sgn))) for p in r] for r in top]
        for j in range(m - 1):
            for i in range(n - 1): bm.faces.new((g[j][i], g[j + 1][i], g[j + 1][i + 1], g[j][i + 1])).material_index = mat
        if sgn == 0: g0 = g
    for i in range(n - 1): bm.faces.new((g0[-1][i], g[-1][i], g[-1][i + 1], g0[-1][i + 1])).material_index = mat

M_KIT, M_TRIM = material('KitMain', (.1, .2, .6), .7), material('KitTrim', (.9, .7, .1), .6)
bm = bmesh.new()
dome(bm, .013, -.012, squash=1.03)
brim(bm, sc.y - sry - .006, sc.z + .004, .074, .076, .020, 0)
bmesh.ops.create_uvsphere(bm, u_segments=8, v_segments=6, radius=.007, matrix=Matrix.Translation((0, sc.y, sc.z + (srz + .013) * 1.03)))
bmesh.ops.recalc_face_normals(bm, faces=bm.faces[:])
cap = finish(bm, 'Cap', [M_KIT, M_TRIM]); rigid(cap, 'head')
# the umpire's wide hat
bm = bmesh.new(); dome(bm, .016, -.004, seg=32, squash=1.10); rows = []
for k, (out, dz) in enumerate(((.012, -.002), (.040, -.010), (.070, -.012), (.088, -.006), (.088, -.012), (.050, -.018), (.010, -.008))):
    rows.append([bm.verts.new((sc.x + (srx + out) * math.cos(a), sc.y + (sry + out) * math.sin(a), sc.z + dz - .010 * math.cos(2 * a))) for a in np.linspace(0, 2 * math.pi, 32, endpoint=False)])
for a, b in zip(rows, rows[1:]):
    for i in range(32): bm.faces.new((a[i], a[(i + 1) % 32], b[(i + 1) % 32], b[i])).material_index = 0
bmesh.ops.recalc_face_normals(bm, faces=bm.faces[:])
rigid(finish(bm, 'Hat', [material('HatFelt', (.03, .03, .035), .9)]), 'head')


bm = bmesh.new()
def low(t):                                                  # t: 270 deg is the face side (-y)
    f = -math.sin(t); return -.012 if f > .55 else -.012 - .092 * min(1, (.55 - f) / .35)
dome(bm, .027, low, seg=36, rings=12)
brim(bm, sc.y - sry - .018, sc.z + .010, .052, .088, .012, 0, .006, .014)
bmesh.ops.recalc_face_normals(bm, faces=bm.faces[:])
for k, (dz, out, wide) in enumerate(((-.052, .052, .100), (-.078, .058, .101), (-.104, .060, .100), (-.130, .056, .094))):
    pts = [Vector((math.sin(a) * wide, sc.y + .012 - (sry + out) * math.cos(a), sc.z + dz)) for a in np.linspace(-1.45, 1.45, 15)]
    tube(bm, pts, .0030, 2)
for x in (-.034, .034):
    a = math.asin(x / .1); tube(bm, [Vector((x, sc.y + .010 - (sry + o) * math.cos(a), sc.z + dz)) for dz, o in ((-.052, .052), (-.078, .058), (-.104, .060), (-.130, .056))], .0028, 2)
for sx in (-1, 1): tube(bm, [Vector((sx * .098, sc.y - .004, sc.z + dz)) for dz in (-.02, -.05, -.08, -.105, -.132)], .0036, 2)
helmet = finish(bm, 'Helmet', [M_KIT, M_TRIM, material('Steel', (.55, .57, .6), .3, .8)]); rigid(helmet, 'head')

# ---------------------------------------------------------------- pads: one per shin plus a knee roll, and a thigh wing
M_PAD, M_PADT = material('Pad', (.93, .93, .90), .7), material('PadTrim', (.2, .25, .4), .7)
def pad_panel(bm, c0, c1, r0, r1, z_rows, span, bulge, thick, mat=0, ribs=7):
    """curved shell on the front (-y) of a limb between centres c0 (top) and c1 (bottom)"""
    cols = ribs * 4; front, back = [], []
    for j in range(z_rows + 1):
        t = j / z_rows; c = c0 + (c1 - c0) * t; r = r0 + (r1 - r0) * t; end = min(1, min(t, 1 - t) * 9 + .35)
        fr, br = [], []
        for i in range(cols + 1):
            u = -1 + 2 * i / cols; a = u * span * (1 - .10 * abs(t - .4)); rib = abs(math.sin((i / 4) * math.pi)) ** .55
            rad = r + (thick * (.55 + .45 * rib) + bulge * (1 - u * u)) * end
            fr.append(bm.verts.new(c + Vector((math.sin(a) * rad, -math.cos(a) * rad, 0))))
            br.append(bm.verts.new(c + Vector((math.sin(a) * r, -math.cos(a) * r, 0))))
        front.append(fr); back.append(br)
    for j in range(z_rows):
        for i in range(cols):
            bm.faces.new((front[j][i], front[j + 1][i], front[j + 1][i + 1], front[j][i + 1])).material_index = mat
        for i in (0, cols): bm.faces.new((front[j][i], back[j][i], back[j + 1][i], front[j + 1][i])).material_index = mat
    for i in range(cols):
        for j in (0, z_rows): bm.faces.new((front[j][i], front[j][i + 1], back[j][i + 1], back[j][i])).material_index = mat
for s in SIDES:
    K, A, T = Vector(HEAD['calf_' + s]), Vector(HEAD['foot_' + s]), Vector(HEAD['thigh_' + s])
    bm = bmesh.new()
    pad_panel(bm, K + (A - K) * .10, A + Vector((0, -.012, .012)), .082, .070, 14, 1.35, .010, .026)
    for k in range(3):                                       # knee rolls
        z = K + Vector((0, 0, .055 - .040 * k)); pts = [z + Vector((math.sin(a) * .094, -math.cos(a) * (.094 + .004 * k), 0)) for a in np.linspace(-1.3, 1.3, 11)]
        tube(bm, pts, .0235, 0, 8)
    for z, w in ((.30, .085), (.62, .079), (.88, .074)):          # straps
        c = K + (A - K) * z; pts = [c + Vector((math.sin(a) * w, -math.cos(a) * w, 0)) for a in np.linspace(1.3, 2 * math.pi - 1.3, 12)]
        for dz in (-.020, -.007, .007, .020): tube(bm, [p + Vector((0, 0, dz)) for p in pts], .0085, 2, 4)
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces[:])
    o = finish(bm, 'Pad_' + s, [material('PadFace', (.1, .12, .3), .6), M_PADT, material('Strap', (.85, .85, .85), .8)]); rigid(o, 'calf_' + s)
    bm = bmesh.new(); t0v = K + (T - K) * .34
    pad_panel(bm, t0v, K + (T - K) * .06, .100, .094, 5, 1.05, .008, .016, ribs=7)
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces[:])
    o = finish(bm, 'PadTop_' + s, [material('PadFace', (.1, .12, .3), .6), M_PADT]); rigid(o, 'thigh_' + s)

# ---------------------------------------------------------------- batting gloves (grown from the hand) and keeper gloves
def gloves(name, grow, finger, mats, cuff):
    keep = np.array([i < 13380 and (share_hand[i] > .55 or (share_low[i] > .4 and frac_along(V[i], 'lowerarm_' + ('l' if V[i][0] > 0 else 'r')) > 1 - cuff)) for i in range(len(V))])
    bm, dl, uv = make_bm('body', keep)
    smooth_verts(bm, [v for v in bm.verts if not v.is_boundary], 6); bm.normal_update()
    for v in bm.verts:
        f = bone_share(v, dl, FINGERS); v.co += v.normal * (grow * (1 - f) + finger * f)
        if bone_share(v, dl, ['lowerarm_l', 'lowerarm_r']) > .5: v.co += v.normal * .008
    bm.normal_update()
    for face in bm.faces:
        c = face.calc_center_median(); s = 'l' if c.x > 0 else 'r'
        back = back_normal[s]; face.material_index = 0 if face.normal.dot(back) > -.15 else 1
        if sum(bone_share(v, dl, ['lowerarm_' + s]) for v in face.verts) / len(face.verts) > .45: face.material_index = 2
    if name == 'BatGloves':                                  # padded sausages on the backs of the fingers
        for s in SIDES:
            for fg in ('index', 'middle', 'ring', 'pinky'):
                for k, ln in ((1, 1.0), (2, 1.0), (3, .8)):
                    b = f'{fg}_0{k}_{s}'; a, e = Vector(HEAD[b]), Vector(TAIL[b]); d = e - a; n = (back_normal[s] - d.normalized() * back_normal[s].dot(d.normalized())).normalized()
                    old = set(bm.verts); pts = [a + d * t * ln + n * .0085 for t in (-.02, .5, 1.02)]
                    tube(bm, pts, .0128, 0, 8)
                    for v in set(bm.verts) - old: v[dl][IDX[b]] = 1.0
            b = f'hand_{s}'; a = Vector(HEAD[b]); knuck = [Vector(HEAD[f'{f}_01_{s}']) for f in ('index', 'middle', 'ring', 'pinky')]
            for q in knuck:
                old = set(bm.verts); d = q - a; tube(bm, [a + d * t + back_normal[s] * .017 for t in (.35, .65, .97)], .0115, 0, 7)
                for v in set(bm.verts) - old: v[dl][IDX[b]] = 1.0
    o = finish(bm, name, mats); add_groups(o); bind(o); return o
share_hand, share_low = share(HAND), share(['lowerarm_l', 'lowerarm_r'])
back_normal = {}
for s in SIDES:
    h = HEAD['hand_' + s]; a, b = HEAD['index_01_' + s] - h, HEAD['pinky_01_' + s] - h; n = np.cross(a, b); n /= np.linalg.norm(n)
    curl = (TAIL['middle_03_' + s] - HEAD['middle_01_' + s]); d = HEAD['middle_01_' + s] - h; bend = curl - d * np.dot(curl, d) / np.dot(d, d)
    back_normal[s] = Vector(-n if np.dot(n, bend) > 0 else n)
gloves('BatGloves', .009, .0065, [M_PAD, material('GlovePalm', (.75, .72, .66), .8), M_KIT], .22)
gloves('KeeperGloves', .012, .010, [M_KIT, material('KeeperPalm', (.85, .45, .1), .8), M_TRIM], .30)

# ---------------------------------------------------------------- hidden helper bones carry the bat, so no bat here: bat.glb is separate
# ---------------------------------------------------------------- clips
def build_clips():
    """Refits UAL clips: aligns both rest poses limb by limb, then copies each bone's world turn."""
    before = set(bpy.data.objects); bpy.ops.import_scene.gltf(filepath=UAL)
    src = next(o for o in bpy.data.objects if o not in before and o.type == 'ARMATURE')
    ref = {b.name.lower(): b for b in src.data.bones}
    main = ['pelvis', 'spine_01', 'spine_02', 'spine_03', 'neck_01', 'head'] + [f'{b}_{s}' for s in SIDES for b in ('clavicle', 'upperarm', 'lowerarm', 'hand', 'thigh', 'calf', 'foot', 'ball')]
    main += [n for n in FINGERS]
    mw = src.matrix_world.to_3x3()
    child = {'clavicle': 'upperarm', 'upperarm': 'lowerarm', 'lowerarm': 'hand', 'hand': 'middle_01', 'thigh': 'calf', 'calf': 'foot', 'foot': 'ball'}
    def along(bones, n, world):
        base, _, s = n.rpartition('_')
        if s not in SIDES or base not in child: return None
        return (world @ (bones[f'{child[base]}_{s}'].head_local - bones[n].head_local)).normalized()
    align = {}
    mine = arm.data.bones
    for n in main:
        a, b = along(ref, n, mw), along(mine, n, Matrix.Identity(3))
        align[n] = b.rotation_difference(a).to_matrix() if a else Matrix.Identity(3)      # my rest -> their rest
        base = n.split('_')[0]
        if base in ('index', 'middle', 'ring', 'pinky', 'thumb'): align[n] = align['hand_' + n[-1]] if 'hand_' + n[-1] in align else Matrix.Identity(3)
    scale = mine['thigh_l'].head_local.z / (src.matrix_world @ ref['thigh_l'].head_local).z
    prev = {}
    arm.animation_data_create()
    for clip in ('Idle_Loop', 'Jog_Fwd_Loop', 'Sprint_Loop', 'Walk_Loop', 'Crouch_Idle_Loop'):
        act = next((a for a in bpy.data.actions if a.name.split('|')[-1].startswith(clip)), None)
        if act is None: print('missing', clip); continue
        src.animation_data_create(); src.animation_data.action = act
        if hasattr(act, 'slots') and act.slots: src.animation_data.action_slot = act.slots[0]
        f0, f1 = map(int, act.frame_range)
        new = bpy.data.actions.new(clip.replace('_Loop', '').replace('_Fwd', '')); arm.animation_data.action = new
        for f in range(f0, f1 + 1):
            scene.frame_set(f)
            G = {}
            for n in main:
                pb = src.pose.bones[ref[n].name]
                turn = mw @ pb.matrix.to_3x3() @ ref[n].matrix_local.to_3x3().inverted() @ mw.inverted()
                G[n] = (turn @ align[n]).normalized() @ mine[n].matrix_local.to_3x3()
            for n in main:
                p = mine[n].parent
                rest = mine[n].matrix_local.to_3x3()
                if p: loc = (mine[p.name].matrix_local.to_3x3().inverted() @ rest).inverted() @ G[p.name].inverted() @ G[n]
                else:
                    loc = rest.inverted() @ G[n]
                    d = src.matrix_world @ src.pose.bones[ref[n].name].head - src.matrix_world @ ref[n].head_local
                    arm.pose.bones[n].location = rest.inverted() @ (d * scale); arm.pose.bones[n].keyframe_insert('location', frame=f - f0)
                pb = arm.pose.bones[n]; pb.rotation_mode = 'QUATERNION'
                q = loc.to_quaternion()
                if f > f0 and q.dot(prev[n]) < 0: q.negate()
                prev[n] = q.copy()
                pb.rotation_quaternion = q; pb.keyframe_insert('rotation_quaternion', frame=f - f0)
        t = arm.animation_data.nla_tracks.new(); t.name = new.name; st = t.strips.new(new.name, 0, new); t.mute = False
        arm.animation_data.action = None
        print('clip', new.name, f1 - f0)
    for o in set(bpy.data.objects) - before: bpy.data.objects.remove(o)
    for pb in arm.pose.bones: pb.rotation_quaternion = (1, 0, 0, 0); pb.location = (0, 0, 0)
build_clips()

# ---------------------------------------------------------------- soft shade in the corners, kept in the vertex colours
def shade(names, blockers, reach=.30, floor=.34, rays=72):
    from mathutils.bvhtree import BVHTree
    vs, fs = [], []
    for n in blockers:
        me = bpy.data.objects[n].data; k = len(vs); vs += [v.co.copy() for v in me.vertices]; fs += [[i + k for i in p.vertices] for p in me.polygons]
    tree = BVHTree.FromPolygons(vs, fs); r = np.random.default_rng(1); u = (np.arange(rays) + .5) / rays; ph = np.arange(rays) * 2.399963
    dirs = [Vector((math.sqrt(a) * math.cos(b), math.sqrt(a) * math.sin(b), math.sqrt(1 - a))) for a, b in zip(u, ph)]
    for n in names:
        me = bpy.data.objects[n].data; att = me.color_attributes.new('Col', 'FLOAT_COLOR', 'POINT')
        for v in me.vertices:
            q = Vector((0, 0, 1)).rotation_difference(v.normal); o = v.co + v.normal * .004; lit = 0.0
            for d in dirs:
                h = tree.ray_cast(o, q @ d, reach); lit += 1.0 if h[0] is None else min(1.0, (h[3] / reach) ** 1.5)
            c = floor + (1 - floor) * (lit / rays) ** 1.1; att.data[v.index].color = (c, c, c, 1)
        me.color_attributes.active_color = att
BODY = ['Skin', 'Shirt', 'Trousers', 'Shoes']
shade(BODY, BODY); shade(['Hair', 'Cap', 'Hat', 'Eyes'], ['Skin', 'Cap']); shade(['Helmet'], ['Helmet', 'Skin'])
for s in SIDES: shade(['Pad_' + s, 'PadTop_' + s], ['Pad_' + s, 'PadTop_' + s, 'Trousers', 'Shoes'], .16)
for n in ('BatGloves', 'KeeperGloves'): shade([n], [n], .08)

for o in list(scene.objects):
    if o.type == 'MESH': print(o.name, len(o.data.vertices), sum(len(p.vertices) - 2 for p in o.data.polygons))
bpy.ops.export_scene.gltf(filepath=OUT, export_format='GLB', export_animation_mode='NLA_TRACKS', export_yup=True, export_skins=True,
                          export_all_influences=False, export_force_sampling=True, export_optimize_animation_size=True, export_vertex_color='ACTIVE', export_all_vertex_colors=False)
