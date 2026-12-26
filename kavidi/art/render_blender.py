"""Renders the cowries, pieces, boards and title scene with Blender's Python module.

    pip install bpy numpy pillow
    python3 art/render_blender.py OUT_DIR [shell pieces board board5 tray title]

art/compose.py turns the raw renders into the game's files. "title" needs the finished
lettering, so run it after compose.py (see art/make_art.sh).
"""
import math
import os
import sys

import bpy
import numpy as np
from mathutils import Matrix, Vector

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.abspath(sys.argv[1])
WHAT = sys.argv[2:] or ["shell", "pieces", "board", "board5", "tray"]
os.makedirs(OUT, exist_ok=True)

COLORS = {
    "red": (0.42, 0.006, 0.010),
    "blue": (0.006, 0.035, 0.40),
    "yellow": (0.80, 0.33, 0.004),
    "green": (0.006, 0.155, 0.028),
    "purple": (0.165, 0.010, 0.34),
    "black": (0.012, 0.012, 0.016),
}


def reset(w, h, samples, transparent=True):
    bpy.ops.wm.read_factory_settings(use_empty=True)
    s = bpy.context.scene
    s.render.engine = "CYCLES"
    s.cycles.device = "CPU"
    s.cycles.samples = samples
    s.cycles.use_denoising = True
    s.render.resolution_x, s.render.resolution_y = w, h
    s.render.film_transparent = transparent
    s.render.image_settings.file_format = "PNG"
    s.render.image_settings.color_mode = "RGBA"
    s.view_settings.view_transform = "Standard"
    s.world = bpy.data.worlds.new("w")
    s.world.use_nodes = True
    return s


def world(color, strength):
    bg = bpy.context.scene.world.node_tree.nodes["Background"]
    bg.inputs[0].default_value = (*color, 1)
    bg.inputs[1].default_value = strength


def camera(scale, tilt_deg=0.0, target=(0, 0, 0)):
    """Orthographic camera; tilt 0 looks straight down."""
    cam = bpy.data.objects.new("cam", bpy.data.cameras.new("cam"))
    cam.data.type = "ORTHO"
    cam.data.ortho_scale = scale
    a = math.radians(tilt_deg)
    cam.location = Vector(target) + Vector((0, -math.sin(a), math.cos(a))) * 20
    cam.rotation_euler = (a, 0, 0)
    bpy.context.collection.objects.link(cam)
    bpy.context.scene.camera = cam


def area(loc, size, power, color=(1, 1, 1)):
    l = bpy.data.lights.new("a", "AREA")
    l.size, l.energy, l.color = size, power, color
    o = bpy.data.objects.new("a", l)
    o.location = loc
    o.rotation_euler = (-Vector(loc)).to_track_quat("-Z", "Y").to_euler()
    bpy.context.collection.objects.link(o)


def material(name, color=None, rough=0.3, metal=0.0, coat=0.0, attr=None):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    b = m.node_tree.nodes["Principled BSDF"]
    if color:
        b.inputs["Base Color"].default_value = (*color, 1)
    b.inputs["Roughness"].default_value = rough
    b.inputs["Metallic"].default_value = metal
    b.inputs["Coat Weight"].default_value = coat
    b.inputs["Coat Roughness"].default_value = 0.08
    if attr:
        n = m.node_tree.nodes.new("ShaderNodeVertexColor")
        n.layer_name = attr
        m.node_tree.links.new(n.outputs["Color"], b.inputs["Base Color"])
    return m


def cowrie():
    """The money cowrie from art/cowrie.py: long axis X, back towards +Z, mouth towards -Z."""
    from cowrie import surface
    nu, nv = 420, 300
    U, V = np.meshgrid(np.linspace(0, 1, nu), np.arange(nv) / nv, indexing="ij")
    pos, col = surface(U, V)
    verts = pos.reshape(-1, 3)
    faces = []
    for i in range(nu - 1):
        for j in range(nv):
            k = (j + 1) % nv
            faces.append((i * nv + j, (i + 1) * nv + j, (i + 1) * nv + k, i * nv + k))
    me = bpy.data.meshes.new("cowrie")
    me.from_pydata(verts.tolist(), [], faces)
    ca = me.color_attributes.new("col", "FLOAT_COLOR", "POINT")
    rgba = np.concatenate([col.reshape(-1, 3), np.ones((len(verts), 1))], 1).astype(np.float32)
    ca.data.foreach_set("color", rgba.ravel())
    me.polygons.foreach_set("use_smooth", [True] * len(me.polygons))
    me.update()
    o = bpy.data.objects.new("cowrie", me)
    bpy.context.collection.objects.link(o)
    me.materials.append(material("shell", rough=0.20, coat=0.8, attr="col"))
    bm_fix_normals(o)
    return o


