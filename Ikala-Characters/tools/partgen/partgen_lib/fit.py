"""Kept meshes fitted onto the mannequin: layers, body parts, extensions, accessories, armor."""
import json
import pathlib
import shutil

from partgen_lib.rules import (BODY_SIDE, PLAN, TOOLS, armor_of, beyond_of, body_of, extension_of,
    folded_shapes, hand_made, is_armor, layer_forms, layer_limits, layer_of, layers_of,
    load_json_with_comments, locked_sliders, material_template, other_side, plan_radii, rule_of,
    shell_slots, side_of, socket_of, templated, thickest_form)
from partgen_lib.batch import (ENV, PREVIEWS, Staging, back_image, entry_env, environment,
    fit_image, fit_number, fresh, kept, ready, run_blender, simplifier_args, source_mesh)
from partgen_lib.masks import (BACK_CUT, COLORED_MASK, GUIDE_VARIANT, back_area, bare_ends,
    guide_key, guides, painted_area, painted_on)
from partgen_lib.backs import make_backs
from partgen_lib.meshes import cut_out, cut_picture


PLAN_ID = "ikala:biped"
# The palette channels a generated part's tint mask channels take, biggest color group first
MASK_PALETTE = {"r": "primary", "g": "secondary", "b": "tertiary", "a": "accent"}
# A fit is rejected, keeping the last part, when any of its meshes (see blender/check_part.py)
# has more than FOLDED_MOST percent of its faces folded back onto a neighbor or UV_OVERLAP_MOST
# percent of its UV area covered twice, or fewer than TEXELS_LEAST texels a meter; or when a
# garment shows more than SHOWING_MOST percent of the body, or has more than INSIDE_MOST percent
# of itself inside it, in any test pose, unless its layer's rule or its brief's "fit" sets
# "showingMost" or "insideMost". Non-manifold edges are only reported: open hems and
# sheets have them. A thin shell's rim, its top and bottom faces meeting, counts as folded:
# helmets have up to 2.2%. A cape made from a template has both its sides on the one picture,
# so its UV overlap isn't checked; up to 8% is small overlaps the unwrap leaves, which don't show
FOLDED_MOST = 3.0
UV_OVERLAP_MOST = 10.0
TEXELS_LEAST = 256
SHOWING_MOST = 8.0
INSIDE_MOST = 6.0
CHECKS = "checks.json"
# An accessory's or armor's test poses (see blender/pose_accessory.py), in its fit folder, with
# pictures in POSED_RENDERS; kept in its manifest entry under ACCESSORY_POSES, by part file, and
# shown, not judged: a rigid piece at a bending joint, a pauldron or a hip pouch, meets the body in
# some poses however well it is fitted
POSED = "poses.json"
POSED_RENDERS = "poses"
ACCESSORY_POSES = "accessoryPoses"
# What each fit_layer step writes and the next reads back
LAYER_REPORTS = ["fit.json", "shape.json", "shell.json", "weights.json", "bake.json"]
# The palette channel a clothing tint group takes once its layers' own channels are used
LAYER_EXTRA_CHANNEL = "accent"
# The palette channel a body part's skin-like tint group takes
SKIN_CHANNEL = "skin"
# A hand-made part's tint mask channels, in its materials' order (see blender/tints.py)
MASK_CHANNELS = ("r", "g", "b", "a")
# How far a garment built from the mannequin's skin lets its baked normals lean, in degrees:
# its smooth surface shows the crumples of TRELLIS's cloth as blotches past that
SHELL_LEAN = 15
# What form_layer.py reports in its preview folder (see add_form_targets)
FORM_REPORT = "form.json"
# Where generated armor's meshes go in the content folder
ARMOR_FOLDER = "armor"


def run_step(config, script, log, report, *arguments):
    """Run a fit step (see run_blender) that writes a report. Gives the report, or None if the step
    failed or wrote none."""
    if not run_blender(config, script, log, *arguments) or not report.exists():
        return None
    return json.loads(report.read_text(encoding="utf8"))


def write_definition(content, name, definition, *about):
    """Write a part's definition file into the content folder, headed by what it was made from."""
    path = content / "part" / ("%s.json" % name)
    path.parent.mkdir(parents=True, exist_ok=True)
    header = ("// %s\n// Written by Ikala-Characters/tools/partgen/partgen.py\n"
              % ", ".join(about))
    path.write_text(header + json.dumps([definition], indent=2) + "\n", encoding="utf8")


def read_definitions(path):
    """A part file's comments heading it, and its definitions."""
    header = "".join(line for line in path.read_text(encoding="utf8").splitlines(keepends=True)
                     if line.startswith("//"))
    return header, load_json_with_comments(path)


def made_from(batch, brief, image):
    """What a part made from a picture says it is (see write_definition)."""
    return brief["description"], "batch " + batch.name, "image %d" % image


def saved_placement(definition, meshes):
    """The placement an earlier part definition holds, or None: by variant, only for the
    variants that show the same mesh file as before. A variant given its own mesh, like a female
    fit where the male mesh was shown before, loses the placement that lined the old one up."""
    if not definition.exists():
        return None
    text = "\n".join(line for line in definition.read_text(encoding="utf8").splitlines()
                     if not line.lstrip().startswith("//"))
    try:
        parts = json.loads(text)
    except json.JSONDecodeError:
        print("Couldn't read %s; its placement, if any, is lost" % definition)
        return None
    def shown(variant, by_variant):
        mesh = by_variant.get(variant, by_variant.get("*", ""))
        return mesh.split("#", 1)[0]

    for part in parts if isinstance(parts, list) else [parts]:
        if part.get("placement"):
            old = part.get("meshes", {})
            kept = {variant: placement for variant, placement in part["placement"].items()
                    if shown(variant, old) == shown(variant, meshes)}
            # A variant with its own mesh now would fall back to the "*" placement, which lined
            # up another mesh: it stays where its own fit put it instead
            for variant in meshes:
                if (variant != "*" and variant not in kept and "*" in kept
                        and shown(variant, meshes) != shown("*", old)):
                    kept[variant] = {}
            dropped = sorted(set(part["placement"]) - set(kept))
            if dropped:
                print("%s: its %s placement was for another mesh, so it is dropped"
                      % (definition.name, ", ".join(dropped)))
            return kept or None
    return None


def material_slot(name, tints, template):
    """A part's material slot, of the given template: its tint mask channels take the costume's
    palette channels, and default to the colors the fit found, which give the part its own look."""
    defaults = json.loads(tints.read_text(encoding="utf8")) if tints.exists() else {}
    slot = {"name": name, "template": template}
    if defaults:
        slot["channels"] = {mask: MASK_PALETTE[mask] for mask in defaults}
        slot["defaults"] = defaults
    return slot


def flap_args(rule):
    """shell_layer.py's and variant_layer.py's arguments for a layer's flap and cuffs (see
    layers.json)."""
    out = []
    for key in ("flap", "cuffs"):
        if key in rule:
            out += ["--" + key, "%s,%s" % (rule[key]["width"], rule[key]["lift"])]
    return out


def hang_args(rule):
    """shape_layer.py's, weight_layer.py's, variant_layer.py's and form_layer.py's argument for a
    layer that hangs over both legs as one, like a skirt (see layers.json)."""
    return ["--hang"] if rule.get("hangs") else []


def cut_args(rule):
    """shape_layer.py's and variant_layer.py's arguments for a layer's cut (see layers.json)."""
    if "cut" not in rule:
        return []
    cut = rule["cut"]
    return ["--cut", "%s,%s,%s" % (cut["seam"], cut["keep"], cut.get("offset", 0))]


