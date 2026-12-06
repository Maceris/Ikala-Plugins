"""MV-Adapter side of the multi-view trial (see mv_trial.py): paints six views of a fitted part
from its position and normal maps (cond.npz, from mv_blender.py views) and the brief's picked
picture, with MV-Adapter's image-and-geometry SDXL adapter.

The picked picture is cut out first. A garment's picture is the mannequin's guide render with
the garment painted on, so the garment is where the two differ; a part's picture has the part
alone on white.

    python trials/mv_paint.py --mv <MV-Adapter clone> --sdxl <sd_xl_base_1.0.safetensors>
        --vae <sdxl_vae.safetensors> --adapter <mvadapter_ig2mv_sdxl.safetensors>
        --picture <png> [--guide <png>] --out <folder> [--steps 50] [--cfg 3] [--seed 0]

Run with MV-Adapter's own venv, on a clone with the change SECOND_COPY describes. Writes view_0.png to view_5.png, views.png (all six in a row)
and reference.png (what the adapter was shown).
"""
import argparse
import os
import sys
import time
import types

import numpy as np
from PIL import Image, ImageFilter

SIZE = 768
VIEWS = 6
# MV-Adapter's own settings (see its scripts/inference_ig2mv_sdxl.py)
SHIFT_SCALE = 8.0
NEGATIVE = "watermark, ugly, deformed, noisy, blurry, low contrast"
TEXT = "high quality"
# A garment is where the picture differs from the guide by more than this in some channel; a
# part alone is wherever its picture is darker than this in some channel
GARMENT_DIFFERENCE = 0.12
WHITE = 0.94
# Specks and pinholes in the cut-out are cleared by opening, then closing, this many pixels
CLEAN = 5
# The cut-out fills this share of the reference's height or width, centered on gray, as
# MV-Adapter's preprocess_image does
FILL = 0.9
GRAY = 0.5
# MV-Adapter's mesh helpers import these at load; the pipeline itself needs none of them
UNUSED_MODULES = ("nvdiffrast", "nvdiffrast.torch", "cvcuda", "open3d", "pymeshlab", "spandrel")
# MV-Adapter's SDXL pipeline hands the views a second copy of the reference pass's features,
# every attention layer's for all twelve images (six views, with and without the prompt): about
# 1.8 GB, enough to spill a 10 GB card into system memory and take 30 minutes a part instead of
# 100 s. The clone needs this line changed to pass the features as they are (only read)
PIPELINE_FILE = "mvadapter/pipelines/pipeline_mvadapter_i2mv_sdxl.py"
SECOND_COPY = '"ref_hidden_states": {k: v.clone() for k, v in ref_hidden_states.items()},'


def cut_out(picture, guide):
    image = np.asarray(picture.convert("RGB"), dtype=np.float32) / 255
    if guide is not None:
        base = np.asarray(guide.convert("RGB").resize(picture.size), dtype=np.float32) / 255
        mask = np.abs(image - base).max(-1) > GARMENT_DIFFERENCE
    else:
        mask = image.min(-1) < WHITE
    mask = Image.fromarray((mask * 255).astype(np.uint8))
    size = 2 * CLEAN + 1
    mask = mask.filter(ImageFilter.MinFilter(size)).filter(ImageFilter.MaxFilter(size))
    mask = mask.filter(ImageFilter.MaxFilter(size)).filter(ImageFilter.MinFilter(size))
    return image, np.asarray(mask) > 127


