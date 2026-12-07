"""Baking a high-poly mesh's looks onto a low-poly one, and filling what a bake missed."""
import bpy
import numpy as np

import texels
from blend import new_image, select_only


# Bake rays reach this far from the low-poly surface, as a fraction of the part's size
BAKE_REACH = 0.08
# How far ambient occlusion looks for cover, as a share of the part's size
OCCLUSION_REACH = 0.15
# What texels the bake doesn't reach hold
UNBAKED = (1.0, 0.0, 1.0, 1.0)
# And this color in a second bake, to find the texels only partly baked
UNBAKED_AGAIN = (0.0, 1.0, 0.0, 1.0)
# Baked colors are spread this many texels over the partly baked ones beside them
BAKE_GROW = 8
# A tangent-space normal map's flat normal, for texels the bake doesn't reach
FLAT_NORMAL = texels.FLAT_NORMAL
# The node group the glTF exporter reads occlusion from
GLTF_OUTPUT = "glTF Material Output"


def grow_baked(image, covered, size):
    """Spread the baked colors over the texels beside them that the bake only partly reached or
    missed, BAKE_GROW texels deep, each taking the mean of its baked neighbors, and count those
    as baked: island edges and their margins, which kept the unbaked color blended in. Gives how
    many texels were grown."""
    pixels = texels.read(image)
    done = texels.grow(pixels, covered, size, BAKE_GROW)
    texels.write(image, pixels)
    grown = int((done & ~covered).sum())
    covered[:] = done
    return grown


def fill_unbaked(base, covered, surface):
    """Give the texels a bake missed the color of the nearest baked texel on the surface (see
    texels.sources), so a skin shell reaching where the generated piece doesn't, like a spread
    finger, shows the piece's color there rather than the unbaked one; one median color for all
    of them left a flat patch. They count as baked from then on, padding aside."""
    if covered.all() or not covered.any():
        return
    position, normal = surface
    pixels = texels.read(base)
    sources = texels.sources(covered, base.size[0], position, normal)
    pixels[~covered] = pixels[sources[~covered]]
    texels.write(base, pixels)
    covered |= texels.on_mesh(normal)


def metal_roughness_image(high):
    """The generated texture's metal-roughness image, which reaches the BSDF through a color
    split rather than directly as the base color and normals do, or None."""
    for slot in high.material_slots:
        tree = slot.material.node_tree if slot.material else None
        if tree is None:
            continue
        for node in tree.nodes:
            if node.type != "TEX_IMAGE" or node.image is None:
                continue
            linked = {link.to_node.type for link in tree.links if link.from_node == node}
            if linked and not linked & {"BSDF_PRINCIPLED", "NORMAL_MAP"}:
                return node
    return None


def average_metal_roughness(high):
    """Metallic and roughness averaged over the generated texture's used texels."""
    node = metal_roughness_image(high)
    if node is not None:
        px = texels.read(node.image)
        used = px[px[:, :3].max(1) > 0]
        if len(used):
            return float(used[:, 2].mean()), float(used[:, 1].mean())
    for slot in high.material_slots:
        tree = slot.material.node_tree if slot.material else None
        bsdf = tree and next((n for n in tree.nodes if n.type == "BSDF_PRINCIPLED"), None)
        if bsdf is not None:
            return bsdf.inputs["Metallic"].default_value, bsdf.inputs["Roughness"].default_value
    return 0.0, 0.6


def enable_gpu():
    scene = bpy.context.scene
    scene.render.engine = "CYCLES"
    prefs = bpy.context.preferences.addons["cycles"].preferences
    for kind in ("OPTIX", "CUDA"):
        try:
            prefs.compute_device_type = kind
            prefs.get_devices()
            if any(d.type == kind for d in prefs.devices):
                for device in prefs.devices:
                    device.use = device.type == kind
                scene.cycles.device = "GPU"
                return
        except TypeError:
            continue
    scene.cycles.device = "CPU"


