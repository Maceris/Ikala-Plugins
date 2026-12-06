"""The multi-view trial: fitted parts of the pictures_trial batch (see edit_trial.py) given a base
color painted by MV-Adapter from six views, in place of the one TRELLIS.2 baked, to compare.

For each brief, Blender renders the fitted part's position and normal maps from MV-Adapter's
cameras (mv_blender.py views), MV-Adapter paints the six views from them and the picked picture
(mv_paint.py), and Blender takes the views back onto the part's UVs and renders it both ways
(mv_blender.py project), the baked base color tinted as the part shows by default. Everything
goes in <brief>/mv/ in the batch; the content is not changed.

    python trials/mv_trial.py [--only id,...] [--steps 50] [--cfg 3] [--seed 0] [--project]

Run from tools/partgen with the TRELLIS.2 venv's Python, like partgen.py's fit. config.json also
needs "mvAdapter", the MV-Adapter clone with its own .venv, and "mvWeights", the folder holding
mvadapter_ig2mv_sdxl.safetensors and sdxl_vae.safetensors (madebyollin/sdxl-vae-fp16-fix).
--project only takes views painted before back onto the parts.
"""
import argparse
import json
import pathlib
import subprocess
import sys
import time

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent.parent))
from partgen_lib.batch import BLENDER_FLAGS, Batch, load_config  # noqa: E402

TRIAL = "pictures_trial"
HERE = pathlib.Path(__file__).resolve().parent
ADAPTER = "mvadapter_ig2mv_sdxl.safetensors"
VAE = "sdxl_vae.safetensors"
FOLDER = "mv"
# Where a part glb's tint mask is, beside it (see fit_accessory.MASK_FOLDER_SUFFIX)
MASK_SUFFIX = "_masks"


def part_glb(config, brief_id):
    """The fitted part's main mesh in the content folder, from its part definition, and its
    first material slot's default tints."""
    name = brief_id.rsplit("/", 1)[-1]
    path = pathlib.Path(config["content"]) / "part" / (name + ".json")
    text = "\n".join(line for line in path.read_text(encoding="utf8").splitlines()
                     if not line.lstrip().startswith("//"))
    part = json.loads(text)[0]
    slots = part.get("materialSlots") or [{}]
    return (pathlib.Path(config["content"]) / part["meshes"]["*"].split("#")[0],
            slots[0].get("defaults", {}))


def blender(config, log, *args):
    with open(log, "w") as stream:
        subprocess.run([config["blender"], *BLENDER_FLAGS, "--python",
                        str(HERE / "mv_blender.py"), "--", *map(str, args)], check=True,
                       stdout=stream, stderr=subprocess.STDOUT)


def paint_views(config, brief, folder, glb, out, args):
    """The part's condition maps rendered, then painted from them by MV-Adapter."""
    blender(config, out / "views.log", "views", "--part", glb, "--out", out)
    mv = pathlib.Path(config["mvAdapter"])
    weights = pathlib.Path(config["mvWeights"])
    sdxl = pathlib.Path(config["comfy"]) / "models/checkpoints" / config["checkpoint"]
    pick = brief["review"]["pick"]
    images = folder / "images"
    settings = json.loads((images / "settings.json").read_text(encoding="utf8"))
    made = settings.get(str(pick), {})
    paint = [str(mv / ".venv/Scripts/python.exe"), str(HERE / "mv_paint.py"),
             "--mv", str(mv), "--sdxl", str(sdxl), "--vae", str(weights / VAE),
             "--adapter", str(weights / ADAPTER), "--picture", str(images / ("%d.png" % pick)),
             "--out", str(out), "--steps", str(args.steps), "--cfg", str(args.cfg),
             "--seed", str(args.seed), "--fp8"]
    # A garment was painted onto a guide render, which tells it from the mannequin; a part
    # alone was left on white
    if brief["kind"] == "layer" and made.get("source"):
        paint += ["--guide", str(pathlib.Path(config["comfy"]) / "input" / made["source"])]
    with open(out / "paint.log", "w") as log:
        subprocess.run(paint, check=True, stdout=log, stderr=subprocess.STDOUT)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--only", help="Brief ids or names, comma separated.")
    parser.add_argument("--steps", type=int, default=50)
    parser.add_argument("--cfg", type=float, default=3.0)
    parser.add_argument("--seed", type=int, default=0)
    parser.add_argument("--project", action="store_true",
                        help="Only take the views painted before back onto the parts.")
    args = parser.parse_args()
    config = load_config()
    for key in ("mvAdapter", "mvWeights"):
        if key not in config:
            raise SystemExit("config.json has no \"%s\" (see this script's notes)" % key)
    only = set(args.only.split(",")) if args.only else None
    batch = Batch(config, TRIAL)
    for brief in batch.load()["briefs"]:
        name = brief["id"].rsplit("/", 1)[-1]
        if only and name not in only and brief["id"] not in only:
            continue
        folder = batch.brief_folder(brief["id"])
        try:
            glb, tints = part_glb(config, brief["id"])
        except (OSError, KeyError, ValueError):
            print("%s has no fitted part, skipped" % name)
            continue
        if brief["review"].get("pick") is None or not glb.exists():
            print("%s has no pick or no fitted part, skipped" % name)
            continue
        out = folder / FOLDER
        out.mkdir(exist_ok=True)
        start = time.time()
        if not args.project:
            paint_views(config, brief, folder, glb, out, args)
        masks = sorted((glb.parent / (glb.stem + MASK_SUFFIX)).glob("*.png"))
        extra = ["--masks", masks[0], "--tints", json.dumps(tints)] if masks else []
        blender(config, out / "project.log", "project", "--part", glb, "--out", out, *extra)
        print("mv %s %d s" % (name, time.time() - start))


if __name__ == "__main__":
    main()
