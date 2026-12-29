"""Guides rendered from the mannequin, and masks of where a picture may paint and did."""
import contextlib
import hashlib
import json
import pathlib
import re
import subprocess

from partgen_lib.rules import PLAN, TOOLS, is_armor, load_json_with_comments, rule_of
from partgen_lib.batch import BLENDER_FLAGS, SDXL_SIZE, fit_image, fit_number, fresh


# The body type clothing is generated and fitted on; others take it through the base mesh cages
GUIDE_VARIANT = "male"
# Which guide steers clothing images, and ControlNet Union's mode for it; they are painted
# over the guide's plain render, inside a mask
GUIDE_MAP = "depth"
# Body slots a layer's mask never grows into unless the layer covers them
BARE_SLOTS = ("head", "hand.L", "hand.R", "foot.L", "foot.R")
# Room left around a brief's painted area when the review page zooms in on it, as a share of its
# size on each side
REVIEW_MARGIN = 0.15
# A body part's guides are framed on its slots with this much to spare around them, in meters
FRAME_PAD = 0.15
# The limbs a body part's guides are framed on whole; a head is framed with the torso it sits
# on, as a bust, which TRELLIS meshes as one object and the fit cuts at the neck
LIMB_CHAINS = (("upperArm.L", "lowerArm.L", "hand.L"), ("upperLeg.L", "lowerLeg.L", "foot.L"),
               ("head", "torso"))
# The seam rings of the mannequin the guides are rendered from, beside its glb
SEAMS = "%s_seams.json"
# How nearly edge on a seam's ring must be seen, as the share of its normal across the image,
# for its line to stop a turned guide's mask (see beyond_seams): a wrist seen with the palm is
# 1.0, an ankle seen with the sole 0.64
SEAM_EDGE_ON = 0.8
# Guides are kept in work/guides/<key>, the key this many hex digits of a hash of what they are
# rendered from (see guide_key), so a changed mannequin or render_guides.py renders them again
GUIDE_KEY_DIGITS = 12
# The mask each clothing or body part picture was painted inside is kept in its images folder's
# MASKS folder, named for its seed, so a fit cuts it by that and not by today's rules
MASKS = "masks"
# Which guides each picture was painted over, by seed, in its images folder: their key (see
# guide_key). A fit lines its picture up on those, not on guides rendered since; a picture
# painted before keys were kept was painted over the unkeyed guides, LEGACY_GUIDES
PAINTED_GUIDES = "guides.json"
LEGACY_GUIDES = ""
# Each leg's slots, which a layer with "legGap" keeps the gap between
LEG_SLOTS = (("upperLeg.L", "lowerLeg.L", "foot.L"), ("upperLeg.R", "lowerLeg.R", "foot.R"))
# A hanging garment's hem in its picture: the lowest row whose gap between the legs is at least
# this share painted, see bare_legs_below
HEM_GAP_SHARE = 0.4
# The guide's hand slots, which hang beside the hips in the A pose, in front of a robe's sides
HAND_SLOTS = ("hand.L", "hand.R")
# A pixel differing from the guide's render by more than this (RGB distance) was painted
PAINTED = 25
# Gaps up to this wide in the painted area are closed, in pixels (odd)
PAINT_CLOSE = 13
# Painted pieces smaller than this share of the biggest are dropped, like redrawn bare skin
PAINT_CRUMB = 0.05
# A repainted pixel with less color than this (RGB max less min) is still the bare mannequin,
# when the garment is colored; when it isn't, only if also this near the render's lightness
BARE_CHROMA = 12
BARE_LIGHTNESS = 28
# A head more of which than this share is as gray as the bare mannequin is gray itself (see
# less_bare_neck)
BARE_MOST = 0.4
# A garment is colored when the median color (RGB max less min) of the pixels surely its own,
# differing from the render by more than GARMENT_SURE, is at least this
COLORED = 18
# How wide, in pixels, a bare region inside a garment's painted area must be to be taken out of
# it again (odd, for the image filters)
BARE_OPEN = 9
# The painted pixels a garment's colors come from, beside painted.png: not the bare mannequin, nor
# this many pixels round it (odd, for the image filters), its soft edge (see painted_area)
COLORED_MASK = "colored.png"
# A back picture at the back guide's size, its painted area and the part of it the garment's colors come from (see back_area)
BACK_PICTURE = "back_picture.png"
BACK_PAINTED = "back_painted.png"
BACK_COLORED = "back_colored.png"
# A body part's back picture's object, cut out (see meshes.cut_picture)
BACK_CUT = "back_cut.png"
# How far past the front's painted area, seen from behind, a back picture's garment may reach,
# in pixels (an odd filter size): a jacket's back hangs a little lower than its front
BACK_REACH = 41
BARE_EDGE = 5
# The most color (max channel minus min, of 255) the mannequin's bare skin shows in an image
NEUTRAL_CHROMA = 7
GARMENT_SURE = 60
# Gaps up to this wide in the painted area are closed for the garment's back, in pixels (odd)
BACK_CLOSE = 61
# A garment's painted area may leave at most this share of itself, closed over gaps up to
# PAINT_HOLES_CLOSE pixels wide (odd), unpainted: garments that came out whole left 5-11%, while
# gray armor on the gray mannequin, which no color rule tells apart, left 53-66% and was built
# from the skin in scattered, folded pieces. Measured at 1/PAINT_HOLES_SCALE size, for speed
PAINT_HOLES_MOST = 0.25
PAINT_HOLES_CLOSE = 61
PAINT_HOLES_SCALE = 4


