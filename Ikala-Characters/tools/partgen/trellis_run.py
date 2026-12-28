"""Turn images into textured meshes with TRELLIS.2, loading the models once for all of them.

Run it with TRELLIS.2's own Python, which partgen.py does:

    <trellis>/.venv/Scripts/python.exe trellis_run.py --trellis <trellis folder>
        [--type 1024] [--seed 0] [--faces 200000] [--texture 2048] [--online]
        [--figure <image> ...] [--object <image> ...] [--tries 4]
        <image> <out.glb> [<image> <out.glb>...]

It runs offline: the models load from Hugging Face's local cache without asking Hugging Face for
newer versions, which by default it would on every run, sending any stored login token. Pass
--online to download models the cache doesn't have yet, or to update them.

Images with transparency skip background removal. Others go through BiRefNet with the MIT
ZhengPeng7 weights, not the RMBG-2.0 weights TRELLIS.2's config names (non-commercial, gated).
Each glb comes out in TRELLIS.2's space: a 1 m box around the origin, +Y up, facing +Z, with
<out>.json beside it giving the seed it was made with.

Two races on the GPU spoil meshes after the first in a run, and both are held off below, with
the checks as a guard. Something in the shape decoder isn't finished when the voxels are turned
into a mesh, so a few hundred of its vertices come out with garbage heights (around 1e11 m),
which cleanup clamps to the top of the box, each an upright streak: curtains of long thin ones.
Waiting for the GPU just before that keeps every run clean (0 of 3 runs curtained with the wait,
4 of 4 without, same image and seed, no slower). And meshes can come out shattered into a few
small scraps of the object, the peak memory creeping up mesh by mesh, and the outline check
retrying seeds in vain. Running CUDA's kernels one at a time (CUDA_LAUNCH_BLOCKING) keeps every
mesh of a run clean (3 of 3 with it, 1 of 10 without, same images), no slower than a run's first
mesh.

Some seeds hang curtains of long thin streaks off a figure, from its arms and body or from the
top of TRELLIS.2's volume, and some pose a limb their own way, like an arm hung straight down.
On a figure (images named with --figure, like partgen's clothing and body parts, painted on the
mannequin) both show in its front outline against the image's: curtains add outline the image
doesn't have, filling in the space under the arms and between the legs, and a limb posed
elsewhere leaves the two barely overlapping. Such a mesh is made again with the next seed, up to
--tries times, and the closest to the image kept. Objects on their own aren't checked that way, since TRELLIS.2 turns them as it likes; those named with --object, like
partgen's tails and wings, are checked for the curtains themselves instead: long thin upright
triangles, which a clean mesh hardly has (a meter or two of them, in TRELLIS.2's 1 m box) and a
curtained one has hundreds of meters of. Those named with --gear, like partgen's hats, helmets and
armor, are checked the same way but may have more: their straps, prongs, ridges and rims are thin
upright triangles too.
"""
import argparse
import json
import os

import numpy as np
from PIL import Image, ImageFilter
import sys
import time
import types


# The size of the grid outlines are compared on
GRID = 128
# How much outline a figure's mesh may have beyond its image's, as a share of the image's, before
# it counts as curtains: clean figures measure about 0.5 (the two outlines are scaled a little
# differently), curtained ones 1 or more
CURTAINS = 0.8
# How much a figure mesh's front outline must overlap its image's, as a share of both
# together: good figures measure 0.23 to 0.53, an arm TRELLIS hung straight down 0.05
MIN_OVERLAP = 0.15
# Seeds tried at most for a mesh that fails its check
TRIES = 4
# A loose part over this share of a mesh's area counts as sizable (see mesh_checks)
LOOSE_SHARE = 0.01
# How many meters of streak triangles an object's mesh may have before it counts as curtained:
# clean meshes measure up to 2, curtained ones 300 or more
STREAKS = 20.0
# The same for gear, whose own thin parts count too: clean hats, armor and accessories measure up
# to 243, spiky ones 401 or more
GEAR_STREAKS = 300.0
# A streak triangle: its longest edge within this much of upright (as the cosine), longer than
# STREAK_MIN meters, and STREAK_THIN times longer than the triangle is wide
STREAK_UPRIGHT = 0.95
STREAK_MIN = 0.01
STREAK_THIN = 6


