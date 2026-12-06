"""Blender side of the multi-view trial (see mv_trial.py), in two steps.

views: renders a fitted part's position and normal maps from MV-Adapter's six orthographic
cameras, as its image-and-geometry pipeline wants them, into cond.npz, with the part's centering
and scale in transform.json. Blender's world after a glTF import has MV-Adapter's own axes (z up,
the part facing -y), so its cameras carry over unchanged.

    blender -b --python trials/mv_blender.py -- views --part <part.glb> --out <folder>

project: takes the six painted views back onto the part's own UVs. Each texel takes the views
that see it, weighted by how squarely each sees it; texels no view sees take the nearest seen
texel's color on the surface, as the bakes do. Writes the new base color to base.png and renders
the part with its baked base color and with the painted one, from the front, side and back.

    blender -b --python trials/mv_blender.py -- project --part <part.glb> --out <folder>
"""
import argparse
import json
import math
import os
import sys

import bpy
import numpy as np
from mathutils import Matrix, Vector

TOOLS = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(TOOLS, "blender"))
import baking  # noqa: E402
import blend  # noqa: E402
import texels  # noqa: E402

# MV-Adapter's cameras (see its scripts/inference_ig2mv_sdxl.py): front, right, back, left, top
# and bottom, 1.8 units out, seeing -0.55 to 0.55 of a part centered and scaled to fit +-0.5
AZIMUTHS = (-90, 0, 90, 180, 90, 90)
ELEVATIONS = (0, 0, 0, 0, 89.99, -89.99)
DISTANCE = 1.8
HALF_VIEW = 0.55
PART_HALF = 0.5
SIZE = 768
# Position and normal maps' value where no part is, as MV-Adapter renders them
BACKGROUND = 0.5
# A texel counts as seen by a view when the view's rendered surface there lies this near it, in
# the scaled units above (1 is the part's largest extent)
SEEN_WITHIN = 0.008
# How a view's weight falls off as it sees a texel more edge-on: the cosine to this power. The
# top and bottom views mostly see what the side views see edge-on, and count for less
FACING_POWER = 4
WEIGHTS = (1.0, 1.0, 1.0, 1.0, 0.5, 0.5)
COND = "cond.npz"
GUIDES = "guides.npz"
# A picture's cut-out, beside it: white where the picture shows the part
CUT_SUFFIX = "_cut.png"
# Pictures painted over the guides count this many times a view where both see a texel alike,
# and see a texel when the part's surface rendered from the guide's camera lies this near it, in
# meters
PICTURE_WEIGHT = 50.0
PICTURE_SEEN_WITHIN = 0.01
TRANSFORM = "transform.json"
VIEW_IMAGE = "view_%d.png"
BASE = "base.png"
PREVIEW = "%s_%d.png"
PREVIEW_ANGLES = (0, 90, 180)


def part_meshes(path):
    objects = blend.import_glb(path)
    meshes = [obj for obj in objects if obj.type == "MESH"]
    if not meshes:
        raise SystemExit("No mesh in " + path)
    return meshes


def world_points(meshes):
    points = []
    for obj in meshes:
        co = np.empty(len(obj.data.vertices) * 3)
        obj.data.vertices.foreach_get("co", co)
        world = np.array(obj.matrix_world)
        points.append(co.reshape(-1, 3) @ world[:3, :3].T + world[:3, 3])
    return np.concatenate(points)


def camera_to_world(k):
    """MV-Adapter's get_c2w for view k, in its scaled units."""
    elevation, azimuth = math.radians(ELEVATIONS[k]), math.radians(AZIMUTHS[k])
    position = Vector((DISTANCE * math.cos(elevation) * math.cos(azimuth),
                       DISTANCE * math.cos(elevation) * math.sin(azimuth),
                       DISTANCE * math.sin(elevation)))
    look = (-position).normalized()
    right = look.cross(Vector((0, 0, 1))).normalized()
    up = right.cross(look).normalized()
    matrix = Matrix.Identity(4)
    for row in range(3):
        matrix[row][0], matrix[row][1], matrix[row][2] = right[row], up[row], -look[row]
        matrix[row][3] = position[row]
    return matrix


