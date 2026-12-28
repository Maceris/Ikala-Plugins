"""Concept pictures through ComfyUI: its client, the SDXL workflows and the images stage."""
import json
import pathlib
import shutil
import subprocess
import time
import urllib.parse
import urllib.request

from partgen_lib.rules import extension_of, hand_made, is_armor, isolated, layer_of, rule_of
from partgen_lib.batch import (ENV, SDXL_CFG, SDXL_SAMPLER, SDXL_SCHEDULER, SDXL_SIZE, SDXL_STEPS,
    environment, file_hash, kept, ready)
from partgen_lib.masks import GUIDE_MAP, MASKS, PAINTED_GUIDES, chain_input, guide_inputs, guide_key


IMAGE_SETTINGS = "settings.json"
# How long one request to ComfyUI may take, and one picture, in seconds (see Comfy.run): a prompt
# ComfyUI dropped was waited on for ever
COMFY_REQUEST_TIMEOUT = 30
COMFY_PICTURE_DEADLINE = 900

# Every concept image starts with this, so they come out alike and easy to cut out. "Game asset"
# makes SDXL draw sheets of many objects, so this asks for one isolated product render instead.
STYLE = ("isolated 3D product render of {subject}, one object only, plain white background, "
         "soft even studio light, clean readable shapes, distinct flat material colors, PBR")
NEGATIVE = ("sprite sheet, collection, set, grid, multiple views, several objects, person, face, "
            "mannequin, hands, cropped, cut off, text, watermark, logo, frame, border, busy "
            "background, scenery, floor, shadow, blurry, lowres, deformed")

# Clothing is shown on the mannequin, so the garment can be cut out of the mesh by how far it
# sits outside the body. The bare parts stay smooth and gray, and the head featureless.
LAYER_STYLE = ("full body 3D render of a smooth featureless gray mannequin standing straight in "
               "an A pose, arms out and down, seen from the {view}, {subject}, plain white "
               "background, soft even studio light, clean readable shapes, distinct flat "
               "material colors, PBR")
LAYER_NEGATIVE = ("hair, face, eyes, skin texture, shoes, hat, accessories, extra clothing, "
                  "sprite sheet, multiple views, several people, cropped, cut off, text, "
                  "watermark, logo, frame, border, busy background, scenery, floor, shadow, "
                  "blurry, lowres, deformed")
GUIDE_MODE = "depth"
SKETCH_MODE = "hed/pidi/scribble/ted"
# Body parts fill a small share of the image, so the style doesn't call the figure a mannequin:
# asked for loudly, the gray body wins over the part, which comes out as plain gray limb
BODY_STYLE = ("full body 3D render of a figure standing straight in an A pose, arms out and "
              "down, seen from the front, {subject}, plain white background, soft even studio "
              "light, clean readable shapes, distinct flat material colors, PBR")
BODY_NEGATIVE = ("clothing, sleeve, glove, shoe, extra limbs, extra arms, extra fingers, "
                 + LAYER_NEGATIVE)
# An isolated body part (a rule's "isolated") is painted over a render of its slots alone, as an
# object on its own, which TRELLIS meshes with all its detail rather than as a slice of a figure;
# its rule's "piece" names what it is
ISOLATED_STYLE = ("isolated 3D product render of {piece}, on its own, not attached to a body, "
                  "made as ({subject}:1.4), seen from the front, one object only, plain white "
                  "background, soft even studio light, clean readable shapes, distinct flat "
                  "material colors, PBR")
ISOLATED_NEGATIVE = ("person, body, torso, head, face, full figure, mannequin, clothing, sleeve, "
                     "glove, pair, both legs, two legs, two arms, hips, pelvis, waist, "
                     "extra limbs, extra fingers, sprite sheet, multiple views, several objects, "
                     "cropped, text, watermark, logo, frame, border, busy background, scenery, "
                     "floor, shadow, blurry, lowres, deformed")
# Armor pictured on its own is a glove or a boot, which the isolated parts' negative keeps out
ARMOR_NEGATIVE = ISOLATED_NEGATIVE.replace("clothing, sleeve, glove, ", "")
# Seeds count up from here. 1003 turned eight of ten SDXL subjects into pattern sheets.
FIRST_SEED = 2000
# How hard a sketch steers the image, and for what share of the steps; past that the prompt
# finishes the details
SKETCH_STRENGTH = 0.7
SKETCH_END = 0.7
# Pixels darker than this (on light paper) are a sketch's lines; lighter fills are left out
SKETCH_LINE = 96
# Room left around a sketch's lines, as a share of their size
SKETCH_MARGIN = 0.15


