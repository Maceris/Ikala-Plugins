"""Build a garment from the mannequin's own surface, in place of shape_layer.py's rebuilt figure.

TRELLIS.2's garments are crumpled two-sided sheets, and however they are pushed, rebuilt and
reduced, they keep holes, ragged edges and loose cloth, like a jacket's lapels. Clothing for games
is made the other way round: the body's surface pushed out a little and cut along clean lines,
with the cloth's detail in its textures. So the garment is the mannequin's skin in the slots
the layer covers (never its head, hands or feet), welded into one surface and subdivided once, pushed
out by the layer's gap, and further onto the TRELLIS garment where that stands off the body (a
jacket's lapels, a loose shirt), no further than the layer's reach. It is then cut where the
picked image painted the garment: front faces by its painted area, back faces by the back's,
sides by either, along the line where the area's blurred edge crosses half, so the cut runs
smoothly through faces rather than stepping along them, and at a seam, given the layer's cut.
Its edges are relaxed, and it is reduced only if it is well over budget. The bake still takes
the TRELLIS garment's normals and the picked image's colors (shape_layer.py's pushed.glb and
rebuilt.glb), and the topology keeps the body's rings, which bend cleanly at the joints.

A garment that hangs (--hang: a skirt, or a robe, which is one below the waist) has no skin to be
built from between the legs, so below the waist seam it is a skirt of rings instead (see
hang_shell): each ring the outline of the hips and both legs at its height, never narrower than
the ring above, as cloth falls from the hips, down to the ankles, welded to the skin above the
waist. It is pushed out of the body with its legs as one (see shape_layer.py's hang_surface),
conformed onto the TRELLIS garment up to HANG_CONFORM_REACH, for a flared hem, and cut by the
painted area like the rest: only the sleeves are cut straight across at their hems. Its sleeves
are rings too (see sleeve_rings), from the shoulder seam along the arm and on past the wrist while
the TRELLIS cloth goes on, each the outline of the arm's skin or of the TRELLIS sleeve round it,
whichever is wider, never into the torso: bell sleeves hang far below the arm, which the arm's own
skin, conformed along its normals, never reached.

    blender -b --python shell_layer.py -- --garment <garment.glb> --body <male.blend>
        --painted <painted.png> --painted-back <painted_back.png> --guide <guide.json>
        --slots torso,pelvis,... --out <folder> --gap 0.004 --triangles 2000 [--reach 0.012]
        [--cut waist,above,-0.04] [--flap 0.07,0.006] [--simplifier <jars>] [--hang]

writes shaped.glb (replacing shape_layer.py's) and shell.json.
"""

import argparse
import json
import os
import sys

import bmesh
import bpy
import numpy as np
from mathutils import Vector

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import shape_layer as shaping  # noqa: E402
from bodies import body_meshes, load_body, tree  # noqa: E402
from fit_layer import import_figure, read_mask  # noqa: E402

