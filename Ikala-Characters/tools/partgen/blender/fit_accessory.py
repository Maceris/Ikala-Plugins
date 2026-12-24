"""Fit a generated mesh onto the mannequin as a rigid accessory on one socket.

Run it headless with Blender 5 or later, which partgen.py does:

    blender -b --factory-startup --python fit_accessory.py -- --mesh <generated.glb>
        --mannequin <mannequin.glb> --bone <socket bone> --rule <json> --name <mesh name>
        --out <part.glb> --preview <folder>

The generated mesh is cleaned of thin slivers, sized and placed by the socket type's rule, then a
low-poly copy is unwrapped and baked from it: base color, a normal map, and an ORM map
(ambient occlusion, then the generated roughness and metalness). The copy is weighted entirely
to the socket's bone, so it moves rigidly with it, and written with the mannequin's armature so
it loads onto the rig like any other part.

The base color is split into up to four color groups and made recolorable: each group's base color
turns white, so the tint the shader multiplies in replaces it, and a tint mask beside the glb
(<part>_masks/<image>.png) picks the groups, one per channel. Each group's color is written to --tints as the default for its mask channel, which
brings the part's own look back when a design leaves the palette channel uncolored. The preview
folder gets front and side renders on the mannequin, in those default colors.

Armor worn as clothing (see armor.json and partgen_lib/fit.py's fit_armor) comes this way too, with
the body slots it covers in --slots: its low-poly copy is pushed out of the skin to the rule's
"gap", a piece over a limb ("fit": "limb", already lined up by fit_body.py --armor) is weighted from
the skin of those slots so it bends with them rather than to one bone, a helmet ("fit": "enclose")
is put round the head, and --both-sides adds the piece's mirror, weighted from the other side's
skin, as one mesh with it, for a layer covering both hands or feet.
"""
import argparse
import json
import math
import os
import pathlib
import sys

import bmesh
import bpy
import numpy as np
from mathutils import Matrix, Vector
from mathutils.bvhtree import BVHTree

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from bodies import clearing, nearest, skin_surface  # noqa: E402
from shell_layer import conform, push_faces, skin_shell  # noqa: E402
import solid  # noqa: E402
import texels  # noqa: E402
from blend import apply_modifier, export, import_glb, rig, select_only, vertices  # noqa: E402
from baking import bake, fill_unbaked  # noqa: E402
from tints import matched_tints, tint_masks  # noqa: E402

# A part of the generated mesh this thin across, and this many times longer, is a sliver
SLIVER_THICKNESS = 0.003
SLIVER_ASPECT = 10
# A loose part this many times longer than its second size is a needle, however thick
NEEDLE_ASPECT = 8
# Needles attached to the surface, as fractions of the mesh's size: neighbors within the reach
# at the same height (heights stretched by the flatten factor) all inside the width make a
# vertex thin, and a connected run of thin vertices is a needle if it is longer than the length,
# stays within the width of a straight line, and leans less than the tilt (degrees)
NEEDLE_REACH = 0.03
NEEDLE_WIDTH = 0.02
NEEDLE_FLATTEN = 20
NEEDLE_LENGTH = 0.2
NEEDLE_TILT = 15
# Fewer faces than this is a speck
SPECK_FACES = 12
# Turning an accessory to face as its picture does: how many turns about the vertical are tried,
# the grid outlines are compared on, and how far a pixel's color must be from the picture's
# border color (summed over red, green and blue, 0 to 765) to count as the object
TURNS = 36
TURN_GRID = 48
PICTURE_CONTRAST = 45
# Turns whose overlap is within this of the best count as ties, and the smallest of them wins:
# a nearly symmetric object's outline barely changes when it turns round, so a large turn needs
# a clearly better match
TURN_TOLERANCE = 0.03
# Spans are measured between these percentiles of an accessory's points, so a strap end or a
# stray bit doesn't count as its size
SPAN_PERCENTILES = (2, 98)
# Resting an accessory on the body, the share of its points let come nearer than the gap, so a
# strap end pressing in doesn't hold the rest of it away
CONTACT_PERCENTILE = 3
# How far out an accessory starts before it is moved in onto the body, in meters
DROP_START = 0.5
# Which way each side an accessory may sit on points, in Blender's space (the mannequin faces -Y)
SIDES = {"front": (0, -1, 0), "back": (0, 1, 0), "up": (0, 0, 1)}
# Slices the mesh is cut into to find its crown, and the points a slice needs to count
CROWN_SLICES = 40
SLICE_POINTS = 30
# A slice's innermost ring, the crown's wall inside any turned-up brim: the points within
# INNER_RING times the least distance from the slice's middle that holds points all the way
# round, in RING_COVER of RING_SECTORS directions, so stray bits inside don't count
INNER_RING = 1.3
RING_SECTORS = 24
RING_COVER = 0.8
# The brim is looked for in this lower fraction of the height, and the crown measured in this
# band above it, as fractions of the height
BRIM_REGION = 0.4
CROWN_BAND = (0.08, 0.35)
# Armor weighted from the skin takes each vertex's weights from this many nearest skin vertices,
# and keeps this many bones
SKIN_NEIGHBORS = 4
SKIN_BONES = 4
# A skin shell is cut across the limb this percent of the generated piece short of its end
# toward the body, leaving out stray bits past it
SHELL_END_PERCENTILE = 1
# A skin shell is split flat at most this many times
SHELL_MAX_LEVELS = 2
# The skin kept near a piece is closed up by this many rings of faces
NEAR_CLOSE = 2
# A skin shell's bake rays start this far beyond its reach out, in meters
SHELL_BAKE_MARGIN = 0.015
# Pushing armor out of the skin spreads each round's moves over the mesh with this many rounds
# of averaging, and is done this many times
PUSH_SPREAD = 8
PUSH_ROUNDS = 4
# Beside a part's glb, the folder of tint masks Ikala-Characters looks for (CharacterFiles)
MASK_FOLDER_SUFFIX = "_masks"
# Voxels across the part's largest side when filling and remeshing it before decimating
REMESH_VOXELS = 160
DECIMATE_PASSES = 10
# A rigid part's faces this far inside the body, in meters, are cut off before it is decimated:
# hidden there, they would spend its triangles and texels (up to a third of a hat's surface sat
# inside the head). Deep enough that resting it out on hair or clothing doesn't show the hole
CUT_DEPTH = 0.03


def generated_mesh(path):
    """The generated glb as one mesh object, with its transforms applied."""
    meshes = [obj for obj in import_glb(path) if obj.type == "MESH"]
    for obj in meshes:
        select_only(obj)
        bpy.ops.object.parent_clear(type="CLEAR_KEEP_TRANSFORM")
    select_only(*meshes)
    if len(meshes) > 1:
        bpy.ops.object.join()
    obj = bpy.context.view_layer.objects.active
    bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)
    obj.name = "high"
    return obj


def weld(obj):
    """Join vertices TRELLIS.2 split along its texture seams; UVs stay, since Blender keeps them
    per face corner."""
    bm = bmesh.new()
    bm.from_mesh(obj.data)
    before = len(bm.verts)
    bmesh.ops.remove_doubles(bm, verts=bm.verts, dist=1e-6)
    print("[fit] welded %d vertices to %d" % (before, len(bm.verts)))
    bm.to_mesh(obj.data)
    bm.free()


def is_needle(points, size, narrow):
    """Whether a run of thin vertices is a needle: long, straight (close to its own best line)
    and upright."""
    if len(points) < 3:
        return False
    centered = points - points.mean(0)
    _, spread, axes = np.linalg.svd(centered, full_matrices=False)
    axis = axes[0]
    along = centered @ axis
    off_line = np.linalg.norm(centered - np.outer(along, axis), axis=1).max()
    return (along.max() - along.min() > size * NEEDLE_LENGTH and off_line < narrow
            and abs(axis[2]) > math.cos(math.radians(NEEDLE_TILT)))


def drop_needles(obj):
    """Remove the straight vertical needles generated meshes can carry, attached to the surface.
    A thin vertex has its neighbors at the same height crowded into a narrow cross-section,
    where on a surface they spread out along it. A connected run of thin vertices is a needle
    only if it is also long, straight and upright, which thin parts made on purpose rarely all
    are: tassels sway and are short, grating bars lie mostly level, a crown's point is short."""
    from mathutils.kdtree import KDTree
    co = vertices(obj)
    size = (co.max(0) - co.min(0)).max()
    radius, narrow = size * NEEDLE_REACH, size * NEEDLE_WIDTH
    tree = KDTree(len(co))
    for i, p in enumerate(co):
        tree.insert((p[0], p[1], p[2] * NEEDLE_FLATTEN), i)  # neighbors come from a thin slice
    tree.balance()
    thin = np.zeros(len(co), dtype=bool)
    for i, p in enumerate(co):
        near = co[[index for _, index, _ in tree.find_range((p[0], p[1], p[2] * NEEDLE_FLATTEN),
                                                            radius)]]
        thin[i] = (near[:, :2].max(0) - near[:, :2].min(0)).max() < narrow

    bm = bmesh.new()
    bm.from_mesh(obj.data)
    bm.verts.ensure_lookup_table()
    seen, doomed = set(), []
    for start in (v for v in bm.verts if thin[v.index]):
        if start.index in seen:
            continue
        run, stack = [], [start]
        seen.add(start.index)
        while stack:
            v = stack.pop()
            run.append(v)
            for edge in v.link_edges:
                other = edge.other_vert(v)
                if thin[other.index] and other.index not in seen:
                    seen.add(other.index)
                    stack.append(other)
        if is_needle(np.array([v.co for v in run]), size, narrow):
            doomed += run
    bmesh.ops.delete(bm, geom=doomed, context="VERTS")
    bm.to_mesh(obj.data)
    bm.free()
    print("[fit] dropped %d needle vertices" % len(doomed))