def frame_chain(part):
    """The limb a body part's slots belong to (see LIMB_CHAINS), or its own slots if none."""
    for chain in LIMB_CHAINS:
        if set(part["covers"]) <= set(chain):
            return list(chain)
    return list(part["covers"])


def square_frame(guide, covered, roll):
    """The square around a guide's covered pixels (a boolean array), with FRAME_PAD meters to
    spare, for a camera turned roll degrees about its view. Gives its middle (along the view's
    right, z) and size, in meters."""
    import numpy as np
    rows, columns = np.nonzero(covered)
    size, view = guide["size"], guide["view"]
    # The covered pixels' corners in Blender's x and z, after guide.json's "pixel"
    x = np.concatenate([guide.get("middleX", 0.0) + ((columns + c) / size - 0.5) * view
                        for c in (0, 1)])
    z = np.concatenate([guide["middleHeight"] - ((rows + r) / size - 0.5) * view
                        for r in (0, 1)])
    # Across and up the turned view
    turn = np.radians(roll)
    across = x * np.cos(turn) - z * np.sin(turn)
    up = x * np.sin(turn) + z * np.cos(turn)
    middle_across = (across.min() + across.max()) / 2
    middle_up = (up.min() + up.max()) / 2
    side = max(np.ptp(across), np.ptp(up)) + 2 * FRAME_PAD
    return (float(middle_across * np.cos(turn) + middle_up * np.sin(turn)),
            float(-middle_across * np.sin(turn) + middle_up * np.cos(turn)), float(side))


def body_frame(config, framed, roll=0.0):
    """A view framed on some slots, from the whole body's guide: the square around them with
    FRAME_PAD meters to spare, for a camera turned roll degrees about its view. Gives its
    middle (x, z) and size, in meters."""
    from PIL import Image
    import numpy as np
    # Body parts are framed on the front view's guide
    folder = guides(config)
    guide = json.loads((folder / "guide.json").read_text(encoding="utf8"))
    slots = np.asarray(Image.open(folder / "slots.png").getchannel("R"))
    return square_frame(guide, np.isin(slots, [guide["slots"].index(s) + 1 for s in framed]),
                        roll)


def guides(config, part=None, view="front"):
    """The folder of guides rendered from the mannequin, rendered the first time: of the whole
    body seen from the view, or for a body part, framed on its limb (see frame_chain and
    body_frame), so the part fills much more of the image, and of the figure TRELLIS makes from
    it. A whole limb rather than the part alone, so the body it hangs from shows too and holds the
    figure in its pose: an arm on its own, TRELLIS turns as it pleases. An isolated part's guides
    show its own slots and nothing else, framed on them; fit_body.py works out its turn instead.
    A part on an extension chain gets a stand-in shape along its chain, with nothing else, seen
    as its rule says (see chain_guides). An isolated part whose rule says which side to "show"
    has its slots turned so that side faces the camera, like a hand's palm, framed on a first
    unframed render of them turned; seen from the back, the other side faces it, turned about
    the image's up so the render is the front's turned left to right (see backs.py)."""
    name = GUIDE_VARIANT if view == "front" else "%s_%s" % (GUIDE_VARIANT, view)
    frame, only, roll, show = None, None, 0, None
    if part is not None and part.get("group"):
        framed = part["covers"] if part.get("isolated") else frame_chain(part)
        roll = part.get("roll", 0) if part.get("isolated") else 0
        show = part.get("show") if part.get("isolated") else None
        up = part.get("up") if show else None
        if show and painted_key is not None and not (
                pathlib.Path(config["work"]) / "guides" / painted_key
                / part_guide_name(part, framed, roll, show, up)).exists():
            # A picture painted over guides that never showed the slots turned was painted
            # before they were, over them as they are
            show = up = None
        if show and view == "back":
            show = [-v for v in show]
        name = part_guide_name(part, framed, roll, show, up)
        if view != "front" and not show:
            # Its slots aren't turned, as for a head's bust: the camera goes round instead
            name += "_" + view
        only = framed if part.get("isolated") else None
        if not show:
            frame = body_frame(config, framed, roll)
    folder = pathlib.Path(config["work"]) / "guides" / guide_key(config) / name
    source = folder / "guide.json"
    if not source.exists():
        body = pathlib.Path(config["mannequin"]).with_suffix(".blend")
        common = [config["blender"], *BLENDER_FLAGS, "--python",
                  str(TOOLS / "blender" / "render_guides.py"), "--", "--body", str(body)]
        shown = ["--only", ",".join(only)] if only else []
        stand_in = part.get("standIn") if part is not None else None
        shown += ["--stand-in", stand_in] if stand_in else []
        if show:
            # Joined, since a direction starting with a minus would read as an option
            shown += ["--show=" + ",".join("%g" % v for v in show)]
            shown += ["--up=" + ",".join("%g" % v for v in up)] if up else []
            scout = folder / "scout"
            fresh(scout, ["guide.json"])
            render(common + ["--out", str(scout), "--size", "256"] + shown)
            frame = chain_frame(scout, roll)
        render(common + ["--out", str(folder), "--size", str(SDXL_SIZE)]
               + (["--frame=%.4f,%.4f,%.4f" % frame] if frame else []) + shown
               + (["--roll", str(roll)] if roll else [])
               + (["--view", view] if view != "front" and not show else []))
        if not source.exists():
            raise SystemExit("Rendering the guides wrote no " + str(source))
    return folder