class Comfy:
    """A ComfyUI server for the length of a command, started if one isn't running already. One
    it starts runs offline: its web page can't reach the internet and its paid API nodes are off.
    One already running keeps however it was started."""

    def __init__(self, config):
        self.root = pathlib.Path(config["comfy"])
        self.url = "http://127.0.0.1:%d" % config["comfyPort"]
        self.port = config["comfyPort"]
        self.process = None

    def __enter__(self):
        if self.alive():
            return self
        log = open(self.root / "partgen_server.log", "w", encoding="utf8")
        self.process = subprocess.Popen(
            [str(self.root / ".venv/Scripts/python.exe"), "main.py", "--port", str(self.port),
             "--disable-auto-launch", "--offline"],
            cwd=self.root, stdout=log, stderr=subprocess.STDOUT)
        try:
            for _ in range(180):
                if self.alive():
                    return self
                if self.process.poll() is not None:
                    raise SystemExit("ComfyUI stopped; see "
                                     + str(self.root / "partgen_server.log"))
                time.sleep(1)
            raise SystemExit("ComfyUI didn't start")
        except BaseException:
            # Python only calls __exit__ once this returns, so a server still starting, or one
            # being waited on when the command is interrupted, would keep running and hold the GPU
            self.__exit__()
            raise

    def __exit__(self, *exc):
        if self.process is not None:
            self.process.terminate()
            self.process.wait(30)

    def alive(self):
        try:
            urllib.request.urlopen(self.url + "/system_stats", timeout=2).read()
            return True
        except OSError:
            return False

    def run(self, workflow):
        """Queue a workflow and give the images it saved, once it is done."""
        images = []
        for output in self.finished(workflow)["outputs"].values():
            for image in output.get("images", []):
                query = urllib.parse.urlencode(image)
                images.append(urllib.request.urlopen(self.url + "/view?" + query,
                                                     timeout=COMFY_REQUEST_TIMEOUT).read())
        return images

    def texts(self, workflow):
        """Queue a workflow and give the text its preview nodes showed, once it is done."""
        return [text for output in self.finished(workflow)["outputs"].values()
                for text in output.get("text", [])]

    def finished(self, workflow):
        """Queue a workflow and give its history entry once it is done."""
        body = json.dumps({"prompt": workflow}).encode("utf8")
        request = urllib.request.Request(self.url + "/prompt", body,
                                         {"Content-Type": "application/json"})
        prompt_id = json.loads(urllib.request.urlopen(
            request, timeout=COMFY_REQUEST_TIMEOUT).read())["prompt_id"]
        deadline = time.monotonic() + COMFY_PICTURE_DEADLINE
        while True:
            history = json.loads(urllib.request.urlopen(
                "%s/history/%s" % (self.url, prompt_id), timeout=COMFY_REQUEST_TIMEOUT).read())
            if prompt_id in history:
                entry = history[prompt_id]
                if entry.get("status", {}).get("status_str") == "error":
                    raise SystemExit("ComfyUI failed: " + json.dumps(entry["status"]))
                break
            if time.monotonic() > deadline:
                raise SystemExit("ComfyUI didn't finish a picture in %d s; it may have dropped "
                                 "the prompt or hung (restart it)" % COMFY_PICTURE_DEADLINE)
            time.sleep(1)
        return entry


def sdxl_workflow(checkpoint, prompt, negative, seed, prefix):
    """Text to image with SDXL, in ComfyUI's API format."""
    return {
        "1": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": checkpoint}},
        "2": {"class_type": "CLIPTextEncode", "inputs": {"text": prompt, "clip": ["1", 1]}},
        "3": {"class_type": "CLIPTextEncode", "inputs": {"text": negative, "clip": ["1", 1]}},
        "4": {"class_type": "EmptyLatentImage",
              "inputs": {"width": SDXL_SIZE, "height": SDXL_SIZE, "batch_size": 1}},
        "5": {"class_type": "KSampler",
              "inputs": {"seed": seed, "steps": SDXL_STEPS, "cfg": SDXL_CFG,
                         "sampler_name": SDXL_SAMPLER, "scheduler": SDXL_SCHEDULER,
                         "denoise": 1.0,
                         "model": ["1", 0], "positive": ["2", 0], "negative": ["3", 0],
                         "latent_image": ["4", 0]}},
        "6": {"class_type": "VAEDecode", "inputs": {"samples": ["5", 0], "vae": ["1", 2]}},
        "7": {"class_type": "SaveImage", "inputs": {"images": ["6", 0], "filename_prefix": prefix}},
    }


