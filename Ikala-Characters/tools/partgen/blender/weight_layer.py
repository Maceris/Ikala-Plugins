"""Give a shaped garment (see shape_layer.py) the mannequin's skin weights, and check how it
holds up when the body moves.

The weights come from the body under it: each garment vertex takes the weights of the nearest
point of the body's surface, blended across that face, for every bone, the girth and muscle
bones the sliders use among them, unsmoothed: smoothing made the garment lag the body at bent
joints (jeans seated showed 10% of the body they cover with three rounds, 4% with none). They are
limited to the four strongest per vertex, as characters are drawn with.

The check poses the rig a few ways (arms down, forward and up, seated with the knees bent,
elbows bent, crouched and twisted at the waist) and measures, in each, how much of the body the
garment covered at rest can be seen, and how much of the garment ends up inside the body. The
runtime doesn't draw the skin a worn part covers at rest (see hidden_skin), so skin poking through
the cloth there is never seen; what is seen is a hole, where the cloth has moved off skin that
isn't drawn, and skin near the garment's openings, which is drawn, come out through it.

    blender -b --python weight_layer.py -- --garment <shaped.glb> --body <male.blend> --out <folder>
        [--bare foot.L,foot.R]

writes weighted.glb (the garment skinned to the rig, at rest), weighted.blend (the mannequin with
the weighted garment on it, for the bake), weights.json and renders pose_0.png to pose_3.png of
the garment in each pose.

A garment that hangs (--hang: a skirt or a robe) takes other weights below the hips: the nearest
skin's would split it between the legs, the cloth between them following one thigh or the other.
There it follows the hips, less so further down, to half by the knees, and the rest the thighs,
blended across the body from one to the other (see hang_weights), as a skirt swings with both
legs.
"""

import argparse
import json
import math
import os
import sys

import bpy
import numpy as np
from mathutils import Matrix, Quaternion, Vector
from mathutils.bvhtree import BVHTree

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from bodies import body_meshes, nearest, tree, world_vertices  # noqa: E402
from fit_layer import import_figure, render  # noqa: E402
from fit_body import plan_slots  # noqa: E402
from shape_layer import (ARM_CHAINS, LEG_CHAINS, LIMBS, bone_segments, owners,  # noqa: E402
                         with_beyond)

# Bones each vertex may follow, as characters are drawn with
INFLUENCES = 4
# The least share of its weight a garment vertex nearest a limb must take from that limb (or the
# bone it hangs from); less, and it takes the limb's skin's weights alone
ON_LIMB = 0.5
# How far down a limb's first bone, as a share of it, the limb's own weights start to apply
LIMB_FROM = 0.25
# The vertex group marking those while they take them again
LIMB_FIX = "limb_fix"
# A hanging garment's cloth below the hips hands its weight from the hips to the legs over this
# share of the way down to the knees (see hang_weights), and from the thighs to the shins within
# HANG_KNEE meters of the knees. Half the hips' weight kept down to the knees left a seated
# figure's knees and shins poking through the lap, the cloth turning half as far as the thighs
HANG_HIPS_DOWN = 0.3
HANG_KNEE = 0.06
# The bone a hanging garment follows the hips by
HIPS = "hips"
# A hanging garment's bell sleeves (see sleeve_weights): within this many meters of an arm's bones
# seen from above, and this many meters to SLEEVE_DEPTH under them
SLEEVE_SPAN = 0.08
SLEEVE_BELOW = 0.05
SLEEVE_DEPTH = 0.5
SLEEVE_OUT = 0.03
# And past the forearm's end by this many meters, where a bell sleeve's tail hangs past the hand
# (see shell_layer.SLEEVE_RUN): left to the skirt's weights, it stayed by the hips as the arm
# came down, stretched into a fan
SLEEVE_PAST = 0.25
# How far out from the body a garment counts as covering it, in meters
COVER_REACH = 0.05
# The runtime's rule for the skin a worn part hides, as com.ikalagaming.characters.view.PartRegions
# has it (keep them the same): a body triangle is hidden if the part lies along its normal, from
# HIDE_INSIDE meters inside to HIDE_REACH outside, at its middle and at each corner moved
# CORNER_INSET of the way to the middle, and fewer than SEEN_RAYS of LOOK_RAYS rays, from
# LOOK_INSIDE under its middle over a cone LOOK_ANGLE degrees round its normal, get out past it
HIDE_INSIDE = 0.04
HIDE_REACH = 0.12
CORNER_INSET = 0.15
LOOK_INSIDE = 0.005
LOOK_ANGLE = 70
LOOK_RAYS = 32
SEEN_RAYS = 3
# The test poses: each bone turned about a world axis, in degrees. Blender space: Z up, the body
# facing -Y, its left side on +X; the arms rest 45 degrees below straight out
POSES = [
    ("arms down", {"upperarm.L": ("Y", 40), "upperarm.R": ("Y", -40)}),
    ("arms forward", {"upperarm.L": ("Z", -70), "upperarm.R": ("Z", 70)}),
    ("arms up", {"upperarm.L": ("Y", -70), "upperarm.R": ("Y", 70)}),
    ("seated", {"thigh.L": ("X", -80), "thigh.R": ("X", -80),
                "shin.L": ("X", 90), "shin.R": ("X", 90)}),
    # Bent at the elbows, the forearms swung forward; crouched deep, leaning forward; and turned
    # at the waist
    ("elbows bent", {"forearm.L": ("Z", -110), "forearm.R": ("Z", 110)}),
    ("crouched", {"thigh.L": ("X", -115), "thigh.R": ("X", -115),
                  "shin.L": ("X", 135), "shin.R": ("X", 135), "spine": ("X", 25)}),
    ("twisted", {"spine": ("Z", 30), "chest": ("Z", 25)}),
]
GARMENT_COLOR = (0.85, 0.45, 0.15, 1)
BODY_COLOR = (0.7, 0.7, 0.72, 1)