# How far out along the skin's normal the shell may move onto the TRELLIS garment, in meters
CONFORM_REACH = 0.06
# A hit counts only if the skin nearest it lies within this share of the way from where the ray
# started: a ray from an arm's inner side otherwise finds the torso's cloth beside it
CONFORM_OWN = 0.5
# How many times the moves out are averaged with their neighbors', so the shell stays smooth
CONFORM_ROUNDS = 6
# How many times faces that sag nearer the body than the gap are pushed out, and how little
# they may fall short, in meters
FACE_ROUNDS = 4
FACE_SLACK = 0.0003
# The furthest a vertex is pushed out for its faces' sake, in meters
FACE_MAX = 0.006
# How many times folded faces' vertices are drawn back halfway to the gap
UNFOLD_ROUNDS = 8
# How much of the painted area's edge is blurred before the cut, in image pixels (about 2 mm
# each), so the cut line runs smoothly
CUT_BLUR = 3
# How far a side face looks to the front or back before it takes only that side's painted area:
# the share of its normal along the camera's axis
SIDE = 0.35
# The painted areas grown for sides, which the front camera sees edge-on, in image pixels
SIDE_GROW = 8
# How far apart, along a limb, its hem is looked for on the painted area, in meters
HEM_STEP = 0.005
# How far over the triangle budget the shell may be before it is reduced, as a share
OVER_BUDGET = 0.25
# The slots clothing never covers, which the shell leaves out
BARE = ("head", "hand.L", "hand.R", "foot.L", "foot.R")
# The slots a hanging garment's skirt of rings stands in for
SKIRT_SLOTS = ("pelvis", "upperLeg.L", "upperLeg.R", "lowerLeg.L", "lowerLeg.R")
# How far apart a hanging garment's rings are, in meters, before the shell is subdivided
HANG_RING_STEP = 0.05
# The body is measured for a ring within this many meters of its height, its outline found from
# how far it reaches in this many directions; a ring's point takes the nearest of the lines those
# reaches make, among those facing it at least this much (the cosine between them)
HANG_SLICE = 0.015
HANG_DIRECTIONS = 72
HANG_FACING = 0.3
# How far out a hanging garment is conformed onto the TRELLIS garment, in meters
HANG_CONFORM_REACH = 0.15
# A hanging garment's points looking sideways at least this much (the x of their normal) take the
# sides' painted area too (see painted_field)
HANG_SIDEWAYS = 0.7
# A hanging garment's sleeves (see sleeve_rings): rings SLEEVE_RING_STEP meters apart along the
# arm, each through the shoulder seam's points' directions; the arm's skin, the other skin and the
# TRELLIS cloth count for a ring within SLEEVE_SLICE meters of its plane, each in a direction
# within SLEEVE_CONE radians of it, the cloth no further out than SLEEVE_WIDE; a ring stands that
# many meters clear of the other skin, its radii are averaged with their neighbors' this many
# times, and past the wrist rings go on, at most SLEEVE_RUN meters, while the cloth lies past the
# skin in SLEEVE_AROUND of the directions
SLEEVE_RING_STEP = 0.03
SLEEVE_SLICE = 0.02
SLEEVE_CONE = 0.45
SLEEVE_WIDE = 0.35
SLEEVE_CLEAR = 0.01
# The cloth counts in a direction only within this share of the way to the other skin there: by
# the armpit it is the torso's cloth, and taken for the sleeve's it swelled the upper arm
SLEEVE_OWN = 0.5
SLEEVE_ROUNDS = 2
SLEEVE_RUN = 0.25
SLEEVE_AROUND = 0.5
# The slots a hanging garment's ring sleeves stand in for
SLEEVE_SLOTS = ("upperArm.L", "upperArm.R", "lowerArm.L", "lowerArm.R")


def skin_shell(slots, levels=1, simple=False):
    """The mannequin's skin in some slots, joined in world space and welded, as one object,
    subdivided some times (once by default), smoothly unless simple: flat splits, which keep
    every face where the skin's was."""
    mesh = bmesh.new()
    for obj in body_meshes():
        if obj.name.split("_", 1)[-1] not in slots:
            continue
        part = bmesh.new()
        part.from_mesh(obj.data)
        part.transform(obj.matrix_world)
        data = bpy.data.meshes.new("part")
        part.to_mesh(data)
        part.free()
        mesh.from_mesh(data)
        bpy.data.meshes.remove(data)
    bmesh.ops.remove_doubles(mesh, verts=mesh.verts[:], dist=1e-5)
    data = bpy.data.meshes.new("garment")
    mesh.to_mesh(data)
    mesh.free()
    shell = bpy.data.objects.new("garment", data)
    bpy.context.scene.collection.objects.link(shell)
    bpy.ops.object.select_all(action="DESELECT")
    shell.select_set(True)
    bpy.context.view_layer.objects.active = shell
    if levels:
        subdivide = shell.modifiers.new("subdivide", "SUBSURF")
        subdivide.levels = levels
        subdivide.subdivision_type = "SIMPLE" if simple else "CATMULL_CLARK"
        subdivide.boundary_smooth = "PRESERVE_CORNERS"
        bpy.ops.object.modifier_apply(modifier=subdivide.name)
    return shell


