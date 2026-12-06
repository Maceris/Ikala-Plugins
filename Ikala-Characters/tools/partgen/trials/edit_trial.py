"""The edit stage trial: pictures made by Qwen-Image-Edit 2511 from renders of the mannequin, put
in the pictures_trial batch (see trial_batch.py) beside the pictures each brief has today.

Clothing is painted onto the mannequin's gray render in one edit, with nothing holding it inside a
mask, so loose garments can hang as they would. A tail or horns are added to the mannequin (from
the left for a tail, framed on the head for horns), then a second edit takes the mannequin away,
leaving the part alone at the size and place it had on the body.

    python trials/edit_trial.py [--only id,...] [--count 2] [--steps 40] [--lightning]

Run from tools/partgen with the ComfyUI venv's Python, like partgen.py. Pictures are numbered
from EDIT_SEED up, and images/settings.json records how each was made ("trial": "edit").
"""
import argparse
import json
import pathlib
import shutil
import sys
import time

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent.parent))
from partgen_lib.batch import Batch, environment, file_hash, load_config  # noqa: E402
from partgen_lib.comfy import IMAGE_SETTINGS, Comfy  # noqa: E402
from partgen_lib.masks import PAINTED_GUIDES, guide_inputs, guide_key, guides  # noqa: E402
from partgen_lib.rules import rule_of  # noqa: E402

TRIAL = "pictures_trial"
# Trial pictures are numbered from here, after any the briefs have today
EDIT_SEED = 5000
UNET = "qwen_image_edit_2511_fp8mixed.safetensors"
CLIP = "qwen_2.5_vl_7b_fp8_scaled.safetensors"
VAE = "qwen_image_vae.safetensors"
LIGHTNING = "Qwen-Image-Edit-2511-Lightning-4steps-V1.0-bf16.safetensors"
# The template's settings: 40 steps at CFG 4, or 4 at CFG 1 with the Lightning LoRA
STEPS, CFG = 40, 4.0
LIGHTNING_STEPS, LIGHTNING_CFG = 4, 1.0
SHIFT = 3.1
# How the input picture's latent joins the model's, as the template sets it
REFERENCE = "index_timestep_zero"

DRESS = ("Dress the gray mannequin in {description}. Keep the mannequin's body, pose, size and "
         "place in the picture exactly as they are, keep its head, hands and feet bare and gray, "
         "and keep the background as it is. Only add the clothing.")
REMOVE = ("Remove the gray mannequin completely, leaving only the {part} exactly as they are, in "
          "the same place and at the same size, on a plain white background.")
# Parts added to the mannequin, then left alone: the guide view, how to add it, what it is
PARTS = {
    "fox_tail": ("left", "Give the gray mannequin a bushy orange fox tail with a white tip, "
                 "growing from the base of its spine and hanging down behind it in a gentle "
                 "curve. Keep the mannequin, its pose and the background exactly as they are.",
                 "fox tail"),
    "ram_horns": ("head", "Give the gray mannequin a pair of thick curled ram horns of ridged "
                  "ivory growing from the top of its head, spiraling back and down beside its "
                  "ears. Keep the mannequin, its pose and the background exactly as they are.",
                  "ram horns"),
}


def edit_workflow(image, prompt, seed, steps, cfg, lightning):
    """Qwen-Image-Edit 2511 on one picture in ComfyUI's input folder, as the template does it."""
    workflow = {
        "1": {"class_type": "UNETLoader", "inputs": {"unet_name": UNET, "weight_dtype": "default"}},
        "2": {"class_type": "CLIPLoader",
              "inputs": {"clip_name": CLIP, "type": "qwen_image", "device": "default"}},
        "3": {"class_type": "VAELoader", "inputs": {"vae_name": VAE}},
        "4": {"class_type": "LoadImage", "inputs": {"image": image}},
        "5": {"class_type": "FluxKontextImageScale", "inputs": {"image": ["4", 0]}},
        "6": {"class_type": "ModelSamplingAuraFlow", "inputs": {"model": ["1", 0], "shift": SHIFT}},
        "7": {"class_type": "CFGNorm", "inputs": {"model": ["6", 0], "strength": 1.0}},
        "8": {"class_type": "TextEncodeQwenImageEditPlus",
              "inputs": {"clip": ["2", 0], "vae": ["3", 0], "image1": ["5", 0], "prompt": prompt}},
        "9": {"class_type": "TextEncodeQwenImageEditPlus",
              "inputs": {"clip": ["2", 0], "vae": ["3", 0], "image1": ["5", 0], "prompt": ""}},
        "10": {"class_type": "FluxKontextMultiReferenceLatentMethod",
               "inputs": {"conditioning": ["8", 0], "reference_latents_method": REFERENCE}},
        "11": {"class_type": "FluxKontextMultiReferenceLatentMethod",
               "inputs": {"conditioning": ["9", 0], "reference_latents_method": REFERENCE}},
        "12": {"class_type": "VAEEncode", "inputs": {"pixels": ["5", 0], "vae": ["3", 0]}},
        "13": {"class_type": "KSampler",
               "inputs": {"model": ["7", 0], "positive": ["10", 0], "negative": ["11", 0],
                          "latent_image": ["12", 0], "seed": seed, "steps": steps, "cfg": cfg,
                          "sampler_name": "euler", "scheduler": "simple", "denoise": 1.0}},
        "14": {"class_type": "VAEDecode", "inputs": {"samples": ["13", 0], "vae": ["3", 0]}},
        "15": {"class_type": "SaveImage",
               "inputs": {"images": ["14", 0], "filename_prefix": "partgen/edit_trial"}},
    }
    if lightning:
        workflow["16"] = {"class_type": "LoraLoaderModelOnly",
                          "inputs": {"model": ["7", 0], "lora_name": LIGHTNING,
                                     "strength_model": 1.0}}
        workflow["13"]["inputs"]["model"] = ["16", 0]
    return workflow


