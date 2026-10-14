#!/usr/bin/env bash
#
# Photographs the two command chairs where they stand, as the shipped models draw them. It was the owner's concept
# review before the final chair models were built (master plan Phase 5 gate), and now photographs those models: the
# Halcyon's Conn seat in her cockpit, and a Captain's command chair set on the Endeavour's bridge behind her Captain's
# console. Each from the front, the side, behind, at three-quarters, wide, and from the seated eye with the rig lit.
# It also logs every block round each chair (cells.txt), which concept_sheets.py uses to draw the design
# (scripts/chair_design.py) in the real space.
#
# Copies ChairConcepts.java.txt into the client source tree for one run and takes it out again, as the other tours do.
#
# Usage: verification/chair-concepts/capture.sh [out-dir]   (needs JDK 17, Xvfb, python3 with Pillow)
#   CHAIR_CONCEPTS_TIMEOUT  seconds before the run is abandoned (default 2400)
#   CHAIR_CONCEPTS_DISPLAY  the Xvfb display (default :93)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/chair-concepts}"
log="${out}/client.log"
timeout_seconds="${CHAIR_CONCEPTS_TIMEOUT:-2400}"
display_number="${CHAIR_CONCEPTS_DISPLAY:-:93}"
here="${root}/verification/chair-concepts"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/seat/ChairConcepts.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/tour.txt" "${out}/cells.txt"
bootstrap_backup="$(mktemp)"
cp "${bootstrap}" "${bootstrap_backup}"
launcher_pid=""
process_group=""
xvfb_pid=""
ffmpeg_pid=""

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
}
trap restore EXIT

cp "${here}/ChairConcepts.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.seat.ChairConcepts.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/chair-concepts run/screenshots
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

echo "==> launching the development client with the chair-concept harness installed on ${DISPLAY}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true -Dvoidcraft.bridgeDiagnostics=true \
    > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
finished=1
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "CHAIRCONCEPT (DONE|FAILED) " "${log}" 2>/dev/null; do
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
    sleep 2
done
sleep 4
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

grep -E "CHAIRCONCEPT" "${log}" | sed 's/^.*CHAIRCONCEPT/CHAIRCONCEPT/' > "${out}/tour.txt"
grep -E "^CHAIRCONCEPT CELL " "${out}/tour.txt" > "${out}/cells.txt"
for name in $(sed -n 's/^CHAIRCONCEPT shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    [ -s "run/screenshots/${name}.png" ] && cp "run/screenshots/${name}.png" "${out}/${name}.png"
done


shots="$(sed -n 's/^CHAIRCONCEPT shot \([^ ]*\).*/\1/p' "${out}/tour.txt" | wc -l)"
copied="$(ls "${out}"/*.png 2>/dev/null | wc -l)"
echo "finished=${finished} shots=${shots} copied=${copied} cells=$(wc -l < "${out}/cells.txt")"
python3 "${here}/concept_sheets.py" "${out}" || exit 1
[ "${finished}" -eq 1 ] && [ "${shots}" -gt 0 ] && [ "${shots}" -eq "${copied}" ]
