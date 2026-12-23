"""Make character parts in reviewed batches: written briefs, concept images, generated meshes,
and parts fitted to the biped that the character editor loads.

A batch is a folder with a manifest of briefs and what has been made and chosen for each. Each
command does one stage for every brief ready for it, and the review page records the choices
between stages, so expensive steps only run on what was kept:

    python partgen.py new <batch> <briefs.json> [--keep]
        Start a batch, or add briefs to one, from a JSON list of briefs.
    python partgen.py review <batch> [--port 8765]
        A page for keeping briefs, picking images, and keeping meshes and parts.
    python partgen.py images <batch> [--count 4] [--more]
        Concept images from SDXL through ComfyUI, for kept briefs that have none (or more).
    python partgen.py backs <batch> [--redo]
        Back pictures for picked clothing: the mannequin's back render dressed by
        Qwen-Image-Edit 2511 like the picked picture, which colors the garment's back when it is
        baked. fit makes any a garment lacks; --redo makes another for each.
    python partgen.py meshes <batch> [--type 512]
        Meshes through TRELLIS.2 from picked images, and renders of them for review.
    python partgen.py fit <batch> [--forms] [--standoff]
        Kept meshes fitted onto the mannequin: glbs and part definitions in the content folder.
        A body part is held to the body plan's extents (legs meet the floor, hands are hand
        sized, nothing stands out past the bulkiest clothing form) and given the clothing form
        it fits in, and how far it stands out over each slot it fills; a layer gets form targets,
        pushing it out over each body slot as far as the body part worn there stands out.
        --forms only gives layers already fitted their targets again, and --standoff only
        measures body parts already fitted again.
    python partgen.py capture <batch> [--redo]
        Fitted parts in the character editor, on each bare mannequin: front, side, back and a
        close-up, and dressed in a layer over them, rendered headless (no window) into
        <batch>/<id>/editor/ and shown on the review page under Parts. Needs the "editor"
        folder in config.json.
    python partgen.py status <batch>
    python partgen.py mannequin <slots> [--out reference.glb] [--forms bulky]
        The mannequin's slots, their seam rings and their clothing forms in one file, to make
        a body part by hand against.
    python partgen.py graph <graph.modelgraph.yml> [--batch graphs]
        Fit a body part made in a geometry graph at once, as the asset editor's Send to partgen
        does: its brief comes from the graph's part output (slots it covers, unclothed slots,
        its materials' channels, what it hides, locks and replaces, material, description and
        tags), replaces any brief of its name in the batch, and is kept and fitted without
        waiting for a review.

Every stage takes --only <id,...> to limit it, and --all to skip waiting for reviews. Paths come
from config.json beside this file, which isn't committed: copy config.example.json to it and fill
in this computer's folders. Batches live in <work>/<batch>/. A brief is:

    {"id": "adventurer_hat", "kind": "accessory", "socket": "head_top",
     "description": "wide-brimmed weathered brown leather adventurer hat with a dark band",
     "tags": ["hat"], "fit": {"maxWidth": 2.6}}

Clothing names the body plan layer it goes in instead of a socket:

    {"id": "linen_shirt", "kind": "layer", "layer": "shirt",
     "description": "loose cream linen shirt with long sleeves and a wooden button placket"}

An outfit that fills several layers at once, like a bodysuit, lists them as "layers" instead,
such as ["shirt", "pants", "gloves"]; the character editor takes off whatever it overlaps.

Its images are painted over a render of the male mannequin, only where the layer covers the
body (grown a little for looser clothing), steered by the render's depth, so the mannequin's skin and
the pose stay as they are; see blender/render_guides.py and the layer's rule in layers.json.

"fit" is optional: values that replace the socket type's rule from sockets.json for this brief,
like a wider brim limit for a sun hat or a scale nudge after review. "sketch" is an optional
drawing, relative to the briefs file, that steers the shape where words don't: lines on a plain
background, any color; "sketchStrength" (default 0.7) is how hard, and "sketchEnd" (default 0.7)
the share of the steps it steers. Too strong and the image traces the drawing's lines instead of
making a real object of them.

A body part, like an alternative limb, names the body plan slots it fills instead, neighbors on
the left side (the right side is the left's mirror, by the slots' "mirrorOf"):

    {"id": "skeleton_arm", "kind": "body", "slots": ["upperArm.L", "lowerArm.L", "hand.L"],
     "seams": {"shoulder.L": "open"},
     "description": "a bare skeleton arm of old yellowed bone"}

"seams" says, for each of its outer seams (those of its slots that no other of its slots shares),
whether it welds to the mannequin's ring there ("weld", the default) or ends in its own closed
shape ("open", for skeletal or mechanical ends), where the welded neighbor shows a cap. Its images
are painted only over its slots, grown by the rule in bodyparts.json for its group of slots but
never past an outer seam's line, so the neighboring body stays the mannequin's.

A body part on the middle line, like a head, names its slot as it is and is one part, with no
mirror:

    {"id": "wolf_head", "kind": "body", "slots": ["head"],
     "description": "a gray wolf's head with a long snout and pointed ears"}

A body part may say what it hides, as a helmet does ({"hides": {"layers": [...], "sockets":
[...]}}, each key replacing its rule's; a head hides hair and beards unless its brief sets
"layers" to []), further sliders or slider groups the editor locks while it is worn ("locks"),
and the tags of the body parts it may take the place of when worn as an item ("replaces", like
["human"] for a closed helmet). A head keeps only the cranium's shape weights, so the face
sliders but head size leave it alone and are locked on it; its "fit" may keep more with
"keepShapes", for a near-human face.

Over the body plan's clothed slots (torso, pelvis, arms and legs, not hands, feet or the head), a
body part must fit under clothing: within its size, one of the plan's clothing forms, a share of
each slot's radius out. A brief's "size" sets it, like "padded" for a lean robot arm; left out,
it is the bulkiest form, and the part's size is the thinnest form it turns out to fit in. One
standing out further is reined in toward the body, and rejected if that would take too much. In
the character editor a part's size locks out clothing that only fits over thinner forms; a
clothing brief says how thick a body it fits over with "fitsOver", like "tight" for tights, and
fits over any size if it leaves that out. Games wear clothing over any size anyway.

A part on one of the body plan's extension chains, like a tail or a wing, names its chain (the
left one for wings; the right is mirrored from it) and how long it is, in meters along its chain,
since an object pictured on its own has no size of its own:

    {"id": "fox_tail", "kind": "extension", "chain": "tail", "length": 0.9,
     "description": "a bushy orange fox tail with a white tip"}

Its images picture it on its own, steered by the depth of a plain stand-in along the chain at
rest (a tapered tube for a tail, a flat membrane for a wing), seen as extensions.json's rule for
the chain says, so it comes out in the chain's pose; "length" (the rule's by default) sets the
stand-in's length. Fitting lines its mesh up along the chain (see blender/fit_extension.py),
scaled to its length, which sets the part's chainLength, and writes a wing's right side as the
left's mirror. Where the picture put the root end the other way round, a brief's "fit" can
point "root" at it (in TRELLIS.2's space: +X right, +Y up, +Z toward the viewer). A cape is a
part on the "cape" chain too, pictured on its own from behind; TRELLIS.2 makes capes round a body
it imagines, so instead of a mesh a cape takes its rule's "template": a sheet hung from the
mannequin's shoulders down its back, its picture projected on and cut to the picture's outline
(blender/fit_cape.py, with the cape cut out of the picture by cut_out.py). Its part is clothing in
the plan's cape layer, which moves with the chain.

Armor worn as clothing, in the gloves, boots, shoulderPads and helmet layers, is pictured on its
own as an object rather than painted over the figure, and fitted by its rule in armor.json: over
a limb's slots like an isolated body part, on a socket's body surface, or round the head; then
pushed out of the skin, weighted, baked and given form targets (see fit_armor). A layer covering
both hands or feet gets one part of the piece and its mirror; one on one side, like
shoulderPads.L, is briefed on the left and gets a part per side, paired. A helmet brief may say
what it hides, as {"hides": {"layers": ["hair"], "sockets": ["horns"]}}, each key replacing
the rule's; an accessory brief may say which sockets it hides the same way, and headwear hides
the horns socket by default (sockets.json). A closed helmet takes the head's place instead,
briefed as a body part on armor.json's closedHelm rule:

    {"id": "great_helm", "kind": "body", "armor": "closedHelm",
     "description": "closed steel great helm with a flat top, eye slits and breathing holes"}

It is fitted round the head as a helmet is but must reach below the jaw, its inside is baked
dark for the visor to show, and it takes the place of human heads only. An accessory brief's
"fx" lists effects its part
carries, as the part format writes them ({"fx": "test:fx/motes", "offset": [...], "color":
"accent", ...}), placed at its socket unless one names a bone or socket;
the right side's copy of a sided accessory has them mirrored.

A body part brief may name a "source" mesh in place of pictures, a part made by hand where it
goes on the male mannequin, relative to the briefs file, such as "../hand/digitigrade_leg.glb":
it skips the images and meshes stages and is fitted from its mesh, keeping its own materials'
colors, one tint group per material (see briefs/hand_1.json and the mannequin command for a
reference to model against). Its "channels" may name the palette channel each of its materials
takes, in order, like ["primary", "eyes"] for a head whose eyes take the eye color; left out,
the skin-like one takes skin and the others the rule's palette and the accent. The source may be a geometry graph (*.modelgraph.yml) ending in a
part output instead, which is built into its glb, beside it, each time the part is fitted, with
the asset editor's build in config.json's "editorSource".

Accessories are fitted on the face, head_top, back, hip, shoulder and forearm sockets. Clothing
is lined up on the mannequin, cut
out of its figure, shaped over the body, weighted to the rig, baked, carried over to the female
body, and written as a layer part. Run it with any Python that has Pillow, such as TRELLIS.2's.
"""
import argparse
import datetime
import json
import pathlib
import re
import sys

