#!/usr/bin/env bash
#
# Live evidence for /voidcraftdev scenario tow (ADR-0072, issue #278), from a real development client
# with its integrated server, filmed: the Tug's port beam refused by the Bastion's shield, her forward
# beam torn off by the running Corvette, and the dead Drone held, reeled in, towed under Helm and
# pushed clear — with a camera that watches each of those instead of standing where the player spawned.
#
# Copies TowTour.java.txt into the client source tree for one run and takes it out again. Asserts from
# the client's own TOWTOUR lines (the scenario's beats as the player received them, where this client
# drew each hull, and how many tractor beams its store drew); README.md lists every check.
#
# Usage: verification/tow-tour/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/tow-tour}"
log="${out}/client.log"
timeout_seconds="${TOW_TOUR_TIMEOUT:-1800}"
display_number="${TOW_TOUR_DISPLAY:-:93}"
here="${root}/verification/tow-tour"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/tractor/TowTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/tow-tour.mp4" "${out}/tour.txt"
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

cp "${here}/TowTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.tractor.TowTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/tow-tour run/screenshots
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

echo "==> launching the development client with the tow tour installed on ${DISPLAY}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
finished=1
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "TOWTOUR (DONE|FAILED) " "${log}" 2>/dev/null; do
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
    if [ "${recording}" -eq 0 ] && grep -q "TOWTOUR command /voidcraftdev scenario tow" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 15 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/tow-tour.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
        echo "==> recording to ${out}/tow-tour.mp4"
    fi
    sleep 2
done
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

sleep 3
grep -E "TOWTOUR" "${log}" | sed 's/^.*TOWTOUR/TOWTOUR/' > "${out}/tour.txt"
grep -E "\(voidcraft-scenario\) \[TOW\]" "${log}" | sed 's/^.*(voidcraft-scenario) //' > "${out}/server.txt"
for name in $(sed -n 's/^TOWTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    [ -s "run/screenshots/${name}.png" ] && cp "run/screenshots/${name}.png" "${out}/${name}.png"
done

python3 - "${out}" "${finished}" <<'PY'
import os, re, sys
out, finished = sys.argv[1], sys.argv[2] == "1"
tour = open(os.path.join(out, "tour.txt")).read()
failures = []

def check(ok, what):
    print(("ok   " if ok else "FAIL ") + what)
    if not ok:
        failures.append(what)

def chat(needle):
    return any(needle in line for line in re.findall(r"TOWTOUR chat: ([^\n]*)", tour))

def measure(needle):
    for line in re.findall(r"TOWTOUR MEASURE '([^\n]*)", tour):
        if needle in line:
            rest = line.split("'", 1)[1]
            fields = {k: float(v) for k, v in re.findall(r"(\w+)=(-?[\d.]+)(?=\s|$)", rest)}
            for name, x, y, z in re.findall(r"(\w+)=\((-?[\d.]+), (-?[\d.]+), (-?[\d.]+)\)", rest):
                fields[name] = (float(x), float(y), float(z))
            return fields
    return None

def apart(a, b):
    return sum((p - q) ** 2 for p, q in zip(a, b)) ** 0.5

check(finished, "the client ran the tour to its end")
check(re.search(r"TOWTOUR DONE \d+ shots", tour) is not None, "the harness finished DONE, not FAILED")
check(chat("Starting scenario: TOW"), "/voidcraftdev scenario tow started from the player's one command")
for hull in ("TUG", "DRONE", "CORVETTE", "BASTION"):
    check(re.search(rf"TOWTOUR HULL {hull} ship#\d+", tour) is not None,
          f"the client found the {hull.title()} where the briefing puts her")

# 1. The shield.
check(chat("port beam REFUSED TARGET_SHIELDED"), "the port beam was refused by the Bastion's raised face")

# 2. The Corvette tears the forward beam off.
check(chat("forward beam LATCHED Corvette"), "the forward beam latched the Corvette")
check(chat("forward beam BROKE OVERSTRAINED"), "the running Corvette tore the forward beam off OVERSTRAINED")
check(chat("TRACTOR BEAM LOST"), "the Tug's crew was told TRACTOR BEAM LOST")
corvette_samples = re.findall(r"SAMPLE t=\d+ focus=CORVETTE [^\n]* tugCorvette=([\d.]+) beams=(\d+)", tour)
drawn = [float(d) for d, b in corvette_samples if int(b) >= 1]
check(len(drawn) >= 2, f"this client drew the forward beam while it held ({len(drawn)} half-second samples)")
if corvette_samples:
    far = max(float(d) for d, _ in corvette_samples)
    check(far >= 30.0, f"the Corvette ran: {far:.1f} m from the Tug at the farthest")

# 3. The tow.
held = measure("LATCHED Drone")
reeled = measure("reeled in to the standoff")
towed = measure("followed under tow")
clear = measure("PUSHED_CLEAR")
check(held is not None and held.get("beams", 0) >= 1, "the stern beam latched the Drone and this client drew it"
      + (f" ({held['tugDrone']:.1f} m apart)" if held and "tugDrone" in held else ""))
check(reeled is not None and held is not None and reeled.get("tugDrone", 99) <= held.get("tugDrone", 0) - 3.0,
      "PULL reeled the Drone in"
      + (f": {held['tugDrone']:.1f} m -> {reeled['tugDrone']:.1f} m" if held and reeled else ""))
burn = measure("Tug: pilot presses FORWARD")
followed = None
if burn and towed and isinstance(burn.get("drone"), tuple) and isinstance(towed.get("drone"), tuple):
    followed = (apart(burn["drone"], towed["drone"]), apart(burn["tug"], towed["tug"]))
check(followed is not None and followed[0] >= 5.0 and towed.get("beams", 0) >= 1,
      "the Drone followed the Tug's Helm burn on the beam"
      + (f": from the burn's start she moved {followed[0]:.1f} m and the Tug {followed[1]:.1f} m"
         if followed else ""))
check(clear is not None and reeled is not None and clear.get("tugDrone", 0) >= reeled.get("tugDrone", 99) + 5.0,
      "PUSH carried the Drone out until the beam let go PUSHED_CLEAR"
      + (f" at {clear['tugDrone']:.1f} m" if clear else ""))
drone_samples = re.findall(r"SAMPLE t=\d+ focus=DRONE [^\n]* beams=(\d+)", tour)
check(sum(1 for b in drone_samples if int(b) >= 1) >= 6,
      f"this client drew the stern beam through the tow ({sum(1 for b in drone_samples if int(b) >= 1)} samples)")
check(chat("TOW COMPLETE"), "the scenario reported TOW COMPLETE")

check(re.search(r"TOWTOUR stopped cleanup=true", tour) is not None, "scenario stop: 'Cleanup complete'")
shots = re.findall(r"TOWTOUR shot (\S+)", tour)
missing = [name for name in shots if not os.path.exists(os.path.join(out, name + ".png"))]
check(len(shots) >= 15 and not missing, f"{len(shots)} frames saved" + (f"; missing {missing}" if missing else ""))

print()
for line in re.findall(r"TOWTOUR (?:OUTCOME|MEASURE|HULL) [^\n]*", tour):
    print("info " + line)
sys.exit(1 if failures else 0)
PY
status=$?
echo "==> evidence in ${out}"
exit "${status}"