def square(mask):
    """A mask cropped to what it holds and padded square, as a GRID by GRID mask."""
    rows, columns = np.flatnonzero(mask.any(1)), np.flatnonzero(mask.any(0))
    crop = mask[rows[0]:rows[-1] + 1, columns[0]:columns[-1] + 1]
    side = max(crop.shape)
    padded = np.zeros((side, side), dtype=np.uint8)
    top, left = (side - crop.shape[0]) // 2, (side - crop.shape[1]) // 2
    padded[top:top + crop.shape[0], left:left + crop.shape[1]] = crop * 255
    return np.asarray(Image.fromarray(padded).resize((GRID, GRID), Image.BILINEAR)) > 64


def grown(mask, pixels):
    """A mask grown by some pixels each way."""
    image = Image.fromarray(mask.astype(np.uint8) * 255)
    return np.asarray(image.filter(ImageFilter.MaxFilter(2 * pixels + 1))) > 0


def outline_check(vertices, image):
    """How a figure mesh's front outline compares with its image's: how much of it lies beyond
    the image's, as a share of the image's (curtains raise it), and how much the two overlap,
    as a share of both together (a limb TRELLIS posed its own way, like an arm hung straight
    down, lowers it). The mesh is +Y up and faces +Z, so its x runs across the image and y up
    it; the image's figure is what isn't its white background."""
    picture = square(np.asarray(image.convert("L")) < 240)
    x, y = vertices[:, 0], vertices[:, 1]
    width, height = np.ptp(x), np.ptp(y)
    size = 1024
    scale = (size - 1) / max(width, height, 1e-9)
    grid = np.zeros((int(height * scale) + 1, int(width * scale) + 1), dtype=bool)
    grid[((y.max() - y) * scale).astype(int), ((x - x.min()) * scale).astype(int)] = True
    mesh = square(grown(grid, 2))
    extra = float((mesh & ~grown(picture, 3)).sum() / max(picture.sum(), 1))
    overlap = float((mesh & picture).sum() / max((mesh | picture).sum(), 1))
    return extra, overlap


def streaks(vertices, faces):
    """How many meters of streak triangles a mesh has (see STREAKS): those whose longest edge
    stands nearly upright (+Y), and is long and many times the triangle's width."""
    corners = vertices[faces]
    edges = np.stack([corners[:, 1] - corners[:, 0], corners[:, 2] - corners[:, 1],
                      corners[:, 0] - corners[:, 2]], 1)
    lengths = np.linalg.norm(edges, axis=-1)
    longest = lengths.max(1)
    area = 0.5 * np.linalg.norm(np.cross(edges[:, 0], edges[:, 2]), axis=-1)
    width = 2 * area / np.maximum(longest, 1e-9)
    along = edges[np.arange(len(faces)), lengths.argmax(1)] / np.maximum(longest, 1e-9)[:, None]
    streak = ((np.abs(along[:, 1]) > STREAK_UPRIGHT) & (longest > STREAK_MIN)
              & (longest > STREAK_THIN * width))
    return float(longest[streak].sum())


def badness(check, limit=STREAKS):
    """How far an outline check, or a streak check against its limit, is from passing: 1 or less
    if it passes."""
    if len(check) == 1:
        return check[0] / limit
    extra, overlap = check
    return max(extra / CURTAINS, MIN_OVERLAP / max(overlap, 1e-6))


