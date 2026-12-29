"""Bake a weighted garment's textures (see weight_layer.py), and make its colors recolorable.

The garment was rebuilt while being shaped, so it is unwrapped afresh and baked as hats are
(baking.py's bake: base color through emission, normals, and an ORM map of occlusion with
the mannequin left out, roughness and metalness), from the garment pushed out at full detail:
shape_layer.py's pushed.glb lies where the rebuilt garment does, where the cut figure, which
doesn't, gave blotchy, jagged normals. Only its faces facing the garment's way bake, and the
occlusion comes from the garment itself, since TRELLIS's sheets have an inner side; metalness
is cleared, as garments are cloth (see cloth_orm). TRELLIS.2's colors can't be trusted everywhere, though:
where the garment came from inside the figure's body, like sleeves over thin arms, TRELLIS
painted the bare mannequin's gray, and it makes up its own colors for the back (a cream shirt
came out tan behind). So the picked image colors the whole garment: what the front camera saw
exactly as it was generated, and the sides and back with the image's color at the same place,
blurred over the garment alone so buttons and pockets don't print through to the back and the
background and the mannequin's skin don't bleed in. Wrinkles still come from the baked normals. Texels the
image doesn't reach take the colors of the nearest texels it does, on the garment, as TRELLIS's
are often dark there. A picture of the garment from behind (partgen_lib/backs.py), when
the fit has one, colors what faces the back camera the same way, so the back is no longer the
front's blur. The base color is then split into tint groups.

    blender -b --python bake_layer.py -- --weighted <weighted.blend> --figure <garment.glb>
        --image <picked.png> --painted <painted.png> --guide <guide.json> --out <folder>
        --name <id> [--size 1024] [--back-image <png> --back-painted <png>
        --back-colored <png> --back-guide <guide.json>]

writes baked.glb (the garment with its textures, skinned to the rig), <id>_masks/ with the tint
mask, bake.json (the tint groups' default colors) and renders preview_8.png and preview_9.png:
the garment on the mannequin from the front and back.
"""

import argparse
import json
import os
import pathlib
import sys

import bmesh
import bpy
import numpy as np
from mathutils.bvhtree import BVHTree
from mathutils.kdtree import KDTree

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import texels  # noqa: E402
import blend  # noqa: E402
from blend import blurred, grown, import_figure, read_image, render  # noqa: E402
import baking  # noqa: E402
import tints  # noqa: E402

# How much a texel must face the front camera to take the image's color, as the size of its
# normal's share pointing at the camera; the image's color fades in up to FRONT_FULL
FRONT_START = 0.15
FRONT_FULL = 0.45
# The blur that keeps the image's details off the back and sides, in image pixels
BLUR = 12
# How far bake rays reach, as a share of the garment's size: about 2 cm on a 2 m garment,
# between the pushed garment it bakes from and the rebuilt one, which lie within millimeters
BAKE_REACH = 0.01
# How far outside the painted area a texel may land and still take the image's color, in image
# pixels: shaping and TRELLIS's small errors move the garment's outline a little
REACH = 20
# The least share of colored pixels round a texel's place in the image, under the blur, for it to
# take the image's color; texels with less take their neighbors' on the garment
COLORED_LEAST = 0.05
# Texels the image doesn't reach take the mean of this many of the nearest that it does, nearest
# on the garment in 3D, from every this many'th of those (enough, and much quicker)
FILL_NEIGHBORS = 8
FILL_STRIDE = 4
# How far a baked normal may lean from the garment's own, in degrees. Folds in the cloth lean
# less; more comes from pushed.glb's crumpled patches, where TRELLIS's sleeves lay inside the
# arm, and from rays at UV island edges finding the next surface over: dark, jagged marks
MAX_LEAN = 40
# A face of pushed.glb bakes only if it faces about the way the garment does where it lies:
# the least share of its normal along the garment's. Less is TRELLIS's inner sheet, or cloth
# folded over where pushing crumpled it, like sleeves that lay inside the arm
SAME_WAY = 0.3
# How far under a garment's face more of the garment may lie, in meters, for the face to be a
# flap folded over it, and how many texels past a flap face's edges its flat normals reach
FLAP_DEPTH = 0.03
FLAP_MARGIN = 2
FLAP_NEAR = 0.04


