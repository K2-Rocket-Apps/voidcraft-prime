#!/usr/bin/env bash
#
# Live acceptance for the appearance tool, from a real development client with its integrated server. The harness
# (AppearanceTour.java.txt) builds a stone wall in a superflat world and, acting only through a player's clicks, keys
# and the panel's own widgets: restyles a block from the off hand, restores it with sneak + right-click, opens the
# panel, previews and applies a 5x5x5 box, marks corners with left-clicks and restyles the whole wall from the air,
# replaces, holes, repairs and breaks restyled blocks, restyles a block of a Valkyrien Skies drone and then turns and
# moves her with /vs teleport, saves and reopens the world, restyles a 32,000-block volume while timing the
# server's ticks, and restores the wall from its corners. Every outcome is read from both the integrated server's
# chunk records and the client's own records and mesher.
#
# Copies AppearanceTour.java.txt into the client source tree for one run and takes it out again, as the other tours
# do. Decides each check from the client's log (APPEARTOUR lines) and from the frames.
#
# Usage: verification/appearance-tool/capture.sh [out-dir]   (needs JDK 17, Xvfb, python3 with Pillow)
#   APPEARANCE_TOUR_TIMEOUT  seconds before the run is abandoned (default 1800)
#   APPEARANCE_TOUR_DISPLAY  the Xvfb display (default :91)
#   APPEARANCE_TOUR_KEEP=1   copy the frames into verification/appearance-tool/captures/
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/appearance-tool}"
log="${out}/client.log"
timeout_seconds="${APPEARANCE_TOUR_TIMEOUT:-1800}"
display_number="${APPEARANCE_TOUR_DISPLAY:-:91}"
here="${root}/verification/appearance-tool"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/appearance/AppearanceTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/tour.txt"
bootstrap_backup="$(mktemp)"
cp "${bootstrap}" "${bootstrap_backup}"
launcher_pid=""
process_group=""
xvfb_pid=""

restore() {
    if [ -n "${process_group}" ]; then
        kill -TERM "-${process_group}" 2>/dev/null
        sleep 5
        kill -KILL "-${process_group}" 2>/dev/null
    fi
    [ -n "${xvfb_pid}" ] && kill "${xvfb_pid}" 2>/dev/null
    rm -f "${harness}"
    cp "${bootstrap_backup}" "${bootstrap}"
    rm -f "${bootstrap_backup}"
}
trap restore EXIT

cp "${here}/AppearanceTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.appearance.AppearanceTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/appearance-tour run/screenshots
mkdir -p run
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:8
narrator:0
tutorialStep:none
OPTIONS

Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out}/xvfb.log" 2>&1 &
xvfb_pid=$!
sleep 2
export DISPLAY="${display_number}"

echo "==> launching the development client with the appearance tour installed on ${DISPLAY}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

finished=1
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "APPEARTOUR (DONE|DONE-WITH-FAILURES) " "${log}" 2>/dev/null; do
    if ! kill -0 "${launcher_pid}" 2>/dev/null; then
        echo "FAIL: the client exited before the harness finished" >&2
        tail -60 "${log}" >&2
        finished=0
        break
    fi
    if (( SECONDS > deadline )); then
        echo "FAIL: timed out after ${timeout_seconds}s" >&2
        tail -60 "${log}" >&2
        finished=0
        break
    fi
    sleep 2
done
sleep 4

