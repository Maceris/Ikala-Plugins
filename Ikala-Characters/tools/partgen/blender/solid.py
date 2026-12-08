"""A generated mesh's outside as one closed surface, the hollows inside it filled.

TRELLIS.2 often makes a part as a wall with nothing inside: a two-sided sheet, or a furry part's
see-through fur a few centimeters outside its opaque core. Remeshed as it was, such a part kept a
wall facing into the hollow, joined to the outside through gaps in the generated surface: a
third of a fox tail's faces, unseen, spending triangles and texels and baking black, and
deleting them cut holes where they joined. So the part is filled in voxels first: every voxel
its surface passes through, grown to close the gaps, everything the outside can't reach filled,
and shrunk back. That fill, shrunk a little more so it stays under the generated surface, is
remeshed together with the surface: the outside comes from the surface, and the hollow is
solid. Meshed on its own, the fill's voxel steps showed as ripples over a hat's crown and a
wing.
"""
import bmesh
import bpy
import numpy as np

from blend import apply_modifier, select_only, vertices

# Voxels the surface grows by before the outside is flooded, and shrinks by after: gaps in the
# generated surface up to twice this across are closed. 4 filled a fox tail's hollow whole
CLOSE_VOXELS = 4
# Voxels the fill is shrunk by under the generated surface before they are remeshed together,
# so its steps stay inside
FILL_INSET = 2
# The generated surface is thickened to this many voxels before remeshing: it can be thinner
# than a voxel, which remeshes into a sieve that reducing then collapses
SURFACE_VOXELS = 2


def filled_copy(high, name, voxel):
    """A copy of a generated mesh remeshed into one closed surface, voxel meters fine, its
    hollows filled (see the module's note)."""
    low = high.copy()
    low.data = high.data.copy()
    low.name = name
    low.data.name = name
    bpy.context.scene.collection.objects.link(low)
    apply_modifier(low, "SOLIDIFY", thickness=voxel * SURFACE_VOXELS, offset=0.0)
    filled, corner = filled_voxels(high, voxel)
    core = ~grow(~filled, FILL_INSET)
    if core.any():
        fill = voxel_mesh(core, corner, voxel, name + "_fill")
        select_only(low, fill)
        bpy.context.view_layer.objects.active = low
        bpy.ops.object.join()
    apply_modifier(low, "REMESH", mode="VOXEL", voxel_size=voxel, adaptivity=0.0)
    return low


def surface_points(obj, step):
    """Points over a mesh's triangles, in world space, none of them more than step from the
    next."""
    mesh = obj.data
    mesh.calc_loop_triangles()
    co = vertices(obj)
    corners = np.empty(len(mesh.loop_triangles) * 3, dtype=np.int64)
    mesh.loop_triangles.foreach_get("vertices", corners)
    corners = corners.reshape(-1, 3)
    a, b, c = co[corners[:, 0]], co[corners[:, 1]], co[corners[:, 2]]
    longest = np.max([np.linalg.norm(b - a, axis=1), np.linalg.norm(c - b, axis=1),
                      np.linalg.norm(a - c, axis=1)], axis=0)
    splits = np.maximum(1, np.ceil(longest / step)).astype(int)
    points = [co]
    for count in np.unique(splits):
        picked = splits == count
        i, j = np.meshgrid(np.arange(count + 1), np.arange(count + 1), indexing="ij")
        inside = i + j <= count
        u = (i[inside] / count)[None, :, None]
        v = (j[inside] / count)[None, :, None]
        pa, pb, pc = a[picked][:, None], b[picked][:, None], c[picked][:, None]
        points.append((pa + (pb - pa) * u + (pc - pa) * v).reshape(-1, 3))
    return np.concatenate(points)


def grow(mask, times):
    """A voxel mask grown by times voxels, a step to each of the six neighbors at a time."""
    for _ in range(times):
        grown = mask.copy()
        grown[1:] |= mask[:-1]
        grown[:-1] |= mask[1:]
        grown[:, 1:] |= mask[:, :-1]
        grown[:, :-1] |= mask[:, 1:]
        grown[:, :, 1:] |= mask[:, :, :-1]
        grown[:, :, :-1] |= mask[:, :, 1:]
        mask = grown
    return mask


def outside(filled):
    """The empty voxels reached from the grid's sides without crossing filled ones."""
    reached = np.zeros_like(filled)
    reached[[0, -1], :, :] = True
    reached[:, [0, -1], :] = True
    reached[:, :, [0, -1]] = True
    reached &= ~filled
    count = int(reached.sum())
    while True:
        reached = grow(reached, 1) & ~filled
        grown = int(reached.sum())
        if grown == count:
            return reached
        count = grown


def filled_voxels(obj, voxel, close=CLOSE_VOXELS):
    """The voxels of a mesh's solid, voxel meters across: those its surface passes through,
    and those the outside doesn't reach once the surface is grown close voxels (see
    CLOSE_VOXELS), shrunk back by as many. Gives the voxels, x by y by z, and the world position
    of the grid's lowest corner."""
    points = surface_points(obj, voxel * 0.5)
    margin = close + 2
    corner = points.min(0) - voxel * margin
    shape = np.ceil((points.max(0) - corner) / voxel).astype(int) + margin + 1
    surface = np.zeros(shape, dtype=bool)
    at = np.floor((points - corner) / voxel).astype(int)
    surface[at[:, 0], at[:, 1], at[:, 2]] = True
    solid = ~outside(grow(surface, close))
    return ~grow(~solid, close) | surface, corner


def voxel_mesh(filled, corner, voxel, name):
    """A new mesh object of the faces between filled and empty voxels, facing out."""
    nx, ny, nz = filled.shape

    def point(x, y, z):
        return (x * (ny + 1) + y) * (nz + 1) + z

    padded = np.pad(filled, 1).astype(np.int8)
    quads = []
    for axis in range(3):
        across = [d for d in range(3) if d != axis]
        changes = np.diff(padded, axis=axis)
        for step in (1, -1):
            faces = np.argwhere(changes == step)
            if not len(faces):
                continue
            # From padded to filled's indices, the face lying on its voxel's lower side
            faces -= 1
            faces[:, axis] += 1
            loop = []
            for du, dv in ((0, 0), (1, 0), (1, 1), (0, 1)):
                at = faces.copy()
                at[:, across[0]] += du
                at[:, across[1]] += dv
                loop.append(point(at[:, 0], at[:, 1], at[:, 2]))
            quads.append(np.stack(loop, 1))
    quads = np.concatenate(quads)
    used, quads = np.unique(quads, return_inverse=True)
    quads = quads.reshape(-1, 4)
    z = used % (nz + 1)
    y = used // (nz + 1) % (ny + 1)
    x = used // ((nz + 1) * (ny + 1))
    co = np.stack([x, y, z], 1) * voxel + corner
    mesh = bpy.data.meshes.new(name)
    mesh.from_pydata(co.tolist(), [], quads.tolist())
    # Wound however the loops above happened to go; made to agree and face out here
    shape = bmesh.new()
    shape.from_mesh(mesh)
    bmesh.ops.recalc_face_normals(shape, faces=shape.faces)
    shape.to_mesh(mesh)
    shape.free()
    mesh.update()
    obj = bpy.data.objects.new(name, mesh)
    bpy.context.scene.collection.objects.link(obj)
    return obj