def emit(obj, source):
    """Show each material's surface as emission of one of its colors, so an emission bake copies
    that color as it is. A diffuse color bake leaves out the metallic share, which turns gold
    black. source(tree, bsdf) gives the socket to show, or None to show the base color."""
    for slot in obj.material_slots:
        if slot.material is None or slot.material.node_tree is None:
            continue
        tree = slot.material.node_tree
        bsdf = next((n for n in tree.nodes if n.type == "BSDF_PRINCIPLED"), None)
        output = next((n for n in tree.nodes if n.type == "OUTPUT_MATERIAL"), None)
        if bsdf is None or output is None:
            continue
        emission = tree.nodes.new("ShaderNodeEmission")
        socket = source(tree, bsdf)
        base = bsdf.inputs["Base Color"]
        if socket is not None:
            tree.links.new(socket, emission.inputs["Color"])
        elif base.links:
            tree.links.new(base.links[0].from_socket, emission.inputs["Color"])
        else:
            emission.inputs["Color"].default_value = base.default_value
        tree.links.new(emission.outputs["Emission"], output.inputs["Surface"])


def bake_into(kind, high, low, tree, image, cage=None):
    """Bake one kind of map from the generated mesh into an image of the low-poly copy, its rays
    cast in from cage meters out from it, by default a share of its size (see BAKE_REACH)."""
    node = tree.nodes.new("ShaderNodeTexImage")
    node.image = image
    tree.nodes.active = node
    select_only(low)
    high.select_set(True)
    bpy.context.view_layer.objects.active = low
    cage = max(low.dimensions) * BAKE_REACH * 0.5 if cage is None else cage
    bpy.ops.object.bake(type=kind, use_selected_to_active=True, cage_extrusion=cage,
                        max_ray_distance=cage * 2, margin=8)
    return node


def occlusion_output(tree):
    """The node the glTF exporter takes occlusion from: a group named glTF Material Output."""
    group = bpy.data.node_groups.get(GLTF_OUTPUT)
    if group is None:
        group = bpy.data.node_groups.new(GLTF_OUTPUT, "ShaderNodeTree")
        group.interface.new_socket("Occlusion", in_out="INPUT", socket_type="NodeSocketFloat")
    node = tree.nodes.new("ShaderNodeGroup")
    node.node_tree = group
    return node


def own_occlusion(low, tree, image):
    """Bake ambient occlusion from the low-poly copy itself into an image, the generated mesh
    and anything else hidden from render by the caller. A furry part's generated mesh is a hollow
    wall a few centimeters thick, and an occlusion ray from its inner face meets the outer one
    right away: baked from it, a fox tail came out black in patches."""
    node = tree.nodes.new("ShaderNodeTexImage")
    node.image = image
    tree.nodes.active = node
    select_only(low)
    bpy.context.view_layer.objects.active = low
    bpy.ops.object.bake(type="AO", margin=texels.BAKE_MARGIN)
    tree.nodes.remove(node)


