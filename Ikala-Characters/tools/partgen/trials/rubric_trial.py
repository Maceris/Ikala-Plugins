"""The rubric trial: each picture of the pictures_trial batch checked by Qwen3-VL 8B through
ComfyUI's Generate Text node, and each brief's best-scored pictures compared with the one picked
on the review page.

The model is asked for facts, not grades: what it sees, how many, what else is there, whether
anything is cut off. Asked to grade pictures 1 to 10 against a rubric, it gave nearly every
picture 9 or 10, a ram's whole head "alone" and two pairs of horns "a clean pair"; asked to count
the horns, it counted four. The scores are worked out here from its answers (see score).

    python trials/rubric_trial.py [--only id,...]

Run from tools/partgen with the ComfyUI venv's Python, like partgen.py. The model file is
qwen3vl_8b_int8_convrot.safetensors (Comfy-Org/Qwen3-VL) in ComfyUI's models/text_encoders.
Writes rubric.json in the batch: each picture's answers and score, and per brief the pick's place.
"""
import argparse
import json
import pathlib
import re
import shutil
import sys
import time

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent.parent))
from partgen_lib.batch import Batch, load_config  # noqa: E402
from partgen_lib.comfy import Comfy  # noqa: E402

TRIAL = "pictures_trial"
MODEL = "qwen3vl_8b_int8_convrot.safetensors"
RESULTS = "rubric.json"
INPUT_PREFIX = "partgen_rubric_"
# Long enough for the answers; the model stops well before
MAX_TOKENS = 400

LAYER_FACTS = """This picture should show a gray mannequin wearing one piece of clothing: \
{description}. Look at it carefully and answer with only a JSON object with these keys:
"matches": "yes", "partly" or "no": is the clothing {description}?
"extra": a list of every piece of clothing, shoe, jewelry, prop or hair in the picture that is \
not part of that, each in a few words (an empty list if there is none)
"head": the mannequin's head: "bare" if bald and gray, otherwise "hair", "hat", "covered" or \
"missing"
"hands": "bare" if gray and bare, "covered" if gloved or wrapped, "hidden" if sleeves hide them, \
"missing" if not in the picture
"feet": "bare" if gray and bare, "shoes" if in shoes or boots, "hidden" if the clothing hides \
them, "missing" if not in the picture
"cut_off": true if the picture's edge cuts off any of the clothing or the mannequin
"background": the background's color, in a word or two"""
PART_FACTS = """This picture should show {count} alone on a plain white background: \
{description}. Look at it carefully and answer with only a JSON object with these keys:
"matches": "yes", "partly" or "no": is it {description}?
"count": how many {noun} there are: count each one
"extra": a list of everything else in the picture besides the {noun}: bodies, heads, faces, \
stands, other objects (an empty list if there is none)
"cut_off": true if the picture's edge cuts off any of it
"background": the background's color, in a word or two"""
# Asked among the other questions, the model counted two pairs of horns as one pair; asked
# alone, it counted four. A part's count is asked on its own
COUNT = ("Count the {noun} in this picture, one by one, then say how many there are in all. "
         "Answer in one short line.")
# What a picture scores for each answer; the best picture scores most. Matching the description
# counts most: a clean picture of the wrong thing is no use
MATCHES = {"yes": 6, "partly": 3, "no": 0}
EXTRA = 2  # lost for each extra thing, down to none
EXTRA_MOST = 4
BARE = 1  # for each of head, hands and feet as they should be
WHOLE = 1  # not cut off
PLAIN = 1  # a white or gray background
RIGHT_COUNT = 3
HANDS_OK = ("bare", "hidden")
FEET_OK = ("bare", "hidden")
PLAIN_WORDS = ("white", "gray", "grey")


def rubric_kind(brief):
    return "layer" if brief["kind"] == "layer" else "part"


def noun_of(brief):
    """What a part is, counted: the last word of its name (ram_horns: horns)."""
    return brief["id"].rsplit("/", 1)[-1].rsplit("_", 1)[-1]


def wanted_count(brief):
    return 2 if "pair" in brief["description"].split() else 1


def prompt_for(brief):
    if rubric_kind(brief) == "layer":
        return LAYER_FACTS.format(description=brief["description"])
    noun = noun_of(brief)
    count = "one pair of " + noun if wanted_count(brief) == 2 else "one " + noun.rstrip("s")
    return PART_FACTS.format(count=count, noun=noun, description=brief["description"])


