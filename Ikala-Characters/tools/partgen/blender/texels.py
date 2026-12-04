"""Texel helpers the bakes share (fit_accessory, bake_layer, bake_body, variant_layer): reading
and writing an image's pixels in one call, the bake settings every bake uses, each texel's place
on the mesh, and where each texel a bake missed takes its value from.

A texel a bake missed takes the value of the nearest baked texel on the mesh's surface, in 3D,
not the one before it in memory, which is often on another UV island: that put a dark fold's
tint group over a robe's sleeves in black stripes. The padding round the islands takes its
island's edge, grown outward, so texture filtering there finds the part's own colors.
"""
import bpy
import numpy as np

# A missed texel takes the nearest of every FILL_STRIDE-th baked one: enough, and much quicker
FILL_STRIDE = 4
# A texel whose baked surface normal is at least this long lies on the mesh; the padding round
# the UV islands has none
ON_MESH = 0.5
# How far, in texels, island values are grown into the padding round them; past it, padding
# takes the nearest baked texel before it in memory
SPREAD = 16
# A tangent-space normal map's flat normal, for texels with no normal of their own: a normal
# copied from another island has another tangent frame and shades as a seam line
FLAT_NORMAL = (0.5, 0.5, 1.0, 1.0)
# Samples for an ambient occlusion bake; 8 left it noisy at 1024^2
OCCLUSION_SAMPLES = 64
# Samples for every other bake: emission and normals need no more
BAKE_SAMPLES = 8
# Texture sizes follow the mesh's surface area: TEXELS_PER_METER along its surface, counting the
# share of the texture its UV islands take, rounded to a power of two from SMALLEST_TEXTURE to
# LARGEST_TEXTURE. One fixed size gave a 2 m robe about 400 texels a meter and a forearm 2,400
TEXELS_PER_METER = 512
SMALLEST_TEXTURE = 256
LARGEST_TEXTURE = 2048
# The bake's own padding round each UV island, in texels, and how UV islands are spaced when
# unwrapped, as a share of the texture: 0.003 (about 3 texels) let islands bleed together by
# the second mip level
BAKE_MARGIN = 8
ISLAND_MARGIN = 0.02


def read(image):
    """An image's pixels as a float32 array of rows of 4 channels, bottom row first, read in one
    call (image.pixels[:] takes seconds at 1024^2)."""
    values = np.empty(len(image.pixels), dtype=np.float32)
    image.pixels.foreach_get(values)
    return values.reshape(-1, image.channels)


def write(image, pixels):
    """Set an image's pixels in one call. A packed image, as a bake leaves its images, is packed
    again, so an export takes the new pixels."""
    image.pixels.foreach_set(np.ascontiguousarray(pixels, dtype=np.float32).ravel())
    if image.packed_file is not None:
        image.pack()


def bake_settings(samples=BAKE_SAMPLES):
    """Set the bake's settings outright rather than taking whatever the opened .blend file
    holds: tangent-space normals in the glTF swizzle, no cage object, the margin, and samples."""
    scene = bpy.context.scene
    bake = scene.render.bake
    bake.normal_space = "TANGENT"
    bake.normal_r, bake.normal_g, bake.normal_b = "POS_X", "POS_Y", "POS_Z"
    bake.use_cage = False
    bake.margin = BAKE_MARGIN
    bake.margin_type = "ADJACENT_FACES"
    bake.target = "IMAGE_TEXTURES"
    scene.cycles.samples = samples


def unwrap(obj, **options):
    """Unwrap a mesh object's UVs afresh, its islands ISLAND_MARGIN apart. It must be the only
    one selected and active, in object mode."""
    bpy.ops.object.mode_set(mode="EDIT")
    bpy.ops.mesh.select_all(action="SELECT")
    bpy.ops.uv.smart_project(island_margin=ISLAND_MARGIN, **options)
    bpy.ops.object.mode_set(mode="OBJECT")


def texture_size(obj):
    """The texture size, in pixels a side, that gives a mesh object TEXELS_PER_METER over its
    surface with its UVs as they are (see the constants)."""
    mesh = obj.data
    mesh.calc_loop_triangles()
    count = len(mesh.loop_triangles)
    if not count or not mesh.uv_layers.active:
        return SMALLEST_TEXTURE
    corners = np.empty(count * 3, dtype=np.int32)
    mesh.loop_triangles.foreach_get("loops", corners)
    vertices = np.empty(count * 3, dtype=np.int32)
    mesh.loop_triangles.foreach_get("vertices", vertices)
    co = np.empty(len(mesh.vertices) * 3)
    mesh.vertices.foreach_get("co", co)
    world = np.array(obj.matrix_world)
    co = co.reshape(-1, 3) @ world[:3, :3].T
    uv = np.empty(len(mesh.loops) * 2)
    mesh.uv_layers.active.data.foreach_get("uv", uv)
    uv = uv.reshape(-1, 2)
    a, b, c = (co[vertices].reshape(-1, 3, 3)[:, k] for k in range(3))
    area = 0.5 * np.linalg.norm(np.cross(b - a, c - a), axis=1).sum()
    p, q, r = (uv[corners].reshape(-1, 3, 2)[:, k] for k in range(3))
    flat = 0.5 * np.abs((q - p)[:, 0] * (r - p)[:, 1] - (q - p)[:, 1] * (r - p)[:, 0]).sum()
    if area <= 0 or flat <= 0:
        return SMALLEST_TEXTURE
    wanted = TEXELS_PER_METER * np.sqrt(area / flat)
    size = 2 ** int(round(np.log2(wanted)))
    return int(min(max(size, SMALLEST_TEXTURE), LARGEST_TEXTURE))


