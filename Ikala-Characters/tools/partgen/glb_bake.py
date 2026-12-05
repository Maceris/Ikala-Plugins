"""TRELLIS.2's mesh to a textured glb without nvdiffrast, under NVIDIA's non-commercial license.

to_glb follows o_voxel.postprocess.to_glb from TRELLIS.2 (MIT License, Copyright (c) Microsoft
Corporation): the same cleaning or remeshing with CuMesh, UV unwrap and trilinear sampling of the
attribute volume with FlexGEMM (both MIT). Only the step that finds each texel's triangle changes:
rasterize_uv does it in torch where o_voxel called nvdiffrast's rasterize and interpolate. Importing
o_voxel.postprocess imports nvdiffrast, so this module must not.

Runs in TRELLIS.2's environment, with a CUDA device.
"""

import cv2
import numpy as np
import torch
import trimesh
import trimesh.visual
from PIL import Image

# Texel candidates tested at once: about 8 M is under 1 GB of scratch on the GPU
CANDIDATES_PER_PASS = 1 << 23
# How far a texel's point may be from the original mesh, in voxels, before it counts as misplaced
FAR_VOXELS = 2
# How far outside a triangle, in barycentric terms, a texel center may be and still count: edges
# shared by two triangles then have no cracks between them
INSIDE_SLACK = -1e-6


def rasterize_uv(uvs, faces, size):
    """Which triangle covers each texel's center in UV space, and where in it: what nvdiffrast's
    rasterize and interpolate gave o_voxel, rendering with u, v from 0 to 1 across the image.
    Texel (x, y) has its center at ((x + 0.5) / size, (y + 0.5) / size); row y grows with v.
    Where triangles overlap, the one with the higher index wins.

    uvs: (V, 2) float tensor. faces: (F, 3) long tensor of indices into uvs.
    Returns (face, bary): an int64 (size, size) tensor of face indices, -1 where none covers the
    texel, and a float32 (size, size, 3) tensor of barycentric weights of each face's corners."""
    device = uvs.device
    face_map = torch.full((size, size), -1, dtype=torch.int64, device=device)
    bary_map = torch.zeros((size, size, 3), dtype=torch.float32, device=device)
    if faces.shape[0] == 0:
        return face_map, bary_map
    # In double: a sliver of a triangle's weights are its tiny area's rounding error in float, which
    # put texels on long thin UV triangles far off the mesh
    p = uvs.double() * size
    a, b, c = p[faces[:, 0]], p[faces[:, 1]], p[faces[:, 2]]
    lo = torch.minimum(torch.minimum(a, b), c)
    hi = torch.maximum(torch.maximum(a, b), c)
    # Texels whose centers can lie in the box: x + 0.5 from lo to hi
    first = torch.ceil(lo - 0.5).clamp(0, size - 1).long()
    last = torch.floor(hi - 0.5).clamp(0, size - 1).long()
    span = (last - first + 1).clamp(min=0)
    counts = span[:, 0] * span[:, 1]
    ends = torch.cumsum(counts, 0)
    total = int(ends[-1].item())
    start = 0
    done = 0
    while done < total:
        # Whole faces per pass, as many as fit the candidate budget (always at least one)
        stop = int(torch.searchsorted(ends, done + CANDIDATES_PER_PASS, right=True).item())
        stop = max(stop, start + 1)
        _fill(face_map, bary_map, a, b, c, first, span, counts, start, stop)
        done = int(ends[stop - 1].item())
        start = stop
    return face_map, bary_map


