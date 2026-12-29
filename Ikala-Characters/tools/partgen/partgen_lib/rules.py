"""The rule files (sockets, layers, armor, body parts, extensions) and what they say for a brief."""
import difflib
import json
import pathlib
import re



TOOLS = pathlib.Path(__file__).resolve().parent.parent
PLAN = TOOLS.parent.parent / "src/main/resources/characters/ikala/bodyPlan/biped.json"
RIG = PLAN.parent.parent / "rig/biped.json"
SLIDERS = PLAN.parent.parent / "slider/biped.json"
# The keys a brief may have, and those a rule in a rule file, or a brief's "fit", may have (any
# rule file's, as many are shared; see check_rules). A key outside them is a typo, like "hang" for
# "hangs", which was ignored without a word
BRIEF_KEYS = frozenset((
    "armor", "chain", "channels", "description", "fit", "fitsOver", "fx", "hides", "id", "kind", "layer",
    "layers", "length", "locks", "material", "oneSide", "replaces", "seams", "size", "sketch",
    "sketchEnd", "sketchStrength", "slots", "socket", "source", "tags", "unclothed"))
BRIEF_KINDS = ("accessory", "layer", "body", "extension")
# The material templates a brief's "material" may name, by that name; a part is "standard" unless
# its brief says otherwise. Fur parts are drawn as their mesh's own surface (see "Fur is the mesh's
# own surface" in docs/design/Generated Parts.md)
MATERIAL_TEMPLATES = {"standard": "ikala:mat/standard", "fur": "ikala:mat/fur"}
# The palette channels a part's tint groups may take (see Palette in the plugin)
PALETTE_CHANNELS = ("skin", "eyes", "hair", "primary", "secondary", "tertiary", "accent")
RULE_FILES = ("layers.json", "bodyparts.json", "armor.json", "sockets.json", "extensions.json")
RULE_KEYS = frozenset((
    "allow", "anchor", "behind", "bend", "beyond", "bone", "bothSides", "bottomAbove",
    "bottomBelow", "bottomOffset", "bySocket", "cavityClearance", "clear", "clearance", "contact",
    "covers", "cuffs", "cut", "darkInside", "eyesAt", "faces", "fills", "fit", "flap", "flare",
    "floorLeast", "floorWhole", "forms", "gap", "guideEnd", "guideStrength", "hangs", "hides",
    "insideMost", "isolated", "keepPaint", "keepShapes", "keepThin", "layer", "legGap", "length",
    "line", "locks", "maskDown", "maskGrow", "maxSize", "maxWidth", "metal", "negative", "offset",
    "onePiece", "open", "openEnd", "order", "palette", "piece", "prompt", "reach", "reinLeast",
    "replaces", "roll", "root", "scale", "shell", "show", "showingMost", "side", "size", "slots",
    "socket", "standIn", "stretch", "template", "texture", "thinGray", "tintSmallest", "tintSplit",
    "topClearance", "triangles", "turn", "up", "view", "voxel", "wholeMask", "wrap"))
# The prompt for an outfit filling several layers, like a bodysuit
OUTFIT_PROMPT = "wearing only {description}"
# The side body parts are generated on, as their slot names end; the other side is its mirror
BODY_SIDE = ".L"


def load_json_with_comments(path):
    """Read JSON whose lines may start with // comments, like the definitions."""
    text = path.read_text(encoding="utf8")
    return json.loads(re.sub(r"(?m)^\s*//.*$", "", text))


def socket_of(brief):
    """The brief's socket in the body plan, and its type's fitting rule."""
    plan = load_json_with_comments(PLAN)
    socket = next((s for s in plan["sockets"] if s["id"] == brief["socket"]), None)
    if socket is None:
        raise SystemExit("The biped has no socket " + brief["socket"])
    rules = json.loads((TOOLS / "sockets.json").read_text(encoding="utf8"))
    if socket["type"] not in rules:
        raise SystemExit("No fitting rule for the socket type " + socket["type"] + " yet")
    rule = dict(rules[socket["type"]])
    # A rule can differ for one socket of its type, like a pouch at the back of the belt
    rule.update(rule.pop("bySocket", {}).get(socket["id"], {}))
    return socket, rule


def layers_of(brief):
    """The layer ids a brief fills: its "layer", or its "layers" for an outfit like a bodysuit
    that fills several at once, listed under the first."""
    ids = brief.get("layers") or [brief.get("layer")]
    if not ids or None in ids:
        raise SystemExit("A layer brief names its \"layer\", or \"layers\": " + brief["id"])
    return ids


