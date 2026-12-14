"""Make the digitigrade leg's source mesh: the dog hind-leg stand-in (blender/stand_ins.py's
dog_leg) with a material for each part of it, written where the hand_1 brief reads it.

The leg runs back from the knee to a heel raised high behind, then forward and down to a paw
standing on four clawed toes. Its fur, paw pad and claws are separate materials, so each becomes
a tint group when it is baked (see partgen_lib/fit.py's hand-made parts).

    blender -b <male.blend> --python dog_leg.py -- --out digitigrade_leg.glb
"""

import argparse
import os
import sys

import bmesh
import bpy
from mathutils import Vector

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "blender"))
import stand_ins  # noqa: E402

# Each material's color, linear, and roughness
MATERIALS = {"fur": ((0.30, 0.29, 0.27), 0.9), "pad": ((0.06, 0.05, 0.05), 0.7),
             "claw": ((0.015, 0.014, 0.013), 0.35)}


def material(name):
    color, roughness = MATERIALS[name]
    made = bpy.data.materials.new(name)
    made.use_nodes = True
    bsdf = made.node_tree.nodes["Principled BSDF"]
    bsdf.inputs["Base Color"].default_value = (*color, 1.0)
    bsdf.inputs["Roughness"].default_value = roughness
    return made


def face_out(mesh):
    """Turn each piece of the mesh (the leg's tube, the paw, each toe) to face out: the tubes are
    built facing either way, and the bake takes a face's normal as the way out. A piece facing
    in encloses a negative volume about its own middle; the open ends of a toe barely count."""
    mesh.faces.ensure_lookup_table()
    seen = set()
    for start in mesh.faces:
        if start.index in seen:
            continue
        piece, todo = [], [start]
        seen.add(start.index)
        while todo:
            face = todo.pop()
            piece.append(face)
            for edge in face.edges:
                for other in edge.link_faces:
                    if other.index not in seen:
                        seen.add(other.index)
                        todo.append(other)
        middle = sum((f.calc_center_median() for f in piece), Vector()) / len(piece)
        volume = 0.0
        for face in piece:
            corners = [v.co - middle for v in face.verts]
            for k in range(1, len(corners) - 1):
                volume += corners[0].dot(corners[k].cross(corners[k + 1]))
        if volume < 0:
            bmesh.ops.reverse_faces(mesh, faces=piece)


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--out", required=True)
    args = parser.parse_args(argv)
    for armature in bpy.data.armatures:
        armature.pose_position = "REST"
    armature = next(o for o in bpy.data.objects if o.type == "ARMATURE")
    mesh, _ = stand_ins.dog_leg(armature, sharp=False)
    face_out(mesh)
    # The paw's middle and the toes' roots, as dog_leg places them
    world = armature.matrix_world
    ankle = world @ armature.data.bones["shin.L"].tail_local
    forward = Vector((0, -1, 0))
    paw = Vector((ankle.x, ankle.y, stand_ins.DOG_PAW_HEIGHT)) + forward * stand_ins.DOG_PAW_AHEAD
    size = Vector(stand_ins.DOG_PAW_SIZE)
    toe_reach = size.y * 0.7 + stand_ins.DOG_TOE
    for face in mesh.faces:
        middle = face.calc_center_median()
        off = middle - paw
        inside_pad = ((off.x / size.x) ** 2 + (off.y / size.y) ** 2 + (off.z / size.z) ** 2
                      <= 1.05)
        ahead = Vector((off.x, off.y, 0)).length
        if ahead > toe_reach * 0.97 and middle.z < stand_ins.DOG_TOE_ROOT * 1.5:
            face.material_index = 2
        elif inside_pad and middle.z < stand_ins.DOG_PAW_HEIGHT:
            face.material_index = 1
        else:
            face.material_index = 0
    data = bpy.data.meshes.new("digitigrade_leg")
    mesh.to_mesh(data)
    mesh.free()
    for name in ("fur", "pad", "claw"):
        data.materials.append(material(name))
    data.polygons.foreach_set("use_smooth", [True] * len(data.polygons))
    obj = bpy.data.objects.new("digitigrade_leg", data)
    bpy.context.scene.collection.objects.link(obj)
    bpy.ops.object.select_all(action="DESELECT")
    obj.select_set(True)
    bpy.ops.export_scene.gltf(filepath=os.path.abspath(args.out), export_format="GLB",
                              use_selection=True)
    print("[dog_leg]", len(data.polygons), "faces",
          [sum(1 for p in data.polygons if p.material_index == k) for k in range(3)])


if __name__ == "__main__":
    main()