def reference(image, mask):
    rows, columns = np.where(mask)
    if not len(rows):
        raise SystemExit("Nothing was cut out of the picture")
    crop = (image * mask[..., None] + GRAY * ~mask[..., None])[
        rows.min():rows.max() + 1, columns.min():columns.max() + 1]
    height, width = crop.shape[:2]
    factor = FILL * SIZE / max(height, width)
    height, width = max(1, int(height * factor)), max(1, int(width * factor))
    crop = Image.fromarray((crop * 255).astype(np.uint8)).resize((width, height),
                                                                 Image.LANCZOS)
    out = Image.new("RGB", (SIZE, SIZE), tuple([int(GRAY * 255)] * 3))
    out.paste(crop, ((SIZE - width) // 2, (SIZE - height) // 2))
    return out


def pipeline(args):
    for name in UNUSED_MODULES:
        sys.modules.setdefault(name, types.ModuleType(name))
    with open(os.path.join(args.mv, PIPELINE_FILE), encoding="utf8") as f:
        if SECOND_COPY in f.read():
            raise SystemExit("In %s, change %s to pass ref_hidden_states itself (see "
                             "SECOND_COPY)" % (PIPELINE_FILE, SECOND_COPY))
    sys.path.insert(0, args.mv)
    import torch
    from diffusers import AutoencoderKL
    from mvadapter.models.attention_processor import DecoupledMVRowColSelfAttnProcessor2_0
    from mvadapter.pipelines.pipeline_mvadapter_i2mv_sdxl import MVAdapterI2MVSDXLPipeline
    from mvadapter.schedulers.scheduling_shift_snr import ShiftSNRScheduler

    pipe = MVAdapterI2MVSDXLPipeline.from_single_file(args.sdxl, torch_dtype=torch.float16)
    # The fp16-fixed VAE's weights in SDXL's own VAE: loaded alone from its single file, it took
    # Stable Diffusion 1.5's config, whose latent scale is wrong for SDXL
    fixed = AutoencoderKL.from_single_file(args.vae, torch_dtype=torch.float16)
    pipe.vae.load_state_dict(fixed.state_dict())
    pipe.vae.config.force_upcast = False
    del fixed
    pipe.scheduler = ShiftSNRScheduler.from_scheduler(
        pipe.scheduler, shift_mode="interpolated", shift_scale=SHIFT_SCALE,
        scheduler_class=None)
    pipe.init_custom_adapter(num_views=VIEWS,
                             self_attn_processor=DecoupledMVRowColSelfAttnProcessor2_0)
    pipe.load_custom_adapter(os.path.dirname(os.path.abspath(args.adapter)),
                             weight_name=os.path.basename(args.adapter))
    pipe.to(dtype=torch.float16)
    pipe.cond_encoder.to(dtype=torch.float16)
    if args.fp8:
        # The UNet's weights kept in fp8 and widened layer by layer as it runs: at fp16 they take
        # 6.8 GB with the adapter's, leaving too little of a 10 GB card for six views at once
        pipe.unet.enable_layerwise_casting(storage_dtype=torch.float8_e4m3fn,
                                           compute_dtype=torch.float16)
    pipe.vae.enable_slicing()
    # Not accelerate's model offloading: its hooks copy the UNet's keyword arguments on the way
    # to the GPU, and the reference pass fills a dict passed among them, so the copy was filled
    # and the views found nothing. The text encoders and the UNet take the GPU in turn instead
    type(pipe)._execution_device = property(lambda self: torch.device("cuda"))
    return pipe, torch


def encode(pipe, torch):
    """The prompt's embeddings, made with the text encoders on the GPU, which then leave it."""
    for encoder in (pipe.text_encoder, pipe.text_encoder_2):
        encoder.to("cuda")
    with torch.no_grad():
        embeds = pipe.encode_prompt(TEXT, device=torch.device("cuda"), num_images_per_prompt=1,
                                    do_classifier_free_guidance=True, negative_prompt=NEGATIVE)
    for encoder in (pipe.text_encoder, pipe.text_encoder_2):
        encoder.to("cpu")
    torch.cuda.empty_cache()
    for module in (pipe.unet, pipe.vae, pipe.cond_encoder):
        module.to("cuda")
    return dict(zip(("prompt_embeds", "negative_prompt_embeds", "pooled_prompt_embeds",
                     "negative_pooled_prompt_embeds"), embeds))


def main():
    parser = argparse.ArgumentParser()
    for name in ("--mv", "--sdxl", "--vae", "--adapter", "--picture", "--out"):
        parser.add_argument(name, required=True)
    parser.add_argument("--guide")
    parser.add_argument("--steps", type=int, default=50)
    parser.add_argument("--cfg", type=float, default=3.0)
    parser.add_argument("--seed", type=int, default=0)
    parser.add_argument("--fp8", action="store_true",
                        help="Keep the UNet's weights in fp8.")
    args = parser.parse_args()

    image, mask = cut_out(Image.open(args.picture),
                          Image.open(args.guide) if args.guide else None)
    shown = reference(image, mask)
    shown.save(os.path.join(args.out, "reference.png"))
    cond = np.load(os.path.join(args.out, "cond.npz"))
    start = time.time()
    pipe, torch = pipeline(args)
    control = torch.from_numpy(np.concatenate([cond["position"], cond["normal"]], -1)) \
        .permute(0, 3, 1, 2).to(device="cuda", dtype=torch.float16)
    loaded = time.time()
    embeds = encode(pipe, torch)
    views = pipe(height=SIZE, width=SIZE, num_inference_steps=args.steps,
                 guidance_scale=args.cfg, num_images_per_prompt=VIEWS, control_image=control,
                 control_conditioning_scale=1.0, reference_image=shown,
                 reference_conditioning_scale=1.0, **embeds,
                 cross_attention_kwargs={"scale": 1.0},
                 generator=torch.Generator(device="cuda").manual_seed(args.seed)).images
    row = Image.new("RGB", (SIZE * VIEWS, SIZE))
    for k, view in enumerate(views):
        view.save(os.path.join(args.out, "view_%d.png" % k))
        row.paste(view, (k * SIZE, 0))
    row.save(os.path.join(args.out, "views.png"))
    print("[mv] painted in %d s after %d s loading, %.1f GB at most on the GPU"
          % (time.time() - loaded, loaded - start, torch.cuda.max_memory_allocated() / 1e9))


if __name__ == "__main__":
    main()