def weight_source(bodies):
    """One mesh of the whole body at rest with its weights, joined from copies of its slots."""
    copies = []
    for obj in bodies:
        copy = obj.copy()
        copy.data = obj.data.copy()
        copy.modifiers.clear()
        copy.parent = None
        copy.matrix_world = obj.matrix_world
        bpy.context.scene.collection.objects.link(copy)
        copies.append(copy)
    bpy.ops.object.select_all(action="DESELECT")
    for copy in copies:
        copy.select_set(True)
    bpy.context.view_layer.objects.active = copies[0]
    bpy.ops.object.join()
    source = bpy.context.view_layer.objects.active
    source.name = "weight_source"
    return source


def lift_bare(garment, armature, bare):
    """Hand the weights a garment took from bones it leaves bare, like the feet under a pair of
    pants, and the bones under them, to the bone above: a hem lies nearest the top of the foot,
    and would follow it up into a point whenever the foot turns."""
    for root in bare:
        if root not in armature.data.bones or armature.data.bones[root].parent is None:
            continue
        bone = armature.data.bones[root]
        family = {root} | {b.name for b in bone.children_recursive}
        groups = [garment.vertex_groups[n] for n in family if n in garment.vertex_groups]
        if not groups:
            continue
        parent = (garment.vertex_groups.get(bone.parent.name)
                  or garment.vertex_groups.new(name=bone.parent.name))
        indices = {g.index for g in groups}
        for vertex in garment.data.vertices:
            moved = sum(e.weight for e in vertex.groups if e.group in indices)
            if moved > 0:
                parent.add([vertex.index], moved, "ADD")
        for group in groups:
            group.remove(list(range(len(garment.data.vertices))))


def copy_weights(garment, source, only=None):
    """Copy a body's weights onto the garment from its nearest surface, onto every vertex or only
    those in a vertex group."""
    transfer = garment.modifiers.new("weights", "DATA_TRANSFER")
    transfer.object = source
    transfer.use_vert_data = True
    transfer.data_types_verts = {"VGROUP_WEIGHTS"}
    transfer.vert_mapping = "POLYINTERP_NEAREST"
    transfer.layers_vgroup_select_src = "ALL"
    transfer.layers_vgroup_select_dst = "NAME"
    if only is not None:
        transfer.vertex_group = only
    bpy.ops.object.select_all(action="DESELECT")
    garment.select_set(True)
    bpy.context.view_layer.objects.active = garment
    bpy.ops.object.modifier_apply(modifier=transfer.name)


