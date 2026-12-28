"""Batches, their manifests and staging, the env records, and running Blender."""
import datetime
import hashlib
import json
import os
import pathlib
import re
import shutil
import subprocess
import sys
import threading
import time

from partgen_lib.rules import TOOLS, check_brief, check_rules


MANIFEST = "manifest.json"
# Back pictures made from a brief's pictures (see backs.py), in its images folder, and how each
# was made, by seed; its manifest entry keeps the newest under BACKS, by front picture number
BACK_RECORD = "back.json"
BACK_PICTURE = "back_%d.png"
BACKS = "backs"
# What each stage was run with is kept in a brief's manifest entry under ENV, by stage, so the
# final regeneration round can make a part again: tool versions, model files and their hashes
# (see file_hash, cached in the work folder's HASHES), and the stage's settings. Each picture's own
# settings are kept in its images folder's IMAGE_SETTINGS, by seed
ENV = "env"
# The folder in a brief's folder that its part's preview renders are in, in its manifest entry
# where it isn't "fit" (see review.with_previews)
PREVIEWS = "previews"
HASHES = "hashes.json"
HASH_DIGITS = 16
# The Hugging Face models TRELLIS.2 loads (see trellis_run.py)
TRELLIS_WEIGHTS = ("microsoft/TRELLIS.2-4B", "microsoft/TRELLIS-image-large")
# Manifest writers take this lock file beside it (see Batch.locked), waiting at most LOCK_WAIT
# seconds; one older than LOCK_STALE seconds was left by a writer that died, and is taken over
LOCK_SUFFIX = ".lock"
LOCK_WAIT = 30
LOCK_STALE = 60
# A fit writes into this folder in the brief's folder, seeded with the brief's content files,
# and its files move into the content folder only once every step worked (see Staging)
STAGING = "staging"
# This computer's folders, not committed, and the template for it
CONFIG = "config.json"
CONFIG_EXAMPLE = "config.example.json"
# Blender is run headless, without the user's settings, and exits 1 when a script raises: without
# --python-exit-code it exits 0, and a failed step looked done
BLENDER_FLAGS = ("-b", "--factory-startup", "--python-exit-code", "1")

SDXL_STEPS = 30
SDXL_CFG = 6.0
SDXL_SAMPLER = "dpmpp_2m"
SDXL_SCHEDULER = "karras"
SDXL_SIZE = 1024


def load_config():
    """This computer's folders and settings, from config.json beside this file."""
    path = TOOLS / CONFIG
    if not path.exists():
        raise SystemExit("There is no %s: copy %s to it and fill in this computer's folders."
                         % (path, CONFIG_EXAMPLE))
    config = json.loads(path.read_text(encoding="utf8"))
    config.pop("_comment", None)
    unfilled = [key for key, value in config.items()
                if isinstance(value, str) and value.startswith("<")]
    if unfilled:
        raise SystemExit("%s still has placeholders for %s." % (path, ", ".join(unfilled)))
    return config


class Batch:
    """A batch folder and its manifest. Every change reads the manifest fresh and replaces it
    whole, so the review page and a running command don't undo each other's choices."""

    def __init__(self, config, name):
        if not re.fullmatch(r"[a-z0-9_]+", name):
            raise SystemExit("A batch name is lowercase letters, digits and underscores")
        self.folder = pathlib.Path(config["work"]) / name
        self.name = name

    @property
    def path(self):
        return self.folder / MANIFEST

    def load(self):
        if not self.path.exists():
            raise SystemExit("No batch " + str(self.folder))
        return json.loads(self.path.read_text(encoding="utf8"))

    def locked(self):
        """The manifest's lock, for a with block: a file made only if it isn't there, so
        commands and the review page's threads, all writing the manifest, take turns. Without
        it, two writers at once lost one's change or failed on the other's temporary file."""
        return ManifestLock(self.path.with_name(MANIFEST + LOCK_SUFFIX))

    def save(self, manifest):
        with self.locked():
            self._write(manifest)

    def _write(self, manifest):
        # A temporary file of this writer's own
        temp = self.path.with_name("%s.%d.%d.tmp" % (MANIFEST, os.getpid(), threading.get_ident()))
        temp.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf8")
        for _ in range(20):
            try:
                os.replace(temp, self.path)
                return
            except PermissionError:  # the page may be reading it on Windows
                time.sleep(0.05)
        temp.unlink(missing_ok=True)
        raise SystemExit("Couldn't write " + str(self.path))

    def update(self, brief_id, change):
        """Change one brief's entry with change(entry), on the newest manifest."""
        with self.locked():
            manifest = self.load()
            entry = next(b for b in manifest["briefs"] if b["id"] == brief_id)
            change(entry)
            self._write(manifest)

    def brief_folder(self, brief_id):
        folder = self.folder / brief_id
        folder.mkdir(parents=True, exist_ok=True)
        return folder


