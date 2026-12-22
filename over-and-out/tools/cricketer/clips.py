"""Idle, walk, jog and sprint: Quaternius Universal Animation Library (CC0), refitted to the shared skeleton."""
from rig import *

def build_clips(arm, UAL):
    """Refits UAL clips: aligns both rest poses limb by limb, then copies each bone's world turn."""
    scene = bpy.context.scene; before = set(bpy.data.objects); bpy.ops.import_scene.gltf(filepath=UAL)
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
                if n in ('neck_01', 'head'): turn = turn.to_quaternion().slerp(Quaternion(), .85 if n == 'head' else .45).to_matrix()      # runners here watch the ball, not the ground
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