def keep_limbs_whole(garment, bodies, armature):
    """Give the garment's vertices nearest a limb that took their weights mostly off it (less than
    ON_LIMB) the weights of that limb's skin alone. Weights come from the nearest skin, which for
    a sleeve under the arm can be the chest (the bust, on the female body), or for a leg's inner
    side the other leg: those stayed behind as the limb moved, tearing the sleeve. Gives how many
    vertices took them again."""
    segments = bone_segments(armature)
    points = np.array([garment.matrix_world @ v.co for v in garment.data.vertices])
    nearest = owners(points, segments)
    slots = plan_slots()
    fixed = 0
    for chain in LIMBS:
        root = chain[0]
        if root not in armature.data.bones:
            continue
        limb = with_beyond(armature, [root])
        parent = armature.data.bones[root].parent
        allowed = {garment.vertex_groups[n].index for n in limb | {parent and parent.name}
                   if n in garment.vertex_groups}
        # Past the joint with the body only: a shirt's hem at the hips lies nearest the thigh,
        # and taking its weights alone swung it with the leg, tearing the waist into shards
        head, tail = segments[root]
        along = (points - head) @ (tail - head) / max(float(np.dot(tail - head, tail - head)),
                                                        1e-9)
        on = np.flatnonzero(np.isin(nearest, list(limb)) & (along > LIMB_FROM))
        wrong = [int(i) for i in on
                 if sum(e.weight for e in garment.data.vertices[i].groups if e.group in allowed)
                 < ON_LIMB * max(1e-6, sum(e.weight for e in garment.data.vertices[i].groups))]
        names = [s for s, slot in slots.items() if set(slot["bones"]) & limb]
        skin = [o for o in bodies if any(o.name.endswith("_" + name) for name in names)]
        if not wrong or not skin:
            continue
        for group in garment.vertex_groups:
            group.remove(wrong)
        marked = garment.vertex_groups.new(name=LIMB_FIX)
        marked.add(wrong, 1.0, "REPLACE")
        source = weight_source(skin)
        copy_weights(garment, source, LIMB_FIX)
        bpy.data.objects.remove(source)
        garment.vertex_groups.remove(garment.vertex_groups[LIMB_FIX])
        fixed += len(wrong)
    return fixed


def hang_weights(garment, armature):
    """Give a hanging garment's vertices below the hips the hips' weight, from all of it there to
    none HANG_HIPS_DOWN of the way down to the knees, and the rest the legs', the thighs' above
    the knees and the shins' below (eased over HANG_KNEE), blended across the body from one
    leg's middle to the other's: seated, the lap lies over the thighs and the cloth below the
    knees hangs in front of the shins. Gives how many vertices took them."""
    segments = bone_segments(armature)
    thighs = [chain[0] for chain in LEG_CHAINS]
    shins = [chain[1] for chain in LEG_CHAINS]
    if HIPS not in segments or not all(t in segments for t in thighs + shins):
        return 0
    hip = float(np.mean([segments[t][0][2] for t in thighs]))
    knee = float(np.mean([segments[t][1][2] for t in thighs]))
    left, right = (float(segments[t][0][0]) for t in thighs)
    points = np.array([garment.matrix_world @ v.co for v in garment.data.vertices])
    # A sleeve's end hangs past the wrist, below the hips: it keeps the arm's weights it took. Given
    # the skirt's, it stayed by the hips as the arm came down, stretched into a fan
    arms = with_beyond(armature, [chain[0] for chain in ARM_CHAINS])
    names = {group.index: group.name for group in garment.vertex_groups}
    on_arm = np.array([bool(v.groups) and names[max(v.groups, key=lambda g: g.weight).group]
                       in arms for v in garment.data.vertices])
    below = np.flatnonzero((points[:, 2] < hip) & ~on_arm)
    if not len(below):
        return 0
    down = np.clip((hip - points[below, 2]) / max((hip - knee) * HANG_HIPS_DOWN, 1e-6), 0, 1)
    hips = 1 - down * down * (3 - 2 * down)
    shin = np.clip((knee + HANG_KNEE - points[below, 2]) / (2 * HANG_KNEE), 0, 1)
    shin = shin * shin * (3 - 2 * shin)
    across = np.clip((points[below, 0] - right) / (left - right), 0, 1)
    across = across * across * (3 - 2 * across)
    for group in garment.vertex_groups:
        group.remove(below.tolist())
    legs = 1 - hips
    shares = {HIPS: hips,
              thighs[0]: legs * (1 - shin) * across, thighs[1]: legs * (1 - shin) * (1 - across),
              shins[0]: legs * shin * across, shins[1]: legs * shin * (1 - across)}
    for name, share in shares.items():
        group = garment.vertex_groups.get(name) or garment.vertex_groups.new(name=name)
        for index, weight in zip(below, share):
            if weight > 0:
                group.add([int(index)], float(weight), "REPLACE")
    return len(below)


