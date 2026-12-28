"""Fitted parts rendered in the character editor, headless."""
import datetime
import json
import os
import pathlib
import re
import shutil
import subprocess
import time

from partgen_lib.rules import (PLAN, armor_of, is_armor, load_json_with_comments, other_side,
    socket_of)
from partgen_lib.batch import CONFIG_EXAMPLE, newest, ready


# Editor captures: the mannequin design per body variant, unless config.json's "captureDesigns"
# names others, and the shots of each: (name, framed on the part, pitch, yaw), radians, yaw 0 at
# the front and pi/2 at the character's left; framed CLOSE, the part fills the view
CAPTURE_DESIGNS = {"male": "test:design/mannequin_male",
                   "female": "test:design/mannequin_female"}
CLOSE = "close"
CAPTURE_VIEWS = [("front", False, 0.1, 0.0), ("side", False, 0.1, 1.5708),
                 ("back", False, 0.1, 3.1416), ("close", True, 0.25, 0.6)]
# Parts on some slots are also shown close up from where their shape shows, by the slots their
# brief names: a hand or paw from its palm and its back, as the side close-up shows its edge,
# and a foot from above (under the sole is under the floor). The hanging hand's palm faces the
# thigh, so it is seen from beside it and its back from outside, both nearly level: looked at
# steeply, the shoulder and body fill the view behind it and the arm runs into it end on. The
# palm is at yaw pi/2 and the back at -pi/2, found from the shots: with the body behind the
# hand the camera is outside it
CAPTURE_SLOT_VIEWS = {"hand.L": [("palm", CLOSE, -0.2, 1.6), ("handback", CLOSE, 0.2, -1.6)],
                      "foot.L": [("top", CLOSE, 1.0, 0.3)]}
# Body parts are also shown under clothing: these layers, where they cover the part, unless
# config.json's "captureLayers" names others, from the front and close up. Accessories are shown
# over the thickest body part for the slot their socket rests on and these layers over it, to see
# them move out onto what is worn
CAPTURE_LAYERS = ["gen:part/pants/blue_jeans", "gen:part/jacket/navy_blazer"]
CAPTURE_DRESSED_VIEWS = [("front", False, 0.1, 0.0), ("close", True, 0.25, 0.6)]
# Accessories dressed are seen from every side, since they sit on the back or sides as often
CAPTURE_DRESSED_ACCESSORY_VIEWS = CAPTURE_VIEWS
CAPTURE_FOLDER = "editor"
CAPTURE_SCRIPT = "captures.iks"
# The shots' size in pixels, unless config.json's "captureSize" says otherwise
CAPTURE_SIZE = 1024
CAPTURE_SETTLE_FRAMES = 30
CAPTURE_START_FRAMES = 180
CAPTURE_START_SECONDS = 90
CAPTURE_BRIEF_SECONDS = 60
# A jar's file name: its name, its version, and what tells it from the other jars of that version,
# like "-natives-windows". A name this doesn't fit is never taken for a version of another jar
JAR_NAME = re.compile(r"(?P<name>.+)-\d+(?:\.\d+)*(?:-(?:alpha|beta|rc|SNAPSHOT)[\d.]*)?"
                      r"(?P<classifier>(?:-[A-Za-z][\w-]*)?)\.jar")
CORE_JARS = "Ikala-Core-*.jar"
# Log lines that mean the capture script stopped
CAPTURE_FAILURES = ("Script failed", "stopping it", "Could not start the startup script",
                    "Script: no tool")


def dressed_layers(config, brief, slots=None):
    """The layers a body part is shown dressed in: those of config.json's "captureLayers" (else
    CAPTURE_LAYERS) whose body plan layers cover one of its slots (or the slots given), either
    side."""
    plan = load_json_with_comments(PLAN)
    covers = {layer["id"]: set(layer["covers"]) for layer in plan["layers"]}
    slots = set(brief.get("slots", []) if slots is None else slots)
    slots |= {other_side(s) for s in slots}
    content = pathlib.Path(config["content"]) / "part"
    chosen = []
    for part_id in config.get("captureLayers", CAPTURE_LAYERS):
        path = content / (part_id.rsplit("/", 1)[-1] + ".json")
        if not path.exists():
            continue
        fills = load_json_with_comments(path)[0].get("fills", [])
        if any(covers.get(fill, set()) & slots for fill in fills):
            chosen.append(part_id)
    return chosen


