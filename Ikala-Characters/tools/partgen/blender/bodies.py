"""Reading the mannequins in Blender for fitting clothing: their bodies at rest as triangles in
world space, and how far points are from them. Blender space: Z up, the body facing -Y, meters.
"""

import json
import os
import sys

import bpy
import numpy as np
from mathutils import Vector
from mathutils.bvhtree import BVHTree

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "blender"))
from add_caps import CAP_INFIX  # noqa: E402
from blend import vertices  # noqa: E402


def body_meshes():
    """The mannequin's skin: its meshes but the eyes and the caps closing its slots' seams
    (see tools/blender/add_caps.py), which lie inside the body, across a shoulder or the waist:
    fitting clothing to those pushed it about at every seam and tore holes along them."""
    return [o for o in bpy.data.objects if is_skin(o)]


def is_skin(obj):
    """Whether an object is a mesh of the mannequin's skin (see body_meshes)."""
    return (obj.type == "MESH" and "eye" not in obj.name.lower()
            and CAP_INFIX not in obj.name)


def world_vertices(obj):
    """An object's evaluated vertices in world space, and its triangles."""
    depsgraph = bpy.context.evaluated_depsgraph_get()
    evaluated = obj.evaluated_get(depsgraph)
    mesh = evaluated.to_mesh()
    mesh.calc_loop_triangles()
    co = np.empty(len(mesh.vertices) * 3)
    mesh.vertices.foreach_get("co", co)
    co = co.reshape(-1, 3)
    m = np.array(obj.matrix_world)
    co = co @ m[:3, :3].T + m[:3, 3]
    tris = np.empty(len(mesh.loop_triangles) * 3, dtype=np.int64)
    mesh.loop_triangles.foreach_get("vertices", tris)
    evaluated.to_mesh_clear()
    return co, tris.reshape(-1, 3)


def merged(objects):
    """Vertices and triangles of several objects together, in world space."""
    points, faces, offset = [], [], 0
    for obj in objects:
        co, tris = world_vertices(obj)
        points.append(co)
        faces.append(tris + offset)
        offset += len(co)
    return np.concatenate(points), np.concatenate(faces)


def load_body(path, slots=(), stand_in=None):
    """A mannequin's skin at rest, from its .blend file, and the part of it in some slots, with
    some of its slots swapped for a stand-in if one is named (see stand_ins.py).

    The files are saved with a clip playing; clothing is fitted to the rest A pose."""
    bpy.ops.wm.open_mainfile(filepath=os.path.abspath(path))
    for armature in bpy.data.armatures:
        armature.pose_position = "REST"
    if stand_in:
        import stand_ins
        stand_ins.build(stand_in)
    bodies = body_meshes()
    chosen = [o for o in bodies if any(s.lower() in o.name.lower() for s in slots)]
    return merged(bodies), (merged(chosen) if chosen else None)


def read_seams(body):
    """The rings of points where a mannequin's slots meet, by seam, from the file beside its
    .blend."""
    with open(os.path.splitext(os.path.abspath(body))[0] + "_seams.json",
              encoding="utf-8") as file:
        return json.load(file)["seams"]


# Vertices of a surface's meshes nearer than this are one when telling inside from outside (see
# Surface), in meters: the mannequin's slots are separate meshes meeting at their seams
WELD = 1e-5
# A nearest point within this share of a triangle's corner or edge, in barycentric terms, is on
# that corner or edge (see Surface)
ON_EDGE = 1e-4