def fit_layer(config, batch, brief):
    """Line a clothing figure up on the mannequin it was painted on, cut the garment out of it
    by where the image was painted, shape it to sit outside the body within its triangle budget,
    weight it to the rig, checking it in a few poses, bake its textures and tint masks, and
    write it to the content folder as a layer part, with a female version. Gives its part ID
    in a list and its manifest fields (see fit_one), or None if a step failed."""
    folder = batch.brief_folder(brief["id"])
    out = folder / "fit"
    out.mkdir(exist_ok=True)
    fresh(out, LAYER_REPORTS)
    body = pathlib.Path(config["mannequin"]).with_suffix(".blend")
    painted = painted_area(config, brief, out)
    if painted is None:
        return
    report = run_step(
        config, "fit_layer.py", folder / "fit.log", out / "fit.json",
        "--mesh", folder / brief["mesh"]["file"], "--body", body, "--out", out,
        "--painted", painted, "--painted-back", out / "painted_back.png",
        "--guide", guides(config) / "guide.json")
    if report is None:
        print("Lining up failed for %s; see %s" % (brief["id"], folder / "fit.log"))
        return
    rule = layer_of(brief)[1]
    report["shape"] = run_step(
        config, "shape_layer.py", folder / "shape.log", out / "shape.json",
        "--garment", out / "garment.glb", "--body", body, "--out", out,
        "--gap", rule["gap"], "--triangles", rule["triangles"],
        "--bare", ",".join(bare_ends(layer_of(brief)[0])),
        "--painted", painted, "--guide", guides(config) / "guide.json",
        *(["--reach", rule["reach"]] if "reach" in rule else []),
        *cut_args(rule), *hang_args(rule), *simplifier_args(config))
    if report["shape"] is None:
        print("Shaping failed for %s; see %s" % (brief["id"], folder / "shape.log"))
        return
    if rule.get("shell") or rule.get("hangs"):
        # The mannequin's skin, cut where the image painted, replaces the reshaped figure; a
        # hanging garment's has a skirt of rings below the waist
        report["shell"] = run_step(
            config, "shell_layer.py", folder / "shell.log", out / "shell.json",
            "--garment", out / "garment.glb", "--body", body, "--out", out,
            "--painted", painted, "--painted-back", out / "painted_back.png",
            "--guide", guides(config) / "guide.json", "--slots", shell_slots(brief),
            "--gap", rule["gap"], "--triangles", rule["triangles"],
            *(["--reach", rule["reach"]] if "reach" in rule else []),
            *cut_args(rule), *flap_args(rule), *hang_args(rule), *simplifier_args(config))
        if report["shell"] is None:
            print("Building the shell failed for %s; see %s" % (brief["id"],
                                                               folder / "shell.log"))
            return
    weights = run_step(config, "weight_layer.py", folder / "weights.log", out / "weights.json",
                       "--garment", out / "shaped.glb", "--body", body, "--out", out,
                       "--bare", ",".join(bare_ends(layer_of(brief)[0])), *hang_args(rule))
    if weights is None:
        print("Weighting failed for %s; see %s" % (brief["id"], folder / "weights.log"))
        return
    report["poses"] = weights["poses"]
    image = fit_image(folder, brief)
    # A picture of the garment from behind colors its back, when there is one
    back = back_image(folder, brief)
    back_args = []
    if back is not None:
        picture, back_painted, back_colored = back_area(config, brief, out, back)
        back_args = ["--back-image", picture, "--back-painted", back_painted,
                     "--back-colored", back_colored,
                     "--back-guide", guides(config, layer_of(brief)[0], "back") / "guide.json"]
    report["bake"] = run_step(
        config, "bake_layer.py", folder / "bake.log", out / "bake.json",
        "--weighted", out / "weighted.blend", "--figure", out / "pushed.glb",
        "--rebuilt", out / "rebuilt.glb",
        *(["--max-lean", SHELL_LEAN] if rule.get("shell") or rule.get("hangs") else []),
        "--image", image, "--painted", painted,
        *(["--colored", out / COLORED_MASK] if (out / COLORED_MASK).exists() else []),
        "--guide", guides(config) / "guide.json", "--out", out,
        "--name", brief["id"],
        *(["--tint-smallest", rule["tintSmallest"]] if "tintSmallest" in rule else []),
        *back_args)
    if report["bake"] is None:
        print("Baking failed for %s; see %s" % (brief["id"], folder / "bake.log"))
        return
    part_id = write_layer_part(config, batch, brief, out, rule)
    if part_id is None:
        return None
    print("line-up", report)
    return [part_id], {"lineUp": report}


def layer_slot(name, layers, defaults, template):
    """A clothing part's material slot, of the given template. Each layer tints with its own
    palette channel, so a shirt, trousers and a jacket worn together can differ: an outfit's tint
    groups take its layers' channels in order, and any group past them the accent."""
    rules = json.loads((TOOLS / "layers.json").read_text(encoding="utf8"))
    channels = [rules[layer]["palette"] for layer in layers if "palette" in rules[layer]]
    slot = {"name": name, "template": template}
    if defaults:
        masks = sorted(defaults)
        slot["channels"] = {mask: channels[i] if i < len(channels) else LAYER_EXTRA_CHANNEL
                            for i, mask in enumerate(masks)}
        slot["defaults"] = defaults
    return slot


def add_form_targets(config, folder, brief, out, rule, variant, target, log_name=None):
    """Give a layer's mesh its clothing form targets in place (see form_layer.py): a move per body
    slot out to the bulkiest form, which the character code scales by how far the body part worn
    there stands out, after pulling a layer others go over in to its reach. Its report
    (FORM_REPORT, see form_report; none for a rule without targets) says which slots it really
    covers and how far it stands out over each. Gives whether it worked."""
    suffix = "" if variant == GUIDE_VARIANT else "_" + variant
    preview = out / ("form" + suffix)
    # A report of an earlier mesh would pass for this one's
    fresh(preview, [FORM_REPORT])
    forms = layer_forms()
    if not forms or not rule.get("forms", True):
        return True
    mannequins = pathlib.Path(config["mannequin"]).parent
    log = folder / ("%s%s.log" % (log_name or "form", suffix))
    temporary = target.with_name(target.stem + "_forms.glb")
    slots, reach = layer_limits(brief)
    if rule.get("hangs"):
        # A hanging garment, like a robe, stands well off the body by design, and nothing goes
        # snugly over it: pulling it in to a shirt's reach squashes its wide sleeves onto the
        # arms, webbing under the armpits with the body showing through
        reach = None
    if not run_blender(config, "form_layer.py", log, "--mesh", target,
                       "--body", mannequins / ("%s.blend" % variant),
                       "--share", forms[-1][1], "--radii", json.dumps(plan_radii(variant)),
                       "--slots", ",".join(slots),
                       *(["--reach", reach] if reach is not None else []),
                       "--gap", rule["gap"], *hang_args(rule),
                       "--out", temporary, "--preview", preview):
        print("The %s form targets failed for %s; see %s" % (variant, brief["id"], log))
        temporary.unlink(missing_ok=True)
        return False
    temporary.replace(target)
    return True


def form_report(out):
    """What the form targets given to the guide's mesh (see add_form_targets, its reports under
    out) found it covers and how far it stands out over each slot, or None if it was given none."""
    path = out / "form" / FORM_REPORT
    return json.loads(path.read_text(encoding="utf8")) if path.exists() else None


def set_covered(definition, report, slots):
    """Write what a form report found into a layer's definition: the slots it covers, when they
    aren't all of its layers' slots, and how far it stands out over each."""
    definition.pop("covers", None)
    definition.pop("standoff", None)
    if set(report.get("covers", [])) != set(slots):
        definition["covers"] = report.get("covers", [])
    if report.get("standoff"):
        definition["standoff"] = report["standoff"]