def thickest_body(config, slot):
    """The thickest generated body part filling a slot, by its clothing form, with its other
    side's, or nothing if none stands out."""
    plan = load_json_with_comments(PLAN)
    thickness = {form["id"]: form["share"] for form in plan.get("forms", [])}
    thickest = None
    for path in sorted((pathlib.Path(config["content"]) / "part").glob("*.json")):
        part = load_json_with_comments(path)[0]
        if part.get("kind") != "body" or slot not in part.get("fills", []):
            continue
        depth = thickness.get(part.get("form"), 0)
        if depth > 0 and (thickest is None or depth > thickest[0]):
            thickest = (depth, part["id"])
    if not thickest:
        return []
    under = [thickest[1]]
    if thickest[1][-2:] in ("_l", "_r"):
        under.append(thickest[1][:-1] + ("r" if thickest[1].endswith("_l") else "l"))
    return under


def under_accessory(config, brief):
    """What an accessory is shown worn over: the thickest generated body part filling the slot
    its socket rests on (both sides of a sided one), then the capture layers covering that slot.
    Nothing for a socket that doesn't rest on a slot."""
    socket, _ = socket_of(brief)
    rest = socket.get("rests")
    if not rest:
        return []
    return thickest_body(config, rest["slot"]) + dressed_layers(config, brief, {rest["slot"]})


def under_armor(config, brief):
    """What armor is shown worn over: the thickest generated body part on each slot it covers,
    then the capture layers that go under its layer and cover those slots, so it moves out over
    both."""
    part, _ = armor_of(brief)
    plan = load_json_with_comments(PLAN)
    order = {layer["id"]: layer.get("order", 0) for layer in plan["layers"]}
    content = pathlib.Path(config["content"]) / "part"
    under = []
    for slot in part["covers"]:
        under += [i for i in thickest_body(config, slot) if i not in under]
    for part_id in dressed_layers(config, brief, part["covers"]):
        fills = load_json_with_comments(content / (part_id.rsplit("/", 1)[-1] + ".json"))[0] \
            .get("fills", [])
        if all(order.get(fill, 0) < part["layer"].get("order", 0) for fill in fills):
            under.append(part_id)
    return under


def batch_armor(batch, brief):
    """The armor fitted in a body part's batch that covers its slots, either side, one piece a
    layer, to show the part dressed in."""
    slots = set(brief.get("slots", []))
    slots |= {other_side(s) for s in slots}
    chosen, layers = [], set()
    for other in batch.load()["briefs"]:
        if not other.get("part") or not is_armor(other):
            continue
        part, _ = armor_of(other)
        covers = set(part["covers"]) | {other_side(s) for s in part["covers"]}
        if covers & slots and part["layer"]["id"] not in layers:
            layers.add(part["layer"]["id"])
            chosen += worn_ids(other)
    return chosen


def worn_ids(brief):
    """The part IDs a brief's part is worn as: a body part on both sides, others once."""
    part = brief["part"]
    if (brief["kind"] == "body" or is_armor(brief)) and part.endswith("_l"):
        return [part, part[:-2] + "_r"]
    return [part]


