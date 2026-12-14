"""Stand-ins for some of the mannequin's slots, for body parts whose shape is nothing like a human's
there: an animal's lower leg and foot hangs from the knee as a thin shank and toes, not a calf, an
ankle and a sole. Painted over the human slots, a bird's leg came out as a human shin and
five-toed foot in yellow scales; painted with the guide too weak to hold that shape, as a whole
bird. A brief's "standIn" swaps the slots' meshes for one of these, in the guides the part is
painted over (render_guides.py) and the slots its figure is lined up on (fit_body.py), so both
see the shape the part should have.

Each is built from the mannequin's bones at rest, in its .blend file once opened, and takes the
place of its slots' meshes under their names, so everything that finds slots by name finds it.
Its top meets the seam the part is welded at, as wide as the mannequin is there.
"""

import math

import bmesh
import bpy
import numpy as np
from mathutils import Matrix, Vector

# The meshes the mannequin's slots are, by slot
MESH_PREFIX = "mannequin_"
# A stand-in added beside the slots' meshes rather than in their place is named this and its slot
STAND_IN_PREFIX = "standIn_"
# Points round each ring of a tube
TUBE_SIDES = 12
# A bird's leg, in meters: the shank's radius below the knee, how far below the knee it has
# narrowed to it, and its radius where the toes start
BIRD_SHANK = 0.034
BIRD_SHANK_TAPER = 0.2
BIRD_SHANK_FOOT = 0.028
# The toes start this high above the floor, below the ankle; the three forward ones spread this
# many degrees either side of straight ahead
BIRD_TOE_HEIGHT = 0.04
BIRD_TOE_SPREAD = 28.0
# Each toe's length along the floor, its radius at its root and at its tip, and the talon's
# length, hooked down to the floor
BIRD_FRONT_TOE = 0.17
BIRD_BACK_TOE = 0.09
BIRD_TOE_ROOT = 0.024
BIRD_TOE_TIP = 0.014
BIRD_TALON = 0.06


def ring_radius(obj, middle, axis, band=0.02):
    """How far from the axis through middle an object's vertices within band of middle along
    the axis are, on average: the limb's radius there."""
    co = np.array([obj.matrix_world @ v.co for v in obj.data.vertices])
    offset = co - np.array(middle)
    along = offset @ np.array(axis)
    near = np.abs(along) < band
    if not near.any():
        return None
    across = offset[near] - np.outer(along[near], axis)
    return float(np.linalg.norm(across, axis=1).mean())


def tube(mesh, path, radii, close_start=True, close_end=True):
    """Add a tube along a path of points to a bmesh, with a radius at each, capped at its ends."""
    rings = []
    for k, (point, radius) in enumerate(zip(path, radii)):
        ahead = path[min(k + 1, len(path) - 1)] - path[max(k - 1, 0)]
        ahead.normalize()
        side = ahead.cross(Vector((0, 0, 1)))
        if side.length < 1e-6:
            side = ahead.cross(Vector((1, 0, 0)))
        side.normalize()
        up = side.cross(ahead)
        rings.append([mesh.verts.new(point + radius * (math.cos(a) * side + math.sin(a) * up))
                      for a in (2 * math.pi * i / TUBE_SIDES for i in range(TUBE_SIDES))])
    for a, b in zip(rings, rings[1:]):
        for i in range(TUBE_SIDES):
            j = (i + 1) % TUBE_SIDES
            mesh.faces.new((a[i], a[j], b[j], b[i]))
    if close_start:
        mesh.faces.new(list(reversed(rings[0])))
    if close_end:
        tip = mesh.verts.new(path[-1] + (path[-1] - path[-2]).normalized() * radii[-1] * 0.5)
        for i in range(TUBE_SIDES):
            mesh.faces.new((rings[-1][i], rings[-1][(i + 1) % TUBE_SIDES], tip))


def toe(mesh, root, heading, length):
    """A toe from root along the floor toward heading, lying on it, ending in a talon hooked
    down to the floor."""
    heading = heading.normalized()
    steps = 6
    path, radii = [], []
    for k in range(steps + 1):
        t = k / steps
        # The toe drops from where it starts to lie on the floor
        height = BIRD_TOE_ROOT + (root.z - BIRD_TOE_ROOT) * (1 - t) ** 2
        point = Vector((root.x, root.y, 0)) + heading * (length * t)
        point.z = height
        path.append(point)
        radii.append(BIRD_TOE_ROOT + (BIRD_TOE_TIP - BIRD_TOE_ROOT) * t)
    # The talon: a quarter circle from the toe's tip, forward and down to the floor, narrowing
    # to a point
    end = path[-1]
    bend = min(BIRD_TALON / (math.pi / 2), end.z)
    for k in range(1, steps + 1):
        a = (math.pi / 2) * k / steps
        path.append(end + heading * (bend * math.sin(a))
                    + Vector((0, 0, -bend * (1 - math.cos(a)))))
        radii.append(BIRD_TOE_TIP * (1 - 0.85 * k / steps))
    tube(mesh, path, radii, close_start=False)


