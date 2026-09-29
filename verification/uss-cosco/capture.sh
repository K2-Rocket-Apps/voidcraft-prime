#!/usr/bin/env bash
#
# Live evidence for the USS Cosco (Issue #279) from a real development client with its integrated
# server, filmed: the ship picker opened by the bare /voidcraftdev scenario sandbox with the Cosco
# preselected, her million-block build timed to the briefing, her hull from outside, her bridges,
# engineering, shuttle bay, a corridor and a turbolift pad from inside, her Tactical console's Banks
# page, the server's power, atmosphere and airlock summaries, a flight on every axis under a chase
# camera, and the stop.
#
# Copies CoscoTour.java.txt into the client source tree for one run and takes it out again, raises
# Valkyrien Skies' ship load distances for the run (she is 523 m long; the default is 128 m) and puts
# the config back afterwards, and gives the client JVM - which runs the integrated server too - the heap
# a million-block ship needs. Asserts from the client's own COSCOTOUR lines; README.md lists every check.
#
# Usage: verification/uss-cosco/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg)
#   COSCO_TOUR_TIMEOUT  seconds before the run is abandoned (default 3600)
#   COSCO_TOUR_HEAP     the client JVM's -Xmx, through -Dvoidcraft.runHeap (default 7G: the ceiling on a
#                       16 GB machine with the Gradle launcher beside it)
#   COSCO_TOUR_DISPLAY  the Xvfb display (default :95)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/uss-cosco}"
log="${out}/client.log"
timeout_seconds="${COSCO_TOUR_TIMEOUT:-3600}"
heap="${COSCO_TOUR_HEAP:-7G}"
display_number="${COSCO_TOUR_DISPLAY:-:95}"
here="${root}/verification/uss-cosco"
harness_dir="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/cosco"
harness="${harness_dir}/CoscoTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
vs_config="run/config/valkyrienskies/vs-core-server.toml"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }
[[ "${heap}" =~ ^[0-9]{1,5}[mMgG]$ ]] || { echo "FAIL: COSCO_TOUR_HEAP must look like 7G" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/uss-cosco.mp4" "${out}/tour.txt"
backup_dir="$(mktemp -d)"
cp "${bootstrap}" "${backup_dir}/bootstrap"
created_dir=0
[ -d "${harness_dir}" ] || created_dir=1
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
    [ "${created_dir}" -eq 1 ] && rmdir "${harness_dir}" 2>/dev/null
    cp "${backup_dir}/bootstrap" "${bootstrap}"
    if [ -f "${backup_dir}/vs-config" ]; then
        cp "${backup_dir}/vs-config" "${vs_config}"
    elif [ -f "${backup_dir}/vs-config-absent" ]; then
        rm -f "${vs_config}"
    fi
    rm -rf "${backup_dir}"
}
trap restore EXIT

mkdir -p "${harness_dir}"
cp "${here}/CoscoTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.cosco.CoscoTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

# Valkyrien Skies sends a ship to a client, and keeps it loaded, only within these distances of the
# player: the defaults (128 m) are shorter than she is, and the exterior cameras stand 400 m off.
mkdir -p "$(dirname "${vs_config}")"
if [ -f "${vs_config}" ]; then
    cp "${vs_config}" "${backup_dir}/vs-config"
    if grep -q '^shipLoadDistance' "${vs_config}"; then
        sed -i 's/^shipLoadDistance = .*/shipLoadDistance = 640.0/; s/^shipUnloadDistance = .*/shipUnloadDistance = 720.0/' \
            "${vs_config}"
    else
        printf 'shipLoadDistance = 640.0\nshipUnloadDistance = 720.0\n' >> "${vs_config}"
    fi
else
    : > "${backup_dir}/vs-config-absent"
    printf 'shipLoadDistance = 640.0\nshipUnloadDistance = 720.0\n' > "${vs_config}"
fi
grep -q '^shipLoadDistance = 640.0' "${vs_config}" || { echo "FAIL: could not set shipLoadDistance" >&2; exit 2; }

rm -rf run/saves/uss-cosco run/screenshots
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:32
simulationDistance:8
renderClouds:"false"
fov:0.5
narrator:0
tutorialStep:none
OPTIONS

Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out}/xvfb.log" 2>&1 &
xvfb_pid=$!
sleep 2
export DISPLAY="${display_number}"

