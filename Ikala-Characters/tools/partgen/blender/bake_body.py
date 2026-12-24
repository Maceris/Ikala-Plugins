"""Bake a weighted body part's textures (see weight_body.py), and make its colors recolorable.

The part was rebuilt as a solid while being shaped, so it is unwrapped afresh and baked as
clothing is (bake_layer.py, after baking.py's bake: base color through emission, normals
and an ORM map), from the part fit_body.py cut out of TRELLIS.2's figure, which lies where the
solid does. Only that figure's faces looking the part's way bake, as TRELLIS's surfaces have an
inner side. Unlike clothing, a body part is what the figure was made of, so TRELLIS's colors and
metalness stand on its sides and back: a mechanical arm's steel stays metal. Only what faces the
front camera takes the picked image's colors exactly. A hand-made part (a brief's "source") has no
picture: its own materials' colors are baked as they are, so each material becomes a tint group.
Given a back picture too (a hand or foot pictured from its palm or sole, see
partgen_lib/backs.py), the part is colored from the two as
clothing is (bake_layer.paint_from_image): what faces either camera takes its picture exactly,
and the sides blend the two pictures by which way they face, rather than keep TRELLIS's colors,
which on a furry paw were gray beside the pictures' brown.

The base color is then split into tint groups. One that is about the mannequin's gray and not
metal is the skin TRELLIS kept from the mannequin, which the part file gives the character's skin
color, so it matches the body beside it.

The part's caps (see shape_body.py) take its material, and the texture coordinates of the ring
vertices they close, so a cap colors like the end of the part. They are named for the character
plugin's assembler, <id>_cap_<seam>.

    blender -b --python bake_body.py -- --weighted <weighted.blend> --figure <part.glb>
        --image <picked.png> --painted <painted.png> --guide <guide.json> --out <folder>
        --name <id> --slots lowerArm.L [--size 1024]
        [--back-image <png> --back-painted <png> --back-guide <guide.json>
         --cut <png> --back-cut <png>]

writes baked.glb (the part and its caps with their textures, skinned to the rig), <id>_masks/
with the tint mask, bake.json (the tint groups' default colors, and which is skin) and renders
preview_8.png and preview_9.png: the part on the mannequin from the front and back.
"""

import argparse
import json
import os
import pathlib
import sys

import bpy
import numpy as np
from mathutils.bvhtree import BVHTree

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "blender"))
import texels  # noqa: E402
from add_caps import CAP_INFIX  # noqa: E402
from shape_body import floor_move  # noqa: E402
from bake_layer import (FRONT_FULL, FRONT_START, face_out, outer_faces,  # noqa: E402
                        paint_from_image, surface_maps)
from fit_layer import guide_pixels  # noqa: E402
import blend  # noqa: E402
from blend import import_figure, read_image, render  # noqa: E402
import baking  # noqa: E402
import tints  # noqa: E402

# How far bake rays reach, as a share of the part's size: about 3 cm on a 50 cm forearm. Unlike a
# garment, a body part isn't pushed onto the figure's surface, so the solid it was rebuilt into
# can lie a few centimeters from the cut figure, where TRELLIS's sheets were thin
BAKE_REACH = 0.06
# How far from white a picture's pixel must be to be the part rather than its background, as the
# distance between their colors (0 to 1 a channel). Well past partgen_lib/masks.py's PAINTED
# (25 out of 255): the pictures' soft drop shadows and fur's pale fringe against the white
# still came out as pale streaks down a paw's toes at 0.1
BACKGROUND = 0.3
# How many pixels of a bust's cut-out are left out round its edge (see shrunk)
CUT_EDGE = 3
# Steps undoing a move to the floor (see unmoved); the error shrinks at least by the move's
# scale each step
UNMOVE_STEPS = 30
# A tint group is the mannequin's skin when its default color has less than SKIN_CHROMA between
# its strongest and weakest channels (out of 255), lies within SKIN_BAND of the mannequin's gray
# in lightness (SKIN_GRAY, the guide render's middle; shadowed bone is darker), and its texels
# average less than SKIN_METAL metalness: gray steel is gray too, but TRELLIS gives it more
# metal (0.6-0.7 on the first limbs, against 0.44 for a beast hand's gray skin)
SKIN_CHROMA = 24
SKIN_GRAY = 128
SKIN_BAND = 30
SKIN_METAL = 0.5
# A texel this near the unbaked marker color, as the distance between their colors, was missed:
# the bake's margin and filtering blend the marker into the texels at UV islands' edges
MARKER_BLEND = 0.5
# Darker texels blended with it lean magenta, red and blue above green by this much, and lie
# within MARKER_NEAR texels of one the bake missed outright: a part that is purple itself
# doesn't lie beside missed texels everywhere
MARKER_LEAN = 0.12
MARKER_NEAR = 3