def emit_material(center, scale, socket):
    """A material emitting the surface's scaled position or its normal (the interpolated vertex
    normal, not turned toward the camera on back faces, as nvdiffrast gives it)."""
    material = bpy.data.materials.new("cond_" + socket)
    tree = material.node_tree
    tree.nodes.clear()
    output = tree.nodes.new("ShaderNodeOutputMaterial")
    emission = tree.nodes.new("ShaderNodeEmission")
    geometry = tree.nodes.new("ShaderNodeNewGeometry")
    tree.links.new(emission.outputs["Emission"], output.inputs["Surface"])
    if socket == "Position":
        offset = tree.nodes.new("ShaderNodeVectorMath")
        offset.operation = "SUBTRACT"
        offset.inputs[1].default_value = center
        scaled = tree.nodes.new("ShaderNodeVectorMath")
        scaled.operation = "SCALE"
        scaled.inputs["Scale"].default_value = scale
        tree.links.new(geometry.outputs["Position"], offset.inputs[0])
        tree.links.new(offset.outputs["Vector"], scaled.inputs[0])
        tree.links.new(scaled.outputs["Vector"], emission.inputs["Color"])
    else:
        # Cycles turns a back face's normal toward the ray; turn it back
        sign = tree.nodes.new("ShaderNodeMath")
        sign.operation = "MULTIPLY_ADD"
        sign.inputs[1].default_value = -2
        sign.inputs[2].default_value = 1
        flipped = tree.nodes.new("ShaderNodeVectorMath")
        flipped.operation = "SCALE"
        tree.links.new(geometry.outputs["Backfacing"], sign.inputs[0])
        tree.links.new(geometry.outputs["Normal"], flipped.inputs[0])
        tree.links.new(sign.outputs["Value"], flipped.inputs["Scale"])
        tree.links.new(flipped.outputs["Vector"], emission.inputs["Color"])
    return material


def views(args):
    meshes = part_meshes(args.part)
    points = world_points(meshes)
    center = (points.max(0) + points.min(0)) / 2
    scale = PART_HALF / float(np.abs(points - center).max())
    os.makedirs(args.out, exist_ok=True)
    with open(os.path.join(args.out, TRANSFORM), "w") as f:
        json.dump({"center": center.tolist(), "scale": scale}, f)

    scene = bpy.context.scene
    baking.enable_gpu()
    scene.cycles.samples = 1
    scene.cycles.use_denoising = False
    scene.cycles.filter_width = 0.01
    scene.cycles.max_bounces = 0
    scene.render.film_transparent = True
    scene.render.resolution_x = scene.render.resolution_y = SIZE
    scene.render.image_settings.file_format = "OPEN_EXR"
    scene.render.image_settings.color_depth = "32"
    scene.view_settings.view_transform = "Standard"
    scene.world = bpy.data.worlds.new("black")
    scene.world.color = (0, 0, 0)
    camera = bpy.data.objects.new("camera", bpy.data.cameras.new("camera"))
    camera.data.type = "ORTHO"
    camera.data.ortho_scale = 2 * HALF_VIEW / scale
    camera.data.clip_start = 0.1 / scale
    camera.data.clip_end = 100 / scale
    scene.collection.objects.link(camera)
    scene.camera = camera

    maps = {}
    for socket in ("Position", "Normal"):
        material = emit_material(Vector(center), scale, socket)
        for obj in meshes:
            obj.data.materials.clear()
            obj.data.materials.append(material)
        rendered, masks = [], []
        for k in range(len(AZIMUTHS)):
            matrix = camera_to_world(k)
            matrix.translation = matrix.translation / scale + Vector(center)
            camera.matrix_world = matrix
            path = os.path.join(args.out, "cond_%s_%d.exr" % (socket.lower(), k))
            scene.render.filepath = path
            bpy.ops.render.render(write_still=True)
            image = bpy.data.images.load(path)
            pixels = texels.read(image).reshape(SIZE, SIZE, 4)[::-1]
            bpy.data.images.remove(image)
            os.remove(path)
            masks.append(pixels[..., 3] > 0.5)
            rendered.append(pixels[..., :3])
        maps[socket] = np.stack(rendered)
        maps["mask"] = np.stack(masks)
    mask = maps["mask"][..., None]
    # As MV-Adapter feeds them: position + 0.5 and normal / 2 + 0.5, both clamped, with the
    # background's raw value of 0 given the same offsets
    position = np.where(mask, np.clip(maps["Position"] + 0.5, 0, 1), BACKGROUND)
    normal = maps["Normal"] / np.maximum(np.linalg.norm(maps["Normal"], axis=-1,
                                                        keepdims=True), 1e-6)
    normal = np.where(mask, np.clip(normal / 2 + 0.5, 0, 1), BACKGROUND)
    np.savez_compressed(os.path.join(args.out, COND), position=position.astype(np.float32),
                        normal=normal.astype(np.float32), mask=maps["mask"],
                        surface=maps["Position"].astype(np.float32))
    print("[mv] views rendered, scale %.4f" % scale)
    if args.guides:
        guide_maps(args, meshes, camera)


