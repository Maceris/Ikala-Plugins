"""Measure how far a body part stands out from the mannequin over each slot it fills.

Run by partgen.py in Blender:
    blender -b --factory-startup --python measure_standoff.py -- \
        --part <part.glb> --mannequin <male.glb> --slots lowerArm.L,hand.L --out <standoff.json>

Each of the part's vertices counts for the slot whose mannequin mesh is nearest it, and how far it
stands out is its signed distance from that mesh (inside is below 0). Every slot's mesh counts in
finding the nearest, and vertices nearest a slot the part doesn't fill are left out: a leg's top
reaching past the hip seam lies over the pelvis, and measured from the thigh's mesh, whose edge
is the nearest of it, it seemed to stand far out on the leg's inner side.

A part may also overhang a neighboring slot, one sharing a seam with a slot it fills, like an
arm's shoulder plate over the torso: those vertices give the neighbor's standoff and sides the same
way, so clothing over the neighbor is pushed out for it. A neighbor is only given if NEAR_LEAST of
its vertices stand out past NEAR_SHARE of its radius, and its sides with fewer than SIDE_LEAST
vertices are 0, not the whole: the overhang is on one side. A slot's standoff is the
STANDOFF_SHARE percentile of its vertices', as a share of the slot's radius on the mannequin, at
least 0: clothing over the part is pushed out by it.

Each of the slot's four sides (see sectors.py) gets its own standoff the same way, from the
vertices lying most toward it, so a lump on one side of a limb pushes clothing out on that side
only. A side with fewer than SIDE_LEAST vertices takes the slot's whole standoff.

Each of the body plan's sockets that rests on a slot the part fills, like head_top on the head,
gets how accessories on it move and grow to rest on the part rather than the mannequin: "out", how
much further the part's surface lies than the mannequin's along the socket's resting direction, the
furthest of rays round the socket's line out to REST_SPREAD of the slot's radius (a hat rests on the
crown's highest point), as a share of the slot's radius; and for a socket whose rest "grows" along
some of the character's axes, "scale", how much wider the part is than the mannequin along each of
them, as rays across from the socket's line at REST_BAND of the way from the slot's middle to the
socket find them (the further of each axis's two ways; 1 along the others). A wolf's head, wider
and higher at the crown than the mannequin's, raises and widens a hat on it; its snout, below that,
doesn't. Horns, on the head bone inside the head, would widen by the snout, so their rest grows
along no axis.

Writes {"standoff": {slot: share}, "standoffSides": {slot: {side: share}},
"rests": {socket: {"out": share, "scale": [x, y, z]}}}, any scale in the character's space (x
across, y up, z forward).
"""

import argparse
import json
import os
import sys

import bpy
import numpy as np
from mathutils import Vector
from mathutils.bvhtree import BVHTree

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import sectors  # noqa: E402
from fit_body import plan_slots, read_plan, slot_radii  # noqa: E402

# The share of a slot's vertices its standoff covers: nearly all, so the part's lumps don't poke
# through the clothing pushed out by it. Parts over clothed slots are reined in to the bulkiest form
# first, so a lump can't make a sleeve bigger than that
STANDOFF_SHARE = 0.99
# The fewest vertices a side of a slot needs for a standoff of its own
SIDE_LEAST = 20
# The fewest vertices over a neighboring slot, and how far past it they must stand as a share of
# its radius, for the part to give that slot a standoff
NEAR_LEAST = 20
NEAR_SHARE = 0.02
# How far round a socket's line, as a share of its slot's radius, rays look for the part's furthest
# surface along the socket's resting direction, and how many rays there are across each way
REST_SPREAD = 0.3
REST_RAYS = 5
# Where a part's width under a socket is measured: this share of the way from its slot's middle to
# the socket, along the resting direction; and how far up and down from there, as a share of the
# slot's radius, the rays whose middle value counts go
REST_BAND = 0.5
REST_BAND_SPREAD = 0.1
# The least and most an accessory grows across to rest on a part
REST_SCALE = (0.5, 3.0)
# Directions at least this near square to the resting direction are across it
ACROSS = 0.5


def neighbors(slots):
    """The plan's slots sharing a seam with some slots but not among them."""
    plan = plan_slots()
    seams = {seam for slot in slots for seam in plan.get(slot, {}).get("seams", [])}
    return [s for s, slot in plan.items()
            if s not in slots and seams & set(slot.get("seams", []))]