def blurred_over(rgb, mask, radius):
    """A blur of an image counting only the pixels in a mask, so nothing outside it bleeds in."""
    weight = blurred(mask[..., None].astype(np.float64), radius)
    return blurred(rgb * mask[..., None], radius) / np.maximum(weight, 1e-6)


# Each texel's place and normal on the garment, shared with bake_body and variant_layer
surface_maps = texels.surface_maps


def picture_colors(picked, painted, colored, guide, position):
    """What a picture painted over a guide gives each texel: whether its place in the picture is
    near enough the painted area for the picture to color it, whether it is inside the colored
    pixels, the picture's color there exactly, and blurred over the colored pixels."""
    size = guide["size"]
    right = np.array(guide.get("right", (1, 0, 0)), dtype=float)
    along = position @ right - guide.get("middleX", 0.0) * right[0]
    column = np.floor((along / guide["view"] + 0.5) * size).astype(int)
    row = np.floor(((guide["middleHeight"] - position[:, 2]) / guide["view"] + 0.5) * size)
    row = row.astype(int)
    # Texels the bake from pushed.glb missed still have their place, baked from the garment itself
    on_image = (column >= 0) & (column < size) & (row >= 0) & (row < size)
    near = grown(painted, REACH)
    on_image[on_image] &= near[row[on_image], column[on_image]]
    # And near enough the colored pixels for their blur to reach: a robe's cuff over the bare hands
    # lay too far from them, and its blur, divided by next to nothing, came out black
    reached = blurred(colored[..., None].astype(np.float64), max(BLUR, REACH))[..., 0]
    on_image[on_image] &= reached[row[on_image], column[on_image]] > COLORED_LEAST
    inside = np.zeros_like(on_image)
    inside[on_image] = colored[row[on_image], column[on_image]]
    exact = np.zeros((len(position), 3))
    soft = np.zeros((len(position), 3))
    exact[on_image] = picked[row[on_image], column[on_image]]
    # Blurred wide enough to reach past the outline, so texels just outside take the garment's
    soft[on_image] = blurred_over(picked, colored, max(BLUR, REACH))[row[on_image],
                                                                     column[on_image]]
    return on_image, inside, exact, soft


def facing_share(toward):
    """How much of a picture's exact color a texel takes, from its normal's share pointing at the
    picture's camera (see FRONT_START)."""
    return np.clip((toward - FRONT_START) / (FRONT_FULL - FRONT_START), 0, 1)