def guide_ray(guide, column, row):
    """Where a guide picture's pixel looks from, in Blender space (see guide.json's "pixel")."""
    size, view, roll = guide["size"], guide["view"], math.radians(guide["roll"])
    across = ((column + 0.5) / size - 0.5) * view
    up = (0.5 - (row + 0.5) / size) * view
    right = np.array(guide["right"], dtype=float)
    return (right * (guide["middleX"] * right[0] + across * math.cos(roll) + up * math.sin(roll))
            + np.array([0, 0, guide["middleHeight"] - across * math.sin(roll)
                        + up * math.cos(roll)]))


def guide_pixels(guide, points):
    """The guide picture's column and row (fractional, pixel centers at .5) each point lands on."""
    size, view = guide["size"], guide["view"]
    roll = math.radians(guide["roll"])
    right = np.array(guide["right"], dtype=float)
    along = points @ right - guide["middleX"] * right[0]
    height = points[:, 2] - guide["middleHeight"]
    across = along * math.cos(roll) - height * math.sin(roll)
    up = along * math.sin(roll) + height * math.cos(roll)
    return (across / view + 0.5) * size, (0.5 - up / view) * size


def guide_maps(args, meshes, camera):
    """The part's surface as each guide camera sees it (world positions and where it is), for
    taking the pictures painted over those guides back onto it."""
    scene = bpy.context.scene
    material = emit_material(Vector((0, 0, 0)), 1.0, "Position")
    for obj in meshes:
        obj.data.materials.clear()
        obj.data.materials.append(material)
    maps = {}
    for folder in args.guides.split(","):
        with open(os.path.join(folder, "guide.json")) as f:
            guide = json.load(f)
        size = guide["size"]
        look = np.array(guide["look"], dtype=float)
        camera.data.ortho_scale = guide["view"]
        camera.data.clip_start = 0.01
        camera.data.clip_end = 100
        middle = guide_ray(guide, size / 2 - 0.5, size / 2 - 0.5)
        camera.location = Vector((middle - look * 10).tolist())
        camera.rotation_euler = Vector(look.tolist()).to_track_quat("-Z", "Y").to_euler()
        scene.render.resolution_x = scene.render.resolution_y = size
        path = os.path.join(args.out, "guide_%s.exr" % guide["from"])
        scene.render.filepath = path
        bpy.ops.render.render(write_still=True)
        image = bpy.data.images.load(path)
        pixels = texels.read(image).reshape(size, size, 4)[::-1]
        bpy.data.images.remove(image)
        os.remove(path)
        maps[guide["from"] + "_surface"] = pixels[..., :3].astype(np.float32)
        maps[guide["from"] + "_mask"] = pixels[..., 3] > 0.5
        maps[guide["from"] + "_guide"] = np.array(json.dumps(guide))
        # The render's own pixel for the middle of the part must be where guide_pixels puts it
        rows, columns = np.where(maps[guide["from"] + "_mask"])
        k = len(rows) // 2
        found = guide_pixels(guide, pixels[rows[k], columns[k], :3][None])
        print("[mv] %s guide: %d pixels, check (%.1f, %.1f) against (%d, %d)"
              % (guide["from"], len(rows), found[0][0] - 0.5, found[1][0] - 0.5, columns[k],
                 rows[k]))
    np.savez_compressed(os.path.join(args.out, GUIDES), **maps)


def base_image(obj):
    material = obj.active_material
    bsdf = next(n for n in material.node_tree.nodes if n.type == "BSDF_PRINCIPLED")
    link = bsdf.inputs["Base Color"].links[0]
    node = link.from_node
    while node.type != "TEX_IMAGE":
        node = next(i.links[0].from_node for i in node.inputs if i.links)
    return node