def drop_slivers(obj):
    """Remove loose parts that are needles, sheets or specks, and give the mesh back whole."""
    select_only(obj)
    bpy.ops.object.mode_set(mode="EDIT")
    bpy.ops.mesh.select_all(action="SELECT")
    bpy.ops.mesh.separate(type="LOOSE")
    bpy.ops.object.mode_set(mode="OBJECT")
    pieces = list(bpy.context.selected_objects)
    kept = []
    for piece in pieces:
        co = vertices(piece)
        thin, middle, long = np.sort(co.max(0) - co.min(0))
        sheet = thin < SLIVER_THICKNESS and long > SLIVER_ASPECT * thin
        needle = long > NEEDLE_ASPECT * middle
        if sheet or needle or len(piece.data.polygons) < SPECK_FACES:
            bpy.data.objects.remove(piece)
        else:
            kept.append(piece)
            print("[fit] kept a part of %d faces, %.3f x %.3f x %.3f" % (
                len(piece.data.polygons), thin, middle, long))
    print("[fit] kept %d of %d loose parts" % (len(kept), len(pieces)))
    select_only(*kept)
    if len(kept) > 1:
        bpy.ops.object.join()
    whole = bpy.context.view_layer.objects.active
    whole.name = "high"
    return whole


def width_at(points, z, band):
    """Side to side width, and center, of the points within band of a height, or None if too few
    are there. The extremes are left out, so a stray point can't widen it."""
    near = points[np.abs(points[:, 2] - z) < band]
    if len(near) < SLICE_POINTS:
        return None
    left, right = np.percentile(near[:, 0], [1, 99])
    lo, hi = np.percentile(near, [1, 99], axis=0)
    return right - left, (lo + hi) / 2


def inner_width_at(points, z, band):
    """Side to side width, and center, of the innermost ring of the points within band of a
    height: the points within INNER_RING of the least distance from the slice's middle at which
    they go all the way round. That is the wall a head goes in, without a brim turned up around
    it as a tricorn's is. Falls back to width_at where there is no such ring."""
    near = points[np.abs(points[:, 2] - z) < band]
    if len(near) < SLICE_POINTS:
        return None
    lo, hi = np.percentile(near, [1, 99], axis=0)
    middle = (lo + hi) / 2
    offset = near[:, :2] - middle[:2]
    radius = np.linalg.norm(offset, axis=1)
    sector = ((np.arctan2(offset[:, 1], offset[:, 0]) + np.pi) / (2 * np.pi)
              * RING_SECTORS).astype(int) % RING_SECTORS
    ring = None
    for reach in np.percentile(radius, np.arange(2, 101, 2)):
        within = radius <= reach * INNER_RING
        if len(np.unique(sector[within])) >= RING_COVER * RING_SECTORS:
            ring = near[within]
            break
    if ring is None or len(ring) < SLICE_POINTS:
        return width_at(points, z, band)
    left, right = np.percentile(ring[:, 0], [1, 99])
    lo, hi = np.percentile(ring, [1, 99], axis=0)
    return right - left, (lo + hi) / 2


def section(obj, z):
    """Where an object's edges cross a height, as points; works on meshes with few vertices."""
    co = vertices(obj)
    count = len(obj.data.edges)
    ends = np.empty(count * 2, dtype=np.int64)
    obj.data.edges.foreach_get("vertices", ends)
    a, b = co[ends[0::2]], co[ends[1::2]]
    crossing = (a[:, 2] - z) * (b[:, 2] - z) <= 0
    a, b = a[crossing], b[crossing]
    dz = b[:, 2] - a[:, 2]
    t = np.where(np.abs(dz) > 1e-9, (z - a[:, 2]) / np.where(dz == 0, 1, dz), 0.5)
    return a + (b - a) * t[:, None]


def measure_crown(points, low, height):
    """The crown of headwear: the band just above the brim, where the head goes. The brim is the
    widest slice of the lower part (the bottom edge of a brimless hat); the crown's width is the
    median across the band above it, so a stray drooping edge can't decide it. Gives the width,
    the center, and the height below which lies the brim."""
    band = height / CROWN_SLICES
    slices = []
    inner = {}
    for k in range(CROWN_SLICES):
        z = low + band * (k + 0.5)
        found = width_at(points, z, band / 2)
        if found is not None:
            slices.append(found + (z,))
            inner[z] = inner_width_at(points, z, band / 2)
    lower = [s for s in slices if s[2] < low + height * BRIM_REGION]
    brim_z = max(lower, key=lambda s: s[0])[2]
    above = [s for s in slices
             if brim_z + height * CROWN_BAND[0] <= s[2] <= brim_z + height * CROWN_BAND[1]]
    if not above:
        above = [s for s in slices if s[2] >= brim_z]
    # The crown is the wall the head goes in, inside any brim turned up around it
    width = float(np.median([inner[s[2]][0] for s in above]))
    center = np.mean([inner[s[2]][1] for s in above], axis=0)
    return width, center, brim_z + height * CROWN_BAND[0]


def place_bottom_crown(high, mannequin, armature, rule):
    """Size and place headwear: bottom above a bone, crown a little wider than the head. A hat too
    shallow to cover the top of the head from there grows until it does, as caps and sun hats
    are wider than the head; sitting lower would only drop its top further."""
    bones = armature.data.bones
    brow = (armature.matrix_world @ bones[rule["bottomAbove"]].head_local).z
    head = next((obj for obj in mannequin if "head" in obj.name.lower()), None)
    if head is None:
        raise SystemExit("The mannequin has no head mesh among %s" % [o.name for o in mannequin])
    head_top = vertices(head)[:, 2].max()

    points = vertices(high)
    low, high_z = points[:, 2].min(), points[:, 2].max()
    crown_width, crown_center, crown_z = measure_crown(points, low, high_z - low)

    bottom = brow + rule["bottomOffset"]
    ring = section(head, bottom)
    if len(ring) < 3:
        raise SystemExit("The mannequin's head doesn't reach %.3f m" % bottom)
    head_width = ring[:, 0].max() - ring[:, 0].min()
    head_center = (ring.min(0) + ring.max(0)) / 2
    scale = head_width * rule["clearance"] / crown_width
    covering = (head_top + rule["topClearance"] - bottom) / (high_z - low)
    if covering > scale:
        print("[fit] too shallow at %.3f, grown to cover the head" % scale)
        scale = covering
    # A brief can nudge the size after review
    scale *= rule.get("scale", 1.0)
    print("[fit] head %.3f m wide at %.3f m, crown %.3f, scale %.3f" % (
        head_width, bottom, crown_width, scale))

    high.scale = (scale, scale, scale)
    high.location = (head_center[0] - crown_center[0] * scale,
                     head_center[1] - crown_center[1] * scale,
                     bottom - low * scale)
    select_only(high)
    bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)
    pull_in_brim(high, head_center, crown_width * scale / 2, bottom + (crown_z - low) * scale,
                 head_width * rule["maxWidth"] / 2)


def mirror_x(obj):
    """Mirror a mesh across the body's middle, keeping its faces turned out: applying a negative
    scale turns its faces back itself (reversing them again, as this once did, left mirrored
    sides inside out, their baked normals shading them dark)."""
    obj.scale = (-1, 1, 1)
    select_only(obj)
    bpy.ops.object.transform_apply(location=False, rotation=False, scale=True)


def picture_outline(path):
    """Which cells of a TURN_GRID grid the object in a picture covers: pixels whose color is
    PICTURE_CONTRAST from the border's (generated pictures have plain, often graded, grounds),
    cropped to the object and centered in a square, top row first."""
    image = bpy.data.images.load(os.path.abspath(path))
    width, height = image.size
    pixels = np.empty(width * height * 4, dtype=np.float32)
    image.pixels.foreach_get(pixels)
    rgb = np.flipud(pixels.reshape(height, width, 4)[..., :3]) * 255
    border = np.concatenate([rgb[0], rgb[-1], rgb[:, 0], rgb[:, -1]])
    ground = np.median(border, axis=0)
    shown = np.abs(rgb - ground).sum(-1) > PICTURE_CONTRAST
    rows, columns = np.nonzero(shown)
    if len(rows) == 0:
        return None
    return square_outline(columns.astype(float), rows.astype(float))