def bake(high, low, name, size, hidden, cage=None, from_low=False):
    """Bake base color, normals and an ORM map (occlusion, roughness, metalness) from the
    generated mesh onto the low-poly copy, its rays cast in from cage meters out (see
    bake_into). The hidden objects, like the mannequin, are left out of the occlusion, which
    comes from the low-poly copy itself if from_low (see own_occlusion). Gives the base color
    image and which of its texels the bake covered."""
    enable_gpu()
    scene = bpy.context.scene
    texels.bake_settings()
    material = bpy.data.materials.new(name)  # with a node tree, from Blender 5
    low.data.materials.append(material)
    tree = material.node_tree
    bsdf = tree.nodes["Principled BSDF"]
    for obj in hidden:
        obj.hide_render = True
    # Cycles clears each image to black before baking unless told not to, which would leave
    # every texel looking baked, and the ones the bake misses black: no occlusion, no roughness
    scene.render.bake.use_clear = False

    # Texels the bake doesn't reach keep this color, so they can be told apart
    base_image = new_image("%s_emit" % name, size, "sRGB", UNBAKED)
    emit(high, lambda tree, bsdf: None)
    base = bake_into("EMIT", high, low, tree, base_image, cage)
    base_pixels = texels.read(base_image)
    covered = np.abs(base_pixels[:, :3] - np.array(UNBAKED[:3])).max(1) > 1e-3
    # A texel only some of whose rays met the mesh is the unbaked color blended in, and still
    # counts as baked above: baked again over another color, it comes out different. Left in,
    # those edge texels were numerous enough to make a tint group of their own, hot pink
    again = new_image("%s_emit_again" % name, size, "sRGB", UNBAKED_AGAIN)
    tree.nodes.remove(bake_into("EMIT", high, low, tree, again, cage))
    covered &= np.abs(texels.read(again)[:, :3] - base_pixels[:, :3]).max(1) < 1e-3
    bpy.data.images.remove(again)
    partly = int((~covered).sum())
    # Those the bake did reach, for the ORM map, which grows from them as the colors do: given
    # the grown ones' unbaked values, island edges came out black and shiny
    baked = covered.copy()
    grown = grow_baked(base_image, covered, size)
    print("[fit] %d texels not or only partly baked, %d of them given their neighbors' colors"
          % (partly, grown))
    normals = bake_into("NORMAL", high, low, tree,
                        new_image("%s_normal" % name, size, "Non-Color", FLAT_NORMAL), cage)

    metallic, roughness = average_metal_roughness(high)
    orm = np.empty((size * size, 4))
    orm[:] = (1, roughness, metallic, 1)
    source = metal_roughness_image(high)
    if source is not None:
        emit(high, lambda tree, bsdf: next(
            (n for n in tree.nodes if n.type == "TEX_IMAGE" and n.image == source.image),
            source).outputs["Color"])
        values = new_image("%s_mr" % name, size, "Non-Color")
        bake_into("EMIT", high, low, tree, values, cage)
        orm[baked, 1:3] = texels.read(values)[baked, 1:3]
    scene.world = scene.world or bpy.data.worlds.new("bake")
    scene.world.light_settings.distance = max(low.dimensions) * OCCLUSION_REACH
    occlusion = new_image("%s_ao" % name, size, "Non-Color")
    scene.cycles.samples = texels.OCCLUSION_SAMPLES
    if from_low:
        high.hide_render = True
        own_occlusion(low, tree, occlusion)
        high.hide_render = False
    else:
        bake_into("AO", high, low, tree, occlusion, cage)
    scene.cycles.samples = texels.BAKE_SAMPLES
    orm[baked, 0] = texels.read(occlusion)[baked, 0]
    texels.grow(orm, baked, size, BAKE_GROW)
    orm_image = new_image("%s_orm" % name, size, "Non-Color")
    texels.write(orm_image, orm)
    orm_image.pack()
    normals.image.pack()
    for obj in hidden:
        obj.hide_render = False

    tree.links.new(base.outputs["Color"], bsdf.inputs["Base Color"])
    normal_map = tree.nodes.new("ShaderNodeNormalMap")
    tree.links.new(normals.outputs["Color"], normal_map.inputs["Color"])
    tree.links.new(normal_map.outputs["Normal"], bsdf.inputs["Normal"])
    orm_node = tree.nodes.new("ShaderNodeTexImage")
    orm_node.image = orm_image
    split = tree.nodes.new("ShaderNodeSeparateColor")
    tree.links.new(orm_node.outputs["Color"], split.inputs["Color"])
    tree.links.new(split.outputs["Green"], bsdf.inputs["Roughness"])
    tree.links.new(split.outputs["Blue"], bsdf.inputs["Metallic"])
    tree.links.new(split.outputs["Red"], occlusion_output(tree).inputs["Occlusion"])
    tree.nodes.active = base  # previews show the active image
    print("[fit] baked %d px, metallic %.2f, roughness %.2f on average, occlusion %.2f" % (
        size, metallic, roughness, float(orm[covered, 0].mean()) if covered.any() else 1))
    return base_image, covered