def paint_from_image(base_image, covered, position, normal, picked, painted, guide,
                     colored=None, back=None):
    """Color the baked base color from the picked image: what faced the front camera exactly,
    the rest with the image blurred over the garment. The colors come from the colored pixels
    only (by default the painted ones): painted texels outside them, like a robe's cuffs over
    the bare hands, take the blur of the colored ones round them. With a back picture (its
    image, painted and colored pixels and guide, see partgen_lib/backs.py), what faces the back
    camera takes it exactly in the same way, and the sides blend the two pictures' blurs by which
    way they face, rather than the front's blur standing in for the back. Gives how many texels
    took a picture exactly (the front, then the back), and how many took one at all."""
    colored = painted if colored is None else colored
    pixels = texels.read(base_image).reshape(-1, 4)
    on_image, inside, exact, soft = picture_colors(picked, painted, colored, guide, position)
    # The body faces -Y, toward the front camera
    facing = facing_share(-normal[:, 1])
    facing[~inside] = 0
    back_facing = np.zeros_like(facing)
    back_exact = np.zeros_like(exact)
    if back is not None:
        back_picked, back_painted, back_colored, back_guide = back
        back_on, back_inside, back_exact, back_soft = picture_colors(
            back_picked, back_painted, back_colored, back_guide, position)
        back_facing = facing_share(normal[:, 1])
        back_facing[~back_inside] = 0
        # Each picture's blur counts as much as the texel faces its camera, from all of it facing
        # one to all of it facing the other
        front_share = np.where(on_image, (1 - normal[:, 1]) / 2, 0)
        back_share = np.where(back_on, (1 + normal[:, 1]) / 2, 0)
        both = front_share + back_share
        either = both > 1e-6
        soft[either] = ((soft * front_share[:, None] + back_soft * back_share[:, None])[either]
                        / both[either, None])
        on_image = on_image | back_on
    # Texels too far outside the outline for the image to reach take the colors of the nearest
    # texels it does reach rather than the bake's, which is TRELLIS's and often dark there, or
    # missing. One typical color for them all left a flat, lighter patch with speckled edges
    # where the back of a blazer's shoulder projected onto the neck in the image
    rest = soft.copy()
    on_mesh = np.linalg.norm(normal, axis=1) > 0.5
    unreached = np.flatnonzero(on_mesh & ~on_image)
    reached = np.flatnonzero(on_image & on_mesh)[::FILL_STRIDE]
    if len(unreached) and len(reached):
        tree = KDTree(len(reached))
        for i, texel in enumerate(reached):
            tree.insert(position[texel].tolist(), i)
        tree.balance()
        for texel in unreached:
            near = tree.find_n(position[texel].tolist(), FILL_NEIGHBORS)
            rest[texel] = soft[reached[[i for _, i, _ in near]]].mean(0)
    elif len(unreached):
        rest[unreached] = np.median(picked[colored], axis=0) if colored.any() \
            else pixels[covered, :3].mean(0)
    # Only the texels on the garment: the bake's padding round each island has no place on it,
    # and painted it came out black, a tint group of its own that bled into the islands' edges
    # as black specks. The caller gives it the colors of the island beside it (baking.grow_baked)
    # A texel faces one camera or the other, never both (FRONT_START is above 0)
    color = (exact * facing[:, None] + back_exact * back_facing[:, None]
             + rest * (1 - facing - back_facing)[:, None])
    pixels[on_mesh, :3] = color[on_mesh]
    base_image.pixels.foreach_set(pixels.ravel().astype(np.float32))
    return int((facing > 0).sum()), int((back_facing > 0).sum()), int(on_image.sum())


def face_out(normal_image, max_lean=MAX_LEAN):
    """Turn a baked normal map's texels that point into the surface back out, and lean none
    more than MAX_LEAN. TRELLIS's meshes are sheets with two sides, half their faces looking
    inward, and a bake ray that lands on one of those bakes its normal reversed, which shades
    flat and pale, like a hole. Gives how many texels were reversed."""
    pixels = texels.read(normal_image).reshape(-1, 4)
    tangent = pixels[:, :3] * 2 - 1
    reversed_ = tangent[:, 2] < 0
    tangent[reversed_] = -tangent[reversed_]
    across = np.linalg.norm(tangent[:, :2], axis=1)
    lean = np.arctan2(across, tangent[:, 2]) > np.radians(max_lean)
    tangent[lean, :2] *= (np.sin(np.radians(max_lean)) / np.maximum(across[lean], 1e-6))[:, None]
    tangent[lean, 2] = np.cos(np.radians(max_lean))
    pixels[:, :3] = (tangent + 1) / 2
    normal_image.pixels.foreach_set(pixels.ravel().astype(np.float32))
    # The bake packed the map already; pack it again so the export takes these pixels
    normal_image.pack()
    return int(reversed_.sum())