def drop_form_meshes(content, name, suffix):
    """Delete a layer's whole meshes for each clothing form, which a content folder may still hold:
    the mesh's form targets take their place."""
    for form, _ in layer_forms():
        old = content / ("layer/%s%s_%s.glb" % (name, suffix, form))
        old.unlink(missing_ok=True)
        shutil.rmtree(old.with_name(old.stem + "_masks"), ignore_errors=True)


def write_layer_part(config, batch, brief, out, rule):
    """Put a baked garment in the content folder as a layer part: the male mesh, a female one
    carried over through the body cages, each with its clothing form targets (see
    add_form_targets) and its tint mask beside it (found by the file's name), and the part's
    definition. Other body types wear the male's. Gives the part's ID, or None if a mesh failed."""
    folder = batch.brief_folder(brief["id"])
    content = pathlib.Path(config["content"])
    mannequins = pathlib.Path(config["mannequin"]).parent
    name = brief["id"]
    meshes = {}
    for variant in (GUIDE_VARIANT, "female"):
        suffix = "" if variant == GUIDE_VARIANT else "_" + variant
        glb = "layer/%s%s.glb" % (name, suffix)
        meshes["*" if variant == GUIDE_VARIANT else variant] = "%s#%s" % (glb, name)
        target = content / glb
        target.parent.mkdir(parents=True, exist_ok=True)
        drop_form_meshes(content, name, suffix)
        log = folder / ("variant%s.log" % suffix)
        if variant == GUIDE_VARIANT:
            shutil.copyfile(out / "baked.glb", target)
        elif not run_blender(config, "variant_layer.py", log,
                             "--baked", out / "baked.glb",
                             "--body", mannequins / ("%s.blend" % variant),
                             "--from-cage", mannequins / ("%s_cage.npz" % GUIDE_VARIANT),
                             "--to-cage", mannequins / ("%s_cage.npz" % variant),
                             "--gap", rule["gap"],
                             "--name", name, "--out", target, "--preview", out,
                             "--bare", ",".join(bare_ends(layer_of(brief)[0])),
                             *(["--reach", rule["reach"]] if "reach" in rule else []),
                             *cut_args(rule), *hang_args(rule),
                             *(["--shell-slots", shell_slots(brief), "--masks",
                                out / (name + "_masks") / (name + "_emit.png"),
                                "--triangles", rule["triangles"], *flap_args(rule),
                                *simplifier_args(config)]
                               if rule.get("shell") or rule.get("hangs") else [])):
            print("The %s mesh failed for %s; see %s" % (variant, name, log))
            return None
        if not add_form_targets(config, folder, brief, out, rule, variant, target):
            return None
        masks = target.with_name(target.stem + "_masks")
        shutil.rmtree(masks, ignore_errors=True)
        # A variant built afresh bakes its own mask beside the fit; others share the guide's UVs
        own = out / masks.name
        if variant != GUIDE_VARIANT and own.exists():
            shutil.copytree(own, masks)
        else:
            shutil.copytree(out / (name + "_masks"), masks)
    defaults = json.loads((out / "bake.json").read_text(encoding="utf8"))["defaults"]
    layers = layers_of(brief)
    part_id = "%s:part/%s/%s" % (config["namespace"], layers[0], name)
    part = {
        "id": part_id,
        "plan": PLAN_ID,
        "kind": "layer",
        "fills": layers,
        "meshes": meshes,
        "materialSlots": [layer_slot(name, layers, defaults, material_template(brief))],
        "tags": brief.get("tags", []),
    }
    if brief.get("fitsOver"):
        # The thickest body part it goes over in the editor
        part["fitsOver"] = brief["fitsOver"]
    # What the guide's mesh really covers and how far it stands out, from its form targets' report
    report = form_report(out)
    if report:
        set_covered(part, report, layer_limits(brief)[0])
    write_definition(content, name, part, *made_from(batch, brief, brief["mesh"]["image"]))
    return part_id


def layer_forms_again(config, batch, brief):
    """Give a fitted layer's meshes in the content folder their clothing form targets again, in
    place, for when what makes them has changed (see add_form_targets), and its definition what they
    found. The rest of the definition is kept: the brief's fit folder may hold a newer fit that was
    rejected, whose tints are another mesh's. Gives whether it worked."""
    folder = batch.brief_folder(brief["id"])
    out = folder / "fit"
    content = pathlib.Path(config["content"])
    name = brief["id"]
    path = content / "part" / ("%s.json" % name)
    if not path.exists():
        print("%s has no definition in the content folder; fit it again" % name)
        return False
    header, definitions = read_definitions(path)
    rule = layer_of(brief)[1]
    for variant in (GUIDE_VARIANT, "female"):
        suffix = "" if variant == GUIDE_VARIANT else "_" + variant
        target = content / ("layer/%s%s.glb" % (name, suffix))
        if not target.exists():
            if variant == GUIDE_VARIANT:
                print("%s has no mesh in the content folder; fit it again" % name)
                return False
            continue
        drop_form_meshes(content, name, suffix)
        if not add_form_targets(config, folder, brief, out, rule, variant, target):
            return False
    report = form_report(out)
    if report:
        set_covered(definitions[0], report, layer_limits(brief)[0])
        path.write_text(header + json.dumps(definitions, indent=2) + "\n", encoding="utf8")
    return True


def forms_again(config, batch, brief):
    """Give a fitted layer's or armor's meshes their clothing form targets again, staged as a fit
    is, so a failure leaves the content folder as it was. Gives whether it worked."""
    staging = Staging(config, batch, brief)
    try:
        worked = (armor_forms if is_armor(brief) else layer_forms_again)(
            staging.config, batch, brief)
    except BaseException:
        staging.discard()
        raise
    if worked:
        staging.commit()
    else:
        staging.discard()
    return worked


def body_slot(name, defaults, skin, rule, template, channels=None, materials=None):
    """A body part's material slot, of the given template: its skin-like tint group takes the
    character's skin color, its main other one the rule's palette channel, and any further ones
    the accent, each showing the part's own color until the design colors that channel. A
    hand-made part may name its materials' channels instead, in its materials' order, like a
    graph head's eyes; its tint groups are the materials that show (materials, from the bake),
    in order (see bake_body.material_groups)."""
    slot = {"name": name, "template": template}
    if defaults and channels and materials is not None:
        named = [channels[m] if m < len(channels) else LAYER_EXTRA_CHANNEL for m in materials]
        slot["channels"] = {mask: named[k] for k, mask in enumerate(MASK_CHANNELS)
                            if mask in defaults and k < len(named)}
        slot["defaults"] = defaults
    elif defaults:
        others = iter([rule.get("palette", LAYER_EXTRA_CHANNEL)])
        slot["channels"] = {mask: SKIN_CHANNEL if mask == skin
                            else next(others, LAYER_EXTRA_CHANNEL)
                            for mask in sorted(defaults)}
        slot["defaults"] = defaults
    return slot


def part_fx(brief, socket_id, mirrored):
    """The effects an accessory brief puts on its part (its "fx", as the part format writes them),
    at its socket unless one names a bone or socket, mirrored across the body for the right side's
    copy."""
    uses = []
    for given in brief.get("fx", []):
        use = dict(given)
        if "bone" not in use and "socket" not in use:
            use["socket"] = socket_id
        if mirrored:
            for key in ("offset", "to"):
                if key in use:
                    use[key] = [-use[key][0]] + list(use[key][1:])
        uses.append(use)
    return uses