def near(mask, size, steps):
    """A square mask grown by some texels each way."""
    grid = mask.reshape(size, size)
    out = grid.copy()
    for _ in range(steps):
        step = out.copy()
        step[1:] |= out[:-1]
        step[:-1] |= out[1:]
        step[:, 1:] |= out[:, :-1]
        step[:, :-1] |= out[:, 1:]
        out = step
    return out.ravel()


def fill_missed(images, covered, position, normal):
    """Give the texels the bake missed, on the part's UV islands, the values of the nearest baked
    texel on the part's surface (see texels.sources), in the base color and ORM maps, and a flat
    normal in the normal map: copied across a UV seam, a normal has the other island's tangent
    frame and shades as a seam line. The padding round the islands takes its island's edge in
    all three, so texture filtering there blends in the part's colors rather than the marker.
    The images are the base color, normal and ORM maps. Gives how many texels on the islands
    were filled."""
    islands = texels.on_mesh(normal)
    color = texels.read(images[0])[:, :3]
    size = int(round(np.sqrt(len(color))))
    covered &= np.linalg.norm(color - np.array(baking.UNBAKED[:3]), axis=1) > MARKER_BLEND
    lean = np.minimum(color[:, 0], color[:, 2]) - color[:, 1]
    covered &= ~((lean > MARKER_LEAN) & near(islands & ~covered, size, MARKER_NEAR))
    missed = islands & ~covered
    sources = texels.sources(covered, size, position, normal)
    for image in images:
        pixels = texels.read(image)
        pixels[~covered] = pixels[sources[~covered]]
        if image is images[1]:
            pixels[missed, :3] = texels.FLAT_NORMAL[:3]
        texels.write(image, pixels)
    covered[missed] = True
    return int(missed.sum())


def paint_front(base_image, covered, position, normal, picked, painted, guide):
    """Give the texels facing the front camera, where the image was painted, the image's color
    exactly, fading in with how squarely they face it; the rest keep the bake's. Gives how many
    took it."""
    pixels = texels.read(base_image).reshape(-1, 4)
    size = guide["size"]
    # Seen as the guide showed the slots, turned if it turned them (render_guides.py's --show)
    turn = shown_turn(guide)
    position = position @ turn[:3, :3].T + turn[:3, 3]
    normal = normal @ turn[:3, :3].T
    column, row = (np.floor(v).astype(int) for v in guide_pixels(position, guide))
    on_image = covered & (column >= 0) & (column < size) & (row >= 0) & (row < size)
    inside = np.zeros_like(on_image)
    inside[on_image] = painted[row[on_image], column[on_image]]
    # The body faces -Y, toward the front camera
    facing = np.clip((-normal[:, 1] - FRONT_START) / (FRONT_FULL - FRONT_START), 0, 1)
    facing[~inside] = 0
    exact = np.zeros_like(pixels[:, :3])
    exact[inside] = picked[row[inside], column[inside]]
    pixels[:, :3] = exact * facing[:, None] + pixels[:, :3] * (1 - facing[:, None])
    base_image.pixels.foreach_set(pixels.ravel().astype(np.float32))
    return int((facing > 0).sum())


