"""Make bare human body parts, a style of normal skin, as MakeHuman variants of the mannequins.

Each variant in bare_variants.json is an MPFB human like the mannequin's (mannequin.py's MACRO),
with some macros (age, muscle, weight, ethnic mix) and targets (face, hands, feet) changed. Its
low-poly proxy has the same vertices as the mannequin's, so after the same A pose and scale each
vertex's move from the mannequin is known, and each mannequin slot mesh is moved by it:

- Every vertex of a slot mesh lies on the mannequin's proxy (the seam cuts add some on its
  edges), so it takes the move at that point of the proxy.
- The move is made relative to the slot's seam rings: each ring's average move is taken off, so a
  head sits on the same neck ring however the variant's neck stands, and what is left fades to
  nothing toward each ring over FADE. So every piece's rings are the mannequin's, vertex for
  vertex, and any bare piece welds to any other and to generated parts cut at those rings.
- The weights stay the mannequin's, so the plan's sliders, the face's included, work on all.
- Normals near a ring blend into the mannequin's, which match the neighbor's across it.
- Eyes move whole with their side of the face.

Each piece's standoff from the mannequin is measured as partgen measures generated body parts
(partgen/blender/measure_standoff.py), and a piece standing out past tight gets the form it fits.
The caps closing each ring are the mannequin's, under the piece's name.

Run it with Blender 5 or later, with the MPFB extension and the MakeHuman system asset pack, as
for mannequin.py, after the mannequins are built:

    blender -b --python bare_variety.py -- --mannequins <folder with male.blend, female.blend
        and their _seams.json> --plan <bodyPlan/biped.json> --out <content folder>
        [--folder bare] [--namespace lotomation] [--variants bare_variants.json]

which writes <folder>/male.glb and female.glb into the content folder, with the mannequins'
clips, and the part definitions as part/<folder>.json.
"""

import argparse
import json
import os
import sys
import tempfile

import bpy
import numpy as np
from mathutils import Matrix, Vector
from mathutils.bvhtree import BVHTree
from mathutils.kdtree import KDTree

from bl_ext.blender_org.mpfb.services.humanservice import HumanService
from bl_ext.blender_org.mpfb.services.locationservice import LocationService
from bl_ext.blender_org.mpfb.services.targetservice import TargetService

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(1, os.path.join(HERE, "..", "partgen", "blender"))
import mannequin  # noqa: E402
from add_caps import CAP_INFIX, PREFIX, export  # noqa: E402
from fit_body import form_for, plan_forms, slot_radii  # noqa: E402
from measure_standoff import slot_trees, standoffs  # noqa: E402

# How far from a seam ring a variant's move fades in, in meters on the 2 m male
FADE = 0.05
# How far a mannequin piece's vertex may be from the proxy, in meters, before the run stops: the
# mannequin was built from another proxy or macro than this
ON_PROXY = 1e-4
# How near a ring's points must be to a piece's vertices, in meters, for the ring to be its
ON_RING = 1e-4
# The prefix of every piece's mesh name, before the variant's name
BARE_PREFIX = "bare_"
# Targets starting so are set on both sides
BOTH_SIDES = "lr-"
# The mannequin's material names, for the skin and the eyes
SKIN, EYES = "mannequin", "mannequin_eyes"
# The pieces' skin material, by age band, and their eyes' material
SKIN_MATERIALS = {"young": "bare_skin", "old": "bare_skin_old"}
EYE_MATERIAL = "bare_eyes"
# The MakeHuman skin each age band's texture is made from, by body: the Asian skins have the least
# hair painted on the scalp
SKIN_SOURCES = {"young": "young_asian_%s", "old": "old_asian_%s"}
# Variants this old or older (MakeHuman's age macro, 0.5 being 25 years) take the old skin
OLD_AGE = 0.7
# The MakeHuman eye texture the eyes' texture is made from
EYE_SOURCE = "brown_eye"
# Where a skin texture's typical color lands, in linear light, once divided by that color: below
# 1, so lighter places (palms, highlights) keep their lead over it before clipping
SKIN_LEVEL = 0.8
# Where the iris lands in the eye texture, in linear light, once made gray
IRIS_LEVEL = 0.6
# The skin textures' JPEG quality
JPEG_QUALITY = 92
# How rough the skin and eyes are
SKIN_ROUGHNESS = 0.6
EYE_ROUGHNESS = 0.2
# The tint channels: the skin takes the skin color everywhere (no mask), the eyes the eye color
# through their mask's red channel, the iris
SKIN_CHANNELS = {"r": "skin"}
EYE_CHANNELS = {"r": "eyes"}
# The folder beside a glTF file holding its tint masks, as the character plugin finds them
MASK_SUFFIX = "_masks"
# The size of a mask that is one color all over
MASK_SIZE = 4
# The material template every bare part uses
TEMPLATE = "ikala:mat/standard"