def sleeve_weights(garment, armature):
    """Give a hanging garment's bell sleeves, hanging below an arm (within SLEEVE_SPAN of its
    bones, the forearm's run on SLEEVE_PAST past its end, seen from above, SLEEVE_BELOW to
    SLEEVE_DEPTH meters under them, and further out than the shoulder by SLEEVE_OUT), the weight
    of the arm bone above alone: the nearest skin there is
    the hips' or a thigh's, which swung them with the legs. The torso's sides under the armpit
    are left as they are. Gives how many vertices took them."""
    segments = bone_segments(armature)
    points = np.array([garment.matrix_world @ v.co for v in garment.data.vertices])
    best = np.full(len(points), np.inf)
    bone = np.full(len(points), "", dtype=object)
    for chain in ARM_CHAINS:
        for name in chain[:2]:
            if name not in segments:
                continue
            head, tail = (np.asarray(p, dtype=float) for p in segments[name])
            flat = tail[:2] - head[:2]
            past = 1.0 if name == chain[0] else 1.0 + SLEEVE_PAST / max(
                float(np.linalg.norm(tail - head)), 1e-6)
            t = np.clip((points[:, :2] - head[:2]) @ flat / max(float(flat @ flat), 1e-9), 0, past)
            above = head + np.outer(t, tail - head)
            apart = np.linalg.norm(points[:, :2] - above[:, :2], axis=1)
            under = above[:, 2] - points[:, 2]
            out = np.abs(points[:, 0]) > abs(float(segments[chain[0]][0][0])) + SLEEVE_OUT
            fits = (apart < SLEEVE_SPAN) & (under > SLEEVE_BELOW) & (under < SLEEVE_DEPTH) & out
            better = fits & (apart < best)
            best[better] = apart[better]
            bone[better] = name
    chosen = np.flatnonzero(bone != "")
    if not len(chosen):
        return 0
    for group in garment.vertex_groups:
        group.remove(chosen.tolist())
    for index in chosen:
        group = garment.vertex_groups.get(bone[index]) or garment.vertex_groups.new(
            name=bone[index])
        group.add([int(index)], 1.0, "REPLACE")
    return len(chosen)


def transfer_weights(garment, source, armature, bare=(), bodies=(), hang=False):
    """Give the garment the body's weights, at most INFLUENCES per vertex, none from the bones it
    leaves bare, its limbs' only from their limbs given the body's meshes (see keep_limbs_whole),
    a hanging garment's below the hips blended (see hang_weights), and skin it to the armature.
    Gives how many vertices took a limb's weights again."""
    for group in source.vertex_groups:
        garment.vertex_groups.new(name=group.name)
    copy_weights(garment, source)
    fixed = keep_limbs_whole(garment, bodies, armature) if bodies else 0
    lift_bare(garment, armature, bare)
    if hang:
        hang_weights(garment, armature)
        sleeve_weights(garment, armature)
    bpy.ops.object.mode_set(mode="WEIGHT_PAINT")
    bpy.ops.object.vertex_group_limit_total(group_select_mode="ALL", limit=INFLUENCES)
    bpy.ops.object.vertex_group_normalize_all(group_select_mode="ALL", lock_active=False)
    bpy.ops.object.vertex_group_clean(group_select_mode="ALL", limit=0.001)
    bpy.ops.object.mode_set(mode="OBJECT")
    garment.parent = armature
    skin = garment.modifiers.new("Armature", "ARMATURE")
    skin.object = armature
    return fixed


def pose(armature, turns):
    """Turn bones about world axes from rest; with none, back to rest."""
    for bone in armature.pose.bones:
        bone.rotation_mode = "QUATERNION"
        bone.rotation_quaternion = Quaternion()
    for name, (axis, degrees) in turns.items():
        bone = armature.pose.bones[name]
        rest = bone.bone.matrix_local.to_3x3()
        world = Matrix.Rotation(math.radians(degrees), 3, axis)
        bone.rotation_quaternion = (rest.inverted() @ world @ rest).to_quaternion()
    bpy.context.view_layer.update()