def sleeve_rings(side, seams, samples, arm, cloth):
    """One sleeve's rings (see SLEEVE_RING_STEP), the first the shoulder seam's points
    themselves, so the sleeve welds to the torso's skin there: along the line through the
    shoulder, elbow and wrist seams' middles and on past the wrist, each ring's point in its
    seam point's direction (across the line) as far out as the arm's skin there or the TRELLIS
    cloth, whichever is further, but SLEEVE_CLEAR short of the other skin, the radii smoothed.
    samples are skin points, arm which of them are the arm's, cloth the TRELLIS garment's
    points. Gives the rings, each as many points as the seam."""
    shoulder = np.asarray(seams["shoulder." + side], dtype=float)
    middles = [shoulder.mean(0)] + [np.asarray(seams[name + "." + side], dtype=float).mean(0)
                                    for name in ("elbow", "wrist")]
    ends = middles + [middles[2] + (middles[2] - middles[1]) / np.linalg.norm(
        middles[2] - middles[1]) * SLEEVE_RUN]
    lengths = [float(np.linalg.norm(b - a)) for a, b in zip(ends, ends[1:])]
    wrist_at = lengths[0] + lengths[1]
    first = (ends[1] - ends[0]) / lengths[0]
    offsets = shoulder - ends[0]
    # Round the arm in one turning, so the faces between rings all look out
    across = offsets[0] - first * (offsets[0] @ first)
    across /= np.linalg.norm(across)
    angles = np.arctan2(offsets @ np.cross(first, across), offsets @ across)
    shoulder, offsets = shoulder[np.argsort(angles)], offsets[np.argsort(angles)]
    rings, radii, skins = [shoulder], [], []
    centers, tangents = [], []
    along = SLEEVE_RING_STEP
    while along <= sum(lengths):
        k = 0 if along < lengths[0] else 1 if along < wrist_at else 2
        start = sum(lengths[:k])
        tangent = (ends[k + 1] - ends[k]) / lengths[k]
        center = ends[k] + tangent * (along - start)
        ways = offsets - np.outer(offsets @ tangent, tangent)
        ways /= np.linalg.norm(ways, axis=1, keepdims=True)

        def reach(points, most=np.inf, least=False):
            near = points[np.abs((points - center) @ tangent) < SLEEVE_SLICE] - center
            flat = near - np.outer(near @ tangent, tangent)
            distance = np.linalg.norm(flat, axis=1)
            keep = (distance > 1e-6) & (distance < most)
            flat, distance = flat[keep], distance[keep]
            if not len(flat):
                return np.full(len(ways), np.inf if least else 0.0)
            cone = (flat / distance[:, None]) @ ways.T > np.cos(SLEEVE_CONE)
            spread = np.where(cone, distance[:, None], np.inf if least else 0.0)
            return spread.min(0) if least else spread.max(0)

        skin = reach(samples[arm])
        other = reach(samples[~arm], least=True)
        garment = np.minimum(reach(cloth, SLEEVE_WIDE),
                             np.minimum(other - SLEEVE_CLEAR, other * SLEEVE_OWN))
        if along > wrist_at and (garment > skin).mean() < SLEEVE_AROUND:
            break
        radii.append(np.maximum(skin, garment))
        skins.append(skin)
        centers.append(center)
        tangents.append(ways)
        along += SLEEVE_RING_STEP
    radii, skins = np.array(radii), np.array(skins)
    for _ in range(SLEEVE_ROUNDS):
        around = (np.roll(radii, 1, 1) + np.roll(radii, -1, 1)) / 2
        lengthwise = radii.copy()
        lengthwise[1:-1] = (radii[:-2] + radii[2:]) / 2
        radii = np.maximum(skins, (2 * radii + around + lengthwise) / 4)
    for center, ways, radius in zip(centers, tangents, radii):
        rings.append(center + ways * radius[:, None])
    return rings


