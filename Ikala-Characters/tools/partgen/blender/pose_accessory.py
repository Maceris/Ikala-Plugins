"""Check how fitted accessories and armor hold up when the body moves: each is put on the
mannequin's rig and the rig posed as weight_layer's test poses do, and in each pose how much of it
ends up inside the body is measured, past INSIDE_DEPTH (a pauldron in the neck with the arms up, a
hip pouch in the thigh when seated).

    blender -b --python pose_accessory.py -- --body <male.blend> --out <poses.json>
        [--renders <folder>] <part.glb> ...

writes, by part file, by pose, inside_pct: the share of the part's vertices that far inside, and
deepest_mm. With --renders, a picture of each part in each pose, <part>_<n>.png.
"""

import argparse
import json
import os
import sys

import bpy
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from bodies import body_meshes, merged, nearest, tree, world_vertices  # noqa: E402
from fit_layer import render  # noqa: E402
from weight_layer import POSES, pose  # noqa: E402

# How far inside the body a vertex must be to count, in meters: less is a part resting on the
# skin, which the fits leave a few millimeters off it
INSIDE_DEPTH = 0.005
PART_COLOR = (0.8, 0.5, 0.2, 1.0)
BODY_COLOR = (0.6, 0.6, 0.6, 1.0)


def put_on(path, armature):
    """Import a part's glb and move its skinned meshes onto the mannequin's armature, the part's
    own armature (the same rig) and anything not skinned dropped. A rigid part is weighted to its
    socket's bone, which isn't a deform bone (the runtime moves rigid parts with it directly), so
    the bones it is weighted to are made deform bones. Gives the meshes."""
    before = set(bpy.data.objects)
    bpy.ops.import_scene.gltf(filepath=os.path.abspath(path))
    added = [o for o in bpy.data.objects if o not in before]
    meshes = [o for o in added if o.type == "MESH"
              and any(m.type == "ARMATURE" for m in o.modifiers)]
    for obj in meshes:
        for group in obj.vertex_groups:
            if group.name in armature.data.bones:
                armature.data.bones[group.name].use_deform = True
        world = obj.matrix_world.copy()
        obj.parent = armature
        obj.matrix_parent_inverse = armature.matrix_world.inverted()
        obj.matrix_world = world
        for modifier in obj.modifiers:
            if modifier.type == "ARMATURE":
                modifier.object = armature
    for obj in added:
        if obj not in meshes:
            bpy.data.objects.remove(obj)
    return meshes


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--body", required=True)
    parser.add_argument("--out", required=True)
    parser.add_argument("--renders")
    parser.add_argument("parts", nargs="+")
    args = parser.parse_args(argv)

    bpy.ops.wm.open_mainfile(filepath=os.path.abspath(args.body))
    armature = next(o for o in bpy.data.objects if o.type == "ARMATURE")
    armature.data.pose_position = "POSE"
    # The saved clips play through animation tracks, which would override the test poses
    armature.animation_data_clear()
    pose(armature, {})
    bodies = body_meshes()
    skin = bpy.data.materials.new("body")
    skin.diffuse_color = BODY_COLOR
    for obj in bodies:
        obj.data.materials.clear()
        obj.data.materials.append(skin)
    flat = bpy.data.materials.new("part")
    flat.diffuse_color = PART_COLOR

    report = {}
    for path in args.parts:
        meshes = put_on(path, armature)
        for obj in meshes:
            obj.data.materials.clear()
            obj.data.materials.append(flat)
        poses = {}
        for k, (name, turns) in enumerate([("rest", {})] + POSES):
            pose(armature, turns)
            surface = tree(*merged(bodies))
            points = np.concatenate([world_vertices(o)[0] for o in meshes])
            _, signed = nearest(points, surface)
            poses[name] = {
                "inside_pct": round(float((signed < -INSIDE_DEPTH).mean()) * 100, 2),
                "deepest_mm": round(float(max(0.0, -signed.min())) * 1000, 1),
            }
            if args.renders:
                os.makedirs(args.renders, exist_ok=True)
                stem = os.path.splitext(os.path.basename(path))[0]
                render(os.path.join(args.renders, "%s_%d.png" % (stem, k)), 30, "MATERIAL")
        pose(armature, {})
        for obj in meshes:
            bpy.data.objects.remove(obj)
        report[path] = poses
        print("[pose_accessory]", os.path.basename(path), json.dumps(poses))
    with open(args.out, "w", encoding="utf-8") as file:
        json.dump(report, file, indent=1)


if __name__ == "__main__":
    main()