def bm_fix_normals(o):
    import bmesh
    bm = bmesh.new()
    bm.from_mesh(o.data)
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(o.data)
    bm.free()


def lathe(profile, segs=96, name="lathe"):
    """Surface of revolution from [(radius, height)...]."""
    verts, faces = [], []
    for r, h in profile:
        for j in range(segs):
            a = 2 * math.pi * j / segs
            verts.append((r * math.cos(a), r * math.sin(a), h))
    for i in range(len(profile) - 1):
        for j in range(segs):
            k = (j + 1) % segs
            faces.append((i * segs + j, i * segs + k, (i + 1) * segs + k, (i + 1) * segs + j))
    me = bpy.data.meshes.new(name)
    me.from_pydata(verts, [], faces)
    me.polygons.foreach_set("use_smooth", [True] * len(me.polygons))
    me.update()
    o = bpy.data.objects.new(name, me)
    bpy.context.collection.objects.link(o)
    return o


def rounded(points, n=10):
    """Catmull-Rom through the control points, so lathe profiles are smooth."""
    p = [points[0]] + list(points) + [points[-1]]
    out = []
    for i in range(1, len(p) - 2):
        for s in range(n):
            t = s / n
            out.append(tuple(
                0.5 * (2 * p[i][k] + (p[i + 1][k] - p[i - 1][k]) * t
                       + (2 * p[i - 1][k] - 5 * p[i][k] + 4 * p[i + 1][k] - p[i + 2][k]) * t * t
                       + (3 * p[i][k] - p[i - 1][k] - 3 * p[i + 1][k] + p[i + 2][k]) * t ** 3)
                for k in (0, 1)))
    out.append(points[-1])
    return [(max(r, 0.0005), h) for r, h in out]


def render(path):
    bpy.context.scene.render.filepath = os.path.join(OUT, path)
    bpy.ops.render.render(write_still=True)


def soft_lights():
    world((1.0, 0.93, 0.84), 0.55)
    area((-3, 4, 7), 4, 420, (1, 0.90, 0.74))
    area((4, -3, 6), 5, 130, (0.85, 0.90, 1))


if "shell" in WHAT:
    reset(640, 640, 48)
    camera(2.3)
    soft_lights()
    o = cowrie()
    for face, turned in (("back", 0), ("mouth", math.pi)):
        o.matrix_world = Matrix.Rotation(turned, 4, "X")
        render(f"shell_big_{face}.png")


def link(tree, a, b):
    tree.links.new(a, b)


def noise_node(t, vec, scale, detail=6.0, rough=0.6, stretch=(1, 1, 1), distort=0.0):
    mp = t.nodes.new("ShaderNodeMapping")
    mp.inputs["Scale"].default_value = stretch
    link(t, vec, mp.inputs["Vector"])
    n = t.nodes.new("ShaderNodeTexNoise")
    n.inputs["Scale"].default_value = scale
    n.inputs["Detail"].default_value = detail
    n.inputs["Roughness"].default_value = rough
    n.inputs["Distortion"].default_value = distort
    link(t, mp.outputs["Vector"], n.inputs["Vector"])
    return n.outputs["Fac"]


def ramp(t, fac, stops):
    r = t.nodes.new("ShaderNodeValToRGB")
    e = r.color_ramp.elements
    while len(e) < len(stops):
        e.new(0.5)
    for el, (p, c) in zip(e, stops):
        el.position, el.color = p, (*c, 1)
    link(t, fac, r.inputs["Fac"])
    return r.outputs["Color"]


