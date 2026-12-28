"""Blender helpers the partgen scripts share: importing, selecting, images, renders."""
import bmesh
import bpy
import math
import os
import numpy as np
from mathutils import Vector


def vertices(obj):
    """An object's vertices in world space, as an n by 3 array."""
    count = len(obj.data.vertices)
    co = np.empty(count * 3)
    obj.data.vertices.foreach_get("co", co)
    co = co.reshape(-1, 3)
    m = np.array(obj.matrix_world)
    return co @ m[:3, :3].T + m[:3, 3]


def select_only(*objects):
    bpy.ops.object.select_all(action="DESELECT")
    for obj in objects:
        obj.select_set(True)
    bpy.context.view_layer.objects.active = objects[0]


def import_glb(path):
    """Import a glb and give the objects it added, without the shape Blender's glTF importer
    adds for showing bones (an icosphere 2 m across at the origin): taken for one of the
    mannequin's meshes, it made everything within a meter of its feet inside the body, so a
    hanging tail's middle was cut away as hidden."""
    before = set(bpy.data.objects)
    bpy.ops.import_scene.gltf(filepath=path)
    added = [obj for obj in bpy.data.objects if obj not in before]
    shapes = set()
    for obj in added:
        if obj.type == "ARMATURE":
            for bone in obj.pose.bones:
                if bone.custom_shape is not None:
                    shapes.add(bone.custom_shape)
                    bone.custom_shape = None
    kept = [obj for obj in added if obj not in shapes]
    for shape in shapes:
        bpy.data.objects.remove(shape)
    return kept


def apply_modifier(obj, kind, **settings):
    select_only(obj)
    modifier = obj.modifiers.new(kind, kind)
    for key, value in settings.items():
        setattr(modifier, key, value)
    bpy.ops.object.modifier_apply(modifier=modifier.name)


# What an image already holding a new image's name is renamed to (see new_image)
PRIOR_SUFFIX = "_prior"


def new_image(name, size, color, fill=(0, 0, 0, 1)):
    """A new image that takes the name: later steps find bakes by name, and an image already
    holding it, such as one the carried garment brought in, would be found in its place."""
    held = bpy.data.images.get(name)
    if held is not None:
        held.name = name + PRIOR_SUFFIX
    image = bpy.data.images.new(name, size, size, alpha=False)
    image.colorspace_settings.name = color
    image.generated_color = fill
    return image


def rig(low, armature, bone):
    """Weight every vertex to the socket's bone and put the mesh on the armature."""
    if bone not in armature.data.bones:
        raise SystemExit("The mannequin has no bone " + bone)
    group = low.vertex_groups.new(name=bone)
    group.add(range(len(low.data.vertices)), 1.0, "REPLACE")
    modifier = low.modifiers.new("Armature", "ARMATURE")
    modifier.object = armature
    world = low.matrix_world.copy()
    low.parent = armature
    low.matrix_parent_inverse = armature.matrix_world.inverted()
    low.matrix_world = world


def export(path, low, armature):
    select_only(low, armature)
    options = {
        "filepath": path,
        "export_format": "GLB",
        "use_selection": True,
        "export_yup": True,
        "export_skins": True,
        "export_def_bones": False,
        "export_animations": False,
        "export_colors": False,
        "export_extras": False,
        "export_tangents": True,  # normal maps follow them
        # Morph targets (a layer's form targets) whole: the character code reads no sparse ones
        "export_try_sparse_sk": False,
        "export_morph_normal": False,
        "export_image_format": "AUTO",
    }
    known = {p.identifier for p in bpy.ops.export_scene.gltf.get_rna_type().properties}
    bpy.ops.export_scene.gltf(**{key: value for key, value in options.items() if key in known})
    print("[fit] wrote", path)


def render(path, view, color):
    """A plain render of the scene from the front (0) or side (90)."""
    scene = bpy.context.scene
    scene.render.engine = "BLENDER_WORKBENCH"
    scene.display.shading.light = "STUDIO"
    scene.display.shading.color_type = color
    scene.render.resolution_x, scene.render.resolution_y = 700, 900
    camera = scene.camera
    if camera is None:
        camera = bpy.data.objects.new("camera", bpy.data.cameras.new("camera"))
        scene.collection.objects.link(camera)
        scene.camera = camera
    camera.data.type = "ORTHO"
    camera.data.ortho_scale = 2.3
    angle = math.radians(view)
    target = Vector((0, 0, 1.02))
    camera.location = target + Vector((math.sin(angle) * 6, -math.cos(angle) * 6, 0))
    camera.rotation_euler = (target - camera.location).to_track_quat("-Z", "Y").to_euler()
    scene.render.filepath = path
    bpy.ops.render.render(write_still=True)