def project(args):
    meshes = part_meshes(args.part)
    low = max(meshes, key=lambda obj: len(obj.data.polygons))
    with open(os.path.join(args.out, TRANSFORM)) as f:
        transform = json.load(f)
    center, scale = np.array(transform["center"]), transform["scale"]
    cond = np.load(os.path.join(args.out, COND))
    surface, mask = cond["surface"], cond["mask"]
    node = base_image(low)
    baked = node.image
    size = baked.size[0]
    baking.enable_gpu()
    texels.bake_settings()
    position, normal = texels.surface_maps(low, size)
    on = texels.on_mesh(normal)
    unit = normal / np.maximum(np.linalg.norm(normal, axis=1, keepdims=True), 1e-6)
    scaled = (position - center) * scale

    total = np.zeros((size * size, 3))
    weight = np.zeros(size * size)
    for k in range(len(AZIMUTHS)):
        image = bpy.data.images.load(os.path.join(args.out, VIEW_IMAGE % k))
        image.colorspace_settings.name = "Non-Color"
        painted = texels.read(image).reshape(SIZE, SIZE, -1)[::-1, :, :3]
        bpy.data.images.remove(image)
        matrix = np.array(camera_to_world(k))
        to_camera = np.linalg.inv(matrix)
        local = scaled @ to_camera[:3, :3].T + to_camera[:3, 3]
        x = (local[:, 0] + HALF_VIEW) / (2 * HALF_VIEW) * SIZE
        y = (HALF_VIEW - local[:, 1]) / (2 * HALF_VIEW) * SIZE
        inside = on & (x >= 0) & (x < SIZE - 1) & (y >= 0) & (y < SIZE - 1)
        column, row = np.clip(x.astype(int), 0, SIZE - 1), np.clip(y.astype(int), 0, SIZE - 1)
        seen = inside & mask[k][row, column] & (
            np.linalg.norm(surface[k][row, column] - scaled, axis=1) < SEEN_WITHIN)
        facing = np.clip(unit @ matrix[:3, 2], 0, 1) ** FACING_POWER * WEIGHTS[k]
        w = np.where(seen, facing, 0)
        # Bilinear lookup of the painted view
        fx, fy = x - np.floor(x), y - np.floor(y)
        c0, r0 = np.clip(np.floor(x).astype(int), 0, SIZE - 2), np.clip(np.floor(y).astype(int),
                                                                        0, SIZE - 2)
        color = (painted[r0, c0] * ((1 - fx) * (1 - fy))[:, None]
                 + painted[r0, c0 + 1] * (fx * (1 - fy))[:, None]
                 + painted[r0 + 1, c0] * ((1 - fx) * fy)[:, None]
                 + painted[r0 + 1, c0 + 1] * (fx * fy)[:, None])
        total += color * w[:, None]
        weight += w
        print("[mv] view %d sees %d texels" % (k, int(seen.sum())))
    if args.pictures:
        pictures(args, position, unit, on, total, weight)
    covered = weight > 1e-4
    colors = np.ones((size * size, 4))
    colors[covered, :3] = total[covered] / weight[covered, None]
    sources = texels.sources(covered, size, position, normal)
    colors = colors[sources]
    painted_image = blend.new_image(baked.name + "_painted", size, "sRGB")
    texels.write(painted_image, colors)
    painted_image.filepath_raw = os.path.join(args.out, BASE)
    painted_image.file_format = "PNG"
    painted_image.save()
    print("[mv] %.1f%% of the part's texels seen by a view"
          % (100.0 * covered.sum() / max(int(on.sum()), 1)))

    shown = tinted(baked, args.masks, json.loads(args.tints)) if args.masks else baked
    previews(args.out, meshes, node, shown, painted_image)


def load_pixels(path, colorspace="Non-Color"):
    image = bpy.data.images.load(path)
    image.colorspace_settings.name = colorspace
    width, height = image.size
    pixels = texels.read(image).reshape(height, width, -1)[::-1]
    bpy.data.images.remove(image)
    return pixels


def pictures(args, position, unit, on, total, weight):
    """Adds the pictures painted over the guides (the picked front, a back) to the views' colors:
    each texel a picture's camera sees, inside the picture's cut-out, takes it at PICTURE_WEIGHT
    times a view's weight, so where a picture sees the part well the views only fill in."""
    maps = np.load(os.path.join(args.out, GUIDES))
    for item in args.pictures.split(","):
        side, path = item.split("=", 1)
        guide = json.loads(str(maps[side + "_guide"]))
        surface, mask = maps[side + "_surface"], maps[side + "_mask"]
        size = guide["size"]
        painted = load_pixels(path)[..., :3]
        cut = load_pixels(os.path.splitext(path)[0] + CUT_SUFFIX)[..., 0] > 0.5
        if painted.shape[0] != size:
            raise SystemExit("%s is %d pixels, its guide %d" % (path, painted.shape[0], size))
        x, y = guide_pixels(guide, position)
        inside = on & (x >= 0) & (x < size - 1) & (y >= 0) & (y < size - 1)
        column, row = np.clip(x.astype(int), 0, size - 1), np.clip(y.astype(int), 0, size - 1)
        seen = (inside & mask[row, column] & cut[row, column]
                & (np.linalg.norm(surface[row, column] - position, axis=1)
                   < PICTURE_SEEN_WITHIN))
        facing = np.clip(unit @ -np.array(guide["look"], dtype=float), 0, 1) ** FACING_POWER
        w = np.where(seen, facing * PICTURE_WEIGHT, 0)
        c0 = np.clip(np.floor(x - 0.5).astype(int), 0, size - 2)
        r0 = np.clip(np.floor(y - 0.5).astype(int), 0, size - 2)
        fx, fy = (x - 0.5 - c0).clip(0, 1), (y - 0.5 - r0).clip(0, 1)
        color = (painted[r0, c0] * ((1 - fx) * (1 - fy))[:, None]
                 + painted[r0, c0 + 1] * (fx * (1 - fy))[:, None]
                 + painted[r0 + 1, c0] * ((1 - fx) * fy)[:, None]
                 + painted[r0 + 1, c0 + 1] * (fx * fy)[:, None])
        total += color * w[:, None]
        weight += w
        print("[mv] %s picture sees %d texels" % (side, int(seen.sum())))


