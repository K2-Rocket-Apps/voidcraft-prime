#!/usr/bin/env bash
#
# Issue #42's real-client check of the Helm star map (ADR-0169 D7): Earth is bound to the Overworld, the Endeavour is
# built beside spawn, and a development client sits at her Helm, presses NAV and STAR MAP, and uses the map only
# through its keys and buttons. What the map was told is read from the client's own STARMAP view lines; what the
# server holds is its own `nav plan here` reply. Copies StarMapTour.java.txt into the client for one run and takes it
# out again, and films the run. See README.md.
#
# Usage: verification/issue-42-star-map/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg; run nothing else under
# Gradle meanwhile: it shares the build outputs)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/star-map}"
log="${out}/client.log"
timeout_seconds="${STAR_MAP_TIMEOUT:-1500}"
display_number="${STAR_MAP_DISPLAY:-:82}"
here="${root}/verification/issue-42-star-map"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/navigation/StarMapTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }

mkdir -p "${out:?}"
rm -f "${log:?}" "${out:?}"/*.png "${out:?}/star-map.mp4" "${out:?}/tour.txt"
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
    rm -f "${root:?}/${harness}"
    cp "${bootstrap_backup}" "${bootstrap}"
    rm -f "${bootstrap_backup:?}"
}
trap restore EXIT

cp "${here}/StarMapTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.navigation.StarMapTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf "${root:?}/run/saves/star-map" "${root:?}/run/screenshots"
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

echo "==> launching the development client with the star map tour installed on ${DISPLAY}"
setsid ./gradlew runClient --offline --no-daemon --console=plain -Dorg.gradle.workers.max=2 \
    -Dvoidcraft.devCommands=true -Dvoidcraft.bridgeDiagnostics=true > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
finished=1
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "STARMAP (DONE|FAILED)" "${log}" 2>/dev/null; do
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
    if [ "${recording}" -eq 0 ] && grep -q "STARMAP found Endeavour" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 12 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/star-map.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
    fi
    sleep 2
done
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""
sleep 3
grep -a -E "STARMAP" "${log}" | sed -E 's/^.*(STARMAP)/\1/' > "${out}/tour.txt"
for name in $(sed -n 's/^STARMAP shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    [ -s "run/screenshots/${name}.png" ] && cp "run/screenshots/${name}.png" "${out}/${name}.png"
done

python3 "${here}/judge.py" "${out}" "${finished}"