# Vertices this close together are one, in the figure's own units
WELD = 1e-5


def pieces(mesh):
    """A bmesh's connected pieces, each a list of the faces joined through shared edges."""
    seen, found = set(), []
    for start in mesh.faces:
        if start in seen:
            continue
        piece, stack = [], [start]
        seen.add(start)
        while stack:
            face = stack.pop()
            piece.append(face)
            for edge in face.edges:
                for other in edge.link_faces:
                    if other not in seen:
                        seen.add(other)
                        stack.append(other)
        found.append(piece)
    return found


def import_unrigged(path):
    """A garment from a glb without the armature the file holds or anything else in it, its
    weights and shape keys kept."""
    before = set(bpy.data.objects)
    bpy.ops.import_scene.gltf(filepath=os.path.abspath(path))
    imported = set(bpy.data.objects) - before
    # The biggest mesh: the glTF importer brings a small sphere along to draw bones with
    garment = max((o for o in imported if o.type == "MESH"), key=lambda o: len(o.data.vertices))
    world = garment.matrix_world.copy()
    garment.parent = None
    garment.matrix_world = world
    garment.modifiers.clear()
    for obj in imported - {garment}:
        bpy.data.objects.remove(obj)
    return garment


def import_figure(path):
    """The figure's meshes from its glb, joined into one object."""
    before = set(bpy.data.objects)
    bpy.ops.import_scene.gltf(filepath=os.path.abspath(path))
    meshes = [o for o in set(bpy.data.objects) - before if o.type == "MESH"]
    bpy.ops.object.select_all(action="DESELECT")
    for obj in meshes:
        obj.select_set(True)
    bpy.context.view_layer.objects.active = meshes[0]
    if len(meshes) > 1:
        bpy.ops.object.join()
    figure = bpy.context.view_layer.objects.active
    figure.name = "figure"
    # TRELLIS splits its meshes at every texture seam; joined up again, pieces and pushes see
    # the surface as one. The texture coordinates stay with each face's corners.
    mesh = bmesh.new()
    mesh.from_mesh(figure.data)
    bmesh.ops.remove_doubles(mesh, verts=mesh.verts, dist=WELD)
    mesh.to_mesh(figure.data)
    mesh.free()
    return figure


def read_mask(path):
    """A black and white image as booleans, rows from the top."""
    image = bpy.data.images.load(os.path.abspath(path))
    width, height = image.size
    pixels = np.empty(width * height * 4, dtype=np.float32)
    image.pixels.foreach_get(pixels)
    # Blender's images start at the bottom row
    return np.flipud(pixels.reshape(height, width, 4)[..., 0] > 0.5)


def grown(mask, pixels):
    """A mask grown outward by some pixels, square, by shifting it."""
    out = mask.copy()
    for _ in range(pixels):
        step = out.copy()
        step[1:] |= out[:-1]
        step[:-1] |= out[1:]
        step[:, 1:] |= out[:, :-1]
        step[:, :-1] |= out[:, 1:]
        out = step
    return out


def read_image(path):
    """An image's colors as floats, rows from the top, sRGB."""
    image = bpy.data.images.load(os.path.abspath(path))
    width, height = image.size
    pixels = np.empty(width * height * 4, dtype=np.float32)
    image.pixels.foreach_get(pixels)
    return np.flipud(pixels.reshape(height, width, 4)[..., :3])


def blurred(rgb, radius):
    """A box blur of an image, run twice, by running sums."""
    out = rgb.astype(np.float64)
    for _ in range(2):
        for axis in (0, 1):
            padded = np.concatenate([np.repeat(out.take([0], axis), radius + 1, axis), out,
                                     np.repeat(out.take([-1], axis), radius, axis)], axis)
            sums = np.cumsum(padded, axis)
            upper = sums.take(range(2 * radius + 1, sums.shape[axis]), axis)
            lower = sums.take(range(0, sums.shape[axis] - 2 * radius - 1), axis)
            out = (upper - lower) / (2 * radius + 1)
    return out


def face_normals(obj):
    obj.data.update()
    normals = np.empty(len(obj.data.polygons) * 3)
    obj.data.polygons.foreach_get("normal", normals)
    return normals.reshape(-1, 3)