def slot_trees(mannequin, slots):
    """The mannequin's mesh for each of the plan's slots it has, as BVH trees in world space,
    and each of some slots' frames for their sides (see sectors.py)."""
    trees = {}
    frames = {}
    paired = {s: bool(slot.get("mirrorOf")) for s, slot in plan_slots().items()}
    for slot in paired:
        obj = next((o for o in mannequin if o.name == "mannequin_" + slot), None)
        if obj is None:
            if slot in slots:
                raise SystemExit("The mannequin has no mesh for the slot " + slot)
            continue
        world = obj.matrix_world
        points = [world @ v.co for v in obj.data.vertices]
        trees[slot] = BVHTree.FromPolygons(points, [list(p.vertices) for p in obj.data.polygons])
        if slot in slots:
            frames[slot] = sectors.frame(np.array([tuple(p) for p in points]), paired[slot])
    return trees, frames


def share(values, radius):
    """The standoff of some vertices' signed distances, as a share of a slot's radius."""
    return round(max(float(np.percentile(values, STANDOFF_SHARE * 100)), 0.0) / radius, 3)


def standoffs(part_meshes, trees, frames, radii, near=()):
    """Each slot's standoff as a share of its radius, for the slots with frames some of the
    part's vertices are nearest, and each of those slots' sides' standoffs. Slots in near are
    neighbors the part overhangs, given only if it stands out past them."""
    found = {slot: ([], []) for slot in frames}
    for obj in part_meshes:
        world = obj.matrix_world
        for vertex in obj.data.vertices:
            point = world @ vertex.co
            best = None
            for slot, tree in trees.items():
                location, normal, _, distance = tree.find_nearest(point)
                if location is not None and (best is None or distance < best[0]):
                    sign = 1.0 if (point - location).dot(normal) >= 0 else -1.0
                    best = (distance, slot, sign * distance)
            if best is not None and best[1] in found:
                found[best[1]][0].append(best[2])
                found[best[1]][1].append(tuple(point))
    whole = {}
    sides = {}
    for slot, (values, points) in found.items():
        if not values or radii.get(slot, 0) <= 0:
            continue
        values = np.array(values)
        overhang = slot in near
        if overhang and (len(values) < NEAR_LEAST
                         or share(values, radii[slot]) < NEAR_SHARE):
            continue
        whole[slot] = share(values, radii[slot])
        names = sectors.side_names(frames[slot]["paired"])
        nearest = sectors.nearest_side(np.array(points), frames[slot])
        few = 0.0 if overhang else whole[slot]
        sides[slot] = {name: (share(values[nearest == i], radii[slot])
                              if (nearest == i).sum() >= SIDE_LEAST else few)
                       for i, name in enumerate(names)}
    return whole, sides


def to_blender(v):
    """A direction in the character's space (x across, y up, z forward) in Blender's."""
    return Vector((v[0], -v[2], v[1]))


def one_tree(meshes):
    """Some meshes as one BVH tree in world space."""
    points = []
    faces = []
    for obj in meshes:
        world = obj.matrix_world
        base = len(points)
        points.extend(world @ v.co for v in obj.data.vertices)
        faces.extend([base + i for i in p.vertices] for p in obj.data.polygons)
    return BVHTree.FromPolygons(points, faces)


def first_hit(tree, start, direction, reach):
    """Where a ray from reach back along direction from start first meets a tree, or None."""
    return tree.ray_cast(start - direction * reach, direction, 2 * reach)[0]


# The character's axes by name, in its space
AXES = {"x": (1, 0, 0), "y": (0, 1, 0), "z": (0, 0, 1)}