def layer_of(brief):
    """Where the brief's clothing goes, as one layer covering every body slot its layers cover,
    and its rule from layers.json. An outfit filling several layers takes the first one's rule,
    with the most room any of them gives, their triangle budgets together, and a prompt that
    doesn't ask for any part of the body it covers to be bare."""
    plan = load_json_with_comments(PLAN)
    rules = json.loads((TOOLS / "layers.json").read_text(encoding="utf8"))
    found = []
    for layer_id in layers_of(brief):
        layer = next((l for l in plan["layers"] if l["id"] == layer_id), None)
        if layer is None:
            raise SystemExit("The biped has no layer %s" % layer_id)
        if layer_id not in rules:
            raise SystemExit("No rule for the layer " + layer_id + " yet")
        found.append((layer, rules[layer_id]))
    if len(found) == 1:
        layer, rule = found[0]
        return layer, dict(rule, **brief.get("fit", {}))
    covers = []
    for layer, _ in found:
        covers += [slot for slot in layer.get("covers", []) if slot not in covers]
    outfit = {"id": "+".join(layer["id"] for layer, _ in found), "covers": covers}
    rule = dict(found[0][1])
    rule["prompt"] = OUTFIT_PROMPT
    # An outfit runs across the lines its layers would stop at
    rule.pop("cut", None)
    for key in ("maskGrow", "maskDown", "gap"):
        rule[key] = max(r.get(key, 0) for _, r in found)
    # The weakest guide, so a robe's skirt isn't drawn into the legs, and every layer's negative
    for key in ("guideStrength", "guideEnd"):
        rule[key] = min(r[key] for _, r in found)
    negatives = [r["negative"] for _, r in found if r.get("negative")]
    rule.pop("negative", None)
    if negatives:
        rule["negative"] = ", ".join(negatives)
    rule["legGap"] = any(r.get("legGap", False) for _, r in found)
    # A robe hangs below the waist as its skirt does
    rule["hangs"] = any(r.get("hangs", False) for _, r in found)
    # It is built from the mannequin's skin only if every layer it stands for is, so a robe
    # hangs free below the waist as a skirt does; flaps and cuffs are folded only on a shell
    if not all(r.get("shell", False) for _, r in found):
        for key in ("shell", "flap", "cuffs"):
            rule.pop(key, None)
    # A skirt's looser pose limits are for one on its own: an outfit's top half, which hardly
    # goes into the body, brings its share down
    for key in ("showingMost", "insideMost"):
        rule.pop(key, None)
    # An outfit stays within a reach only if every layer it stands for does
    rule.pop("reach", None)
    if all("reach" in r for _, r in found):
        rule["reach"] = max(r["reach"] for _, r in found)
    rule["triangles"] = sum(r["triangles"] for _, r in found)
    return outfit, dict(rule, **brief.get("fit", {}))


def armor_rules():
    """armor.json's rules by name."""
    rules = json.loads((TOOLS / "armor.json").read_text(encoding="utf8"))
    rules.pop("_comment", None)
    return rules


def replacing_armor_of(brief, rules):
    """Where a body brief's armor goes, for a piece that replaces a body part (gloves, boots):
    its rule names the slots it \"fills\" and \"covers\", without the side, the \"order\" it stacks
    at among the layers over the covered slots, and the seams it leaves \"open\", hidden under it.
    It is briefed on the left; the right is its mirror. Gives the part's place and its rule."""
    name = brief["armor"]
    if name not in rules or "fills" not in rules[name]:
        raise SystemExit("%s names the armor rule %s, which armor.json has no body rule for"
                         % (brief["id"], name))
    rule = dict(rules[name])
    rule.update(brief.get("fit", {}))
    plan = load_json_with_comments(PLAN)
    known = {s["id"] for s in plan["slots"]}
    # Seams on the middle line, like the neck, keep their names; the others are the left's
    seams = {seam for s in plan["slots"] for seam in s.get("seams", [])}
    covers = [s if s in known else s + BODY_SIDE for s in rule["slots"]]
    fills = [s if s in known else s + BODY_SIDE for s in rule["fills"]]
    covered = [s if s in known else s + BODY_SIDE for s in rule.get("covers", [])]
    # The place the parts are written under: the first slot they fill, with its side
    layer = {"id": fills[0], "covers": covered, "order": rule.get("order", 0)}
    part = {"id": "armor_" + brief["id"], "layer": layer, "group": "armor_" + name,
            "covers": covers, "keepsOut": [s for s in known if s not in covers],
            "isolated": rule["fit"] == "limb", "roll": rule.get("roll", 0),
            "body": {"fills": fills, "covers": covered,
                     "open": [s if s in seams else s + BODY_SIDE
                              for s in rule.get("open", [])]}}
    return part, rule