def part_rules(brief, rule, folded=()):
    """What a body part hides, locks and replaces, as its definition writes them: "hidesLayers"
    and "hidesSockets" from its rule's "hides" with the brief's over it (a head's hides hair and
    beards; a troll's brief can keep them), "locksSliders" from the brief's "locks" and the
    sliders its folded shape bones leave nothing to move, and "replaces" from the brief's tags.
    A rule's own "locks" and "replaces", as a closed helmet's "replaces", are the brief's
    defaults."""
    rules = {}
    hides = dict(rule.get("hides", {}), **brief.get("hides", {}))
    if hides.get("layers"):
        rules["hidesLayers"] = list(hides["layers"])
    if hides.get("sockets"):
        rules["hidesSockets"] = list(hides["sockets"])
    locks = list(brief.get("locks", rule.get("locks", [])))
    locks += [s for s in locked_sliders(folded) if s not in locks]
    if locks:
        rules["locksSliders"] = locks
    replaces = brief.get("replaces", rule.get("replaces"))
    if replaces:
        rules["replaces"] = {"tags": list(replaces)}
    return rules


def body_sides(brief, part):
    """The parts a body brief makes, as (side, part name): "l" and "r" for one on the left, whose
    right is its mirror, or one "m" for one on the middle line, like a head, named as the brief."""
    if part["paired"]:
        return [(side, "%s_%s" % (brief["id"], side)) for side in ("l", "r")]
    return [("m", brief["id"])]


def write_body_part(config, batch, brief, part, rule):
    """Put a fitted body part in the content folder as two body parts, the left (as generated)
    and the right (mirrored, re-welded to the right side's rings by blender/variant_body.py),
    or as one for a part on the middle line, like a head, each with a male mesh, a female one
    and their tint masks, and their definitions. Gives the parts' IDs, or None if a mesh
    failed."""
    folder = batch.brief_folder(brief["id"])
    out = folder / "fit"
    content = pathlib.Path(config["content"])
    mannequins = pathlib.Path(config["mannequin"]).parent
    bake = json.loads((out / "bake.json").read_text(encoding="utf8"))
    cages = ["--from-cage", mannequins / ("%s_cage.npz" % GUIDE_VARIANT),
             "--to-cage", mannequins / "female_cage.npz"]
    ids = []
    definitions = []
    shaped = json.loads((out / "shape.json").read_text(encoding="utf8")).get("extents", {})
    forms = [shaped.get("form")]
    for side, name in body_sides(brief, part):
        mirror = side == "r"
        slots = [other_side(s) if mirror else s for s in part["covers"]]
        unclothed = [other_side(s) if mirror else s for s in brief.get("unclothed", [])]
        seams = {other_side(s) if mirror else s: mode for s, mode in part["seams"].items()}
        left_open = ",".join(s for s, mode in seams.items() if mode == "open")
        meshes = {}
        for variant, body, extra in ((GUIDE_VARIANT, GUIDE_VARIANT, []),
                                     ("female", "female", cages)):
            glb = "body/%s%s.glb" % (name, "" if variant == GUIDE_VARIANT else "_female")
            target = content / glb
            target.parent.mkdir(parents=True, exist_ok=True)
            log = folder / ("variant_%s_%s.log" % (side, variant))
            fresh(out / ("%s_%s" % (side, variant)), ["variant.json"])
            if not run_blender(config, "variant_body.py", log,
                               "--baked", out / "baked.glb",
                               "--body", mannequins / ("%s.blend" % body), *extra,
                               *(["--mirror"] if mirror else []),
                               "--slots", ",".join(slots), "--name", name, "--out", target,
                               "--preview", out / ("%s_%s" % (side, variant)),
                               *(["--open", left_open] if left_open else []),
                               *(["--unclothed", ",".join(unclothed)] if unclothed else [])):
                print("The %s %s mesh failed for %s; see %s" % (variant, side, brief["id"], log))
                return None
            variant_report = out / ("%s_%s" % (side, variant)) / "variant.json"
            if variant_report.exists():
                forms.append(json.loads(variant_report.read_text(encoding="utf8")).get("form"))
            masks = target.with_name(target.stem + "_masks")
            shutil.rmtree(masks, ignore_errors=True)
            shutil.copytree(out / (brief["id"] + "_masks"), masks)
            meshes["*" if variant == GUIDE_VARIANT else variant] = "%s#%s" % (glb, name)
        part_id = "%s:part/body/%s" % (config["namespace"], name)
        definition = {
            "id": part_id,
            "plan": PLAN_ID,
            "kind": "body",
            "fills": slots,
            "meshes": meshes,
            "materialSlots": [body_slot(brief["id"], bake["defaults"], bake.get("skin"), rule,
                                        material_template(brief), brief.get("channels"),
                                        bake.get("materials"))],
            "tags": brief.get("tags", []),
        }
        if part["paired"]:
            # The other side's part, which the editor puts on along with this one
            definition["pair"] = "%s:part/body/%s_%s" % (config["namespace"], brief["id"],
                                                         "r" if side == "l" else "l")
        if any(mode != "weld" for mode in seams.values()):
            definition["seams"] = {s: mode for s, mode in seams.items() if mode != "weld"}
        if unclothed:
            definition["unclothed"] = unclothed
        definition.update(part_rules(brief, rule, folded_shapes(part, rule)))
        definitions.append((side, name, definition))
        ids.append(part_id)
    # One size for both sides and bodies: the brief's, else the thickest any of them needs
    form = brief.get("size") or thickest_form(f for f in forms if f)
    for side, name, definition in definitions:
        if form is not None:
            definition["form"] = form
        made = ("hand-made from %s" % pathlib.Path(brief["source"]).name if hand_made(brief)
                else "image %d" % brief["mesh"]["image"])
        write_definition(content, name, definition, brief["description"],
                         {"l": "left", "r": "right"}.get(side, "middle") + " side",
                         "batch " + batch.name, made)
    measure_standoffs(config, batch, brief)
    return ids


def measure_standoffs(config, batch, brief):
    """Measure how far each side of a body part stands out over each slot it fills
    (blender/measure_standoff.py, on its guide mesh) and write it into its part definition as
    "standoff", and over each of those slots' four sides as "standoffSides", which clothing over
    it is pushed out by. Gives whether every side worked."""
    folder = batch.brief_folder(brief["id"])
    content = pathlib.Path(config["content"])
    worked = True
    for side, name in body_sides(brief, body_of(brief)[0]):
        path = content / "part" / ("%s.json" % name)
        if not path.exists():
            continue
        header, definitions = read_definitions(path)
        definition = definitions[0]
        glb = definition["meshes"]["*"].split("#", 1)[0]
        out = folder / "fit" / ("standoff_%s.json" % side)
        log = folder / ("standoff_%s.log" % side)
        out.unlink(missing_ok=True)
        measured = run_step(config, "measure_standoff.py", log, out, "--part", content / glb,
                            "--mannequin", config["mannequin"],
                            "--slots", ",".join(definition["fills"]), "--out", out)
        if measured is None:
            print("Measuring %s's standoff failed; see %s" % (name, log))
            worked = False
            continue
        definition["standoff"] = measured["standoff"]
        for key in ("standoffSides", "rests"):
            if measured.get(key):
                definition[key] = measured[key]
            else:
                definition.pop(key, None)
        path.write_text(header + json.dumps(definitions, indent=2) + "\n", encoding="utf8")
        print("standoff", name, json.dumps(measured))
    return worked