def expand_targets(targets):
    """A variant's targets with each lr- target given for both sides."""
    out = {}
    for name, weight in targets.items():
        if name.startswith(BOTH_SIDES):
            rest = name[len(BOTH_SIDES):]
            out["l-" + rest] = weight
            out["r-" + rest] = weight
        else:
            out[name] = weight
    return out


def posed_variant(gender, proxy_name, variant):
    """A variant's proxy and eyes in the mannequin's A pose, unscaled, as vertex arrays, and the
    proxy's triangles."""
    bpy.ops.wm.read_factory_settings(use_empty=True)
    values = mannequin.macro(gender)
    values.update(variant.get("macro", {}))
    basemesh = HumanService.create_human(macro_detail_dict=values, scale=0.1)
    for name, weight in expand_targets(variant.get("targets", {})).items():
        path = TargetService.target_full_path(name)
        if path is None:
            raise SystemExit("No MakeHuman target " + name)
        TargetService.load_target(basemesh, path, weight=weight)
    TargetService.bake_targets(basemesh)
    rig = HumanService.add_builtin_rig(basemesh, "game_engine", import_weights=True)
    data = LocationService.get_user_data()
    proxy = HumanService.add_mhclo_asset(
        os.path.join(data, "proxymeshes", proxy_name, proxy_name + ".proxy"), basemesh,
        asset_type="Proxymeshes", subdiv_levels=0, material_type="NONE")
    eyes = HumanService.add_mhclo_asset(
        os.path.join(data, "eyes", mannequin.EYES, mannequin.EYES + ".mhclo"), basemesh,
        asset_type="Eyes", subdiv_levels=0, material_type="NONE")
    for obj in (proxy, eyes):
        mannequin.select_only(obj)
        bpy.ops.object.parent_clear(type="CLEAR_KEEP_TRANSFORM")
        for modifier in list(obj.modifiers):
            if modifier.type != "ARMATURE":
                bpy.ops.object.modifier_apply(modifier=modifier.name)
    mannequin.a_pose(rig, [proxy, eyes])
    result = []
    for obj in (proxy, eyes):
        obj.data.calc_loop_triangles()
        triangles = np.array([tuple(t.vertices) for t in obj.data.loop_triangles])
        result.append((mannequin.vertices(obj), triangles))
    return result


def placed(points, factor, ground):
    """Points stood on the proxy's ground and scaled as mannequin.py places the proxy (its
    ground taken off after scaling, so scaled twice)."""
    out = points * factor
    out[:, 2] -= ground * factor * factor
    return out


class Surface:
    """A mesh's surface at its reference positions, where points are found once and moves looked
    up at them for any variant of the same mesh."""

    def __init__(self, points, triangles):
        self.points = points
        self.triangles = triangles
        self.tree = BVHTree.FromPolygons([Vector(p) for p in points],
                                         [list(t) for t in triangles])

    def locate(self, points):
        """Each point's triangle and barycentric weights on the surface, and the farthest any
        is from it."""
        found = np.empty(len(points), dtype=np.int64)
        weights = np.empty((len(points), 3))
        farthest = 0.0
        for i, p in enumerate(points):
            location, _, index, distance = self.tree.find_nearest(Vector(p))
            farthest = max(farthest, distance)
            a, b, c = self.points[self.triangles[index]]
            found[i] = index
            weights[i] = barycentric(np.array(location), a, b, c)
        return (found, weights), farthest

    def move(self, located, moves):
        """The moves at located points, given each surface vertex's move."""
        found, weights = located
        corners = moves[self.triangles[found]]
        return (corners * weights[:, :, None]).sum(1)


