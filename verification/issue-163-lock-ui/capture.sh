#!/usr/bin/env bash
#
# Captures the Issue #163 lock indicator from a real development client under Xvfb.
#
# This is evidence tooling, not a gate, and it says what it does not prove in README.md: it feeds the
# real LockTracker and LockIndicator SYNTHETIC lock reports and draws them on the title screen. It
# needs the two temporary source changes README.md describes, and Xvfb, ImageMagick's `import`, and
# ffmpeg on the host. Run it under the Java 17 toolchain CI uses.
#
# Usage: capture.sh states|safe|clip [output-dir]
#   states  a screenshot of every lock state, default palette      -> <out>/states.png
#   safe    the same with the colour-safe palette                  -> <out>/safe.png
#   clip    14 s of a scripted acquire -> jam -> lose -> reacquire -> <out>/clip.mp4, <out>/clip.gif
#
# Exit: 0 only when the requested artifact exists and is not empty.

set -uo pipefail

mode="${1:-}"
case "${mode}" in
    states | safe | clip) ;;
    *)
        echo "usage: $0 states|safe|clip [output-dir]" >&2
        exit 2
        ;;
esac

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${2:-${root}/build/reports/lock-ui}"
display=":77"
safe_flag="/tmp/lockpreview-safe.flag"
log="${out}/${mode}.log"

for tool in Xvfb import ffmpeg; do
    command -v "${tool}" >/dev/null 2>&1 || {
        echo "FAIL: ${tool} is required" >&2
        exit 1
    }
done

# CI pins Java 17. Under a newer JDK the build requests an unpinned lwjgl and dependency verification
# refuses it, which surfaces as an obscure Gradle failure seconds into the launch.
java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n '1s/.*version "\([0-9]*\).*/\1/p')"
[ "${java_major}" = "17" ] || {
    echo "FAIL: run under Java 17, CI's toolchain (found: ${java_major:-no java}). Set JAVA_HOME." >&2
    exit 1
}

mkdir -p "${out}" "${root}/run"
rm -f "${out}/${mode}".png "${out}/${mode}".mp4 "${out}/${mode}".gif "${log}"

# GUI scale 2 on a 1280x720 window is a 640x360 GUI: room for three columns of rows.
printf 'guiScale:2\nonboardAccessibility:false\n' > "${root}/run/options.txt"
if [ "${mode}" = "safe" ]; then touch "${safe_flag}"; else rm -f "${safe_flag}"; fi

Xvfb "${display}" -screen 0 1280x720x24 > "${out}/xvfb.log" 2>&1 &
xvfb_pid=$!
sleep 2

cd "${root}"
DISPLAY="${display}" setsid ./gradlew runClient --no-daemon --console=plain \
    --args="--width 1280 --height 720" > "${log}" 2>&1 &
launcher_pid=$!
process_group="$(ps -o pgid= -p "${launcher_pid}" | tr -d ' ')"

cleanup() {
    [ -n "${process_group}" ] && kill -TERM "-${process_group}" 2>/dev/null
    sleep 4
    [ -n "${process_group}" ] && kill -KILL "-${process_group}" 2>/dev/null
    kill "${xvfb_pid}" 2>/dev/null
    rm -f "${safe_flag}"
}
trap cleanup EXIT

deadline=$(( SECONDS + 900 ))
until grep -qF "LOCKPREVIEW WIDEST" "${log}"; do
    if ! kill -0 "${launcher_pid}" 2>/dev/null; then
        echo "FAIL: the client exited before the preview drew" >&2
        tail -30 "${log}" >&2
        exit 1
    fi
    if (( SECONDS > deadline )); then
        echo "FAIL: timed out waiting for the preview" >&2
        tail -30 "${log}" >&2
        exit 1
    fi
    sleep 2
done

# The preview logs the real width of every string it can show: keep it beside the artifacts.
grep -E "LOCKPREVIEW" "${log}" | sed 's/^.*LOCKPREVIEW/LOCKPREVIEW/' > "${out}/${mode}-widths.txt"

case "${mode}" in
    states | safe)
        sleep 10
        DISPLAY="${display}" import -window root "${out}/${mode}.png" || exit 1
        artifact="${out}/${mode}.png"
        ;;
    clip)
        sleep 4
        # x11grab delivers 1280x720; crop to the scripted lock's block and upscale with
        # nearest-neighbour so the pixels stay crisp. crop takes w:h:x:y.
        ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 15 -i "${display}" -t 14 \
            -vf "crop=400:112:752:6,scale=800:224:flags=neighbor" -pix_fmt yuv420p \
            "${out}/clip.mp4" || { echo "FAIL: recording failed" >&2; exit 1; }
        ffmpeg -y -loglevel error -i "${out}/clip.mp4" \
            -vf "fps=10,scale=640:-1:flags=neighbor,split[a][b];[a]palettegen=max_colors=32[p];[b][p]paletteuse=dither=none" \
            "${out}/clip.gif" || { echo "FAIL: gif encoding failed" >&2; exit 1; }
        artifact="${out}/clip.mp4"
        ;;
esac

[ -s "${artifact}" ] || {
    echo "FAIL: ${artifact} is missing or empty" >&2
    exit 1
}
echo "ok   ${artifact}"
