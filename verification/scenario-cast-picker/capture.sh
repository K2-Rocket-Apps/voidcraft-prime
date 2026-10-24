#!/usr/bin/env bash
#
# Live evidence for ADR-0136's cast picker, from a real development client under Xvfb.
#
# Copies CastPickerTour.java.txt into the client source tree for one run and takes it out again. Asserts from the
# client's own CASTTOUR lines:
#   - the bare /voidcraftdev scenario tow opened the cast picker, with its four roles;
#   - a click on the Tower dropdown opened its list, and a click on its second row chose the Endeavour, which the
#     server's own record of the cast then held;
#   - Launch started the tow with that cast (its reply's Cast: line);
#   - the dogfight's picker opened with its two roles, Escape closed an open list without closing the picker, and
#     Cancel closed it with nothing started;
#   - a typed cast naming a ship no role offers was refused by name.
#
# Usage: verification/scenario-cast-picker/capture.sh [out-dir]   (needs JDK 17 and Xvfb)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/scenario-cast-picker}"
log="${out}/client.log"
timeout_seconds="${CAST_TOUR_TIMEOUT:-1800}"
display_number="${CAST_TOUR_DISPLAY:-:93}"
here="${root}/verification/scenario-cast-picker"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/CastPickerTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png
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

cp "${here}/CastPickerTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.bridge.CastPickerTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/scenario-cast-picker run/screenshots
mkdir -p run
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:8
narrator:0
OPTIONS

Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out}/xvfb.log" 2>&1 &
xvfb_pid=$!
sleep 2
export DISPLAY="${display_number}"

echo "==> launching the development client with the cast picker tour installed on ${DISPLAY}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "CASTTOUR (DONE|FAILED)" "${log}" 2>/dev/null; do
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
    sleep 2
done
sleep 3
grep -E "CASTTOUR" "${log}" | sed 's/^.*CASTTOUR/CASTTOUR/' > "${out}/tour.txt"
for name in $(sed -n 's/^CASTTOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
    [ -s "run/screenshots/${name}.png" ] && cp "run/screenshots/${name}.png" "${out}/${name}.png"
done

python3 - "${out}/tour.txt" <<'PY'
import re, sys
text = open(sys.argv[1]).read()
failures = []
def check(ok, what):
    print(("ok   " if ok else "FAIL ") + what)
    if not ok:
        failures.append(what)
check("CASTTOUR FAILED" not in text, "the harness reported no failure")
check(re.search(r"PICKER tow title=TOW roles tower=2 towed=1 runner=2 shielded=4", text) is not None,
      "the bare scenario tow opened the cast picker with its four roles")
check("LIST tower open=true" in text, "a click on the Tower dropdown opened its list")
chosen = re.search(r"CHOSEN tower local=(\d+) server=(\d+) message=(.*)", text)
check(chosen is not None and chosen.group(1) == "1" and chosen.group(2) == "1" and "Endeavour" in chosen.group(3),
      "a click on its second row chose the Endeavour, and the server held it"
      + (f" (local {chosen.group(1)}, server {chosen.group(2)}, {chosen.group(3).strip()})" if chosen else ""))
check(re.search(r"reply: Cast: tower Endeavour, towed Drone \(default\), runner Corvette \(default\), shielded"
                r" Bastion \(default\)", text) is not None, "Launch started the tow with that cast")
check(re.search(r"PICKER dogfight title=DOGFIGHT roles=2", text) is not None, "the dogfight's picker opened")
check("LIST opponent open=true" in text, "its Opponent list opened")
check("LIST opponent open after Escape=false screen=ScenarioCastScreen" in text,
      "Escape closed the open list and left the picker open")
check("AFTER CANCEL screen=none" in text and "reply: no scenario is running" in text,
      "Cancel closed the picker and nothing started")
check("no ship called bogus for dogfight's opponent; choose raider or resolute or endeavour or strake" in text,
      "a typed cast naming a ship no role offers was refused by name")
sys.exit(1 if failures else 0)
PY
status=$?
echo "==> evidence in ${out}"
exit "${status}"