class Staging:
    """A content folder for one brief's fit: a copy of the brief's files in the content folder
    (those named for its ID), so a writer reading its last part still finds it. commit() moves
    what the fit wrote, changed and deleted into the content folder; discard() drops it all, so
    a failed fit leaves the last part whole rather than one variant new beside an old one."""

    def __init__(self, config, batch, brief):
        self.content = pathlib.Path(config["content"])
        self.folder = batch.brief_folder(brief["id"]) / STAGING
        shutil.rmtree(self.folder, ignore_errors=True)
        self.folder.mkdir()
        if self.content.exists():
            for source in sorted(self.content.rglob(brief["id"] + "*")):
                relative = source.relative_to(self.content)
                target = self.folder / relative
                if target.exists():
                    continue  # inside a folder already copied
                target.parent.mkdir(parents=True, exist_ok=True)
                if source.is_dir():
                    shutil.copytree(source, target)
                else:
                    shutil.copy2(source, target)
        self.seeded = self.files()
        self.config = dict(config, content=str(self.folder))

    def files(self):
        """Each file under the staging folder, by relative path, with its size and time."""
        return {p.relative_to(self.folder): (p.stat().st_size, p.stat().st_mtime_ns)
                for p in self.folder.rglob("*") if p.is_file()}

    def written(self):
        """The files the fit wrote or changed, by relative path."""
        now = self.files()
        return [relative for relative, stamp in now.items() if self.seeded.get(relative) != stamp]

    def commit(self):
        now = self.files()
        for relative, stamp in now.items():
            if self.seeded.get(relative) != stamp:
                target = self.content / relative
                target.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(self.folder / relative, target)
        for relative in self.seeded.keys() - now.keys():
            (self.content / relative).unlink(missing_ok=True)
            # A folder the fit removed, such as an old form's masks
            for parent in relative.parents:
                if parent == pathlib.Path(".") or (self.folder / parent).exists():
                    break
                folder = self.content / parent
                if folder.is_dir() and not any(folder.iterdir()):
                    folder.rmdir()
        self.discard()

    def discard(self):
        shutil.rmtree(self.folder, ignore_errors=True)


class ManifestLock:
    """A lock file, made only if it isn't there (see Batch.locked)."""

    def __init__(self, path):
        self.path = path
        self.handle = None

    def __enter__(self):
        deadline = time.monotonic() + LOCK_WAIT
        while True:
            try:
                self.handle = os.open(self.path, os.O_CREAT | os.O_EXCL | os.O_WRONLY)
                return self
            except FileExistsError:
                try:
                    if time.time() - self.path.stat().st_mtime > LOCK_STALE:
                        self.path.unlink(missing_ok=True)
                        continue
                except FileNotFoundError:
                    continue
                if time.monotonic() > deadline:
                    raise SystemExit("The manifest stayed locked by %s; if no partgen command or "
                                     "review page is running, delete it" % self.path)
                time.sleep(0.02)

    def __exit__(self, *exc):
        os.close(self.handle)
        self.path.unlink(missing_ok=True)


hashes_lock = threading.Lock()


