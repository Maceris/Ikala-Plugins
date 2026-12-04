"""Check fitted part meshes, as partgen does before a fit's files go into the content folder:
folded faces, non-manifold edges, overlapping UVs and texel density, per mesh.

    blender -b --python check_part.py -- --out <checks.json> <part.glb> [<part.glb> ...]

writes checks.json: for each glb, for each of its textured meshes but a body part's caps, "faces", "folded_pct" (the share of faces
lying folded back onto a neighbor, see FOLD_DOT), "non_manifold_edges" (edges with more than two
faces), "uv_overlap_pct" (the share of the UV islands' area covered more than once, see
UV_GRID) and "texels_per_meter" (the base color texture's density over the mesh's surface).
"""
import argparse
import json
import os
import sys

import bmesh
import bpy
import numpy as np

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "blender"))
from add_caps import CAP_INFIX  # noqa: E402

# Two faces sharing an edge whose normals' dot product is below this lie folded back onto each
# other, within about 30 degrees of flat against each other
FOLD_DOT = -0.85
# UV overlap is counted on a grid this many cells a side, a cell at a time by its middle, so
# triangles that only share an edge don't count as overlapping
UV_GRID = 512


def meshes():
    """The part's own meshes: textured ones, leaving out a body part's caps, which share a few
    texels of UV space on purpose, and shapes the rig shows its bones with."""
    return [o for o in bpy.data.objects if o.type == "MESH" and CAP_INFIX not in o.name
            and texture_size(o) is not None]


def folded_share(mesh):
    """The share of faces lying folded back onto a neighbor (see FOLD_DOT)."""
    folded = set()
    for edge in mesh.edges:
        faces = edge.link_faces
        if len(faces) == 2 and faces[0].normal.dot(faces[1].normal) < FOLD_DOT:
            folded.add(faces[0].index)
            folded.add(faces[1].index)
    return len(folded) / max(len(mesh.faces), 1)


def uv_triangles(mesh):
    layer = mesh.loops.layers.uv.active
    if layer is None:
        return np.zeros((0, 3, 2))
    return np.array([[loop[layer].uv[:] for loop in face.loops] for face in mesh.faces
                     if len(face.loops) == 3])


def uv_overlap_share(triangles):
    """The share of covered UV grid cells covered by more than one triangle."""
    count = np.zeros((UV_GRID, UV_GRID), dtype=np.int32)
    for corners in triangles * UV_GRID:
        lo = np.clip(np.floor(corners.min(0)).astype(int), 0, UV_GRID - 1)
        hi = np.clip(np.ceil(corners.max(0)).astype(int), 0, UV_GRID - 1)
        xs, ys = np.meshgrid(np.arange(lo[0], hi[0] + 1) + 0.5, np.arange(lo[1], hi[1] + 1) + 0.5)
        a, b, c = corners
        d = (b[1] - c[1]) * (a[0] - c[0]) + (c[0] - b[0]) * (a[1] - c[1])
        if abs(d) < 1e-12:
            continue
        w0 = ((b[1] - c[1]) * (xs - c[0]) + (c[0] - b[0]) * (ys - c[1])) / d
        w1 = ((c[1] - a[1]) * (xs - c[0]) + (a[0] - c[0]) * (ys - c[1])) / d
        inside = (w0 >= 0) & (w1 >= 0) & (1 - w0 - w1 >= 0)
        count[ys[inside].astype(int), xs[inside].astype(int)] += 1
    covered = (count > 0).sum()
    return float((count > 1).sum() / covered) if covered else 0.0


def texture_size(obj):
    """The base color texture's size, or None."""
    for slot in obj.material_slots:
        tree = slot.material.node_tree if slot.material and slot.material.node_tree else None
        bsdf = tree and next((n for n in tree.nodes if n.type == "BSDF_PRINCIPLED"), None)
        color = bsdf.inputs["Base Color"] if bsdf is not None else None
        if color is not None and color.links:
            image = getattr(color.links[0].from_node, "image", None)
            if image is not None:
                return image.size[0]
    return None


def check(obj):
    mesh = bmesh.new()
    mesh.from_mesh(obj.data)
    mesh.transform(obj.matrix_world)
    bmesh.ops.triangulate(mesh, faces=mesh.faces[:])
    mesh.normal_update()
    triangles = uv_triangles(mesh)
    area = sum(f.calc_area() for f in mesh.faces)
    flat = float(0.5 * np.abs((triangles[:, 1, 0] - triangles[:, 0, 0])
                              * (triangles[:, 2, 1] - triangles[:, 0, 1])
                              - (triangles[:, 1, 1] - triangles[:, 0, 1])
                              * (triangles[:, 2, 0] - triangles[:, 0, 0])).sum()) \
        if len(triangles) else 0.0
    size = texture_size(obj)
    report = {
        "faces": len(mesh.faces),
        "folded_pct": round(folded_share(mesh) * 100, 2),
        "non_manifold_edges": sum(1 for e in mesh.edges if len(e.link_faces) > 2),
        "uv_overlap_pct": round(uv_overlap_share(triangles) * 100, 2),
        "texels_per_meter": round(size * np.sqrt(flat / area)) if size and area > 0 else None,
    }
    mesh.free()
    return report


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", required=True)
    parser.add_argument("glbs", nargs="+")
    args = parser.parse_args(argv)
    reports = {}
    for path in args.glbs:
        bpy.ops.wm.read_factory_settings(use_empty=True)
        bpy.ops.import_scene.gltf(filepath=os.path.abspath(path))
        reports[path] = {o.name: check(o) for o in meshes()}
        print("[check]", os.path.basename(path), json.dumps(reports[path]))
    with open(args.out, "w", encoding="utf-8") as file:
        json.dump(reports, file, indent=1)


if __name__ == "__main__":
    main()
