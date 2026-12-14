"""Stand-ins for some of the mannequin's slots, for body parts whose shape is nothing like a human's
there: an animal's lower leg and foot hangs from the knee as a thin shank and toes, or bends back
to a raised heel above a paw, not a calf, an ankle and a sole. Painted over the human slots, a bird's leg came out as a human shin and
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
# A dog's hind leg, in meters: the hock (its raised heel) is this high above the floor and this
# far behind the ankle, and the leg's radius there and where it meets the paw
DOG_HOCK_HEIGHT = 0.27
DOG_HOCK_BACK = 0.13
DOG_HOCK = 0.034
DOG_PASTERN = 0.024
# How far the leg's radius below the knee holds before narrowing, as a share of its length
DOG_MUSCLE = 0.45
# The paw: its middle's height and how far forward of the ankle it is, its half-length, half-width
# and half-height, then its four toes' spread either side of ahead in degrees, length, radius at
# root and tip, and claw length
DOG_PAW_HEIGHT = 0.028
DOG_PAW_AHEAD = 0.03
DOG_PAW_SIZE = (0.035, 0.045, 0.024)
DOG_TOE_SPREAD = (-32.0, -11.0, 11.0, 32.0)
DOG_TOE = 0.04
DOG_TOE_ROOT = 0.014
DOG_TOE_TIP = 0.01
DOG_CLAW = 0.025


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
    side = None
    for k, (point, radius) in enumerate(zip(path, radii)):
        ahead = path[min(k + 1, len(path) - 1)] - path[max(k - 1, 0)]
        ahead.normalize()
        if side is None:
            side = ahead.cross(Vector((0, 0, 1)))
            if side.length < 1e-6:
                side = ahead.cross(Vector((1, 0, 0)))
        else:
            # Carried along from the ring before, so the rings don't turn over where the path
            # bends back on itself, as at a dog's hock
            side = side - ahead * side.dot(ahead)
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


def toe(mesh, root, heading, length, root_radius=BIRD_TOE_ROOT, tip_radius=BIRD_TOE_TIP,
        claw=BIRD_TALON):
    """A toe from root along the floor toward heading, lying on it, ending in a claw hooked
    down to the floor."""
    heading = heading.normalized()
    steps = 6
    path, radii = [], []
    for k in range(steps + 1):
        t = k / steps
        # The toe drops from where it starts to lie on the floor
        height = root_radius + (root.z - root_radius) * (1 - t) ** 2
        point = Vector((root.x, root.y, 0)) + heading * (length * t)
        point.z = height
        path.append(point)
        radii.append(root_radius + (tip_radius - root_radius) * t)
    # The claw: a quarter circle from the toe's tip, forward and down to the floor, narrowing
    # to a point
    end = path[-1]
    bend = min(claw / (math.pi / 2), end.z)
    for k in range(1, steps + 1):
        a = (math.pi / 2) * k / steps
        path.append(end + heading * (bend * math.sin(a))
                    + Vector((0, 0, -bend * (1 - math.cos(a)))))
        radii.append(tip_radius * (1 - 0.85 * k / steps))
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


def smooth_path(controls, steps):
    """Points along a quadratic B-spline through the first and last of some control points,
    rounding the corners between: a leg bent at the hock without its rings crossing there."""
    controls = [controls[0]] + list(controls) + [controls[-1]]
    path = []
    spans = len(controls) - 2
    for k in range(steps + 1):
        u = k / steps * spans
        i = min(int(u), spans - 1)
        t = u - i
        a, b, c = controls[i], controls[i + 1], controls[i + 2]
        path.append(a * (0.5 * (1 - t) ** 2) + b * (0.5 + t * (1 - t)) + c * (0.5 * t * t))
    return path


def dog_leg(armature, sharp=True):
    """A dog's hind leg from the knee down, standing on its toes: it runs back and down from
    the knee to the hock, its heel raised high behind, then forward and down to a round paw
    with four short clawed toes. Gives the mesh as a bmesh in world space, and the height the
    ankle seam is at. The hock is a sharp bend, which reads clearly in a guide; sharp=False
    rounds it, as a mesh to keep wants, since the tube folds over itself inside a sharp one."""
    bones = armature.data.bones
    world = armature.matrix_world
    knee = world @ bones["shin.L"].head_local
    ankle = world @ bones["shin.L"].tail_local
    knee_mesh = bpy.data.objects.get(MESH_PREFIX + "lowerLeg.L")
    axis = (ankle - knee).normalized()
    top = ring_radius(knee_mesh, knee, axis) if knee_mesh else None
    top = top or 0.06
    forward = Vector((0, -1, 0))
    hock = Vector((ankle.x, ankle.y, DOG_HOCK_HEIGHT)) - forward * DOG_HOCK_BACK
    paw = Vector((ankle.x, ankle.y, DOG_PAW_HEIGHT)) + forward * DOG_PAW_AHEAD
    # Down along the shin from the knee first, so the leg leaves the knee as the shin does
    below_knee = knee + axis * 0.1
    hocks = [hock, hock] if sharp else [hock]
    path = smooth_path([knee, below_knee, *hocks, paw + Vector((0, 0, 0.03)), paw], 32)
    lengths = [0.0]
    for a, b in zip(path, path[1:]):
        lengths.append(lengths[-1] + (b - a).length)
    hock_at = min(range(len(path)), key=lambda k: (path[k] - hock).length)
    radii = []
    for k, along in enumerate(lengths):
        if k <= hock_at:
            s = along / max(lengths[hock_at], 1e-6)
            s = max(0.0, (s - DOG_MUSCLE) / (1 - DOG_MUSCLE))
            radii.append(top + (DOG_HOCK - top) * (3 * s * s - 2 * s * s * s))
        else:
            s = (along - lengths[hock_at]) / max(lengths[-1] - lengths[hock_at], 1e-6)
            radii.append(DOG_HOCK + (DOG_PASTERN - DOG_HOCK) * s)
    mesh = bmesh.new()
    tube(mesh, path, radii, close_end=False)
    pad = bmesh.ops.create_uvsphere(mesh, u_segments=TUBE_SIDES, v_segments=8, radius=1.0)
    bmesh.ops.scale(mesh, verts=pad["verts"], vec=DOG_PAW_SIZE)
    bmesh.ops.translate(mesh, verts=pad["verts"], vec=paw)
    for degrees in DOG_TOE_SPREAD:
        heading = forward.copy()
        heading.rotate(Matrix.Rotation(math.radians(degrees), 3, "Z"))
        root = paw + heading * (DOG_PAW_SIZE[1] * 0.7)
        root.z = DOG_TOE_ROOT
        toe(mesh, root, heading, DOG_TOE, DOG_TOE_ROOT, DOG_TOE_TIP, DOG_CLAW)
    return mesh, ankle.z


STAND_INS = {"birdLeg": (bird_leg, ("lowerLeg.L", "foot.L")),
             "dogLeg": (dog_leg, ("lowerLeg.L", "foot.L"))}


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
