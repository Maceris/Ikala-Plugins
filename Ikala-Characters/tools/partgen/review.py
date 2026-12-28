"""The review page for a partgen batch: keep or drop briefs, pick a concept image, and keep or
drop meshes and fitted parts. Every click is written to the batch's manifest straight away, where
the next stage's command reads it. partgen.py review <batch> starts it; stop it with Ctrl+C.

Clothing and body part images are shown zoomed in on where they were painted, from boxes
partgen.py works out from their masks; the Zoom switch shows them whole.
"""
import http.server
import json
import urllib.parse

from partgen_lib.batch import PREVIEWS

MARKS = {"brief": ("keep", "drop", None), "mesh": ("keep", "drop", None),
         "part": ("keep", "drop", None)}

PAGE = r"""<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width">
<title>Partgen review</title>
<style>
:root { --bg: #f4f4f2; --card: #fff; --text: #222; --muted: #6b6b6b; --line: #dcdcd8;
        --keep: #2f7d4f; --drop: #b23b3b; --pick: #2b62c4; }
@media (prefers-color-scheme: dark) {
  :root { --bg: #1b1c1e; --card: #26282b; --text: #e8e8e6; --muted: #9a9a96; --line: #3a3c40;
          --keep: #5bb784; --drop: #e07070; --pick: #6f9cf0; } }
body { margin: 0; background: var(--bg); color: var(--text); font: 14px/1.4 system-ui, sans-serif; }
header { position: sticky; top: 0; background: var(--bg); border-bottom: 1px solid var(--line);
         padding: 10px 16px; display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
header h1 { font-size: 16px; margin: 0 12px 0 0; }
.tab { border: 1px solid var(--line); background: var(--card); color: var(--text); border-radius: 6px;
       padding: 5px 10px; cursor: pointer; }
.tab.on { border-color: var(--pick); color: var(--pick); }
main { padding: 16px; display: grid; gap: 12px;
       grid-template-columns: repeat(auto-fill, minmax(320px, 1fr)); }
.card { background: var(--card); border: 1px solid var(--line); border-radius: 8px; padding: 12px; }
.card.keep { border-color: var(--keep); } .card.drop { opacity: .5; }
.id { font-weight: 600; } .meta { color: var(--muted); font-size: 12px; margin: 2px 0 8px; }
.note { font-size: 12px; color: var(--muted); font-style: italic; }
.imgs { display: grid; grid-template-columns: repeat(auto-fill, minmax(90px, 1fr)); gap: 6px; }
.imgs.views { grid-template-columns: repeat(3, 1fr); }
.imgs.shots { grid-template-columns: repeat(4, 1fr); }
.imgs img { width: 100%; border-radius: 4px; border: 2px solid transparent; display: block;
            background: #ccc; }
.zoom { position: relative; overflow: hidden; border-radius: 4px; border: 2px solid transparent;
        background: #ccc; }
.zoom img { position: absolute; border: 0; border-radius: 0; max-width: none; }
.picked .zoom { border-color: var(--pick); }
label.switch { margin-left: auto; color: var(--muted); display: flex; gap: 4px;
               align-items: center; cursor: pointer; }
.pickable img { cursor: pointer; } .picked img { border-color: var(--pick); }
.buttons { display: flex; gap: 6px; margin-top: 8px; }
button.mark { flex: 1; border: 1px solid var(--line); background: transparent; color: var(--text);
              border-radius: 6px; padding: 5px; cursor: pointer; }
button.keep.on { background: var(--keep); color: #fff; border-color: var(--keep); }
button.drop.on { background: var(--drop); color: #fff; border-color: var(--drop); }
.empty { color: var(--muted); }
</style></head><body>
<header><h1 id="title">Partgen</h1>
<label class="switch"><input type="checkbox" id="zoom"> Zoom</label></header>
<main id="cards"></main>
<script>
const STAGES = [
  ["briefs", "Briefs", b => true],
  ["images", "Images", b => b.review.brief === "keep" && b.images.length],
  ["meshes", "Meshes", b => b.mesh],
  ["parts", "Parts", b => b.part],
];
let manifest = null, shown = "", stage = localStorage.getItem("partgen.stage") || "briefs";
let zooms = {}, zoomed = localStorage.getItem("partgen.zoom") !== "off";
const zoomSwitch = document.getElementById("zoom");
zoomSwitch.checked = zoomed;
zoomSwitch.onchange = () => {
  zoomed = zoomSwitch.checked;
  localStorage.setItem("partgen.zoom", zoomed ? "on" : "off");
  render();
};

// An image cropped to a box of shares of it (left, top, right, bottom), keeping its shape
function cropped(img, box) {
  const [left, top, right, bottom] = box, width = right - left, height = bottom - top;
  const frame = document.createElement("div"); frame.className = "zoom";
  frame.style.aspectRatio = `${width} / ${height}`;
  img.style.width = `${100 / width}%`;
  img.style.left = `${-100 * left / width}%`;
  img.style.top = `${-100 * top / height}%`;
  frame.append(img);
  return frame;
}

async function mark(id, field, value) {
  await fetch("/mark", {method: "POST", body: JSON.stringify({id, field, value})});
  await load(true);
}

function buttons(b, field) {
  const div = document.createElement("div");
  div.className = "buttons";
  for (const value of ["keep", "drop"]) {
    const button = document.createElement("button");
    button.className = "mark " + value + (b.review[field] === value ? " on" : "");
    button.textContent = value === "keep" ? "Keep" : "Drop";
    button.onclick = () => mark(b.id, field, b.review[field] === value ? null : value);
    div.append(button);
  }
  return div;
}

function image(path, stamp) {
  const img = document.createElement("img");
  img.loading = "lazy";
  img.src = "/file?path=" + encodeURIComponent(path) + "&t=" + stamp;
  return img;
}

function card(b) {
  const div = document.createElement("div");
  const field = {briefs: "brief", meshes: "mesh", parts: "part"}[stage];
  div.className = "card " + (field ? (b.review[field] || "") : "");
  div.innerHTML = `<div class="id"></div><div class="meta"></div>`;
  div.querySelector(".id").textContent = b.id;
  div.querySelector(".meta").textContent = `${b.kind} ${b.layers ? "in " + b.layers.join(" + ")
      : b.layer ? "in " + b.layer : b.slots ? "for " + b.slots.join(" + ")
      : b.chain ? "on the " + b.chain + " chain" + (b.length ? ", " + b.length + " m" : "")
      : "on " + b.socket}` +
      (b.tags && b.tags.length ? " · " + b.tags.join(", ") : "");
  const text = document.createElement("div");
  text.textContent = b.description;
  div.append(text);
  if (stage === "parts" && b.extents) {
    // A body part's clothing form, and how its size was corrected
    const e = b.extents, bits = [e.bare ? "bare of clothing" : "form " + (e.form || "none")];
    if (e.clamped) bits.push(e.clamped + " vertices clamped");
    if (e.floor_scale) bits.push("stretched to the floor x" + e.floor_scale);
    if (e.hand_scale) bits.push("hand scaled x" + e.hand_scale);
    for (const [seam, n] of Object.entries(e.bridge_failed || {}))
      bits.push(`${n} faces missing from the bridge at ${seam}`);
    const n = document.createElement("div"); n.className = "note"; n.textContent = bits.join(" · ");
    div.append(n);
  }
  if (stage === "meshes" && b.mesh && b.mesh.checks) {
    // How whole the mesh is: scraps and loose pieces show here before they are fitted
    const c = b.mesh.checks;
    const n = document.createElement("div"); n.className = "note";
    n.textContent = `${c.parts} loose parts, ${c.sizableParts} sizable · largest ` +
        `${Math.round(c.largestShare * 100)}% of the area, ${Math.round(c.boxFill * 100)}% of ` +
        `the box · ${c.megabytes} MB`;
    div.append(n);
  }
  if (stage === "parts" && b.checks) {
    // The fit checks (see partgen_lib/fit.py's check_fit), worst over its meshes
    const all = Object.values(b.checks).flatMap(m => Object.values(m));
    if (all.length) {
      const most = k => Math.max(...all.map(c => c[k] || 0));
      const least = Math.min(...all.map(c => c.texels_per_meter || Infinity));
      const n = document.createElement("div"); n.className = "note";
      n.textContent = `folded ${most("folded_pct")}% · UV overlap ${most("uv_overlap_pct")}% · ` +
          `${least} texels/m` + (most("non_manifold_edges") ?
          ` · ${most("non_manifold_edges")} non-manifold edges` : "") +
          // Faces a garment's shell had still folded over after conforming (see shell_layer)
          (b.lineUp && b.lineUp.shell && b.lineUp.shell.folds_left ?
          ` · ${b.lineUp.shell.folds_left} faces left folded in the shell` : "");
      div.append(n);
    }
  }
  if (stage === "parts" && b.accessoryPoses) {
    // How far into the body its worst pose takes it, past how far it sits in at rest (see
    // blender/pose_accessory.py): shown, not judged
    let worst = null;
    for (const [file, poses] of Object.entries(b.accessoryPoses)) {
      const rest = (poses.rest || {}).inside_pct || 0;
      for (const [pose, p] of Object.entries(poses)) {
        const more = p.inside_pct - rest;
        if (pose !== "rest" && (!worst || more > worst.more)) worst = {file, pose, more, p};
      }
    }
    if (worst && worst.more > 0) {
      const n = document.createElement("div"); n.className = "note";
      n.textContent = `posed: ${worst.more.toFixed(1)}% more of it inside the body ${worst.pose}` +
          ` (${worst.p.deepest_mm} mm deep), ${worst.file}`;
      div.append(n);
    }
  }
  const note = (b.notes || {})[stage];
  if (note && typeof note === "string") {
    const n = document.createElement("div"); n.className = "note"; n.textContent = note;
    div.append(n);
  }
  if (stage === "images") {
    const grid = document.createElement("div"); grid.className = "imgs";
    const notes = (b.notes || {}).images || {};
    for (const seed of b.images) {
      const cell = document.createElement("div");
      cell.className = "pickable" + (b.review.pick === seed ? " picked" : "");
      const img = image(`${b.id}/images/${seed}.png`, "");
      cell.append(zoomed && zooms[b.id] ? cropped(img, zooms[b.id]) : img);
      const caption = document.createElement("div"); caption.className = "note";
      caption.textContent = seed + (notes[seed] ? " · " + notes[seed] : "");
      cell.append(caption);
      cell.onclick = () => mark(b.id, "pick", b.review.pick === seed ? null : seed);
      grid.append(cell);
    }
    // The back picture made from the pick (partgen backs), zoomed on the front's box turned round
    const back = (b.backs || {})[b.review.pick];
    if (back !== undefined) {
      const cell = document.createElement("div");
      const img = image(`${b.id}/images/back_${back}.png`, "");
      const z = zooms[b.id];
      cell.append(zoomed && z ? cropped(img, [1 - z[2], z[1], 1 - z[0], z[3]]) : img);
      const caption = document.createElement("div"); caption.className = "note";
      caption.textContent = `back ${back}, from ${b.review.pick}`;
      cell.append(caption);
      grid.append(cell);
    }
    div.append(grid);
  } else if (stage === "meshes" || stage === "parts") {
    const grid = document.createElement("div"); grid.className = "imgs views";
    for (let i = 0; i < 3; i++) {
      grid.append(stage === "meshes" ? image(`${b.id}/${b.mesh.views}/view_${i}.png`, b.mesh.file)
                                     : image(`${b.id}/${b.previews || "fit"}/preview_${i}.png`, b.part));
    }
    div.append(grid);
    // The part in the editor, on each mannequin, from partgen capture
    for (const [variant, shots] of Object.entries(stage === "parts" && b.captures || {})) {
      const label = document.createElement("div"); label.className = "note";
      label.textContent = "In the editor, " + variant;
      const row = document.createElement("div"); row.className = "imgs shots";
      for (const shot of shots) row.append(image(`${b.id}/${shot}`, b.capturedAt || ""));
      div.append(label, row);
    }
  }
  if (field) div.append(buttons(b, field));
  return div;
}

function render() {
  document.getElementById("title").textContent = "Partgen · " + manifest.batch;
  const header = document.querySelector("header");
  header.querySelectorAll(".tab").forEach(t => t.remove());
  for (const [key, label, show] of STAGES) {
    const tab = document.createElement("button");
    tab.className = "tab" + (key === stage ? " on" : "");
    tab.textContent = `${label} (${manifest.briefs.filter(show).length})`;
    tab.onclick = () => { stage = key; localStorage.setItem("partgen.stage", key); render(); };
    header.append(tab);
  }
  const cards = document.getElementById("cards");
  cards.replaceChildren();
  const show = STAGES.find(s => s[0] === stage)[2];
  const list = manifest.briefs.filter(show);
  if (!list.length) cards.innerHTML = `<div class="empty">Nothing at this stage yet.</div>`;
  for (const b of list) cards.append(card(b));
}

async function load(force) {
  const text = await (await fetch("/manifest")).text();
  if (force || text !== shown) { shown = text; manifest = JSON.parse(text); render(); }
}
fetch("/zooms").then(r => r.json()).then(z => { zooms = z; load(true); });
setInterval(load, 4000);
</script></body></html>
"""