def square_outline(x, y):
    """Points (x right, y down) on a TURN_GRID grid, scaled so their larger span fills it and
    centered, grown a cell so scattered points cover their outline."""
    low_x, high_x = np.percentile(x, [1, 99])
    low_y, high_y = np.percentile(y, [1, 99])
    size = max(high_x - low_x, high_y - low_y, 1e-9)
    column = ((x - (low_x + high_x) / 2) / size + 0.5) * (TURN_GRID - 1)
    row = ((y - (low_y + high_y) / 2) / size + 0.5) * (TURN_GRID - 1)
    inside = (column >= 0) & (column < TURN_GRID) & (row >= 0) & (row < TURN_GRID)
    cells = np.zeros((TURN_GRID, TURN_GRID), dtype=bool)
    cells[row[inside].astype(int), column[inside].astype(int)] = True
    grown = cells.copy()
    grown[1:] |= cells[:-1]
    grown[:-1] |= cells[1:]
    grown[:, 1:] |= cells[:, :-1]
    grown[:, :-1] |= cells[:, 1:]
    return grown


def face_as_pictured(high, picture):
    """Turn a generated mesh about the vertical so it faces -Y as its picture showed it: TRELLIS
    keeps a picture's up but turns the object freely about it, so each of TURNS turns is seen
    from the front and the one whose outline best overlaps the picture's is kept, the smallest
    turn among near ties. A picture seen from an angle gives that angle, so pictures should be
    straight on. Gives the turn in degrees and its overlap, or None if the picture shows
    nothing."""
    wanted = picture_outline(picture)
    if wanted is None:
        return None
    points = vertices(high)
    points = points[:: max(1, len(points) // 20000)]
    middle = points.mean(0)
    overlaps = []
    for k in range(TURNS):
        angle = 2 * math.pi * k / TURNS
        c, s = math.cos(angle), math.sin(angle)
        x = (points[:, 0] - middle[0]) * c - (points[:, 1] - middle[1]) * s
        # Seen from -Y: x to the right, up the picture's rows run down
        outline = square_outline(x, -(points[:, 2] - middle[2]))
        overlap = (outline & wanted).sum() / max((outline | wanted).sum(), 1)
        overlaps.append((float(overlap), angle))
    unturned = overlaps[0][0]
    most = max(overlap for overlap, _ in overlaps)
    best = min((pair for pair in overlaps if pair[0] >= most - TURN_TOLERANCE),
               key=lambda pair: min(pair[1], 2 * math.pi - pair[1]))
    high.matrix_world = Matrix.Rotation(best[1], 4, "Z") @ high.matrix_world
    select_only(high)
    bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)
    print("[fit] turned %.0f degrees to face as pictured, overlap %.3f (best %.3f, unturned %.3f)"
          % (math.degrees(best[1]), best[0], most, unturned))
    return round(math.degrees(best[1])), round(best[0], 3)


def turn_by_rule(high, rule):
    """Turn a generated mesh about the vertical by the rule's "turn" (degrees, counterclockwise seen
    from above), for one whose picture showed it from an angle."""
    if not rule.get("turn"):
        return
    high.matrix_world = Matrix.Rotation(math.radians(rule["turn"]), 4, "Z") @ high.matrix_world
    select_only(high)
    bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)
    print("[fit] turned %g degrees more by its rule" % rule["turn"])


def side_direction(rule, armature, bone, key="side"):
    """Which way, in Blender's space (the mannequin faces -Y), an accessory sits from the body,
    and which way is up for it. The rule's "side" (or another key naming a side) is back, front
    or up, or "out": along the socket bone, which points out of its limb, with up along the limb
    toward its root, so something on a sloping arm sits square on it, but never down: a socket
    on the side of the hips points out of the hips bone, whose root is below it."""
    if rule[key] == "out":
        socket = armature.data.bones[bone]
        direction = (armature.matrix_world.to_3x3() @ (socket.tail_local - socket.head_local))
        direction.normalize()
        limb = socket.parent
        up = armature.matrix_world.to_3x3() @ (limb.head_local - limb.tail_local)
        if up.z < 0:
            up = -up
    else:
        direction = Vector(SIDES[rule[key]])
        up = Vector((0, 0, 1)) if abs(direction.z) < 0.5 else Vector((0, 1, 0))
    up = (up - direction * up.dot(direction)).normalized()
    return direction, up


def measure(mannequin, spec, socket_head):
    """A body measurement for sizing, like "torso.width": the named slot's mesh (a slot ending
    in ".?" takes the socket's side), and what of it: width (side to side) or depth (front to
    back) where it crosses the socket's height, height (its whole span up and down), length
    (its span along its longest axis) or girth (twice its median distance from that axis)."""
    slot, what = spec.rsplit(".", 1)
    if slot.endswith(".?"):
        slot = slot[:-1] + ("L" if socket_head.x >= 0 else "R")
    obj = next((o for o in mannequin if o.name == "mannequin_" + slot), None)
    if obj is None:
        raise SystemExit("The mannequin has no slot mesh for " + slot)
    points = vertices(obj)
    if what in ("width", "depth"):
        ring = section(obj, socket_head.z)
        if len(ring) < 3:
            ring = points
        axis = 0 if what == "width" else 1
        return float(ring[:, axis].max() - ring[:, axis].min())
    if what == "height":
        return float(points[:, 2].max() - points[:, 2].min())
    center = points.mean(0)
    _, _, rows = np.linalg.svd(points - center, full_matrices=False)
    along = (points - center) @ rows[0]
    if what == "length":
        return float(along.max() - along.min())
    if what == "girth":
        apart = (points - center) - np.outer(along, rows[0])
        return float(2 * np.median(np.linalg.norm(apart, axis=1)))
    raise SystemExit("Measurements are width, depth, height, length or girth, not " + what)


def body_tree(mannequin):
    """The mannequin's skin as one BVH tree, for casting onto its surface."""
    points, faces = [], []
    start = 0
    for obj in mannequin:
        co = vertices(obj)
        for polygon in obj.data.polygons:
            ids = list(polygon.vertices)
            faces += [(ids[0] + start, ids[k] + start, ids[k + 1] + start)
                      for k in range(1, len(ids) - 1)]
        points.append(co)
        start += len(co)
    return BVHTree.FromPolygons([tuple(p) for p in np.concatenate(points)], faces)


