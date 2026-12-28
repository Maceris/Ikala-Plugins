"""Meshes through TRELLIS.2 from the picked pictures."""
import json
import pathlib
import subprocess

from partgen_lib.rules import TOOLS, extension_of, is_armor, isolated, templated
from partgen_lib.batch import ENV, environment, ready, run_blender


# The TRELLIS.2 pipeline a brief's mesh is made with when neither --type nor its earlier mesh
# says (see command_meshes)
DEFAULT_MESH_TYPE = "1024"
# How often a TRELLIS.2 run is looked at for meshes it has finished, in seconds
RECORD_SECONDS = 2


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
    """Make meshes of one TRELLIS.2 type for some briefs from their picks, and record each as soon
    as it is made, so a run stopped halfway keeps those; one that fails is reported and left as it
    was. Their preview renders come after the run, which needs the GPU to itself. A brief remade
    from the same picture starts at the seed after the last one tried before, so it comes out
    different."""
    env = environment(config, "meshes")
    waiting, made = [], []
    pairs, figures, starts = [], [], []
    for brief in briefs:
        folder = batch.brief_folder(brief["id"])
        pick = brief["review"]["pick"]
        glb = folder / ("mesh_%d_%s.glb" % (pick, kind))
        # A report left from before would pass for this run's
        pathlib.Path(str(glb) + ".json").unlink(missing_ok=True)
        image = str(folder / "images" / ("%d.png" % pick))
        pairs += [image, str(glb)]
        waiting.append((brief, glb))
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

    def record_made():
        # A mesh's report is put in place whole once its glb is written (see trellis_run.py)
        for brief, glb in list(waiting):
            report = pathlib.Path(str(glb) + ".json")
            if report.exists():
                record_mesh(batch, brief, glb, json.loads(report.read_text(encoding="utf8")), env)
                waiting.remove((brief, glb))
                made.append((brief, glb))

    trellis = pathlib.Path(config["trellis"])
    # It goes on past a mesh that fails, and says so
    process = subprocess.Popen(
        [str(trellis / ".venv/Scripts/python.exe"), str(TOOLS / "trellis_run.py"),
         "--trellis", str(trellis), "--type", kind] + figures + starts + pairs)
    try:
        while process.poll() is None:
            try:
                process.wait(RECORD_SECONDS)
            except subprocess.TimeoutExpired:
                try:
                    record_made()
                except SystemExit as error:
                    # The manifest is locked: no reason to stop the run, as it is tried again
                    print(error, flush=True)
    finally:
        if process.poll() is None:
            process.kill()
            process.wait()
        record_made()
    for brief, _ in waiting:
        print("No mesh was made for %s; see the TRELLIS output above" % brief["id"])
    for brief, glb in made:
        render_views(config, batch, brief, glb)


def views_name(glb):
    """The folder in its brief's that a mesh's preview renders go in."""
    return glb.stem.replace("mesh_", "views_", 1)


def record_mesh(batch, brief, glb, report, env):
    """Record a mesh made from a brief's pick, and what it was made with, in its manifest entry,
    clearing what was made from its last one."""
    def record(entry):
        entry["mesh"] = {"image": brief["review"]["pick"], "type": report["type"],
                         "seed": report["seed"],
                         "lastSeed": report.get("lastSeed", report["seed"]),
                         "file": glb.name,
                         # How whole it is (see trellis_run.mesh_checks)
                         "checks": report.get("checks"),
                         ENV: env,
                         "views": views_name(glb)}
        entry["review"]["mesh"] = None
        entry["review"]["part"] = None
        entry["part"] = None
        entry["captures"] = None

    batch.update(brief["id"], record)
    print("mesh", brief["id"], flush=True)


def render_views(config, batch, brief, glb):
    """Render a mesh for the review page, in a Blender run of its own, so one mesh Blender can't
    render doesn't stop the others'. The last mesh's renders are deleted first: they would pass
    for this one's."""
    folder = batch.brief_folder(brief["id"])
    views = folder / views_name(glb)
    for old in views.glob("view_*.png"):
        old.unlink()
    log = folder / "views.log"
    if not run_blender(config, "render_meshes.py", log, glb, views):
        print("Rendering %s's mesh failed, so the review page has no pictures of it; see %s"
              % (brief["id"], log))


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