def with_previews(manifest, folder):
    """The manifest with where each fitted part's preview renders are filled in: armor's are in a
    folder in "fit" named for its part, which entries may not say (see PREVIEWS)."""
    for entry in manifest["briefs"]:
        if entry.get("part") and PREVIEWS not in entry:
            own = "fit/" + entry["part"].rsplit("/", 1)[-1]
            if (folder / entry["id"] / own / "preview_0.png").is_file():
                entry[PREVIEWS] = own
    return manifest


def serve(batch, port, zooms=None):
    """Serve the review page for a batch; zooms are the boxes to crop each brief's images to."""
    folder = batch.folder.resolve()
    zoom_body = json.dumps(zooms or {}).encode("utf8")

    class Handler(http.server.BaseHTTPRequestHandler):
        def send(self, code, body, kind):
            self.send_response(code)
            self.send_header("Content-Type", kind)
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(body)

        def do_GET(self):
            url = urllib.parse.urlparse(self.path)
            if url.path == "/":
                self.send(200, PAGE.encode("utf8"), "text/html; charset=utf-8")
            elif url.path == "/zooms":
                self.send(200, zoom_body, "application/json")
            elif url.path == "/manifest":
                shown = with_previews(batch.load(), folder)
                self.send(200, json.dumps(shown).encode("utf8"), "application/json")
            elif url.path == "/file":
                relative = urllib.parse.parse_qs(url.query).get("path", [""])[0]
                path = (folder / relative).resolve()
                if folder not in path.parents or not path.is_file():
                    self.send(404, b"not found", "text/plain")
                else:
                    self.send(200, path.read_bytes(), "image/png")
            else:
                self.send(404, b"not found", "text/plain")

        def do_POST(self):
            if self.path != "/mark":
                self.send(404, b"not found", "text/plain")
                return
            body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            field, value = body["field"], body["value"]
            if field == "pick":
                valid = value is None or isinstance(value, int)
            else:
                valid = value in MARKS.get(field, ())
            if not valid:
                self.send(400, b"bad mark", "text/plain")
                return

            def change(entry):
                # A new pick's mesh is yet to be made: the old mark was for the old picture's
                if field == "pick" and entry["review"]["pick"] != value:
                    entry["review"]["mesh"] = None
                entry["review"][field] = value

            batch.update(body["id"], change)
            self.send(200, b"{}", "application/json")

        def log_message(self, *args):
            pass

    server = http.server.ThreadingHTTPServer(("127.0.0.1", port), Handler)
    print("Reviewing %s at http://127.0.0.1:%d (Ctrl+C to stop)" % (batch.folder, port), flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