def inpaint_workflow(workflow, image, mask):
    """Paint only inside a mask over an image, keeping the rest of it."""
    workflow.update({
        "12": {"class_type": "LoadImage", "inputs": {"image": image}},
        "13": {"class_type": "VAEEncode", "inputs": {"pixels": ["12", 0], "vae": ["1", 2]}},
        "14": {"class_type": "LoadImageMask", "inputs": {"image": mask, "channel": "red"}},
        "15": {"class_type": "SetLatentNoiseMask",
               "inputs": {"samples": ["13", 0], "mask": ["14", 0]}},
    })
    del workflow["4"]
    workflow["5"]["inputs"]["latent_image"] = ["15", 0]
    return workflow


def control_workflow(workflow, config, image, mode, strength, end):
    """Steer a text to image workflow with an image, through one of ControlNet Union's modes:
    a sketch's scribble, or a guide's depth."""
    workflow.update({
        "8": {"class_type": "LoadImage", "inputs": {"image": image}},
        "9": {"class_type": "ControlNetLoader",
              "inputs": {"control_net_name": config["controlnet"]}},
        "10": {"class_type": "SetUnionControlNetType",
               "inputs": {"control_net": ["9", 0], "type": mode}},
        "11": {"class_type": "ControlNetApplyAdvanced",
               "inputs": {"positive": ["2", 0], "negative": ["3", 0], "control_net": ["10", 0],
                          "image": ["8", 0], "strength": strength, "start_percent": 0.0,
                          "end_percent": end, "vae": ["1", 2]}},
    })
    workflow["5"]["inputs"]["positive"] = ["11", 0]
    workflow["5"]["inputs"]["negative"] = ["11", 1]
    return workflow


def scaled_to_fit(size, limit):
    """A size scaled up or down so its longer side is the limit."""
    scale = limit / max(size)
    return max(1, round(size[0] * scale)), max(1, round(size[1] * scale))


