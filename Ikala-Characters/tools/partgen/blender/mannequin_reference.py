"""Write the mannequin's slots, their seam rings and their clothing forms to one file, as a
reference for making a body part by hand (a brief's "source", see partgen_lib/fit.py).

A hand-made part is made where it goes on the reference body, so it starts at the seams the fit
welds it to and stays inside the bulkiest clothing form over its clothed slots. Each slot comes as
its own mesh (slot_<slot>), each seam ring the slots touch as a closed loop of edges
(seam_<seam>), and each clothing form over the slots as the slots' skin pushed out from their
bones by the form's share of each slot's radius (form_<form>_<slot>), the way clothing is fitted.

A slot's mesh is its skin alone, so the Body node's distance field is inside and outside where the
skin says: the head's eyeballs and mouth are left out, and a skin with holes past its seams (the
head's eyes and mouth) is filled and rebuilt from voxels (see skin_only).

    blender -b --python mannequin_reference.py -- --body <male.blend> --slots lowerLeg.L,foot.L
        --out <reference.glb> [--forms bulky]
"""

import argparse
import json
import os
import sys

import bmesh
import bpy
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from fit_body import plan_forms, plan_slots, slot_radii  # noqa: E402
from shape_layer import bone_segments, segment_distances  # noqa: E402

MESH_PREFIX = "mannequin_"


# The voxel size, in meters, a slot's skin with holes past its seams is rebuilt at
REMESH_VOXEL = 0.003


def skin_only(obj, seams):
    """Make an object only its skin, as the Body node's distance field needs it: its biggest
    loose piece, without the head's eyeballs and mouth, which sit inside it in open sockets. A
    skin with more holes than seams (the head's eyes and mouth, whose lips curl in through
    themselves) is filled and rebuilt from voxels, one closed surface; either way the field's
    sign over around them was turned over. Gives whether it was rebuilt."""
    bm = bmesh.new()
    bm.from_mesh(obj.data)
    pieces, seen = [], set()
    for start in bm.verts:
        if start in seen:
            continue
        seen.add(start)
        piece, stack = [], [start]
        while stack:
            vertex = stack.pop()
            piece.append(vertex)
            for edge in vertex.link_edges:
                other = edge.other_vert(vertex)
                if other not in seen:
                    seen.add(other)
                    stack.append(other)
        pieces.append(piece)
    biggest = max(pieces, key=len)
    bmesh.ops.delete(bm, geom=[v for piece in pieces if piece is not biggest for v in piece],
                     context="VERTS")
    open_edges = [e for e in bm.edges if e.is_boundary]
    loops = len({frozenset(island) for island in boundary_loops(open_edges)})
    rebuilt = loops > seams
    if rebuilt:
        bmesh.ops.holes_fill(bm, edges=open_edges, sides=0)
    bm.to_mesh(obj.data)
    bm.free()
    obj.data.update()
    if rebuilt:
        remesh = obj.modifiers.new("Remesh", "REMESH")
        remesh.mode = "VOXEL"
        remesh.voxel_size = REMESH_VOXEL
        remesh.adaptivity = 0.0
        bpy.context.view_layer.objects.active = obj
        bpy.ops.object.modifier_apply(modifier=remesh.name)
    return rebuilt


def boundary_loops(edges):
    """The open edges grouped by the loops they join into, as sets of vertices."""
    left, loops = set(edges), []
    while left:
        loop, stack = set(), [left.pop()]
        while stack:
            edge = stack.pop()
            loop.update(edge.verts)
            for vertex in edge.verts:
                for other in vertex.link_edges:
                    if other in left:
                        left.discard(other)
                        stack.append(other)
        loops.append(loop)
    return loops


def mesh_object(name, points, edges=(), faces=()):
    """A new mesh object from points, edges and faces, linked into the scene."""
    data = bpy.data.meshes.new(name)
    data.from_pydata([tuple(p) for p in points], list(edges), list(faces))
    data.update()
    obj = bpy.data.objects.new(name, data)
    bpy.context.scene.collection.objects.link(obj)
    return obj


