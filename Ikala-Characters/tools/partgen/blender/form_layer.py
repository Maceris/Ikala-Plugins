"""Give a garment fitted to a body (see bake_layer.py and variant_layer.py) its clothing form
targets: for each body slot it lies over and each of the slot's four sides (see sectors.py), a
morph target named "form:<slot>:<side>" moving each vertex out far enough to clear the body
plan's bulkiest form (a share of that slot's radius), times how much that slot owns the vertex (1
over the slot, easing to 0 within TAPER of it, the slots' shares adding up to 1), times how much the side does (easing from one
side to the next round the slot, the four adding up to 1). The character code scales each
target by how far the body part worn there stands out on that side (see PartForms.java), so
jeans over a robot leg stand out around the leg and stay snug at the waist, and a sleeve over a
lump on one side of an arm stands out on that side.
Its weights, texture layout, textures and tint mask stay as they are; a layer others go over is
first pulled in to its reach, a share of each slot's radius, if it stands out further.

It also reports which of the slots its layers cover it really covers (a t-shirt leaves the arms
bare) and how far it stands out over each, as a share of the slot's radius.

Each vertex moves straight out from its nearest point on the body, as far as it takes to clear the
form by the gap, so loose cloth moves less than snug cloth. A hanging garment (--hang: a skirt
or a robe) is measured from the hull around both legs it was built on (see shape_layer.py's
hang_surface), not from each leg: from the legs, the cloth by the hips, nearest the body, moved
out the most and the skirt below it less, a tire round the hips. And cloth falls from the widest
point, so below the hips none of it moves out less than the band round the hips does, looking out
the same way (see hang_floor). Where those directions part,
as in an armpit or the crotch, the moves are averaged with the neighbors' a few times, over
vertices welded by position so the mesh's UV seams move as one and don't open. Where the form's
shell meets itself, as an arm's and the chest's do in the armpit, pushing a vertex out from one
puts it into the other, so those are pushed out to the layer's gap again (see shape_layer.py).

    blender -b --python form_layer.py -- --mesh <garment.glb> --body <male.blend>
        --share 0.45 --radii <json> --slots torso,upperArm.L,... [--reach 0.25]
        --gap 0.004 --out <file.glb> --preview <folder>

writes the garment with its targets, form.json and renders preview_20.png and preview_21.png in
the preview folder: the garment pushed out over every slot, from the front and back.
"""

import argparse
import json
import os
import sys

import bpy
import numpy as np
from mathutils import Vector

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import fit_accessory as hat  # noqa: E402
import sectors  # noqa: E402
from bodies import body_meshes, nearest, tree, world_vertices  # noqa: E402
from fit_body import plan_slots  # noqa: E402
from fit_layer import render  # noqa: E402
from shape_layer import hang_surface, shape  # noqa: E402

# What the targets' names start with, then the slot (see GltfImporter.FORM_TARGET_PREFIX)
TARGET_PREFIX = "form:"
# What the mannequin's slot meshes' names start with, then the slot
SLOT_PREFIX = "mannequin_"
# How far into a neighboring slot a slot's share of the move eases to nothing, in meters
TAPER = 0.08
# The least share a slot must have of some vertex to get a target
LEAST_SHARE = 0.01
# How many times each vertex's move is averaged with its neighbors'
SMOOTH_ROUNDS = 4
# How close vertices must be to count as one when welding by position, in meters
WELD = 1e-5
# A slot counts as covered when this share of its skin has the garment over it
COVERED_SHARE = 0.1
# The garment is over a point of skin when straight out from it, it is within this share of the
# slot's radius, plus the most a body part may stand out
OVER_REACH = 1.0
# How far a layer stands out over a slot, for accessories resting on it: this percentile of its
# vertices'
STANDOFF_PERCENTILE = 50
# A hanging garment's cloth below the hips bone's head moves out at least as far as the band
# within HANG_BAND meters of that height does (see hang_floor), in HANG_DIRECTIONS directions round
# the hips, each the band's median move there, averaged with its neighbors HANG_ROUNDS times: the
# medians, not the most, and smoothed, as a robe's panels stand out unevenly (taking the most
# each vertex above had made spikes and flared rings)
HIPS = "hips"
HANG_BAND = 0.08
HANG_DIRECTIONS = 16
HANG_ROUNDS = 2