def socket_rest(part_tree, slot_tree, socket, out, middle, radius, grows):
    """How an accessory on a socket moves and grows to rest on the part (see the docstring)."""
    reach = 10 * radius
    square = out.orthogonal().normalized()
    other = out.cross(square)
    steps = np.linspace(-REST_SPREAD, REST_SPREAD, REST_RAYS) * radius

    def furthest(tree):
        found = [first_hit(tree, socket + square * a + other * b, -out, reach)
                 for a in steps for b in steps]
        found = [p.dot(out) for p in found if p is not None]
        return max(found) if found else None

    part_top = furthest(part_tree)
    body_top = furthest(slot_tree)
    moved = 0.0 if part_top is None or body_top is None else (part_top - body_top) / radius
    band = socket - out * ((1 - REST_BAND) * (socket - middle).dot(out))
    heights = np.linspace(-REST_BAND_SPREAD, REST_BAND_SPREAD, 5) * radius
    if not grows:
        return {"out": round(moved, 3)}
    scale = [1.0, 1.0, 1.0]
    for name in grows:
        index = "xyz".index(name)
        axis = to_blender(AXES[name])
        if abs(axis.dot(out)) >= ACROSS:
            continue
        ratios = []
        for way in (axis, -axis):
            reached = []
            for tree in (part_tree, slot_tree):
                found = [first_hit(tree, band + out * h, -way, reach) for h in heights]
                found = sorted((p - band).dot(way) for p in found
                               if p is not None)
                reached.append(found[len(found) // 2] if found else None)
            if reached[0] is not None and reached[1] is not None and reached[1] > 1e-4:
                ratios.append(reached[0] / reached[1])
        if ratios:
            scale[index] = round(min(max(max(ratios), REST_SCALE[0]), REST_SCALE[1]), 3)
    return {"out": round(moved, 3), "scale": scale}


def rests(part_meshes, mannequin_objects, slots, radii):
    """Each of the plan's sockets resting on one of some slots, with how accessories on it rest on
    the part (see socket_rest)."""
    armature = next((o for o in mannequin_objects if o.type == "ARMATURE"), None)
    if armature is None:
        raise SystemExit("The mannequin has no armature to find its sockets on")
    part_tree = one_tree(part_meshes)
    found = {}
    for socket in read_plan().get("sockets", []):
        rest = socket.get("rests")
        if not rest or rest["slot"] not in slots or socket["bone"] not in armature.data.bones:
            continue
        slot = next(o for o in mannequin_objects if o.name == "mannequin_" + rest["slot"])
        world = slot.matrix_world
        points = [world @ v.co for v in slot.data.vertices]
        slot_tree = BVHTree.FromPolygons(points, [list(p.vertices) for p in slot.data.polygons])
        middle = sum(points, Vector()) / len(points)
        bone = armature.data.bones[socket["bone"]]
        found[socket["id"]] = socket_rest(part_tree, slot_tree,
                                          armature.matrix_world @ bone.head_local,
                                          to_blender(rest["out"]).normalized(), middle,
                                          radii[rest["slot"]], rest.get("grows", []))
    return found


def import_meshes(path, objects=None):
    """Import a glb, giving its new mesh objects, caps left out, and the small sphere the glTF
    importer brings along to draw bones with."""
    before = set(bpy.data.objects)
    bpy.ops.import_scene.gltf(filepath=path)
    if objects is not None:
        objects.extend(o for o in bpy.data.objects if o not in before)
    return [o for o in bpy.data.objects
            if o not in before and o.type == "MESH" and "_cap_" not in o.name
            and not o.name.startswith("Icosphere")]


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--part", required=True, help="The body part's glb.")
    parser.add_argument("--mannequin", required=True, help="The mannequin's glb it was fitted on.")
    parser.add_argument("--slots", required=True, help="Comma-separated slots the part fills.")
    parser.add_argument("--variant", default="male",
                        help="The body variant the mannequin is, whose slot radii count.")
    parser.add_argument("--out", required=True, help="Where to write the standoffs, as JSON.")
    args = parser.parse_args(argv)
    bpy.ops.wm.read_factory_settings(use_empty=True)
    mannequin_objects = []
    mannequin = import_meshes(args.mannequin, mannequin_objects)
    slots = [s for s in args.slots.split(",") if s]
    near = neighbors(slots)
    trees, frames = slot_trees(mannequin, slots + near)
    part = import_meshes(args.part)
    radii = slot_radii(args.variant)
    whole, sides = standoffs(part, trees, frames, radii, set(near))
    measured = {"standoff": whole, "standoffSides": sides,
                "rests": rests(part, mannequin_objects, slots, radii)}
    print("[measure_standoff]", json.dumps(measured))
    with open(args.out, "w", encoding="utf-8") as file:
        json.dump(measured, file)


if __name__ == "__main__":
    main()