def place_against_body(high, mannequin, armature, bone, rule):
    """Size and place an accessory against the body beside a socket: turned so its outer face,
    the one the picture showed (toward -Y), looks along the rule's "faces" (its side by default),
    as horns pictured from the front keep looking forward; sized so one of its spans is a share
    of a body measurement; scaled down whole if any span passes its limit; and moved in along the
    rule's side until its inner face rests "gap" off the body's surface beside the socket,
    centered on the socket the other two ways. Gives a report of what was done."""
    head = armature.matrix_world @ armature.data.bones[bone].head_local
    # A socket that sits a little off where its accessories belong, like a belt socket below the
    # belt, can be moved for them
    offset = Vector(rule.get("offset", (0, 0, 0)))
    if head.x < 0:
        # Given for the left side; the right's is its mirror
        offset.x = -offset.x
    head = head + offset
    direction, up = side_direction(rule, armature, bone, "faces" if "faces" in rule else "side")
    # The way it is moved onto the body, which is the way it faces unless the rule says otherwise
    drop = np.array(side_direction(rule, armature, bone)[0])
    across = up.cross(direction).normalized()
    # The outer face looks toward -Y and its top toward +Z; turn them to the side and up
    turn = Matrix((across, -direction, up)).transposed().to_4x4()
    high.matrix_world = turn @ high.matrix_world
    select_only(high)
    bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)

    # Its spans along its own axes: across, up and out from the body
    axes = {"across": np.array(across), "up": np.array(up), "depth": np.array(direction)}
    points = vertices(high)

    def span(axis):
        low, high_end = np.percentile(points @ axes[axis], SPAN_PERCENTILES)
        return float(high_end - low)

    wanted = rule["size"]
    scale = (measure(mannequin, wanted["of"], head) * wanted["share"]
             / max(span(wanted["axis"]), 1e-6))
    scale *= rule.get("scale", 1.0)
    limited = 1.0
    for limit in rule.get("maxSize", []):
        most = measure(mannequin, limit["of"], head) * limit["share"]
        limited = min(limited, most / max(span(limit["axis"]) * scale, 1e-6))
    scale *= limited
    spans = {axis: round(span(axis) * scale, 4) for axis in axes}
    high.scale = (scale, scale, scale)
    select_only(high)
    bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)

    # The body's surface beside the socket: the first hit coming in from outside along the side
    tree = body_tree(mannequin)
    hit, _, _, _ = tree.ray_cast(head + Vector(drop.tolist()) * 2.0, Vector((-drop).tolist()))
    surface = hit if hit is not None else head

    # Across and up it centers on the socket, and starts well out from the surface
    points = vertices(high)
    low, high_end = np.percentile(points, SPAN_PERCENTILES, axis=0)
    move = np.array(head) - (low + high_end) / 2
    move -= drop * float(move @ drop)
    inner = float(np.percentile(points @ drop, SPAN_PERCENTILES[0]))
    start = float(np.array(surface) @ drop) + DROP_START
    move += drop * (start - inner)
    points = points + move
    # Then it moves in along the side until the body is the gap away from all but a few of its
    # points, so it rests on the body's curve rather than on its one innermost point
    inward = Vector((-drop).tolist())
    # Only the outer "contact" share of its depth rests on the body, so the sides of something
    # that wraps around, like a mask, can pass beside the head instead of holding it off
    depth = points @ drop
    low, high_end = np.percentile(depth, SPAN_PERCENTILES)
    resting = points[depth >= high_end - rule.get("contact", 1.0) * (high_end - low)]
    reach = []
    for point in resting[:: max(1, len(resting) // 4000)]:
        found, _, _, distance = tree.ray_cast(Vector(point.tolist()), inward)
        if found is not None:
            reach.append(distance)
    gap = rule.get("gap", 0.0)
    travel = (float(np.percentile(reach, CONTACT_PERCENTILE)) if reach else DROP_START) - gap
    move -= drop * travel
    high.location = Vector(move.tolist())
    select_only(high)
    bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)
    report = {"scale": round(scale, 4), "limited": round(limited, 3), "spans": spans,
              "surface": [round(v, 4) for v in surface], "hit": hit is not None}
    print("[fit] against the body:", json.dumps(report))
    return report


# The around fit (a bracer slid onto the forearm): its hole is looked for at this many heights
# along its up axis, between these shares of its height, with this many rays out from its middle
# at each; a height holds a hole if at least HOLE_SHARE of the rays meet a wall facing back
# toward the middle, and the mesh has one if HOLE_SHARE of the heights do
HOLE_HEIGHTS = 9
HOLE_SPAN = (0.15, 0.85)
HOLE_RAYS = 16
HOLE_SHARE = 0.6
# The limb's skin is measured by rays cast out from its bone in this many directions, up to
# LIMB_REACH meters: the mannequin is low poly, its forearm a ring of vertices at each end
LIMB_RAYS = 16
LIMB_REACH = 0.12
# Rays reaching further than this times the median are taken to have slipped out of the limb
LIMB_SLIP = 1.5


def hole_profile(high):
    """A tube's hole along its up axis (Z, as pictured): rays cast out from the middle of its
    outline at heights along it (see HOLE_HEIGHTS) meet its inner wall. Gives the middle (x, y),
    and for each height checked, its height and the nearest wall's distance from the middle, or
    None if the mesh has no hole through it, like a solid gadget strapped on."""
    points = vertices(high)
    lowest, highest = np.percentile(points, SPAN_PERCENTILES, axis=0)
    middle = (lowest[:2] + highest[:2]) / 2
    faces = [tuple(p.vertices) for p in high.data.polygons]
    tree = BVHTree.FromPolygons([tuple(p) for p in points], faces)
    reach = float(np.max(highest - lowest)) * 2
    heights = lowest[2] + np.linspace(*HOLE_SPAN, HOLE_HEIGHTS) * (highest[2] - lowest[2])
    walls, holding = [], 0
    for z in heights:
        origin = Vector((float(middle[0]), float(middle[1]), float(z)))
        inner = []
        for k in range(HOLE_RAYS):
            angle = 2 * math.pi * k / HOLE_RAYS
            way = Vector((math.cos(angle), math.sin(angle), 0.0))
            hit, normal, _, distance = tree.ray_cast(origin, way, reach)
            if hit is not None and normal.dot(way) < 0:
                inner.append(distance)
        if len(inner) >= HOLE_SHARE * HOLE_RAYS:
            holding += 1
            walls.append((float(z), float(min(inner))))
    if holding < HOLE_SHARE * HOLE_HEIGHTS:
        return None
    return middle, walls


def place_around_limb(high, mannequin, armature, bone, rule):
    """Slide a tube, like a bracer, onto the limb its socket is on: turned so its hole runs along
    the limb with its top (as pictured) toward the limb's root and its front (the side the
    picture showed) looking along the socket, sized so the hole holds the limb's skin with
    "clearance" to spare (a share of the skin's reach from the bone) wherever it covers it between the
    limb's ends,
    centered on the bone, its middle across from the socket. Gives a report, or None if the mesh
    has no hole through it, for the surface fit instead."""
    profile = hole_profile(high)
    if profile is None:
        return None
    middle, walls = profile
    socket = armature.data.bones[bone]
    limb = socket.parent
    world = armature.matrix_world
    root = np.array(world @ limb.head_local)
    # Imported bones' tails are guesses; the next bone down the limb starts where it ends, the
    # child furthest from its head (its girth and muscle bones start at its head)
    child = max(limb.children, key=lambda b: (b.head_local - limb.head_local).length,
                default=None)
    end = np.array(world @ (child.head_local if child is not None else limb.tail_local))
    along = (end - root) / np.linalg.norm(end - root)
    head = np.array(world @ socket.head_local)
    direction, up = side_direction({"side": "out"}, armature, bone)
    across = up.cross(direction).normalized()
    # The hole's middle onto the origin first, so turning keeps it on the axis
    high.location = (-float(middle[0]), -float(middle[1]), 0.0)
    select_only(high)
    bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)
    points = vertices(high)
    low, top = (float(v) for v in np.percentile(points[:, 2], SPAN_PERCENTILES))
    center_z = (low + top) / 2
    turn = Matrix((across, -direction, up)).transposed().to_4x4()

    # The skin round the bone, as its furthest reach from the bone at a distance along it
    tree = body_tree(mannequin)
    socket_along = float((head - root) @ along)
    side = np.cross(along, (0.0, 0.0, 1.0))
    side = side / np.linalg.norm(side) if np.linalg.norm(side) > 1e-6 else np.array((1.0, 0, 0))
    other = np.cross(along, side)

    def reach_at(where):
        origin = Vector((root + along * where).tolist())
        found = []
        for k in range(LIMB_RAYS):
            angle = 2 * math.pi * k / LIMB_RAYS
            way = Vector((side * math.cos(angle) + other * math.sin(angle)).tolist())
            hit = tree.ray_cast(origin, way, LIMB_REACH)
            if hit[0] is not None:
                found.append(hit[3])
        if not found:
            return 0.0
        # A ray slipping out between two slots' meshes, at the wrist, meets the hand or the hip
        found = np.array(found)
        return float(found[found <= LIMB_SLIP * np.median(found)].max())

    clearance = rule.get("clearance", 1.1)

    length = float(np.linalg.norm(end - root))

    def holds(scale):
        # The tube's height z lies (z - center_z) * scale toward the root from the socket. Past
        # the limb's ends, over the elbow or the hand, it needn't hold the skin: growing it to
        # hold the upper arm only made it longer, reaching further up
        for z, wall in walls:
            where = socket_along - (z - center_z) * scale
            if not 0 <= where <= length:
                continue
            if wall * scale < reach_at(where) * clearance:
                return False
        return True

    small, large = 0.01, 1.0
    while not holds(large):
        large *= 2
        if large > 64:
            raise SystemExit("No size of the tube holds the limb")
    for _ in range(30):
        mid = (small + large) / 2
        small, large = (small, mid) if holds(mid) else (mid, large)
    scale = large * rule.get("scale", 1.0)
    high.matrix_world = (Matrix.Translation(Vector(head.tolist())) @ turn @ Matrix.Scale(scale, 4)
                         @ Matrix.Translation(Vector((0.0, 0.0, -center_z))))
    select_only(high)
    bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)
    # Onto the bone: the socket sits on the skin, the tube's axis on the bone across from it
    on_bone = root + along * socket_along
    shift = on_bone - head
    high.location = Vector(shift.tolist())
    select_only(high)
    bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)
    placed = vertices(high)
    report = {"fit": "around", "scale": round(scale, 4),
              "length": round(float(np.ptp(placed @ along)), 4),
              "hole": round(min(wall for _, wall in walls) * scale, 4),
              "limb_reach": round(reach_at(socket_along), 4)}
    print("[fit] around the limb:", json.dumps(report))
    return report


