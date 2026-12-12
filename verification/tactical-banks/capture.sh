#!/usr/bin/env bash
#
# Live evidence for the Tactical console's Banks page (Issue #272, ADR-0071), from a real development
# client on the Endeavour.
#
# Copies BanksTour.java.txt into the client source tree for one run and takes it out again, and films
# the run. The harness only presses keys; every assertion below is read from the server's own answers:
# the `voidcraft/fire-result` lines (INFO because the run passes -Dvoidcraft.bridgeDiagnostics=true)
# and the `/voidcraftdev inspect component` replies, split into beats by the harness's BANKSTOUR
# markers. See README.md for the list.
#
# Usage: verification/tactical-banks/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/tactical-banks}"
log="${out}/client.log"
timeout_seconds="${BANKS_TOUR_TIMEOUT:-1500}"
display_number="${BANKS_TOUR_DISPLAY:-:91}"
here="${root}/verification/tactical-banks"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/BanksTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/tactical-banks.mp4" "${out}/tour.txt"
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
}
trap restore EXIT

cp "${here}/BanksTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.bridge.BanksTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/tactical-banks run/screenshots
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

echo "==> launching the development client with the Banks tour installed on ${DISPLAY}"
setsid ./gradlew runClient -Dvoidcraft.tactical.layout=classic --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    -Dvoidcraft.bridgeDiagnostics=true > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "BANKSTOUR (DONE|FAILED)" "${log}" 2>/dev/null; do
    if ! kill -0 "${launcher_pid}" 2>/dev/null; then
        echo "FAIL: the client exited before the harness finished" >&2
        tail -40 "${log}" >&2
        exit 1
    fi
    if (( SECONDS > deadline )); then
        echo "FAIL: timed out after ${timeout_seconds}s" >&2
        tail -40 "${log}" >&2
        exit 1
    fi
    if [ "${recording}" -eq 0 ] && grep -q "BANKSTOUR found Endeavour" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 12 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/tactical-banks.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
        echo "==> recording to ${out}/tactical-banks.mp4"
    fi
    sleep 2
done
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

if grep -q "BANKSTOUR FAILED" "${log}"; then
    echo "FAIL: the harness reported a failure" >&2
    grep "BANKSTOUR" "${log}" >&2
    exit 1
fi
# Screenshot.grab writes asynchronously; give the last one a moment.
sleep 3
# The harness's own lines and the server's answers, in log order: the assertions read only this.
# -a: a client log can carry a stray control byte, and grep must not stop at it. Each prefix is
# stripped by its own anchor: one greedy alternation would cut "bank fire result" to "fire result".
grep -a -E "BANKSTOUR|\(voidcraft/fire-result\) " "${log}" \
    | sed -E 's/^.*(BANKSTOUR)/\1/; s/^.*\(voidcraft\/fire-result\) //' > "${out}/tour.txt"
