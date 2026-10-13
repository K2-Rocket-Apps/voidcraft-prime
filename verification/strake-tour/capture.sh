#!/usr/bin/env bash
#
# Photographs the USS Strake from a real development client after /voidcraftdev ship spawn strake.
# Copies StrakeTour.java.txt into the client tree for one run and restores afterwards.
#
# With STRAKE_FILM=1 it also films a flythrough (exterior orbit, bridge, main hall, engineering) from the
# Xvfb display with ffmpeg and writes strake-tour.mp4 beside the screenshots.
#
# STRAKE_PASS=off runs the client with the viewscreen's hull-camera pass off.
#
# Usage: verification/strake-tour/capture.sh [output-dir]
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/strake-tour}"
log="${out}/client.log"
timeout_seconds="${STRAKE_TOUR_TIMEOUT:-1800}"
here="${root}/verification/strake-tour"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/StrakeTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"
export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
export PATH="${JAVA_HOME}/bin:${PATH}"

java_bin="${JAVA_HOME}/bin/java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: need Java 17 (found: ${java_major:-none})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png
bootstrap_backup="$(mktemp)"
cp "${bootstrap}" "${bootstrap_backup}"
process_group=""
xvfb_pid=""
ffmpeg_pid=""

restore() {
    if [ -n "${process_group}" ]; then
        kill -TERM "-${process_group}" 2>/dev/null
        sleep 5
        kill -KILL "-${process_group}" 2>/dev/null
    fi
    rm -f "${harness}"
    cp "${bootstrap_backup}" "${bootstrap}"
    rm -f "${bootstrap_backup}"
    [ -n "${ffmpeg_pid}" ] && { kill -INT "${ffmpeg_pid}" 2>/dev/null; wait "${ffmpeg_pid}" 2>/dev/null; }
    [ -n "${xvfb_pid}" ] && kill "${xvfb_pid}" 2>/dev/null
}
trap restore EXIT

cp "${here}/StrakeTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "bootstrap tick registration moved"
source = source.replace(
    anchor,
    "        dev.voidcraft.adapter.fabric.client.bridge.StrakeTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/strake-tour run/screenshots
mkdir -p run
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:12
narrator:0
OPTIONS

film="${STRAKE_FILM:-0}"
launcher=(./gradlew runClient --no-daemon --console=plain -Dvoidcraft.devCommands=true)
export STRAKE_FILM="${film}"
export STRAKE_REMESH="${STRAKE_REMESH:-0}"
# STRAKE_PASS=off turns the main viewscreen's hull-camera pass off (every panel shows its status field).
if [ "${STRAKE_PASS:-on}" = "off" ]; then
    export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} -Dvoidcraft.viewscreen.pass=off"
fi
xvfb_pid=""
if [ -z "${DISPLAY:-}" ] || [ "${FORCE_XVFB:-0}" = "1" ]; then
    if command -v Xvfb >/dev/null 2>&1; then
        display_number="${STRAKE_DISPLAY:-99}"
        echo "==> using Xvfb :${display_number}"
        Xvfb ":${display_number}" -screen 0 1280x720x24 >/dev/null 2>&1 &
        xvfb_pid=$!
        export DISPLAY=":${display_number}"
        sleep 2
    fi
fi
ffmpeg_pid=""

set -m
("${launcher[@]}" >"${log}" 2>&1) &
launcher_pid=$!
process_group="${launcher_pid}"
set +m

deadline=$((SECONDS + timeout_seconds))
while [ "${SECONDS}" -lt "${deadline}" ]; do
    if [ "${film}" = "1" ] && [ -z "${ffmpeg_pid}" ] && grep -q 'STRAKETOUR VIDEO START' "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -draw_mouse 0 -video_size 1280x720 -framerate 20 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -crf 23 -pix_fmt yuv420p "${out}/strake-tour.mp4" &
        ffmpeg_pid=$!
        echo "==> filming"
    fi
    if [ -n "${ffmpeg_pid}" ] && grep -q 'STRAKETOUR VIDEO STOP' "${log}" 2>/dev/null; then
        kill -INT "${ffmpeg_pid}" 2>/dev/null
        wait "${ffmpeg_pid}" 2>/dev/null
        ffmpeg_pid=""
        echo "==> film written"
    fi
    if grep -qE 'STRAKETOUR DONE|STRAKETOUR FAILED' "${log}" 2>/dev/null; then
        break
    fi
    if ! kill -0 "${launcher_pid}" 2>/dev/null; then
        break
    fi
    sleep 5
done

kill -TERM "-${process_group}" 2>/dev/null || true
sleep 8
kill -KILL "-${process_group}" 2>/dev/null || true
process_group=""

if ! grep -q 'STRAKETOUR DONE' "${log}"; then
    echo "FAIL: tour did not finish" >&2
    grep -E 'STRAKETOUR|Exception|ERROR|error:|BUILD FAILED|Compilation failed' "${log}" | tail -60 >&2
    exit 1
fi

mkdir -p "${out}"
copied=0
for name in \
    01-bow-quarter \
    02-port-beam \
    03-starboard-beam \
    03c-starboard-high \
    04-stern-high \
    05-dorsal \
    06-front \
    07-rear \
    08-low-cinematic \
    09-nacelle-engines \
    10-bridge-from-above \
    11-bridge-entry \
    12-captain-viewscreen \
    13-helm-viewscreen \
    14-bridge-consoles \
    15-bridge-looking-aft \
    16-main-hall \
    17-airlock \
    18-engineering \
    19-reactor-towers
do
    src="run/screenshots/${name}.png"
    if [ -s "${src}" ]; then
        cp "${src}" "${out}/${name}.png"
        copied=$((copied + 1))
    else
        echo "FAIL: missing ${src}" >&2
        exit 1
    fi
done
echo "PASS strake-tour: ${copied} shots in ${out}"
exit 0