def paint_both(base_image, covered, position, normal, picked, painted, guide, back_picked,
               back_painted, back_guide, cut, back_cut):
    """Color the part from its front and back pictures (see paint_from_image), seen in the front
    guide's turned frame, taking colors only where each picture's object was cut out (cut and
    back_cut) and isn't its white background. The back guide's turn is the front's and then a
    half turn about the image's up, which turns the image left to right: its columns run the
    other way in this frame. Slots shown unturned, like a head's bust, have a back guide seen from
    behind instead, whose columns run that way already. Gives how many
    texels took the front exactly and how many the back."""
    turn = shown_turn(guide)
    behind = back_guide.get("from") == "back" and not back_guide.get("turn") \
        and not guide.get("turn")
    if not behind:
        half = shown_turn(back_guide) @ np.linalg.inv(turn)
        if not np.allclose(half[:3, :3], np.diag([-1.0, -1.0, 1.0]), atol=1e-3):
            raise SystemExit("The back guide isn't the front one turned round about the image's "
                             "up")
    position = position @ turn[:3, :3].T + turn[:3, 3]
    normal = normal @ turn[:3, :3].T
    if not behind:
        # A point's column in the back picture runs from half[0, 3] - x, so along -x from there
        back_guide = dict(back_guide, turn=None, right=[-1.0, 0.0, 0.0],
                          middleX=float(half[0, 3]) - back_guide.get("middleX", 0.0))
    if behind:
        # A bust's cut-out leaves no shadow on its background, and a head may be as white as that
        shown, back_shown = shrunk(cut), shrunk(back_cut)
    else:
        shown, back_shown = cut & not_background(picked), back_cut & not_background(back_picked)
    front, back, _ = paint_from_image(
        base_image, covered, position, normal, picked, painted, dict(guide, turn=None),
        colored=painted & shown,
        back=(back_picked, back_painted, back_painted & back_shown, back_guide))
    return front, back


def shrunk(mask):
    """A cut-out less CUT_EDGE pixels round its edge, where its colors blend into the background."""
    for _ in range(CUT_EDGE):
        inner = mask.copy()
        inner[1:] &= mask[:-1]
        inner[:-1] &= mask[1:]
        inner[:, 1:] &= mask[:, :-1]
        inner[:, :-1] &= mask[:, 1:]
        mask = inner
    return mask


def shape_move(out):
    """The move shape_body.py made to the floor (see its reach_floor), from shape.json in out, or
    None."""
    path = pathlib.Path(out) / "shape.json"
    if not path.exists():
        return None
    return json.loads(path.read_text(encoding="utf-8")).get("extents", {}).get("floor_move")


def unmoved(points, move):
    """Where points moved to the floor (see shape_body.py's floor_move) were before, found by
    stepping back by how far each guess moves wrong, as the move shrinks smoothly."""
    guess = points.copy()
    for _ in range(UNMOVE_STEPS):
        guess -= floor_move(guess.copy(), move) - points
    return guess


def not_background(picture):
    """The pixels of a picture of a part on its own that aren't its white background: the
    painted area takes in the background where the mannequin's render was, like between its
    long fingers round a paw's short toes, which blurred into the toes' edges as white."""
    return np.linalg.norm(picture[..., :3] - 1.0, axis=-1) > BACKGROUND


def shown_turn(guide):
    """The turn a guide shows the slots with, as a 4x4 matrix (see render_guides.py's --show)."""
    return np.array(guide.get("turn") or np.eye(4), dtype=float)