def hang_shell(slots, body, body_faces, armature, seams, cloth=None):
    """A hanging garment's shell before it is conformed: the skin of the slots it covers above
    the waist, if any, and below the waist seam a skirt of rings HANG_RING_STEP apart down to the
    ankles, each through as many points as the seam has, round the outline of the body's hips and
    legs at its height (the arms left out), never in from the ring above, all welded and
    subdivided once. Given the TRELLIS garment's points (cloth), its sleeves are rings too (see
    sleeve_rings) rather than the arms' skin."""
    covered = set(slots) - set(BARE) - set(SKIRT_SLOTS)
    sleeves = [] if cloth is None else [s for s in ("L", "R") if "upperArm." + s in covered]
    ends = tuple("." + side for side in sleeves)
    upper = covered - {slot for slot in SLEEVE_SLOTS if slot.endswith(ends)}
    shell = skin_shell(upper, levels=0) if upper else None
    waist = np.asarray(seams["waist"], dtype=float)
    center = waist[:, :2].mean(0)
    angles = np.arctan2(waist[:, 1] - center[1], waist[:, 0] - center[0])
    order = np.argsort(angles)
    waist, angles = waist[order], angles[order]
    ways = np.stack([np.cos(angles), np.sin(angles)], 1)
    radius = np.linalg.norm(waist[:, :2] - center, axis=1)
    all_samples = shaping.surface_samples(body, body_faces)
    segments = shaping.bone_segments(armature)
    arms = shaping.with_beyond(armature, [chain[0] for chain in shaping.ARM_CHAINS])
    samples = all_samples[~np.isin(shaping.owners(all_samples, segments), list(arms))]
    ankle = min(float(np.asarray(seams[name])[:, 2].mean()) for name in ("ankle.L", "ankle.R"))
    phis = np.linspace(0, 2 * np.pi, HANG_DIRECTIONS, endpoint=False)
    directions = np.stack([np.cos(phis), np.sin(phis)], 1)
    facing = ways @ directions.T
    top = float(waist[:, 2].mean())
    heights = list(np.arange(top - HANG_RING_STEP, ankle, -HANG_RING_STEP)) + [ankle]
    rings = [waist]
    for height in heights:
        near = samples[np.abs(samples[:, 2] - height) < HANG_SLICE][:, :2] - center
        if len(near) >= 3:
            reach = (near @ directions.T).max(0)
            lines = np.where(facing > HANG_FACING, reach[None, :] / np.maximum(facing, 1e-6),
                             np.inf)
            radius = np.maximum(radius, lines.min(1))
        rings.append(np.column_stack([center + ways * radius[:, None],
                                      np.full(len(ways), height)]))
    mesh = bmesh.new()
    if shell is not None:
        mesh.from_mesh(shell.data)
    made = [[mesh.verts.new(point) for point in ring] for ring in rings]
    count = len(waist)
    for upper_ring, lower_ring in zip(made, made[1:]):
        for i in range(count):
            j = (i + 1) % count
            # Round counterclockwise seen from above and down, so the faces look out
            mesh.faces.new((upper_ring[i], lower_ring[i], lower_ring[j], upper_ring[j]))
    for side in sleeves:
        arm = np.isin(shaping.owners(all_samples, segments), list(shaping.with_beyond(
            armature, ["upperarm." + side])))
        sleeve = [[mesh.verts.new(point) for point in ring]
                  for ring in sleeve_rings(side, seams, all_samples, arm, cloth)]
        # The rings turn right-handed about the arm's line toward the hand (see
        # sleeve_rings), so this winding looks out from it
        for inner, outer in zip(sleeve, sleeve[1:]):
            for i in range(len(inner)):
                j = (i + 1) % len(inner)
                mesh.faces.new((inner[i], inner[j], outer[j], outer[i]))
    bmesh.ops.remove_doubles(mesh, verts=mesh.verts[:], dist=1e-4)
    if shell is None:
        data = bpy.data.meshes.new("garment")
        shell = bpy.data.objects.new("garment", data)
        bpy.context.scene.collection.objects.link(shell)
    mesh.to_mesh(shell.data)
    mesh.free()
    bpy.ops.object.select_all(action="DESELECT")
    shell.select_set(True)
    bpy.context.view_layer.objects.active = shell
    subdivide = shell.modifiers.new("subdivide", "SUBSURF")
    subdivide.levels = 1
    subdivide.boundary_smooth = "PRESERVE_CORNERS"
    bpy.ops.object.modifier_apply(modifier=subdivide.name)
    return shell


