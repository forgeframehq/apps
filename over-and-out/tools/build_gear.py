"""Models the bat (game/models/bat.glb). Origin = the top hand, blade runs down -Z (Blender), hitting face towards -Y.
Usage: python build_gear.py <output.glb>"""
import bpy, bmesh, sys, math
from mathutils import Vector
bpy.ops.wm.read_factory_settings(use_empty=True)
def mat(n, c, r=.6):
    m = bpy.data.materials.new(n); m.use_nodes = True; b = m.node_tree.nodes['Principled BSDF']
    b.inputs['Base Color'].default_value = (*c, 1); b.inputs['Roughness'].default_value = r; return m
bm = bmesh.new(); uv = bm.loops.layers.uv.new('UVMap')
def loft(rows, m, cap=True):
    R = [[bm.verts.new(p) for p in r] for r in rows]
    for a, b in zip(R, R[1:]):
        n = len(a)
        for i in range(n):
            f = bm.faces.new((a[i], b[i], b[(i + 1) % n], a[(i + 1) % n])); f.material_index = m
            for l in f.loops: l[uv].uv = (.5 - l.vert.co.x / .108, (-l.vert.co.z - .20) / .565)
    if cap: bm.faces.new(R[0]).material_index = m; bm.faces.new(R[-1][::-1]).material_index = m
# handle: 8 cm above the top hand down to the shoulder of the blade
rows = []
for k in range(15):
    z = .085 - k * .0215; r = .0165 + (.0035 if k % 2 else 0) * .5 + (.004 if k == 0 else 0)
    rows.append([Vector((r * math.cos(a), r * 1.12 * math.sin(a), z)) for a in [2 * math.pi * i / 12 for i in range(12)]])
loft(rows, 1)
# blade: flat-ish front face (-y), spined back (+y) with the swell low down
rows = []
for k in range(23):
    t = k / 22; z = -.200 - .565 * t
    w = .054 * min(1, .42 + t * 7.5) if t < .08 else .054
    if t > .93: w *= math.sqrt(max(.05, 1 - ((t - .93) / .07) ** 2 * .45))
    sw = .020 + .026 * math.exp(-((t - .68) / .25) ** 2); edge = .009 + .014 * math.exp(-((t - .68) / .26) ** 2)
    if t > .95: sw *= .72; edge *= .8
    rows.append([Vector(p) for p in ((-w * .96, -.012, z), (-w * .5, -.0145, z), (0, -.0155, z), (w * .5, -.0145, z), (w * .96, -.012, z), (w, -.009, z), (w, -.009 + edge, z), (w * .55, -.006 + edge + sw * .35, z), (w * .12, -.012 + sw + .008, z), (-w * .12, -.012 + sw + .008, z), (-w * .55, -.006 + edge + sw * .35, z), (-w, -.009 + edge, z), (-w, -.009, z))])
loft(rows, 0); bm.normal_update()
for f in bm.faces:                                          # the sticker is only on the hitting side
    if f.material_index == 0 and f.calc_center_median().y > -.0085:
        for l in f.loops: l[uv].uv.y = .03 + .22 * max(0, min(1, l[uv].uv.y))
for f in bm.faces: f.smooth = True
bmesh.ops.recalc_face_normals(bm, faces=bm.faces[:])
me = bpy.data.meshes.new('Bat'); bm.to_mesh(me); o = bpy.data.objects.new('Bat', me); bpy.context.scene.collection.objects.link(o)
me.materials.append(mat('Willow', (.80, .62, .38), .55)); me.materials.append(mat('Grip', (.02, .22, .30), .8))
bpy.ops.export_scene.gltf(filepath=sys.argv[1], export_format='GLB', export_yup=True)