def side_of(name, side):
    """A slot or seam name moved to the side a sided place is on, like hand.L to hand.R."""
    return other_side(name) if side != BODY_SIDE and name.endswith(BODY_SIDE) else name


def armor_of(brief):
    """Where an armor brief's piece goes and its rule from armor.json, or None if it isn't armor:
    a body brief naming an \"armor\" rule replaces a body part (see replacing_armor_of); a layer
    brief is armor when it names a rule for its layer (one with a \"layer\", like closedHelm's for
    the helmet layer) or its layer has a rule, else it is clothing (see layer_of). A rule fitting
    on a socket's surface starts from sockets.json's rule for the socket's type. Its "slots",
    named without the side, are the left side's: armor on one side is briefed on the left, and the
    right is its mirror."""
    rules = armor_rules()
    named = brief.get("armor")
    if named and "layer" not in rules.get(named, {}):
        return replacing_armor_of(brief, rules)
    if brief["kind"] != "layer":
        return None
    ids = layers_of(brief)
    if named:
        # A rule of its own for a layer, like a closed helmet's in the helmet layer
        if ids != [rules[named]["layer"]]:
            raise SystemExit("%s names the armor rule %s, which is for the %s layer"
                             % (brief["id"], named, rules[named]["layer"]))
    elif len(ids) != 1 or (ids[0] not in rules and other_side(ids[0]) not in rules):
        return None
    layer_id = ids[0]
    if not named and layer_id not in rules:
        raise SystemExit("%s is in %s: armor on one side is briefed on the left, and the right "
                         "is mirrored from it, so brief %s instead"
                         % (brief["id"], layer_id, other_side(layer_id)))
    plan = load_json_with_comments(PLAN)
    layer = next((l for l in plan["layers"] if l["id"] == layer_id), None)
    if layer is None:
        raise SystemExit("The biped has no layer %s" % layer_id)
    rule = dict(rules[named or layer_id])
    rule.pop("layer", None)
    if rule["fit"] == "surface":
        socket = next((s for s in plan["sockets"] if s["id"] == rule["socket"]), None)
        if socket is None:
            raise SystemExit("The biped has no socket " + rule["socket"])
        base = json.loads((TOOLS / "sockets.json").read_text(encoding="utf8"))[socket["type"]]
        rule = dict(base, **rule)
        rule["bone"] = socket["bone"]
    rule.update(brief.get("fit", {}))
    known = {s["id"] for s in plan["slots"]}
    covers = [s if s in known else s + BODY_SIDE for s in rule["slots"]]
    part = {"id": "armor_" + brief["id"], "layer": layer, "group": "armor_" + layer_id,
            "covers": covers, "keepsOut": [s for s in known if s not in covers],
            "isolated": rule["fit"] == "limb", "roll": rule.get("roll", 0)}
    return part, rule


def outer_seams(slots):
    """The seams of the given body plan slots that only one of them has: where a part filling
    them meets the rest of the body."""
    seams = [seam for slot in slots for seam in slot["seams"]]
    return [seam for seam in dict.fromkeys(seams) if seams.count(seam) == 1]