def tinted(baked, masks, tints):
    """The baked base color as the part shows by default: its tint groups are white in it, each
    taking its default tint where its mask channel picks it (tints.TINT_DETAIL is 0)."""
    size = baked.size[0]
    pixels = texels.read(baked).copy()
    mask = bpy.data.images.load(masks)
    mask.colorspace_settings.name = "Non-Color"
    if mask.size[0] != size:
        mask.scale(size, size)
    picks = texels.read(mask)
    factor = np.ones((len(pixels), 3))
    for channel, color in tints.items():
        k = "rgba".index(channel)
        tint = np.array([int(color[i:i + 2], 16) / 255 for i in (1, 3, 5)])
        factor *= 1 - picks[:, k:k + 1] * (1 - tint)
    pixels[:, :3] *= factor
    image = blend.new_image(baked.name + "_tinted", size, "sRGB")
    texels.write(image, pixels)
    return image


def previews(folder, meshes, node, baked, painted):
    scene = bpy.context.scene
    baking.enable_gpu()
    scene.cycles.samples = 32
    scene.render.film_transparent = False
    scene.render.resolution_x, scene.render.resolution_y = 600, 800
    scene.render.image_settings.file_format = "PNG"
    scene.render.image_settings.color_depth = "8"
    scene.view_settings.view_transform = "Standard"
    scene.world = bpy.data.worlds.new("preview")
    scene.world.color = (0.6, 0.6, 0.6)
    sun = bpy.data.objects.new("sun", bpy.data.lights.new("sun", "SUN"))
    sun.data.energy = 2.0
    sun.rotation_euler = (math.radians(50), 0, math.radians(-30))
    scene.collection.objects.link(sun)
    # A weaker light from behind, so the back shows its colors too
    back = bpy.data.objects.new("back", bpy.data.lights.new("back", "SUN"))
    back.data.energy = 1.2
    back.rotation_euler = (math.radians(-50), 0, math.radians(20))
    scene.collection.objects.link(back)
    points = world_points(meshes)
    center = Vector(((points.max(0) + points.min(0)) / 2).tolist())
    extent = float((points.max(0) - points.min(0)).max())
    camera = bpy.data.objects.new("preview", bpy.data.cameras.new("preview"))
    camera.data.type = "ORTHO"
    camera.data.ortho_scale = extent * 1.15
    scene.collection.objects.link(camera)
    scene.camera = camera
    for label, image in (("baked", baked), ("painted", painted)):
        node.image = image
        for i, angle in enumerate(PREVIEW_ANGLES):
            a = math.radians(angle)
            camera.location = center + Vector((math.sin(a), -math.cos(a), 0)) * extent * 3
            camera.rotation_euler = (center - camera.location).to_track_quat("-Z", "Y").to_euler()
            scene.render.filepath = os.path.join(folder, PREVIEW % (label, i))
            bpy.ops.render.render(write_still=True)


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    parser = argparse.ArgumentParser()
    parser.add_argument("step", choices=("views", "project"))
    parser.add_argument("--part", required=True)
    parser.add_argument("--out", required=True)
    parser.add_argument("--masks", help="The part's tint mask, for the baked previews.")
    parser.add_argument("--tints", default="{}", help="Its default tints, as JSON.")
    parser.add_argument("--guides", help="views: guide folders (comma separated) whose cameras "
                        "the part is also rendered from.")
    parser.add_argument("--pictures", help="project: pictures painted over those guides, as "
                        "<from>=<png>,..., each beside a <png stem>_cut.png of where it is the part.")
    args = parser.parse_args(argv)
    bpy.ops.wm.read_factory_settings(use_empty=True)
    (views if args.step == "views" else project)(args)


main()
