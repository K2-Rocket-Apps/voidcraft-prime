#!/usr/bin/env bash
#
# ADR-0149 Amendment 2's real-client check of how a phaser is held, where its beam starts, the rifle's scope and the
# holographic sight (PhaserHandlingTour). Evidence tooling, not a gate: the harness is installed for the run and
# removed afterwards, including when the run fails.
#
# Usage: capture.sh [output-dir]       (needs Java 17, Xvfb; PHASER_HANDLING_VIDEO=1 also films the run with ffmpeg)
# Exit:  0 only when the harness reported DONE, every trigger was taken and drew a beam, the client logged no
#        phaser-mesh or harness failure, and every shot exists.

set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/phaser-handling}"
log="${out}/client.log"
timeout_seconds="${PHASER_HANDLING_TIMEOUT:-1800}"
display_number="${PHASER_HANDLING_DISPLAY:-87}"

if [ -z "${JAVA_HOME:-}" ] && [ -x /usr/lib/jvm/java-17-openjdk-amd64/bin/java ]; then
    export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
fi
export PATH="${JAVA_HOME:+${JAVA_HOME}/bin:}${PATH}"
cd "${root}"

src="${root}/verification/phaser-handling/PhaserHandlingTour.java.txt"
dest="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/personal/PhaserHandlingTour.java"
bootstrap="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
backup="$(mktemp)"
cp "${bootstrap}" "${backup}"

restore() {
    [ -f "${backup}" ] && cp "${backup}" "${bootstrap}" && rm -f "${backup}"
    rm -f "${dest}"
}

cp "${src}" "${dest}"
python3 - "${bootstrap}" <<'PY'
import pathlib, sys
path = pathlib.Path(sys.argv[1])
text = path.read_text()
anchor = "        ThrusterLoopClient.registerAll();\n"
if anchor not in text:
    raise SystemExit("bootstrap register anchor missing")
text = text.replace(anchor, anchor + "        dev.voidcraft.adapter.fabric.client.personal.PhaserHandlingTour.register();\n", 1)
path.write_text(text)
PY

mkdir -p "${out}" run
rm -f "${log}"
rm -rf run/saves/phaser-handling run/screenshots run/config/voidcraft-phaser-optics.properties
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:3
renderDistance:8
narrator:0
tutorialStep:none
mainHand:"right"
OPTIONS

xvfb_pid=""
ffmpeg_pid=""
if [ -z "${DISPLAY:-}" ]; then
    Xvfb ":${display_number}" -screen 0 1600x900x24 -nolisten tcp > "${out}/xvfb.log" 2>&1 &
    xvfb_pid=$!
    export DISPLAY=":${display_number}"
    sleep 2
fi
if [ "${PHASER_HANDLING_VIDEO:-0}" = "1" ] && command -v ffmpeg > /dev/null; then
    ffmpeg -loglevel error -y -f x11grab -video_size 1600x900 -framerate 15 -i "${DISPLAY}" \
        -c:v libx264 -preset veryfast -crf 30 -pix_fmt yuv420p "${out}/run.mp4" > "${out}/ffmpeg.log" 2>&1 &
    ffmpeg_pid=$!
fi

setsid ./gradlew runClient --no-daemon --console=plain > "${log}" 2>&1 &
launcher_pid=$!
group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"
cleanup() {
    if [ -n "${ffmpeg_pid}" ]; then
        kill -INT "${ffmpeg_pid}" 2>/dev/null || true
        sleep 2
    fi
    if [ -n "${group}" ]; then
        kill -TERM "-${group}" 2>/dev/null || true
        sleep 3
        kill -KILL "-${group}" 2>/dev/null || true
    fi
    [ -n "${xvfb_pid}" ] && kill "${xvfb_pid}" 2>/dev/null || true
    restore
}
trap cleanup EXIT

deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "PHASERHANDLING DONE" "${log}" 2>/dev/null; do
    if ! kill -0 "${launcher_pid}" 2>/dev/null; then
        echo "FAIL: the client exited before the harness finished" >&2
        tail -60 "${log}" >&2
        exit 1
    fi
    if (( SECONDS > deadline )); then
        echo "FAIL: timed out after ${timeout_seconds}s" >&2
        tail -60 "${log}" >&2
        exit 1
    fi
    sleep 5
done
sleep 2

status=0
if grep -q "Phaser mesh .* will not be drawn" "${log}"; then
    echo "FAIL: the client could not load a phaser mesh" >&2
    status=1
fi
if grep -q "PHASERHANDLING FAIL" "${log}"; then
    echo "FAIL: the harness reported a failure" >&2
    grep "PHASERHANDLING FAIL" "${log}" >&2
    status=1
fi
if grep -q "PHASERHANDLING trigger .* taken=false" "${log}"; then
    echo "FAIL: a trigger pull was not taken" >&2
    status=1
fi
if grep -qE "Mixin apply.*failed|InvalidInjectionException|MixinTransformerError" "${log}"; then
    echo "FAIL: a mixin did not apply" >&2
    status=1
fi

for name in fp-pistol-hip fp-pistol-aim fp-pistol-fire fp-rifle-hip fp-rifle-fire fp-rifle-raising \
        fp-rifle-scope-4x fp-rifle-scope-8x fp-rifle-scope-fire fp-rifle-scope-holo-off fp-rifle-walk \
        settings-optics tp-back-rifle-ready tp-back-rifle-aim tp-back-rifle-fire tp-front-rifle-ready \
        tp-front-rifle-aim tp-front-pistol-ready tp-front-pistol-aim tp-back-pistol-fire \
        tp-front-rifle-aim-lefthanded fp-rifle-hip-lefthanded fp-rifle-fire-lefthanded; do
    if [ -s "run/screenshots/${name}.png" ]; then
        cp "run/screenshots/${name}.png" "${out}/${name}.png"
    else
        echo "FAIL: shot ${name} is missing" >&2
        status=1
    fi
done
grep "PHASERHANDLING" "${log}" | sed 's/^.*PHASERHANDLING/PHASERHANDLING/' > "${out}/shots.txt"
[ "${status}" -eq 0 ] && echo "ok   phaser handling screenshots in ${out}"
exit "${status}"
