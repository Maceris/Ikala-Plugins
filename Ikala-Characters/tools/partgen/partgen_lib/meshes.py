"""Meshes through TRELLIS.2 from the picked pictures."""
import json
import pathlib
import subprocess

from partgen_lib.rules import TOOLS, extension_of, is_armor, isolated, templated
from partgen_lib.batch import BLENDER_FLAGS, ENV, environment, ready


# The TRELLIS.2 pipeline a brief's mesh is made with when neither --type nor its earlier mesh
# says (see command_meshes)
DEFAULT_MESH_TYPE = "1024"


def command_meshes(config, batch, args):
    def mesh_type(b):
        # Only a --type given changes a brief's type: one made at 1024 stays 1024
        return args.type or (b["mesh"] or {}).get("type") or DEFAULT_MESH_TYPE

    def wanted(b):
        return b["review"]["pick"] is not None and not templated(b) and (
            args.redo or b["mesh"] is None or b["mesh"]["image"] != b["review"]["pick"]
            or (args.type is not None and b["mesh"]["type"] != args.type))

    briefs = ready(batch.load(), args, wanted)
    if not briefs:
        return
    for kind in sorted({mesh_type(b) for b in briefs}):
        make_meshes(config, batch, [b for b in briefs if mesh_type(b) == kind], kind)


def make_meshes(config, batch, briefs, kind):
    """Make meshes of one TRELLIS.2 type for some briefs from their picks, and record each
    one made; one that fails is reported and left as it was. A brief remade from the same
    picture starts at the seed after the last one tried before, so it comes out different."""
    pairs, renders, figures, starts = [], [], [], []
    for brief in briefs:
        folder = batch.brief_folder(brief["id"])
        pick = brief["review"]["pick"]
        glb = folder / ("mesh_%d_%s.glb" % (pick, kind))
        # A report left from before would pass for this run's
        pathlib.Path(str(glb) + ".json").unlink(missing_ok=True)
        image = str(folder / "images" / ("%d.png" % pick))
        pairs += [image, str(glb)]
        renders += [str(glb), str(folder / ("views_%d_%s" % (pick, kind)))]
        old = brief["mesh"]
        if old and old["image"] == pick and old["type"] == kind:
            starts += ["--start", image, str(old.get("lastSeed", old["seed"]) + 1)]
        # Clothing and body parts are painted on the mannequin, so TRELLIS makes the figure,
        # which it checks for curtains of streaks; an isolated part is an object on its own
        if brief["kind"] in ("layer", "body") and not isolated(brief) and not is_armor(brief):
            figures += ["--figure", image]
        # A tail or wing is checked for the curtains themselves; a cape's long folds would look
        # like them
        elif brief["kind"] == "extension" and extension_of(brief)[1].get("checkStreaks", True):
            figures += ["--object", image]
        # Hats, helmets and armor too, with room for their own thin parts
        elif brief["kind"] == "accessory" or is_armor(brief):
            figures += ["--gear", image]
    trellis = pathlib.Path(config["trellis"])
    # It goes on past a mesh that fails, and says so; each made is recorded below
    subprocess.run([str(trellis / ".venv/Scripts/python.exe"), str(TOOLS / "trellis_run.py"),
                    "--trellis", str(trellis), "--type", kind] + figures + starts + pairs)
    made = []
    for brief, glb in zip(briefs, pairs[1::2]):
        report = pathlib.Path(glb + ".json")
        if report.exists():
            made.append((brief, json.loads(report.read_text(encoding="utf8"))))
        else:
            print("No mesh was made for %s; see the TRELLIS output above" % brief["id"])
    if not made:
        return
    made_ids = {brief["id"] for brief, _ in made}
    shown = [path for brief, glb, views in zip(briefs, renders[0::2], renders[1::2])
             if brief["id"] in made_ids for path in (glb, views)]
    subprocess.run([config["blender"], *BLENDER_FLAGS, "--python",
                    str(TOOLS / "blender/render_meshes.py"), "--"] + shown, check=True,
                   stdout=subprocess.DEVNULL)
    env = environment(config, "meshes")
    for brief, report in made:
        pick = brief["review"]["pick"]

        def record(entry, pick=pick, report=report):
            entry["mesh"] = {"image": pick, "type": kind, "seed": report["seed"],
                             "lastSeed": report.get("lastSeed", report["seed"]),
                             "file": "mesh_%d_%s.glb" % (pick, kind),
                             # How whole it is (see trellis_run.mesh_checks)
                             "checks": report.get("checks"),
                             ENV: env,
                             "views": "views_%d_%s" % (pick, kind)}
            entry["review"]["mesh"] = None
            entry["review"]["part"] = None
            entry["part"] = None
            entry["captures"] = None

        batch.update(brief["id"], record)
        print("mesh", brief["id"])


def cut_out(config, folder, pick):
    """A mask of the picked picture's object, cut out by BiRefNet (see cut_out.py), made the
    first time. Gives its path."""
    return cut_picture(config, folder / "images" / ("%d.png" % pick),
                       folder / ("cut_%d.png" % pick))


def cut_picture(config, picture, mask):
    """A mask of a picture's object (see cut_out), made again when the picture is newer. Gives
    its path."""
    if not mask.exists() or mask.stat().st_mtime < picture.stat().st_mtime:
        trellis = pathlib.Path(config["trellis"])
        subprocess.run([str(trellis / ".venv/Scripts/python.exe"), str(TOOLS / "cut_out.py"),
                        "--trellis", str(trellis), str(picture), str(mask)], check=True)
    return mask