def pull_in_brim(obj, center, crown, top, limit):
    """Pull the brim, what lies below the crown's narrowest height and outside it, toward the
    crown, so it reaches at most limit from the center. Image models draw brims far wider than
    they are worn, and shrinking the whole hat instead would leave the crown too small."""
    co = np.empty(len(obj.data.vertices) * 3)
    obj.data.vertices.foreach_get("co", co)
    co = co.reshape(-1, 3)
    offset = co[:, :2] - center[:2]
    radius = np.linalg.norm(offset, axis=1)
    brim = co[:, 2] < top
    widest = radius[brim].max() if brim.any() else 0
    if widest <= limit:
        return
    outside = brim & (radius > crown)
    pulled = crown + (radius[outside] - crown) * (limit - crown) / (widest - crown)
    co[outside, :2] = center[:2] + offset[outside] * (pulled / radius[outside])[:, None]
    obj.data.vertices.foreach_set("co", co.ravel())
    obj.data.update()
    print("[fit] pulled the brim in from %.3f m to %.3f m across" % (widest * 2, limit * 2))


# A helmet's cavity is found with rays cast out from its vertical axis, in this many directions
CAVITY_DIRECTIONS = 16
# How far apart, in meters on the head, the heights its cavity is checked at are, and how far
# below the top of the head the first is (the very top is a point on both)
CAVITY_STEP = 0.005
CAVITY_START = 0.01
# Rays cast up into the helmet from below must first meet its inside this far up its height, as a
# share, or they met the bottom of a solid mesh rather than the inside of a hollow one
CAVITY_LEAST_TOP = 0.5
# The cavity's top is the median of rays cast up from this many points on a ring round the axis,
# this share of the helmet's half width out: one up the axis itself went into a hollow knob on top
# of a kettle helm, and the head was made to fit inside the knob
CAVITY_TOP_RAYS = 8
CAVITY_TOP_RING = 0.35


def cavity_profile(high):
    """A helmet's inside: rays cast up from below, round its vertical axis, meet the top of its
    cavity, and rays cast out from the axis in CAVITY_DIRECTIONS directions at each height meet
    its inner wall. Gives the axis (x, y), the cavity top's height, and a function giving the wall's
    distance from the axis in each direction at a depth below that top (infinite where a ray
    leaves through an opening, like a visor or the neck), or None for a solid mesh. Rays that
    find no cavity top from below are cast again from its middle height, as a hood's cloth draped
    under its opening stops them."""
    points = vertices(high)
    low, top = points[:, 2].min(), points[:, 2].max()
    lowest, highest = np.percentile(points, SPAN_PERCENTILES, axis=0)
    axis = (lowest[:2] + highest[:2]) / 2
    faces = [tuple(p.vertices) for p in high.data.polygons]
    tree = BVHTree.FromPolygons([tuple(p) for p in points], faces)
    ring = CAVITY_TOP_RING * float(np.min(highest[:2] - lowest[:2])) / 2
    # From below first; a hood's cloth draped round under its opening stops those, so then from
    # its middle height, inside the opening
    for start_z in (float(low) - 0.01, float(low + top) / 2):
        tops = []
        for k in range(CAVITY_TOP_RAYS):
            angle = 2 * math.pi * k / CAVITY_TOP_RAYS
            start = Vector((float(axis[0]) + ring * math.cos(angle),
                            float(axis[1]) + ring * math.sin(angle), start_z))
            hit = tree.ray_cast(start, Vector((0, 0, 1)), float(top) - start_z + 0.02)
            tops.append(hit[0].z if hit[0] is not None else -np.inf)
        inner_top = float(np.median(tops))
        if inner_top >= low + CAVITY_LEAST_TOP * (top - low):
            break
    else:
        return None
    angles = np.linspace(0, 2 * math.pi, CAVITY_DIRECTIONS, endpoint=False)
    directions = np.stack([np.cos(angles), np.sin(angles), np.zeros_like(angles)], axis=1)

    def walls(depth):
        z = inner_top - depth
        origin = Vector((float(axis[0]), float(axis[1]), float(z)))
        found = np.full(CAVITY_DIRECTIONS, np.inf)
        if z <= low:
            return found
        for i, d in enumerate(directions):
            wall = tree.ray_cast(origin, Vector(d.tolist()), float(top - low) * 4)
            if wall[0] is not None:
                found[i] = wall[3]
        return found

    return axis, inner_top, directions, walls


# A closed helmet's eye slits: the first run of heights, going down from its cavity's top, where
# rays out of its front, within SLIT_FAN degrees of straight ahead, mostly (SLIT_OPEN of them)
# leave through an opening, looked for in SLIT_STEPS steps down its cavity
SLIT_FAN = 30
SLIT_OPEN = 0.5
SLIT_STEPS = 120


def slit_depth(directions, walls, depth_range):
    """How far below a helmet's cavity top the middle of its eye slits is, in its own units, or
    None if no opening shows from its front (see SLIT_FAN). Front is -Y."""
    front = np.degrees(np.arctan2(directions[:, 1], directions[:, 0]))
    ahead = np.abs(((front + 90) + 180) % 360 - 180) <= SLIT_FAN
    run = []
    for depth in np.linspace(0, depth_range, SLIT_STEPS)[1:]:
        is_open = np.mean(np.isinf(walls(depth)[ahead])) >= SLIT_OPEN
        if is_open:
            run.append(depth)
        elif run:
            break
    return float(np.mean(run)) if run else None


# How much a closed helmet's width and depth may differ from its height's scale, either way: more,
# and rivets and slits stretch into ovals; how far it may slide front to back to clear the nose and
# the back of the skull; and how many sizes and slides are tried
STRETCH = 1.34
SLIDE = 0.03
ACROSS_STEPS = 25
SLIDE_STEPS = 13


def fit_across(head, head_top, center, walls, directions, top_gap, height_scale, clearance,
               stretch):
    """The width and depth scales and front-to-back slide at which a helmet, its height scale
    already set, holds the head at every depth it covers: each finite wall point, scaled and slid,
    as far from the head's middle as the head reaches that way times clearance (openings, like a
    visor, don't count, so the face may show through them). The smallest width times depth among
    sizes within stretch of the height's scale either way, or None if none holds."""
    rings = []
    for d in np.arange(CAVITY_START, head_top - float(vertices(head)[:, 2].min()), CAVITY_STEP):
        ring = section(head, head_top - d)
        if len(ring) < 3:
            continue
        wall = walls((d + top_gap) / height_scale)
        finite = np.isfinite(wall)
        if finite.any():
            rings.append((ring[:, :2] - center,
                          directions[finite, :2] * wall[finite, None]))
    if not rings:
        return None

    def holds(sx, sy, dy):
        for ring, points in rings:
            placed = points * (sx, sy) + (0, dy)
            far = np.linalg.norm(placed, axis=1)
            ways = placed / np.maximum(far, 1e-9)[:, None]
            reach = np.max(ring @ ways.T, axis=0)
            if np.any(far < reach * clearance):
                return False
        return True

    least, most = height_scale / stretch, height_scale * stretch
    best = None
    for dy in np.linspace(-SLIDE, SLIDE, SLIDE_STEPS):
        for sx in np.linspace(least, most, ACROSS_STEPS):
            if not holds(sx, most, dy):
                continue
            low, high = least, most
            if holds(sx, low, dy):
                high = low
            else:
                for _ in range(16):
                    middle = (low + high) / 2
                    low, high = (low, middle) if holds(sx, middle, dy) else (middle, high)
            if best is None or sx * high < best[0] * best[1]:
                best = (float(sx), float(high), float(dy))
    return best


def skull_reach(head, z, center, directions):
    """How far the head reaches from a center point in each direction at a height, or None if
    the head doesn't reach that height."""
    ring = section(head, z)
    if len(ring) < 3:
        return None
    offsets = ring[:, :2] - center
    return np.max(offsets @ directions[:, :2].T, axis=0)