def welded(points, faces):
    """Each vertex's index among the distinct positions, and those positions' neighbor pairs."""
    keys = np.round(points / WELD).astype(np.int64)
    _, index = np.unique(keys, axis=0, return_inverse=True)
    index = index.reshape(-1)
    pairs = np.concatenate([faces[:, [0, 1]], faces[:, [1, 2]], faces[:, [2, 0]]])
    pairs = index[pairs]
    pairs = pairs[pairs[:, 0] != pairs[:, 1]]
    return index, np.unique(np.sort(pairs, axis=1), axis=0)


def push_out(points, faces, surface, offset):
    """How far each vertex moves to stand offset (one for all, or one for each vertex) further
    out from the body."""
    closest, signed = nearest(points, surface)
    away = points - closest
    length = np.linalg.norm(away, axis=1, keepdims=True)
    # Inside the body, the way out is the other way
    away *= np.sign(signed)[:, None] / np.maximum(length, 1e-9)
    index, pairs = welded(points, faces)
    count = index.max() + 1
    offsets = np.broadcast_to(np.asarray(offset, dtype=float), len(points))
    sizes = np.maximum(np.bincount(index, minlength=count), 1)
    welded_offset = np.bincount(index, weights=offsets, minlength=count) / sizes
    move = np.zeros((count, 3))
    np.add.at(move, index, away * offsets[:, None])
    move /= sizes[:, None]
    for _ in range(SMOOTH_ROUNDS):
        total = move.copy()
        neighbors = np.ones(count)
        np.add.at(total, pairs[:, 0], move[pairs[:, 1]])
        np.add.at(total, pairs[:, 1], move[pairs[:, 0]])
        np.add.at(neighbors, pairs.ravel(), 1)
        move = total / neighbors[:, None]
    # Averaging shortens the moves where directions part; give them their length back
    length = np.linalg.norm(move, axis=1, keepdims=True)
    move *= welded_offset[:, None] / np.maximum(length, 1e-9)
    return move[index]


def hang_floor(points, clear, armature):
    """Each vertex's move out (clear) for a hanging garment, raised below the hips to the band
    round the hips' (see HANG_BAND), in its direction from the hips' vertical axis, interpolated
    between HANG_DIRECTIONS. Gives the moves."""
    if HIPS not in armature.data.bones:
        return clear
    head = armature.matrix_world @ armature.data.bones[HIPS].head_local
    away = points[:, :2] - np.array([head.x, head.y])
    turn = (np.arctan2(away[:, 1], away[:, 0]) + np.pi) / (2 * np.pi) * HANG_DIRECTIONS
    band = np.abs(points[:, 2] - head.z) < HANG_BAND
    bins = np.floor(turn).astype(int) % HANG_DIRECTIONS
    level = np.full(HANG_DIRECTIONS, np.nan)
    for direction in range(HANG_DIRECTIONS):
        mine = band & (bins == direction)
        if mine.any():
            level[direction] = np.median(clear[mine])
    if np.isnan(level).all():
        return clear
    # Directions with no band cloth, like a robe's open front, take their neighbors'
    known = np.flatnonzero(~np.isnan(level))
    level = np.interp(np.arange(HANG_DIRECTIONS), known, level[known], period=HANG_DIRECTIONS)
    for _ in range(HANG_ROUNDS):
        level = (2 * level + np.roll(level, 1) + np.roll(level, -1)) / 4
    # Between the directions' middles, linearly
    at = (turn - 0.5) % HANG_DIRECTIONS
    low = np.floor(at).astype(int) % HANG_DIRECTIONS
    share = at - np.floor(at)
    floor = level[low] * (1 - share) + level[(low + 1) % HANG_DIRECTIONS] * share
    below = points[:, 2] < head.z
    return np.where(below, np.maximum(clear, floor), clear)


def import_skinned(path):
    """A garment from a glb with its weights, its shape keys dropped. The file's armature is
    dropped too: it is the same rig, and exporting with the body's keeps the rest pose exact."""
    before = set(bpy.data.objects)
    bpy.ops.import_scene.gltf(filepath=os.path.abspath(path))
    imported = set(bpy.data.objects) - before
    # The biggest mesh: the glTF importer brings a small sphere along to draw bones with
    garment = max((o for o in imported if o.type == "MESH"), key=lambda o: len(o.data.vertices))
    world = garment.matrix_world.copy()
    garment.parent = None
    garment.matrix_world = world
    garment.modifiers.clear()
    for obj in imported - {garment}:
        bpy.data.objects.remove(obj)
    if garment.data.shape_keys:
        garment.shape_key_clear()
    hat.select_only(garment)
    bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)
    return garment