def capture_script(config, batch, briefs):
    """An editor script that puts each brief's part on each mannequin and saves its shots: the
    body at rest from CAPTURE_VIEWS, then a close-up framed on the part. Returns the script and
    each brief's shots by variant, as paths in its folder."""
    lines = ["// Editor captures for batch %s" % batch.name,
             "// Written by Ikala-Characters/tools/partgen/partgen.py capture",
             "Object t = ui.test();",
             # The script starts while the editor's plugins are still enabling; frames start
             # once they all are, and the character editor's tool is listed by then
             "await(t.frames(2));",
             'converter.openTool("characters/editor");',
             "await(characters.settle());",
             "characters.markers(false);",
             "characters.still(true);"]
    # Part shots are of the character alone; config "captureGui" keeps the editor's panels in them
    if not config.get("captureGui", False):
        lines.append("t.showGui(false);")
    designs = config.get("captureDesigns", CAPTURE_DESIGNS)
    # The design the editor opens on can leave effects drifting for a while
    lines += ["characters.showDesign(%s);" % json.dumps(next(iter(designs.values()))),
              "await(characters.settle());",
              "await(t.frames(%d));" % CAPTURE_START_FRAMES]
    shots = {}
    for brief in briefs:
        folder = batch.brief_folder(brief["id"])
        ids = worn_ids(brief)
        shots[brief["id"]] = {}
        lines.append('converter.log(%s);' % json.dumps("capture brief " + brief["id"]))
        for variant, design in designs.items():
            lines += ["characters.showDesign(%s);" % json.dumps(design),
                      "await(characters.settle());",
                      "characters.bare();"]
            lines += ["characters.wear(%s);" % json.dumps(i) for i in ids]
            names = []
            slot_views = [v for slot in brief.get("slots", [])
                          for v in CAPTURE_SLOT_VIEWS.get(slot, [])]
            for view, framed, pitch, yaw in CAPTURE_VIEWS + slot_views:
                name = "%s/%s_%s.png" % (CAPTURE_FOLDER, variant, view)
                lines += ["characters.%s(%s, %r, %r);"
                          % ("frameClose" if framed == CLOSE else "frame",
                             json.dumps(ids[0]) if framed else "null", pitch, yaw),
                          # Temporal anti-aliasing and exposure settle after the camera jumps
                          "await(t.frames(%d));" % CAPTURE_SETTLE_FRAMES,
                          "await(t.saveFrame(%s));" % json.dumps((folder / name).as_posix())]
                names.append(name)
            # Then dressed: clothing over a body part shows in its form for the part, and an
            # accessory moves out onto a thick body part and clothing under it
            if brief["kind"] == "body" and not is_armor(brief):
                # Under its batch's armor too, which moves out over it
                dressed = dressed_layers(config, brief) + batch_armor(batch, brief)
            elif is_armor(brief):
                dressed = under_armor(config, brief)
            elif brief["kind"] == "accessory":
                dressed = under_accessory(config, brief)
            else:
                dressed = []
            lines += ["characters.wear(%s);" % json.dumps(i) for i in dressed]
            views = (CAPTURE_DRESSED_ACCESSORY_VIEWS
                     if brief["kind"] == "accessory" or is_armor(brief)
                     else CAPTURE_DRESSED_VIEWS)
            for view, framed, pitch, yaw in views if dressed else ():
                name = "%s/%s_dressed_%s.png" % (CAPTURE_FOLDER, variant, view)
                lines += ["characters.frame(%s, %r, %r);"
                          % (json.dumps(ids[0]) if framed else "null", pitch, yaw),
                          "await(t.frames(%d));" % CAPTURE_SETTLE_FRAMES,
                          "await(t.saveFrame(%s));" % json.dumps((folder / name).as_posix())]
                names.append(name)
            if dressed:
                lines.append("converter.log(%s + characters.worn());"
                             % json.dumps("capture worn %s %s: " % (brief["id"], variant)))
            shots[brief["id"]][variant] = names
    lines.append('converter.log("capture done");')
    return "\n".join(lines) + "\n", shots


