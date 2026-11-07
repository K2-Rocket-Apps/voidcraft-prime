#!/usr/bin/env bash
#
# Live evidence for the transporter's ship-to-ship transport from a real development client with its
# integrated server, filmed (ADR-0152 Amendments 4, 17 and 24). The harness types /voidcraftdev space go,
# spawns an Endeavour and a Strake off her bow, right-clicks the Endeavour's Transporter Operations console,
# waits for the Strake on the SHIPS tab (her sensors must find her), clicks that row, locks, energizes self
# and walks onto the pad, and is beamed aboard the Strake.
#
# Copies TransporterTour.java.txt into the client source tree for one run and takes it out again, as the
# other tours do. Decides each check from the client's own log (TRANSPORTERTOUR lines). README.md lists them.
#
# Usage: verification/transporter-tour/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg)
#   TRANSPORTER_TOUR_TIMEOUT  seconds before the run is abandoned (default 2400)
#   TRANSPORTER_TOUR_DISPLAY  the Xvfb display (default :89)
#   TRANSPORTER_TOUR_REAL_DISPLAY=1  use this machine's own $DISPLAY (a real GPU) instead of starting Xvfb
#   TRANSPORTER_TOUR_MODS     a directory of extra mod jars (Sodium, Iris) to put in run/mods for this run
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/transporter-tour}"
log="${out}/client.log"
timeout_seconds="${TRANSPORTER_TOUR_TIMEOUT:-2400}"
display_number="${TRANSPORTER_TOUR_DISPLAY:-:89}"
real_display="${TRANSPORTER_TOUR_REAL_DISPLAY:-0}"
extra_mods="${TRANSPORTER_TOUR_MODS:-}"
added_mods=()
here="${root}/verification/transporter-tour"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/transporter/TransporterTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/transporter-tour.mp4" "${out}/tour.txt"
bootstrap_backup="$(mktemp)"
cp "${bootstrap}" "${bootstrap_backup}"
launcher_pid=""
process_group=""
xvfb_pid=""
ffmpeg_pid=""

