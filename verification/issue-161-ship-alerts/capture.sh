#!/usr/bin/env bash
#
# Captures Issue #161's combat HUD and console alert strips from a real development client under Xvfb.
#
# This is evidence tooling, not a gate, and README.md says what it does not prove. The temporary
# AlertPreview harness raises SYNTHETIC occurrences into a real server-side ShipAlertBook, routes them
# with the real ShipAlertProjector for the right observer, encodes and decodes them with the real
# ShipAlertPacket codec, feeds the real client ShipAlertBoard, and draws them through the real
# ShipAlertPresentation and ShipAlertDrawing on the TITLE SCREEN. It needs the temporary source changes
# README.md describes, plus Xvfb and ffmpeg on the host (ImageMagick's `import` is used for a still
# when it is installed, and ffmpeg's single-frame x11grab when it is not). Run it under Java 17.
#
# One client launch takes every requested state: the script writes the state's name to
# /tmp/shipalertpreview.state, waits for the harness to log that it drew it, and grabs the screen.
#
# Usage: capture.sh all|<state>... [--size WxH] [--out output-dir]
#   states: hud-single hud-mixed hud-saturating tactical-strip engineering-strip captain-strip
#           colour-safe no-text-alternatives motion-flash
#   --size  the window size (default 1280x720; GUI scale is always 2). At any other size each PNG
#           is named <state>-<W>x<H>.png and the log <out>/states-<W>x<H>.txt.
# Also writes <out>/states.txt: the inputs, the server book, the wire entries, the placement and the
# client font's width of every drawn string, per state, plus the all-kinds font audit.
#
# Gradle runs with --offline unless CAPTURE_ONLINE=1 is set.
#
# Exit: 0 only when every requested PNG exists and is not empty.

set -uo pipefail

all_states=(hud-single hud-mixed hud-saturating tactical-strip engineering-strip captain-strip colour-safe
    no-text-alternatives motion-flash)
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${root}/build/reports/ship-alerts"
size="1280x720"
states=()
while [ $# -gt 0 ]; do
    case "$1" in
        --out)
            out="${2:?--out needs a directory}"
            shift 2
            ;;
        --size)
            size="${2:?--size needs WxH}"
            shift 2
            ;;
        all)
            states+=("${all_states[@]}")
            shift
            ;;
        hud-single | hud-mixed | hud-saturating | tactical-strip | engineering-strip | captain-strip | colour-safe \
            | no-text-alternatives | motion-flash)
            states+=("$1")
            shift
            ;;
        *)
            echo "usage: $0 all|<state>... [--size WxH] [--out output-dir]" >&2
            echo "  states: ${all_states[*]}" >&2
            exit 2
            ;;
    esac
done
[ "${#states[@]}" -gt 0 ] || {
    echo "usage: $0 all|<state>... [--size WxH] [--out output-dir]" >&2
    exit 2
}
width="${size%x*}"
height="${size#*x}"
suffix=""
[ "${size}" = "1280x720" ] || suffix="-${size}"

display=":79"
state_file="/tmp/shipalertpreview.state"
log="${out}/client${suffix}.log"
harness="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/alert"
harness="${harness}/AlertPreview.java"
bootstrap="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
bootstrap="${bootstrap}/VoidcraftClientBootstrap.java"

for tool in Xvfb ffmpeg; do
    command -v "${tool}" >/dev/null 2>&1 || {
        echo "FAIL: ${tool} is required" >&2
        exit 1
    }
done

[ -f "${harness}" ] && grep -q 'AlertPreview.register()' "${bootstrap}" || {
    echo "FAIL: install the temporary harness first (README.md, 'Reproducing it')" >&2
    exit 1
}

# CI pins Java 17. Scans every line: JAVA_TOOL_OPTIONS prints a "Picked up ..." preamble first.
java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || {
    echo "FAIL: run under Java 17, CI's toolchain (found: ${java_major:-no java}). Set JAVA_HOME." >&2
    exit 1
}

