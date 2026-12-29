"""Writing glTF files from Blender, with the settings every tool here shares."""

import bpy

# How a rig's clips are written: each NLA track as its own animation, sampled every frame
CLIPS = {
    "export_animations": True,
    "export_nla_strips": True,
    "export_force_sampling": True,
    "export_frame_range": False,
}


def write_glb(path, **settings):
    """Write the scene as a binary glTF file, skinned, with every bone and no clips. Settings are
    more of the exporter's, or other values for these; ones this Blender's exporter doesn't have
    are left out."""
    options = {
        "export_format": "GLB",
        "export_yup": True,
        "export_skins": True,
        "export_def_bones": False,
        "export_animations": False,
        "export_colors": False,
        "export_extras": False,
        **settings,
    }
    known = {p.identifier for p in bpy.ops.export_scene.gltf.get_rna_type().properties}
    bpy.ops.export_scene.gltf(filepath=str(path),
                              **{key: value for key, value in options.items() if key in known})