grep -E "APPEARTOUR" "${log}" | sed 's/^.*APPEARTOUR/APPEARTOUR/' > "${out}/tour.txt"
for name in $(sed -n 's/^APPEARTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    [ -s "run/screenshots/${name}.png" ] && cp "run/screenshots/${name}.png" "${out}/${name}.png"
done
if [ "${APPEARANCE_TOUR_KEEP:-0}" = "1" ]; then
    mkdir -p "${here}/captures"
    for frame in "${out}"/*.png; do
        [ -e "${frame}" ] || continue
        python3 -c "from PIL import Image; import sys; Image.open(sys.argv[1]).convert('RGB').save(sys.argv[2], quality=85)" \
            "${frame}" "${here}/captures/$(basename "${frame%.png}").jpg"
    done
    cp "${out}/tour.txt" "${here}/captures/tour.txt"
fi

python3 - "${out}" "${finished}" <<'PY'
import os, re, sys
from PIL import Image
out, finished = sys.argv[1], sys.argv[2] == "1"
tour = open(os.path.join(out, "tour.txt")).read()
results = []

def check(name, ok, detail=""):
    results.append(ok)
    print(("ok   " if ok else "FAIL ") + name + (": " + detail if detail else ""))

def count(name, test):
    """Pixels passing a colour test in the middle of the view: the held items, the hotbar and the panels are
    outside it, so only the world is counted."""
    path = os.path.join(out, name + ".png")
    if not os.path.exists(path):
        return -1
    image = Image.open(path).convert("RGB")
    w, h = image.size
    middle = image.crop((int(w * 0.18), int(h * 0.05), int(w * 0.72), int(h * 0.72)))
    return sum(1 for pixel in middle.getdata() if test(*pixel))

# A lit gold face is about (190, 165, 50), the brightest (255, 236, 79).
gold = lambda r, g, b: r > 150 and g > 120 and b < 80 and r - b > 100
lapis = lambda r, g, b: b > 120 and b - r > 70 and b - g > 40
diamond = lambda r, g, b: g > 150 and b > 150 and r < 140 and g - r > 50
planks = lambda r, g, b: 140 < r < 210 and 100 < g < 170 and 50 < b < 110 and r - b > 60

check("the harness finished", finished and re.search(r"^APPEARTOUR DONE", tour, re.M) is not None)
for name, verdict, detail in re.findall(r"^APPEARTOUR check (\S+) (ok|FAIL) ?(.*)$", tour, re.M):
    check("harness: " + name.replace("_", " "), verdict == "ok", detail)
before = count("01-before", gold)
after = count("02-offhand-gold", gold)
check("frame: the off-hand restyle puts gold on screen", before >= 0 and after > before + 2000,
      f"{before} -> {after} gold pixels")
restored = count("03-restored", gold)
check("frame: sneak + right-click takes it off again", 0 <= restored < after - 2000, f"{restored} gold pixels")
preview = count("04-panel-preview", lapis)
check("frame: the preview shows lapis behind the open panel", preview > 2000, f"{preview} lapis pixels")
box = count("05-box-lapis", lapis)
check("frame: the applied box is lapis in the world", box > 4000, f"{box} lapis pixels")
wall = count("07-corners-diamond", diamond)
check("frame: the corners restyle the wall diamond", wall > 8000, f"{wall} diamond pixels")
ship = count("08-ship-gold", gold)
check("frame: the drone's restyled blocks are gold", ship > 1000, f"{ship} gold pixels")
turned = count("09-ship-turned", gold)
check("frame: still gold after she was turned and moved", turned > 1000, f"{turned} gold pixels")
reloaded = count("10-after-reload", diamond)
check("frame: the wall is diamond after the world was reopened", reloaded > 6000, f"{reloaded} diamond pixels")
bulk = count("11-bulk-planks", planks)
check("frame: the 32,000-block volume is planks", bulk > 5000, f"{bulk} plank pixels")
plain = count("12-restored-wall", diamond)
check("frame: the restored wall shows no diamond", 0 <= plain < 500, f"{plain} diamond pixels")
timing = re.search(r"^APPEARTOUR bulk sweep: (\d+) client ticks observed, slowest server tick (\S+) ms", tour, re.M)
print("measure bulk sweep: " + (timing.group(0) if timing else "not recorded"))
shots = re.findall(r"^APPEARTOUR shot (\S+)", tour, re.M)
present = [s for s in shots if os.path.exists(os.path.join(out, s + ".png"))]
check("every frame was taken and copied", len(shots) > 0 and len(present) == len(shots),
      f"{len(present)}/{len(shots)}")
print(f"{sum(results)}/{len(results)} checks passed")
sys.exit(0 if all(results) else 1)
PY