def main():
    parser = argparse.ArgumentParser(description="Images to meshes with TRELLIS.2.")
    parser.add_argument("--trellis", required=True, help="The TRELLIS.2 folder.")
    parser.add_argument("--type", default="1024", choices=["512", "1024", "1024_cascade", "1536_cascade"])
    parser.add_argument("--seed", type=int, default=0)
    parser.add_argument("--faces", type=int, default=200000, help="Faces the glb is decimated to.")
    parser.add_argument("--texture", type=int, default=2048, help="The glb's texture size.")
    parser.add_argument("--online", action="store_true",
                        help="Let Hugging Face download or update models, rather than only use "
                             "the local cache.")
    parser.add_argument("--figure", action="append", default=[],
                        help="An image of a whole figure, checked for curtains; may repeat.")
    parser.add_argument("--object", action="append", default=[],
                        help="An image of an object on its own, checked for streaks; may repeat.")
    parser.add_argument("--gear", action="append", default=[],
                        help="An image of something worn or carried, checked for streaks but "
                             "allowed more; may repeat.")
    parser.add_argument("--tries", type=int, default=TRIES,
                        help="Seeds tried at most for a mesh that fails its check.")
    parser.add_argument("--start", nargs=2, action="append", default=[],
                        metavar=("IMAGE", "SEED"), help="The first seed for one image, in "
                        "place of --seed, as for a mesh made again; may repeat.")
    parser.add_argument("pairs", nargs="+", help="Image and glb paths, in pairs.")
    args = parser.parse_args()
    if len(args.pairs) % 2:
        parser.error("images and glb paths come in pairs")

    os.environ.setdefault("ATTN_BACKEND", "xformers")
    os.environ.setdefault("SPARSE_ATTN_BACKEND", "xformers")
    os.environ.setdefault("PYTORCH_CUDA_ALLOC_CONF", "expandable_segments:True")
    # Kernels one at a time, so no later mesh of a run comes out shattered; see the races above
    os.environ.setdefault("CUDA_LAUNCH_BLOCKING", "1")
    os.environ.setdefault("HF_HUB_DISABLE_SYMLINKS_WARNING", "1")
    # Before Hugging Face's libraries load, as they read these once
    if not args.online:
        os.environ["HF_HUB_OFFLINE"] = "1"
        os.environ["TRANSFORMERS_OFFLINE"] = "1"
    os.environ.setdefault("HF_HUB_DISABLE_TELEMETRY", "1")
    sys.path.insert(0, args.trellis)
    # nvdiffrast is under NVIDIA's non-commercial license, so nothing here may load it:
    # glb_bake does the one step o_voxel used it for
    sys.modules["nvdiffrast"] = None
    sys.modules["nvdiffrast.torch"] = None
    # o_voxel's package imports its postprocess, which imports nvdiffrast, so a stub stands in
    sys.modules["o_voxel.postprocess"] = types.ModuleType("o_voxel.postprocess")

    import torch
    from PIL import Image
    from trellis2.pipelines import Trellis2ImageTo3DPipeline
    from trellis2.pipelines import rembg

    original = rembg.BiRefNet
    rembg.BiRefNet = lambda **kwargs: original(model_name="ZhengPeng7/BiRefNet")
    import glb_bake
    from trellis2.models.sc_vaes import fdg_vae

    # Wait for the shape decoder before its voxels become a mesh; see the curtains above
    to_mesh = fdg_vae.flexible_dual_grid_to_mesh

    def finished_to_mesh(*args, **kwargs):
        torch.cuda.synchronize()
        return to_mesh(*args, **kwargs)

    fdg_vae.flexible_dual_grid_to_mesh = finished_to_mesh

    start = time.perf_counter()
    pipeline = Trellis2ImageTo3DPipeline.from_pretrained("microsoft/TRELLIS.2-4B")
    pipeline.low_vram = True
    pipeline.cuda()
    print("[trellis] loaded in %.0f s" % (time.perf_counter() - start), flush=True)

    figures = {os.path.abspath(f) for f in args.figure}
    # How many meters of streaks each checked object may have
    objects = {os.path.abspath(f): STREAKS for f in args.object}
    objects.update((os.path.abspath(f), GEAR_STREAKS) for f in args.gear)
    starts = {os.path.abspath(image): int(seed) for image, seed in args.start}
    failed = []
    for image_path, out in zip(args.pairs[0::2], args.pairs[1::2]):
        # One mesh failing doesn't lose the rest: partgen records each whose report appears
        try:
            make_one(pipeline, glb_bake, torch, Image, args, image_path, out, figures, objects,
                     starts.get(os.path.abspath(image_path), args.seed))
        except Exception as error:  # noqa: BLE001 - any failure of one mesh
            failed.append(os.path.basename(image_path))
            print("[trellis] %s failed: %s: %s" % (os.path.basename(image_path),
                                                   type(error).__name__, error), flush=True)
            torch.cuda.empty_cache()
    if failed:
        print("[trellis] %d failed: %s" % (len(failed), ", ".join(failed)), flush=True)
        sys.exit(1)


def mesh_checks(glb):
    """How whole a mesh is, for the review page: its loose parts (connected by shared edges),
    those over LOOSE_SHARE of its area, the largest one's share of the area, and how much of the
    whole mesh's bounding box the largest one's box fills. A mesh scattered in scraps has many
    parts and a small largest share."""
    import trimesh
    # Welded by position: the glb's vertices are split along UV seams, which split it in parts
    glb = trimesh.Trimesh(np.asarray(glb.vertices), np.asarray(glb.faces), process=False)
    glb.merge_vertices(merge_tex=True, merge_norm=True)
    parts = trimesh.graph.connected_components(glb.face_adjacency, nodes=np.arange(len(glb.faces)),
                                               min_len=1)
    areas = np.array([glb.area_faces[p].sum() for p in parts])
    total = max(float(areas.sum()), 1e-12)
    largest = parts[int(areas.argmax())]
    whole = np.prod(np.maximum(np.ptp(glb.vertices, axis=0), 1e-6))
    corners = glb.vertices[np.unique(glb.faces[largest])]
    own = np.prod(np.maximum(np.ptp(corners, axis=0), 1e-6))
    return {"parts": len(parts), "sizableParts": int((areas / total > LOOSE_SHARE).sum()),
            "largestShare": round(float(areas.max()) / total, 3),
            "boxFill": round(float(own / whole), 3)}