def fill_normals(normal_image, covered, low, path, size):
    """Bake normals from the rebuilt garment into the texels the figure didn't cover, where
    shape_layer.py left out cloth that started inside the body. Gives how many texels took
    them."""
    rebuilt = import_figure(path)
    tree = low.data.materials[0].node_tree
    active = tree.nodes.active
    image = blend.new_image(normal_image.name + "_rebuilt", size, "Non-Color", baking.FLAT_NORMAL)
    node = baking.bake_into("NORMAL", rebuilt, low, tree, image)
    tree.nodes.remove(node)
    tree.nodes.active = active
    pixels = texels.read(normal_image).reshape(-1, 4)
    pixels[~covered] = texels.read(image).reshape(-1, 4)[~covered]
    normal_image.pixels.foreach_set(pixels.ravel().astype(np.float32))
    bpy.data.images.remove(image)
    bpy.data.objects.remove(rebuilt)
    return int((~covered).sum())


def outer_faces(high, low):
    """Keep only the faces of the figure baked from that face the way the garment does where they
    lie (see SAME_WAY). Gives how many were dropped."""
    garment = low.matrix_world
    tree = BVHTree.FromPolygons([garment @ v.co for v in low.data.vertices],
                                [tuple(p.vertices) for p in low.data.polygons])
    mesh = bmesh.new()
    mesh.from_mesh(high.data)
    mesh.transform(high.matrix_world)
    drop = []
    for face in mesh.faces:
        _, normal, _, _ = tree.find_nearest(face.calc_center_median())
        if normal is not None and face.normal.dot(normal) < SAME_WAY:
            drop.append(face)
    bmesh.ops.delete(mesh, geom=drop, context="FACES")
    mesh.transform(high.matrix_world.inverted())
    mesh.to_mesh(high.data)
    mesh.free()
    return len(drop)


def flap_faces(low):
    """The garment's faces lying over more of itself, within FLAP_DEPTH along their normals
    (flaps folded back over it, like a jacket's lapels, see flaps.py), and those within
    FLAP_NEAR of them."""
    from mathutils.bvhtree import BVHTree
    tree = BVHTree.FromPolygons([v.co for v in low.data.vertices],
                                [tuple(p.vertices) for p in low.data.polygons])
    found = []
    for polygon in low.data.polygons:
        start = polygon.center - polygon.normal * 1e-4
        hit = tree.ray_cast(start, -polygon.normal, FLAP_DEPTH)
        if hit[0] is not None and hit[2] != polygon.index:
            found.append(polygon.index)
    if not found:
        return found
    # And the garment around and under them, where the generated figure's crumpled lapels lay
    from mathutils.kdtree import KDTree
    near = KDTree(len(found))
    for k, index in enumerate(found):
        near.insert(low.data.polygons[index].center, k)
    near.balance()
    return [p.index for p in low.data.polygons
            if near.find(p.center)[2] <= FLAP_NEAR]


def flatten_flaps(low, normal_image):
    """Give flaps folded over the garment flat baked normals: the bake finds the generated
    figure's crumpled lapels under them, which shaded them in blotches, where a pressed lapel
    is smooth. Gives how many texels were flattened."""
    faces = set(flap_faces(low))
    if not faces:
        return 0
    size = normal_image.size[0]
    pixels = texels.read(normal_image).reshape(size, size, 4)
    uv = low.data.uv_layers.active.data
    low.data.calc_loop_triangles()
    flat = np.zeros((size, size), dtype=bool)
    for triangle in low.data.loop_triangles:
        if triangle.polygon_index not in faces:
            continue
        corners = np.array([uv[k].uv[:] for k in triangle.loops]) * size
        lo = np.floor(corners.min(0)).astype(int) - FLAP_MARGIN
        hi = np.ceil(corners.max(0)).astype(int) + FLAP_MARGIN
        lo, hi = np.clip(lo, 0, size - 1), np.clip(hi, 0, size - 1)
        xs, ys = np.meshgrid(np.arange(lo[0], hi[0] + 1) + 0.5, np.arange(lo[1], hi[1] + 1) + 0.5)
        a, b, c = corners
        d = (b[1] - c[1]) * (a[0] - c[0]) + (c[0] - b[0]) * (a[1] - c[1])
        if abs(d) < 1e-12:
            continue
        w0 = ((b[1] - c[1]) * (xs - c[0]) + (c[0] - b[0]) * (ys - c[1])) / d
        w1 = ((c[1] - a[1]) * (xs - c[0]) + (a[0] - c[0]) * (ys - c[1])) / d
        # A little past the edges, so the padding the bake left around islands goes too
        slack = FLAP_MARGIN / max(np.linalg.norm(b - a), np.linalg.norm(c - a), 1)
        inside = (w0 >= -slack) & (w1 >= -slack) & (1 - w0 - w1 >= -slack)
        flat[ys[inside].astype(int), xs[inside].astype(int)] = True
    pixels[flat, :3] = baking.FLAT_NORMAL[:3]
    normal_image.pixels.foreach_set(pixels.ravel().astype(np.float32))
    normal_image.pack()
    return int(flat.sum())