def conform(shell, figure, surface, gap, reach, most=CONFORM_REACH):
    """Push the shell out along its normals by the gap, and further onto the TRELLIS garment
    where that stands off the skin, up to most meters (see CONFORM_OWN), no further than the
    reach, the moves smoothed. gap and reach are one for all vertices or one for each. Gives how many
    vertices moved onto the garment, and how many faces were still folded over after
    UNFOLD_ROUNDS, each a hole when drawn."""
    from mathutils.bvhtree import BVHTree
    garment = BVHTree.FromPolygons([figure.matrix_world @ v.co for v in figure.data.vertices],
                                   [tuple(p.vertices) for p in figure.data.polygons])
    shell.data.update()
    count = len(shell.data.vertices)
    points = np.empty(count * 3)
    shell.data.vertices.foreach_get("co", points)
    points = points.reshape(-1, 3)
    normals = np.empty(count * 3)
    shell.data.vertices.foreach_get("normal", normals)
    normals = normals.reshape(-1, 3)
    gaps = np.broadcast_to(np.asarray(gap, dtype=float), count).copy()
    out = gaps.copy()
    onto = np.zeros(count, dtype=bool)
    for i in range(count):
        start = Vector(points[i]) + Vector(normals[i]) * 1e-4
        hit = garment.ray_cast(start, Vector(normals[i]), most)
        if hit[0] is None or hit[3] <= gaps[i]:
            continue
        location, _, _, _ = surface.find_nearest(hit[0])
        if (location - Vector(points[i])).length > CONFORM_OWN * hit[3]:
            continue
        out[i] = hit[3]
        onto[i] = True
    edges = np.empty(len(shell.data.edges) * 2, dtype=np.int64)
    shell.data.edges.foreach_get("vertices", edges)
    edges = edges.reshape(-1, 2)
    neighbors = np.maximum(np.bincount(edges.ravel(), minlength=count), 1)
    for _ in range(CONFORM_ROUNDS):
        total = np.zeros(count)
        np.add.at(total, edges[:, 0], out[edges[:, 1]])
        np.add.at(total, edges[:, 1], out[edges[:, 0]])
        out = np.maximum(gaps, (out + total / neighbors) / 2)
    if reach is not None:
        out = np.minimum(out, np.broadcast_to(np.asarray(reach, dtype=float), count))
    # Moving out unevenly, like onto a shoulder pad, can fold faces over, a hole when drawn:
    # those faces' vertices are drawn back toward the gap until none is folded
    before = face_normals(shell)
    faces = [list(p.vertices) for p in shell.data.polygons]
    for _ in range(UNFOLD_ROUNDS):
        moved = points + normals * out[:, None]
        shell.data.vertices.foreach_set("co", moved.astype(np.float32).ravel())
        shell.data.update()
        folded = np.flatnonzero((face_normals(shell) * before).sum(1) < 0)
        if not len(folded):
            break
        loose = np.zeros(count, dtype=bool)
        loose[[v for k in folded for v in faces[k]]] = True
        loose[edges[loose[edges].any(1)].ravel()] = True
        out[loose] = (out[loose] + gaps[loose]) / 2
    else:
        moved = points + normals * out[:, None]
        shell.data.vertices.foreach_set("co", moved.astype(np.float32).ravel())
        shell.data.update()
        folded = np.flatnonzero((face_normals(shell) * before).sum(1) < 0)
    return int(onto.sum()), int(len(folded))


def push_faces(obj, surface, gap):
    """Push the garment's vertices out along their normals until points across its faces, not
    only its corners, keep the gap (one for all vertices or one for each): a flat face spans
    the body's curve, and between corners 4 mm out it sagged into a waist, where the body then
    showed through. Gives how far the furthest vertex moved, in meters."""
    weights = np.array([(1 / 3, 1 / 3, 1 / 3), (0.5, 0.5, 0), (0, 0.5, 0.5), (0.5, 0, 0.5)])
    moved = np.zeros(len(obj.data.vertices))
    for _ in range(FACE_ROUNDS):
        obj.data.update()
        obj.data.calc_loop_triangles()
        points = shaping.points_of(obj)
        normals = np.empty(len(points) * 3)
        obj.data.vertices.foreach_get("normal", normals)
        normals = normals.reshape(-1, 3)
        tris = np.empty(len(obj.data.loop_triangles) * 3, dtype=np.int64)
        obj.data.loop_triangles.foreach_get("vertices", tris)
        tris = tris.reshape(-1, 3)
        gaps = np.broadcast_to(np.asarray(gap, dtype=float), len(points))
        need = np.zeros(len(points))
        for w in weights:
            samples = np.einsum("k,tkc->tc", w, points[tris])
            _, signed = shaping.nearest(samples, surface)
            deficit = gaps[tris].mean(1) - signed
            for k in range(3):
                np.maximum.at(need, tris[:, k], np.where(w[k] > 0, deficit, 0))
        # Faces between two parts of the body, like an armpit's, can't keep the gap from both
        need = np.clip(need, 0, FACE_MAX - moved)
        if need.max() < FACE_SLACK:
            break
        obj.data.vertices.foreach_set("co", (points + normals * need[:, None]).astype(
            np.float32).ravel())
        moved += need
    obj.data.update()
    return float(moved.max())