def surfaces(bodies, garment):
    """The body and garment as they are now posed: points, triangles, normals and trees."""
    points, faces, offset = [], [], 0
    for obj in bodies:
        co, tris = world_vertices(obj)
        points.append(co)
        faces.append(tris + offset)
        offset += len(co)
    body_points, body_faces = np.concatenate(points), np.concatenate(faces)
    garment_points, garment_faces = world_vertices(garment)
    body_tree = tree(body_points, body_faces)
    garment_tree = BVHTree.FromPolygons([tuple(p) for p in garment_points],
                                        [tuple(f) for f in garment_faces])
    return body_points, body_faces, garment_points, body_tree, garment_tree


def vertex_normals(points, faces):
    n = np.zeros_like(points)
    a, b, c = points[faces[:, 0]], points[faces[:, 1]], points[faces[:, 2]]
    face = np.cross(b - a, c - a)
    for k in range(3):
        np.add.at(n, faces[:, k], face)
    return n / np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-12)


def triangles_of(points, faces):
    """Each triangle's middle, unit normal and corners, and whether it has any area."""
    corners = points[faces]
    normals = np.cross(corners[:, 1] - corners[:, 0], corners[:, 2] - corners[:, 0])
    length = np.linalg.norm(normals, axis=1)
    normals = normals / np.maximum(length, 1e-20)[:, None]
    return corners.mean(1), normals, corners, length > 0


def segment_hits(tree, start, end):
    """Whether a segment crosses a tree's surface."""
    way = Vector((end - start).tolist())
    length = way.length
    return length > 0 and tree.ray_cast(Vector(start.tolist()), way / length, length)[0] is not None


def look_rays():
    """PartRegions.looks: LOOK_RAYS directions over a cone round +Z on a golden spiral, the most
    slanted first, each long enough to get HIDE_REACH out from the skin."""
    lowest = math.cos(math.radians(LOOK_ANGLE))
    r = np.arange(LOOK_RAYS)
    z = lowest + (r + 0.5) / LOOK_RAYS * (1 - lowest)
    ring = np.sqrt(1 - z * z)
    angle = math.pi * (3 - math.sqrt(5)) * r
    length = (HIDE_REACH + LOOK_INSIDE) / z
    return np.stack([length * ring * np.cos(angle), length * ring * np.sin(angle), length * z], 1)


def hidden_skin(body_points, body_faces, garment_tree):
    """Which body triangles the runtime doesn't draw under the garment, at rest (see
    HIDE_INSIDE)."""
    middles, normals, corners, real = triangles_of(body_points, body_faces)
    looks = look_rays()
    hidden = np.zeros(len(body_faces), dtype=bool)
    for t in np.flatnonzero(real):
        middle, normal = middles[t], normals[t]
        samples = [middle] + [c + (middle - c) * CORNER_INSET for c in corners[t]]
        if not all(segment_hits(garment_tree, s - HIDE_INSIDE * normal, s + HIDE_REACH * normal)
                   for s in samples):
            continue
        # Then its middle can't be seen through an opening
        side = np.array((1.0, 0, 0)) if abs(normal[0]) < 0.9 else np.array((0, 1.0, 0))
        across = np.cross(normal, side)
        across /= np.linalg.norm(across)
        up = np.cross(normal, across)
        start = middle - LOOK_INSIDE * normal
        out = 0
        for r, (a, u, n) in enumerate(looks):
            if not segment_hits(garment_tree, start, start + a * across + u * up + n * normal):
                out += 1
                if out >= SEEN_RAYS:
                    break
            if out + LOOK_RAYS - 1 - r < SEEN_RAYS:
                break
        hidden[t] = out < SEEN_RAYS
    return hidden


def covered(body_points, body_faces, garment_tree):
    """Which body triangles have the garment over them, looking out along the normal from their
    middles."""
    middles, normals, _, real = triangles_of(body_points, body_faces)
    return np.array([bool(ok) and segment_hits(garment_tree, m, m + n * COVER_REACH)
                     for m, n, ok in zip(middles, normals, real)])