def _fill(face_map, bary_map, a, b, c, first, span, counts, start, stop):
    """Test the texel centers in the boxes of faces start to stop, writing those inside."""
    device = a.device
    n = counts[start:stop]
    if int(n.sum().item()) == 0:
        return
    local = torch.repeat_interleave(torch.arange(stop - start, device=device), n)
    offsets = torch.arange(local.shape[0], device=device) - torch.repeat_interleave(
        torch.cumsum(n, 0) - n, n)
    face = local + start
    width = span[face, 0]
    tx = first[face, 0] + offsets % width
    ty = first[face, 1] + offsets // width
    pa = a[face]
    # Measured from the first corner, so the numbers stay small
    centre = torch.stack([tx.double() + 0.5, ty.double() + 0.5], dim=-1) - pa
    pb = b[face] - pa
    pc = c[face] - pa
    pa = torch.zeros_like(pa)

    def cross(o, u, v):
        return (u[:, 0] - o[:, 0]) * (v[:, 1] - o[:, 1]) - (u[:, 1] - o[:, 1]) * (v[:, 0] - o[:, 0])

    area = cross(pa, pb, pc)
    usable = area.abs() > 1e-12
    safe = torch.where(usable, area, torch.ones_like(area))
    # Each corner's weight is the share of the area across from it
    wa = cross(pb, pc, centre) / safe
    wb = cross(pc, pa, centre) / safe
    wc = 1 - wa - wb
    inside = usable & (wa >= INSIDE_SLACK) & (wb >= INSIDE_SLACK) & (wc >= INSIDE_SLACK)
    tx, ty, face = tx[inside], ty[inside], face[inside]
    weights = torch.stack([wa[inside], wb[inside], wc[inside]], dim=-1).float()
    # Texels on an edge are claimed by both its triangles; writing both would let the face and
    # its weights land from different ones, so the higher face index alone is written
    size = face_map.shape[0]
    texel = ty * size + tx
    winner = torch.full((size * size,), -1, dtype=torch.int64, device=device)
    winner.scatter_reduce_(0, texel, face, reduce="amax")
    kept = winner[texel] == face
    face_map[ty[kept], tx[kept]] = face[kept]
    bary_map[ty[kept], tx[kept]] = weights[kept]


