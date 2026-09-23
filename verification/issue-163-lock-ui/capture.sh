#!/usr/bin/env bash
#
# Captures the Issue #163 lock indicator from a real development client under Xvfb.
#
# This is evidence tooling, not a gate, and it says what it does not prove in README.md. The three
# LockPreview modes feed the real LockTracker and LockIndicator SYNTHETIC lock reports; the two
# TacticalPreview modes feed the real Tactical console panel locks the real server pipeline
# produced. Both draw on the title screen. Each needs the temporary source changes README.md
# describes, plus Xvfb and ffmpeg on the host (ImageMagick's `import` is used for a still when it
# is installed, and ffmpeg's single-frame x11grab when it is not). Run it under the Java 17
# toolchain CI uses.
#
# Usage: capture.sh states|safe|clip|tactical|tactical-lost [output-dir]
#   states         a screenshot of every lock state, default palette      -> <out>/states.png
#   safe           the same with the colour-safe palette                  -> <out>/safe.png
#   clip           14 s of a scripted acquire -> jam -> lose -> reacquire -> <out>/clip.mp4, .gif
#   tactical       the Tactical console panel: acquiring, locked, jammed  -> <out>/tactical.png
#   tactical-lost  the same panel: lost, no locks held, no signal         -> <out>/tactical-lost.png
#
# Exit: 0 only when the requested artifact exists and is not empty.

set -uo pipefail

mode="${1:-}"
case "${mode}" in
    states | safe | clip | tactical | tactical-lost) ;;
    *)
        echo "usage: $0 states|safe|clip|tactical|tactical-lost [output-dir]" >&2
        exit 2
        ;;
esac

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${2:-${root}/build/reports/lock-ui}"
display=":77"
safe_flag="/tmp/lockpreview-safe.flag"
set2_flag="/tmp/tacticalpreview-set2.flag"
log="${out}/${mode}.log"

# Which harness this mode drives, and the line it logs once it has drawn.
case "${mode}" in
    tactical | tactical-lost) marker="TACTICALPREVIEW panel" ;;
    *) marker="LOCKPREVIEW WIDEST" ;;
esac

for tool in Xvfb ffmpeg; do
    command -v "${tool}" >/dev/null 2>&1 || {
        echo "FAIL: ${tool} is required" >&2
        exit 1
    }
done

# CI pins Java 17. Under a newer JDK the build requests an unpinned lwjgl and dependency verification
# refuses it, which surfaces as an obscure Gradle failure seconds into the launch.
java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
# Scans every line rather than only the first: a JVM with JAVA_TOOL_OPTIONS set prints a
# "Picked up ..." preamble before its version line, and reading line 1 alone found no version at
# all there and refused to run on a perfectly good Java 17.
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || {
    echo "FAIL: run under Java 17, CI's toolchain (found: ${java_major:-no java}). Set JAVA_HOME." >&2
    exit 1
}

mkdir -p "${out}" "${root}/run"
rm -f "${out}/${mode}".png "${out}/${mode}".mp4 "${out}/${mode}".gif "${log}"

# GUI scale 2 on a 1280x720 window is a 640x360 GUI: room for three columns of rows.
printf 'guiScale:2\nonboardAccessibility:false\n' > "${root}/run/options.txt"
if [ "${mode}" = "safe" ]; then touch "${safe_flag}"; else rm -f "${safe_flag}"; fi
if [ "${mode}" = "tactical-lost" ]; then touch "${set2_flag}"; else rm -f "${set2_flag}"; fi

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
    rm -f "${safe_flag}" "${set2_flag}"
}
trap cleanup EXIT

deadline=$(( SECONDS + 900 ))
until grep -qF "${marker}" "${log}"; do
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

# Each preview logs what it drew — LockPreview the real width of every string it can show,
# TacticalPreview the server and client state of every lock in the shot. Keep it beside the
# artifacts: a screenshot of a lock is worth much less without the numbers behind it.
grep -E "LOCKPREVIEW|TACTICALPREVIEW" "${log}" \
    | sed -E 's/^.*(LOCKPREVIEW|TACTICALPREVIEW)/\1/' > "${out}/${mode}-widths.txt"

case "${mode}" in
    states | safe | tactical | tactical-lost)
        sleep 10
        if command -v import >/dev/null 2>&1; then
            DISPLAY="${display}" import -window root "${out}/${mode}.png" || exit 1
        else
            # No ImageMagick on this host: one frame of the same root window, same pixels.
            ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -i "${display}" \
                -frames:v 1 "${out}/${mode}.png" || exit 1
        fi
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