def textured(name, kind, a, b, rough=0.5, coat=0.0, bump=0.10):
    """paper: soft mottling; wood: long grain; marble: thin veins. a = base, b = second colour."""
    m = material(name, a, rough, 0, coat)
    t = m.node_tree
    bsdf = t.nodes["Principled BSDF"]
    geo = t.nodes.new("ShaderNodeNewGeometry").outputs["Position"]
    if kind == "paper":
        f = noise_node(t, geo, 3.0, 12, 0.75)
        col = ramp(t, f, [(0.3, b), (0.7, a)])
        height = noise_node(t, geo, 26, 4, 0.7)
    elif kind == "wood":
        f = noise_node(t, geo, 1.6, 10, 0.62, (1.0, 11.0, 1.0), 0.6)
        col = ramp(t, f, [(0.33, b), (0.50, a), (0.66, tuple(c * 1.35 for c in a))])
        height = f
    else:
        f = noise_node(t, geo, 0.75, 9, 0.58, distort=1.6)
        col = ramp(t, f, [(0.40, a), (0.485, tuple((x + y) / 2 for x, y in zip(a, b))), (0.50, b),
                          (0.515, tuple((x * 2 + y) / 3 for x, y in zip(a, b))), (0.60, a)])
        height = f
    link(t, col, bsdf.inputs["Base Color"])
    bp = t.nodes.new("ShaderNodeBump")
    bp.inputs["Strength"].default_value = bump
    bp.inputs["Distance"].default_value = 0.05
    link(t, height, bp.inputs["Height"])
    link(t, bp.outputs["Normal"], bsdf.inputs["Normal"])
    return m


def box(x, y, z, sx, sy, sz, mat, bevel=0.03, rot=0.0):
    bpy.ops.mesh.primitive_cube_add(size=1, location=(x, y, z), rotation=(0, 0, rot))
    o = bpy.context.object
    o.scale = (sx, sy, sz)
    bpy.ops.object.transform_apply(location=False, rotation=False, scale=True)
    if bevel:
        md = o.modifiers.new("b", "BEVEL")
        md.width, md.segments = bevel, 3
    o.data.materials.append(mat)
    return o


def decal(path, size, z, mat_fn):
    """A flat square at height z that shows mat_fn's material through the image's alpha."""
    bpy.ops.mesh.primitive_plane_add(size=size, location=(0, 0, z))
    o = bpy.context.object
    m = mat_fn()
    t = m.node_tree
    im = t.nodes.new("ShaderNodeTexImage")
    im.image = bpy.data.images.load(path)
    link(t, im.outputs["Alpha"], t.nodes["Principled BSDF"].inputs["Alpha"])
    o.data.materials.append(m)
    return o


def brass(rough=0.24):
    return material("brass", (0.93, 0.60, 0.20), rough, 1.0)


def lotus_png():
    from PIL import Image
    from draw import lotus_mask
    im = Image.new("RGBA", (512, 512), (255, 255, 255, 0))
    im.putalpha(lotus_mask(512))
    path = os.path.join(OUT, "lotus_decal.png")
    im.save(path)
    return path


def disc(color):
    """Style 1: the glossy lotus disc from the mockups. Radius 1."""
    body = lathe(rounded([(0.0, 0.0), (0.93, 0.0), (1.0, 0.07), (1.0, 0.36), (0.955, 0.47), (0.88, 0.50),
                          (0.82, 0.475), (0.76, 0.462), (0.0, 0.462)], 8))
    m = textured("lacquer", "wood", color, tuple(c * 0.62 for c in color), 0.24, 1.0, 0.05)
    body.data.materials.append(m)
    d = decal(lotus_png(), 1.12, 0.470, lambda: brass(0.30))
    d.location.y = 0.03
    return [body, d]


def pawn(color):
    """Style 2: a turned, lacquered pawn with brass rings."""
    out = [lathe(rounded([(0.0, 0.0), (0.72, 0.0), (0.80, 0.10), (0.74, 0.22), (0.55, 0.32), (0.40, 0.55),
                          (0.28, 0.85), (0.26, 1.05), (0.42, 1.14), (0.43, 1.20), (0.27, 1.27), (0.33, 1.38),
                          (0.48, 1.62), (0.42, 1.90), (0.20, 2.05), (0.0, 2.08)]))]
    out[0].data.materials.append(material("lacquer", color, 0.22, 0, 1.0))
    for r, h, t in ((0.765, 0.21, 0.045), (0.44, 1.17, 0.042), (0.075, 2.09, 0.06)):
        bpy.ops.mesh.primitive_torus_add(major_radius=r, minor_radius=t, major_segments=96, minor_segments=16,
                                         location=(0, 0, h))
        bpy.ops.object.shade_smooth()
        bpy.context.object.data.materials.append(brass())
        out.append(bpy.context.object)
    return out


