"""Each block's colour as its texture shows it: the mean of its model's faces, in linear light, weighted by what is not
see-through. Writes the lines of modules/voidcraft-bootstrap/src/main/resources/voidcraft/far-hull-colours.properties.

    python scripts/far_hull_colours.py MINECRAFT_1.20.1_CLIENT.jar modules/*/src/main/resources
"""
import io, json, sys, zipfile, pathlib
from PIL import Image
jar = zipfile.ZipFile(sys.argv[1]); roots = [pathlib.Path(p) for p in sys.argv[2:]]
def read(ns, kind, path, ext):
    rel = f"assets/{ns}/{kind}/{path}.{ext}"
    for r in roots:
        if (r / rel).exists(): return (r / rel).read_bytes()
    try: return jar.read(rel)
    except KeyError: return None
def split(i): return tuple(i.split(":", 1)) if ":" in i else ("minecraft", i)
def textures(model):
    found, seen = {}, 0; faces = None
    while model and seen < 12:
        raw = read(*[split(model)[0], "models", split(model)[1], "json"]); seen += 1
        if raw is None: break
        m = json.loads(raw)
        for k, v in m.get("textures", {}).items(): found.setdefault(k, v)
        if faces is None and m.get("elements"): faces = [f["texture"] for e in m["elements"] for f in e.get("faces", {}).values()]
        model = m.get("parent")
    out = []
    for t in faces or ["#" + k for k in found if k != "particle"] or ["#particle"]:
        n = 0
        while t.startswith("#") and n < 9: t = found.get(t[1:], ""); n += 1
        if t and not t.startswith("#"): out.append(t)
    return out
cache = {}
lin = [((c / 255) / 12.92 if c <= 10 else ((c / 255 + .055) / 1.055) ** 2.4) for c in range(256)]
def mean(t):
    if t not in cache:
        raw = read(split(t)[0], "textures", split(t)[1], "png"); cache[t] = None
        if raw:
            im = Image.open(io.BytesIO(raw)).convert("RGBA"); im = im.crop((0, 0, im.width, min(im.height, im.width))); s = [0.0] * 4
            for r, g, b, a in zip(*[iter(im.tobytes())] * 4): w = a / 255; s[0] += lin[r] * w; s[1] += lin[g] * w; s[2] += lin[b] * w; s[3] += w
            if s[3]: cache[t] = [c / s[3] for c in s[:3]]
    return cache[t]
def first(state):
    if "variants" in state: v = next(iter(state["variants"].values()))
    elif state.get("multipart"): v = state["multipart"][0]["apply"]
    else: return None
    return (v[0] if isinstance(v, list) else v).get("model")
ids = {("minecraft", n.split("/")[-1][:-5]) for n in jar.namelist() if n.startswith("assets/minecraft/blockstates/") and n.endswith(".json")}
for r in roots: ids |= {(p.parts[-3], p.stem) for p in r.glob("assets/*/blockstates/*.json")}
def enc(c): return round(255 * (c * 12.92 if c <= .0031308 else 1.055 * c ** (1 / 2.4) - .055))
n = 0
for ns, path in sorted(ids):
    raw = read(ns, "blockstates", path, "json"); model = first(json.loads(raw)) if raw else None
    got = [m for m in map(mean, textures(model)) if m] if model else []
    if got: n += 1; print(f"{ns}\\:{path}=" + "".join(f"{enc(sum(c) / len(got)):02x}" for c in zip(*got)))
print(n, "of", len(ids), file=sys.stderr)