offline="--offline"
[ "${CAPTURE_ONLINE:-0}" = "1" ] && offline=""

mkdir -p "${out}" "${root}/run"
rm -f "${log}" "${out}/states${suffix}.txt"
for state in "${states[@]}"; do rm -f "${out}/${state}${suffix}.png"; done

# GUI scale 2: a 1280x720 window is a 640x360 GUI, as the Issue #163/#164 captures used.
printf 'guiScale:2\nonboardAccessibility:false\n' > "${root}/run/options.txt"
printf '%s\n' "${states[0]}" > "${state_file}"

Xvfb "${display}" -nocursor -screen 0 "${width}x${height}x24" > "${out}/xvfb.log" 2>&1 &
xvfb_pid=$!
sleep 2

cd "${root}"
# shellcheck disable=SC2086 # ${offline} is deliberately empty or one word
DISPLAY="${display}" setsid ./gradlew runClient ${offline} --no-daemon --console=plain \
    --args="--width ${width} --height ${height}" > "${log}" 2>&1 &
launcher_pid=$!
process_group="$(ps -o pgid= -p "${launcher_pid}" | tr -d ' ')"

cleanup() {
    [ -n "${process_group}" ] && kill -TERM "-${process_group}" 2>/dev/null
    sleep 4
    [ -n "${process_group}" ] && kill -KILL "-${process_group}" 2>/dev/null
    kill "${xvfb_pid}" 2>/dev/null
    rm -f "${state_file}"
}
trap cleanup EXIT

wait_for() {
    local marker="$1" limit="$2"
    local deadline=$(( SECONDS + limit ))
    until grep -qF "${marker}" "${log}"; do
        if ! kill -0 "${launcher_pid}" 2>/dev/null; then
            echo "FAIL: the client exited before the preview drew" >&2
            tail -30 "${log}" >&2
            exit 1
        fi
        if (( SECONDS > deadline )); then
            echo "FAIL: timed out waiting for: ${marker}" >&2
            tail -30 "${log}" >&2
            exit 1
        fi
        sleep 1
    done
}

for state in "${states[@]}"; do
    printf '%s\n' "${state}" > "${state_file}"
    # The first state waits for Gradle and the client to start; later ones only for a redraw.
    wait_for "SHIPALERTPREVIEW drew ${state}" 900
    sleep 3
    raw="${out}/${state}${suffix}.raw.png"
    if command -v import >/dev/null 2>&1; then
        DISPLAY="${display}" import -window root "${raw}" || exit 1
    else
        ffmpeg -y -loglevel error -f x11grab -draw_mouse 0 -video_size "${width}x${height}" -i "${display}" \
            -frames:v 1 "${raw}" || exit 1
    fi
    # The HUD sits in the window's top-right corner; the console states keep the whole window, since
    # where the strip lands relative to the panel is part of what they show. crop: w:h:x:y.
    case "${state}" in
        tactical-strip | engineering-strip | captain-strip) crop="crop=${width}:${height}:0:0" ;;
        motion-flash) crop="crop=820:200:$(( width - 820 )):0" ;;
        *) crop="crop=420:240:$(( width - 420 )):0" ;;
    esac
    ffmpeg -y -loglevel error -i "${raw}" -vf "${crop}" "${out}/${state}${suffix}.png" || exit 1
    rm -f "${raw}"
    [ -s "${out}/${state}${suffix}.png" ] || {
        echo "FAIL: ${out}/${state}${suffix}.png is missing or empty" >&2
        exit 1
    }
    echo "ok   ${out}/${state}${suffix}.png"
done

# What went into each shot, what the pipeline decided from it, and every drawn string's width.
grep -F "SHIPALERTPREVIEW" "${log}" | sed -E 's/^.*SHIPALERTPREVIEW /SHIPALERTPREVIEW /' \
    > "${out}/states${suffix}.txt"
echo "ok   ${out}/states${suffix}.txt"