def coin(color):
    """Style 3: a brass coin with an enamel centre."""
    rim = lathe(rounded([(0.0, 0.0), (0.96, 0.0), (1.0, 0.05), (1.0, 0.20), (0.95, 0.26), (0.80, 0.26),
                         (0.76, 0.20), (0.0, 0.20)], 8))
    rim.data.materials.append(brass(0.26))
    enamel = lathe([(0.0005, 0.215), (0.70, 0.215), (0.765, 0.205)])
    enamel.data.materials.append(material("enamel", color, 0.10, 0, 1.0))
    out = [rim, enamel]
    for k in range(28):
        a = 2 * math.pi * k / 28
        bpy.ops.mesh.primitive_uv_sphere_add(radius=0.045, location=(0.875 * math.cos(a), 0.875 * math.sin(a), 0.262))
        bpy.ops.object.shade_smooth()
        bpy.context.object.data.materials.append(brass(0.2))
        out.append(bpy.context.object)
    d = decal(lotus_png(), 0.98, 0.222, lambda: brass(0.25))
    d.location.y = 0.03
    return out + [d]


# name: (frame, frame kind, outer, inner, cross, start, tile kind)
BOARDS = {
    "teak": (((0.20, 0.070, 0.030), (0.080, 0.024, 0.010), "wood"), ((0.90, 0.73, 0.50), (0.80, 0.60, 0.37)),
             ((0.60, 0.76, 0.40), (0.50, 0.67, 0.31)), ((0.010, 0.085, 0.030), (0.006, 0.050, 0.018)),
             ((0.66, 0.76, 0.30), (0.54, 0.64, 0.20)), "paper"),
    "rosewood": (((0.115, 0.026, 0.012), (0.035, 0.007, 0.004), "wood"), ((0.86, 0.70, 0.46), (0.76, 0.58, 0.34)),
                 ((0.80, 0.50, 0.24), (0.68, 0.39, 0.16)), ((0.120, 0.022, 0.010), (0.050, 0.008, 0.004)),
                 ((0.88, 0.62, 0.28), (0.78, 0.50, 0.20)), "wood"),
    "marble": (((0.80, 0.79, 0.77), (0.24, 0.24, 0.26), "marble"), ((0.92, 0.90, 0.86), (0.66, 0.64, 0.62)),
               ((0.58, 0.76, 0.66), (0.80, 0.88, 0.82)), ((0.012, 0.135, 0.085), (0.16, 0.36, 0.26)),
               ((0.46, 0.68, 0.55), (0.70, 0.84, 0.74)), "marble"),
}
STARTS = ((0, -4), (4, 0), (0, 4), (-4, 0))


def crosses(m):
    """Safe squares, m squares out from HOME: the middle of each side, and on the big board four inside too."""
    out = {(0, -m), (m, 0), (0, m), (-m, 0)}
    return out | {(2, 2), (-2, 2), (2, -2), (-2, -2)} if m == 3 else out


def carved(name, a, b, kind):
    """Frame material: polished, with a shallow all-over carved pattern when it is wood."""
    m = textured(name, kind, a, b, 0.30, 0.8, 0.10)
    if kind != "wood":
        return m
    t = m.node_tree
    bsdf = t.nodes["Principled BSDF"]
    vor = t.nodes.new("ShaderNodeTexVoronoi")
    vor.feature = "SMOOTH_F1"
    vor.inputs["Scale"].default_value = 5.5
    link(t, t.nodes.new("ShaderNodeNewGeometry").outputs["Position"], vor.inputs["Vector"])
    wave = t.nodes.new("ShaderNodeMath")
    wave.operation = "SINE"
    mul = t.nodes.new("ShaderNodeMath")
    mul.operation = "MULTIPLY"
    mul.inputs[1].default_value = 34
    link(t, vor.outputs["Distance"], mul.inputs[0])
    link(t, mul.outputs[0], wave.inputs[0])
    bp = t.nodes.new("ShaderNodeBump")
    bp.inputs["Strength"].default_value = 0.22
    bp.inputs["Distance"].default_value = 0.03
    link(t, wave.outputs[0], bp.inputs["Height"])
    link(t, bp.outputs["Normal"], bsdf.inputs["Normal"])
    return m