def pushed_out(obj, bones, segments, distance):
    """A copy of a slot's skin with each vertex pushed away from the nearest of its bones by a
    distance."""
    world = np.array(obj.matrix_world)
    points = np.array([v.co[:] for v in obj.data.vertices]) @ world[:3, :3].T + world[:3, 3]
    nearest = np.full(len(points), np.inf)
    away = np.zeros_like(points)
    for bone in bones:
        head, tail = segments[bone]
        along = tail - head
        share = np.clip((points - head) @ along / max(along @ along, 1e-12), 0, 1)
        foot = head + np.outer(share, along)
        gap = segment_distances(points, head, tail)
        closer = gap < nearest
        nearest[closer] = gap[closer]
        away[closer] = points[closer] - foot[closer]
    length = np.linalg.norm(away, axis=1, keepdims=True)
    return points + away / np.maximum(length, 1e-9) * distance


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--body", required=True)
    parser.add_argument("--slots", required=True, help="Comma-separated slots to write.")
    parser.add_argument("--out", required=True)
    parser.add_argument("--forms", default="bulky",
                        help="Comma-separated clothing forms to write; by default the bulkiest, "
                             "the most a part on a clothed slot may stand out.")
    args = parser.parse_args(argv)
    names = [s for s in args.slots.split(",") if s]

    bpy.ops.wm.open_mainfile(filepath=os.path.abspath(args.body))
    for armature in bpy.data.armatures:
        armature.pose_position = "REST"
    armature = next(o for o in bpy.data.objects if o.type == "ARMATURE")
    segments = bone_segments(armature)
    variant = os.path.splitext(os.path.basename(args.body))[0]
    with open(os.path.join(os.path.dirname(os.path.abspath(args.body)), variant + "_seams.json"),
              encoding="utf-8") as file:
        seams = json.load(file)["seams"]
    slots = plan_slots()
    radii = slot_radii(variant)
    shares = dict(plan_forms())
    unknown = [n for n in names if n not in slots] + [
        f for f in args.forms.split(",") if f and f not in shares]
    if unknown:
        raise SystemExit("Unknown slots or forms: " + ", ".join(unknown))

    made = []
    for name in names:
        source = bpy.data.objects.get(MESH_PREFIX + name)
        if source is None:
            raise SystemExit("The mannequin has no mesh for " + name)
        slot = source.copy()
        slot.data = source.data.copy()
        slot.name = "slot_" + name
        slot.parent = None
        slot.modifiers.clear()
        bpy.context.scene.collection.objects.link(slot)
        skin_only(slot, len(slots[name].get("seams", [])))
        made.append(slot)
        faces = [list(p.vertices) for p in source.data.polygons]
        bones = [b for b in slots[name]["bones"] if b in segments]
        for form in (f for f in args.forms.split(",") if f):
            distance = shares[form] * radii[name]
            if slots[name].get("clothed") and distance > 0 and bones:
                made.append(mesh_object("form_%s_%s" % (form, name),
                                        pushed_out(source, bones, segments, distance),
                                        faces=faces))
        for seam in slots[name].get("seams", []):
            ring = seams.get(seam)
            if ring and not any(o.name == "seam_" + seam for o in made):
                made.append(mesh_object("seam_" + seam, ring,
                                        edges=[(i, (i + 1) % len(ring))
                                               for i in range(len(ring))]))
    bpy.ops.object.select_all(action="DESELECT")
    for obj in made:
        obj.select_set(True)
    # Seam rings are edges with no faces, which the exporter leaves out unless told
    bpy.ops.export_scene.gltf(filepath=os.path.abspath(args.out), export_format="GLB",
                              use_selection=True, use_mesh_edges=True)
    print("[mannequin_reference]", json.dumps({"objects": [o.name for o in made]}))


if __name__ == "__main__":
    main()