def fit_body_part(config, batch, brief):
    """Fit a body part's mesh to the mannequin: line it up and cut it out at its seams
    (blender/fit_body.py), shape it into a solid welded to its welded seams' rings
    (shape_body.py), weight it (weight_body.py) and bake its textures (bake_body.py), all in
    the brief's fit folder. Gives the reports, or None if a step failed.

    A hand-made part (a brief's "source") is already where it goes: it is only cut at its seams,
    and baked from its own materials' colors, with no picture. A source that is a geometry graph
    is built into its glb first."""
    part, rule = body_of(brief)
    fit = dict(rule, **brief.get("fit", {}))
    folder = batch.brief_folder(brief["id"])
    out = folder / "fit"
    out.mkdir(exist_ok=True)
    body = pathlib.Path(config["mannequin"]).with_suffix(".blend")
    slots = ",".join(part["covers"])
    left_open = ",".join(seam for seam, mode in part["seams"].items() if mode == "open")
    if hand_made(brief):
        source = source_mesh(config, brief, folder)
        if source is None:
            print("%s: building its graph failed; see %s" % (brief["id"], folder / "build_parts.log"))
            return None
        mesh_args = ["--mesh", source, "--placed"]
        picture_args = []
    else:
        mesh_args = ["--mesh", folder / brief["mesh"]["file"], "--guide",
                     guides(config, part) / "guide.json", "--image", fit_image(folder, brief)]
        picture_args = ["--image", fit_image(folder, brief),
                        "--painted", painted_area(config, brief, out),
                        "--guide", guides(config, part) / "guide.json"]
    # A picture of the part's other side colors it, when there is one (see backs.py)
    back = None if hand_made(brief) else back_image(folder, brief)
    back_args = []
    if back is not None:
        picture, back_painted, _ = back_area(config, brief, out, back)
        # Both pictures' objects cut out, which leaves out the soft shadows they cast on the
        # white below them: gray enough to count as the part, they colored a paw's wrist pale
        back_args = ["--back-image", picture, "--back-painted", back_painted,
                     "--back-guide", guides(config, part, "back") / "guide.json",
                     "--cut", cut_out(config, folder, fit_number(brief)),
                     "--back-cut", cut_picture(config, picture, out / BACK_CUT)]
    steps = [
        ("fit_body.py", "fit.json",
         [*mesh_args, "--body", body, "--out", out, "--slots", slots]
         + (["--isolated"] if part["isolated"] else [])
         # An animal's leg is lined up on the stand-in its picture was painted over
         + (["--stand-in", part["standIn"]] if part.get("standIn") else [])),
        ("shape_body.py", "shape.json",
         ["--part", out / "part.glb", "--body", body, "--out", out, "--slots", slots,
          "--triangles", rule["triangles"], "--beyond", beyond_of(brief, rule)]
         + (["--size", brief["size"]] if "size" in brief else [])
         # A digitigrade leg's raised heel stands out far past any clothing form; clothing leaves
         # its lower leg off instead
         + (["--unclothed", ",".join(brief["unclothed"])] if brief.get("unclothed") else [])
         # A brief may let a part be reined in further, like a bulky robot leg made to fit pants
         + (["--rein-least", fit["reinLeast"]] if "reinLeast" in fit else [])
         # And a foot standing on talons curled below its sole be squashed further to stand
         + (["--floor-least", fit["floorLeast"]] if "floorLeast" in fit else [])
         + (["--floor-whole"] if fit.get("floorWhole") else [])
         + (["--stand-in", part["standIn"]] if part.get("standIn") else [])
         + (["--open", left_open] if left_open else [])
         + (["--voxel", rule["voxel"]] if "voxel" in rule else [])
         # A hand-made mesh faces outward already; turning faces toward the bones would undo that
         + (["--outward"] if hand_made(brief) else [])
         + simplifier_args(config)),
        ("weight_body.py", "weights.json",
         ["--shaped", out / "shaped.blend", "--out", out, "--slots", slots]
         # A head that isn't human keeps only the cranium's shape weights (see folded_shapes)
         + (["--fold", ",".join(folded_shapes(part, fit))] if folded_shapes(part, fit) else [])),
        ("bake_body.py", "bake.json",
         ["--weighted", out / "weighted.blend", "--figure", out / "part.glb", *picture_args,
          "--out", out, "--name", brief["id"], "--slots", slots, *back_args]
         # A part with a small colorless material, like a talon foot's black talons in its
         # yellow, may have it split off at a smaller share (see tints.TINT_SPLIT_SHARE)
         + (["--tint-split", fit["tintSplit"]] if "tintSplit" in fit else [])
         + (["--keep-paint"] if fit.get("keepPaint") and not hand_made(brief) else [])
         # TRELLIS can make fur, like a gray wolf's, solid metal; a brief may say how metal its
         # part can be
         + (["--metal", fit["metal"]] if "metal" in fit else [])),
    ]
    reports = {}
    fresh(out, [report for _, report, _ in steps])
    for script, report, arguments in steps:
        log = folder / (pathlib.Path(script).stem + ".log")
        if not run_blender(config, script, log, *arguments) or not (out / report).exists():
            rejected = None
            if script == "shape_body.py" and (out / report).exists():
                shaped = json.loads((out / report).read_text(encoding="utf8"))
                rejected = shaped.get("extents", {}).get("rejected")
            if rejected:
                # Too big for clothing: left for review, with why
                print("%s rejected: %s" % (brief["id"], rejected))

                def note(entry, rejected=rejected):
                    entry.setdefault("notes", {})["parts"] = "rejected: " + rejected

                batch.update(brief["id"], note)
            else:
                print("%s failed for %s; see %s" % (script, brief["id"], log))
            return None
        reports[pathlib.Path(report).stem] = json.loads((out / report).read_text(encoding="utf8"))
    gaps = [p["seam_gap_mm"] for p in reports["weights"]["poses"].values()]
    extents = reports["shape"].get("extents", {})
    print("body %s: %d triangles, welded %s, open %s, seams move at most %.3f mm in poses;"
          " form %s%s%s%s" % (brief["id"], reports["shape"]["triangles"],
                              reports["shape"]["welded"] or "none",
                              reports["shape"]["open"] or "none", max(gaps, default=0),
                              extents.get("form"),
                              ", %s vertices clamped" % extents["clamped"]
                              if extents.get("clamped") else "",
                              ", floor x%s" % extents["floor_scale"]
                              if extents.get("floor_scale") else "",
                              ", hand x%s" % extents["hand_scale"]
                              if extents.get("hand_scale") else ""))
    return reports


