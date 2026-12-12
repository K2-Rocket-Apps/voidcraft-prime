#!/usr/bin/env bash
#
# Live evidence for the holographic bridge consoles and for /voidcraftdev ship spawn in voidcraft:space,
# from a real development client with its integrated server, filmed. The harness types
# /voidcraftdev space go, then /voidcraftdev ship spawn endeavour out in space, photographs her, walks
# aboard, opens every bridge console, cuts a hole in her hull and opens Damage Control, Engineering and the
# Captain's display again, and flies her forward from the Helm.
#
# Copies HoloTour.java.txt into the client source tree for one run and takes it out again, as the other
# tours do. Decides each check from the client's own log (HOLOTOUR lines). README.md lists them.
#
# Usage: verification/holo-consoles/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg)
#   HOLO_TOUR_TIMEOUT  seconds before the run is abandoned (default 2400)
#   HOLO_TOUR_DISPLAY  the Xvfb display (default :93)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/holo-consoles}"
log="${out}/client.log"
timeout_seconds="${HOLO_TOUR_TIMEOUT:-2400}"
display_number="${HOLO_TOUR_DISPLAY:-:93}"
here="${root}/verification/holo-consoles"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/HoloTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/holo-consoles.mp4" "${out}/tour.txt"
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

cp "${here}/HoloTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.bridge.HoloTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/holo-tour run/screenshots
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

echo "==> launching the development client with the holo console tour installed on ${DISPLAY}"
setsid ./gradlew runClient -Dvoidcraft.tactical.layout=classic --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
finished=1
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "HOLOTOUR (DONE|FAILED) " "${log}" 2>/dev/null; do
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
    if [ "${recording}" -eq 0 ] && grep -q "HOLOTOUR command /voidcraftdev space go" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 12 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/holo-consoles.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
        echo "==> recording to ${out}/holo-consoles.mp4"
    fi
    sleep 2
done
sleep 4
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

grep -E "HOLOTOUR" "${log}" | sed 's/^.*HOLOTOUR/HOLOTOUR/' > "${out}/tour.txt"
for name in $(sed -n 's/^HOLOTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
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

check("the harness finished", finished and "HOLOTOUR DONE" in tour, "" if finished else "no DONE line")
where = re.search(r"HOLOTOUR in (\S+) at", tour)
check("the player was in voidcraft:space when ship spawn was typed", bool(where) and where.group(1) == "voidcraft:space",
      where.group(1) if where else "no position line")
spawned = re.search(r"\[SPAWN\] Endeavour spawned as ship#(\d+) at cell\((-?\d+), (-?\d+), (-?\d+)\): (\d+) components", tour)
check("ship spawn endeavour built an Endeavour in space", bool(spawned), spawned.group(0) if spawned else "no spawn beat")
check("the client found her beside the player", "found Endeavour ship" in tour)
expected = {
    "10-helm-console": "HelmConsoleScreen", "11-tactical-console": "TacticalConsoleScreen",
    "12-engineering-console": "EngineeringConsoleScreen", "13-science-console": "ScienceConsoleScreen",
    "14-damage-control-nominal": "DamageControlConsoleScreen", "15-captain-console": "CaptainConsoleScreen",
    "16-viewport": "BridgeViewportScreen", "17-operations-console": "OperationsConsoleScreen",
    "21-damage-control-breached": "DamageControlConsoleScreen",
    "22-engineering-breached": "EngineeringConsoleScreen", "23-captain-breached": "CaptainConsoleScreen",
}
for shot, screen in expected.items():
    opened = re.search(r"HOLOTOUR " + re.escape(shot) + r" opened (\S+) console=(\w+)", tour)
    check(shot + " opened " + screen, bool(opened) and opened.group(1) == screen and opened.group(2) == "true",
          opened.group(0) if opened else "not opened")
shots = re.findall(r"^HOLOTOUR shot (\S+)", tour, re.M)
present = [s for s in shots if os.path.exists(os.path.join(out, s + ".png")) and os.path.getsize(os.path.join(out, s + ".png")) > 0]
check("every frame was taken and copied", len(shots) > 0 and len(present) == len(shots), f"{len(present)}/{len(shots)}")
video = os.path.join(out, "holo-consoles.mp4")
check("the run was filmed", os.path.exists(video) and os.path.getsize(video) > 100_000,
      str(os.path.getsize(video)) + " bytes" if os.path.exists(video) else "no video")
print(f"{sum(results)}/{len(results)} checks passed")
sys.exit(0 if all(results) else 1)
PY