def cloth_orm(orm_image, low, hidden, size):
    """Redo the ORM map's occlusion from the garment itself, and clear its metalness. TRELLIS's
    sheets have two sides a few millimeters apart, and an occlusion ray from the inner one finds
    the outer one right away: occlusion baked from pushed.glb came out black in patches. And a
    garment is cloth, where TRELLIS's metalness (0.86 on a navy blazer) shades it as dark metal,
    and its roughness, which TRELLIS left in patches that shone as pale blotches, is one value:
    the garment's median.
    Gives the mean occlusion over the garment's texels."""
    tree = low.data.materials[0].node_tree
    active = tree.nodes.active
    image = blend.new_image(orm_image.name + "_low", size, "Non-Color", (1, 1, 1, 1))
    node = tree.nodes.new("ShaderNodeTexImage")
    node.image = image
    tree.nodes.active = node
    for obj in hidden:
        obj.hide_render = True
    blend.select_only(low)
    texels.bake_settings(texels.OCCLUSION_SAMPLES)
    bpy.ops.object.bake(type="AO", margin=texels.BAKE_MARGIN)
    texels.bake_settings()
    for obj in hidden:
        obj.hide_render = False
    tree.nodes.remove(node)
    tree.nodes.active = active
    occlusion = texels.read(image).reshape(-1, 4)[:, 0]
    pixels = texels.read(orm_image).reshape(-1, 4)
    pixels[:, 0] = occlusion
    pixels[:, 2] = 0
    pixels[:, 1] = np.median(pixels[occlusion < 1, 1]) if (occlusion < 1).any() else pixels[:, 1]
    orm_image.pixels.foreach_set(pixels.ravel().astype(np.float32))
    orm_image.pack()
    bpy.data.images.remove(image)
    return float(occlusion[occlusion < 1].mean()) if (occlusion < 1).any() else 1.0


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    for name in ("--weighted", "--figure", "--image", "--painted", "--guide", "--out", "--name"):
        parser.add_argument(name, required=True)
    parser.add_argument("--max-lean", type=float, default=MAX_LEAN, help="How far a baked "
                        "normal may lean, in degrees: less for a garment built from the skin, "
                        "whose smooth surface shows TRELLIS's crumples as blotches.")
    parser.add_argument("--colored", help="Which painted pixels the garment's colors come from "
                        "(see paint_from_image); by default all of them.")
    parser.add_argument("--rebuilt", help="The rebuilt garment (shape_layer.py's rebuilt.glb), "
                        "for normals where the figure has none.")
    parser.add_argument("--back-image", help="A picture of the garment from behind, painted over "
                        "--back-guide's render (see paint_from_image).")
    for name in ("--back-painted", "--back-colored", "--back-guide"):
        parser.add_argument(name, help="With --back-image: its painted and colored pixels "
                            "(partgen_lib.masks.back_area) and its guide.json.")
    parser.add_argument("--tint-smallest", type=float, default=tints.TINT_SMALLEST,
                        help="The smallest share of the texels a tint group keeps (see "
                             "tints.TINT_SMALLEST).")
    parser.add_argument("--size", type=int, default=None,
                        help="Texture size; by default from the garment's area (see "
                        "texels.texture_size)")
    args = parser.parse_args(argv)
    out = pathlib.Path(args.out)

    bpy.ops.wm.open_mainfile(filepath=os.path.abspath(args.weighted))
    armature = next(o for o in bpy.data.objects if o.type == "ARMATURE")
    # The mannequin's saved pose lifts its root bone about 3 cm, which weight_layer.py's reset
    # (rotations only) keeps. Posed, the garment would bake 3 cm from pushed.glb, past the bake
    # rays' reach, and its texels would land 3 cm off in the image
    armature.data.pose_position = "REST"
    low = bpy.data.objects["garment"]
    low.name = args.name
    # The part names its mesh by this, as file.glb#name
    low.data.name = args.name
    bodies = [o for o in bpy.data.objects
              if o.type == "MESH" and o is not low and o.parent is armature]
    low.data.materials.clear()
    blend.select_only(low)
    texels.unwrap(low)

    # A garment's surfaces lie close together, like a leg beside the other or an arm beside the
    # body, so bake rays reach only a little way, not the hat's share of the size
    baking.BAKE_REACH = BAKE_REACH
    high = import_figure(args.figure)
    inner = outer_faces(high, low)
    args.size = args.size or texels.texture_size(low)
    base_image, covered = baking.bake(high, low, args.name, args.size, bodies)
    filled = 0
    if args.rebuilt:
        filled = fill_normals(bpy.data.images["%s_normal" % args.name], covered, low,
                              args.rebuilt, args.size)
    reversed_ = face_out(bpy.data.images["%s_normal" % args.name], args.max_lean)
    flattened = flatten_flaps(low, bpy.data.images["%s_normal" % args.name])
    occlusion = cloth_orm(bpy.data.images["%s_orm" % args.name], low, bodies + [high],
                          args.size)
    position, normal = surface_maps(low, args.size)
    with open(args.guide, encoding="utf-8") as file:
        guide = json.load(file)
    picked = read_image(args.image)
    painted = read_image(args.painted)[..., 0] > 0.5
    colored = read_image(args.colored)[..., 0] > 0.5 if args.colored else None
    if colored is not None and not colored.any():
        colored = None
    back = None
    if args.back_image:
        with open(args.back_guide, encoding="utf-8") as file:
            back_guide = json.load(file)
        back = (read_image(args.back_image), read_image(args.back_painted)[..., 0] > 0.5,
                read_image(args.back_colored)[..., 0] > 0.5, back_guide)
    front, back_texels, replaced = paint_from_image(base_image, covered, position, normal,
                                                    picked, painted, guide, colored, back)
    # Every texel on the garment now has the image's color, not only those the bake reached:
    # a shell's bake reaches about a third of them. Left out of the tint groups, the rest took
    # the group of the texel before them in memory, often on another island, and a dark fold's
    # group spread over a robe's sleeves in black stripes
    # And the padding painted round them (see paint_from_image)
    painted_texels = np.linalg.norm(normal, axis=1) > 0.5
    baking.grow_baked(base_image, painted_texels, args.size)
    defaults, original = tints.tint_masks(base_image, painted_texels,
                                        out / (args.name + "_masks"), surface=(position, normal),
                                        smallest=args.tint_smallest)
    base_image.pack()
    bpy.data.objects.remove(high)

    report = {"front_texels": front, "back_texels": back_texels, "image_texels": replaced, "reversed_normals": reversed_,
              "inner_faces": inner, "flap_texels": flattened, "rebuilt_normal_texels": filled, "baked_pct": round(float(covered.mean()) * 100, 1),
              "occlusion": round(occlusion, 2), "defaults": defaults, "size": args.size}
    print("[bake_layer]", json.dumps(report))
    with open(out / "bake.json", "w", encoding="utf-8") as file:
        json.dump(report, file, indent=1)
    blend.export(str(out / "baked.glb"), low, armature)

    # The exported base color is white where it is recolorable; preview the original colors
    base_image.pixels.foreach_set(original.ravel().astype(np.float32))
    for k, view in enumerate((0, 180)):
        render(str(out / ("preview_%d.png" % (k + 8))), view, "TEXTURE")


if __name__ == "__main__":
    main()