def write_report(path, report):
    """Write a mesh's report, put in place whole: partgen records a mesh once its report is there,
    so half of one, or an empty one, must never be."""
    temporary = path + ".tmp"
    with open(temporary, "w", encoding="utf-8") as file:
        json.dump(report, file)
    os.replace(temporary, path)


def make_one(pipeline, baker, torch, Image, args, image_path, out, figures, objects,
             first_seed):
    """Make one image's mesh, trying seeds from first_seed while it fails its check, and write
    it with its report: the seed kept, and the last one tried."""
    start = time.perf_counter()
    torch.cuda.reset_peak_memory_stats()
    free = torch.cuda.mem_get_info()[0]
    held = torch.cuda.memory_allocated()
    figure = os.path.abspath(image_path) in figures
    limit = objects.get(os.path.abspath(image_path))
    thing = limit is not None
    best = None
    for seed in range(first_seed, first_seed + (args.tries if figure or thing else 1)):
        last = seed
        mesh = pipeline.run(Image.open(image_path), seed=seed, pipeline_type=args.type)[0]
        mesh.simplify(16777216)  # the face limit o_voxel kept for its rasterizer
        glb = baker.to_glb(
            vertices=mesh.vertices, faces=mesh.faces, attr_volume=mesh.attrs,
            coords=mesh.coords, attr_layout=mesh.layout, voxel_size=mesh.voxel_size,
            aabb=[[-0.5, -0.5, -0.5], [0.5, 0.5, 0.5]], decimation_target=args.faces,
            texture_size=args.texture, remesh=True, remesh_band=1, remesh_project=0,
            verbose=False)
        check = None
        if figure:
            check = outline_check(np.asarray(glb.vertices), Image.open(image_path))
        elif thing:
            check = (streaks(np.asarray(glb.vertices), np.asarray(glb.faces)),)
        if best is None or (check is not None and badness(check, limit)
                            < badness(best[2], limit)):
            best = (glb, seed, check)
        if check is None or badness(check, limit) <= 1:
            break
        if thing:
            print("[trellis] %s: seed %d hung %.0f m of streaks; trying the next"
                  % (os.path.basename(image_path), seed, check[0]), flush=True)
        else:
            print("[trellis] %s: seed %d's outline doesn't match the image's (%.2f beyond "
                  "it, %.2f overlap): curtains or a limb posed its own way; trying the next"
                  % (os.path.basename(image_path), seed, *check), flush=True)
        del mesh
        torch.cuda.empty_cache()
    glb, seed, check = best
    if check is not None and badness(check, limit) > 1:
        print("[trellis] %s: no seed tried came out clean; keeping seed %d's"
              % (os.path.basename(image_path), seed), flush=True)
    os.makedirs(os.path.dirname(os.path.abspath(out)), exist_ok=True)
    glb.export(out)
    write_report(out + ".json", {
        "seed": seed, "lastSeed": last, "type": args.type,
        "extraOutline": check[0] if figure else None,
        "overlap": check[1] if figure else None,
        "streaks": check[0] if thing else None,
        "checks": dict(mesh_checks(glb), megabytes=round(os.path.getsize(out) / 1024 ** 2, 1))})
    print("[trellis] %s in %.0f s, seed %d, peak %.2f GB" % (
        out, time.perf_counter() - start, seed, torch.cuda.max_memory_allocated() / 1024 ** 3),
        flush=True)
    short = torch.cuda.max_memory_allocated() - held - free
    if short > 0:
        print("[trellis] %s needed %.1f GB more GPU memory than was free; other programs "
              "held some. Meshes made short of memory ran slowly and hung curtains of "
              "streaks even from good seeds: free the GPU and make it again"
              % (os.path.basename(image_path), short / 1024 ** 3), flush=True)
    torch.cuda.empty_cache()


if __name__ == "__main__":
    main()