def bird_leg(armature):
    """A bird's lower leg and foot from the knee down: a thin scaly shank to just above the
    floor, three toes spread forward and one back, each ending in a talon hooked down to the
    floor. Gives the mesh as a bmesh in world space, and the height the ankle seam is at."""
    bones = armature.data.bones
    world = armature.matrix_world
    knee = world @ bones["shin.L"].head_local
    ankle = world @ bones["shin.L"].tail_local
    knee_mesh = bpy.data.objects.get(MESH_PREFIX + "lowerLeg.L")
    axis = (ankle - knee).normalized()
    top = ring_radius(knee_mesh, knee, axis) if knee_mesh else None
    top = top or 0.06
    foot = Vector((ankle.x, ankle.y, BIRD_TOE_HEIGHT))
    mesh = bmesh.new()
    length = (foot - knee).length
    steps = 16
    path, radii = [], []
    for k in range(steps + 1):
        t = k / steps
        path.append(knee.lerp(foot, t))
        below = length * t
        if below < BIRD_SHANK_TAPER:
            # Smoothly from the knee's width to the shank's
            s = below / BIRD_SHANK_TAPER
            radii.append(top + (BIRD_SHANK - top) * (3 * s * s - 2 * s * s * s))
        else:
            s = (below - BIRD_SHANK_TAPER) / max(length - BIRD_SHANK_TAPER, 1e-6)
            radii.append(BIRD_SHANK + (BIRD_SHANK_FOOT - BIRD_SHANK) * s)
    # A ball where the toes meet, rounding off the shank's end
    tube(mesh, path, radii, close_end=False)
    ball = bmesh.ops.create_uvsphere(mesh, u_segments=TUBE_SIDES, v_segments=8,
                                     radius=BIRD_SHANK_FOOT * 1.15)
    bmesh.ops.translate(mesh, verts=ball["verts"], vec=foot)
    forward = Vector((0, -1, 0))
    for degrees in (-BIRD_TOE_SPREAD, 0.0, BIRD_TOE_SPREAD):
        heading = forward.copy()
        heading.rotate(Matrix.Rotation(math.radians(degrees), 3, "Z"))
        toe(mesh, foot, heading, BIRD_FRONT_TOE)
    toe(mesh, foot, -forward, BIRD_BACK_TOE)
    return mesh, ankle.z


STAND_INS = {"birdLeg": (bird_leg, ("lowerLeg.L", "foot.L"))}


def build(name, replace=True):
    """Swap the slots a stand-in fills for it, in the open .blend file: the part above the ankle
    seam's height becomes the lower leg's mesh and the rest the foot's, under the slots' mesh
    names; or, not replacing them, add it beside them under STAND_IN_PREFIX names. Gives the new
    objects by slot."""
    if name not in STAND_INS:
        raise SystemExit("No stand-in %s; there are %s" % (name, ", ".join(sorted(STAND_INS))))
    make, slots = STAND_INS[name]
    armature = next(o for o in bpy.data.objects if o.type == "ARMATURE")
    mesh, ankle = make(armature)
    built = {}
    for slot in slots:
        old = bpy.data.objects.get(MESH_PREFIX + slot)
        if old is not None and replace:
            bpy.data.objects.remove(old, do_unlink=True)
        part = mesh.copy()
        below = slot.startswith("foot")
        doomed = [f for f in part.faces if (f.calc_center_median().z < ankle) != below]
        bmesh.ops.delete(part, geom=doomed, context="FACES")
        named = (MESH_PREFIX if replace else STAND_IN_PREFIX) + slot
        data = bpy.data.meshes.new(named)
        part.to_mesh(data)
        part.free()
        data.polygons.foreach_set("use_smooth", [True] * len(data.polygons))
        obj = bpy.data.objects.new(named, data)
        bpy.context.scene.collection.objects.link(obj)
        built[slot] = obj
    mesh.free()
    return built