def to_input(config, source, name):
    """Copy a picture into ComfyUI's input folder; gives its name there."""
    shutil.copyfile(source, pathlib.Path(config["comfy"]) / "input" / name)
    return name


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--only", help="Brief ids, comma separated.")
    parser.add_argument("--count", type=int, default=2, help="Pictures for each brief.")
    parser.add_argument("--steps", type=int)
    parser.add_argument("--lightning", action="store_true", help="Use the 4-step LoRA.")
    args = parser.parse_args()
    config = load_config()
    batch = Batch(config, TRIAL)
    steps = args.steps or (LIGHTNING_STEPS if args.lightning else STEPS)
    cfg = LIGHTNING_CFG if args.lightning else CFG
    only = set(args.only.split(",")) if args.only else None
    models = pathlib.Path(config["comfy"]) / "models"
    env = environment(config, "images")
    env["edit"] = {"name": UNET, "sha256": file_hash(config, models / "diffusion_models" / UNET)}
    with Comfy(config) as comfy:
        for brief in batch.load()["briefs"]:
            if only and brief["id"] not in only:
                continue
            if brief["kind"] != "layer" and brief["id"] not in PARTS:
                continue
            folder = batch.brief_folder(brief["id"]) / "images"
            folder.mkdir(exist_ok=True)
            settings_file = folder / IMAGE_SETTINGS
            settings = (json.loads(settings_file.read_text(encoding="utf8"))
                        if settings_file.exists() else {})
            first = max([s for s in brief["images"] if s >= EDIT_SEED], default=EDIT_SEED - 1) + 1
            seeds = list(range(first, first + args.count))
            for seed in seeds:
                started = time.monotonic()
                record = {"trial": "edit", "model": UNET, "steps": steps, "cfg": cfg,
                          "lightning": args.lightning}
                if brief["kind"] == "layer":
                    layer, rule = rule_of(brief)
                    gray = guide_inputs(config, layer, rule)["gray"]
                    prompt = DRESS.format(description=brief["description"])
                    image = comfy.run(edit_workflow(gray, prompt, seed, steps, cfg,
                                                    args.lightning))[0]
                    record.update(prompt=prompt, source=gray, control=None,
                                  guides=guide_key(config))
                    # Painted over the front guide, as the fits expect of clothing
                    painted = folder / PAINTED_GUIDES
                    keys = (json.loads(painted.read_text(encoding="utf8"))
                            if painted.exists() else {})
                    keys[str(seed)] = guide_key(config)
                    painted.write_text(json.dumps(keys, indent=1), encoding="utf8")
                else:
                    view, add, part = PARTS[brief["id"]]
                    if view == "head":
                        guide = guides(config, {"group": True, "covers": ["head"]})
                    else:
                        guide = guides(config, view=view)
                    gray = to_input(config, guide / "gray.png",
                                    "partgen_edit_%s.png" % guide.name)
                    worn = comfy.run(edit_workflow(gray, add, seed, steps, cfg,
                                                   args.lightning))[0]
                    (folder / ("%d_worn.png" % seed)).write_bytes(worn)
                    worn_name = "partgen_edit_%s_%d_worn.png" % (brief["id"], seed)
                    (pathlib.Path(config["comfy"]) / "input" / worn_name).write_bytes(worn)
                    prompt = REMOVE.format(part=part)
                    image = comfy.run(edit_workflow(worn_name, prompt, seed, steps, cfg,
                                                    args.lightning))[0]
                    record.update(prompt=add, then=prompt, source=gray,
                                  worn="%d_worn.png" % seed)
                (folder / ("%d.png" % seed)).write_bytes(image)
                record["seconds"] = round(time.monotonic() - started)
                settings[str(seed)] = record
                settings_file.write_text(json.dumps(settings, indent=1), encoding="utf8")

                def add_seed(entry, seed=seed):
                    entry["images"].append(seed)
                    entry.setdefault("env", {})["editTrial"] = env

                batch.update(brief["id"], add_seed)
                print("edit", brief["id"], seed, "%d s" % record["seconds"], flush=True)


if __name__ == "__main__":
    main()
