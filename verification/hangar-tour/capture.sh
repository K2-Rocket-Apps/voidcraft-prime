#!/usr/bin/env bash
#
# Live evidence for ADR-0076's hangar procedure, from a real development client: the Tender's shuttle
# launched, boarded, flown back into her bay and recovered, launched again and refused a recovery
# outside, and her escape pod refused with its hatch closed and launched once it is open.
#
# Copies HangarTour.java.txt into the client source tree for one run and takes it out again, and films
# the run. Asserts from the client's own HANGARTOUR lines and the integrated server's HANGAR lines;
# README.md lists every check.
#
# Usage: verification/hangar-tour/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/hangar-tour}"
log="${out}/client.log"
timeout_seconds="${HANGAR_TOUR_TIMEOUT:-1800}"
display_number="${HANGAR_TOUR_DISPLAY:-:92}"
here="${root}/verification/hangar-tour"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/hangar/HangarTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/hangar-tour.mp4" "${out}/tour.txt" "${out}/server.txt"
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

cp "${here}/HangarTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.hangar.HangarTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/hangar-tour run/screenshots
mkdir -p run
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:8
narrator:0
OPTIONS

Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out}/xvfb.log" 2>&1 &
xvfb_pid=$!
sleep 2
export DISPLAY="${display_number}"

echo "==> launching the development client with the hangar tour installed on ${DISPLAY}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
finished=1
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "HANGARTOUR (DONE|FAILED)" "${log}" 2>/dev/null; do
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
    if [ "${recording}" -eq 0 ] && grep -q "HANGARTOUR command /voidcraftdev scenario hangar" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 12 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/hangar-tour.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
        echo "==> recording to ${out}/hangar-tour.mp4"
    fi
    sleep 2
done
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

