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

Writes {"standoff": {slot: share}, "standoffSides": {slot: {side: share}}}.
"""

import argparse
import json
import os
import sys

import bpy
import numpy as np
from mathutils.bvhtree import BVHTree

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import sectors  # noqa: E402
from fit_body import plan_slots, slot_radii  # noqa: E402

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


def import_meshes(path):
    """Import a glb, giving its new mesh objects, caps left out, and the small sphere the glTF
    importer brings along to draw bones with."""
    before = set(bpy.data.objects)
    bpy.ops.import_scene.gltf(filepath=path)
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
    mannequin = import_meshes(args.mannequin)
    slots = [s for s in args.slots.split(",") if s]
    near = neighbors(slots)
    trees, frames = slot_trees(mannequin, slots + near)
    whole, sides = standoffs(import_meshes(args.part), trees, frames, slot_radii(args.variant),
                             set(near))
    measured = {"standoff": whole, "standoffSides": sides}
    print("[measure_standoff]", json.dumps(measured))
    with open(args.out, "w", encoding="utf-8") as file:
        json.dump(measured, file)


if __name__ == "__main__":
    main()