def to_glb(vertices, faces, attr_volume, coords, attr_layout, aabb, voxel_size=None,
           grid_size=None, decimation_target=1000000, texture_size=2048, remesh=False,
           remesh_band=1, remesh_project=0.9,
           mesh_cluster_threshold_cone_half_angle_rad=np.radians(90.0),
           mesh_cluster_refine_iterations=0, mesh_cluster_global_iterations=1,
           mesh_cluster_smooth_strength=1, verbose=False):
    """o_voxel.postprocess.to_glb's arguments and result (a textured trimesh.Trimesh), without
    nvdiffrast. See the module's note."""
    import cumesh
    from flex_gemm.ops.grid_sample import grid_sample_3d

    if isinstance(aabb, (list, tuple)):
        aabb = np.array(aabb)
    if isinstance(aabb, np.ndarray):
        aabb = torch.tensor(aabb, dtype=torch.float32, device=coords.device)
    if voxel_size is not None:
        if isinstance(voxel_size, float):
            voxel_size = [voxel_size] * 3
        if isinstance(voxel_size, (list, tuple, np.ndarray)):
            voxel_size = torch.tensor(np.array(voxel_size), dtype=torch.float32,
                                      device=coords.device)
        grid_size = ((aabb[1] - aabb[0]) / voxel_size).round().int()
    else:
        if isinstance(grid_size, int):
            grid_size = [grid_size] * 3
        if isinstance(grid_size, (list, tuple, np.ndarray)):
            grid_size = torch.tensor(np.array(grid_size), dtype=torch.int32, device=coords.device)
        voxel_size = (aabb[1] - aabb[0]) / grid_size

    vertices = vertices.cuda()
    faces = faces.cuda()
    mesh = cumesh.CuMesh()
    mesh.init(vertices, faces)
    mesh.fill_holes(max_hole_perimeter=3e-2)
    vertices, faces = mesh.read()
    bvh = cumesh.cuBVH(vertices, faces)

    if not remesh:
        mesh.simplify(decimation_target * 3, verbose=verbose)
        for target in (None, decimation_target):
            if target is not None:
                mesh.simplify(target, verbose=verbose)
            mesh.remove_duplicate_faces()
            mesh.repair_non_manifold_edges()
            mesh.remove_small_connected_components(1e-5)
            mesh.fill_holes(max_hole_perimeter=3e-2)
        mesh.unify_face_orientations()
    else:
        center = aabb.mean(dim=0)
        scale = (aabb[1] - aabb[0]).max().item()
        resolution = grid_size.max().item()
        mesh.init(*cumesh.remeshing.remesh_narrow_band_dc(
            vertices, faces, center=center,
            scale=(resolution + 3 * remesh_band) / resolution * scale,
            resolution=resolution, band=remesh_band, project_back=remesh_project,
            verbose=verbose, bvh=bvh))
        mesh.simplify(decimation_target, verbose=verbose)

    out_vertices, out_faces, out_uvs, out_vmaps = mesh.uv_unwrap(
        compute_charts_kwargs={
            "threshold_cone_half_angle_rad": mesh_cluster_threshold_cone_half_angle_rad,
            "refine_iterations": mesh_cluster_refine_iterations,
            "global_iterations": mesh_cluster_global_iterations,
            "smooth_strength": mesh_cluster_smooth_strength,
        },
        return_vmaps=True, verbose=verbose)
    out_vertices = out_vertices.cuda()
    out_faces = out_faces.cuda().long()
    out_uvs = out_uvs.cuda()
    out_vmaps = out_vmaps.cuda()
    mesh.compute_vertex_normals()
    out_normals = mesh.read_vertex_normals()[out_vmaps]

    # Each texel's point on the new mesh, then the nearest point on the original, which the
    # attribute volume was made for
    face_map, bary = rasterize_uv(out_uvs, out_faces, texture_size)
    mask = face_map >= 0
    corners = out_vertices[out_faces[face_map[mask]]]
    valid_pos = (corners * bary[mask].unsqueeze(-1)).sum(dim=1)
    distance, face_id, uvw = bvh.unsigned_distance(valid_pos, return_uvw=True)
    # A texel whose point is far off the original surface was placed wrongly; the inpainting
    # below fills it from its neighbors instead of baking what the volume holds out there
    near = distance <= FAR_VOXELS * voxel_size.max()
    if not bool(near.all()):
        print("[glb_bake] %d of %d texels were off the mesh; filled from their neighbors"
              % (int((~near).sum()), near.shape[0]), flush=True)
        where = mask.nonzero(as_tuple=True)
        mask[where[0][~near], where[1][~near]] = False
        face_id, uvw = face_id[near], uvw[near]
    orig_tri_verts = vertices[faces[face_id.long()]]
    valid_pos = (orig_tri_verts * uvw.unsqueeze(-1)).sum(dim=1)

    attrs = torch.zeros(texture_size, texture_size, attr_volume.shape[1], device="cuda")
    attrs[mask] = grid_sample_3d(
        attr_volume,
        torch.cat([torch.zeros_like(coords[:, :1]), coords], dim=-1),
        shape=torch.Size([1, attr_volume.shape[1], *grid_size.tolist()]),
        grid=((valid_pos - aabb[0]) / voxel_size).reshape(1, -1, 3),
        mode="trilinear")

    mask = mask.cpu().numpy()

    def channel(name):
        return np.clip(attrs[..., attr_layout[name]].cpu().numpy() * 255, 0, 255).astype(np.uint8)

    mask_inv = (~mask).astype(np.uint8)
    base_color = cv2.inpaint(channel("base_color"), mask_inv, 3, cv2.INPAINT_TELEA)
    metallic = cv2.inpaint(channel("metallic"), mask_inv, 1, cv2.INPAINT_TELEA)[..., None]
    roughness = cv2.inpaint(channel("roughness"), mask_inv, 1, cv2.INPAINT_TELEA)[..., None]
    alpha = cv2.inpaint(channel("alpha"), mask_inv, 1, cv2.INPAINT_TELEA)[..., None]

    material = trimesh.visual.material.PBRMaterial(
        baseColorTexture=Image.fromarray(np.concatenate([base_color, alpha], axis=-1)),
        baseColorFactor=np.array([255, 255, 255, 255], dtype=np.uint8),
        metallicRoughnessTexture=Image.fromarray(
            np.concatenate([np.zeros_like(metallic), roughness, metallic], axis=-1)),
        metallicFactor=1.0, roughnessFactor=1.0, alphaMode="OPAQUE",
        doubleSided=not remesh)

    vertices_np = out_vertices.cpu().numpy()
    faces_np = out_faces.cpu().numpy()
    uvs_np = out_uvs.cpu().numpy()
    normals_np = out_normals.cpu().numpy()
    # glTF is y up with v from the top
    vertices_np[:, 1], vertices_np[:, 2] = vertices_np[:, 2], -vertices_np[:, 1]
    normals_np[:, 1], normals_np[:, 2] = normals_np[:, 2], -normals_np[:, 1]
    uvs_np[:, 1] = 1 - uvs_np[:, 1]
    return trimesh.Trimesh(
        vertices=vertices_np, faces=faces_np, vertex_normals=normals_np, process=False,
        visual=trimesh.visual.TextureVisuals(uv=uvs_np, material=material))
