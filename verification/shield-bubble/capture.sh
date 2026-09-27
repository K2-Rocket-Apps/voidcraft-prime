#!/usr/bin/env bash
#
# Photographs and films the shield bubble (ADR-0063 D10) from a real development client.
#
# Evidence tooling, not a gate. It copies ShieldBubblePreview.java.txt into the client source tree,
# adds its register() call to the client bootstrap, starts its own Xvfb display, runs
# `./gradlew runClient` on it, starts recording the display with ffmpeg when the harness reports
# RUN, waits for DONE, copies the PNGs it named and the video into the output directory, and then
# puts both source files back exactly as they were, whatever happened. README.md says what the
# frames prove and what they do not.
#
# Usage: capture.sh [output-dir]
# Needs: JDK 17, Xvfb, ffmpeg.
# Exit:  0 only when the harness reported DONE, every PNG it named exists and is non-empty, and the
#        video is non-empty.

set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/shield-bubble}"
log="${out}/client.log"
video="${out}/shield-bubble.mp4"
timeout_seconds="${SHIELD_PREVIEW_TIMEOUT:-2400}"
display_number="${SHIELD_PREVIEW_DISPLAY:-:97}"
here="${root}/verification/shield-bubble"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/shield/ShieldBubblePreview.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
# Not the first line: a JAVA_TOOL_OPTIONS in the environment prints its own line ahead of the version.
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || {
    echo "FAIL: run under Java 17, CI's toolchain (found: ${java_major:-no java}). Set JAVA_HOME." >&2
    exit 1
}
command -v Xvfb >/dev/null && command -v ffmpeg >/dev/null || {
    echo "FAIL: needs Xvfb and ffmpeg" >&2
    exit 1
}

mkdir -p "${out}"
rm -f "${log}" "${video}"
bootstrap_backup="$(mktemp)"
cp "${bootstrap}" "${bootstrap_backup}"
process_group=""
xvfb_pid=""
ffmpeg_pid=""

restore() {
    if [ -n "${ffmpeg_pid}" ]; then
        kill -INT "${ffmpeg_pid}" 2>/dev/null
        sleep 3
    fi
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

cp "${here}/ShieldBubblePreview.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor,
    "        dev.voidcraft.adapter.fabric.client.shield.ShieldBubblePreview.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/shield-bubble run/screenshots
mkdir -p run
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:10
narrator:0
OPTIONS

echo "==> starting Xvfb ${display_number}"
Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out}/xvfb.log" 2>&1 &
xvfb_pid=$!
sleep 2

echo "==> launching the development client with the preview harness installed"
DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain -Dvoidcraft.devCommands=true \
    --args="--width 1280 --height 720" > "${log}" 2>&1 < /dev/null &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "SHIELDPREVIEW (DONE|FAILED)" "${log}" 2>/dev/null; do
    if [ -z "${ffmpeg_pid}" ] && grep -q "SHIELDPREVIEW RUN" "${log}" 2>/dev/null; then
        echo "==> recording ${video}"
        ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 20 -i "${display_number}" \
            -c:v libx264 -preset veryfast -crf 24 -pix_fmt yuv420p "${video}" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
    fi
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
    sleep 1
done

if [ -n "${ffmpeg_pid}" ]; then
    kill -INT "${ffmpeg_pid}" 2>/dev/null
    wait "${ffmpeg_pid}" 2>/dev/null
    ffmpeg_pid=""
fi

if grep -q "SHIELDPREVIEW FAILED" "${log}"; then
    echo "FAIL: the harness reported a failure" >&2
    grep "SHIELDPREVIEW" "${log}" >&2
    exit 1
fi

grep -E "SHIELDPREVIEW" "${log}" | sed 's/^.*SHIELDPREVIEW/SHIELDPREVIEW/' > "${out}/shots.txt"
grep -E "voidcraft/scenario|Voidcraft fire|fire:" "${log}" > "${out}/server-lines.txt" 2>/dev/null || true
shots="$(grep -c "SHIELDPREVIEW shot " "${out}/shots.txt")"
[ "${shots}" -gt 0 ] || {
    echo "FAIL: the harness reported DONE without taking a shot" >&2
    exit 1
}

# Screenshot.grab writes asynchronously; give the last one a moment.
sleep 3
missing=0
while read -r name; do
    source_png="run/screenshots/${name}.png"
    if [ -s "${source_png}" ]; then
        cp "${source_png}" "${out}/${name}.png"
    else
        echo "FAIL: ${source_png} is missing or empty" >&2
        missing=1
    fi
done < <(sed -n 's/^SHIELDPREVIEW shot \([^ ]*\) .*/\1/p' "${out}/shots.txt")

[ -s "${video}" ] || { echo "FAIL: no video recorded" >&2; missing=1; }
[ "${missing}" -eq 0 ] || exit 1
echo "ok   ${shots} screenshots and ${video} in ${out}"