def surface_maps(low, size):
    """Each texel's place on the mesh and its normal, in world space, baked from the low-poly
    mesh's own geometry. Gives float arrays of rows from the bottom, as
    Blender's images are."""
    tree = low.data.materials[0].node_tree
    output = next(n for n in tree.nodes if n.type == "OUTPUT_MATERIAL")
    surface = output.inputs["Surface"].links[0].from_socket if output.inputs["Surface"].links \
        else None
    active = tree.nodes.active
    geometry = tree.nodes.new("ShaderNodeNewGeometry")
    emission = tree.nodes.new("ShaderNodeEmission")
    tree.links.new(emission.outputs["Emission"], output.inputs["Surface"])
    bake_settings()
    for obj in bpy.context.selected_objects:
        obj.select_set(False)
    low.select_set(True)
    bpy.context.view_layer.objects.active = low
    maps = []
    for socket in ("Position", "Normal"):
        tree.links.new(geometry.outputs[socket], emission.inputs["Color"])
        image = bpy.data.images.new("map_" + socket, size, size, alpha=False, float_buffer=True)
        image.colorspace_settings.name = "Non-Color"
        node = tree.nodes.new("ShaderNodeTexImage")
        node.image = image
        tree.nodes.active = node
        bpy.ops.object.bake(type="EMIT", margin=BAKE_MARGIN, use_selected_to_active=False)
        maps.append(read(image)[:, :3].copy())
        tree.nodes.remove(node)
        bpy.data.images.remove(image)
    if surface is not None:
        tree.links.new(surface, output.inputs["Surface"])
    tree.nodes.remove(emission)
    tree.nodes.remove(geometry)
    tree.nodes.active = active
    return maps


def on_mesh(normal):
    """Which texels lie on the mesh, given their baked normals (see surface_maps)."""
    return np.linalg.norm(normal, axis=1) > ON_MESH


def sources(covered, size, position=None, normal=None, spread=SPREAD):
    """Which texel each texel takes its value from: a covered one itself; one on the mesh the
    bake missed, given each texel's place and normal (see surface_maps), the nearest covered
    texel on the mesh in 3D; the padding, the island beside it, grown outward spread texels;
    anything left, the nearest covered texel before it in memory, or after it for those at the
    start. Gives an index array, the texels' own where none is covered."""
    count = len(covered)
    index = np.where(covered, np.arange(count), -1)
    if not covered.any():
        return np.arange(count)
    if position is not None:
        from mathutils.kdtree import KDTree
        mesh = on_mesh(normal)
        known = np.flatnonzero(covered & mesh)[::FILL_STRIDE]
        if len(known):
            tree = KDTree(len(known))
            for k, texel in enumerate(known):
                tree.insert(position[texel].tolist(), k)
            tree.balance()
            for texel in np.flatnonzero(~covered & mesh):
                index[texel] = known[tree.find(position[texel].tolist())[1]]
    grid = index.reshape(size, size)
    steps = ((1, 0), (0, 1), (-1, 0), (0, -1))
    for round_ in range(spread):
        missing = grid < 0
        if not missing.any():
            break
        before = grid.copy()
        # Each round starts from another side, so the padding doesn't lean one way
        for k in range(len(steps)):
            dy, dx = steps[(round_ + k) % len(steps)]
            shifted = np.full_like(before, -1)
            # No wrapping round the image's edges
            shifted[max(dy, 0):size + min(dy, 0), max(dx, 0):size + min(dx, 0)] = \
                before[max(-dy, 0):size + min(-dy, 0), max(-dx, 0):size + min(-dx, 0)]
            take = missing & (shifted >= 0)
            grid[take] = shifted[take]
            missing &= ~take
    index = grid.ravel()
    if (index < 0).any():
        reading = np.maximum.accumulate(np.where(covered, np.arange(count), -1))
        reading[reading < 0] = np.argmax(covered)
        index[index < 0] = reading[index < 0]
    return index


def grow(values, done, size, steps):
    """Give the texels beside done ones the mean of their done neighbors' values, steps texels
    deep, in place: values is rows of channels, done which rows hold a value. Gives the grown
    done mask."""
    grid = values.reshape(size, size, -1)
    done = done.reshape(size, size).copy()
    for _ in range(steps):
        total = np.zeros_like(grid)
        count = np.zeros((size, size))
        for axis, step in ((0, 1), (0, -1), (1, 1), (1, -1)):
            shifted = np.roll(grid * done[..., None], step, axis=axis)
            near = np.roll(done, step, axis=axis)
            # No wrapping round the image's edges
            edge = [slice(None), slice(None)]
            edge[axis] = 0 if step == 1 else -1
            shifted[tuple(edge)] = 0
            near[tuple(edge)] = False
            total += shifted
            count += near
        fill = ~done & (count > 0)
        if not fill.any():
            break
        grid[fill] = total[fill] / count[fill][:, None]
        done |= fill
    return done.ravel()