def command_fit(config, batch, args):
    if args.forms:
        # Only the clothing form targets, for when what makes them has changed
        for brief in ready(batch.load(), args, lambda b: (b["kind"] == "layer" or is_armor(b))
                           and b["part"] is not None):
            worked = forms_again(config, batch, brief)
            print("forms", brief["part"] if worked else "failed for " + brief["id"])
        return
    if args.standoff:
        # Only how far body parts stand out over their slots, for parts whose definitions don't
        # say or when how it is measured has changed
        for brief in ready(batch.load(), args,
                           lambda b: b["kind"] == "body" and not is_armor(b)
                           and b["part"] is not None):
            measure_standoffs(config, batch, brief)
        return
    briefs = ready(batch.load(), args, lambda b: (hand_made(b) or (
        b["review"]["pick"] is not None if templated(b) else
        b["mesh"] is not None and kept(b, "mesh", args)))
                   and (args.redo or b["part"] is None))
    # Clothing is colored from a back picture too; ones it lacks are made first, while ComfyUI
    # runs, and the briefs read again to name them
    if make_backs(config, batch, briefs):
        ids = {b["id"] for b in briefs}
        briefs = [b for b in batch.load()["briefs"] if b["id"] in ids]
    for brief in briefs:
        if brief["kind"] == "layer" and not is_armor(brief) \
                and layer_of(brief)[1].get("view", "front") != "front":
            print("Fitting clothing painted from the %s isn't built yet; %s keeps its mesh"
                  % (layer_of(brief)[1]["view"], brief["id"]))
            continue
        staging = Staging(config, batch, brief)
        try:
            with painted_on(batch, brief):
                fitted = fit_one(staging.config, batch, brief)
                fitted_guides = guide_key(config)
        except BaseException:
            staging.discard()
            raise
        if not fitted:
            staging.discard()

            def failed(entry):
                # A body part rejected as too big already says why
                notes = entry.setdefault("notes", {})
                if not str(notes.get("parts", "")).startswith("rejected: "):
                    notes["parts"] = "the fit failed; the logs are in %s" % entry["id"]

            batch.update(brief["id"], failed)
            continue
        ids, fields = fitted
        checks, rejected, posed = check_fit(config, batch, brief, staging, fields)
        if rejected:
            staging.discard()
            print("%s rejected: %s" % (brief["id"], "; ".join(rejected)))

            def note(entry, rejected=rejected):
                entry.setdefault("notes", {})["parts"] = "rejected: " + "; ".join(rejected)

            batch.update(brief["id"], note)
            continue
        staging.commit()
        fields = dict(fields, checks=checks)
        if posed:
            fields[ACCESSORY_POSES] = posed
        # What it was fitted with: the merged rule, and the guides its picture was painted over
        fields[ENV] = dict(entry_env(batch, brief), fit=dict(
            environment(config, "fit"), rule=rule_of(brief)[1], guides=fitted_guides))

        def record(entry, part_id=ids[0], fields=fields):
            entry.update(fields)
            entry["part"] = part_id
            entry["review"]["part"] = None
            # Shots of the last part don't show this one
            entry["captures"] = None
            entry.get("notes", {}).pop("parts", None)

        batch.update(brief["id"], record)
        print("part", " ".join(ids))


def check_fit(config, batch, brief, staging, fields):
    """Check the meshes a fit wrote (see blender/check_part.py) and a garment's test poses
    against the limits (see FOLDED_MOST), and pose an accessory or armor (see POSED). Gives the
    checks, by mesh file, why the fit is rejected, if it is, and the accessory's poses, by mesh
    file, or None."""
    folder = batch.brief_folder(brief["id"])
    out = folder / "fit" / CHECKS
    out.parent.mkdir(exist_ok=True)
    fresh(out.parent, [CHECKS])
    glbs = [staging.folder / p for p in staging.written() if p.suffix == ".glb"]
    rejected = []
    checks = {}
    if glbs:
        found = run_step(config, "check_part.py", folder / "check.log", out, "--out", out, *glbs)
        if found is None:
            return {}, ["checking its meshes failed; see %s" % (folder / "check.log")], None
        for path, meshes in found.items():
            name = pathlib.Path(path).name
            checks[name] = meshes
            for mesh, c in meshes.items():
                if c["folded_pct"] > FOLDED_MOST:
                    rejected.append("%s has %.1f%% of its faces folded" % (mesh, c["folded_pct"]))
                if c["uv_overlap_pct"] > UV_OVERLAP_MOST and not templated(brief):
                    rejected.append("%s has %.1f%% of its UVs overlapping"
                                    % (mesh, c["uv_overlap_pct"]))
                if c["texels_per_meter"] is not None and c["texels_per_meter"] < TEXELS_LEAST:
                    rejected.append("%s has %d texels a meter" % (mesh, c["texels_per_meter"]))
    limits = rule_of(brief)[1] if brief["kind"] == "layer" else {}
    showing_most = limits.get("showingMost", SHOWING_MOST)
    inside_most = limits.get("insideMost", INSIDE_MOST)
    for pose, p in fields.get("lineUp", {}).get("poses", {}).items():
        if p.get("body_showing_pct", 0) > showing_most:
            rejected.append("%.1f%% of the body shows in the %s pose" % (p["body_showing_pct"], pose))
        if p.get("garment_inside_pct", 0) > inside_most:
            rejected.append("%.1f%% of it is inside the body in the %s pose"
                            % (p["garment_inside_pct"], pose))
    posed = None
    worn = [g for g in glbs if not g.stem.endswith("_female")]
    if worn and (brief["kind"] == "accessory" or is_armor(brief)):
        poses = folder / "fit" / POSED
        fresh(poses.parent, [POSED])
        shutil.rmtree(folder / "fit" / POSED_RENDERS, ignore_errors=True)
        found = run_step(config, "pose_accessory.py", folder / "poses.log", poses,
                         "--body", pathlib.Path(config["mannequin"]).with_suffix(".blend"),
                         "--out", poses, "--renders", folder / "fit" / POSED_RENDERS, *worn)
        if found is None:
            return checks, ["posing it failed; see %s" % (folder / "poses.log")], None
        posed = {pathlib.Path(path).name: p for path, p in found.items()}
    # Each mesh is checked once per variant; the same fault named twice says no more
    return checks, list(dict.fromkeys(rejected)), posed


def fit_one(config, batch, brief):
    """Fit one brief's part, writing into config's content folder. Gives its part IDs, the
    brief's own first, and more fields for its manifest entry; or None if a step failed."""
    if brief["kind"] == "extension":
        ids = fit_extension(config, batch, brief)
        return (ids, {}) if ids else None
    if is_armor(brief):
        ids = fit_armor(config, batch, brief)
        # Its previews are in a folder for each piece; the brief's own piece is shown
        return (ids, {PREVIEWS: "fit/" + ids[0].rsplit("/", 1)[-1]}) if ids else None
    if brief["kind"] == "layer":
        return fit_layer(config, batch, brief)
    if brief["kind"] == "body":
        reports = fit_body_part(config, batch, brief)
        if reports is None:
            return None
        part, rule = body_of(brief)
        ids = write_body_part(config, batch, brief, part, rule)
        # The clothing form and size corrections, and the seams whose bridges left faces out,
        # for the review page
        extents = dict(reports["shape"].get("extents", {}))
        if reports["shape"].get("bridge_failed_faces"):
            extents["bridge_failed"] = reports["shape"]["bridge_failed_faces"]
        return (ids, {"extents": extents}) if ids else None
    ids = fit_accessory(config, batch, brief)
    return (ids, {}) if ids else None