sleep 3
# The harness's own lines, and the integrated server's hangar service lines, which share the client's log.
grep -E "HANGARTOUR" "${log}" | sed 's/^.*HANGARTOUR/HANGARTOUR/' > "${out}/tour.txt"
grep -E "\(voidcraft-hangar\) HANGAR " "${log}" | sed 's/^.*(voidcraft-hangar) //' > "${out}/server.txt"
for name in $(sed -n 's/^HANGARTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    [ -s "run/screenshots/${name}.png" ] && cp "run/screenshots/${name}.png" "${out}/${name}.png"
done

python3 - "${out}" "${finished}" <<'PY'
import os, re, sys
out, finished = sys.argv[1], sys.argv[2] == "1"
tour = open(os.path.join(out, "tour.txt")).read()
server = open(os.path.join(out, "server.txt")).read()
failures = []

def check(ok, what):
    print(("ok   " if ok else "FAIL ") + what)
    if not ok:
        failures.append(what)

def has(pattern, text=tour):
    return re.search(pattern, text) is not None

check(finished, "the client ran the tour to its end")
aborts = re.findall(r"HANGARTOUR ABORT (.*)", tour)
check("HANGARTOUR DONE" in tour and not aborts,
      "no section of the tour was abandoned" + ("" if not aborts else ": " + "; ".join(aborts)))

# 1. The scenario, with no picker.
check("reply overlay=false: Starting scenario: HANGAR" in tour, "/voidcraftdev scenario hangar started at once")
check(has(r"HANGARTOUR PICKER none "), "no ship picker opened: the hangar offers no ship to pick")
check("Your ship:" not in tour, "the start named no ship")

# 2. The briefing and status.
check(has(r"BRIEFING shuttleConsole=\(.*?\) podConsole=\(.*?\) carrier=ship#\d+ doors=\[\d+, \d+\]"),
      "the briefing named both consoles, the carrier and the pod hatch's two doors")
check(has(r"CARRIER vs=\d+ .* agree=true"),
      "both consoles stand on one hull where the Tender's blueprint puts them")
for bay in ("Shuttle Bay", "Pod Bay"):
    check(has(rf"STATUS initial bay \d+ '{bay}' DOCKED"), f"hangar status: {bay} DOCKED at the start")

# 4. LAUNCH & BOARD.
check(has(r"PANEL shuttle-docked bay='Shuttle Bay' kind=SHUTTLE state=DOCKED live=DOCKED"
          r" actions=\[LAUNCH, LAUNCH_AND_BOARD, RECOVER\]"),
      "the shuttle console opened on a DOCKED bay offering Launch, Launch & Board and Recover")
check("reply overlay=true: Shuttle Bay: launching the Shuttle 10 m off the mouth; you go aboard when she is ready"
      in tour, "the console accepted LAUNCH & BOARD")
check("reply overlay=false: [HANGAR] You are aboard the Shuttle at her Helm" in tour,
      "the player was moved aboard: 'You are aboard the Shuttle at her Helm'")
check(has(r"HANGAR bay \d+ LAUNCH_AND_BOARD ok", server), "server: HANGAR bay N LAUNCH_AND_BOARD ok")
where = re.search(r"WHERE boarded .* horizontalOffset=([\d.]+) heightOffset=(-?[\d.]+)", tour)
check(where is not None and float(where.group(1)) <= 1.0 and abs(float(where.group(2))) <= 0.6,
      "the player stands in her cockpit behind the Helm"
      + (f" ({where.group(1)} m off, {where.group(2)} m high)" if where else ""))

# 5. Flown back into the bay from her Helm.
check(has(r"HANGARTOUR step open-helm done"), "her Helm console opened")
check(len(re.findall(r"Autopilot order sent to the Helm: GO TO", tour)) >= 2, "her Helm took both GO TO legs")
arrived = re.search(r"FLY leg-2 ARRIVED distance=([\d.]+) speed=(\S+) comInTender=\((\S+), (\S+), (\S+)\)", tour)
check(arrived is not None, "the autopilot brought her to rest at her dock"
      + (f" ({arrived.group(1)} m off, centre of mass at {arrived.group(3)} {arrived.group(4)} {arrived.group(5)}"
         " in the Tender's cells)" if arrived else ""))
check("Autopilot order sent to the Helm: HOLD" in tour, "her Helm took HOLD")
exit_line = re.search(r"EXIT (walked|teleported)[^\n]*", tour)
check(exit_line is not None, "she was left: " + (exit_line.group(0) if exit_line else "no EXIT line"))
if exit_line and exit_line.group(1) == "walked":
    check("hatch: cycling to the interior for you" in tour and "hatch: cycling to the exterior for you" in tour,
          "her hatch keeper cycled the lock to the interior and then the exterior as the player walked out")

# 6. Recovered.
check("[HANGAR] Shuttle recovered: ship#" in tour, "RECOVER at the console: 'Shuttle recovered'")
check(has(r"HANGAR bay \d+ RECOVER ok", server), "server: HANGAR bay N RECOVER ok")
check(has(r"STATUS recovered bay \d+ 'Shuttle Bay' DOCKED"), "hangar status: Shuttle Bay DOCKED after recovery")
check(has(r"PANEL recovered bay='Shuttle Bay' .* live=DOCKED"), "the open panel followed her to DOCKED")

# 7-8. A plain LAUNCH, and no recovery from outside the bay.
check(has(r"HANGAR bay \d+ LAUNCH ok", server), "server: HANGAR bay N LAUNCH ok (a plain LAUNCH)")
check(len(re.findall(r"\[HANGAR\] Shuttle launched from Shuttle Bay", tour)) >= 2,
      "she launched again after her recovery")
check(has(r"reply overlay=true: The craft is not inside the bay: she reaches [\d.]+ m outside Shuttle Bay"),
      "the console's RECOVER was refused while she stood outside: NOT_IN_BAY")
check(has(r"reply overlay=false: refused, NOT_IN_BAY: she reaches [\d.]+ m outside Shuttle Bay"),
      "/voidcraftdev hangar recover was refused: NOT_IN_BAY")

# 9. The pod.
check(has(r"PANEL pod-hatch-closed bay='Pod Bay' kind=ESCAPE_POD state=DOCKED live=DOCKED actions=\[LAUNCH_POD\]"
          r" lines=\[.*Exterior door: CLOSED \(2 of 2 leaves\)"),
      "the pod console: DOCKED, Launch Pod, hatch CLOSED (2 of 2 leaves)")
check("reply overlay=true: The bay's exterior door is closed: 2 of 2 leaves closed" in tour,
      "LAUNCH POD with the hatch closed was refused: DOOR_CLOSED")
check(has(r"HANGAR bay \d+ LAUNCH_POD refused DOOR_CLOSED", server), "server: LAUNCH_POD refused DOOR_CLOSED")
check("DOORS pod hatch open=2 of 2" in tour, "/voidcraftdev door opened both hatch leaves")
check(has(r"PANEL pod-hatch-open .*Exterior door: open"), "the pod console then showed the hatch open")
check("[HANGAR] Escape Pod launched from Pod Bay" in tour, "LAUNCH POD: 'Escape Pod launched'")
check(has(r"HANGAR bay \d+ LAUNCH_POD ok", server), "server: HANGAR bay N LAUNCH_POD ok")
pod = re.search(r"POD first at world=\(.*?\) inTender=\((\S+), (\S+), (\S+)\)", tour)
check(pod is not None and float(pod.group(1)) < -14.0,
      "the pod is outside, beyond the pod bay's hatch" + (f" (x={pod.group(1)} in the Tender's cells)" if pod else ""))

# 10. Stop.
check("Cleanup complete: ships, pads, force-loads and the observer were returned." in tour,
      "scenario stop: 'Cleanup complete'")
check("STATUS after-stop none registered" in tour, "no hangar bays are registered after the stop")
check(has(r"HANGAR bay \d+ unregistered because its scenario stopped", server), "server: the bays were released")

shots = re.findall(r"HANGARTOUR shot (\S+)", tour)
missing = [name for name in shots if not os.path.exists(os.path.join(out, name + ".png"))]
check(len(shots) >= 14 and not missing, f"{len(shots)} frames saved" + (f"; missing {missing}" if missing else ""))

print()
for pattern in (r"HANGARTOUR FLY leg-\d \S+ [^\n]*", r"HANGARTOUR EXIT [^\n]*", r"HANGARTOUR RECOVER [^\n]*",
                r"HANGARTOUR SHIPS [^\n]*", r"HANGARTOUR POD [^\n]*"):
    for line in re.findall(pattern, tour):
        if " t=" not in line:
            print("info " + line)
sys.exit(1 if failures else 0)
PY
status=$?
echo "==> evidence in ${out}"
exit "${status}"