def face_normals(obj):
    obj.data.update()
    normals = np.empty(len(obj.data.polygons) * 3)
    obj.data.polygons.foreach_get("normal", normals)
    return normals.reshape(-1, 3)


def blurred(mask, radius):
    """A mask as floats, box-blurred twice by some pixels."""
    out = mask.astype(np.float64)
    for _ in range(2):
        for axis in (0, 1):
            padded = np.concatenate([np.repeat(out.take([0], axis), radius + 1, axis), out,
                                     np.repeat(out.take([-1], axis), radius, axis)], axis)
            sums = np.cumsum(padded, axis)
            out = (sums.take(range(2 * radius + 1, sums.shape[axis]), axis)
                   - sums.take(range(0, sums.shape[axis] - 2 * radius - 1), axis)) / (2 * radius + 1)
    return out


def sample(image, points, guide):
    """An image's value at points seen straight on from the front, bilinear, 0 off it."""
    size = guide["size"]
    x = (points[:, 0] / guide["view"] + 0.5) * size - 0.5
    y = ((guide["middleHeight"] - points[:, 2]) / guide["view"] + 0.5) * size - 0.5
    x0, y0 = np.floor(x).astype(int), np.floor(y).astype(int)
    fx, fy = x - x0, y - y0
    out = np.zeros(len(points))
    for dx, dy, w in ((0, 0, (1 - fx) * (1 - fy)), (1, 0, fx * (1 - fy)), (0, 1, (1 - fx) * fy),
                      (1, 1, fx * fy)):
        cx, cy = x0 + dx, y0 + dy
        inside = (cx >= 0) & (cx < size) & (cy >= 0) & (cy < size)
        out[inside] += w[inside] * image[cy[inside], cx[inside]]
    return out


def across_rows(mask):
    """A mask filled across each row from its first painted pixel to its last."""
    filled = np.zeros_like(mask)
    for row in np.flatnonzero(mask.any(1)):
        columns = np.flatnonzero(mask[row])
        filled[row, columns[0]:columns[-1] + 1] = True
    return filled


def painted_field(points, normals, front, back, guide, hang=False):
    """How much each point lies on the painted area, 0 to 1: the front's for points facing the
    front camera, the back's for points facing away, the larger of both grown for the sides,
    blended by how far the normal turns. A hanging garment's sides take both filled across each
    row instead: its rings follow the body's outline, not the garment's, and where they stood
    past the painted outline, as at a robe's hips under the sleeves, the sides were cut open."""
    front_value = sample(blurred(front, CUT_BLUR), points, guide)
    back_value = sample(blurred(back, CUT_BLUR), points, guide)
    sides = (across_rows(front), across_rows(back)) if hang else (front, back)
    side_value = np.maximum(sample(blurred(shaping.grown(sides[0], SIDE_GROW), CUT_BLUR),
                                   points, guide),
                            sample(blurred(shaping.grown(sides[1], SIDE_GROW), CUT_BLUR),
                                   points, guide))
    # The body faces -Y, toward the front camera
    toward = np.clip(-normals[:, 1] / SIDE, 0, 1)
    away = np.clip(normals[:, 1] / SIDE, 0, 1)
    side = 1 - toward - away
    field = toward * front_value + away * back_value + side * side_value
    if hang:
        # A robe's hips turn a little to the front, and still lay past its painted outline
        field = np.maximum(field, np.where(np.abs(normals[:, 0]) >= HANG_SIDEWAYS, side_value,
                                           0.0))
    return field


def limb_owned(points, armature, chains=shaping.LIMBS):
    """Which points lie nearest a limb's bones (of the chains given, see shape_layer.py's LIMBS)
    or those under them."""
    limbs = shaping.with_beyond(armature, [bone for chain in chains for bone in chain])
    return np.isin(shaping.owners(points, shaping.bone_segments(armature)), list(limbs))