def barycentric(p, a, b, c):
    v0, v1, v2 = b - a, c - a, p - a
    d00, d01, d11 = v0 @ v0, v0 @ v1, v1 @ v1
    d20, d21 = v2 @ v0, v2 @ v1
    denominator = d00 * d11 - d01 * d01
    if abs(denominator) < 1e-20:
        return np.array([1.0, 0.0, 0.0])
    v = (d11 * d20 - d01 * d21) / denominator
    w = (d00 * d21 - d01 * d20) / denominator
    return np.array([1 - v - w, v, w])


class Piece:
    """A mannequin slot mesh, with where its vertices lie on the proxy and its seam rings."""

    def __init__(self, obj, skin, eyes, rings):
        self.obj = obj
        mesh = obj.data
        world = np.array(obj.matrix_world)
        co = np.empty(len(mesh.vertices) * 3)
        mesh.vertices.foreach_get("co", co)
        self.points = co.reshape(-1, 3) @ world[:3, :3].T + world[:3, 3]
        self.inverse = np.linalg.inv(world)
        eye_slots = {i for i, slot in enumerate(obj.material_slots)
                     if slot.material and slot.material.name.startswith("mannequin_eyes")}
        self.eye = np.zeros(len(mesh.vertices), dtype=bool)
        for polygon in mesh.polygons:
            if polygon.material_index in eye_slots:
                self.eye[list(polygon.vertices)] = True
        self.skin_at, farthest = skin.locate(self.points[~self.eye])
        if farthest > ON_PROXY:
            raise SystemExit("%s is %.5f m off the proxy: rebuild the mannequins with this "
                             "mannequin.py first" % (obj.name, farthest))
        self.eye_at = None
        if self.eye.any():
            self.eye_at, farthest = eyes.locate(self.points[self.eye])
            if farthest > ON_PROXY:
                raise SystemExit("%s's eyes are %.5f m off the proxy's" % (obj.name, farthest))
        tree = KDTree(len(self.points))
        for i, p in enumerate(self.points):
            tree.insert(Vector(p), i)
        tree.balance()
        self.rings = {}
        for name, ring in rings.items():
            if all(tree.find(Vector(p))[2] < ON_RING for p in ring):
                self.rings[name] = ring
        self.ring_at = {name: skin.locate(np.array(ring))[0] for name, ring in self.rings.items()}
        # Each vertex's distance from each ring
        self.ring_distance = {}
        for name, ring in self.rings.items():
            ring_tree = KDTree(len(ring))
            for i, p in enumerate(ring):
                ring_tree.insert(Vector(p), i)
            ring_tree.balance()
            self.ring_distance[name] = np.array([ring_tree.find(Vector(p))[2]
                                                 for p in self.points])

    def moved(self, skin, eyes, skin_moves, eye_moves, fade):
        """The piece's vertices moved by a variant, in world space."""
        move = np.zeros_like(self.points)
        move[~self.eye] = skin.move(self.skin_at, skin_moves)
        if self.rings:
            names = sorted(self.rings)
            means = np.array([skin.move(self.ring_at[n], skin_moves).mean(0) for n in names])
            distances = np.column_stack([self.ring_distance[n] for n in names])
            closeness = 1.0 / (distances ** 2 + 1e-6)
            closeness /= closeness.sum(1, keepdims=True)
            base = closeness @ means
            reach = mannequin.smooth_ramp(distances.min(1), 0.0, fade)
        else:
            base = np.zeros_like(self.points)
            reach = np.ones(len(self.points))
        if self.eye_at is not None:
            eye_move = eyes.move(self.eye_at, eye_moves)
            for side in (self.points[:, 0] > 0, self.points[:, 0] <= 0):
                chosen = self.eye & side
                if chosen.any():
                    # Each eye moves whole, as its side of the face does
                    move[chosen] = eye_move[side[self.eye]].mean(0)
        return self.points + (move - base) * reach[:, None], reach