from partgen_lib.rules import check_brief, check_rules, rule_of
from partgen_lib.batch import (BUILD_PARTS, GRAPH_SUFFIX, Batch, load_config, run_blender,
    run_converter)
from partgen_lib.masks import zoom_boxes
from partgen_lib.comfy import command_images
from partgen_lib.backs import command_backs
from partgen_lib.meshes import DEFAULT_MESH_TYPE, command_meshes
from partgen_lib.fit import command_fit
from partgen_lib.capture import command_capture


REVIEW_FIELDS = ("brief", "pick", "mesh", "part")


def command_graph(config, args):
    """Fit a geometry graph's part at once: its brief from the graph (the converter's BuildParts
    --brief) replaces any of its name in the batch, kept, and the part is fitted again."""
    graph = pathlib.Path(args.graph).resolve()
    if not graph.name.endswith(GRAPH_SUFFIX):
        raise SystemExit("%s isn't a geometry graph (%s)" % (graph, GRAPH_SUFFIX))
    batch = Batch(config, args.batch)
    batch.folder.mkdir(parents=True, exist_ok=True)
    brief_file = batch.folder / (graph.name[:-len(GRAPH_SUFFIX)] + ".brief.json")
    log = batch.folder / "build_brief.log"
    if not run_converter(config, BUILD_PARTS, log, "--brief", brief_file, graph):
        raise SystemExit("Building %s failed; see %s" % (graph.name, log))
    brief = json.loads(brief_file.read_text(encoding="utf8"))[0]
    if batch.path.exists():
        manifest = batch.load()
        manifest["briefs"] = [b for b in manifest["briefs"] if b["id"] != brief["id"]]
        batch.save(manifest)
    command_new(config, batch, argparse.Namespace(briefs=str(brief_file), keep=True))
    command_fit(config, batch, argparse.Namespace(only=brief["id"], all=True, redo=True,
                                                  forms=False, standoff=False))