def stop_tree(process):
    """Stop a process and every process it started. On Windows "java" is often a launcher stub
    (Oracle's javapath) that runs the real JVM as its child, and stopping the stub alone left
    headless editors running and rendering."""
    if os.name == "nt":
        subprocess.run(["taskkill", "/T", "/F", "/PID", str(process.pid)],
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    elif process.poll() is None:
        process.terminate()
    try:
        process.wait(20)
    except subprocess.TimeoutExpired:
        process.kill()


def run_editor(config, script, timeout):
    """Run the editor headless on a script, printing its progress: it closes itself when the
    script ends (exitAfterScript), and is stopped here if it logs a failure or runs past the
    timeout. Returns True if the script logged "capture done" and the editor exited cleanly."""
    editor = pathlib.Path(config["editor"])
    core = newest(editor, CORE_JARS)
    if core is None:
        raise SystemExit("No Ikala-Core jar in the editor folder " + str(editor))
    log = editor / "logs" / "latest.log"
    start = log.stat().st_size if log.exists() else 0
    size = config.get("captureSize", CAPTURE_SIZE)
    # Its home and cache are the editor folder's own, so its log is where it is read from here
    # and its settings and caches stay apart from an editor someone has open
    process = subprocess.Popen(
        [config.get("java", "java"), "-Dikala.headless=%dx%d" % (size, size),
         "-Dikala.home=" + str(editor), "-Dikala.cache=" + str(editor / "cache"),
         "-Dikala.test.script=" + str(script), "-Dikala.test.exitAfterScript=true",
         "-jar", core.name],
        cwd=editor, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    done = False
    failed = False
    deadline = time.time() + timeout
    try:
        while time.time() < deadline and not failed:
            exited = process.poll() is not None
            if not exited:
                time.sleep(0.5)
            if log.exists():
                if log.stat().st_size < start:  # a new log was started
                    start = 0
                with open(log, "rb") as file:
                    file.seek(start)
                    data = file.read()
                start += len(data)
                for line in data.decode("utf8", errors="replace").splitlines():
                    if "Script: capture " in line:
                        print(line.split("Script: ", 1)[1], flush=True)
                    if "Script: capture done" in line:
                        done = True
                    elif any(failure in line for failure in CAPTURE_FAILURES):
                        print(line, flush=True)
                        failed = True
            # The last of its log is read after it exits
            if exited:
                break
    finally:
        stop_tree(process)
    if not done and not failed and time.time() >= deadline:
        print("The editor didn't finish within %d s" % timeout)
    elif done and process.returncode not in (0, None):
        print("The editor exited with %s: a check or a saved frame failed" % process.returncode)
    return done and not failed and process.returncode in (0, None)


def jar_versions(jar):
    """The other files in a jar's folder that are the same jar in another version (see JAR_NAME)."""
    match = JAR_NAME.fullmatch(jar.name)
    if not match or not jar.parent.is_dir():
        return []
    found = []
    for other in sorted(jar.parent.iterdir()):
        same = JAR_NAME.fullmatch(other.name)
        if (same and same.groupdict() == match.groupdict() and other.is_file()
                and other.name.lower() != jar.name.lower()):
            found.append(other)
    return found


def sync_editor(config):
    """Bring the capture editor up to date with the asset editor it was copied from (config.json's
    "editorSource"): its Ikala-Core jar, libraries, plugin jars and the plugins' files, each copied
    where the source's is newer or missing. Its own plugin configs (plugins/*/config/config.yml,
    which point the character plugin at the content) are kept. A capture editor left behind would
    run old code: unknown fields in new parts, or plugins that don't start. A jar copied takes the
    place of its other versions, which would be loaded beside it."""
    source = pathlib.Path(config["editorSource"])
    editor = pathlib.Path(config["editor"])
    core = newest(source, CORE_JARS)
    wanted = [core] if core else []
    for folder in ("libs", "plugins"):
        wanted += [f for f in (source / folder).rglob("*") if f.is_file()]
    if not wanted:
        raise SystemExit("No asset editor build in the editorSource folder " + str(source))
    copied = 0
    inside = editor.resolve()
    held = {file.relative_to(source) for file in wanted}
    for file in wanted:
        relative = file.relative_to(source)
        target = editor / relative
        parts = relative.parts
        own_config = (len(parts) == 4 and parts[0] == "plugins" and parts[2] == "config"
                      and parts[3] == "config.yml")
        if own_config and target.exists():
            continue
        # A newer file there, like a jar built from a branch and copied in, stays
        if target.exists() and target.stat().st_mtime >= file.stat().st_mtime:
            continue
        # Versions the source holds too are its own to have, and a folder linked in from
        # elsewhere isn't the capture editor's to clear
        others = [other for other in jar_versions(target)
                  if other.relative_to(editor) not in held and inside in other.resolve().parents]
        if any(other.stat().st_mtime >= file.stat().st_mtime for other in others):
            continue
        target.parent.mkdir(parents=True, exist_ok=True)
        # Before the copy: one that is in use stops it here, and the next run tries again
        for other in others:
            other.unlink()
        shutil.copy2(file, target)
        copied += 1
    if copied:
        print("Brought the capture editor up to date: %d files from %s" % (copied, source))


def command_capture(config, batch, args):
    if "editor" not in config:
        raise SystemExit("config.json has no \"editor\" folder to capture with; see %s"
                         % CONFIG_EXAMPLE)
    if config.get("editorSource"):
        sync_editor(config)
    briefs = ready(batch.load(), args, lambda b: b["part"] is not None
                   and (args.redo or not b.get("captures") or b.get("capturesMissing")))
    if not briefs:
        return
    script, shots = capture_script(config, batch, briefs)
    path = (batch.folder / CAPTURE_SCRIPT).resolve()
    path.write_text(script, encoding="utf8")
    for brief in briefs:
        for names in shots[brief["id"]].values():
            for name in names:
                (batch.folder / brief["id"] / name).unlink(missing_ok=True)
    finished = run_editor(config, path, CAPTURE_START_SECONDS + CAPTURE_BRIEF_SECONDS * len(briefs))
    for brief in briefs:
        folder = batch.folder / brief["id"]
        saved = {variant: [n for n in names if (folder / n).exists()]
                 for variant, names in shots[brief["id"]].items()}
        saved = {variant: names for variant, names in saved.items() if names}
        missing = (sum(len(n) for n in shots[brief["id"]].values())
                   - sum(len(n) for n in saved.values()))

        def record(entry, saved=saved, missing=missing):
            entry["captures"] = saved or None
            # Shots the run didn't take: capture runs this brief again without --redo
            if missing:
                entry["capturesMissing"] = missing
            else:
                entry.pop("capturesMissing", None)
            # So the review page shows new shots, not ones it already loaded
            entry["capturedAt"] = datetime.datetime.now().isoformat(timespec="seconds")

        batch.update(brief["id"], record)
        print("%s: %d shots%s" % (brief["id"], sum(len(n) for n in saved.values()),
                                  ", %d missing" % missing if missing else ""))
    if not finished:
        raise SystemExit("The capture run stopped early; the editor log is in %s"
                         % (pathlib.Path(config["editor"]) / "logs"))