def slab(x, y, z, sx, sy, sz, mat, radius, lip=0.05):
    """A box with rounded corners seen from above and a soft top edge."""
    o = box(x, y, z, sx, sy, sz, mat, 0)
    for r, seg, vertical in ((radius, 12, True), (lip, 4, False)):
        md = o.modifiers.new("b", "BEVEL")
        md.width, md.segments = r, seg
        md.limit_method = "ANGLE" if not vertical else "WEIGHT"
        if vertical:
            w = o.data.attributes.new("bevel_weight_edge", "FLOAT", "EDGE")
            for e in o.data.edges:
                p, q = (o.data.vertices[v].co for v in e.vertices)
                w.data[e.index].value = 1.0 if abs(p.z - q.z) > 1e-4 else 0.0
    bpy.ops.object.shade_auto_smooth(angle=math.radians(40))
    return o


def board(style, n=7):
    """n x n squares (7 or 5) of one unit in a carved frame, plus the four START squares."""
    m = n // 2
    starts = [(x // 4 * (m + 1), y // 4 * (m + 1)) for x, y in ((0, -4), (4, 0), (0, 4), (-4, 0))]
    (fa, fb, fk), outer, inner, cross, start, kind = BOARDS[style]
    frame = carved("frame", fa, fb, fk)
    bed = material("bed", tuple(c * 0.45 for c in fb) if fk == "wood" else (0.30, 0.31, 0.31), 0.6)
    mats = {k: textured(k, kind, *c, 0.55 if kind == "paper" else 0.32, 0 if kind == "paper" else 0.5, 0.06)
            for k, c in (("outer", outer), ("inner", inner), ("cross", cross), ("start", start))}
    bone = material("bone", (0.86, 0.76, 0.52), 0.35, 0, 0.4) if style != "rosewood" else brass(0.34)
    slab(0, 0, 0.04, n + 0.94, n + 0.94, 0.42, frame, 0.32, 0.07)
    slab(0, 0, 0.09, n + 0.62, n + 0.62, 0.38, frame, 0.20, 0.04)       # inner step of the frame
    box(0, 0, 0.12, n + 0.06, n + 0.06, 0.34, bed, 0.02)
    for x, y in starts:
        slab(x, y, 0.07, 1.26, 1.26, 0.46, frame, 0.16, 0.06)
        box(x, y, 0.13, 1.03, 1.03, 0.36, bed, 0.02)
    tile, top = 0.955, 0.27

    def square(x, y, mat):
        slab(x, y, top, tile, tile, 0.14, mat, 0.045, 0.022)

    for x in range(-m, m + 1):
        for y in range(-m, m + 1):
            if (x, y) == (0, 0):
                square(x, y, brass(0.42))
                continue
            k = "cross" if (x, y) in crosses(m) else "inner" if max(abs(x), abs(y)) < m else "outer"
            square(x, y, mats[k])
            if k == "cross":
                for sg in (1, -1):
                    slab(x, y, top + 0.075, 1.06, 0.052, 0.03, bone, 0.025, 0.010).rotation_euler.z = sg * math.pi / 4
    for x, y in starts:
        square(x, y, mats["start"])


def tray():
    """The throwing tray: 9.3 x 3.0 units, rounded rim, lamp-lit floor."""
    rim = textured("rim", "wood", (0.27, 0.085, 0.026), (0.12, 0.030, 0.010), 0.22, 1.0, 0.06)
    floor = textured("floor", "wood", (0.200, 0.062, 0.020), (0.085, 0.022, 0.007), 0.33, 0.6, 0.05)
    outer = slab(0, 0, 0.25, 9.3, 3.0, 0.7, rim, 0.62, 0.14)
    cut = slab(0, 0, 0.62, 8.86, 2.56, 0.7, rim, 0.44, 0.05)
    cut.hide_render = True
    md = outer.modifiers.new("hollow", "BOOLEAN")
    md.operation, md.object, md.solver = "DIFFERENCE", cut, "EXACT"
    slab(0, 0, 0.0, 9.0, 2.7, 0.56, floor, 0.44, 0.01)


if "pieces" in WHAT:
    for style, make in (("disc", disc), ("pawn", pawn), ("coin", coin)):
        for name, color in COLORS.items():
            tall = style == "pawn"
            reset(256, 352 if tall else 256, 64)
            camera(3.05 if tall else 2.25, 40 if tall else 14, (0, 0, 0.88 if tall else 0.22))
            soft_lights()
            make(color)
            render(f"piece_{style}_{name}.png")

for n in [k for k, word in ((7, "board"), (5, "board5")) if word in WHAT]:
    for style in BOARDS:
        reset(1368, 1368, 64)
        camera(n + 2.5)  # 0.25 of a square spare all round; 144 pixels per square on the big board
        world((1.0, 0.95, 0.88), 0.62)
        area((-6, 7, 11), 7, 1350, (1, 0.93, 0.82))
        board(style, n)
        render(f"board_{style}.png" if n == 7 else f"board5_{style}.png")

if "tray" in WHAT:
    reset(1368, 480, 96)
    camera(9.5, 16, (0, -0.02, 0.2))
    world((1.0, 0.72, 0.45), 0.40)
    area((-3.5, 5, 5), 1.2, 330, (1, 0.62, 0.28))
    area((3.8, 5, 5), 1.2, 330, (1, 0.62, 0.28))
    area((0, -6, 7), 5, 260, (1, 0.80, 0.60))
    tray()
    render("tray.png")

if "title" in WHAT:
    # the board from the mockup's title screen, seen at an angle; cut out, so any backdrop fits behind it
    reset(1240, 1180, 96)
    cam = bpy.data.objects.new("cam", bpy.data.cameras.new("cam"))
    cam.data.lens, cam.data.sensor_width = 66, 36
    cam.location = Vector((0.0, -15.2, 17.6))
    cam.rotation_euler = (Vector((0.15, -1.15, 0)) - cam.location).to_track_quat("-Z", "Y").to_euler()
    bpy.context.collection.objects.link(cam)
    bpy.context.scene.camera = cam
    world((1.0, 0.86, 0.78), 0.45)
    sun = bpy.data.lights.new("sun", "SUN")
    sun.energy, sun.angle, sun.color = 3.3, 0.05, (1, 0.80, 0.56)
    so = bpy.data.objects.new("sun", sun)
    so.rotation_euler = Vector((-0.62, 0.50, 0.95)).to_track_quat("Z", "Y").to_euler()
    bpy.context.collection.objects.link(so)

    turn = bpy.data.objects.new("turn", None)
    bpy.context.collection.objects.link(turn)
    before = set(bpy.data.objects)
    board("teak")
    decal(os.path.join(OUT, "home_decal.png"), 1.0, 0.345, lambda: material("ink", (0.10, 0.03, 0.01), 0.5))
    for k, (x, y) in enumerate(STARTS):
        d = decal(os.path.join(OUT, "start_decal.png"), 1.0, 0.345, lambda: material("ink2", (0.02, 0.09, 0.02), 0.5))
        d.location = (x, y, 0.345)
    for color, x, y in (("blue", -1, 2), ("red", 2, 3), ("red", -2, -1), ("blue", 1, -1), ("yellow", 3, 0),
                        ("green", 0, -2)):
        for p in disc(COLORS[color]):
            p.scale = (0.40, 0.40, 0.40) if p.name.startswith("lathe") else (0.40, 0.40, 1)
            p.location = (x, y + p.location.y * 0.4, 0.345 + p.location.z * 0.4)
    for o in set(bpy.data.objects) - before:
        o.parent = turn
    turn.rotation_euler = (0, 0, math.radians(17))
    turn.location = (0, 0.75, 0.14)
    for x, y, a, roll in ((1.15, -5.5, 0.55, 180), (2.35, -4.75, -0.5, 172), (3.55, -5.4, 0.35, 0), (2.4, -6.15, -0.15, 180)):
        o = cowrie()
        o.scale = (0.62, 0.62, 0.62)
        o.rotation_euler = (math.radians(roll), 0, a)
        o.location = (x, y, 0.20)
    render("title.png")