def copy_object(obj, name):
    """A copy of an object with its own mesh, both named so, in the same collections."""
    copy = obj.copy()
    copy.data = obj.data.copy()
    copy.name = copy.data.name = name
    for collection in obj.users_collection:
        collection.objects.link(copy)
    return copy


def to_linear(c):
    return np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)


def to_srgb(c):
    c = np.clip(c, 0.0, 1.0)
    return np.where(c <= 0.0031308, c * 12.92, 1.055 * c ** (1 / 2.4) - 0.055)


def read_pixels(path):
    """An image file's pixels, rows bottom up as Blender keeps them, RGBA as stored."""
    image = bpy.data.images.load(path)
    pixels = np.empty(image.size[0] * image.size[1] * 4, dtype=np.float32)
    image.pixels.foreach_get(pixels)
    size = tuple(image.size)
    bpy.data.images.remove(image)
    return pixels.reshape(size[1], size[0], 4)


def new_image(name, pixels, folder, photo=False):
    """An image from pixels, saved in a folder so the glTF exporter can take it: as a JPEG for a
    photo, like a skin, which is a tenth the size of its PNG, else as a PNG."""
    height, width = pixels.shape[:2]
    image = bpy.data.images.new(name, width, height, alpha=not photo)
    image.pixels.foreach_set(pixels.astype(np.float32).ravel())
    image.filepath_raw = os.path.join(folder, name + (".jpg" if photo else ".png"))
    image.file_format = "JPEG" if photo else "PNG"
    if photo:
        image.save(quality=JPEG_QUALITY)
    else:
        image.save()
    return image


def skin_detail(source):
    """A MakeHuman skin made neutral: each pixel over the skin's typical color, per channel in
    linear light, at SKIN_LEVEL, so the skin color tints it to any tone and the texture keeps only
    its detail (lips, nipples, creases, stubble, palms lighter than the back of the hand)."""
    pixels = read_pixels(source)
    linear = to_linear(pixels[:, :, :3])
    typical = np.median(linear.reshape(-1, 3), axis=0)
    out = np.ones_like(pixels)
    out[:, :, :3] = to_srgb(linear / typical * SKIN_LEVEL)
    return out


def eye_texture(source):
    """A MakeHuman eye texture with its iris made gray, and a mask whose red channel is the iris
    (and pupil, which stays dark under any tint), so the eye color tints it."""
    pixels = read_pixels(source)
    linear = to_linear(pixels[:, :, :3])
    luminance = linear @ np.array([0.2126, 0.7152, 0.0722])
    saturation = linear.max(2) - linear.min(2)
    sclera = float(np.percentile(luminance, 90))
    # The iris is darker than the white or more colored than it
    iris = np.clip(np.maximum((0.6 * sclera - luminance) / (0.3 * sclera),
                              (saturation - 0.08) / 0.1), 0.0, 1.0)
    inside = iris > 0.5
    gray = luminance / max(float(np.median(luminance[inside])), 1e-4) * IRIS_LEVEL
    blended = linear * (1 - iris[:, :, None]) + gray[:, :, None] * iris[:, :, None]
    out = np.ones_like(pixels)
    out[:, :, :3] = to_srgb(blended)
    mask = np.zeros_like(pixels)
    mask[:, :, 0] = iris
    mask[:, :, 3] = 1.0
    return out, mask