def file_hash(config, path):
    """A file's SHA-256, its first HASH_DIGITS hex digits, kept in the work folder's HASHES by
    path, size and time: a checkpoint takes a minute to hash. None for a missing file."""
    path = pathlib.Path(path)
    if not path.is_file():
        return None
    stat = path.stat()
    stamp = "%d:%d" % (stat.st_size, stat.st_mtime_ns)
    store = pathlib.Path(config["work"]) / HASHES
    with hashes_lock:
        known = json.loads(store.read_text(encoding="utf8")) if store.exists() else {}
        if known.get(str(path), {}).get("stamp") == stamp:
            return known[str(path)]["sha256"]
        digest = hashlib.sha256()
        with open(path, "rb") as stream:
            for block in iter(lambda: stream.read(1 << 24), b""):
                digest.update(block)
        known[str(path)] = {"stamp": stamp, "sha256": digest.hexdigest()[:HASH_DIGITS]}
        store.write_text(json.dumps(known, indent=1), encoding="utf8")
        return known[str(path)]["sha256"]


def git_commit(folder, only=None):
    """A git checkout's commit, with "-dirty" if it has changes (under only, if given), or None
    if it isn't one."""
    def run(*arguments):
        return subprocess.run(["git", "-C", str(folder), *arguments], capture_output=True,
                              text=True)

    head = run("rev-parse", "--short", "HEAD")
    if head.returncode != 0:
        return None
    changed = run("status", "--porcelain", *(["--", str(only)] if only else [])).stdout.strip()
    return head.stdout.strip() + ("-dirty" if changed else "")


def hub_revision(name):
    """The commit of a Hugging Face model's snapshot in the local cache, or None."""
    hub = pathlib.Path(os.environ.get("HF_HOME") or pathlib.Path.home() / ".cache" / "huggingface")
    ref = hub / "hub" / ("models--" + name.replace("/", "--")) / "refs" / "main"
    return ref.read_text(encoding="utf8").strip() if ref.exists() else None


blender_versions = {}


def blender_version(config):
    """The configured Blender's version line."""
    if config["blender"] not in blender_versions:
        result = subprocess.run([config["blender"], "--version"], capture_output=True, text=True)
        lines = result.stdout.strip().splitlines()
        blender_versions[config["blender"]] = lines[0] if lines else None
    return blender_versions[config["blender"]]


def environment(config, stage):
    """What a stage runs with (see ENV)."""
    env = {"at": datetime.datetime.now().isoformat(timespec="seconds"),
           "partgen": git_commit(TOOLS, TOOLS), "python": sys.version.split()[0]}
    if stage == "images":
        models = pathlib.Path(config["comfy"]) / "models"
        env.update({
            "comfy": git_commit(config["comfy"]),
            "checkpoint": {"name": config["checkpoint"], "sha256": file_hash(
                config, models / "checkpoints" / config["checkpoint"])},
            "controlnet": {"name": config["controlnet"], "sha256": file_hash(
                config, models / "controlnet" / config["controlnet"])},
            "sampler": {"steps": SDXL_STEPS, "cfg": SDXL_CFG, "sampler": SDXL_SAMPLER,
                        "scheduler": SDXL_SCHEDULER, "size": SDXL_SIZE}})
    elif stage == "meshes":
        env["trellis"] = git_commit(config["trellis"])
        # The weights' snapshot in the Hugging Face cache, which trellis_run.py loads them from
        env["weights"] = {name: hub_revision(name) for name in TRELLIS_WEIGHTS}
    elif stage == "fit":
        mannequin = pathlib.Path(config["mannequin"])
        env.update({
            "blender": blender_version(config),
            "mannequin": file_hash(config, mannequin.with_suffix(".blend")),
            "simplifier": {pathlib.Path(jar).name: file_hash(config, jar)
                           for jar in config.get("simplifier") or []}})
    return env


def ready(manifest, args, wanted):
    """The briefs a stage works on: those the filter takes, limited by --only. The rule files and
    every brief's fit are checked first (see check_rules)."""
    check_rules()
    for brief in manifest["briefs"]:
        check_brief(brief, whole=False)
    only = set(args.only.split(",")) if args.only else None
    chosen = [b for b in manifest["briefs"] if (only is None or b["id"] in only) and wanted(b)]
    if not chosen:
        print("Nothing is ready for this stage")
    return chosen


def kept(entry, field, args):
    return args.all or entry["review"][field] == "keep"