def place_enclose_cavity(high, mannequin, armature, rule):
    """Size and place a helmet by its inside, as a head goes into it: the smallest size at which
    its cavity holds the head at every height it covers, each way round with "cavityClearance" to
    spare, its cavity's top "topClearance" over the head's. Heights below its opening don't count,
    so it ends where its shape does; checking only down to the brow left a kettle helm's dome over
    the ears, which poked through it. Brims,
    crests, knobs and the shell's thickness don't count, and a helmet reaches as far down as its
    own shape goes: a kettle helm to about the brow, a great helm to the neck. Gives a report, or
    None if the mesh has no cavity to fit (a solid mesh), for the fit by its outside instead."""
    profile = cavity_profile(high)
    if profile is None:
        return None
    axis, inner_top, directions, walls = profile
    head = next((obj for obj in mannequin if "head" in obj.name.lower()), None)
    if head is None:
        raise SystemExit("The mannequin has no head mesh among %s" % [o.name for o in mannequin])
    skull = vertices(head)
    head_top = float(skull[:, 2].max())
    bones = armature.data.bones
    brow = (armature.matrix_world @ bones[rule["bottomAbove"]].head_local).z
    above = skull[skull[:, 2] >= brow]
    center = (above[:, :2].min(0) + above[:, :2].max(0)) / 2
    depths = np.arange(CAVITY_START, head_top - float(skull[:, 2].min()), CAVITY_STEP)
    reaches = [(d, skull_reach(head, head_top - d, center, directions)) for d in depths]
    reaches = [(d, r) for d, r in reaches if r is not None]
    if rule.get("cavityDownTo"):
        # A closed helmet takes the head's place: only the skull above this bone has to fit in
        # it. Held round the jaw and chin too, where a great helm's face plate narrows, it grew
        # until it rested on the shoulders with its eye slits at the mouth
        lowest = (armature.matrix_world @ bones[rule["cavityDownTo"]].head_local).z
        reaches = [(d, r) for d, r in reaches if head_top - d >= lowest]
    clearance = rule.get("cavityClearance", 1.05)
    top_gap = rule["topClearance"]

    def holds(scale):
        # The head's depth d below its top is d + top_gap below the cavity's top
        for d, reach in reaches:
            wall = walls((d + top_gap) / scale) * scale
            if np.any(wall < reach * clearance):
                return False
        return True

    small, large = 0.05, 1.0
    while not holds(large) and large <= 64:
        large *= 2
    if large > 64:
        if not rule.get("eyesAt"):
            raise SystemExit("No size of the helmet holds the head")
        # A closed helmet is sized by its eye slits; an even size is only reported
        held = None
    else:
        for _ in range(30):
            middle = (small + large) / 2
            small, large = (small, middle) if holds(middle) else (middle, large)
        held = large
    across = None
    if rule.get("eyesAt"):
        # A closed helmet's eye slits go at the eyes, its inside's top over the crown, which sets
        # its height; its width and depth are then the least that hold the head, nose and chin
        # too. Sized evenly to hold the head, a great helm with a long face plate rested on the
        # shoulders with its slits at the mouth; sized evenly by its slits, the face poked out
        eyes = (armature.matrix_world @ bones[rule["eyesAt"]].head_local).z
        slits = slit_depth(directions, walls, (inner_top - float(vertices(high)[:, 2].min())) * 0.8)
        if slits is None:
            raise SystemExit("No eye slits found down the closed helmet's front")
        large = (head_top + top_gap - eyes) / slits
        across = fit_across(head, head_top, center, walls, directions, top_gap, large,
                            clearance, rule.get("stretch", STRETCH))
        print("[fit] eye slits %.3f below the cavity top; height scale %.4f, %s to hold the "
              "skull evenly; width, depth, slide: %s" % (slits, large, held, across))
        if across is None:
            raise SystemExit("The closed helmet can't hold the head with its eye slits at the eyes "
                             "without stretching more than %.2f times either way across"
                             % rule.get("stretch", STRETCH))
    scale = large * rule.get("scale", 1.0)
    # What held it back: each checked depth's tightest direction, wall over reach
    binding = []
    for d, reach in reaches[::4]:
        wall = walls((d + top_gap) / large) * large
        i = int(np.argmin(wall / (reach * clearance)))
        angle = float(np.degrees(np.arctan2(directions[i][1], directions[i][0])))
        binding.append([round(float(d), 3), round(angle), round(float(wall[i]), 3),
                        round(float(reach[i] * clearance), 3)])
    print("[fit] cavity depth, direction, wall, needed:", json.dumps(binding))
    sx, sy, slide = (scale, scale, 0.0) if across is None else across
    high.scale = (sx, sy, scale)
    high.location = (float(center[0] - axis[0] * sx), float(center[1] + slide - axis[1] * sy),
                     float(head_top + top_gap - inner_top * scale))
    select_only(high)
    bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)
    placed = vertices(high)
    bottom = float(placed[:, 2].min())
    report = {"fit": "cavity", "scale": round(scale, 4),
              **({} if across is None else {"across": [round(sx, 4), round(sy, 4)],
                                            "slide": round(slide, 4)}),
              "width": round(float(np.ptp(placed[:, 0])), 4),
              "height": round(float(np.ptp(placed[:, 2])), 4),
              "below_brow": round(brow - bottom, 4)}
    if bottom > brow:
        print("[fit] warning: the helmet ends %.3f m above the brow" % (bottom - brow))
    print("[fit] round the head by its inside:", json.dumps(report))
    return report


def place_enclose(high, mannequin, armature, rule):
    """Size and place a helmet round the head: centered on the head across and front to back,
    as wide and deep as the head (from the rule's bottom up) times "clearance", its top
    "topClearance" over the head's, and reaching down at least to "bottomOffset" from the
    "bottomAbove" bone. Gives a report of what was done. A hollow helmet is fitted by its inside
    instead (see place_enclose_cavity); this is for a solid mesh with no cavity to fit."""
    cavity = place_enclose_cavity(high, mannequin, armature, rule)
    if cavity is not None:
        return cavity
    print("[fit] no cavity found; fitting the helmet by its outside")
    head = next((obj for obj in mannequin if "head" in obj.name.lower()), None)
    if head is None:
        raise SystemExit("The mannequin has no head mesh among %s" % [o.name for o in mannequin])
    skull = vertices(head)
    bones = armature.data.bones
    bottom = (armature.matrix_world @ bones[rule["bottomAbove"]].head_local).z \
        + rule["bottomOffset"]
    top = float(skull[:, 2].max()) + rule["topClearance"]
    above = skull[skull[:, 2] >= bottom]
    low_end, high_end = above.min(0), above.max(0)
    head_span = high_end - low_end
    head_middle = (low_end + high_end) / 2
    points = vertices(high)
    lowest, highest = np.percentile(points, SPAN_PERCENTILES, axis=0)
    span = highest - lowest
    middle = (lowest + highest) / 2
    scale = max(head_span[0] * rule["clearance"] / max(span[0], 1e-6),
                head_span[1] * rule["clearance"] / max(span[1], 1e-6),
                (top - bottom) / max(span[2], 1e-6))
    scale *= rule.get("scale", 1.0)
    high.scale = (scale, scale, scale)
    high.location = (float(head_middle[0] - middle[0] * scale),
                     float(head_middle[1] - middle[1] * scale),
                     float(top - points[:, 2].max() * scale))
    select_only(high)
    bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)
    report = {"scale": round(scale, 4), "head": [round(float(v), 4) for v in head_span],
              "bottom": round(float(bottom), 4), "top": round(top, 4)}
    print("[fit] round the head:", json.dumps(report))
    return report


def push_out_of_skin(obj, mannequin, gap):
    """Move a mesh out of the body, so armor shows over it: every vertex inside the body, or
    nearer its skin than gap, needs to go straight out to gap from it, and the
    rest of the mesh is carried along, the moves spread over it by PUSH_SPREAD rounds of
    averaging with neighbors, so the piece moves out whole rather than its vertices each snapping
    to the nearest bit of skin and tearing it. That is done PUSH_ROUNDS times, as the carried
    vertices can need moving in turn. Gives how many vertices needed moving at first."""
    skin = skin_surface(mannequin)
    co = vertices(obj)
    edges = np.empty(len(obj.data.edges) * 2, dtype=np.int64)
    obj.data.edges.foreach_get("vertices", edges)
    edges = edges.reshape(-1, 2)
    count = np.zeros(len(co))
    np.add.at(count, edges.ravel(), 1)
    count = np.maximum(count, 1)[:, None]
    first = None
    for _ in range(PUSH_ROUNDS):
        need = clearing(co, skin, gap)
        pinned = np.linalg.norm(need, axis=1) > 0
        if first is None:
            first = int(pinned.sum())
        if not pinned.any():
            break
        field = need.copy()
        for _ in range(PUSH_SPREAD):
            total = np.zeros_like(field)
            np.add.at(total, edges[:, 0], field[edges[:, 1]])
            np.add.at(total, edges[:, 1], field[edges[:, 0]])
            field = np.where(pinned[:, None], need, total / count)
        co = co + field
    inverse = np.array(obj.matrix_world.inverted())
    local = co @ inverse[:3, :3].T + inverse[:3, 3]
    obj.data.vertices.foreach_set("co", local.ravel())
    obj.data.update()
    print("[fit] pushed %d of %d vertices out of the skin to %.3f m, %d left after"
          % (first, len(co), gap, int(pinned.sum()) if pinned.any() else 0))
    return first


def add_mirror(low):
    """Join a mirror of a mesh, across the body's middle, to it: the other hand's or foot's copy,
    sharing its texture."""
    other = low.copy()
    other.data = low.data.copy()
    bpy.context.scene.collection.objects.link(other)
    mirror_x(other)
    select_only(low, other)
    bpy.context.view_layer.objects.active = low
    bpy.ops.object.join()