def textured_material(name, image, roughness):
    """A material showing an image as its base color."""
    material = bpy.data.materials.get(name) or bpy.data.materials.new(name)
    material.use_nodes = True
    nodes = material.node_tree.nodes
    shader = next(n for n in nodes if n.type == "BSDF_PRINCIPLED")
    texture = nodes.new("ShaderNodeTexImage")
    texture.image = image
    material.node_tree.links.new(texture.outputs["Color"], shader.inputs["Base Color"])
    shader.inputs["Roughness"].default_value = roughness
    return material


def bare_materials(body, out, scratch):
    """The bare pieces' skin materials by age band and their eyes' material, with their textures,
    and the eyes' tint mask written beside the body's glTF file."""
    skins = os.path.join(LocationService.get_user_data(), "skins")
    materials = {}
    for age_band, source in SKIN_SOURCES.items():
        folder = os.path.join(skins, source % body)
        png = next(f for f in sorted(os.listdir(folder)) if f.endswith(".png"))
        name = SKIN_MATERIALS[age_band]
        image = new_image(name, skin_detail(os.path.join(folder, png)), scratch, photo=True)
        materials[age_band] = textured_material(name, image, SKIN_ROUGHNESS)
    eye_folder = os.path.join(LocationService.get_user_data(), "eyes", "materials")
    eye, mask = eye_texture(os.path.join(eye_folder, EYE_SOURCE + ".png"))
    materials[EYES] = textured_material(EYE_MATERIAL, new_image(EYE_MATERIAL, eye, scratch),
                                        EYE_ROUGHNESS)
    masks = os.path.join(out, body + MASK_SUFFIX)
    os.makedirs(masks, exist_ok=True)
    new_image(EYE_MATERIAL + "_mask", mask, scratch).save(
        filepath=os.path.join(masks, EYE_MATERIAL + ".png"))
    # A textured part takes no tint without a mask, so the skin's is red all over
    whole = np.zeros((MASK_SIZE, MASK_SIZE, 4))
    whole[:, :, 0] = 1.0
    whole[:, :, 3] = 1.0
    for name in SKIN_MATERIALS.values():
        new_image(name + "_mask", whole, scratch).save(filepath=os.path.join(masks, name + ".png"))
    return materials


def band(variant):
    """A variant's skin age band."""
    return "old" if variant.get("macro", {}).get("age", 0.5) >= OLD_AGE else "young"


def give_materials(obj, materials, age_band):
    """Swap the mannequin's skin and eye materials for the bare ones."""
    for slot in obj.material_slots:
        if slot.material is not None:
            base = slot.material.name.split(".")[0]
            if base == SKIN:
                slot.material = materials[age_band]
            elif base == EYES:
                slot.material = materials[EYES]


def set_points(obj, points, reach, old_normals):
    """Put a mesh's vertices at world points, its normals blending from the old ones near the
    rings (reach 0) to its new shape's."""
    mesh = obj.data
    local = np.column_stack([points, np.ones(len(points))]) @ np.array(
        obj.matrix_world.inverted()).T
    mesh.vertices.foreach_set("co", local[:, :3].ravel())
    mannequin.select_only(obj)
    bpy.ops.mesh.customdata_custom_splitnormals_clear()
    mesh.update()
    new = np.empty(len(mesh.loops) * 3)
    mesh.corner_normals.foreach_get("vector", new)
    new = new.reshape(-1, 3)
    corner_vertex = np.empty(len(mesh.loops), dtype=np.int64)
    mesh.loops.foreach_get("vertex_index", corner_vertex)
    t = reach[corner_vertex][:, None]
    blended = old_normals * (1 - t) + new * t
    blended /= np.maximum(np.linalg.norm(blended, axis=1, keepdims=True), 1e-9)
    mesh.normals_split_custom_set([tuple(n) for n in blended])
    mesh.update()


def corner_normals(obj):
    normals = np.empty(len(obj.data.loops) * 3)
    obj.data.corner_normals.foreach_get("vector", normals)
    return normals.reshape(-1, 3)


def piece_name(variant, slot):
    return "%s%s_%s" % (BARE_PREFIX, variant, slot)