def part_guide_name(part, framed, roll, show, up=None):
    """The name of a body part's guides folder, from what they show."""
    return "%s_%s%s%s%s%s%s" % (GUIDE_VARIANT, "only_" if part.get("isolated") else "",
                                re.sub(r"[^a-z0-9]+", "_", "_".join(framed).lower()),
                                "_roll%g" % roll if roll else "",
                                "_show%s" % "_".join("%g" % v for v in show) if show else "",
                                "_up%s" % "_".join("%g" % v for v in up) if up else "",
                                "_" + part["standIn"] if part.get("standIn") else "")


def render(command):
    """Run render_guides.py, stopping if it fails."""
    result = subprocess.run(command, capture_output=True, text=True)
    if result.returncode != 0:
        raise SystemExit("Rendering the guides failed:\n" + result.stdout[-2000:]
                         + result.stderr[-2000:])


guide_keys = {}
# The key of the guides the picture being fitted was painted over, while one is (see painted_on)
painted_key = None


def guide_key(config):
    """A hash of what guides are rendered from: the mannequin, its seam rings, render_guides.py
    and the stand-ins of test_extensions.py, worked out once per change of their files' times;
    while a picture is being fitted, the key of the guides it was painted over instead."""
    if painted_key is not None:
        return painted_key
    mannequin = pathlib.Path(config["mannequin"])
    sources = [mannequin.with_suffix(".blend"), mannequin.parent / (SEAMS % GUIDE_VARIANT),
               TOOLS / "blender" / "render_guides.py", TOOLS / "blender" / "stand_ins.py",
               TOOLS.parent / "blender" / "test_extensions.py"]
    sources = [p for p in sources if p.exists()]
    stamp = tuple((str(p), p.stat().st_mtime_ns, p.stat().st_size) for p in sources)
    if stamp not in guide_keys:
        digest = hashlib.sha256()
        for source in sources:
            digest.update(source.name.encode("utf8"))
            digest.update(source.read_bytes())
        guide_keys[stamp] = digest.hexdigest()[:GUIDE_KEY_DIGITS]
    return guide_keys[stamp]


@contextlib.contextmanager
def painted_on(batch, brief):
    """Fit a brief's picture with the guides it was painted over (see PAINTED_GUIDES)."""
    global painted_key
    number = fit_number(brief)
    record = batch.folder / brief["id"] / "images" / PAINTED_GUIDES
    keys = json.loads(record.read_text(encoding="utf8")) if record.exists() else {}
    painted_key = keys.get(str(number), LEGACY_GUIDES) if number is not None else None
    try:
        yield
    finally:
        painted_key = None


def chain_guides(config, part, rule):
    """The folder of guides for a part on an extension chain, rendered the first time: a plain
    stand-in along the chain at rest, made the part's length, alone, seen from the rule's "view"
    and turned by its "roll", framed with FRAME_PAD to spare."""
    view, roll = rule.get("view", "front"), rule.get("roll", 0)
    name = "%s_chain_%s_%s_x%.2f%s" % (GUIDE_VARIANT, re.sub(r"[^a-z0-9]+", "_", part["chain"]
                                                              .lower()),
                                      view, part["scale"], "_roll%g" % roll if roll else "")
    folder = pathlib.Path(config["work"]) / "guides" / guide_key(config) / name
    source = folder / "guide.json"
    if source.exists():
        return folder
    # A first render, unframed, finds where the stand-in is
    body = pathlib.Path(config["mannequin"]).with_suffix(".blend")
    common = [config["blender"], *BLENDER_FLAGS, "--python",
              str(TOOLS / "blender" / "render_guides.py"), "--", "--body", str(body),
              "--chain", part["chain"], "--chain-scale", "%.4f" % part["scale"], "--view", view]
    scout = folder / "scout"
    fresh(scout, ["guide.json"])
    render(common + ["--out", str(scout), "--size", "256"])
    # Joined, since a frame starting with a minus would read as an option
    render(common + ["--out", str(folder), "--size", str(SDXL_SIZE),
                     "--frame=%.4f,%.4f,%.4f" % chain_frame(scout, roll)]
           + (["--roll", str(roll)] if roll else []))
    if not source.exists():
        raise SystemExit("Rendering the guides wrote no " + str(source))
    return folder


def chain_frame(scout, roll):
    """A view framed on a stand-in from its unframed render: the square around it, turned roll
    degrees, with FRAME_PAD to spare. Gives its middle (along the view's right, z) and size."""
    from PIL import Image
    import numpy as np
    guide = json.loads((scout / "guide.json").read_text(encoding="utf8"))
    return square_frame(guide, np.asarray(Image.open(scout / "slots.png").getchannel("R")) > 0,
                        roll)


