#!/usr/bin/env bash
#
# Live evidence for ADR-0148 (Issue #548): hull polarization, emergency breach fields, camouflage and the cloak, on a
# USS Strake spawned in voidcraft:space, from a real development client with its integrated server, filmed.
#
# The harness (HullDefenseTour.java.txt, copied into the client source tree for one run and taken out again) types
# /voidcraftdev space go and /voidcraftdev ship spawn strake, presses SHIELDS OFF at her Tactical console and
# POLARIZE / CAMO / CLOAK / OFF at her Defense Console, strikes her with /voidcraftdev damage inject, and
# grabs Minecraft's own framebuffer from fixed cameras outside and inside her. judge.py decides each check from the
# client's log (HDTOUR lines, the server's inspect replies) and from the frames themselves.
#
# Usage: verification/hull-defense/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg, python3 with Pillow)
#   HULL_DEFENSE_TIMEOUT   seconds before the run is abandoned (default 2400)
#   HULL_DEFENSE_DISPLAY   the Xvfb display (default :87)
#   HULL_DEFENSE_MODS      a directory of extra mod jars (Sodium, Iris) to put in run/mods for this run
#   HULL_DEFENSE_RENDERER  a label for the renderer variant, recorded in the report (default vanilla)
#   HULL_DEFENSE_SKY       full to keep ADR-0126's moving cube planets and motes (default: off, so two frames of the
#                          same view differ only by what this mod draws)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/hull-defense}"
log="${out}/client.log"
timeout_seconds="${HULL_DEFENSE_TIMEOUT:-2400}"
display_number="${HULL_DEFENSE_DISPLAY:-:87}"
renderer="${HULL_DEFENSE_RENDERER:-vanilla}"
extra_mods="${HULL_DEFENSE_MODS:-}"
here="${root}/verification/hull-defense"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/defense/HullDefenseTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/hull-defense.mp4" "${out}/tour.txt"
bootstrap_backup="$(mktemp)"
cp "${bootstrap}" "${bootstrap_backup}"
process_group=""
xvfb_pid=""
ffmpeg_pid=""
added_mods=()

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
    for jar in "${added_mods[@]}"; do rm -f "run/mods/${jar}"; done
}
trap restore EXIT

cp "${here}/HullDefenseTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.defense.HullDefenseTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/hull-defense-tour run/screenshots
mkdir -p run/mods
if [ -n "${extra_mods}" ]; then
    for jar in "${extra_mods}"/*.jar; do
        [ -e "${jar}" ] || continue
        name="$(basename "${jar}")"
        cp "${jar}" "run/mods/${name}"
        added_mods+=("${name}")
    done
fi
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:10
narrator:0
tutorialStep:none
OPTIONS

Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out}/xvfb.log" 2>&1 &
xvfb_pid=$!
sleep 2
export DISPLAY="${display_number}"

echo "==> launching the development client (${renderer}) with the hull defense tour on ${DISPLAY}"
# ADR-0126's cube planets and moons move across the sky between two frames, as do its motes; a frame comparison that
# asks whether anything of her is drawn must not be confused by a moon. HULL_DEFENSE_SKY=full keeps them.
sky_flags=(-Dvoidcraft.space.cubeBodies=off -Dvoidcraft.space.motes=off)
[ "${HULL_DEFENSE_SKY:-}" = "full" ] && sky_flags=()
setsid ./gradlew runClient -Dvoidcraft.tactical.layout=classic --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    -Dvoidcraft.defense.renderDiagnostics=true "${sky_flags[@]}" > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
finished=1
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "HDTOUR (DONE|FAILED) " "${log}" 2>/dev/null; do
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
    if [ "${recording}" -eq 0 ] && grep -q "HDTOUR found Strake" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 15 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/hull-defense.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
        echo "==> recording to ${out}/hull-defense.mp4"
    fi
    sleep 2
done
sleep 4
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

grep -E "HDTOUR|ADR-0148" "${log}" | sed 's/^.*\(HDTOUR\|ADR-0148\)/\1/' > "${out}/tour.txt"
for name in $(sed -n 's/^HDTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    [ -s "run/screenshots/${name}.png" ] && cp "run/screenshots/${name}.png" "${out}/${name}.png"
done

python3 "${here}/judge.py" "${out}" "${finished}" "${renderer}"
