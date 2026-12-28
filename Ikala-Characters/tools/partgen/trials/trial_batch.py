"""Make the pictures_trial batch: copies of the test set's briefs with the pictures they have
today, so each trial's pictures can sit beside them on the review page.

    python trials/trial_batch.py

Run from tools/partgen with the ComfyUI venv's Python, like partgen.py. Briefs already in the
batch are left as they are.
"""
import pathlib
import shutil
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent.parent))
from partgen_lib.batch import Batch, load_config  # noqa: E402
from partgen_lib.rules import BRIEF_KEYS  # noqa: E402

TRIAL = "pictures_trial"
# The test set, by the batch each brief is in: clothing from close fitting to loose, which shows
# whether a garment hangs past the body, and a tail and horns, which are pictured on their own
TEST_SET = {
    "mystic_1": ["mage_robe", "monk_robe", "rune_skirt"],
    "tops_1": ["padded_gambeson", "leather_jacket", "work_coveralls"],
    "extensions_1": ["fox_tail"],
    "organic_1": ["ram_horns"],
}


def main():
    config = load_config()
    trial = Batch(config, TRIAL)
    if trial.path.exists():
        manifest = trial.load()
    else:
        trial.folder.mkdir(parents=True, exist_ok=True)
        manifest = {"batch": TRIAL, "briefs": []}
    known = {b["id"] for b in manifest["briefs"]}
    for source_name, ids in TEST_SET.items():
        source = Batch(config, source_name)
        for entry in source.load()["briefs"]:
            if entry["id"] not in ids or entry["id"] in known:
                continue
            brief = {k: v for k, v in entry.items() if k in BRIEF_KEYS}
            brief["from"] = source_name
            brief["review"] = {"brief": "keep", "pick": entry["review"]["pick"], "mesh": None,
                               "part": None}
            brief.update({"notes": {}, "images": list(entry["images"]), "mesh": None,
                          "part": None})
            images = source.folder / entry["id"] / "images"
            if images.exists():
                shutil.copytree(images, trial.folder / entry["id"] / "images",
                                dirs_exist_ok=True)
            manifest["briefs"].append(brief)
            print("copied %s from %s with %d pictures" % (entry["id"], source_name,
                                                          len(brief["images"])))
    trial.save(manifest)


if __name__ == "__main__":
    main()