missing=0
for name in $(sed -n 's/^BANKSTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    if [ -s "run/screenshots/${name}.png" ]; then
        cp "run/screenshots/${name}.png" "${out}/${name}.png"
    else
        echo "FAIL: run/screenshots/${name}.png is missing or empty" >&2
        missing=1
    fi
done

python3 - "${out}/tour.txt" <<'PY'
import re, sys

lines = open(sys.argv[1]).read().splitlines()
failures = []

def check(ok, what):
    print(("ok   " if ok else "FAIL ") + what)
    if not ok:
        failures.append(what)

# Split into beats on the harness's markers; every other line belongs to the beat before it.
beats = {}
current = "setup"
for line in lines:
    m = re.match(r"BANKSTOUR beat (\S+)", line)
    if m:
        current = m.group(1)
        beats.setdefault(current, [])
        continue
    beats.setdefault(current, []).append(line)

COUNTS = ["FIRED", "HIT", "NOT_BEARING", "COOLING", "RELOADING", "NO_POWER", "OWN_HULL", "OFFLINE", "HELD",
          "NO_TARGET"]
SALVO = re.compile(r"bank fire result for \S+ on ship \d+: SalvoResult\[sequence=(\d+), selector=(.*?), "
                   r"refused=(Optional\[\w+\]|Optional\.empty), banks=\[(.*)\]\]$")
ROW = re.compile(r"Bank\[bank=WeaponBank\[family=(\w+), sector=(\w+)\], counts=\[([0-9, ]+)\]\]")

# Every bank fire the server answered, by its command sequence: the beat it was first answered in,
# and its last line, since a shot's HIT is counted when the shot resolves, a few ticks after it fired.
ANSWERS = {}
current = "setup"
for line in lines:
    m = re.match(r"BANKSTOUR beat (\S+)", line)
    if m:
        current = m.group(1)
        continue
    m = SALVO.search(line)
    if not m:
        continue
    rows = {}
    for family, sector, counts in ROW.findall(m.group(4)):
        rows[(family, sector)] = dict(zip(COUNTS, [int(v) for v in counts.split(",")]))
    sequence = int(m.group(1))
    beat = ANSWERS.get(sequence, {}).get("beat", current)
    ANSWERS[sequence] = {"beat": beat, "selector": m.group(2), "refused": m.group(3), "rows": rows}

def salvos(beat):
    """Every bank fire first answered in a beat, as the server last reported it."""
    return [answer for answer in ANSWERS.values() if answer["beat"] == beat]

def only_salvo(beat, selector_part):
    matching = [s for s in salvos(beat) if selector_part in s["selector"]]
    check(len(matching) == 1, f"{beat}: exactly one bank fire answered for {selector_part} (got {len(matching)})")
    return matching[0] if matching else {"selector": "", "refused": "", "rows": {}}

def row(salvo, family, sector):
    return salvo["rows"].get((family, sector), dict.fromkeys(COUNTS, 0))

def total(salvo, count):
    return sum(r[count] for r in salvo["rows"].values())

def considered(salvo):
    return sum(sum(v for k, v in r.items() if k != "HIT") for r in salvo["rows"].values())

def replies(beat, contains):
    return [l.split(": ", 1)[1] for l in beats.get(beat, []) if l.startswith("BANKSTOUR reply") and contains in l]

# 1. The seven arrays, read back from the server's own component registry.
header = replies("arrays-inspect", "components of voidcraft:weapon/phaser_array")
check(bool(header) and "live=7 " in header[-1], "inspect lists seven phaser arrays"
      + (f" ({header[-1]})" if header else " (no reply)"))
arrays = [l for l in replies("arrays-inspect", "voidcraft:weapon/phaser_array") if " health=" in l]
check(len(arrays) == 7, f"seven component lines ({len(arrays)})")
check(sum(" class=LIGHT " in l for l in arrays) == 2, "two are LIGHT")
check(sum(" class=CAPITAL " in l for l in arrays) == 2, "two are CAPITAL")
check(sum(" class=" not in l for l in arrays) == 3, "three are STANDARD (no class token)")
check(all("state=OPERATIONAL" in l for l in arrays) and arrays, "every array is OPERATIONAL")
check(sum("forward=(1.0,0.0,0.0)" in l for l in arrays) == 3, "three face port (+X)")
check(sum("forward=(-1.0,0.0,0.0)" in l for l in arrays) == 3, "three face starboard (-X)")
check(sum("forward=(0.0,0.0,1.0)" in l for l in arrays) == 1, "one faces the bow (+Z)")
for block, n in (("voidcraft:phaser_array@", 3), ("voidcraft:phaser_array_light@", 2),
                 ("voidcraft:phaser_array_capital@", 2)):
    check(sum(("from=" + block) in l for l in arrays) == n, f"{n} authored from {block[:-1]} blocks")

# 2. The pages: number keys 2 and 3 show Plot and Banks (ADR-0119's tabs answer them).
opened = [l for l in beats.get("open-tactical", []) + beats.get("setup", []) if "SCREEN TacticalConsoleScreen" in l]
check(bool(opened), "the Tactical console opened")
check(any("PAGE PLOT" in l for l in beats.get("selector-plot", [])), "number key 2 showed Plot (ADR-0119)")
check(any("PAGE BANKS" in l for l in beats.get("selector-banks", [])), "number key 3 showed Banks")

# 3. No target: the whole-ship fire keys greyed, and the server answers a forged press with NO_TARGET.
nt = beats.get("no-target", [])
check(any("TARGET none" in l for l in nt), "no designation at the start")
for key in ("fire_all_bearing", "torpedo_salvo"):
    check(any(f"KEY voidcraft.tactical.banks.{key} visible=true active=false" in l for l in nt),
          f"{key.upper()} is shown greyed with no target")
check(any("KEY voidcraft.tactical.banks.pd_auto_all visible=true active=true" in l for l in nt),
      "PD AUTO is live (it needs no target)")
forged = only_salvo("forged-fire-all-bearing", "AllBearing")
check(considered(forged) == 8 and total(forged, "FIRED") == 0 and total(forged, "NO_TARGET") == 8,
      f"a forged FIRE ALL BEARING fired nothing: all eight energy mounts NO_TARGET ({forged['rows']})")

# 4. The port bank along its facings (no target: boresight).
port = only_salvo("port-bank-boresight", "family=PHASER, sector=PORT")
check(row(port, "PHASER", "PORT")["FIRED"] == 3 and considered(port) == 3,
      f"PORT PHASERS fired all three arrays along their facings ({row(port, 'PHASER', 'PORT')})")

# 5. Designated and locked.
designate = beats.get("designate", [])
check(any(re.search(r"TARGET designated #\d+", l) for l in designate), "the drone was designated")
check(any(re.search(r"LOCK #\d+ state=LOCKED", l) for l in designate), "the lock was made")
tp = beats.get("target-page", [])
check(any("PAGE TARGET" in l for l in tp) and any("TARGETPAGE designated=true" in l for l in tp),
      "number key 4 showed the Target page, with the drone designated")
shape = [l for l in beats.get("target-shape", []) if "TARGETPAGE" in l]
check(any(re.search(r"shape=SHAPE \d+ edges", l) for l in shape),
      "seven seconds later the drone's own disclosed shell was in the client's store and the report entitled the page "
      "to draw it (HullSilhouetteClientState.shown, the page's own rule; ADR-0134) "
      f"({shape[-1] if shape else 'no line'})")

# 5c. What the Target page drew round the model and in large type (ADR-0135 Amendment 1), for the record.
for l in [l for l in beats.get("target-shape", []) if "TARGETMODEL" in l][-1:]:
    print("info " + l)

# 5d. The Plot page's radar (ADR-0135 Amendment 2), then back to the 2D plot. The RADAR line is read from the screen:
# its last frame's count, frame and ship, and the picture its own cache last made (the one it drew); `helm=` is where
# the Helm's NavPlot puts the same designated contact from the same eye and heading.
RADAR = re.compile(r"RADAR shown=(\S+) drawn=(-?\d+) up=(\S*) heading=(\S+) ship=(\S+) range=(-?\d+) "
                   r"selected=(\S+) at=(\w+)\(([-\d.]+),([-\d.]+),h[-\d.]+\) helm=\(([-\d.]+),([-\d.]+)\) "
                   r"attitude=(\S+)")


def radar_line(beat):
    return next((l for l in beats.get(beat, []) if "RADAR" in l), "no line")


def agrees(m, tolerance=0.02):
    return m is not None and abs(float(m.group(9)) - float(m.group(11))) <= tolerance \
        and abs(float(m.group(10)) - float(m.group(12))) <= tolerance


pg = beats.get("plot-radar", [])
check(any("PAGE PLOT" in l for l in pg) and any("KEY voidcraft.tactical.radar.show pressed" in l for l in pg),
      "number key 2 showed the Plot page and its Radar key was live and pressed")
radar = radar_line("plot-radar-drawn")
m = RADAR.search(radar)
check(m is not None and m.group(1) == "true" and int(m.group(2)) >= 1 and m.group(3) == "HEADING"
      and m.group(7) == "LOCKED",
      "a few frames later the page's last frame had drawn the radar, heading up, with at least one contact, and "
      f"the designated drone's lock was LOCKED ({radar})")
check(m is not None and m.group(8) == "PLACED" and agrees(m),
      f"the screen drew the designated drone inside the range where the Helm's NavPlot puts it ({radar})")
first_attitude = 0.0
if m is not None:
    print(f"info radar ship source: {m.group(5)}; screen heading {m.group(4)}, her attitude {m.group(13)}")
    try:
        first_attitude = float(m.group(13))
    except ValueError:
        pass
pf = beats.get("plot-flat", [])
pfd = beats.get("plot-flat-drawn", [])
check(any("KEY voidcraft.tactical.radar.flat pressed" in l for l in pf)
      and any("RADAR shown=false drawn=-1" in l for l in pfd),
      "its 2D plot key turned the page back to the 2D plot: a few frames later no radar was drawn")

# 6. Everything bearing, the salvo, one mount, point defense.
check(any("KEY voidcraft.tactical.banks.fire_all_bearing pressed" in l for l in beats.get("fire-all-bearing", [])),
      "FIRE ALL BEARING was live with a target and pressed")
fab = only_salvo("fire-all-bearing", "AllBearing")
check(row(fab, "BEAM", "BOW")["FIRED"] == 1, f"the bow beam turret fired ({row(fab, 'BEAM', 'BOW')})")
check(row(fab, "PHASER", "BOW")["FIRED"] == 1, f"the bow phaser array fired ({row(fab, 'PHASER', 'BOW')})")
check(row(fab, "PHASER", "PORT")["NOT_BEARING"] == 3, f"no port array bears ({row(fab, 'PHASER', 'PORT')})")
check(row(fab, "PHASER", "STARBOARD")["NOT_BEARING"] == 3,
      f"no starboard array bears ({row(fab, 'PHASER', 'STARBOARD')})")
check(total(fab, "HIT") >= 1, f"at least one shot struck the drone ({total(fab, 'HIT')} hits)")
check(any("KEY voidcraft.tactical.banks.torpedo_salvo pressed" in l for l in beats.get("torpedo-salvo", [])),
      "TORPEDO SALVO was live with a target and pressed")
salvo = only_salvo("torpedo-salvo", "family=LAUNCHER")
check(row(salvo, "LAUNCHER", "BOW")["FIRED"] >= 1, f"the bow tube launched ({row(salvo, 'LAUNCHER', 'BOW')})")
check(any("MOUNTKEY row=" in l and "pressed" in l for l in beats.get("mount-key", [])),
      "a live mount-list key was pressed")
mount = only_salvo("mount-key", "Mount[")
check(considered(mount) == 1 and total(mount, "FIRED") == 1,
      f"the mount key fired exactly the one mount it names ({mount['selector']}, {mount['rows']})")
for beat, mode in (("pd-off", "OFF"), ("pd-auto", "AUTO")):
    check(any(f"KEY voidcraft.tactical.banks.pd_{mode.lower()}_all pressed" in l for l in beats.get(beat, [])),
          f"PD {mode} was pressed")
    pd = [l for l in replies(beat, "voidcraft:pointdefense/mount") if " health=" in l]
    check(bool(pd) and all(f"mode={mode}" in l for l in pd),
          f"inspect reads every point-defense mount mode={mode} ({len(pd)} mount(s))")

# 7. The own-hull interlock.
header = replies("own-hull-inspect", "components of voidcraft:weapon/phaser_array")
check(bool(header) and "live=8 " in header[-1], "the eighth array was authored")
bow = only_salvo("own-hull-fire", "family=PHASER, sector=BOW")
check(row(bow, "PHASER", "BOW")["OWN_HULL"] == 1, f"the array behind her front wall: OWN HULL IN LINE ({row(bow, 'PHASER', 'BOW')})")
check(row(bow, "PHASER", "BOW")["FIRED"] == 1, "the clear bow array still fired")

# 8. The radar again with her yawed to port: the drone, dead ahead before, now stands to starboard, where NavPlot
# puts it, and the screen's heading is her attitude's.
radar = radar_line("plot-radar-yawed-drawn")
m = RADAR.search(radar)


def turned(m):
    try:
        return abs((float(m.group(13)) - first_attitude + 180.0) % 360.0 - 180.0) >= 10.0 \
            and abs((float(m.group(4)) - float(m.group(13)) + 180.0) % 360.0 - 180.0) <= 2.0
    except ValueError:
        return False


check(m is not None and m.group(1) == "true" and m.group(3) == "HEADING" and turned(m),
      f"yawed, the radar was drawn heading up at her own attitude's heading, at least 10 degrees off ({radar})")
check(m is not None and m.group(8) in ("PLACED", "STROBE") and float(m.group(9)) > 0.1 and agrees(m),
      f"and the drone stood to starboard (right), at its place or as a strobe at its bearing, where the Helm's "
      f"NavPlot puts it ({radar})")

check(not any("TIMEOUT" in l for l in lines), "no bounded wait ran out")
check(any(l.startswith("BANKSTOUR DONE") for l in lines), "the tour finished")
sys.exit(1 if failures else 0)
PY
status=$?
[ "${missing}" -eq 0 ] || status=1
echo "==> evidence in ${out}"
exit "${status}"