def make_pieces(body, variants, folder, out):
    """One body's bare pieces: the posed variants built first (MPFB starts each in an empty
    scene), then the mannequin opened and its pieces copied and moved. Gives each piece's
    standoffs by (variant, slot)."""
    gender, proxy_name = mannequin.BODIES[body]
    reference = posed_variant(gender, proxy_name, {})
    built = {v["name"]: posed_variant(gender, proxy_name, v) for v in variants}
    print("[bare] %s: %d variants built" % (body, len(built)))

    bpy.ops.wm.open_mainfile(filepath=os.path.join(folder, body + ".blend"))
    with open(os.path.join(folder, body + "_seams.json"), encoding="utf-8") as file:
        rings = {k: np.array(v) for k, v in json.load(file)["seams"].items()}
    references = [o for o in bpy.data.objects
                  if o.type == "MESH" and o.name.startswith(PREFIX) and CAP_INFIX not in o.name]
    skin_points, skin_triangles = reference[0]
    eye_points, eye_triangles = reference[1]
    # The male's scale, his height over the posed proxy's, which the female takes too
    factor = FACTORS.setdefault(
        "factor", mannequin.MALE_HEIGHT / float(skin_points[:, 2].max() - skin_points[:, 2].min()))
    ground = float(skin_points[:, 2].min())
    skin = Surface(placed(skin_points, factor, ground), skin_triangles)
    eyes = Surface(placed(eye_points, factor, ground), eye_triangles)
    height = float(skin.points[:, 2].max())
    fade = FADE * height / mannequin.MALE_HEIGHT

    pieces = {}
    for obj in references:
        slot = obj.name[len(PREFIX):]
        pieces[slot] = Piece(obj, skin, eyes, rings)
        print("[bare] %s %s: rings %s" % (body, slot, ", ".join(sorted(pieces[slot].rings))))

    with tempfile.TemporaryDirectory() as scratch:
        return place_variants(body, variants, built, pieces, references, skin, eyes, factor,
                              fade, out, scratch)


def place_variants(body, variants, built, pieces, references, skin, eyes, factor, fade, out,
                   scratch):
    """Copy and move the mannequin's pieces for each variant, give them their textured
    materials, and export them. Gives each piece's standoffs by (variant, slot)."""
    materials = bare_materials(body, out, scratch)
    trees, frames = slot_trees(references, sorted(pieces))
    radii = slot_radii(body)
    measured = {}
    caps = [o for o in bpy.data.objects if o.name.startswith(PREFIX) and CAP_INFIX in o.name]
    for variant in variants:
        name = variant["name"]
        (points, _), (eye_points_v, _) = built[name]
        variant_ground = float(points[:, 2].min())
        skin_moves = placed(points, factor, variant_ground) - skin.points
        eye_moves = placed(eye_points_v, factor, variant_ground) - eyes.points
        for slot in variant.get("slots") or sorted(pieces):
            piece = pieces[slot]
            moved, reach = piece.moved(skin, eyes, skin_moves, eye_moves, fade)
            copy = copy_object(piece.obj, piece_name(name, slot))
            old = corner_normals(piece.obj)
            set_points(copy, moved, reach, old)
            give_materials(copy, materials, band(variant))
            for cap in caps:
                if cap.name.startswith(piece.obj.name + CAP_INFIX):
                    seam = cap.name[len(piece.obj.name + CAP_INFIX):]
                    cap_copy = copy_object(cap, piece_name(name, slot) + CAP_INFIX + seam)
                    give_materials(cap_copy, materials, band(variant))
            whole, sides = standoffs([copy], trees, {slot: frames[slot]}, radii)
            measured[(name, slot)] = (whole, sides)
            print("[bare] %s %s %s: standoff %s" % (body, name, slot, json.dumps(whole)))

    # The mannequin's idle and walk clips stay, for the game's animation set
    for obj in references + caps:
        bpy.data.objects.remove(obj)
    path = os.path.join(out, body + ".glb")
    export(path)
    print("[bare] wrote", path)
    return measured


# The male's scale factor, which the female takes as mannequin.py gives it her
FACTORS = {}