def holes(body_points, body_faces, garment_tree, hidden):
    """Which hidden body triangles the garment has moved off, from HIDE_INSIDE inside them to
    HIDE_REACH out: seen through, into the body."""
    middles, normals, _, _ = triangles_of(body_points, body_faces)
    gone = np.zeros(len(body_faces), dtype=bool)
    for t in np.flatnonzero(hidden):
        gone[t] = not segment_hits(garment_tree, middles[t] - HIDE_INSIDE * normals[t],
                                   middles[t] + HIDE_REACH * normals[t])
    return gone


def inside(garment_points, body_tree):
    """Which garment vertices are inside the body (see bodies.Surface)."""
    return nearest(garment_points, body_tree)[1] < 0


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--garment", required=True)
    parser.add_argument("--body", required=True)
    parser.add_argument("--out", required=True)
    parser.add_argument("--bare", default="", help="Comma-separated bones the layer leaves bare.")
    parser.add_argument("--hang", action="store_true", help="The garment hangs over both legs "
                        "as one, like a skirt or a robe.")
    args = parser.parse_args(argv)
    os.makedirs(args.out, exist_ok=True)

    bpy.ops.wm.open_mainfile(filepath=os.path.abspath(args.body))
    armature = next(o for o in bpy.data.objects if o.type == "ARMATURE")
    armature.data.pose_position = "POSE"
    # The saved clips play through animation tracks, which would override the test poses
    armature.animation_data_clear()
    pose(armature, {})
    bodies = body_meshes()
    garment = import_figure(args.garment)
    garment.name = "garment"
    bpy.ops.object.select_all(action="DESELECT")
    garment.select_set(True)
    bpy.context.view_layer.objects.active = garment
    bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)
    source = weight_source(bodies)
    limb_fixed = transfer_weights(garment, source, armature,
                                  [b for b in args.bare.split(",") if b], bodies, args.hang)
    bpy.data.objects.remove(source)

    body_points, body_faces, garment_points, body_tree, garment_tree = surfaces(bodies, garment)
    at_rest = covered(body_points, body_faces, garment_tree)
    hidden = hidden_skin(body_points, body_faces, garment_tree)
    report = {"covered_body_triangles": int(at_rest.sum()),
              "hidden_body_triangles": int(hidden.sum()), "limb_weights_fixed": limb_fixed,
              "poses": {}}

    flat = bpy.data.materials.new("garment")
    flat.diffuse_color = GARMENT_COLOR
    garment.data.materials.clear()
    garment.data.materials.append(flat)
    skin = bpy.data.materials.new("body")
    skin.diffuse_color = BODY_COLOR
    for obj in bodies:
        obj.data.materials.clear()
        obj.data.materials.append(skin)

    for k, (name, turns) in enumerate(POSES):
        pose(armature, turns)
        body_points, body_faces, garment_points, body_tree, garment_tree = surfaces(
            bodies, garment)
        now = covered(body_points, body_faces, garment_tree)
        # Drawn skin that came out through the cloth, and holes where the cloth left hidden skin
        through = at_rest & ~now & ~hidden
        gone = holes(body_points, body_faces, garment_tree, hidden)
        share = 100 / max(1, at_rest.sum())
        report["poses"][name] = {
            "body_showing_pct": round(float((through | gone).sum() * share), 2),
            "skin_through_pct": round(float(through.sum() * share), 2),
            "holes_pct": round(float(gone.sum() * share), 2),
            "garment_inside_pct": round(float(inside(garment_points, body_tree).mean()) * 100,
                                        2),
        }
        render(os.path.join(args.out, "pose_%d.png" % k), 30, "MATERIAL")
    print("[weight_layer]", json.dumps(report))
    with open(os.path.join(args.out, "weights.json"), "w", encoding="utf-8") as file:
        json.dump(report, file, indent=1)

    pose(armature, {})
    bpy.ops.object.select_all(action="DESELECT")
    armature.select_set(True)
    garment.select_set(True)
    bpy.ops.export_scene.gltf(filepath=os.path.join(args.out, "weighted.glb"),
                              export_format="GLB", use_selection=True, export_skins=True,
                              export_animations=False)
    bpy.ops.wm.save_as_mainfile(filepath=os.path.join(args.out, "weighted.blend"))


if __name__ == "__main__":
    main()