echo "==> launching the development client (-Xmx${heap}) with the Cosco tour installed on ${DISPLAY}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    "-Dvoidcraft.runHeap=${heap}" > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
finished=1
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "COSCOTOUR (DONE|FAILED) " "${log}" 2>/dev/null; do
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
    if [ "${recording}" -eq 0 ] && grep -q "COSCOTOUR command /voidcraftdev scenario sandbox" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 12 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/uss-cosco.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
        echo "==> recording to ${out}/uss-cosco.mp4"
    fi
    sleep 2
done
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

sleep 3
grep -E "COSCOTOUR" "${log}" | sed 's/^.*COSCOTOUR/COSCOTOUR/' > "${out}/tour.txt"
for name in $(sed -n 's/^COSCOTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    [ -s "run/screenshots/${name}.png" ] && cp "run/screenshots/${name}.png" "${out}/${name}.png"
done

python3 - "${out}" "${finished}" <<'PY'
import os, re, sys
out, finished = sys.argv[1], sys.argv[2] == "1"
tour = open(os.path.join(out, "tour.txt")).read()
chat_lines = re.findall(r"COSCOTOUR chat: ([^\n]*)", tour)
failures = []

def check(ok, what):
    print(("ok   " if ok else "FAIL ") + what)
    if not ok:
        failures.append(what)

def chat(needle):
    return next((line for line in chat_lines if needle in line), None)

def fly(name):
    match = re.search(r"COSCOTOUR FLY " + name + r" end [^\n]* moved=(-?[\d.]+) alongBow=(-?[\d.]+)"
                      r" alongPort=(-?[\d.]+) alongUp=(-?[\d.]+) yaw=(-?[\d.]+)->(-?[\d.]+)"
                      r" pitch=(-?[\d.]+)->(-?[\d.]+) roll=(-?[\d.]+)->(-?[\d.]+)", tour)
    if not match:
        return None
    v = [float(x) for x in match.groups()]
    turn = (v[5] - v[4] + 180.0) % 360.0 - 180.0
    return {"moved": v[0], "bow": v[1], "port": v[2], "up": v[3], "yaw": turn, "pitch": v[7] - v[6],
            "roll": v[9] - v[8]}

check(finished, "the client ran the tour to its end")
check(re.search(r"COSCOTOUR DONE \d+ shots", tour) is not None, "the harness finished DONE, not FAILED")
timeouts = re.findall(r"COSCOTOUR TIMEOUT step (\S+)", tour)
check(not timeouts, "no step ran out of time" + (f" (timed out: {timeouts})" if timeouts else ""))

# 1. The picker.
picker = re.search(r"COSCOTOUR PICKER open screen=ScenarioPickerScreen options=\[([^\]]*)\] default=(\S+)", tour)
check(picker is not None, "the bare /voidcraftdev scenario sandbox opened the ship picker")
check(picker is not None and picker.group(2) == "cosco", "the picker's default, preselected card is the USS Cosco"
      + (f" (options: {picker.group(1)})" if picker else ""))
check(picker is not None and "endeavour:Endeavour" in picker.group(1), "the Endeavour is offered beside her")
check("COSCOTOUR PICKER launch pressed" in tour, "Launch was pressed on the picker")
check(chat("Your ship: USS Cosco") is not None, "the server answered 'Your ship: USS Cosco'")

# 2. Her build.
running = re.search(r"COSCOTOUR BUILD RUNNING after ([\d.]+) s \((\d+) client ticks\) shipKey=(\d+)", tour)
check(running is not None, "she became the player's: the briefing arrived"
      + (f" {float(running.group(1)):.0f} s after Launch" if running else ""))
check(chat("USS Cosco built:") is not None, "her blocks were streamed in: " + (chat("USS Cosco built:") or "?"))
doors = re.search(r"(\d+) of (\d+) interior doors open and automatic", "\n".join(chat_lines))
check(doors is not None and doors.group(1) == doors.group(2) and int(doors.group(2)) > 2000,
      "every interior door opened and put on automatic" + (f" ({doors.group(1)} of {doors.group(2)})" if doors else ""))
ship = re.search(r"COSCOTOUR SHIP vs=(\d+) key=(\d+) worldBox=\(([\d.]+) x ([\d.]+) x ([\d.]+)\)", tour)
check(ship is not None, "this client found her hull where the briefing puts her bridge")
if ship:
    across, high, along = float(ship.group(3)), float(ship.group(4)), float(ship.group(5))
    check(max(across, along) >= 480 and high >= 140,
          f"her hull as this client holds it: {across:.0f} x {high:.0f} x {along:.0f} m")

# 3. Outside and inside.
shots = re.findall(r"COSCOTOUR shot (\S+)", tour)
names = [re.sub(r"^\d+-", "", s) for s in shots]
for name in ("picker", "outside-front-quarter", "outside-rear-quarter", "outside-port-side", "top-lettering",
             "underside-lift-grid"):
    check(name in names, f"frame: {name}")
for place in ("bridge", "battle bridge", "engineering", "shuttle bay", "corridor", "turbolift"):
    stood = re.search(r"COSCOTOUR STAND " + place + r" at ", tour)
    check(stood is not None and "inside-" + place.replace(" ", "-") in names,
          f"stood in and photographed: {place}")

# 4. Tactical's Banks page.
check(re.search(r"COSCOTOUR TACTICAL open screen=\S+", tour) is not None,
      "the main bridge's Tactical console opened for the player")
check(len(re.findall(r"COSCOTOUR SELECTOR pressed", tour)) == 2, "its view selector was pressed twice (Plot, Banks)")
check(re.search(r"COSCOTOUR KEY voidcraft.tactical.banks.fire_all_bearing visible=true", tour) is not None,
      "the Banks page shows FIRE ALL BEARING")

# 5. The server's summaries.
ties = re.search(r"bus A and bus B run apart, (\d+) of (\d+) cross-ties open", "\n".join(chat_lines))
check(ties is not None and ties.group(1) == ties.group(2) and int(ties.group(2)) >= 30,
      "her engineer opened every cross-tie" + (f" ({ties.group(1)} of {ties.group(2)})" if ties else ""))
power = chat("power: networks=")
counted = re.search(r"networks=(\d+) isolated=(\d+)", power or "")
check(counted is not None and ties is not None and int(counted.group(1)) == int(ties.group(2)) + 2
      and counted.group(2) == "0",
      "inspect power: bus A, bus B and each open cross-tie on its own: " + (power or "no answer"))
compartments = chat(" compartments, ")
check(compartments is not None, "inspect atmosphere: " + (compartments or "no answer"))
airlocks = chat("airlocks topology=")
check(airlocks is not None and " count=8 " in airlocks, "inspect airlock: " + (airlocks or "no answer"))

# 6. Flight, on every axis.
expectations = [
    ("up", lambda f: f["up"] >= 5.0, "rose"),
    ("forward", lambda f: f["bow"] >= 5.0, "moved ahead"),
    ("back", lambda f: f["bow"] <= -5.0, "moved astern"),
    ("port", lambda f: f["port"] >= 3.0, "moved to port"),
    ("starboard", lambda f: f["port"] <= -3.0, "moved to starboard"),
    ("yawleft", lambda f: abs(f["yaw"]) >= 2.0, "turned"),
    ("yawright", lambda f: abs(f["yaw"]) >= 2.0, "turned"),
    ("pitchup", lambda f: abs(f["pitch"]) >= 2.0, "pitched"),
    ("pitchdown", lambda f: abs(f["pitch"]) >= 2.0, "pitched"),
    ("rollleft", lambda f: abs(f["roll"]) >= 2.0, "rolled"),
    ("rollright", lambda f: abs(f["roll"]) >= 2.0, "rolled"),
    ("down", lambda f: f["up"] <= -3.0, "sank"),
]
for name, ok, verb in expectations:
    f = fly(name)
    check(f is not None and ok(f), f"helm {name}: she {verb}" + (
        f" (moved {f['moved']:.1f} m: bow {f['bow']:.1f}, port {f['port']:.1f}, up {f['up']:.1f};"
        f" yaw {f['yaw']:+.1f}, pitch {f['pitch']:+.1f}, roll {f['roll']:+.1f} deg)" if f else " (no measurement)"))

# 7. The stop.
check("COSCOTOUR stopped cleanup=true" in tour, "scenario stop: 'Cleanup complete'")
left = re.search(r"COSCOTOUR SHIPS after stop: (\d+)", tour)
check(left is not None and left.group(1) == "0", "no ship is left" + (f" ({left.group(1)} within 800 m)" if left else ""))
missing = [s for s in shots if not os.path.exists(os.path.join(out, s + ".png"))]
check(len(shots) >= 25 and not missing, f"{len(shots)} frames saved" + (f"; missing {missing}" if missing else ""))

print()
for line in re.findall(r"COSCOTOUR (?:BUILD|SHIP|FLY|INSPECT|CAMERA|TACTICAL|SELECTOR) [^\n]*", tour):
    print("info " + line)
sys.exit(1 if failures else 0)
PY
status=$?
echo "==> evidence in ${out}"
exit "${status}"