def rig_skin(low, armature, mannequin, slots):
    """Weight each vertex like the skin it covers: from its SKIN_NEIGHBORS nearest vertices of
    the mannequin's meshes for those slots, nearer ones counting more, keeping the SKIN_BONES
    heaviest bones; then put the mesh on the armature."""
    from mathutils.kdtree import KDTree
    skins = [obj for obj in mannequin if obj.name in {"mannequin_" + s for s in slots}]
    if not skins:
        raise SystemExit("The mannequin has no meshes for %s among %s"
                         % (slots, [o.name for o in mannequin]))
    points, weights = [], []
    for obj in skins:
        names = {group.index: group.name for group in obj.vertex_groups}
        points.append(vertices(obj))
        for vertex in obj.data.vertices:
            weights.append({names[g.group]: g.weight for g in vertex.groups if g.weight > 0})
    points = np.concatenate(points)
    kd = KDTree(len(points))
    for i, point in enumerate(points):
        kd.insert(point.tolist(), i)
    kd.balance()
    groups = {}
    for vertex, point in zip(low.data.vertices, vertices(low)):
        blend = {}
        for _, index, distance in kd.find_n(point.tolist(), SKIN_NEIGHBORS):
            share = 1.0 / max(distance, 1e-4)
            for bone, weight in weights[index].items():
                blend[bone] = blend.get(bone, 0.0) + weight * share
        kept = sorted(blend.items(), key=lambda pair: -pair[1])[:SKIN_BONES]
        total = sum(weight for _, weight in kept)
        for bone, weight in kept:
            if bone not in armature.data.bones:
                continue
            if bone not in groups:
                groups[bone] = low.vertex_groups.new(name=bone)
            groups[bone].add([vertex.index], weight / total, "REPLACE")
    modifier = low.modifiers.new("Armature", "ARMATURE")
    modifier.object = armature
    world = low.matrix_world.copy()
    low.parent = armature
    low.matrix_parent_inverse = armature.matrix_world.inverted()
    low.matrix_world = world
    print("[fit] weighted from the skin of %s: %s" % (", ".join(slots), ", ".join(sorted(groups))))


def cut_inside(obj, skin, depth):
    """Delete an object's faces whose corners are all more than depth inside the body (its skin
    as a bodies.Surface), and the vertices left on no face. Gives how many faces went."""
    inside = nearest(vertices(obj), skin)[1] < -depth
    if not inside.any():
        return 0
    mesh = bmesh.new()
    mesh.from_mesh(obj.data)
    doomed = [f for f in mesh.faces if all(inside[v.index] for v in f.verts)]
    bmesh.ops.delete(mesh, geom=doomed, context="FACES_ONLY")
    bmesh.ops.delete(mesh, geom=[v for v in mesh.verts if not v.link_faces], context="VERTS")
    mesh.to_mesh(obj.data)
    mesh.free()
    return len(doomed)


def low_poly(high, name, triangles, body=None, simplifier=None, java="java"):
    """A closed, reduced, triangulated, unwrapped copy. Generated meshes have open edges and
    overlapping layers that stall reducing and fold it into spikes, and are often hollow, so
    the copy is filled in voxels and remeshed into one closed surface of its outside first (see
    solid.py). Given the body (its skin as a bodies.Surface), what lies deep inside it is cut off
    before reducing (see CUT_DEPTH). It is reduced with Ikala-Graphics' simplifier given its
    classpath (see SimplifyMesh.java), else with Blender's decimation."""
    low = solid.filled_copy(high, name, max(high.dimensions) / REMESH_VOXELS)
    if body is not None:
        faces = len(low.data.polygons)
        cut = cut_inside(low, body, CUT_DEPTH)
        print("[fit] cut %d of %d faces inside the body" % (cut, faces))
    if simplifier:
        from shape_layer import reduce
        reduce(low, triangles, simplifier, java)
    # Collapsing stops short of a low target, so it goes again until close
    for _ in range(0 if simplifier else DECIMATE_PASSES):
        faces = len(low.data.polygons)
        if faces <= triangles * 1.05:
            break
        apply_modifier(low, "DECIMATE", ratio=triangles / faces)
    unwrap(low)
    print("[fit] low poly: %d triangles" % len(low.data.polygons))
    return low


def unwrap(low):
    """Triangulate, shade smooth (so the normal map is baked against the normals the game
    interpolates) and unwrap a low-poly mesh afresh, with no materials."""
    apply_modifier(low, "TRIANGULATE")
    select_only(low)
    bpy.ops.object.shade_smooth()
    low.data.materials.clear()
    while low.data.uv_layers:
        low.data.uv_layers.remove(low.data.uv_layers[0])
    low.data.uv_layers.new(name="UVMap")
    texels.unwrap(low, angle_limit=math.radians(66))


def skin_low(high, mannequin, slots, rule, name):
    """Armor made from the mannequin's own skin rather than the generated mesh, for a glove or
    a boot, which has to follow the hand or foot as it is, fingers spread and all: the skin of
    its slots and of the "extra" ones above them (shell_layer.py's skin_shell), pushed out by the
    rule's gap and onto the generated piece, lined up over it, where that stands off the skin, as
    far as the rule's "reach" (a flared cuff, a fur fold, a pauldron's plates), its faces kept
    the gap across as well as at their corners (shell_layer.py's push_faces), then cut across
    the limb where the piece ends, both ends. With the shell's "near", only the skin that near
    the piece is kept (see keep_near). The skin is split flat (SHELL_MAX_LEVELS) only as
    far as the rule's "triangles" allow. Its colors and detail are baked from the piece as
    usual."""
    shell_rule = rule["shell"]
    covered = shell_slots(slots, shell_rule, mannequin)
    # The skin as it is never sags inside itself, as smooth subdivision does on a calf or a
    # heel; split flat as many times as the triangle budget allows, to follow the piece closer
    low = skin_shell(set(covered), levels=0)
    if shell_rule.get("near"):
        keep_near(low, high, shell_rule["near"])
    triangles = sum(len(p.vertices) - 2 for p in low.data.polygons)
    levels = 0
    while levels < SHELL_MAX_LEVELS and triangles * 4 ** (levels + 1) <= rule["triangles"]:
        levels += 1
    if levels:
        apply_modifier(low, "SUBSURF", levels=levels, subdivision_type="SIMPLE")
    low.name = name
    low.data.name = name
    surface = body_tree(mannequin)
    onto, folds = conform(low, high, surface, rule.get("gap", 0.0), shell_rule.get("reach"))
    # Faces that sag between their corners are pushed out, then any vertex still inside or
    # nearer than the gap, a crease at an ankle or a knuckle, carrying its neighbors along
    sag = push_faces(low, surface, rule.get("gap", 0.0))
    push_out_of_skin(low, mannequin, rule.get("gap", 0.0))
    # Across the limb where the piece ends, at both ends, leaving out stray bits past them
    points = vertices(low)
    piece = vertices(high)
    middle, axis = points.mean(0), np.linalg.svd(points - points.mean(0),
                                                 full_matrices=False)[2][0]
    # Pointing toward the body's middle, as a wrist's or a knee's end does
    body = np.concatenate([vertices(obj) for obj in mannequin]).mean(0)
    if np.linalg.norm(middle + axis - body) > np.linalg.norm(middle - axis - body):
        axis = -axis
    along = (piece - middle) @ axis
    end = float(np.percentile(along, 100 - SHELL_END_PERCENTILE))
    start = float(np.percentile(along, SHELL_END_PERCENTILE))
    mesh = bmesh.new()
    mesh.from_mesh(low.data)
    # A glove or a boot runs to the fingertips or toes: cutting there, across the limb, would clip
    # the tips that lie past the cut, like a toe below an ankle's long axis
    cuts = [(end, axis)] if shell_rule.get("toTip") else [(end, axis), (start, -axis)]
    for at, facing in cuts:
        bmesh.ops.bisect_plane(mesh, geom=mesh.verts[:] + mesh.edges[:] + mesh.faces[:],
                               plane_co=Vector((middle + axis * at).tolist()),
                               plane_no=Vector(facing.tolist()), clear_outer=True)
    mesh.to_mesh(low.data)
    mesh.free()
    unwrap(low)
    print("[fit] skin shell over %s: split %d times, %d triangles, %d vertices onto the piece "
          "(%d faces left folded), sagging faces pushed out up to %.1f mm, cut %.3f m toward "
          "the body and %.3f m away from the middle" % (
              ", ".join(covered), levels, len(low.data.polygons), onto, folds, sag * 1000, end,
              -start))
    return low


def shell_slots(slots, shell_rule, mannequin):
    """The slots a skin shell is made of: the piece's own and its shell's "extra" ones, each on
    the sides the piece's slots are on if the mannequin has it sided (a lowerArm.L), else as
    named (the torso)."""
    names = {obj.name for obj in mannequin}
    sides = sorted({s[-2:] for s in slots if s.endswith((".L", ".R"))}) or [""]
    extras = []
    for extra in shell_rule.get("extra", []):
        sided = [extra + side for side in sides if "mannequin_" + extra + side in names]
        extras += sided or [extra]
    return slots + [extra for extra in extras if extra not in slots]


