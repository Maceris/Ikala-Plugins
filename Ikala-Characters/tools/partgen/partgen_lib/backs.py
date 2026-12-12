"""Back pictures of clothing: the mannequin's back render dressed by Qwen-Image-Edit 2511 in the
garment its fitted picture shows from the front. The back render is the picture edited, so the
back lines up with the back guide's camera as the front picture lines up with the front one, and
the bake takes both straight onto the part (see masks.back_area and blender/bake_layer.py); the
front picture is the second reference, which says what to paint.

A hand or foot body part, pictured on its own from its palm or sole (see bodyparts.json's
"show"), gets a back picture too: the front picture turned left to right, which is the part's
outline seen from the other side, edited into its back, the front picture again the reference.
Its back guide sees the slots turned the other way round (masks.guides), whose render is the
front guide's turned left to right too, so the edit lines up with it as the front does.

A brief's back pictures are kept in its manifest entry under BACKS, the newest seed by the number
of the front picture it was made from, and how each was made in images/BACK_RECORD.
"""
import json
import pathlib
import shutil
import time

from partgen_lib.rules import body_of, is_armor, layer_of
from partgen_lib.batch import (BACK_PICTURE, BACK_RECORD, BACKS, ENV, environment, file_hash,
    fit_number, kept, ready)
from partgen_lib.comfy import Comfy
from partgen_lib.masks import guide_key, guides, painted_on


# The edit model, as ComfyUI's Qwen-Image-Edit 2511 template loads it
UNET = "qwen_image_edit_2511_fp8mixed.safetensors"
CLIP = "qwen_2.5_vl_7b_fp8_scaled.safetensors"
VAE = "qwen_image_vae.safetensors"
LIGHTNING = "Qwen-Image-Edit-2511-Lightning-4steps-V1.0-bf16.safetensors"
# The template's settings: 40 steps at CFG 4, or 4 at CFG 1 with the Lightning LoRA, which made
# backs as good as 40 steps in a tenth of the time
STEPS, CFG = 40, 4.0
LIGHTNING_STEPS, LIGHTNING_CFG = 4, 1.0
SHIFT = 3.1
# How the input picture's latent joins the model's, as the template sets it
REFERENCE = "index_timestep_zero"
# Back pictures are numbered from here, after any front pictures
BACK_SEED = 6000
BACK_PROMPT = ("Picture 1 shows the gray mannequin from behind. Dress it in the same clothing the "
               "mannequin in picture 2 wears, {description}, now seen from the back: the same "
               "colors, materials and trim, with what such clothing has on its back. Keep the "
               "mannequin's body, pose, size and place in picture 1 exactly as they are, keep its "
               "head, hands and feet bare and gray, and keep the background as it is. Only add the "
               "clothing.")
# A body part's: picture 1 is its front picture turned left to right
BODY_BACK_PROMPT = ("Picture 2 shows {piece}, {description}, seen from the front. Picture 1 is "
                    "the same picture turned left to right. Repaint picture 1 as the back of the "
                    "same thing, seen from behind: the same colors, materials and fur, with what "
                    "its back has instead of what its front has. Keep its outline, size, pose and "
                    "place in picture 1 exactly as they are, and keep the white background.")


def edit_workflow(image, prompt, seed, steps, cfg, lightning, prefix="partgen/edit"):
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
               "inputs": {"images": ["14", 0], "filename_prefix": prefix}},
    }
    if lightning:
        workflow["16"] = {"class_type": "LoraLoaderModelOnly",
                          "inputs": {"model": ["7", 0], "lora_name": LIGHTNING,
                                     "strength_model": 1.0}}
        workflow["13"]["inputs"]["model"] = ["16", 0]
    return workflow


def back_workflow(back, front, prompt, seed):
    """The edit workflow with the front picture as a second reference: the back render is still
    the picture edited (its latent starts the sampling)."""
    workflow = edit_workflow(back, prompt, seed, LIGHTNING_STEPS, LIGHTNING_CFG, True,
                             "partgen/back")
    workflow["20"] = {"class_type": "LoadImage", "inputs": {"image": front}}
    workflow["21"] = {"class_type": "FluxKontextImageScale", "inputs": {"image": ["20", 0]}}
    for node in ("8", "9"):
        workflow[node]["inputs"]["image2"] = ["21", 0]
    return workflow