def cut_limbs(shell, armature, painted, guide, chains=shaping.LIMBS):
    """Cut each sleeve and leg straight across where its painted area ends, walking out along the
    limb's bones from the body: the painted area sees a limb's sides edge-on, and cutting them by
    it tore slits and left the hems in teeth. Gives each cut limb's hem, in meters from its root."""
    segments = shaping.bone_segments(armature)
    hems = {}
    mesh = bmesh.new()
    mesh.from_mesh(shell.data)
    for chain in chains:
        if any(bone not in segments for bone in chain):
            continue
        along = 0.0
        hem = None
        for bone in chain:
            head, tail = (np.asarray(p, dtype=float) for p in segments[bone])
            length = np.linalg.norm(tail - head)
            steps = np.arange(0, length, HEM_STEP)
            line = head + np.outer(steps / length, tail - head)
            covered = sample(painted, line, guide) >= 0.5
            if not covered.all():
                first = int(np.argmin(covered))
                hem = (bone, line[first], (tail - head) / length, along + steps[first])
                break
            along += length
        if hem is None:
            continue
        bone, point, direction, distance = hem
        beyond = shaping.with_beyond(armature, [bone])
        cut = bmesh.ops.bisect_plane(mesh, geom=mesh.verts[:] + mesh.edges[:] + mesh.faces[:],
                                     plane_co=Vector(point), plane_no=Vector(direction))
        middles = np.array([f.calc_center_median() for f in mesh.faces]).reshape(-1, 3)
        owner = shaping.owners(middles, segments)
        past = ((middles - point) @ direction > 0) & np.isin(owner, list(beyond))
        bmesh.ops.delete(mesh, geom=[f for f, out in zip(mesh.faces, past) if out],
                         context="FACES")
        hems[chain[-1]] = round(float(distance), 3)
    mesh.to_mesh(shell.data)
    mesh.free()
    return hems