def fit_extension(config, batch, brief):
    """Fit a brief's mesh along its extension chain (see blender/fit_extension.py and
    extensions.json) on each body variant and write its part: an accessory on the chain, with
    the chain made as long as the brief says. The guide's body is fitted first, from the brief's
    length; the other bodies match its chain length, since a part has one. A wing gets a part for
    each side, the right the left's mirror, paired. Gives the part IDs, the brief's own side
    first, or None if a fit failed."""
    part, rule = extension_of(brief)
    folder = batch.brief_folder(brief["id"])
    content = pathlib.Path(config["content"])
    plan = load_json_with_comments(PLAN)
    chains = {"extensions": [c for c in plan["extensions"]
                             if c["id"] in (part["chain"], other_side(part["chain"]))]}
    sided = part["chain"].endswith(".L")
    names = (["%s_l" % brief["id"], "%s_r" % brief["id"]] if sided else [brief["id"]])
    meshes = [{} for _ in names]
    chain_scale = None
    # A template part, like a cape, is made from its picture, cut out; others from their mesh
    template = bool(rule.get("template"))
    pick = brief["review"]["pick"] if template else brief["mesh"]["image"]
    if template:
        source = ["--image", folder / "images" / ("%d.png" % pick),
                  "--mask", cut_out(config, folder, pick)]
        script = "fit_cape.py"
    else:
        source = ["--mesh", folder / brief["mesh"]["file"], "--chain", part["chain"]]
        script = "fit_extension.py"
        # The template cape isn't reduced; a generated mesh is
        source += simplifier_args(config)
    for variant in (GUIDE_VARIANT, "female"):
        suffix = "" if variant == GUIDE_VARIANT else "_" + variant
        out = content / "extension" / ("%s%s.glb" % (names[0], suffix))
        out.parent.mkdir(parents=True, exist_ok=True)
        renders = folder / ("fit%s" % suffix)
        renders.mkdir(exist_ok=True)
        log = folder / ("fit%s.log" % suffix)
        report = folder / ("fit%s.json" % suffix)
        report.unlink(missing_ok=True)
        mannequin = pathlib.Path(config["mannequin"]).parent / ("%s.glb" % variant)
        size = (["--length", part["length"]] if chain_scale is None
                else ["--chain-scale", chain_scale])
        fitted = run_step(
            config, script, log, report, *source,
            "--mannequin", mannequin, "--plan", json.dumps(chains),
            "--rule", json.dumps(rule), "--name", names[0], "--out", out,
            "--preview", renders, "--tints", folder / ("tints%s.json" % suffix),
            "--report", report, *size,
            *([] if variant == GUIDE_VARIANT else ["--match-tints", folder / "tints.json"]),
            *(["--mirror", names[1]] if sided else []))
        if fitted is None:
            print("fit failed for %s on the %s body; see %s" % (brief["id"], variant, log))
            return None
        if chain_scale is None:
            chain_scale = fitted["chainLength"]
        for side, name in enumerate(names):
            key = "*" if variant == GUIDE_VARIANT else variant
            # Meshes and their material keep one name on every body, as the material slot names it
            meshes[side][key] = "extension/%s%s.glb#%s" % (name, suffix, name)
    kind = part["chain"].rsplit(".", 1)[0] if sided else part["chain"]
    ids = ["%s:part/%s/%s" % (config["namespace"], kind, name) for name in names]
    tints = folder / "tints.json"
    for side, name in enumerate(names):
        chain = part["chain"] if side == 0 else other_side(part["chain"])
        definition = {"id": ids[side], "plan": PLAN_ID}
        # A chain named like a layer, like the cape, is that layer's place, so its part is
        # clothing in the layer that moves with the chain
        if any(layer["id"] == chain for layer in plan["layers"]):
            definition.update({"kind": "layer", "fills": [chain]})
        else:
            definition.update({"kind": "accessory", "rigid": False})
        definition.update({
            "extension": chain,
            "chainLength": [chain_scale],
            "meshes": meshes[side],
            # Both sides are one baked mesh, mirrored, so they share its material
            "materialSlots": [dict(material_slot(names[0], tints,
                                                  material_template(brief)))],
            "tags": brief.get("tags", []),
        })
        if sided:
            definition["pair"] = ids[1 - side]
        write_definition(content, name, definition, *made_from(batch, brief, pick))
    return ids


def fit_accessory(config, batch, brief):
    """Fit a brief's mesh as an accessory on its socket (see blender/fit_accessory.py and
    sockets.json) and write its part. Each body variant gets its own fit on its own mannequin, so
    a smaller head or narrower shoulders get a smaller, nearer accessory. A sided socket (.L/.R)
    gets a part for each side, the other side's mirrored, paired so the editor puts both on
    together. Gives the part IDs, the brief's own side first, or None if a fit failed."""
    folder = batch.brief_folder(brief["id"])
    socket, rule = socket_of(brief)
    rule = dict(rule, **brief.get("fit", {}))
    content = pathlib.Path(config["content"])
    sides = [(socket, False)]
    # A brief "oneSide" is worn on its socket's side alone, like a lantern on one hip
    if socket["id"].endswith((".L", ".R")) and not brief.get("oneSide", False):
        plan = load_json_with_comments(PLAN)
        mirror = next(s for s in plan["sockets"] if s["id"] == other_side(socket["id"]))
        sides.append((mirror, True))
    ids = []
    parts = []
    for place, mirrored in sides:
        name = brief["id"] if len(sides) == 1 else "%s_%s" % (brief["id"],
                                                              place["id"][-1].lower())
        meshes = {}
        for variant in (GUIDE_VARIANT, "female"):
            suffix = "" if variant == GUIDE_VARIANT else "_" + variant
            relative = "accessory/%s%s.glb" % (name, suffix)
            out = content / relative
            out.parent.mkdir(parents=True, exist_ok=True)
            side = "" if not mirrored else "_" + place["id"][-1].lower()
            renders = folder / ("fit%s%s" % (side, suffix))
            renders.mkdir(exist_ok=True)
            log = folder / ("fit%s%s.log" % (side, suffix))
            # The guide's colors name the part's tints; the other variants' are the same object
            tints = folder / ("tints%s.json" % suffix)
            mannequin = pathlib.Path(config["mannequin"]).parent / ("%s.glb" % variant)
            if not run_blender(
                    config, "fit_accessory.py", log,
                    "--mesh", folder / brief["mesh"]["file"], "--mannequin", mannequin,
                    "--bone", place["bone"], "--rule", json.dumps(rule), "--name", name,
                    "--out", out, "--preview", renders, "--tints", tints,
                    "--image", folder / "images" / ("%d.png" % brief["mesh"]["image"]),
                    *simplifier_args(config), *(["--mirror"] if mirrored else []),
                    # Its tint groups take the guide's channels, so both bodies tint alike
                    *([] if variant == GUIDE_VARIANT
                      else ["--match-tints", folder / "tints.json"])):
                print("fit failed for %s on the %s body; see %s" % (name, variant, log))
                return None
            meshes["*" if variant == GUIDE_VARIANT else variant] = "%s#%s" % (relative, name)
        tints = folder / "tints.json"
        part_id = "%s:part/%s/%s" % (config["namespace"], socket["type"].replace(".", "_"), name)
        part = {
            "id": part_id,
            "plan": PLAN_ID,
            "kind": "accessory",
            "fits": [place["id"]],
            "rigid": True,
            "meshes": meshes,
            "materialSlots": [material_slot(name, tints, material_template(brief))],
            "tags": brief.get("tags", []),
        }
        fx = part_fx(brief, place["id"], mirrored)
        if fx:
            part["fx"] = fx
        hides = dict(rule.get("hides", {}), **brief.get("hides", {}))
        if hides.get("sockets"):
            part["hidesSockets"] = hides["sockets"]
        ids.append(part_id)
        parts.append((name, part))
    for name, part in parts:
        if len(ids) > 1:
            part["pair"] = next(other for other in ids if other != part["id"])
        # A placement lined up by hand in the character editor outlives a refit
        placement = saved_placement(content / "part" / ("%s.json" % name), part["meshes"])
        if placement:
            part["placement"] = placement
        write_definition(content, name, part, *made_from(batch, brief, brief["mesh"]["image"]))
    return ids


def armor_part_path(layer_id):
    """The folder name a layer's armor parts' IDs go under: part paths are lowercase."""
    return layer_id.split(".")[0].lower()


