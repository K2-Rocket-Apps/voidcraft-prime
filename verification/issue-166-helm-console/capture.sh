#!/usr/bin/env bash
#
# Captures the Issue #166 Helm console from a real development client under Xvfb.
#
# This is evidence tooling, not a gate, and README.md says what it does not prove. The temporary
# HelmConsolePreview harness draws the real HelmConsolePanel on the TITLE SCREEN from SYNTHETIC
# readings, pushed through the real HelmConsolePresentation.viewOf. It needs the temporary source
# changes README.md describes, plus Xvfb and ffmpeg on the host (ImageMagick's `import` is used for
# a still when it is installed, and ffmpeg's single-frame x11grab when it is not). Run it under the
# Java 17 toolchain CI uses. This script is copied from Issue #162's capture.sh almost unchanged;
# only the state names, the harness class name, and the crop geometry differ.
#
# One client launch takes every requested state: the script writes the state's name to
# /tmp/helmconsolepreview.state, waits for the harness to log that it drew it, and grabs the
# screen, cropped to the panel and its caption.
#
# Usage: capture.sh all|<state>... [--out output-dir]
#   states: at-rest at-speed saturated power-starved degraded-actuators allocator-failed no-signal
#   all     every state above                                            -> <out>/<state>.png
# Also writes <out>/states.txt: the inputs, and the layout audit, the harness logged per state.
#
# Gradle runs with --offline unless CAPTURE_ONLINE=1 is set.
#
# Exit: 0 only when every requested PNG exists and is not empty.

set -uo pipefail

all_states=(at-rest at-speed saturated power-starved degraded-actuators allocator-failed no-signal)
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${root}/build/reports/helm-console"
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
        at-rest | at-speed | saturated | power-starved | degraded-actuators | allocator-failed | no-signal)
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

display=":79"
state_file="/tmp/helmconsolepreview.state"
log="${out}/client.log"
harness="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge"
harness="${harness}/HelmConsolePreview.java"
bootstrap="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
bootstrap="${bootstrap}/VoidcraftClientBootstrap.java"

for tool in Xvfb ffmpeg; do
    command -v "${tool}" >/dev/null 2>&1 || {
        echo "FAIL: ${tool} is required" >&2
        exit 1
    }
done

[ -f "${harness}" ] && grep -q 'HelmConsolePreview.register()' "${bootstrap}" || {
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

# GUI scale 2 on a 1280x720 window is a 640x360 GUI. Helm's 216x222 panel sits centred in it (at
# GUI 212,69), a lot narrower than Tactical's 476x266 panel, which is why the crop below is not
# simply "the panel plus a small margin" the way issue-162's capture.sh's is: the caption line
# ("Issue #166 preview: degraded-actuators (synthetic inputs, title screen)") is wider than the
# panel itself, so the crop has to stay wide even though the panel it is centred on is narrow.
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
    wait_for "HELMCONSOLEPREVIEW drew ${state}" 900
    sleep 3
    raw="${out}/${state}.raw.png"
    if command -v import >/dev/null 2>&1; then
        DISPLAY="${display}" import -window root "${raw}" || exit 1
    else
        # No ImageMagick on this host: one frame of the same root window, same pixels.
        ffmpeg -y -loglevel error -f x11grab -draw_mouse 0 -video_size 1280x720 -i "${display}" \
            -frames:v 1 "${raw}" || exit 1
    fi
    # The panel is 216x222 GUI px, real pixels 432x444 at (424,138) (guiScale 2, centred in the
    # 640x360 GUI): 10 px taller and 5 px higher (GUI) than the pre-fix 216x212 panel, since the
    # combined Control/Status line became two rows (PANEL_HEIGHT 212->222, BUTTONS_TOP_OFFSET
    # 134->144). The crop keeps a wide, short band: 40px real in from each side (so the caption,
    # which runs past the panel's own right edge, is never cut) and a band above the panel's top for
    # the caption plus a margin below the maneuver buttons' own bottom edge (real y 598, against the
    # pre-fix 588). crop: w:h:x:y.
    ffmpeg -y -loglevel error -i "${raw}" -vf "crop=1200:530:40:90" "${out}/${state}.png" || exit 1
    rm -f "${raw}"
    [ -s "${out}/${state}.png" ] || {
        echo "FAIL: ${out}/${state}.png is missing or empty" >&2
        exit 1
    }
    echo "ok   ${out}/${state}.png"
done

# What went into each shot, and what the harness measured about its layout with the client's font.
grep -F "HELMCONSOLEPREVIEW" "${log}" | sed -E 's/^.*HELMCONSOLEPREVIEW /HELMCONSOLEPREVIEW /' \
    > "${out}/states.txt"
echo "ok   ${out}/states.txt"