def rubric_workflow(image, prompt):
    return {
        "1": {"class_type": "CLIPLoader",
              "inputs": {"clip_name": MODEL, "type": "stable_diffusion", "device": "default"}},
        "2": {"class_type": "LoadImage", "inputs": {"image": image}},
        "3": {"class_type": "TextGenerate",
              "inputs": {"clip": ["1", 0], "prompt": prompt, "image": ["2", 0],
                         "max_length": MAX_TOKENS, "sampling_mode": "off",
                         "thinking": False}},
        "4": {"class_type": "PreviewAny", "inputs": {"source": ["3", 0]}},
    }


def parse(text):
    """The model's answers, or None if there are none that can be read."""
    found = re.search(r"\{.*\}", text, re.S)
    if not found:
        return None
    try:
        answer = json.loads(found.group(0))
    except ValueError:
        return None
    return answer if isinstance(answer, dict) and "matches" in answer else None


def score(brief, answer):
    """A picture's score from the model's answers (see the constants)."""
    total = MATCHES.get(str(answer.get("matches", "")).lower(), 0)
    extra = answer.get("extra") or []
    total += EXTRA_MOST - min(EXTRA_MOST, EXTRA * len(extra if isinstance(extra, list) else [1]))
    total += 0 if answer.get("cut_off") else WHOLE
    background = str(answer.get("background", "")).lower()
    total += PLAIN if any(word in background for word in PLAIN_WORDS) else 0
    if rubric_kind(brief) == "layer":
        total += BARE * (str(answer.get("head", "")).lower() == "bare")
        total += BARE * (str(answer.get("hands", "")).lower() in HANDS_OK)
        total += BARE * (str(answer.get("feet", "")).lower() in FEET_OK)
    else:
        try:
            count = int(answer.get("count"))
        except (TypeError, ValueError):
            count = None
        total += RIGHT_COUNT if count == wanted_count(brief) else 0
    return total


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--only", help="Brief ids or names, comma separated.")
    args = parser.parse_args()
    config = load_config()
    only = set(args.only.split(",")) if args.only else None
    batch = Batch(config, TRIAL)
    path = batch.folder / RESULTS
    results = json.loads(path.read_text(encoding="utf8")) if path.exists() else {}
    with Comfy(config) as comfy:
        for brief in batch.load()["briefs"]:
            name = brief["id"].rsplit("/", 1)[-1]
            if only and name not in only and brief["id"] not in only:
                continue
            prompt = prompt_for(brief)
            images = batch.brief_folder(brief["id"]) / "images"
            answers, scores = {}, {}
            start = time.time()
            for seed in brief["images"]:
                picture = images / ("%d.png" % seed)
                if not picture.exists():
                    continue
                staged = "%s%s_%d.png" % (INPUT_PREFIX, name, seed)
                shutil.copyfile(picture, pathlib.Path(config["comfy"]) / "input" / staged)
                text = "\n".join(comfy.texts(rubric_workflow(staged, prompt)))
                answer = parse(text)
                if answer is None:
                    print("%s %d: no answers in %r" % (name, seed, text[:200]))
                    continue
                if rubric_kind(brief) == "part":
                    said = "\n".join(comfy.texts(rubric_workflow(
                        staged, COUNT.format(noun=noun_of(brief)))))
                    numbers = re.findall(r"\d+", said)
                    answer["count"] = int(numbers[-1]) if numbers else None
                    answer["countSaid"] = said
                answers[seed] = answer
                scores[seed] = score(brief, answer)
            best = max(scores.values()) if scores else None
            top = sorted(s for s in scores if scores[s] == best)
            pick = brief["review"].get("pick")
            beaten_by = sum(v > scores[pick] for v in scores.values()) if pick in scores else None
            results[name] = {"kind": rubric_kind(brief), "pick": pick, "best": top,
                             "pickBeatenBy": beaten_by, "scores": {str(s): v for s, v in
                                                                   scores.items()},
                             "answers": {str(s): v for s, v in answers.items()},
                             "seconds": round(time.time() - start)}
            print("%s: pick %s scores %s, best %s at %s, %d s" % (
                name, pick, scores.get(pick), top, best, time.time() - start))
            path.write_text(json.dumps(results, indent=1), encoding="utf8")
    judged = [r for r in results.values() if r["pickBeatenBy"] is not None]
    if judged:
        print("picks among the best in %d of %d briefs, the only best in %d" % (
            sum(r["pickBeatenBy"] == 0 for r in judged), len(judged),
            sum(r["best"] == [r["pick"]] for r in judged)))


if __name__ == "__main__":
    main()