def tint_groups(defaults, mask_image, orm_image, covered):
    """Each tint group's default color, its share of the baked texels and their average
    metalness and roughness, by mask channel."""
    mask = texels.read(mask_image).reshape(-1, 4)
    orm = texels.read(orm_image).reshape(-1, 4)
    groups = {}
    for k, channel in enumerate(tints.MASK_CHANNELS):
        members = (mask[:, k] > 0.5) & covered
        if channel not in defaults or not members.any():
            continue
        groups[channel] = {"color": defaults[channel],
                           "share": round(float(members.sum() / max(covered.sum(), 1)), 3),
                           "metal": round(float(orm[members, 2].mean()), 3),
                           "rough": round(float(orm[members, 1].mean()), 3)}
    return groups


def skin_channel(groups, kept=()):
    """The biggest tint group that is the mannequin's skin (see SKIN_CHROMA), or None. A part of
    one group is all part, never skin: skin TRELLIS kept from the mannequin only ever borders the
    part's own colors, and a single gray group is the part's matte plates or steel. Nor is a
    group that keeps its lightness (kept, see tints.TINT_SPLIT): colorless beside the part's
    colored texels, glossy like a paw's black pads, whose highlights make it gray on average."""
    if len(groups) < 2:
        return None
    best = None
    for channel, group in groups.items():
        if channel in kept:
            continue
        rgb = [int(group["color"][i:i + 2], 16) for i in (1, 3, 5)]
        gray = max(rgb) - min(rgb) < SKIN_CHROMA and abs(sum(rgb) / 3 - SKIN_GRAY) < SKIN_BAND
        if gray and group["metal"] < SKIN_METAL:
            if best is None or group["share"] > groups[best]["share"]:
                best = channel
    return best


def dress_caps(low, caps):
    """Give the caps the part's material, and each cap vertex the texture coordinates of the
    part's vertex at the same place (its middle, their average)."""
    uv_of = {}
    layer = low.data.uv_layers.active.data
    for polygon in low.data.polygons:
        for vertex, loop in zip(polygon.vertices, polygon.loop_indices):
            uv_of.setdefault(vertex, tuple(layer[loop].uv))
    points = [low.matrix_world @ v.co for v in low.data.vertices]
    tree = BVHTree.FromPolygons(points, [tuple(p.vertices) for p in low.data.polygons])
    for cap in caps:
        cap.data.materials.clear()
        cap.data.materials.append(low.data.materials[0])
        mesh = cap.data
        corners = []
        for vertex in mesh.vertices:
            location, _, face, _ = tree.find_nearest(cap.matrix_world @ vertex.co)
            nearest = min(low.data.polygons[face].vertices,
                          key=lambda v: (points[v] - location).length)
            corners.append(uv_of.get(nearest, (0.0, 0.0)))
        middle = len(mesh.vertices) - 1
        corners[middle] = tuple(np.mean(corners[:middle], axis=0))
        uvs = mesh.uv_layers.new(name=low.data.uv_layers.active.name) \
            if not mesh.uv_layers else mesh.uv_layers.active
        for polygon in mesh.polygons:
            for vertex, loop in zip(polygon.vertices, polygon.loop_indices):
                uvs.data[loop].uv = corners[vertex]


# The colors a hand-made part's materials are baked in, one each, to find which material each
# texel shows; at most one material per tint mask channel
MATERIAL_IDS = ((1.0, 0.0, 0.0), (0.0, 1.0, 0.0), (0.0, 0.0, 1.0), (1.0, 1.0, 0.0))