def definitions(variants, slots, measured, namespace, folder, plan):
    """The bare parts' definitions, a part per variant and slot."""
    forms = plan_forms()
    mirrored = {s["id"]: s.get("mirrorOf") for s in plan["slots"]}
    out = []
    for variant in variants:
        name = variant["name"]
        chosen = variant.get("slots") or slots
        for slot in sorted(chosen):
            whole, sides = {}, {}
            for body_measured in measured.values():
                w, s = body_measured.get((name, slot), ({}, {}))
                for k, v in w.items():
                    whole[k] = max(whole.get(k, 0.0), v)
                for k, by_side in s.items():
                    into = sides.setdefault(k, {})
                    for side, v in by_side.items():
                        into[side] = max(into.get(side, 0.0), v)
            mesh = piece_name(name, slot)
            part = {
                "id": part_id(namespace, name, slot),
                "plan": plan["id"],
                "kind": "body",
                "fills": [slot],
                "meshes": {
                    "male": "%s/male.glb#%s" % (folder, mesh),
                    "female": "%s/female.glb#%s" % (folder, mesh),
                    "*": "%s/male.glb#%s" % (folder, mesh),
                },
                "materialSlots": [
                    {"name": SKIN_MATERIALS[band(variant)], "template": TEMPLATE,
                     "channels": dict(SKIN_CHANNELS)},
                ],
                # Human, so closed helmets and other parts made for human heads and limbs
                # may take their place (a part's "replaces")
                "tags": ["bare", "human", name],
            }
            if slot == "head":
                part["materialSlots"].append(
                    {"name": EYE_MATERIAL, "template": TEMPLATE,
                     "channels": dict(EYE_CHANNELS)})
            form = form_for(whole, forms)
            if form is not None and form != forms[0][0]:
                part["form"] = form
            if any(v > 0 for v in whole.values()):
                part["standoff"] = whole
                part["standoffSides"] = sides
            other = mirror_slot(slot, mirrored)
            if other is not None and other in chosen:
                part["pair"] = part_id(namespace, name, other)
            out.append(part)
    return out


def mirror_slot(slot, mirrored):
    if mirrored.get(slot):
        return mirrored[slot]
    return next((s for s, of in mirrored.items() if of == slot), None)


def part_id(namespace, variant, slot):
    return "%s:part/bare/%s/%s" % (namespace, variant, slot.lower())


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--mannequins", required=True,
                        help="The folder with the mannequins' .blend and _seams.json files.")
    parser.add_argument("--plan", required=True, help="The ikala:biped body plan.")
    parser.add_argument("--out", required=True, help="The content folder to write into.")
    parser.add_argument("--folder", default="bare", help="The folder in it for the meshes.")
    parser.add_argument("--namespace", default="lotomation", help="The parts' namespace.")
    parser.add_argument("--variants", default=os.path.join(HERE, "bare_variants.json"),
                        help="The variants to make.")
    args = parser.parse_args(argv)
    plan = mannequin.read_definition(args.plan)
    with open(args.variants, encoding="utf-8") as file:
        variants = json.load(file)["variants"]
    out = os.path.join(os.path.abspath(args.out), args.folder)
    os.makedirs(out, exist_ok=True)
    folder = os.path.abspath(args.mannequins)
    measured = {}
    # The male first: the female takes his scale
    for body in ("male", "female"):
        measured[body] = make_pieces(body, variants, folder, out)
    slots = sorted({slot for (_, slot) in measured["male"]})
    parts = definitions(variants, slots, measured, args.namespace, args.folder, plan)
    path = os.path.join(os.path.abspath(args.out), "part", args.folder + ".json")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as file:
        file.write("// Bare human parts: MakeHuman variants of the mannequins, made by\n"
                   "// Ikala-Characters' tools/blender/bare_variety.py. Rerun it, not edit this.\n")
        json.dump(parts, file, indent=2)
        file.write("\n")
    print("[bare] wrote %d parts to %s" % (len(parts), path))


if __name__ == "__main__":
    main()