def simplifier_args(config):
    """The blender scripts' arguments for reducing with Ikala-Graphics' simplifier, given the
    config's "simplifier" jars, or none for Blender's decimation."""
    jars = config.get("simplifier")
    if not jars:
        return []
    return ["--simplifier", os.pathsep.join(jars), "--java", config.get("java", "java")]


def run_blender(config, script, log, *arguments):
    """Run one of the blender/ scripts headless, its output in a log. Gives whether it worked."""
    with open(log, "w", encoding="utf8") as stream:
        result = subprocess.run(
            [config["blender"], *BLENDER_FLAGS, "--python",
             str(TOOLS / "blender" / script), "--"] + [str(a) for a in arguments],
            stdout=stream, stderr=subprocess.STDOUT)
    return result.returncode == 0


# What a geometry graph's file ends in; a brief naming one as its source is built first
GRAPH_SUFFIX = ".modelgraph.yml"
# The converter's command that builds a character part from a geometry graph
BUILD_PARTS = "com.ikalagaming.converter.modelgraph.BuildParts"


def newest(folder, pattern):
    """The newest-versioned file in folder matching pattern, or None."""
    found = sorted(pathlib.Path(folder).glob(pattern),
                   key=lambda p: [int(n) if n.isdigit() else n for n in re.split(r"(\d+)", p.name)])
    return found[-1] if found else None


def run_converter(config, main, log, *arguments):
    """Run one of the asset converter's commands from the asset editor's build (config.json's
    "editorSource"), its output in a log. Gives whether it worked."""
    source = pathlib.Path(config["editorSource"])
    jars = [newest(source, "Ikala-Core-*.jar"), newest(source / "plugins", "Ikala-Graphics-*.jar"),
            newest(source / "plugins", "Asset-Converter-*.jar")]
    if None in jars:
        raise SystemExit("No asset editor build in the editorSource folder " + str(source))
    path = os.pathsep.join([str(j) for j in jars] + [str(source / "libs" / "*")])
    with open(log, "w", encoding="utf8") as stream:
        result = subprocess.run(
            [config.get("java", "java"), "-Djava.awt.headless=true", "-cp", path, main]
            + [str(a) for a in arguments], stdout=stream, stderr=subprocess.STDOUT)
    return result.returncode == 0


def source_mesh(config, brief, folder):
    """A hand-made brief's source mesh: the glb it names, or the one its geometry graph builds
    beside itself (the converter's BuildParts), built fresh each time. None if building failed;
    the log is in folder."""
    source = pathlib.Path(brief["source"])
    if not source.name.endswith(GRAPH_SUFFIX):
        return source
    log = pathlib.Path(folder) / "build_parts.log"
    if not run_converter(config, BUILD_PARTS, log, source):
        return None
    return source.with_name(source.name[:-len(GRAPH_SUFFIX)] + ".glb")


def entry_env(batch, brief):
    """A brief's ENV as its manifest entry has it now."""
    entry = next((b for b in batch.load()["briefs"] if b["id"] == brief["id"]), brief)
    return dict(entry.get(ENV, {}))


def fresh(folder, reports):
    """Delete the reports steps are about to write in folder, so a step that crashes isn't read
    as having written an older run's."""
    for report in reports:
        (pathlib.Path(folder) / report).unlink(missing_ok=True)


def fit_number(brief):
    """The number of the picture a brief's part is fitted with: the one its mesh was made from,
    not the review's pick, which may have changed since (a re-pick fitted before meshes cut and
    baked one picture's mesh with another picture); the pick for a part with no mesh."""
    return brief["mesh"]["image"] if brief.get("mesh") else brief["review"]["pick"]


def fit_image(folder, brief):
    """The picture a brief's part is fitted with (see fit_number)."""
    return folder / "images" / ("%d.png" % fit_number(brief))


def back_image(folder, brief):
    """The newest back picture (see backs.py) made from the picture a brief's part is fitted
    with, or None."""
    seed = brief.get(BACKS, {}).get(str(fit_number(brief)))
    path = folder / "images" / (BACK_PICTURE % seed) if seed is not None else None
    return path if path is not None and path.exists() else None
