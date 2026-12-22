"""Stage 5: puts every item on the shared skeleton, works out the soft shade in the corners, adds the running clips and writes the model.
Usage: export.py <UAL1_Standard.glb> <cricketer.glb>"""
from rig import *
import sys, os
from mathutils.kdtree import KDTree
from clips import build_clips
UAL, OUT = sys.argv[1:3]
ITEMS = [n for n in ('Body', 'Hands', 'Eyes', 'Hair_crop', 'Hair_top', 'Shirt', 'Trousers', 'Shoes', 'Helmet', 'Cap', 'Hat', 'Pads', 'BatGloves', 'KeeperGloves') if os.path.exists(f'{WORK}/{n}.npz')]
arm = fresh(); D = {n: load(n) for n in ITEMS}

def shade(name, blockers, reach=.28, floor=.30, rays=56):
    vs, fs = [], []
    for n in blockers:
        if n in D: z, F = D[n]; k = len(vs); vs += (z['v'] + (z['m_strapped'] if name == 'Pads' and 'm_strapped' in z.files else 0)).tolist(); fs += [[i + k for i in f] for f in F]
    tree = BVHTree.FromPolygons(vs, fs); z, F = D[name]; me = new_mesh('t', z['v'], F); N = nor(me.data); bpy.data.objects.remove(me)
    u = (np.arange(rays) + .5) / rays; ph = np.arange(rays) * 2.399963; dirs = [Vector((math.sqrt(a) * math.cos(b), math.sqrt(a) * math.sin(b), math.sqrt(1 - a))) for a, b in zip(u, ph)]; out = np.empty(len(N))
    for i, (p, n) in enumerate(zip(z['v'], N)):
        n = Vector(n); q = Vector((0, 0, 1)).rotation_difference(n); o = Vector(p) + n * .003; lit = 0.0
        for d in dirs:
            h = tree.ray_cast(o, q @ d, reach)[3]; lit += 1.0 if h is None else min(1.0, (h / reach) ** 1.4)
        out[i] = floor + (1 - floor) * (lit / rays) ** 1.1
    return out
def tucked(name, over):
    """0..1: how far under the clothes each point is. The game draws these points in a little, so nothing pokes through when the player bends."""
    vs, fs = [], []
    for n in over: z, F = D[n]; k = len(vs); vs += z['v'].tolist(); fs += [[i + k for i in f] for f in F]
    tree = BVHTree.FromPolygons(vs, fs); z, F = D[name]; me = new_mesh('t', z['v'], F); N = nor(me.data); bpy.data.objects.remove(me)
    under = np.array([tree.ray_cast(Vector(p) - Vector(n) * .004, Vector(n), .14)[3] is not None for p, n in zip(z['v'], N)]); t = KDTree(int((~under).sum())); [t.insert(p, i) for i, p in enumerate(z['v'][~under])]; t.balance()
    return np.array([np.interp(t.find(p)[2], (.015, .05), (0, 1)) if u else 0.0 for p, u in zip(z['v'], under)])
CLOTH = ['Body', 'Hands', 'Shirt', 'Trousers', 'Shoes']
WHO = {'Body': CLOTH, 'Hands': CLOTH, 'Shirt': CLOTH, 'Trousers': CLOTH, 'Shoes': CLOTH, 'Eyes': ['Body'], 'Hair_crop': ['Body', 'Shirt'], 'Hair_top': ['Body', 'Shirt'], 'Helmet': ['Helmet', 'Body'], 'Cap': ['Cap'], 'Hat': ['Hat'], 'Pads': ['Pads', 'Trousers', 'Shoes'], 'BatGloves': ['BatGloves'], 'KeeperGloves': ['KeeperGloves']}
def lighter(ob, triangles):
    """Fewer triangles, keeping weights, maps and colours."""
    have = sum(len(p.vertices) - 2 for p in ob.data.polygons)
    if have <= triangles: return
    bpy.context.view_layer.objects.active = ob; m = ob.modifiers.new('d', 'DECIMATE'); m.ratio = triangles / have; m.use_collapse_triangulate = True; bpy.ops.object.modifier_apply(modifier='d')