def body_of(brief):
    """Where the brief's body part goes, as the slots it fills with the modes of its outer seams
    and the slots its images must leave alone, and its rule from bodyparts.json, picked by its
    slots' names without the side. Its "paired" says whether it is on the left, with a mirrored
    right side, or one part on the middle line, like a head."""
    plan = load_json_with_comments(PLAN)
    named = brief.get("slots")
    if not named or not isinstance(named, list):
        raise SystemExit("A body brief lists the body plan \"slots\" it fills: " + brief["id"])
    slots = []
    for slot_id in named:
        slot = next((s for s in plan["slots"] if s["id"] == slot_id), None)
        if slot is None:
            raise SystemExit("The biped has no slot %s (in %s); its slots are %s"
                             % (slot_id, brief["id"], ", ".join(s["id"] for s in plan["slots"])))
        if slot.get("mirrorOf") and not slot_id.endswith(BODY_SIDE):
            raise SystemExit("%s fills %s: body parts are generated on the left side only, and "
                             "the right side is mirrored from it through the slots' mirrorOf, so "
                             "brief %s instead" % (brief["id"], slot_id, slot["mirrorOf"]))
        if slot in slots:
            raise SystemExit("%s lists the slot %s twice" % (brief["id"], slot_id))
        slots.append(slot)
    # A part on the middle line, like a head, is one part; one on the left gets a mirrored right
    # side. A part can't be both, as a mirror of it would overlap it on the middle
    sided = [slot_id.endswith(BODY_SIDE) for slot_id in named]
    if any(sided) and not all(sided):
        raise SystemExit("%s fills slots on the left and on the middle line (%s); a body part is "
                         "one or the other" % (brief["id"], ", ".join(named)))
    # The slots must hang together, each reached from the first through seams they share
    joined = [slots[0]]
    for slot in joined:
        joined += [s for s in slots if s not in joined and set(s["seams"]) & set(slot["seams"])]
    if len(joined) < len(slots):
        raise SystemExit("The slots of %s aren't neighbors: %s shares no seam with %s"
                         % (brief["id"], ", ".join(s["id"] for s in slots if s not in joined),
                            ", ".join(s["id"] for s in joined)))
    outer = outer_seams(slots)
    seams = {seam: "weld" for seam in outer}
    for seam, mode in brief.get("seams", {}).items():
        if seam not in outer:
            raise SystemExit("%s can't say how its seam %s joins: its outer seams are %s"
                             % (brief["id"], seam, ", ".join(outer)))
        if mode not in ("weld", "open"):
            raise SystemExit("The seam %s of %s is \"weld\" or \"open\", not %s"
                             % (seam, brief["id"], json.dumps(mode)))
        seams[seam] = mode
    rules = json.loads((TOOLS / "bodyparts.json").read_text(encoding="utf8"))
    rules.pop("_comment", None)
    sideless = sorted(slot_id[:-len(BODY_SIDE)] if slot_id.endswith(BODY_SIDE) else slot_id
                      for slot_id in named)
    group = next((name for name, rule in rules.items() if sorted(rule["slots"]) == sideless), None)
    if group is None:
        raise SystemExit("No body part rule fills %s yet (in %s); the rules fill %s"
                         % (" + ".join(sideless), brief["id"],
                            "; ".join(" + ".join(r["slots"]) for r in rules.values())))
    rule = dict(rules[group], **brief.get("fit", {}))
    part = {"id": "body_" + brief["id"], "group": group, "covers": named, "seams": seams,
            "keepsOut": [s["id"] for s in plan["slots"] if s["id"] not in named],
            "paired": all(sided), "isolated": bool(rule.get("isolated")),
            "roll": rule.get("roll", 0),
            "show": rule.get("show"), "up": rule.get("up"), "standIn": rule.get("standIn")}
    return part, rule


def extension_of(brief):
    """Where the brief's part goes, as its body plan extension chain with the chain's length,
    and its rule from extensions.json, picked by the chain's name without its side. Wings are
    briefed on the left; the right is the left's mirror."""
    plan = load_json_with_comments(PLAN)
    name = brief.get("chain")
    chain = next((c for c in plan.get("extensions", []) if c["id"] == name), None)
    if chain is None:
        raise SystemExit("%s names the chain %s; the biped's chains are %s"
                         % (brief["id"], json.dumps(name),
                            ", ".join(c["id"] for c in plan.get("extensions", []))))
    if name.endswith(".R"):
        raise SystemExit("%s is on %s: chains with sides are generated on the left only, and the "
                         "right is mirrored from it, so brief %s.L instead"
                         % (brief["id"], name, name[:-2]))
    rules = json.loads((TOOLS / "extensions.json").read_text(encoding="utf8"))
    rules.pop("_comment", None)
    kind = name.rsplit(".", 1)[0] if name.endswith(".L") else name
    if kind not in rules:
        raise SystemExit("No rule for the chain %s yet (in %s); the rules are for %s"
                         % (name, brief["id"], ", ".join(rules)))
    rule = dict(rules[kind], **brief.get("fit", {}))
    length = brief.get("length", rule["length"])
    if not isinstance(length, (int, float)) or length <= 0:
        raise SystemExit("A brief's \"length\" is meters above 0: " + brief["id"])
    part = {"id": "chain_" + brief["id"], "chain": name, "length": float(length),
            "scale": float(length) / rule["length"]}
    return part, rule