def slot_shares(points, bodies):
    """How much each body slot owns each point: 1 for the slot whose skin is nearest, easing
    smoothly to 0 as a slot's skin lies TAPER further than that, then divided by their sum, so
    the shares add up to 1. Only slots owning some point at least LEAST_SHARE are given."""
    distances = {}
    for obj in bodies:
        if obj.name.startswith(SLOT_PREFIX):
            co, tris = world_vertices(obj)
            distances[obj.name[len(SLOT_PREFIX):]] = np.abs(nearest(points, tree(co, tris))[1])
    nearest_any = np.min(np.stack(list(distances.values())), axis=0)
    eased = {}
    for slot, distance in distances.items():
        x = np.clip(1 - (distance - nearest_any) / TAPER, 0, 1)
        eased[slot] = x * x * (3 - 2 * x)
    # The shares add up to 1 at each point: near the border of two slots, like the waist, each
    # eased to nearly 1, and with every slot bulky both targets moved the cloth there, twice as far
    # as anywhere else, a tire round the waist and the hips
    total = np.maximum(np.sum(np.stack(list(eased.values())), axis=0), 1e-9)
    shares = {}
    for slot, share in eased.items():
        share = share / total
        if share.max() >= LEAST_SHARE:
            shares[slot] = share
    return shares


def slot_frames(bodies):
    """Each body slot's frame for its sides (see sectors.py), from its mannequin mesh."""
    paired = {s: bool(slot.get("mirrorOf")) for s, slot in plan_slots().items()}
    frames = {}
    for obj in bodies:
        if obj.name.startswith(SLOT_PREFIX):
            slot = obj.name[len(SLOT_PREFIX):]
            frames[slot] = sectors.frame(world_vertices(obj)[0], paired.get(slot, False))
    return frames


def vertex_radii(shares, radii):
    """Each vertex's slot radius, its slots' radii weighted by how much each owns it."""
    total = np.zeros(len(next(iter(shares.values()))))
    weight = np.zeros_like(total)
    for slot, share in shares.items():
        if radii.get(slot, 0) > 0:
            total += share * radii[slot]
            weight += share
    fallback = float(np.median([r for r in radii.values() if r > 0]))
    return np.where(weight > 0, total / np.maximum(weight, 1e-9), fallback)


