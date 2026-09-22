#!/usr/bin/env bash
#
# Captures the Issue #164 tactical plot from a real development client under Xvfb.
#
# This is evidence tooling, not a gate, and README.md says what it does not prove. The temporary
# ContactPlotPreview harness draws the real ContactPlotPanel and LockIndicator rows, composed as
# ScienceHud composes them, on the TITLE SCREEN from SYNTHETIC per-observer Science reports, pushed
# through the real ScienceHudPresentation.plotOf and the real client LockTracker. It needs the
# temporary source changes README.md describes, plus
# Xvfb and ffmpeg on the host (ImageMagick's `import` is used for a still when it is installed, and
# ffmpeg's single-frame x11grab when it is not). Run it under the Java 17 toolchain CI uses.
#
# One client launch takes every requested state: the script writes the state's name to
# /tmp/contactplotpreview.state, waits for the harness to log that it drew it, and grabs the
# screen, cropped to the panel and its caption.
#
# Usage: capture.sh all|<state>... [--out output-dir]
#   states: zero-contacts mixed-confidence stale jammed decoy colour-safe no-text-alternatives
#           console-plot many-page-1 many-page-2 benchmark (benchmark logs timings; its PNG is not kept)
#   all     every state above                                   -> <out>/<state>.png
# Also writes <out>/states.txt: the inputs and the decided plot entries the harness logged per state.
#
# Gradle runs with --offline unless CAPTURE_ONLINE=1 is set.
#
# Exit: 0 only when every requested PNG exists and is not empty.

set -uo pipefail

all_states=(zero-contacts mixed-confidence stale jammed decoy colour-safe no-text-alternatives
    console-plot many-page-1 many-page-2 benchmark)
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${root}/build/reports/tactical-plot"
states=()
while [ $# -gt 0 ]; do
    case "$1" in
        --out)
            out="${2:?--out needs a directory}"
            shift 2
            ;;
        all)
            states+=("${all_states[@]}")
            shift
            ;;
        zero-contacts | mixed-confidence | stale | jammed | decoy | colour-safe | no-text-alternatives \
            | console-plot | many-page-1 | many-page-2 | benchmark)
            states+=("$1")
            shift
            ;;
        *)
            echo "usage: $0 all|<state>... [--out output-dir]" >&2
            echo "  states: ${all_states[*]}" >&2
            exit 2
            ;;
    esac
done
[ "${#states[@]}" -gt 0 ] || {
    echo "usage: $0 all|<state>... [--out output-dir]" >&2
    exit 2
}

display=":78"
state_file="/tmp/contactplotpreview.state"
log="${out}/client.log"
harness="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/sensor"
harness="${harness}/ContactPlotPreview.java"
bootstrap="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
bootstrap="${bootstrap}/VoidcraftClientBootstrap.java"

for tool in Xvfb ffmpeg; do
    command -v "${tool}" >/dev/null 2>&1 || {
        echo "FAIL: ${tool} is required" >&2
        exit 1
    }
done

[ -f "${harness}" ] && grep -q 'ContactPlotPreview.register()' "${bootstrap}" || {
    echo "FAIL: install the temporary harness first (README.md, 'Reproducing it')" >&2
    exit 1
}

# CI pins Java 17. Under a newer JDK the build requests an unpinned lwjgl and dependency verification
# refuses it, which surfaces as an obscure Gradle failure seconds into the launch.
java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
# Scans every line rather than only the first: a JVM with JAVA_TOOL_OPTIONS set prints a
# "Picked up ..." preamble before its version line.
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || {
    echo "FAIL: run under Java 17, CI's toolchain (found: ${java_major:-no java}). Set JAVA_HOME." >&2
    exit 1
}

offline="--offline"
[ "${CAPTURE_ONLINE:-0}" = "1" ] && offline=""

mkdir -p "${out}" "${root}/run"
rm -f "${log}" "${out}/states.txt"
for state in "${states[@]}"; do rm -f "${out}/${state}.png"; done

# GUI scale 2 on a 1280x720 window is a 640x360 GUI; the plot and its legend sit at its top left.
printf 'guiScale:2\nonboardAccessibility:false\n' > "${root}/run/options.txt"
printf '%s\n' "${states[0]}" > "${state_file}"

# -nocursor: the X server's own pointer would otherwise sit in the middle of the panel.
Xvfb "${display}" -nocursor -screen 0 1280x720x24 > "${out}/xvfb.log" 2>&1 &
xvfb_pid=$!
sleep 2

cd "${root}"
# shellcheck disable=SC2086 # ${offline} is deliberately empty or one word
DISPLAY="${display}" setsid ./gradlew runClient ${offline} --no-daemon --console=plain \
    --args="--width 1280 --height 720" > "${log}" 2>&1 &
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
    wait_for "CONTACTPLOTPREVIEW drew ${state}" 900
    sleep 3
    raw="${out}/${state}.raw.png"
    if command -v import >/dev/null 2>&1; then
        DISPLAY="${display}" import -window root "${raw}" || exit 1
    else
        # No ImageMagick on this host: one frame of the same root window, same pixels.
        ffmpeg -y -loglevel error -f x11grab -draw_mouse 0 -video_size 1280x720 -i "${display}" \
            -frames:v 1 "${raw}" || exit 1
    fi
    # The caption, the plot, its legend and the lock rows fit the top-left 900x440 real pixels; the console
    # states draw the whole 476x266 panel centred in the GUI, so they keep the whole window. crop: w:h:x:y.
    crop="crop=900:440:0:0"
    case "${state}" in
        zero-contacts | console-plot) crop="crop=1280:720:0:0" ;;
    esac
    if [ "${state}" = "benchmark" ]; then
        rm -f "${raw}"
        echo "ok   ${state} (timings in states.txt)"
        continue
    fi
    ffmpeg -y -loglevel error -i "${raw}" -vf "${crop}" "${out}/${state}.png" || exit 1
    rm -f "${raw}"
    [ -s "${out}/${state}.png" ] || {
        echo "FAIL: ${out}/${state}.png is missing or empty" >&2
        exit 1
    }
    echo "ok   ${out}/${state}.png"
done

# What went into each shot, and what the plot decided from it.
grep -F "CONTACTPLOTPREVIEW" "${log}" | sed -E 's/^.*CONTACTPLOTPREVIEW /CONTACTPLOTPREVIEW /' \
    > "${out}/states.txt"
echo "ok   ${out}/states.txt"