def command_new(config, batch, args):
    briefs_file = pathlib.Path(args.briefs)
    briefs = json.loads(briefs_file.read_text(encoding="utf8"))
    if batch.path.exists():
        manifest = batch.load()
    else:
        batch.folder.mkdir(parents=True, exist_ok=True)
        manifest = {"batch": batch.name, "created": datetime.date.today().isoformat(),
                    "briefs": []}
    known = {b["id"] for b in manifest["briefs"]}
    check_rules()
    for brief in briefs:
        check_brief(brief)
    for brief in briefs:
        if not re.fullmatch(r"[a-z0-9_]+", brief["id"]):
            raise SystemExit("Brief ids are lowercase letters, digits and underscores: "
                             + brief["id"])
        if brief["id"] in known:
            print("already in the batch:", brief["id"])
            continue
        rule_of(brief)
        entry = dict(brief)
        if "sketch" in brief:
            entry["sketch"] = str((briefs_file.parent / brief["sketch"]).resolve())
        if "source" in brief:
            entry["source"] = str((briefs_file.parent / brief["source"]).resolve())
        entry["review"] = {field: None for field in REVIEW_FIELDS}
        if args.keep:
            entry["review"]["brief"] = "keep"
        entry.update({"notes": {}, "images": [], "mesh": None, "part": None})
        manifest["briefs"].append(entry)
        known.add(brief["id"])
    batch.save(manifest)
    print("batch %s: %d briefs" % (batch.folder, len(manifest["briefs"])))