def cut_by_field(shell, field):
    """Cut the shell along the line where a value per vertex crosses half, splitting the edges
    it crosses and joining the splits across their faces, and drop what lies under half. Gives
    how many faces were dropped."""
    mesh = bmesh.new()
    mesh.from_mesh(shell.data)
    layer = mesh.verts.layers.float.new("painted")
    mesh.verts.ensure_lookup_table()
    for vertex, value in zip(mesh.verts, field):
        vertex[layer] = value
    made = []
    for edge in [e for e in mesh.edges
                 if (e.verts[0][layer] - 0.5) * (e.verts[1][layer] - 0.5) < 0]:
        a, b = edge.verts
        share = (0.5 - a[layer]) / (b[layer] - a[layer])
        _, vertex = bmesh.utils.edge_split(edge, a, share)
        vertex[layer] = 0.5
        made.append(vertex)
    if made:
        bmesh.ops.connect_verts(mesh, verts=made, check_degenerate=True)
    drop = [f for f in mesh.faces if sum(v[layer] for v in f.verts) / len(f.verts) < 0.5]
    bmesh.ops.delete(mesh, geom=drop, context="FACES")
    bmesh.ops.delete(mesh, geom=[v for v in mesh.verts if not v.link_faces], context="VERTS")
    bmesh.ops.triangulate(mesh, faces=mesh.faces[:])
    mesh.to_mesh(shell.data)
    mesh.free()
    return len(drop)


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    for name in ("--garment", "--body", "--painted", "--painted-back", "--guide", "--out"):
        parser.add_argument(name, required=True)
    parser.add_argument("--gap", type=float, required=True)
    parser.add_argument("--triangles", type=int, required=True)
    parser.add_argument("--reach", type=float)
    parser.add_argument("--cut", help="seam,above|below,offset (see shape_layer.py).")
    parser.add_argument("--slots", required=True, help="Comma-separated body slots the layer "
                        "covers, which the shell is made of.")
    parser.add_argument("--bare", default="", help="Unused: the slots decide what is covered.")
    parser.add_argument("--flap", help="width,lift: fold a flap back along the neck opening, "
                        "like a jacket's lapels and collar (see flaps.py).")
    parser.add_argument("--cuffs", help="width,lift: a band folded back along the sleeves' ends.")
    parser.add_argument("--simplifier", help="Classpath for reducing (see SimplifyMesh.java).")
    parser.add_argument("--java", default="java")
    parser.add_argument("--hang", action="store_true", help="The garment hangs over both legs "
                        "as one, like a skirt or a robe: a skirt of rings below the waist.")
    args = parser.parse_args(argv)

    (body, body_faces), _ = load_body(args.body)
    surface = tree(body, body_faces)
    armature = next(o for o in bpy.data.objects if o.type == "ARMATURE")
    chains = shaping.ARM_CHAINS if args.hang else shaping.LIMBS
    if args.hang:
        surface = tree(*shaping.hang_surface(body, body_faces, armature))
        with open(os.path.splitext(os.path.abspath(args.body))[0] + "_seams.json",
                  encoding="utf-8") as file:
            seams = json.load(file)["seams"]
        figure = import_figure(args.garment)
        shell = hang_shell(args.slots.split(","), body, body_faces, armature, seams,
                           shaping.points_of(figure))
    else:
        figure = import_figure(args.garment)
        shell = skin_shell(set(args.slots.split(",")) - set(BARE))
    # Where the image painted the garment is read on the skin, before the shell moves out: a
    # jacket's shoulder pad pushes it past the painted outline, which cut a hole there
    with open(args.guide, encoding="utf-8") as file:
        guide = json.load(file)
    shell.data.update()
    points = shaping.points_of(shell)
    normals = np.empty(len(points) * 3)
    shell.data.vertices.foreach_get("normal", normals)
    front, back = read_mask(args.painted), read_mask(args.painted_back)
    field = painted_field(points, normals.reshape(-1, 3), front, back, guide, args.hang)
    # Sleeves and legs are cut straight across at their hems instead
    field[limb_owned(points, armature, chains)] = 1.0

    cut = shaping.parse_cut(args.cut, args.body)
    gap, reach = shaping.tucked_band(points, cut, args.gap, args.reach)
    onto, folds = conform(shell, figure, surface, gap, reach,
                   HANG_CONFORM_REACH if args.hang else CONFORM_REACH)
    bpy.data.objects.remove(figure)
    unpainted = cut_by_field(shell, field)
    hems = cut_limbs(shell, armature, blurred(front | back, CUT_BLUR), guide, chains)
    cut_faces = shaping.cut_at_seam(shell, armature, *cut) if cut is not None else 0
    crumbs = shaping.drop_crumbs(shell)
    relaxed = shaping.relax_edges(shell)
    flap = 0
    if args.flap:
        import flaps
        flap = flaps.add_flap(shell, *(float(x) for x in args.flap.split(",")))
        shaping.relax_edges(shell)
    if args.cuffs:
        import flaps
        flap += flaps.add_flap(shell, *(float(x) for x in args.cuffs.split(",")), at="cuffs")
        shaping.relax_edges(shell)
    shell.data.calc_loop_triangles()
    built = len(shell.data.loop_triangles)
    triangles = built
    if built > args.triangles * (1 + OVER_BUDGET):
        triangles = shaping.reduce(shell, args.triangles, args.simplifier, args.java)
    gap, reach = shaping.tucked_band(shaping.points_of(shell), cut, args.gap, args.reach)
    shaping.shape(shell, surface, gap, reach, rounds=0, armature=armature, chains=chains)
    gap, _ = shaping.tucked_band(shaping.points_of(shell), cut, args.gap, args.reach)
    sag = push_faces(shell, surface, gap)
    _, end = shaping.nearest(shaping.points_of(shell), surface)

    report = {
        "triangles_built": built,
        "triangles": triangles,
        "conformed_vertices": onto,
        "folds_left": folds,
        "unpainted_faces": unpainted,
        "cut_faces": cut_faces,
        "hems_m": hems,
        "crumb_faces_dropped": crumbs,
        "relaxed_edge_vertices": relaxed,
        "flap_faces": flap,
        "sag_pushed_mm": round(sag * 1000, 1),
        "min_gap_mm": round(float(end.min()) * 1000, 1),
        "max_gap_mm": round(float(end.max()) * 1000, 1),
    }
    print("[shell_layer]", json.dumps(report))
    with open(os.path.join(args.out, "shell.json"), "w", encoding="utf-8") as file:
        json.dump(report, file, indent=1)
    for polygon in shell.data.polygons:
        polygon.use_smooth = True
    bpy.ops.object.select_all(action="DESELECT")
    shell.select_set(True)
    bpy.ops.export_scene.gltf(filepath=os.path.join(args.out, "shaped.glb"),
                              export_format="GLB", use_selection=True)


if __name__ == "__main__":
    main()