def rule_of(brief):
    """Where the brief's part goes, and its rule, by its kind."""
    if brief.get("armor"):
        return armor_of(brief)
    if brief["kind"] == "accessory":
        return socket_of(brief)
    if brief["kind"] == "layer":
        return armor_of(brief) or layer_of(brief)
    if brief["kind"] == "body":
        return body_of(brief)
    if brief["kind"] == "extension":
        return extension_of(brief)
    raise SystemExit("Briefs are accessories, layers, body parts or extensions, not "
                     + brief["kind"])


def unknown_keys(keys, known, where):
    """Complain about any key not in known, naming the nearest known one."""
    for key in keys:
        if key not in known and not key.startswith("_"):
            near = difflib.get_close_matches(key, known, 1)
            raise SystemExit("%s has the key %s, which nothing reads%s" % (
                where, json.dumps(key), "; did you mean %s?" % json.dumps(near[0]) if near else ""))


def check_rules():
    """Check every rule file's rules for unknown keys (see RULE_KEYS)."""
    for name in RULE_FILES:
        rules = load_json_with_comments(TOOLS / name)
        for rule_id, rule in rules.items():
            if not isinstance(rule, dict):
                continue
            unknown_keys(rule, RULE_KEYS, "%s's rule %s" % (name, rule_id))
            check_scale(rule, "%s's rule %s" % (name, rule_id))
            for socket_id, override in rule.get("bySocket", {}).items():
                unknown_keys(override, RULE_KEYS, "%s's rule %s for %s" % (name, rule_id,
                                                                          socket_id))


def check_scale(rule, where):
    """Complain about a rule that gives a "scale" to a helmet fitted by its eye slits: they set its
    height and the head its width and depth, so a scale would only stretch it upward."""
    if rule.get("eyesAt") and "scale" in rule:
        raise SystemExit("%s gives a \"scale\" to a helmet with \"eyesAt\": its eye slits and the "
                         "head it holds set its size, so leave the scale out" % where)


def check_brief(brief, whole=True):
    """Check a brief for unknown keys and kinds, and its "fit" for unknown rule keys; whole=False
    checks the fit alone, for a manifest entry, which has fields of its own besides."""
    where = "The brief %s" % brief.get("id", "with no id")
    if whole:
        unknown_keys(brief, BRIEF_KEYS, where)
        if brief.get("kind") not in BRIEF_KINDS:
            raise SystemExit("%s is a %s; briefs are %s" % (where, json.dumps(brief.get("kind")),
                                                           ", ".join(BRIEF_KINDS)))
        if brief.get("material", "standard") not in MATERIAL_TEMPLATES:
            raise SystemExit("%s's material is %s; materials are %s" % (
                where, json.dumps(brief["material"]), ", ".join(MATERIAL_TEMPLATES)))
    if whole and "source" in brief and brief.get("kind") != "body":
        raise SystemExit("%s names a source mesh; only body parts are made by hand" % where)
    if "channels" in brief:
        if not hand_made(brief):
            raise SystemExit("%s names its materials' \"channels\"; only a hand-made part has "
                             "materials of its own" % where)
        wrong = [c for c in brief["channels"] if c not in PALETTE_CHANNELS]
        if wrong or len(brief["channels"]) > 4:
            raise SystemExit("%s's \"channels\" are at most 4 of %s, not %s"
                             % (where, ", ".join(PALETTE_CHANNELS), ", ".join(wrong)))
    for key in ("channels", "locks", "replaces"):
        if key in brief and not (isinstance(brief[key], list)
                                 and all(isinstance(v, str) for v in brief[key])):
            raise SystemExit("%s's \"%s\" is a list of names" % (where, key))
    if whole and ("locks" in brief or "replaces" in brief) and brief.get("kind") != "body":
        raise SystemExit("%s locks sliders or replaces parts; only body parts do" % where)
    fit = brief.get("fit", {})
    if not isinstance(fit, dict):
        raise SystemExit("%s's \"fit\" is an object of rule keys" % where)
    unknown_keys(fit, RULE_KEYS, where + "'s fit")
    if "scale" in fit or "eyesAt" in fit:
        check_scale(dict(rule_of(brief)[1], **fit), where)


def material_template(brief):
    """The material template a brief's part uses."""
    return MATERIAL_TEMPLATES[brief.get("material", "standard")]


def isolated(brief):
    """Whether a brief is a part painted and meshed on its own (see ISOLATED_STYLE): a body part
    its rule isolates, or a part on an extension chain."""
    if brief["kind"] == "extension":
        return True
    if is_armor(brief):
        return armor_of(brief)[0]["isolated"]
    return brief["kind"] == "body" and body_of(brief)[0]["isolated"]


