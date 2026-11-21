#!/usr/bin/env python3
"""Judges one run of verification/issue-42-star-map/capture.sh from the client's STARMAP lines (Issue #42)."""
import os
import re
import sys

out, finished = sys.argv[1], sys.argv[2] == "1"
tour = open(os.path.join(out, "tour.txt"), errors="replace").read().splitlines()
results = []


def check(name, ok, detail=""):
    results.append(bool(ok))
    print(("ok   " if ok else "FAIL ") + name + (": " + detail if detail else ""))


views = []
for line in tour:
    m = re.match(r"STARMAP view focus=(\S+) frame=(\S+) scale=(\d+) ship=(\S+) shipAt=(\S+) pages=(\d+) "
                 r"children=\[(.*?)\] lanes=(\d+) selection=(.*) confirmed=(\S+)$", line)
    if m:
        views.append({"focus": m.group(1), "frame": m.group(2), "scale": int(m.group(3)), "ship": m.group(4),
                      "children": [c.split("@")[0] for c in m.group(7).split(",") if c], "lanes": int(m.group(8)),
                      "selection": m.group(9), "confirmed": m.group(10)})


def views_of(focus):
    return [v for v in views if v["focus"] == focus]


def option(selection, preference):
    m = re.search(preference + r":(\S+)", selection)
    return m.group(1) if m else ""


def warps(text):
    return text.split("/")[0].split("+").count("WARP")


check("the harness finished", finished and any(l.startswith("STARMAP DONE") for l in tour))
check("the Endeavour was built and found", any("found Endeavour" in l for l in tour))
check("STAR MAP on the Helm's NAV page opened the map",
      any("KEY voidcraft.helm.star_map" in l and "pressed" in l for l in tour))

system = views_of("sol")
check("the map opened on Sol, in world metres at 1:100,000, with the ship at Earth",
      any(v["frame"] == "SPACE" and v["scale"] == 100000 and v["ship"] == "sol/earth" for v in system),
      str(system[0] if system else "no Sol view"))
check("Sol's level lists its planets and not the Moon, which is one level down",
      any("sol/mars" in v["children"] and "sol/earth" in v["children"] and "sol/earth/luna" not in v["children"]
          for v in system))

mars = [v["selection"] for v in system if v["selection"].startswith("sol/mars options=")]
check("Mars selected by Tab: FASTEST and SAFEST compared, each starting with the ascent from Earth's surface",
      any(option(s, "FASTEST").startswith("ASCENT+") and option(s, "SAFEST").startswith("ASCENT+") for s in mars),
      mars[-1] if mars else "")
confirmed = [v["confirmed"] for v in views if v["confirmed"] != "none"]
check("CONFIRM FASTEST set the ship's route, which every later view carries",
      any(c.startswith("sol/mars/FASTEST/CURRENT") for c in confirmed), confirmed[-1] if confirmed else "")
plan = [l for l in tour if l.startswith("STARMAP reply") and ("CURRENT" in l or "no confirmed route" in l)]
check("the server holds that route and tells a consumer it is CURRENT",
      any("check=CURRENT" in l for l in plan), plan[-1] if plan else "no nav plan reply")

earth = views_of("sol/earth")
check("Enter on Earth looked inside: Luna and Earth's two orbits",
      any({"sol/earth/luna", "sol/earth/orbit/upper", "sol/earth/orbit/low"} <= set(v["children"]) for v in earth))
orbit = views_of("sol/earth/orbit/low")
check("Enter on low orbit showed its surface targets on the surface charts",
      any(v["frame"] == "SURFACE_CHART" and "sol/earth/site/home" in v["children"] for v in orbit))
home = [v["selection"] for v in orbit if v["selection"].startswith("sol/earth/site/home options=")]
check("the Home Chart routes by ascent to low orbit and descent",
      any(option(s, "FASTEST").startswith("ASCENT+DESCENT") for s in home), home[-1] if home else "")

region = views_of("orion_arm/local_bubble")
check("Backspace three times reached the Local Bubble, in light-years, with its lanes",
      any(v["frame"] == "CELESTIAL" and v["lanes"] >= 3 for v in region))
check("the region lists Sol, Alpha Centauri and Barnard's Star, and not Vael, which nobody has charted",
      any(set(v["children"]) == {"sol", "centauri", "barnard"} for v in region),
      str(region[-1]["children"] if region else ""))
barnard = [v["selection"] for v in region if v["selection"].startswith("barnard options=")]
check("Barnard's Star: FASTEST warps once along the direct lane, SAFEST twice by Alpha Centauri",
      any(warps(option(s, "FASTEST")) == 1 and warps(option(s, "SAFEST")) == 2 for s in barnard),
      barnard[-1] if barnard else "")
check("the wheel zoomed the map", any(re.match(r"STARMAP SCROLL handled=true", l) for l in tour))
listing = [l[len("STARMAP LIST "):] for l in tour if l.startswith("STARMAP LIST ")]
check("L listed the same view as text, naming the frame and what the charts know",
      any(l.startswith("frame: celestial") for l in listing) and any("charted" in l for l in listing)
      and any(l.startswith("  fastest:") for l in listing), f"{len(listing)} lines")
check("closing the map put the Helm console back, still seated",
      any(l.startswith("STARMAP SCREEN after close HelmConsoleScreen") for l in tour))
shots = re.findall(r"^STARMAP shot (\S+)", "\n".join(tour), re.M)
present = [s for s in shots if os.path.exists(os.path.join(out, s + ".png"))]
check("every frame was taken and copied", bool(shots) and len(present) == len(shots), ", ".join(present))
video = os.path.join(out, "star-map.mp4")
check("the run was filmed", os.path.exists(video) and os.path.getsize(video) > 100_000,
      str(os.path.getsize(video)) + " bytes" if os.path.exists(video) else "no video")
print(f"{sum(results)}/{len(results)} checks passed")
sys.exit(0 if all(results) else 1)