def material_groups(high, low, size):
    """Which of the figure's materials each of the part's texels shows, by a bake of each
    material in its own color (see MATERIAL_IDS): a hand-made part's materials are its tint
    groups, where a generated one's are found from its colors."""
    order = [slot.material for slot in high.material_slots]
    if len(order) > len(MATERIAL_IDS):
        raise SystemExit("A hand-made part has at most %d materials, one per tint group; this one "
                         "has %d" % (len(MATERIAL_IDS), len(order)))

    def id_color(tree, bsdf):
        k = next(i for i, m in enumerate(order) if m is not None and m.node_tree == tree)
        node = tree.nodes.new("ShaderNodeRGB")
        node.outputs[0].default_value = (*MATERIAL_IDS[k], 1.0)
        return node.outputs[0]

    baking.emit(high, id_color)
    image = blend.new_image("%s_materials" % low.name, size, "Non-Color")
    tree = low.active_material.node_tree
    tree.nodes.remove(baking.bake_into("EMIT", high, low, tree, image))
    shown = texels.read(image)[:, :3]
    bpy.data.images.remove(image)
    gaps = ((shown[:, None, :] - np.array(MATERIAL_IDS[:len(order)])[None]) ** 2).sum(2)
    return np.argmin(gaps, axis=1)


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    for name in ("--weighted", "--figure", "--out", "--name"):
        parser.add_argument(name, required=True)
    for name in ("--image", "--painted", "--guide"):
        parser.add_argument(name, help="The picked picture, where it shows the part, and the "
                                       "guide it was painted over; left out for a hand-made "
                                       "part, which keeps its own materials' colors.")
    parser.add_argument("--slots", required=True, help="Comma-separated slots the part fills.")
    parser.add_argument("--tint-split", type=float, default=tints.TINT_SPLIT_SHARE,
                        help="The share of a tint group its colorless texels must make to be "
                             "split off (see tints.TINT_SPLIT_SHARE).")
    parser.add_argument("--keep-paint", action="store_true",
                        help="Keep the part's light and dark under its tints, and the colors they"
                             " can't make, like eyes (see tints.PAINTED_APART).")
    parser.add_argument("--metal", type=float, default=1.0,
                        help="The most metalness the part may have, 0 for fur, skin or feathers.")
    parser.add_argument("--size", type=int, default=None,
                        help="Texture size; by default from the part's area (see "
                        "texels.texture_size)")
    parser.add_argument("--back-image", help="A picture of the part's other side, painted over "
                                             "--back-guide's render.")
    for name in ("--back-painted", "--back-guide", "--cut", "--back-cut"):
        parser.add_argument(name, help="With --back-image: where it shows the part, its "
                                       "guide.json, and the front and back pictures' objects "
                                       "cut out (see partgen_lib/meshes.py's cut_picture).")
    args = parser.parse_args(argv)
    out = pathlib.Path(args.out)

    bpy.ops.wm.open_mainfile(filepath=os.path.abspath(args.weighted))
    armature = next(o for o in bpy.data.objects if o.type == "ARMATURE")
    # As bake_layer.py: baked at rest, where the cut figure lies
    armature.data.pose_position = "REST"
    low = bpy.data.objects["part"]
    caps = [o for o in bpy.data.objects if o.name.startswith("part" + CAP_INFIX)]
    low.name = low.data.name = args.name
    for cap in caps:
        cap.name = cap.data.name = args.name + cap.name[len("part"):]
    hidden = [o for o in bpy.data.objects
              if o.type == "MESH" and o is not low and o not in caps]
    low.data.materials.clear()
    blend.select_only(low)
    texels.unwrap(low)

    baking.BAKE_REACH = BAKE_REACH
    high = import_figure(args.figure)
    # The figure moved to the floor as the part was (see shape_body.py's reach_floor), so the
    # bake finds its surface where the part's is
    move = shape_move(out)
    if move:
        world = np.array(high.matrix_world)
        points = np.array([v.co[:] for v in high.data.vertices]) @ world[:3, :3].T + world[:3, 3]
        points = (floor_move(points, move) - world[:3, 3]) @ np.linalg.inv(world[:3, :3]).T
        high.data.vertices.foreach_set("co", points.ravel())
        high.data.update()
    # TRELLIS's surfaces have an inner side to leave out; a hand-made part's faces are all its own
    inner = outer_faces(high, low) if args.image else 0
    for cap in caps:
        cap.hide_render = True
    args.size = args.size or texels.texture_size(low)
    base_image, covered = baking.bake(high, low, args.name, args.size, hidden, from_low=True)
    reversed_ = face_out(bpy.data.images["%s_normal" % args.name])
    position, normal = surface_maps(low, args.size)
    maps = [base_image, bpy.data.images["%s_normal" % args.name],
            bpy.data.images["%s_orm" % args.name]]
    filled = fill_missed(maps, covered, position, normal)
    if args.metal < 1.0:
        orm = texels.read(maps[2])
        orm[:, 2] = np.minimum(orm[:, 2], args.metal)
        texels.write(maps[2], orm)
    if args.image:
        with open(args.guide, encoding="utf-8") as file:
            guide = json.load(file)
        picked = read_image(args.image)
        painted = read_image(args.painted)[..., 0] > 0.5
        # The pictures show the part as it was fitted, before it was moved to the floor
        pictured = unmoved(position, move) if move else position
    if not args.image:
        # A hand-made part: its materials' colors, baked from the figure, are its colors
        front = back = 0
    elif args.back_image:
        with open(args.back_guide, encoding="utf-8") as file:
            back_guide = json.load(file)
        front, back = paint_both(base_image, covered, pictured, normal, picked, painted, guide,
                                 read_image(args.back_image),
                                 read_image(args.back_painted)[..., 0] > 0.5, back_guide,
                                 read_image(args.cut)[..., 0] > 0.5,
                                 read_image(args.back_cut)[..., 0] > 0.5)
    else:
        front = paint_front(base_image, covered, pictured, normal, picked, painted, guide)
        back = 0
    kept = []
    materials = None if args.image else material_groups(high, low, args.size)
    defaults, original = tints.tint_masks(base_image, covered, out / (args.name + "_masks"),
                                        surface=(position, normal), kept=kept,
                                        split_share=args.tint_split, groups=materials,
                                        painted=args.keep_paint)
    groups = tint_groups(defaults, bpy.data.images[base_image.name + "_mask"],
                         bpy.data.images["%s_orm" % args.name], covered)
    skin = skin_channel(groups, kept)
    base_image.pack()
    bpy.data.objects.remove(high)
    dress_caps(low, caps)

    report = {"front_texels": front, "back_texels": back, "reversed_normals": reversed_,
              "inner_faces": inner, "filled_texels": filled, "defaults": defaults, "groups": groups, "detail": kept,
              # A hand-made part's materials that show, in order: its tint groups, one each
              "materials": None if materials is None
              else [int(m) for m in np.unique(materials[covered])],
              "skin": skin, "caps": [c.name for c in caps], "size": args.size}
    print("[bake_body]", json.dumps(report))
    with open(out / "bake.json", "w", encoding="utf-8") as file:
        json.dump(report, file, indent=1)
    blend.select_only(low, armature, *caps)
    options = {"filepath": str(out / "baked.glb"), "export_format": "GLB",
               "use_selection": True, "export_yup": True, "export_skins": True,
               "export_def_bones": False, "export_animations": False, "export_colors": False,
               "export_extras": False, "export_tangents": True,
               "export_image_format": "AUTO"}
    known = {p.identifier for p in bpy.ops.export_scene.gltf.get_rna_type().properties}
    bpy.ops.export_scene.gltf(**{k: v for k, v in options.items() if k in known})

    # The exported base color is white where it is recolorable; preview the original colors
    base_image.pixels.foreach_set(original.ravel().astype(np.float32))
    replaced = {"mannequin_" + s for s in args.slots.split(",") if s}
    for obj in hidden:
        # The slots the part replaces, and the mannequin's caps, stay out of the preview
        obj.hide_render = obj.name in replaced or CAP_INFIX in obj.name
    for k, view in enumerate((0, 180)):
        render(str(out / ("preview_%d.png" % (k + 8))), view, "TEXTURE")


if __name__ == "__main__":
    main()