def coverage(garment_points, garment_faces, bodies, slots, radii, bulkiest):
    """Which of some slots the garment covers: those where COVERED_SHARE of the skin has the
    garment straight out from it within OVER_REACH plus bulkiest of the slot's radius."""
    garment = tree(garment_points, garment_faces)
    covered = {}
    for obj in bodies:
        slot = obj.name[len(SLOT_PREFIX):]
        if slot not in slots or radii.get(slot, 0) <= 0:
            continue
        co, _ = world_vertices(obj)
        normals = np.array([obj.matrix_world.to_3x3() @ v.normal for v in obj.data.vertices])
        reach = (OVER_REACH + bulkiest) * radii[slot]
        hits = 0
        for point, normal in zip(co, normals):
            found = garment.ray_cast(Vector(point), Vector(normal).normalized(), reach)
            hits += found[0] is not None
        covered[slot] = round(hits / max(len(co), 1), 3)
    return covered


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    for name in ("--mesh", "--body", "--out", "--preview"):
        parser.add_argument(name, required=True)
    parser.add_argument("--share", type=float, required=True,
                        help="The bulkiest form's share of each slot's radius.")
    parser.add_argument("--radii", required=True,
                        help="Each body slot's radius on this body, in meters, as JSON.")
    parser.add_argument("--slots", required=True,
                        help="Comma-separated slots the garment's layers cover.")
    parser.add_argument("--reach", type=float,
                        help="The most the garment may stand out from the body, as a share of"
                             " each slot's radius, for a layer others go over.")
    parser.add_argument("--gap", type=float, required=True,
                        help="The layer's gap: the least it may stand off the body.")
    parser.add_argument("--hang", action="store_true", help="The garment hangs over both legs "
                        "as one, like a skirt or a robe: measured from the hull around them.")
    args = parser.parse_args(argv)

    bpy.ops.wm.open_mainfile(filepath=os.path.abspath(args.body))
    armature = next(o for o in bpy.data.objects if o.type == "ARMATURE")
    armature.animation_data_clear()
    armature.data.pose_position = "REST"
    bodies = body_meshes()
    garment = import_skinned(args.mesh)

    surface_points, surface_faces = [], []
    start = 0
    for obj in bodies:
        co, tris = world_vertices(obj)
        surface_points.append(co)
        surface_faces.append(tris + start)
        start += len(co)
    surface_points, surface_faces = np.concatenate(surface_points), np.concatenate(surface_faces)
    if args.hang:
        surface_points, surface_faces = hang_surface(surface_points, surface_faces, armature)
    surface = tree(surface_points, surface_faces)

    radii = json.loads(args.radii)
    rest = np.empty(len(garment.data.vertices) * 3)
    garment.data.vertices.foreach_get("co", rest)
    rest = rest.reshape(-1, 3)
    shares = slot_shares(rest, bodies)
    per_vertex = vertex_radii(shares, radii)
    pulled = 0
    if args.reach is not None:
        # A layer others go over stays within its reach, so theirs cover it
        pulled = shape(garment, surface, args.gap, reach=args.reach * per_vertex, rounds=0,
                       armature=armature)
        garment.data.vertices.foreach_get("co", rest.reshape(-1))
    garment.data.calc_loop_triangles()
    faces = np.array([tuple(t.vertices) for t in garment.data.loop_triangles])
    _, before = nearest(rest, surface)

    # The whole move, over every slot at once, only as far as it takes to clear the bulkiest
    # form by the gap: cloth already hanging loose, like a robe's skirt, needs less
    clear = args.share * per_vertex + args.gap - np.maximum(before, 0)
    if args.hang:
        clear = hang_floor(rest, np.maximum(clear, 0), armature)
    points = rest + push_out(rest, faces, surface, np.maximum(clear, 0))
    garment.data.vertices.foreach_set("co", points.astype(np.float32).ravel())
    garment.data.update()
    _, pushed = nearest(points, surface)
    shape(garment, surface, args.gap, rounds=0, armature=armature)
    points = np.empty(len(garment.data.vertices) * 3)
    garment.data.vertices.foreach_get("co", points)
    points = points.reshape(-1, 3)
    _, after = nearest(points, surface)
    move = points - rest
    garment.data.vertices.foreach_set("co", rest.astype(np.float32).ravel())
    garment.data.update()

    # Each slot's side's share of the move, as a shape key
    garment.shape_key_add(name="Basis", from_mix=False)
    frames = slot_frames(bodies)
    targets = 0
    for slot, share in shares.items():
        sides = sectors.weights(rest, frames[slot])
        for i, side in enumerate(sectors.side_names(frames[slot]["paired"])):
            owned = share * sides[:, i]
            if owned.max() < LEAST_SHARE:
                continue
            key = garment.shape_key_add(name=TARGET_PREFIX + sectors.key(slot, side),
                                        from_mix=False)
            key.data.foreach_set("co", (rest + move * owned[:, None]).astype(np.float32).ravel())
            key.value = 0
            targets += 1
    garment.parent = armature
    skin = garment.modifiers.new("Armature", "ARMATURE")
    skin.object = armature
    hat.export(args.out, garment, armature)

    wanted = [s for s in args.slots.split(",") if s]
    owner = np.array(list(shares.keys()))[np.argmax(np.stack(list(shares.values())), axis=0)]
    standoff = {}
    for slot in wanted:
        mine = before[owner == slot]
        if len(mine) >= 10 and radii.get(slot, 0) > 0:
            standoff[slot] = round(max(float(np.percentile(mine, STANDOFF_PERCENTILE)), 0.0)
                                   / radii[slot], 3)
    covered = coverage(rest, faces, bodies, set(wanted), radii, args.share)
    report = {
        "share": args.share,
        "reach": args.reach,
        "pulled_in": pulled,
        "targets": targets,
        # How much of each slot's skin it is over, and which it covers
        "covered": covered,
        "covers": [s for s in wanted if covered.get(s, 0) >= COVERED_SHARE],
        "standoff": standoff,
        # Each slot's share of the garment, as the percentage of vertices it owns most of
        "slots": {slot: round(float((share > 0.5).mean()) * 100, 1)
                  for slot, share in shares.items()},
        "min_gap_before_mm": round(float(before.min()) * 1000, 1),
        "pushed_back_pct": round(float((pushed < args.gap).mean()) * 100, 2),
        "min_gap_mm": round(float(after.min()) * 1000, 1),
        "max_gap_mm": round(float(after.max()) * 1000, 1),
    }
    print("[form_layer]", json.dumps(report))
    os.makedirs(args.preview, exist_ok=True)
    with open(os.path.join(args.preview, "form.json"), "w", encoding="utf-8") as file:
        json.dump(report, file, indent=1)
    # The bulkiest look over every slot at once
    for key in garment.data.shape_keys.key_blocks[1:]:
        key.value = 1
    for k, view in enumerate((0, 180)):
        render(os.path.join(args.preview, "preview_%d.png" % (k + 20)), view, "TEXTURE")


if __name__ == "__main__":
    main()