# Triangles per item. Near is the batter you play as, a few metres from the camera; far is everyone else.
SIZE = {'near': {'Body': 32000, 'Hands': 16000, 'Pads': 30000, 'BatGloves': 26000, 'KeeperGloves': 16000, 'Helmet': 17000}, 'far': {'Body': 5200, 'Hands': 2200, 'Eyes': 500, 'Hair_crop': 900, 'Hair_top': 1400, 'Shirt': 6500, 'Trousers': 5200, 'Shoes': 1800, 'Helmet': 3600, 'Cap': 900, 'Hat': 1200, 'Pads': 4200, 'BatGloves': 3200, 'KeeperGloves': 2600}}[os.environ.get('SIZE', 'near')]
for n in ITEMS:
    z, F = D[n]; key = f'{WORK}/ao_{n}.npy'; small = {'Pads': .12, 'BatGloves': .06, 'KeeperGloves': .06, 'Helmet': .14, 'Shoes': .16}.get(n, .28)
    if not (os.path.exists(key) and os.path.getmtime(key) > os.path.getmtime(f'{WORK}/{n}.npz') and len(np.load(key)) == len(z['v'])): np.save(key, shade(n, WHO[n], small))
    ao = np.load(key); ao = {'Eyes': .62, 'BatGloves': .38, 'Pads': .25, 'Shirt': .12, 'Trousers': .12}.get(n, 0) * (1 - ao) + ao; ob = new_mesh(n, z['v'], F); me = ob.data; me.shade_smooth()
    for name, k in (('UVMap', 'uv'), ('Fields', 'uv2')): me.uv_layers.new(name=name).data.foreach_set('uv', z[k].astype(np.float32).ravel())
    c = z['col'].copy(); c[:, 0] = np.clip(c[:, 0] * ao, 0, 1); c[:, 3] = 1 - tucked(n, {'Body': ['Shirt', 'Trousers'], 'Trousers': ['Shirt']}[n]) if n in ('Body', 'Trousers') else 1; a = me.color_attributes.new('Col', 'FLOAT_COLOR', 'POINT'); a.data.foreach_set('color', c.astype(np.float32).ravel()); me.color_attributes.active_color = a
    m = bpy.data.materials.new(n); me.materials.append(m)
    for i, b in enumerate(NAMES):
        w = z['w'][:, i]; ids = np.nonzero(w > .004)[0]; g = ob.vertex_groups.new(name=b)
        for j in ids: g.add([int(j)], float(w[j]), 'REPLACE')
    if n in ('Body', 'Trousers'):                            # what is well covered is never seen: left out, so it can't show through a fold
        bm = bmesh.new(); bm.from_mesh(me); bm.verts.ensure_lookup_table(); gone = c[:, 3] <= 0; bmesh.ops.delete(bm, geom=[f for f in bm.faces if all(gone[v.index] for v in f.verts)], context='FACES'); bm.to_mesh(me); bm.free()
    if n in SIZE: lighter(ob, SIZE[n])
    t = KDTree(len(z['v'])); [t.insert(p, i) for i, p in enumerate(z['v'])]; t.balance(); now = co(me); src = np.array([t.find(p)[1] for p in now])      # each remaining point's original neighbour
    if 'nor' in z.files and len(z['nor']): me.normals_split_custom_set_from_vertices([tuple(v) for v in z['nor'][src]])
    mo = [k for k in z.files if k.startswith('m_')]
    if mo:
        ob.shape_key_add(name='Basis')
        for k in mo: ob.shape_key_add(name=k[2:]).data.foreach_set('co', (now + z[k][src]).ravel())
    print(n, len(now), sum(len(p.vertices) - 2 for p in me.polygons)); ob.parent = arm; ob.modifiers.new('Armature', 'ARMATURE').object = arm
build_clips(arm, UAL)
bpy.ops.export_scene.gltf(filepath=OUT, export_format='GLB', export_animation_mode='NLA_TRACKS', export_yup=True, export_skins=True, export_all_influences=False, export_force_sampling=True, export_optimize_animation_size=True,
                          export_vertex_color='ACTIVE', export_all_vertex_colors=False, export_morph=True, export_morph_normal=True, export_morph_animation=False)
print('wrote', OUT, os.path.getsize(OUT) // 1024, 'KB')