def bare_ends(layer):
    """The head, hands and feet a layer leaves bare, which its collar, sleeves and legs must stop
    short of."""
    return [slot for slot in BARE_SLOTS if slot not in layer["covers"]]


def leg_gap(folder, guide):
    """The gap between the mannequin's legs below the crotch in its front render, as a boolean
    array of its pixels: in each row, what lies between one leg and the other. Growing a mask
    or closing gaps bridges it, and the image then draws legs joined down to the knees."""
    from PIL import Image
    import numpy as np
    slots = np.asarray(Image.open(folder / "slots.png").getchannel("R"))
    legs = [np.isin(slots, [guide["slots"].index(s) + 1 for s in leg if s in guide["slots"]])
            for leg in LEG_SLOTS]
    gap = np.zeros(slots.shape, dtype=bool)
    columns = np.arange(slots.shape[1])
    either = legs[0] | legs[1]
    for row in range(slots.shape[0]):
        a, b = (np.flatnonzero(leg[row]) for leg in legs)
        if not len(a) or not len(b):
            continue
        # Between the legs' middles, wherever neither is drawn: a stray pixel of one leg's slot
        # at the other's edge would hide the gap if it went from one's edge to the other's
        low, high = sorted((np.median(a), np.median(b)))
        gap[row] = (columns > low) & (columns < high) & ~either[row]
    return gap


def behind_hands(painted, folder, guide):
    """The pixels of the guide's hands a hanging garment's cloth runs on behind, as a boolean
    array: in the A pose the hands hang in front of a robe's sides, and their bare skin read as
    holes in it, which the hole fill missed, the fingers reaching past the robe's outline. A
    hand pixel counts if, in its column, the nearest pixels above and below the hand are both
    painted."""
    from PIL import Image
    import numpy as np
    slots = np.asarray(Image.open(folder / "slots.png").getchannel("R"))
    hands = np.isin(slots, [guide["slots"].index(s) + 1 for s in HAND_SLOTS
                            if s in guide["slots"]])
    behind = np.zeros(painted.shape, dtype=bool)
    for column in np.flatnonzero(hands.any(0)):
        rows = hands[:, column]
        edges = np.flatnonzero(np.diff(np.concatenate([[0], rows.astype(np.int8), [0]])))
        for start, end in zip(edges[::2], edges[1::2]):
            if (start > 0 and end < len(rows) and painted[start - 1, column]
                    and painted[end, column]):
                behind[start:end, column] = True
    return behind


def bare_legs_below(painted, folder, guide):
    """The rows of a hanging garment's painted area below its hem, as a boolean array of its
    pixels: the image paints the bare legs it draws under a skirt too, which kept them as leg
    shaped strips. Cloth hangs across the gap between the legs, which bare legs leave empty
    but for strays, so the hem is the lowest row whose gap is at least HEM_GAP_SHARE painted;
    below it the paint is the legs'. Nothing is dropped if the legs never part."""
    from PIL import Image
    import numpy as np
    slots = np.asarray(Image.open(folder / "slots.png").getchannel("R"))
    legs = [np.isin(slots, [guide["slots"].index(s) + 1 for s in leg if s in guide["slots"]])
            for leg in LEG_SLOTS]
    hem = None
    for row in range(painted.shape[0]):
        spans = [np.flatnonzero(leg[row]) for leg in legs]
        if not all(len(span) for span in spans):
            continue
        (_, inner), (other, _) = sorted((span.min(), span.max()) for span in spans)
        if other <= inner + 1:
            continue
        if hem is None or painted[row, inner + 1:other].mean() >= HEM_GAP_SHARE:
            hem = row
    below = np.zeros(painted.shape, dtype=bool)
    if hem is not None:
        below[hem + 1:] = True
    return below