def prepare_sketch(config, batch, brief):
    """A brief's sketch as ComfyUI wants it, in its input folder: only its lines, white on black,
    square, the generated size, thickened a little. Fills and colored marks are left out, since
    scribble mode would take a filled area for a shape of its own. Gives its name there."""
    from PIL import Image, ImageFilter, ImageStat
    sketch = Image.open(brief["sketch"]).convert("RGBA")
    flat = Image.new("RGBA", sketch.size, "white")
    flat.alpha_composite(sketch)  # a transparent background counts as paper
    sketch = flat.convert("L")
    if ImageStat.Stat(sketch).mean[0] > 127:
        sketch = sketch.point(lambda v: 255 if v < SKETCH_LINE else 0)  # drawn dark on light
    else:
        sketch = sketch.point(lambda v: 255 if v > 255 - SKETCH_LINE else 0)
    # Fill most of the frame however small it was drawn, so the object does too
    box = sketch.getbbox()
    if box:
        margin = int(max(box[2] - box[0], box[3] - box[1]) * SKETCH_MARGIN)
        sketch = sketch.crop((box[0] - margin, box[1] - margin, box[2] + margin, box[3] + margin))
    sketch = sketch.resize(scaled_to_fit(sketch.size, SDXL_SIZE))
    square = Image.new("L", (SDXL_SIZE, SDXL_SIZE), 0)
    square.paste(sketch, ((SDXL_SIZE - sketch.width) // 2, (SDXL_SIZE - sketch.height) // 2))
    square = square.filter(ImageFilter.MaxFilter(5))
    name = "partgen_%s_%s.png" % (batch.name, brief["id"])
    square.convert("RGB").save(pathlib.Path(config["comfy"]) / "input" / name)
    return name


def prompt_for(brief):
    where, rule = rule_of(brief)
    if isolated(brief):
        return ISOLATED_STYLE.format(piece=rule["piece"], subject=brief["description"])
    subject = rule["prompt"].format(description=brief["description"])
    if is_armor(brief):
        # Pictured on its own, as an accessory is
        return STYLE.format(subject=subject)
    style = {"layer": LAYER_STYLE, "body": BODY_STYLE}.get(brief["kind"], STYLE)
    return style.format(subject=subject, view=rule.get("view", "front"))


def allowed(negative, rule):
    """A negative prompt without the words a rule's "allow" lists, like "head" and "face" for a
    head, which every other body part keeps out."""
    drop = set(rule.get("allow", []))
    return ", ".join(word for word in negative.split(", ") if word not in drop)


def negative_for(brief):
    if isolated(brief):
        # A rule can keep out what its part tends to drag in, like the whole fox around a tail
        rule = rule_of(brief)[1]
        extra = rule.get("negative")
        base = allowed(ARMOR_NEGATIVE if is_armor(brief) else ISOLATED_NEGATIVE, rule)
        return base + (", " + extra if extra else "")
    if brief["kind"] == "body" and not is_armor(brief):
        rule = rule_of(brief)[1]
        extra = rule.get("negative")
        return allowed(BODY_NEGATIVE, rule) + (", " + extra if extra else "")
    if is_armor(brief):
        return NEGATIVE
    if brief["kind"] == "accessory":
        # Its socket's rule, or the brief's "fit", can keep out what it drags in, like the
        # head between a pair of horns
        extra = dict(rule_of(brief)[1], **brief.get("fit", {})).get("negative")
        return NEGATIVE + (", " + extra if extra else "")
    if brief["kind"] == "layer":
        # Its layers' rules can keep out what it tends to come out as, like leggings for a skirt
        extra = layer_of(brief)[1].get("negative")
        return LAYER_NEGATIVE + (", " + extra if extra else "")
    return {"body": BODY_NEGATIVE}.get(brief["kind"], NEGATIVE)


def command_images(config, batch, args):
    briefs = ready(batch.load(), args, lambda b: kept(b, "brief", args) and not hand_made(b)
                   and (args.more or not b["images"]))
    if not briefs:
        return
    with Comfy(config) as comfy:
        for brief in briefs:
            prompt = prompt_for(brief)
            negative = negative_for(brief)
            folder = batch.brief_folder(brief["id"]) / "images"
            folder.mkdir(exist_ok=True)
            start = max(brief["images"], default=FIRST_SEED - 1) + 1
            seeds = list(range(start, start + args.count))
            # Clothing and body parts follow the mannequin's guide; accessories may follow a
            # sketch instead
            control, mode, strength, end, painted = None, None, None, None, None
            if brief["kind"] in ("layer", "body") and (not is_armor(brief) or isolated(brief)):
                layer, rule = rule_of(brief)
                painted = guide_inputs(config, layer, rule)
                control, mode = painted[GUIDE_MAP], GUIDE_MODE
                strength, end = rule["guideStrength"], rule["guideEnd"]
            elif brief["kind"] == "extension":
                # Pictured on its own, in the pose of a stand-in along its chain
                part, rule = extension_of(brief)
                control, mode = chain_input(config, part, rule), GUIDE_MODE
                strength, end = rule["guideStrength"], rule["guideEnd"]
            elif brief.get("sketch"):
                control, mode = prepare_sketch(config, batch, brief), SKETCH_MODE
                strength = brief.get("sketchStrength", SKETCH_STRENGTH)
                end = brief.get("sketchEnd", SKETCH_END)
            settings = (json.loads((folder / IMAGE_SETTINGS).read_text(encoding="utf8"))
                        if (folder / IMAGE_SETTINGS).exists() else {})
            env = environment(config, "images")
            for seed in seeds:
                workflow = sdxl_workflow(config["checkpoint"], prompt, negative, seed,
                                         "partgen/" + brief["id"])
                if control:
                    workflow = control_workflow(workflow, config, control, mode, strength, end)
                if painted:
                    workflow = inpaint_workflow(workflow, painted["gray"], painted["mask"])
                (folder / ("%d.png" % seed)).write_bytes(comfy.run(workflow)[0])
                settings[str(seed)] = {
                    "prompt": prompt, "negative": negative, "control": mode,
                    "controlStrength": strength, "controlEnd": end,
                    "sketch": brief.get("sketch"),
                    "guides": guide_key(config) if mode == GUIDE_MODE else None,
                    "mask": file_hash(config, pathlib.Path(config["comfy"]) / "input"
                                      / painted["mask"]) if painted else None}
                (folder / IMAGE_SETTINGS).write_text(json.dumps(settings, indent=1),
                                                     encoding="utf8")
                if mode == GUIDE_MODE:
                    # The guides it was painted over, which its fit lines it up on
                    record = folder / PAINTED_GUIDES
                    keys = (json.loads(record.read_text(encoding="utf8"))
                            if record.exists() else {})
                    keys[str(seed)] = guide_key(config)
                    record.write_text(json.dumps(keys, indent=1), encoding="utf8")
                if painted:
                    (folder / MASKS).mkdir(exist_ok=True)
                    shutil.copyfile(pathlib.Path(config["comfy"]) / "input" / painted["mask"],
                                    folder / MASKS / ("%d.png" % seed))
            (folder / "prompt.json").write_text(json.dumps(
                {"prompt": prompt, "negative": negative, "steps": SDXL_STEPS, "cfg": SDXL_CFG,
                 "checkpoint": config["checkpoint"], "sketch": brief.get("sketch"),
                 "control": mode, "controlStrength": strength, "controlEnd": end,
                 "mask": painted and painted["mask"]},
                indent=2), encoding="utf8")
            def record(entry, seeds=seeds, env=env):
                entry["images"].extend(seeds)
                entry.setdefault(ENV, {})["images"] = env

            batch.update(brief["id"], record)
            print("images", brief["id"], seeds)