def keep_near(low, high, near):
    """Keep only the faces of a skin shell whose middles lie within near meters of the
    generated piece, as a pauldron covers the top and outside of the arm, not its inside."""
    piece = BVHTree.FromPolygons([high.matrix_world @ v.co for v in high.data.vertices],
                                 [tuple(p.vertices) for p in high.data.polygons])
    mesh = bmesh.new()
    mesh.from_mesh(low.data)
    mesh.faces.ensure_lookup_table()
    world = low.matrix_world
    kept = {face.index for face in mesh.faces
            if piece.find_nearest(world @ face.calc_center_median(), near)[0] is not None}
    # Closed up: grown by NEAR_CLOSE rings of faces and shrunk back as far, which fills holes
    # where the piece stands further off, as a scooped plate's middle does, and smooths the edge
    neighbors = {face.index: {other.index for edge in face.edges for other in edge.link_faces
                              if other is not face} for face in mesh.faces}
    for _ in range(NEAR_CLOSE):
        kept |= {other for index in kept for other in neighbors[index]}
    for _ in range(NEAR_CLOSE):
        kept = {index for index in kept if neighbors[index] <= kept}
    far = [face for face in mesh.faces if face.index not in kept]
    bmesh.ops.delete(mesh, geom=far, context="FACES")
    mesh.to_mesh(low.data)
    mesh.free()
    low.data.update()
    print("[fit] kept the skin within %.3f m of the piece: %d faces left out"
          % (near, len(far)))


def preview(folder, low, mannequin):
    """Front and side renders around the part, on the mannequin."""
    scene = bpy.context.scene
    scene.render.engine = "BLENDER_WORKBENCH"
    scene.display.shading.light = "STUDIO"
    scene.display.shading.color_type = "TEXTURE"
    scene.render.resolution_x = scene.render.resolution_y = 512
    scene.world = bpy.data.worlds.new("preview")
    scene.world.color = (0.8, 0.8, 0.8)
    for obj in bpy.data.objects:
        if obj.type == "MESH":
            obj.hide_render = obj not in mannequin and obj != low
    points = vertices(low)
    center = Vector(((points.min(0) + points.max(0)) / 2).tolist())
    size = float((points.max(0) - points.min(0)).max())
    camera = bpy.data.objects.new("camera", bpy.data.cameras.new("camera"))
    camera.data.type = "ORTHO"
    camera.data.ortho_scale = size * 2.2
    scene.collection.objects.link(camera)
    scene.camera = camera
    for i, angle in enumerate((0, 60, 180)):
        a = math.radians(angle)
        camera.location = center + Vector((math.sin(a), -math.cos(a), 0.25)) * 4
        camera.rotation_euler = (center - camera.location).to_track_quat("-Z", "Y").to_euler()
        scene.render.filepath = "%s/preview_%d.png" % (folder, i)
        bpy.ops.render.render(write_still=True)


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    parser = argparse.ArgumentParser(description="Fit a generated mesh as a socket accessory.")
    parser.add_argument("--mesh", required=True)
    parser.add_argument("--mannequin", required=True)
    parser.add_argument("--bone", required=True, help="The socket's bone.")
    parser.add_argument("--rule", required=True, help="The socket type's rule, as JSON.")
    parser.add_argument("--name", required=True, help="The part's mesh and material name.")
    parser.add_argument("--out", required=True)
    parser.add_argument("--preview", help="A folder for preview renders.")
    parser.add_argument("--tints", help="Where to write the default tint colors, as JSON.")
    parser.add_argument("--match-tints",
                        help="Another body's fit's default tint colors, as JSON, whose mask "
                             "channels this fit's color groups take by nearest color.")
    parser.add_argument("--image", help="The picture the mesh was made from, to turn it to face "
                        "as pictured.")
    parser.add_argument("--mirror", action="store_true",
                        help="Mirror the mesh across the body's middle first, for the other "
                             "side's copy of a sided accessory.")
    parser.add_argument("--slots", help="Armor: the body slots it covers, comma-separated; its "
                                        "low-poly copy is pushed out of the skin to the rule's "
                                        "gap, and a limb piece is weighted from their skin.")
    parser.add_argument("--both-sides", action="store_true",
                        help="Armor: add the piece's mirror as one mesh with it.")
    parser.add_argument("--simplifier", help="The classpath of Ikala-Graphics and Ikala-Core, "
                        "to reduce with their simplifier rather than Blender's decimation (see "
                        "SimplifyMesh.java).")
    parser.add_argument("--java", default="java", help="The java to run it with.")
    args = parser.parse_args(argv)
    slots = [s for s in (args.slots or "").split(",") if s]
    rule = json.loads(args.rule)

    bpy.ops.wm.read_factory_settings(use_empty=True)
    added = import_glb(args.mannequin)
    armature = next(obj for obj in added if obj.type == "ARMATURE")
    mannequin = [obj for obj in added if obj.type == "MESH"]

    high = generated_mesh(args.mesh)
    weld(high)
    if not rule.get("keepThin", False):
        drop_needles(high)
    high = drop_slivers(high)
    if args.mirror and rule["fit"] not in ("surface", "around"):
        # The other side's copy: mirrored across the body's middle before placing
        mirror_x(high)
    if rule["fit"] == "limb":
        # Lined up on the slots already, by fit_body.py --armor
        pass
    elif rule["fit"] == "enclose":
        if args.image:
            face_as_pictured(high, args.image)
        turn_by_rule(high, rule)
        place_enclose(high, mannequin, armature, rule)
    elif rule["fit"] == "crown":
        turn_by_rule(high, rule)
        place_bottom_crown(high, mannequin, armature, rule)
    elif rule["fit"] in ("surface", "around"):
        if args.image:
            face_as_pictured(high, args.image)
        turn_by_rule(high, rule)
        if args.mirror:
            mirror_x(high)
        if rule["fit"] != "around" or place_around_limb(high, mannequin, armature, args.bone,
                                                         rule) is None:
            if rule["fit"] == "around":
                print("[fit] no hole through it; fitting it against the body")
            place_against_body(high, mannequin, armature, args.bone, rule)
    else:
        raise SystemExit("No fitting called %s yet" % rule["fit"])
    if rule.get("shell"):
        low = skin_low(high, mannequin, slots, rule, args.name)
        # Weighted from all the skin it was made of
        slots = shell_slots(slots, rule["shell"], mannequin)
    else:
        # Armor that covers the skin is pushed out over it instead; cutting would leave holes
        covers = rule["fit"] == "enclose"
        low = low_poly(high, args.name, rule["triangles"],
                       None if covers else skin_surface(mannequin), args.simplifier, args.java)
    # A skin shell lies under the piece, which stands off it by up to its reach: its rays start
    # outside all of it, so they meet its outside rather than its inside
    cage = rule["shell"].get("reach", 0.0) + SHELL_BAKE_MARGIN if rule.get("shell") else None
    # By the piece's area unless its rule names a size
    size = rule.get("texture") or texels.texture_size(low)
    base, covered = bake(high, low, args.name, size, mannequin, cage)
    surface = texels.surface_maps(low, size)
    if not rule.get("shell") and slots:
        # Pushed out of the skin only after baking: pushed first, the moved vertices' bake rays
        # started off the generated surface and smeared a kettle helm's brim and emblem along
        # the bottom of its dome where it came near the ears. The texture follows the UVs
        push_out_of_skin(low, mannequin, rule.get("gap", 0.0))
    if rule.get("shell"):
        fill_unbaked(base, covered, surface)
    out = pathlib.Path(args.out)
    defaults, original = tint_masks(base, covered, out.with_name(out.stem + MASK_FOLDER_SUFFIX),
                                    matched_tints(args.match_tints), surface)
    base.pack()
    if args.both_sides:
        add_mirror(low)
        mirrored = [s[:-2] + (".R" if s.endswith(".L") else ".L") for s in slots
                    if s.endswith((".L", ".R"))]
        slots = slots + [s for s in mirrored if s not in slots]
        if rule.get("shell"):
            # The mirrored side was pushed out of the other side's skin, which is the mirror of
            # this one only to a millimeter or so: fingertips and toes can end up under the skin
            push_out_of_skin(low, mannequin, rule.get("gap", 0.0))
    if rule["fit"] == "limb":
        rig_skin(low, armature, mannequin, slots)
    else:
        rig(low, armature, args.bone)
    export(args.out, low, armature)
    if args.tints:
        with open(args.tints, "w", encoding="utf8") as stream:
            json.dump(defaults, stream, indent=2)
    if args.preview:
        # Previews show the part in its own colors, as it is shown untinted
        base.pixels.foreach_set(original.ravel().astype(np.float32))
        high.hide_render = True
        preview(args.preview, low, mannequin)


if __name__ == "__main__":
    main()