def beyond_seams(config, folder, guide, part):
    """What lies beyond a body part's outer seams in the guide's render, as a boolean array of its
    pixels: for each seam, the half of the image on the far side of its ring's line from the
    part's slot there. The rings are loops in Blender space, nearly flat, so each is seen from the
    front as a line: the one through its middle along its plane, whose normal is the direction
    the loop spreads least in."""
    from PIL import Image
    import numpy as np
    if guide.get("from", "front") != "front":
        raise SystemExit("Seam lines are only worked out on guides seen from the front")
    rings = json.loads((pathlib.Path(config["mannequin"]).parent / (SEAMS % GUIDE_VARIANT))
                       .read_text(encoding="utf8"))["seams"]
    size, view, middle = guide["size"], guide["view"], guide["middleHeight"]
    slots = np.asarray(Image.open(folder / "slots.png").getchannel("R"))
    rows, columns = np.mgrid[0:slots.shape[0], 0:slots.shape[1]]
    # Pixel centers in Blender's x and z, after guide.json's "pixel"
    across = ((columns + 0.5) / size - 0.5) * view
    up = (0.5 - (rows + 0.5) / size) * view
    roll = np.radians(guide.get("roll", 0.0))
    x = guide.get("middleX", 0.0) + across * np.cos(roll) + up * np.sin(roll)
    z = middle - across * np.sin(roll) + up * np.cos(roll)
    beyond = np.zeros(slots.shape, dtype=bool)
    plan = load_json_with_comments(PLAN)
    for seam in part["seams"]:
        if seam not in rings:
            raise SystemExit("The mannequin has no ring for the seam " + seam)
        ring = np.array(rings[seam], dtype=float)
        # Turned as the guide shows the slots (render_guides.py's --show)
        turn = np.array(guide.get("turn") or np.eye(4), dtype=float)
        ring = ring @ turn[:3, :3].T + turn[:3, 3]
        center = ring.mean(0)
        normal = np.linalg.svd(ring - center)[2][2]
        line = np.array([normal[0], normal[2]])
        # A guide that turns the slots shows only them, so nothing beyond a seam is drawn to
        # leave out; a ring seen more face on than SEAM_EDGE_ON lies over the part, not at its
        # edge, and its line cut a foot shown from the sole off across the middle
        if guide.get("turn") and np.linalg.norm(line) < SEAM_EDGE_ON:
            continue
        if np.linalg.norm(line) < 0.1:
            raise SystemExit("The ring of %s faces the camera, so it has no line to stop at"
                             % seam)
        line /= np.linalg.norm(line)
        side = (x - center[0]) * line[0] + (z - center[2]) * line[1]
        slot = next(s["id"] for s in plan["slots"]
                    if s["id"] in part["covers"] and seam in s["seams"])
        own = slots == guide["slots"].index(slot) + 1
        beyond |= (side < 0) if side[own].mean() > 0 else (side > 0)
    return beyond