class Surface:
    """A surface as a BVH tree (its methods pass through) that also tells inside from outside.

    The nearest face's normal gets it wrong where the nearest point is on an edge or a corner,
    which is most points off a convex bend: past a corner, some face there faces away from points
    just outside it, and the tests said those were inside. The angle-weighted pseudonormal of the
    corner, or the edge's two faces' normals together (Baerentzen and Aanaes 2005), gets it right
    for a closed surface. The meshes are welded by position for it (see WELD), so the slots'
    seams are edges between two faces like any other; the caps closing the slots aren't needed,
    and are left out as they lie inside the body, where they would be nearest to points just
    outside a seam."""

    def __init__(self, points, faces):
        points = np.asarray(points, dtype=float).reshape(-1, 3)
        faces = np.asarray(faces, dtype=np.int64).reshape(-1, 3)
        self.tree = BVHTree.FromPolygons([tuple(p) for p in points], [tuple(f) for f in faces])
        self.points, self.faces = points, faces
        _, welded = np.unique(np.round(points / WELD).astype(np.int64), axis=0,
                              return_inverse=True)
        self.welded = welded.ravel()
        a, b, c = (points[faces[:, k]] for k in range(3))
        cross = np.cross(b - a, c - a)
        self.face_normals = cross / np.maximum(np.linalg.norm(cross, axis=1, keepdims=True),
                                               1e-20)
        self.corner_normals = np.zeros((int(self.welded.max(initial=-1)) + 1, 3))
        for k in range(3):
            u = points[faces[:, (k + 1) % 3]] - points[faces[:, k]]
            v = points[faces[:, (k + 2) % 3]] - points[faces[:, k]]
            cosine = (u * v).sum(1) / np.maximum(
                np.linalg.norm(u, axis=1) * np.linalg.norm(v, axis=1), 1e-20)
            angle = np.arccos(np.clip(cosine, -1.0, 1.0))
            np.add.at(self.corner_normals, self.welded[faces[:, k]],
                      self.face_normals * angle[:, None])
        # Each face's edges, edge k from corner k to corner k + 1, as rows of edge_normals
        ends = np.sort(np.stack([self.welded[faces], self.welded[np.roll(faces, -1, axis=1)]],
                                axis=2), axis=2).reshape(-1, 2)
        keys, rows = np.unique(ends, axis=0, return_inverse=True)
        self.face_edges = rows.ravel().reshape(-1, 3)
        self.edge_normals = np.zeros((len(keys), 3))
        np.add.at(self.edge_normals, self.face_edges.ravel(),
                  np.repeat(self.face_normals, 3, axis=0))

    def __getattr__(self, name):
        return getattr(self.tree, name)

    def outward(self, closest, face):
        """The pseudonormals at nearest points on given faces (not of unit length): the face's,
        an edge's or a corner's, by where on its face each point is."""
        closest = np.asarray(closest, dtype=float).reshape(-1, 3)
        face = np.asarray(face, dtype=np.int64)
        corners = self.faces[face]
        a, b, c = (self.points[corners[:, k]] for k in range(3))
        v0, v1, v2 = b - a, c - a, closest - a
        d00, d01, d11 = (v0 * v0).sum(1), (v0 * v1).sum(1), (v1 * v1).sum(1)
        d20, d21 = (v2 * v0).sum(1), (v2 * v1).sum(1)
        denominator = d00 * d11 - d01 * d01
        degenerate = np.abs(denominator) < 1e-30
        denominator = np.where(degenerate, 1.0, denominator)
        v = (d11 * d20 - d01 * d21) / denominator
        w = (d00 * d21 - d01 * d20) / denominator
        near_zero = np.stack([1 - v - w, v, w], axis=1) < ON_EDGE
        zeros = near_zero.sum(1)
        out = self.face_normals[face].copy()
        # On an edge: the corner opposite it is the one at zero; edge k runs corner k to k + 1
        on_edge = np.flatnonzero((zeros == 1) & ~degenerate)
        opposite = np.argmax(near_zero[on_edge], axis=1)
        out[on_edge] = self.edge_normals[self.face_edges[face[on_edge], (opposite + 1) % 3]]
        # On a corner: the one not at zero
        on_corner = np.flatnonzero((zeros >= 2) & ~degenerate)
        corner = np.argmin(near_zero[on_corner], axis=1)
        out[on_corner] = self.corner_normals[self.welded[corners[on_corner, corner]]]
        return out


def skin_surface(objects):
    """The skin among a mannequin's meshes as a Surface: without its eyes and caps (see
    body_meshes), and at rest whatever its armature is posed as, as a mannequin's glb comes in
    playing its idle clip, the arms down by its sides."""
    points, faces, offset = [], [], 0
    for obj in objects:
        if not is_skin(obj):
            continue
        obj.data.calc_loop_triangles()
        points.append(vertices(obj))
        faces += [[v + offset for v in t.vertices] for t in obj.data.loop_triangles]
        offset += len(points[-1])
    return Surface(np.concatenate(points), faces)


def tree(points, faces):
    """A surface for points and triangles (see Surface)."""
    return Surface(points, faces)


def nearest(points, surface):
    """The nearest point on a surface (a Surface, or a bare BVH tree, which goes by the nearest
    face's normal) to each point, and how far outside it each point is, negative inside."""
    points = np.asarray(points, dtype=float).reshape(-1, 3)
    closest = np.empty_like(points)
    distance = np.empty(len(points))
    face = np.empty(len(points), dtype=np.int64)
    normal = np.empty_like(points)
    for i, p in enumerate(points):
        location, normal[i], face[i], distance[i] = surface.find_nearest(Vector(p))
        closest[i] = location
    if isinstance(surface, Surface):
        normal = surface.outward(closest, face)
    outside = ((points - closest) * normal).sum(1) >= 0
    return closest, np.where(outside, distance, -distance)


def clearing(points, surface, gap):
    """How far to move each point so none is inside a surface (a Surface) or nearer it than gap:
    straight away from the nearest point on it, and zero for points already clear."""
    points = np.asarray(points, dtype=float).reshape(-1, 3)
    closest, signed = nearest(points, surface)
    moves = np.zeros_like(points)
    # A point on the surface has no way out of its own to go by, and stays till moved with others
    short = (signed < gap) & (np.abs(signed) > 1e-9)
    out = (points[short] - closest[short]) / signed[short][:, None]
    moves[short] = out * (gap - signed[short])[:, None]
    return moves


def signed_distances(points, body_points, body_faces):
    """How far outside a body each point is, negative inside."""
    return nearest(points, tree(body_points, body_faces))[1]


def normals(points, faces):
    """Area-weighted vertex normals."""
    n = np.zeros_like(points)
    a, b, c = points[faces[:, 0]], points[faces[:, 1]], points[faces[:, 2]]
    face = np.cross(b - a, c - a)
    for k in range(3):
        np.add.at(n, faces[:, k], face)
    length = np.linalg.norm(n, axis=1, keepdims=True)
    return n / np.maximum(length, 1e-12)