def command_status(config, batch, args):
    manifest = batch.load()
    print("%-28s %-6s %-7s %-6s %-6s %-6s %-6s" % ("brief", "brief", "images", "pick", "mesh",
                                                   "part", "shots"))
    for b in manifest["briefs"]:
        review = b["review"]
        mesh = review["mesh"] or ("made" if b["mesh"] else "-")
        part = review["part"] or ("made" if b["part"] else "-")
        shots = sum(len(v) for v in (b.get("captures") or {}).values()) or "-"
        print("%-28s %-6s %-7d %-6s %-6s %-6s %-6s" % (b["id"], review["brief"] or "-",
                                                       len(b["images"]), review["pick"] or "-",
                                                       mesh, part, shots))


def command_mannequin(config, args):
    """Write the reference to make a hand-made part against (see blender/mannequin_reference.py)."""
    out = pathlib.Path(args.out or "%s.glb" % args.slots.replace(",", "_").replace(".", "_"))
    log = out.with_suffix(".log")
    out.parent.mkdir(parents=True, exist_ok=True)
    if not run_blender(config, "mannequin_reference.py", log,
                       "--body", pathlib.Path(config["mannequin"]).with_suffix(".blend"),
                       "--slots", args.slots, "--out", out.resolve(), "--forms", args.forms):
        raise SystemExit("Writing the reference failed; see %s" % log)
    print("reference", out)


def command_review(config, batch, args):
    import review
    review.serve(batch, args.port, zoom_boxes(config, batch))


def main():
    parser = argparse.ArgumentParser(description="Make character parts in reviewed batches.")
    commands = parser.add_subparsers(dest="command", required=True)

    def stage(name, help):
        command = commands.add_parser(name, help=help)
        command.add_argument("batch")
        command.add_argument("--only", help="Comma-separated brief ids.")
        command.add_argument("--all", action="store_true", help="Don't wait for reviews.")
        return command

    new = commands.add_parser("new", help="Start a batch or add briefs to it.")
    new.add_argument("batch")
    new.add_argument("briefs", help="A JSON list of briefs.")
    new.add_argument("--keep", action="store_true", help="Keep the briefs without reviewing.")
    review = commands.add_parser("review", help="The review page.")
    review.add_argument("batch")
    review.add_argument("--port", type=int, default=8765)
    images = stage("images", "Concept images for kept briefs.")
    images.add_argument("--count", type=int, default=4)
    images.add_argument("--more", action="store_true", help="Add images to briefs that have some.")
    backs = stage("backs", "Back pictures for picked clothing.")
    backs.add_argument("--redo", action="store_true",
                       help="Make another for briefs that have one from their pick.")
    meshes = stage("meshes", "Meshes from picked images.")
    meshes.add_argument("--type", choices=["512", "1024", "1024_cascade"],
                        help="The TRELLIS.2 pipeline; given, briefs made with another are made "
                             "again. Otherwise each keeps its own (%s for a first mesh)."
                             % DEFAULT_MESH_TYPE)
    meshes.add_argument("--redo", action="store_true",
                        help="Make meshes again for briefs that have one from their pick.")
    fit = stage("fit", "Fit kept meshes onto the biped.")
    fit.add_argument("--redo", action="store_true", help="Fit again briefs that have a part.")
    fit.add_argument("--forms", action="store_true",
                     help="Only give layers and armor that have a part their clothing form"
                          " targets again.")
    fit.add_argument("--standoff", action="store_true",
                     help="Only measure how far body parts that have a part stand out over each"
                          " slot.")
    capture = stage("capture", "Shots of fitted parts in the editor, on each mannequin.")
    capture.add_argument("--redo", action="store_true", help="Capture briefs that have shots again.")
    status = commands.add_parser("status", help="What each brief has.")
    status.add_argument("batch")
    mannequin = commands.add_parser("mannequin", help="A reference for making parts by hand.")
    mannequin.add_argument("slots", help="Comma-separated slots, like lowerLeg.L,foot.L.")
    mannequin.add_argument("--out", help="The file to write; by default named for the slots.")
    mannequin.add_argument("--forms", default="bulky",
                           help="Comma-separated clothing forms to include.")
    graph = commands.add_parser("graph", help="Fit a geometry graph's part at once.")
    graph.add_argument("graph", help="A model graph ending in a part output.")
    graph.add_argument("--batch", default="graphs", help="The batch it goes in.")
    args = parser.parse_args()

    config = load_config()
    if args.command == "mannequin":
        return command_mannequin(config, args)
    if args.command == "graph":
        return command_graph(config, args)
    batch = Batch(config, args.batch)
    {"new": command_new, "review": command_review, "images": command_images,
     "backs": command_backs, "meshes": command_meshes, "fit": command_fit,
     "capture": command_capture,
     "status": command_status}[args.command](
        config, batch, args)


if __name__ == "__main__":
    sys.exit(main())