def guide_inputs(config, layer, rule):
    """The images that paint a layer's clothing or a body part, in ComfyUI's input folder: the
    mannequin's render, its depth, and a mask of where it may paint. Gives their names there."""
    from PIL import Image, ImageChops, ImageFilter
    folder = guides(config, layer, rule.get("view", "front"))
    guide = json.loads((folder / "guide.json").read_text(encoding="utf8"))
    inputs = pathlib.Path(config["comfy"]) / "input"
    names = {}
    for kind in ("gray", GUIDE_MAP):
        names[kind] = "partgen_guide_%s_%s.png" % (folder.name, kind)
        Image.open(folder / (kind + ".png")).convert("RGB").save(inputs / names[kind])
    # The slots the layer covers, grown outward, then drawn down for clothing that hangs
    covered = {guide["slots"].index(slot) + 1 for slot in layer["covers"]}
    slots = Image.open(folder / "slots.png").getchannel("R")
    mask = slots.point(lambda v: 255 if v in covered else 0)
    for _ in range(rule["maskGrow"] // 4):
        mask = mask.filter(ImageFilter.MaxFilter(9))
    hang = mask
    for step in range(rule.get("maskDown", 0) // 8):
        hang = ImageChops.lighter(hang, ImageChops.offset(mask, 0, (step + 1) * 8))
    # Growing never reaches the head, hands or feet unless the layer covers them; repainted,
    # they would differ from the render and be taken for clothing. A body part leaves all the
    # rest of the body alone
    kept_bare = {guide["slots"].index(slot) + 1 for slot in layer.get("keepsOut", BARE_SLOTS)
                 if slot in guide["slots"] and slot not in layer["covers"]}
    bare = slots.point(lambda v: 255 if v in kept_bare else 0)
    hang = ImageChops.subtract(hang, bare)
    # Nor does it reach past its outer seams, so the body it joins there stays the mannequin's
    if layer.get("seams"):
        beyond = beyond_seams(config, folder, guide, layer)
        hang = ImageChops.subtract(hang, Image.fromarray(beyond.astype("uint8") * 255))
    if rule.get("legGap"):
        gap = Image.fromarray(leg_gap(folder, guide).astype("uint8") * 255)
        hang = ImageChops.subtract(hang, gap)
    names["mask"] = "partgen_mask_%s_%s.png" % (folder.name, layer["id"])
    hang.convert("RGB").save(inputs / names["mask"])
    return names


def chain_input(config, part, rule):
    """The depth of a chain part's stand-in, in ComfyUI's input folder. Gives its name there."""
    from PIL import Image
    folder = chain_guides(config, part, rule)
    name = "partgen_guide_%s_%s.png" % (folder.name, GUIDE_MAP)
    Image.open(folder / (GUIDE_MAP + ".png")).convert("RGB").save(
        pathlib.Path(config["comfy"]) / "input" / name)
    return name


def painted_holes(painted):
    """How much of a painted area, closed over gaps up to PAINT_HOLES_CLOSE pixels wide, is left
    unpainted, as a share."""
    from PIL import Image, ImageFilter
    import numpy as np
    small = Image.fromarray(painted.astype(np.uint8) * 255)
    small = small.resize((small.width // PAINT_HOLES_SCALE, small.height // PAINT_HOLES_SCALE))
    width = PAINT_HOLES_CLOSE // PAINT_HOLES_SCALE | 1
    closed = small.filter(ImageFilter.MaxFilter(width)).filter(ImageFilter.MinFilter(width))
    inside = np.asarray(closed) > 127
    return float((inside & ~(np.asarray(small) > 127)).sum() / max(inside.sum(), 1))


def less_bare_neck(whole, image, gray):
    """A head's area in a bust's picture, less the bare mannequin's neck the picture left running
    up into it from the body, like a lizard's gray nape between its green jaws: skin about as gray
    and as light as the render, joined to the area's bottom edge. A head that is mostly like that
    itself, a gray wolf's, keeps it all."""
    import numpy as np
    shown = whole & (np.sqrt(((image - 255) ** 2).sum(-1)) > PAINTED)
    bare = shown & (image.max(-1) - image.min(-1) < BARE_CHROMA) \
        & (np.abs(image.mean(-1) - gray.mean(-1)) < BARE_LIGHTNESS)
    if bare.sum() > BARE_MOST * max(shown.sum(), 1):
        return whole
    neck = bare.copy()
    neck[:-1] &= ~whole[1:]
    while True:
        more = neck.copy()
        more[1:] |= neck[:-1]
        more[:-1] |= neck[1:]
        more[:, 1:] |= neck[:, :-1]
        more[:, :-1] |= neck[:, 1:]
        more &= bare
        if (more == neck).all():
            return whole & ~neck
        neck = more


def repainted(image, gray):
    """Where a picture was painted over the mannequin's gray render, both as float arrays. Gives
    the painted pixels and those of the bare mannequin, as boolean arrays, and whether the garment
    is colored.

    Mannequin skin the image repainted stays the mannequin's gray, if shaded differently. A
    colored garment leaves out everything nearly gray; a gray, white or black one only what is
    also about as light as the render, since its own color is nearly gray too."""
    import numpy as np
    distance = np.sqrt(((image - gray) ** 2).sum(-1))
    chroma = image.max(-1) - image.min(-1)
    garment = distance > GARMENT_SURE
    colored = garment.any() and np.median(chroma[garment]) >= COLORED
    bare = chroma < BARE_CHROMA
    if not colored:
        bare &= np.abs(image.mean(-1) - gray.mean(-1)) < BARE_LIGHTNESS
    differs = distance > PAINTED
    if colored:
        # The mannequin is gray, so color is the garment's even where it is shaded about as
        # dark as the render there, like a tan leg's inner side
        differs |= ~bare
    return differs & ~bare, bare, colored


def thin_gray(painted, bare):
    """Which of the pixels taken for the bare mannequin are too narrow to be its skin and lie well
    inside the garment's painted area, for a garment with thin silver or gray detail of its own,
    like runes on a hem (a rule or brief fit's "thinGray"). The skin at a slit is narrow too, so
    other garments don't take it."""
    from PIL import Image, ImageFilter
    import numpy as np
    inner = Image.fromarray(painted.astype(np.uint8) * 255).filter(ImageFilter.MinFilter(5))
    wide = Image.fromarray(bare.astype(np.uint8) * 255).filter(ImageFilter.MinFilter(BARE_OPEN))
    # Grown back a little further than it was shrunk, so a wide region's rounded corners stay skin
    wide = wide.filter(ImageFilter.MaxFilter(BARE_OPEN + 4))
    return (np.asarray(inner) > 127) & ~(np.asarray(wide) > 127)


def painted_area(config, brief, out):
    """Where the brief's picked image was painted, as a mask the guide's size: the pixels that
    differ from the mannequin's render, inside the layer's mask, with gaps closed, holes filled
    (a garment shaded like the mannequin's skin leaves some) and crumbs dropped. A rule or brief fit
    with "wholeMask" takes the layer's whole mask instead, for skin-tight garments shaded like
    the mannequin's skin, like gray chainmail. Gives its path, or None for clothing whose painted area
    is more than PAINT_HOLES_MOST holes, which can't be built from it."""
    from PIL import Image, ImageDraw, ImageFilter
    import numpy as np
    layer, rule = rule_of(brief)
    allowed = paint_mask(config, out.parent, brief, fit_number(brief))
    if rule.get("wholeMask"):
        whole = np.asarray(Image.open(allowed).convert("L")) > 127
        if rule.get("legGap"):
            guide = json.loads((guides(config, layer) / "guide.json").read_text(encoding="utf8"))
            whole &= ~leg_gap(guides(config, layer), guide)
        path = out / "painted.png"
        painted = whole
        if brief["kind"] == "body":
            gray, image = (np.asarray(Image.open(p).convert("RGB"), dtype=float) for p in (
                guides(config, layer) / "gray.png", fit_image(out.parent, brief)))
            painted = less_bare_neck(whole, image, gray)
        Image.fromarray(painted.astype(np.uint8) * 255).save(path)
        Image.fromarray(whole.astype(np.uint8) * 255).save(out / "painted_back.png")
        # Colors from the whole mask, not one left from another way of painting
        (out / COLORED_MASK).unlink(missing_ok=True)
        return path
    gray = np.asarray(Image.open(guides(config, layer) / "gray.png").convert("RGB"),
                      dtype=float)
    folder = out.parent
    image = np.asarray(Image.open(fit_image(folder, brief)).convert("RGB"), dtype=float)
    differs, bare, colored = repainted(image, gray)
    differs &= np.asarray(Image.open(allowed).convert("L")) > 127
    mask = Image.fromarray(differs.astype(np.uint8) * 255).filter(ImageFilter.MedianFilter(5))
    mask = mask.filter(ImageFilter.MaxFilter(PAINT_CLOSE))
    mask = mask.filter(ImageFilter.MinFilter(PAINT_CLOSE))
    # Closing bridges the gap between the legs again
    gap = None
    if rule.get("legGap"):
        guide = json.loads((guides(config, layer) / "guide.json").read_text(encoding="utf8"))
        gap = leg_gap(guides(config, layer), guide)
        mask = Image.fromarray(np.where(gap, 0, np.asarray(mask)).astype(np.uint8))
    # Whatever a flood from the corner can't reach is inside the garment
    flood = mask.copy()
    ImageDraw.floodfill(flood, (0, 0), 128)
    mask = np.where(np.asarray(flood) == 128, 0, 255).astype(np.uint8)
    # Label the pieces by flooding each in turn, then keep the big ones
    # A copy: flood fills don't write into an image sharing the array's memory
    pieces = Image.fromarray(mask).copy()
    sizes = {}
    label = 1
    while True:
        left = np.argwhere(np.asarray(pieces) == 255)
        if not len(left) or label >= 255:
            break
        ImageDraw.floodfill(pieces, (int(left[0][1]), int(left[0][0])), label)
        sizes[label] = int((np.asarray(pieces) == label).sum())
        label += 1
    biggest = max(sizes.values(), default=0)
    keep = [k for k, size in sizes.items() if size >= biggest * PAINT_CRUMB]
    painted = np.isin(np.asarray(pieces), keep)
    if rule.get("hangs"):
        guide = json.loads((guides(config, layer) / "guide.json").read_text(encoding="utf8"))
        painted &= ~bare_legs_below(painted, guides(config, layer), guide)
    # Closing gaps and filling holes fills in mannequin skin a garment frames, like the neck in a
    # shirt's open collar, which a garment built from the skin then kept, ragged. The mannequin
    # is neutral gray, and even an off-white garment has some color, so neutral regions wider
    # than BARE_OPEN pixels come out again
    # A gray, white or black garment is neutral too, so for one only what is also about as light
    # as the render there counts: re-opening every neutral region cut a gray chainmail shirt's
    # torso full of holes, and the shirt built from the skin came out in scattered pieces
    neutral = image.max(-1) - image.min(-1) < NEUTRAL_CHROMA
    if not colored:
        neutral &= np.abs(image.mean(-1) - gray.mean(-1)) < BARE_LIGHTNESS
    neutral = Image.fromarray(neutral.astype(np.uint8) * 255)
    neutral = neutral.filter(ImageFilter.MinFilter(BARE_OPEN))
    neutral = neutral.filter(ImageFilter.MaxFilter(BARE_OPEN))
    painted &= ~(np.asarray(neutral) > 127)
    if rule.get("hangs"):
        # After the bare skin comes out again, which the hands are
        painted |= behind_hands(painted, guides(config, layer), guide)
    path = out / "painted.png"
    Image.fromarray(painted.astype(np.uint8) * 255).save(path)
    # What of it the garment's colors come from (see bake_layer.py's --colored): not the bare
    # mannequin, nor the soft edge round it. The hands in front of a robe count as painted, and
    # the skin at a slit's edges falls inside the outline: their gray came out on the robe's
    # cuffs and down its slit
    bare = bare & ~thin_gray(painted, bare) if rule.get("thinGray") else bare
    skin = Image.fromarray(bare.astype(np.uint8) * 255).filter(ImageFilter.MaxFilter(BARE_EDGE))
    Image.fromarray((painted & ~(np.asarray(skin) > 127)).astype(np.uint8) * 255).save(
        out / COLORED_MASK)
    holes = painted_holes(painted)
    if brief["kind"] == "layer" and holes > PAINT_HOLES_MOST:
        print("%s's painted area is %d%% holes, too many to build it from: its picture may be"
              " shaded like the bare mannequin. Pick another image, or for a skin-tight garment"
              " give the brief \"fit\": {\"wholeMask\": true}; see %s"
              % (brief["id"], round(holes * 100), path))
        return None
    # A garment's back is whole where its front is open, like a jacket's neckline: gaps are
    # closed further for what faces away from the camera
    back = Image.open(path).filter(ImageFilter.MaxFilter(BACK_CLOSE))
    back = back.filter(ImageFilter.MinFilter(BACK_CLOSE))
    if gap is not None:
        back = Image.fromarray(np.where(gap, 0, np.asarray(back)).astype(np.uint8))
    back.save(out / "painted_back.png")
    return path


def back_area(config, brief, out, picture):
    """Where a back picture (the mannequin's back render with the garment painted on, see
    backs.py) shows the garment, as painted_area finds it on the front: pixels that
    differ from the render and aren't the bare gray mannequin, with gaps closed. Only within reach
    of where the front was painted, seen from behind (painted_back.png turned round), so a back
    picture that dressed more of the mannequin than the front does adds nothing. Writes the
    picture (BACK_PICTURE), BACK_PAINTED and BACK_COLORED in out, at the back guide's size, and
    gives their paths."""
    from PIL import Image, ImageFilter
    import numpy as np
    layer, rule = rule_of(brief)
    gray = np.asarray(Image.open(guides(config, layer, "back") / "gray.png").convert("RGB"),
                      dtype=float)
    image = Image.open(picture).convert("RGB")
    if image.size != (gray.shape[1], gray.shape[0]):
        image = image.resize((gray.shape[1], gray.shape[0]), Image.LANCZOS)
    image.save(out / BACK_PICTURE)
    image = np.asarray(image, dtype=float)
    if brief["kind"] == "body":
        # A body part pictured on its own is all that isn't the white background, however gray
        # (a paw's black pads), within reach of the front's outline turned round
        part = np.sqrt(((image - 255) ** 2).sum(-1)) > PAINTED
        front = Image.open(out / "painted_back.png").convert("L").transpose(
            Image.Transpose.FLIP_LEFT_RIGHT).resize((gray.shape[1], gray.shape[0]))
        reach = np.asarray(front.filter(ImageFilter.MaxFilter(BACK_REACH))) > 127
        # A bust's head may be as white as the background, like an eagle's, which its cut-out
        # tells apart when it is baked
        part = less_bare_neck(reach, image, gray) if rule.get("wholeMask") else part & reach
        mask = Image.fromarray(part.astype(np.uint8) * 255).filter(ImageFilter.MedianFilter(5))
        for name in (BACK_PAINTED, BACK_COLORED):
            mask.save(out / name)
        return out / BACK_PICTURE, out / BACK_PAINTED, out / BACK_COLORED
    differs, bare, _ = repainted(image, gray)
    # The front's painted area seen from behind: the back camera's columns run the other way
    front = Image.open(out / "painted_back.png").convert("L").transpose(
        Image.Transpose.FLIP_LEFT_RIGHT).resize((gray.shape[1], gray.shape[0]))
    differs &= np.asarray(front.filter(ImageFilter.MaxFilter(BACK_REACH))) > 127
    mask = Image.fromarray(differs.astype(np.uint8) * 255).filter(ImageFilter.MedianFilter(5))
    mask = mask.filter(ImageFilter.MaxFilter(PAINT_CLOSE)).filter(ImageFilter.MinFilter(PAINT_CLOSE))
    painted = np.asarray(mask) > 127
    bare = bare & ~thin_gray(painted, bare) if rule.get("thinGray") else bare
    skin = Image.fromarray(bare.astype(np.uint8) * 255).filter(ImageFilter.MaxFilter(BARE_EDGE))
    Image.fromarray(painted.astype(np.uint8) * 255).save(out / BACK_PAINTED)
    Image.fromarray((painted & ~(np.asarray(skin) > 127)).astype(np.uint8) * 255).save(
        out / BACK_COLORED)
    return out / BACK_PICTURE, out / BACK_PAINTED, out / BACK_COLORED


def paint_mask(config, folder, brief, number):
    """The mask the brief's picture number was painted inside: the one kept with it, or for a
    picture painted before masks were kept, or none given, the layer's mask by today's rules."""
    kept = folder / "images" / MASKS / ("%d.png" % number) if number is not None else None
    if kept is not None and kept.exists():
        return kept
    layer, rule = rule_of(brief)
    return pathlib.Path(config["comfy"]) / "input" / guide_inputs(config, layer, rule)["mask"]


def zoom_boxes(config, batch):
    """Where each clothing and body brief's images were painted, so the review page can show
    just that: the box around its mask, with REVIEW_MARGIN around it, as shares of the image
    (left, top, right, bottom). Accessories fill their images already."""
    from PIL import Image
    import numpy as np
    boxes = {}
    for brief in batch.load()["briefs"]:
        # Armor is pictured on its own, filling its images as accessories do
        if brief["kind"] not in ("layer", "body") or is_armor(brief):
            continue
        try:
            number = brief["review"]["pick"]
            if number is None and brief["images"]:
                number = brief["images"][0]
            mask = paint_mask(config, batch.folder / brief["id"], brief, number)
        except SystemExit as error:
            print("No zoom for %s: %s" % (brief["id"], error))
            continue
        painted = np.asarray(Image.open(mask).convert("L")) > 127
        if not painted.any():
            continue
        rows, columns = np.flatnonzero(painted.any(1)), np.flatnonzero(painted.any(0))
        height, width = painted.shape
        top, bottom = rows[0] / height, (rows[-1] + 1) / height
        left, right = columns[0] / width, (columns[-1] + 1) / width
        # Square, so every brief's images are the same shape
        side = min(1.0, max(bottom - top, right - left) * (1 + 2 * REVIEW_MARGIN))
        middle_x, middle_y = (left + right) / 2, (top + bottom) / 2
        left = min(max(middle_x - side / 2, 0.0), 1.0 - side)
        top = min(max(middle_y - side / 2, 0.0), 1.0 - side)
        boxes[brief["id"]] = [round(left, 4), round(top, 4), round(left + side, 4),
                              round(top + side, 4)]
    return boxes