def armor_forms(config, batch, brief):
    """Give an armor brief's fitted pieces their clothing form targets again, in place, as fit_armor
    does after fitting them (see add_form_targets), for when what makes them has changed. Stops
    at the first piece that fails. Gives whether every piece worked."""
    folder = batch.brief_folder(brief["id"])
    part, rule = armor_of(brief)
    out = folder / "fit"
    content = pathlib.Path(config["content"])
    layer_id = part["layer"]["id"]
    one_sided = layer_id.endswith(BODY_SIDE) and not rule.get("bothSides")
    sides = [layer_id] + ([other_side(layer_id)] if one_sided else [])
    for layer in sides:
        name = brief["id"] if len(sides) == 1 else "%s_%s" % (brief["id"], layer[-1].lower())
        side_brief = dict(brief, layer=layer)
        side_brief.pop("layers", None)
        for variant in (GUIDE_VARIANT, "female"):
            suffix = "" if variant == GUIDE_VARIANT else "_" + variant
            target = content / ("%s/%s%s.glb" % (ARMOR_FOLDER, name, suffix))
            if not target.exists():
                continue
            renders = out / (name + suffix)
            renders.mkdir(parents=True, exist_ok=True)
            if not add_form_targets(config, folder, side_brief, renders, rule, variant, target,
                                    log_name="form_" + name):
                return False
    return True


def fit_armor(config, batch, brief):
    """Fit a brief's armor and write its parts (see armor.json). Each body variant gets its own fit
    on its own mannequin, as accessories do: a limb piece is lined up on the variant's slots by
    blender/fit_body.py (--armor: no sliding to the seams, nothing cut off), then, like a piece on a
    socket's surface or round the head, cleaned, placed, pushed out of the skin, reduced, baked,
    tinted and weighted by blender/fit_accessory.py, and given the layer's form targets. A piece
    for both sides comes out as one mesh with its mirror; one for a layer on one side gets a part
    per side, the right mirrored, paired. Gives the part IDs, the left's first, or None if a step
    failed."""
    folder = batch.brief_folder(brief["id"])
    part, rule = armor_of(brief)
    out = folder / "fit"
    out.mkdir(exist_ok=True)
    content = pathlib.Path(config["content"])
    mannequins = pathlib.Path(config["mannequin"]).parent
    plan = load_json_with_comments(PLAN)
    layer_id = part["layer"]["id"]
    image = folder / "images" / ("%d.png" % brief["mesh"]["image"])
    one_sided = layer_id.endswith(BODY_SIDE) and not rule.get("bothSides")
    sides = [(layer_id, False)] + ([(other_side(layer_id), True)] if one_sided else [])
    ids, parts = [], []
    for layer, mirrored in sides:
        name = brief["id"] if len(sides) == 1 else "%s_%s" % (brief["id"], layer[-1].lower())
        slots = [other_side(s) if mirrored else s for s in part["covers"]]
        side_brief = dict(brief, layer=layer)
        side_brief.pop("layers", None)
        meshes = {}
        for variant in (GUIDE_VARIANT, "female"):
            suffix = "" if variant == GUIDE_VARIANT else "_" + variant
            relative = "%s/%s%s.glb" % (ARMOR_FOLDER, name, suffix)
            target = content / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            renders = out / (name + suffix)
            renders.mkdir(exist_ok=True)
            mesh = folder / brief["mesh"]["file"]
            if rule["fit"] == "limb" and not mirrored:
                # Lined up on this body's slots, as an isolated body part is
                lined = out / ("limb" + suffix)
                log = folder / ("fit_body%s.log" % suffix)
                if not run_blender(config, "fit_body.py", log, "--mesh", mesh,
                                   "--body", mannequins / ("%s.blend" % variant),
                                   "--out", lined, "--slots", ",".join(part["covers"]),
                                   "--guide", guides(config, part) / "guide.json",
                                   "--image", image, "--isolated", "--armor",
                                   "--open-end", rule.get("openEnd", "toward"),
                                   *(["--anchor", rule["anchor"]] if "anchor" in rule else []),
                                   # The picture was painted over the guide body; the others
                                   # take its fit, carried onto their slots
                                   *([] if variant == GUIDE_VARIANT else
                                     ["--like", out / "limb" / "fit.json"])):
                    print("Lining up %s on the %s body failed; see %s"
                          % (brief["id"], variant, log))
                    return None
                mesh = lined / "part.glb"
            elif rule["fit"] == "limb":
                # The other side's: the first side's line-up, which fit_accessory.py mirrors
                mesh = out / ("limb" + suffix) / "part.glb"
            bone = rule.get("bone", "")
            if rule["fit"] == "surface" and mirrored:
                bone = next(s["bone"] for s in plan["sockets"]
                            if s["id"] == other_side(rule["socket"]))
            log = folder / ("fit_%s%s.log" % (name, suffix))
            if not run_blender(config, "fit_accessory.py", log, "--mesh", mesh,
                               "--mannequin", mannequins / ("%s.glb" % variant),
                               "--bone", bone, "--rule", json.dumps(rule), "--name", name,
                               "--out", target, "--preview", renders,
                               "--tints", out / ("tints_%s%s.json" % (name, suffix)),
                               *([] if variant == GUIDE_VARIANT
                                 else ["--match-tints", out / ("tints_%s.json" % name)]),
                               "--image", image, "--slots", ",".join(slots),
                               *simplifier_args(config),
                               *(["--mirror"] if mirrored else []),
                               *(["--both-sides"] if rule.get("bothSides") else [])):
                print("Fitting %s on the %s body failed; see %s" % (name, variant, log))
                return None
            if not add_form_targets(config, folder, side_brief, renders, rule, variant, target,
                                    log_name="form_" + name):
                return None
            meshes["*" if variant == GUIDE_VARIANT else variant] = "%s#%s" % (relative, name)
        layers = [layer]
        slot = material_slot(name, out / ("tints_%s.json" % name), material_template(brief))
        if slot.get("channels"):
            # The biggest color group takes the rule's palette channel, the rest the accent
            masks = sorted(slot["channels"])
            slot["channels"] = {mask: rule.get("palette", "primary") if i == 0
                                else LAYER_EXTRA_CHANNEL for i, mask in enumerate(masks)}
        part_id = "%s:part/%s/%s" % (config["namespace"], armor_part_path(layer), name)
        definition = {
            "id": part_id,
            "plan": PLAN_ID,
            "kind": "layer",
            "fills": layers,
            "meshes": meshes,
            "materialSlots": [slot],
            "tags": brief.get("tags", []),
        }
        if brief.get("fitsOver"):
            # The thickest body part it goes over in the editor
            definition["fitsOver"] = brief["fitsOver"]
        body = part.get("body")
        if body:
            # It replaces the body part in the slots it fills, and is clothing over those it
            # covers, stacking at its order; its seams there are open, hidden under it
            side = layer[-len(BODY_SIDE):]
            definition["kind"] = "body"
            definition["fills"] = [side_of(s, side) for s in body["fills"]]
            if body["covers"]:
                definition["covers"] = [side_of(s, side) for s in body["covers"]]
                definition["order"] = part["layer"]["order"]
            if body["open"]:
                definition["seams"] = {side_of(s, side): "open" for s in body["open"]}
            if not body["covers"]:
                # Filling its slots only, nothing goes under it to fit over
                definition.pop("fitsOver", None)
        # What it hides, and for one taking a body part's place, what it locks and replaces
        definition.update(part_rules(brief, rule, folded_shapes(part, rule) if body else ()))
        report = form_report(renders.with_name(name))
        if report:
            if not body and set(report.get("covers", [])) != set(layer_limits(side_brief)[0]):
                definition["covers"] = report.get("covers", [])
            if report.get("standoff"):
                definition["standoff"] = report["standoff"]
        ids.append(part_id)
        parts.append((name, definition))
    for name, definition in parts:
        if len(ids) > 1:
            definition["pair"] = next(other for other in ids if other != definition["id"])
        write_definition(content, name, definition,
                         *made_from(batch, brief, brief["mesh"]["image"]))
    return ids
