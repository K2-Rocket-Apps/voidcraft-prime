#!/usr/bin/env bash
#
# Live evidence for the Halcyon's cockpit (ADR-0131 Amendment 1), from a real development client with its integrated
# server, filmed. Out in voidcraft:space the harness builds scenario solo (the Halcyon and a target drone that fires
# back), photographs her outside, sits in her Conn seat and photographs the boot, open space through her canopy, the
# screen HUD, a designation and lock on the drone, a salvo, the drone's fire, the rig in third person, a power
# failure and the shutdown. COCKPIT_SIZE picks the window (default 1280x720 at GUI scale 2; 1920x1080 uses scale 3).
#
# Copies CockpitTour.java.txt into the client source tree for one run and takes it out again, as the other tours do.
#
# Usage: verification/command-cockpit/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/command-cockpit}"
log="${out}/client.log"
timeout_seconds="${COCKPIT_TIMEOUT:-2400}"
display_number="${COCKPIT_DISPLAY:-:94}"
size="${COCKPIT_SIZE:-1280x720}"
gui_scale=2
[ "${size}" = "1920x1080" ] && gui_scale=3
here="${root}/verification/command-cockpit"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/seat/CockpitTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/tour.txt" "${out}/cockpit.mp4"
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

cp "${here}/CockpitTour.java.txt" "${harness}"
sed -i -e "s/WIDTH = 1280;/WIDTH = ${size%x*};/" -e "s/HEIGHT = 720;/HEIGHT = ${size#*x};/" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.seat.CockpitTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/cockpit-tour run/screenshots
mkdir -p run
cat > run/options.txt <<OPTIONS
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:${gui_scale}
renderDistance:8
narrator:0
tutorialStep:none
OPTIONS

Xvfb "${display_number}" -screen 0 ${size}x24 -nolisten tcp > "${out}/xvfb.log" 2>&1 &
xvfb_pid=$!
sleep 2
export DISPLAY="${display_number}"

echo "==> launching the development client with the cockpit tour installed on ${DISPLAY} at ${size}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true -Dvoidcraft.bridgeDiagnostics=true \
    > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
finished=1
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "COCKPITTOUR (DONE|FAILED) " "${log}" 2>/dev/null; do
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
    if [ "${recording}" -eq 0 ] && grep -q "COCKPITTOUR found the Halcyon" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size "${size}" -framerate 12 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/cockpit.mp4" < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
    fi
    sleep 2
done
sleep 4
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

grep -E "COCKPITTOUR" "${log}" | sed 's/^.*COCKPITTOUR/COCKPITTOUR/' > "${out}/tour.txt"
for name in $(sed -n 's/^COCKPITTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    [ -s "run/screenshots/${name}.png" ] && cp "run/screenshots/${name}.png" "${out}/${name}.png"
done


shots="$(sed -n 's/^COCKPITTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt" | wc -l)"
copied="$(ls "${out}"/*.png 2>/dev/null | wc -l)"
echo "finished=${finished} shots=${shots} copied=${copied}"
grep -E "COCKPITTOUR (found|seated|designated|salvo|stood|use|hold)" "${out}/tour.txt"
# A wait that ran out means the beat after it photographed something other than what it names.
timed_out="$(grep -c "hold ended: timed out" "${out}/tour.txt")"
[ "${timed_out}" -eq 0 ] || echo "FAIL: ${timed_out} wait(s) timed out"
failed="$(grep -c "ASSERT .* FAIL" "${out}/tour.txt")"
[ "${failed}" -eq 0 ] || echo "FAIL: ${failed} assertion(s) failed: $(grep "ASSERT .* FAIL" "${out}/tour.txt" | tr '\n' ' ')"
[ "${finished}" -eq 1 ] && [ "${shots}" -gt 0 ] && [ "${shots}" -eq "${copied}" ] && [ "${timed_out}" -eq 0 ] \
    && [ "${failed}" -eq 0 ]
