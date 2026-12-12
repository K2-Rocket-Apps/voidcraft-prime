#!/usr/bin/env bash
# The owner's 2026-11-22 report, played in a real client: a singleplayer world, the Endeavour spawned, a Survival
# player at her Helm console with its screen open, throttle 100% and Up pressed on the console, to the release
# height and across into voidcraft:space. ASCENT_MODE=console (default) keeps the screen open, =view puts up the
# flight view, =closed closes the console after pressing Up. Run nothing else under Gradle meanwhile: the harness
# is copied into the source tree for the run and removed on exit.
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
mode="${ASCENT_MODE:-console}"
out="${1:-${root}/build/reports/planet-ascent-helm/${mode}${ASCENT_STALL:+-stall${ASCENT_STALL}}}"
log="${out}/client.log"
timeout_seconds="${ASCENT_TIMEOUT:-2400}"
display_number="${ASCENT_DISPLAY:-:82}"
here="${root}/verification/planet-ascent-helm"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/PlanetAscentTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }
mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/tour.txt"
bootstrap_backup="$(mktemp)"
cp "${bootstrap}" "${bootstrap_backup}"
launcher_pid=""
process_group=""
xvfb_pid=""

restore() {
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

cp "${here}/PlanetAscentTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.bridge.PlanetAscentTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/planet-ascent run/screenshots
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

export ASCENT_MODE="${mode}"
echo "==> launching the development client (mode ${mode}) on ${DISPLAY}"
setsid ./gradlew runClient --offline --no-daemon --console=plain -Dorg.gradle.workers.max=2 \
    -Dvoidcraft.devCommands=true -Dvoidcraft.bridgeDiagnostics=true \
    > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "ASCENTTOUR (DONE|FAILED)" "${log}" 2>/dev/null; do
    if ! kill -0 "${launcher_pid}" 2>/dev/null; then
        echo "FAIL: the client exited before the harness finished" >&2
        tail -40 "${log}" >&2
        break
    fi
    if (( SECONDS > deadline )); then
        echo "FAIL: timed out after ${timeout_seconds}s" >&2
        break
    fi
    sleep 5
done
sleep 5
grep -a -E "ASCENTTOUR|PLANET|gravity released|Issue #513|voidcraft/gravity|crew hold|CREW-HOLD|CREW-WAIT" "${log}" \
    | sed -E 's/^.*\] //' > "${out}/tour.txt"
for png in run/screenshots/*.png; do [ -s "${png}" ] && cp "${png}" "${out}/"; done
echo "==> ${out}/tour.txt"