def is_armor(brief):
    """Whether a brief is armor worn as clothing (see armor_of)."""
    return bool(brief.get("armor")) or brief["kind"] == "layer" and armor_of(brief) is not None


def shell_slots(brief):
    """The body slots a garment built from the mannequin's skin is made of (see
    blender/shell_layer.py): those its layers cover, and the pelvis for tops, which hang past
    the waist."""
    slots = list(layer_of(brief)[0]["covers"])
    if "torso" in slots and "pelvis" not in slots:
        slots.append("pelvis")
    return ",".join(slots)


def layer_forms():
    """The body plan's clothing forms past the first, as (name, share of each slot's radius):
    the shells a layer is pushed out to over bulky body parts, the last the bulkiest."""
    return [(form["id"], float(form["share"]))
            for form in load_json_with_comments(PLAN).get("forms", [])[1:]]


def plan_radii(variant):
    """Each body slot's radius on a variant, in meters (see the body plan's slots)."""
    plan = load_json_with_comments(PLAN)
    own = next((v.get("radii", {}) for v in plan["variants"] if v["id"] == variant), {})
    return {slot["id"]: float(own.get(slot["id"], slot.get("radius", 0.0)))
            for slot in plan["slots"]}


def layer_limits(brief):
    """The slots a layer brief's layers cover, and the most it may stand out over them, as a
    share of each slot's radius: the least reach of its layers that give one, or None. For armor
    replacing a body part, the slots it covers on its side, with no reach."""
    place = armor_of(brief)[0] if brief.get("armor") else None
    if place is not None and place.get("body"):
        side = (brief.get("layer") or place["layer"]["id"])[-len(BODY_SIDE):]
        return [side_of(s, side) for s in place["body"]["covers"]], None
    plan = load_json_with_comments(PLAN)
    found = [layer for layer in plan["layers"] if layer["id"] in layers_of(brief)]
    slots = []
    for layer in found:
        slots += [s for s in layer["covers"] if s not in slots]
    reaches = [layer["reach"] for layer in found if layer.get("reach") is not None]
    return slots, min(reaches) if reaches else None


def other_side(name):
    """A slot's, seam's or bone's name on the other side: .L for .R and the other way."""
    for left, right in ((".L", ".R"), (".R", ".L")):
        if name.endswith(left):
            return name[:-len(left)] + right
    return name


def beyond_of(brief, rule):
    """What to do with a body part standing out past its size's clothing form over a clothed
    slot: what its "fit" or rule says, else rein it in, or reject it if that is too much."""
    return brief.get("fit", {}).get("beyond", rule.get("beyond", "clamp"))


def thickest_form(names):
    """The thickest of some clothing form names by the body plan's order, None for none."""
    order = [form["id"] for form in load_json_with_comments(PLAN).get("forms", [])]
    known = [n for n in names if n in order]
    return max(known, key=order.index) if known else None


def hand_made(brief):
    """Whether a brief's part is made by hand (or in a geometry graph) rather than generated: its
    "source" names a mesh already in the body's space, so it has no pictures or TRELLIS mesh."""
    return "source" in brief


def templated(brief):
    """Whether a brief's part is made from a template and its picture alone, with no mesh, like
    a cape (an extension rule's "template")."""
    return brief["kind"] == "extension" and bool(extension_of(brief)[1].get("template"))


def folded_shapes(part, rule):
    """The shape bones of a body part's slots whose weights go to their parent bones when it is
    weighted, so the sliders scaling them leave it alone: all but its rule's "keepShapes", if
    it has one (a head keeps only the cranium's, so head size still works and hats follow it);
    none otherwise."""
    if "keepShapes" not in rule:
        return []
    plan = load_json_with_comments(PLAN)
    shapes = {bone["name"] for bone in load_json_with_comments(RIG)["bones"]
              if bone.get("kind") == "shape"}
    bones = [b for slot in plan["slots"] if slot["id"] in part["covers"] for b in slot["bones"]]
    unknown = [b for b in rule["keepShapes"] if b not in shapes]
    if unknown:
        raise SystemExit("\"keepShapes\" names %s, which aren't shape bones" % ", ".join(unknown))
    return [b for b in bones if b in shapes and b not in rule["keepShapes"]]


def locked_sliders(folded):
    """The sliders that move nothing on a part whose shape bones in folded are folded away: those
    whose every bone is folded. The editor greys them out while the part is worn."""
    return [slider["id"] for slider in load_json_with_comments(SLIDERS)
            if all(b in folded for op in slider["ops"] for b in op["bones"])]