def wants_back(brief):
    """Whether a brief's part is colored from a back picture too: clothing painted over the
    mannequin from the front, and a body part pictured on its own from the side its rule shows,
    like a paw from its palm. Armor is pictured on its own, and capes from behind already."""
    if brief["kind"] == "body" and not is_armor(brief):
        return bool(body_of(brief)[0].get("show"))
    return (brief["kind"] == "layer" and not is_armor(brief)
            and layer_of(brief)[1].get("view", "front") == "front")


def has_back(brief):
    number = fit_number(brief)
    return number is not None and str(number) in brief.get(BACKS, {})


def edit_env(config):
    """environment()'s images entry, with the edit model's file."""
    env = environment(config, "images")
    path = pathlib.Path(config["comfy"]) / "models" / "diffusion_models" / UNET
    env["edit"] = {"name": UNET, "sha256": file_hash(config, path)}
    return env


def make_back(config, comfy, batch, brief, env):
    """Make one back picture for a brief from the picture its part is fitted with, over the back
    guides that picture was painted on, and record it. Gives its seed."""
    folder = batch.brief_folder(brief["id"]) / "images"
    number = fit_number(brief)
    inputs = pathlib.Path(config["comfy"]) / "input"
    record_file = folder / BACK_RECORD
    record = (json.loads(record_file.read_text(encoding="utf8"))
              if record_file.exists() else {})
    seed = max(map(int, record), default=BACK_SEED - 1) + 1
    started = time.monotonic()
    front = "partgen_front_%s_%s_%d.png" % (batch.name, brief["id"], number)
    shutil.copyfile(folder / ("%d.png" % number), inputs / front)
    with painted_on(batch, brief):
        key = guide_key(config)
    if brief["kind"] == "body":
        from PIL import Image
        back = "partgen_front_%s_%s_%d_turned.png" % (batch.name, brief["id"], number)
        Image.open(folder / ("%d.png" % number)).transpose(
            Image.Transpose.FLIP_LEFT_RIGHT).save(inputs / back)
        prompt = BODY_BACK_PROMPT.format(piece=body_of(brief)[1]["piece"],
                                         description=brief["description"])
    else:
        back = "partgen_back_%s.png" % key
        with painted_on(batch, brief):
            shutil.copyfile(guides(config, layer_of(brief)[0], "back") / "gray.png",
                            inputs / back)
        prompt = BACK_PROMPT.format(description=brief["description"])
    image = comfy.run(back_workflow(back, front, prompt, seed))[0]
    (folder / (BACK_PICTURE % seed)).write_bytes(image)
    record[str(seed)] = {"front": number, "model": UNET, "steps": LIGHTNING_STEPS,
                         "cfg": LIGHTNING_CFG, "lightning": True, "prompt": prompt,
                         "guides": key, "seconds": round(time.monotonic() - started)}
    record_file.write_text(json.dumps(record, indent=1), encoding="utf8")

    def note(entry):
        entry.setdefault(BACKS, {})[str(number)] = seed
        entry.setdefault(ENV, {})["backs"] = env

    batch.update(brief["id"], note)
    print("back", brief["id"], "from", number, seed, "%d s" % record[str(seed)]["seconds"],
          flush=True)
    return seed


def make_backs(config, batch, briefs, again=False):
    """Make a back picture for each brief that wants one (see wants_back) and has none from the
    picture its part is fitted with, or another for each with again. Gives whether any was made;
    the briefs given don't have them, so load the manifest again."""
    briefs = [b for b in briefs if wants_back(b) and fit_number(b) is not None
              and (again or not has_back(b))]
    if not briefs:
        return False
    env = edit_env(config)
    with Comfy(config) as comfy:
        for brief in briefs:
            make_back(config, comfy, batch, brief, env)
    return True


def command_backs(config, batch, args):
    briefs = ready(batch.load(), args, lambda b: kept(b, "brief", args) and wants_back(b)
                   and fit_number(b) is not None and (args.redo or not has_back(b)))
    make_backs(config, batch, briefs, again=args.redo)