restore() {
    [ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3
    if [ -n "${process_group}" ]; then
        kill -TERM "-${process_group}" 2>/dev/null
        sleep 5
        kill -KILL "-${process_group}" 2>/dev/null
    fi
    [ -n "${xvfb_pid}" ] && kill "${xvfb_pid}" 2>/dev/null
    rm -f "${harness}"
    cp "${bootstrap_backup}" "${bootstrap}"
    rm -f "${bootstrap_backup}"
    for jar in "${added_mods[@]}"; do rm -f "run/mods/${jar}"; done
}
trap restore EXIT

cp "${here}/TransporterTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.transporter.TransporterTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/transporter-tour run/screenshots
mkdir -p run/mods
if [ -n "${extra_mods}" ]; then
    for jar in "${extra_mods}"/*.jar; do
        [ -e "${jar}" ] || continue
        name="$(basename "${jar}")"
        [ -e "run/mods/${name}" ] && continue
        cp "${jar}" "run/mods/${name}"
        added_mods+=("${name}")
        echo "==> added ${name} for this run"
    done
fi
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:8
narrator:0
tutorialStep:none
OPTIONS

if [ "${real_display}" = "1" ]; then
    [ -n "${DISPLAY:-}" ] || { echo "FAIL: TRANSPORTER_TOUR_REAL_DISPLAY=1 needs DISPLAY set" >&2; exit 1; }
    echo "==> using this machine's display ${DISPLAY} (no Xvfb)"
else
    Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out}/xvfb.log" 2>&1 &
    xvfb_pid=$!
    sleep 2
    export DISPLAY="${display_number}"
fi

echo "==> launching the development client with the transporter tour installed on ${DISPLAY}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    -Dvoidcraft.bridgeDiagnostics=true \
    > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
finished=1
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "TRANSPORTERTOUR (DONE|FAILED) " "${log}" 2>/dev/null; do
    if ! kill -0 "${launcher_pid}" 2>/dev/null; then
        echo "FAIL: the client exited before the harness finished" >&2
        tail -40 "${log}" >&2
        finished=0
        break
    fi
    if (( SECONDS > deadline )); then
        echo "FAIL: timed out after ${timeout_seconds}s" >&2
        tail -40 "${log}" >&2
        finished=0
        break
    fi
    if [ "${recording}" -eq 0 ] && grep -q "TRANSPORTERTOUR command /voidcraftdev space go" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 12 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/transporter-tour.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
        echo "==> recording to ${out}/transporter-tour.mp4"
    fi
    sleep 2
done
sleep 4
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

grep -E "TRANSPORTERTOUR" "${log}" | sed 's/^.*TRANSPORTERTOUR/TRANSPORTERTOUR/' > "${out}/tour.txt"
for name in $(sed -n 's/^TRANSPORTERTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    [ -s "run/screenshots/${name}.png" ] && cp "run/screenshots/${name}.png" "${out}/${name}.png"
done

python3 - "${out}" "${finished}" <<'PY'
import os, re, sys
out, finished = sys.argv[1], sys.argv[2] == "1"
tour = open(os.path.join(out, "tour.txt")).read()
results = []

def check(name, ok, detail=""):
    results.append(ok)
    print(("ok   " if ok else "FAIL ") + name + (": " + detail if detail else ""))

check("the harness finished", finished and "TRANSPORTERTOUR DONE" in tour, "" if finished else "no DONE line")
where = re.search(r"TRANSPORTERTOUR in (\S+) at", tour)
check("the player was in voidcraft:space", bool(where) and where.group(1) == "voidcraft:space",
      where.group(1) if where else "no position line")
check("an Endeavour was spawned and found", "found Endeavour ship" in tour)
check("a Strake was spawned off her bow and reached the client", "found Strake ship" in tour)
opened = re.search(r"TRANSPORTERTOUR console opened (\S+)", tour)
check("right-clicking the console opened the Transporter Operations screen",
      bool(opened) and opened.group(1) == "TransporterConsoleScreen", opened.group(1) if opened else "no line")
def reached(label):
    # Whole lines only: "not reached LOCKED" must never pass for "reached LOCKED".
    return re.search(r"^TRANSPORTERTOUR reached " + re.escape(label) + r"$", tour, re.M) is not None

check("her sensors put the Strake on the SHIPS tab, choosable", reached("the Strake on the SHIPS tab"))
ring = re.search(r"^TRANSPORTERTOUR view ring stage=(\S+) target=(-?\d+)", tour, re.M)
ring_drawn = re.search(r"^TRANSPORTERTOUR ring contacts drawn (\d+)$", tour, re.M)
check("clicking her contact on the hologram's ring chose her", bool(ring) and ring.group(2) != "0",
      (ring_drawn.group(0) + "; " if ring_drawn else "no ring line; ") + (ring.group(0)[:120] if ring else "no view line"))
zooms = [float(z) for z in re.findall(r"^TRANSPORTERTOUR arrival \d+ zoom ([0-9.]+)$", tour, re.M)]
check("the chosen ship arrived in the hologram, not cut to: its zoom came in from farther out to framed",
      len(zooms) >= 3 and min(zooms) < 0.95 and abs(zooms[-1] - 1.0) < 0.02,
      "zoom " + " ".join(f"{z:.2f}" for z in zooms))
chosen = re.search(r"TRANSPORTERTOUR view chosen stage=(\S+) target=(-?\d+)", tour)
check("clicking her row chose her as the destination", bool(chosen) and chosen.group(2) != "0",
      chosen.group(0) if chosen else "no view line")
own_pad = re.search(r"^TRANSPORTERTOUR landing on her pad (\d+) of (\d+)$", tour, re.M)
site = re.search(r"^TRANSPORTERTOUR markers (\d+) nearest green (-?\d+) at (\d+) m$", tour, re.M)
check("a landing place on the Strake was chosen: her pad, or the nearest green landing site",
      bool(own_pad) or (bool(site) and int(site.group(2)) >= 0),
      own_pad.group(0) if own_pad else site.group(0) if site else "no pad or marker line")
locked = re.findall(r"^TRANSPORTERTOUR view locked .*$", tour, re.M)
check("LOCK reached LOCKED", reached("LOCKED"), locked[0][:160] if locked else "no view line")
guides = dict(re.findall(r"^TRANSPORTERTOUR guide (\S+) step=(\S+ hint=\S+)$", tour, re.M))
check("the console's guide walked the steps: where to, then lock, then energize",
      guides.get("ships", "").startswith("SELECT") and guides.get("chosen", "").startswith("LOCK")
      and guides.get("locked", "").startswith("ENERGIZE"),
      "; ".join(f"{k}: {v}" for k, v in guides.items() if k in ("ships", "chosen", "locked")))
check("before the first ENERGIZE the guide named the shut shield face (REQUEST WINDOW)",
      guides.get("locked", "").endswith("hint=window"), guides.get("locked", "no locked guide line"))
refused = re.search(r"^TRANSPORTERTOUR view refused .* fault=(\S+) ", tour, re.M)
check("a first ENERGIZE that did not beam named its reason on the console",
      refused is None or refused.group(1) != "none",
      "beamed on the first ENERGIZE" if refused is None else "fault=" + refused.group(1))
paths = re.findall(r"^TRANSPORTERTOUR path exit=(-?\d+) open=(\w+) entry=(-?\d+) open=(\w+)$", tour, re.M)
if refused is not None and refused.group(1).startswith("SHIELD_BLOCKED"):
    last = paths[-1] if paths else None
    check("REQUEST WINDOW opened every shield face the beam crosses",
          bool(last) and (last[0] == "-1" or last[1] == "true") and (last[2] == "-1" or last[3] == "true"),
          "path " + " ".join(last) if last else "no path line")
where = re.findall(r"^TRANSPORTERTOUR player aboard .*$", tour, re.M)
check("ENERGIZE SELF beamed the player aboard the Strake", reached("aboard the Strake"),
      where[0] if where else "no arrival line")
audits = re.findall(r"^TRANSPORTERTOUR audit (\S+) lines=(\d+) overlaps=(\d+) cut=(\d+)$", tour, re.M)
overlapping = [a for a in audits if a[2] != "0"]
empty = [a for a in audits if a[1] == "0"]
check("no line of the console's text was drawn over another, in frames whose text was read",
      bool(audits) and not overlapping and not empty,
      f"{len(audits)} frames audited, {len(empty)} read empty" if not overlapping else
      "; ".join(re.findall(r"^TRANSPORTERTOUR audit \S+ overlap (.*)$", tour, re.M)[:4]))
tab_labels = {"SHIPS", "PADS", "CREW SIGNALS", "LIFE SIGNS", "INHIBITORS", "STATIONS", "BEACONS"}
cut_tabs = [c for c in re.findall(r"^TRANSPORTERTOUR audit \S+ cut (.*)$", tour, re.M) if c in tab_labels]
check("every tab label was drawn whole", bool(audits) and not cut_tabs, ", ".join(sorted(set(cut_tabs))))
shots = re.findall(r"^TRANSPORTERTOUR shot (\S+)", tour, re.M)
present = [s for s in shots if os.path.exists(os.path.join(out, s + ".png")) and os.path.getsize(os.path.join(out, s + ".png")) > 0]
check("every frame was taken and copied", len(shots) > 0 and len(present) == len(shots), f"{len(present)}/{len(shots)}")
video = os.path.join(out, "transporter-tour.mp4")
check("the run was filmed", os.path.exists(video) and os.path.getsize(video) > 100_000,
      str(os.path.getsize(video)) + " bytes" if os.path.exists(video) else "no video")
for line in re.findall(r"^TRANSPORTERTOUR frames (.*)$", tour, re.M):
    # Recorded, not judged: under Xvfb this is software rendering, and no frame-time claim is made from it.
    print("info " + line)
print(f"{sum(results)}/{len(results)} checks passed")
sys.exit(0 if all(results) else 1)
PY
