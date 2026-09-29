#!/usr/bin/env bash
#
# Live evidence for the USS Cosco program's player-facing features, from a real development client:
# the ship picker (ADR-0074), turbolifts (ADR-0075) and the upgraded Helm (ADR-0077).
#
# Copies FeatureTour.java.txt into the client source tree for one run and takes it out again, and
# films the run. Asserts from the client's own FEATURETOUR lines:
#   - the bare /voidcraftdev scenario sandbox opened the picker (the USS Cosco its default), and choosing
#     the Endeavour, the second card, started her;
#   - a turbolift panel listed both pads, and each ride landed the player on top of the other pad;
#   - the Helm opened, its NAV page turned, and /helm goto moved her more than 20 m by autopilot.
#   - a ride taken while she flies forward lands the held rider on the pad in her own frame.
#
# Usage: verification/cosco-program-tour/capture.sh [out-dir]   (needs JDK 17, Xvfb, ffmpeg)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/cosco-program-tour}"
log="${out}/client.log"
timeout_seconds="${FEATURE_TOUR_TIMEOUT:-1800}"
display_number="${FEATURE_TOUR_DISPLAY:-:94}"
here="${root}/verification/cosco-program-tour"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/FeatureTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png "${out}/feature-tour.mp4"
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

cp "${here}/FeatureTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.bridge.FeatureTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/cosco-program-tour run/screenshots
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

echo "==> launching the development client with the feature tour installed on ${DISPLAY}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

recording=0
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "FEATURETOUR (DONE|FAILED)" "${log}" 2>/dev/null; do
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
    if [ "${recording}" -eq 0 ] && grep -q "FEATURETOUR /voidcraftdev scenario sandbox" "${log}" 2>/dev/null; then
        ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 12 -i "${DISPLAY}" \
            -c:v libx264 -preset veryfast -pix_fmt yuv420p "${out}/feature-tour.mp4" \
            < /dev/null > "${out}/ffmpeg.log" 2>&1 &
        ffmpeg_pid=$!
        recording=1
        echo "==> recording to ${out}/feature-tour.mp4"
    fi
    sleep 2
done
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3 && ffmpeg_pid=""

if grep -q "FEATURETOUR FAILED" "${log}"; then
    echo "FAIL: the harness reported a failure" >&2
    grep "FEATURETOUR" "${log}" >&2
    exit 1
fi
sleep 3
grep -E "FEATURETOUR" "${log}" | sed 's/^.*FEATURETOUR/FEATURETOUR/' > "${out}/tour.txt"
for name in $(sed -n 's/^FEATURETOUR shot \([^ ]*\).*/\1/p' "${out}/tour.txt"); do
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
check("FEATURETOUR PICKER open: ScenarioPickerScreen" in text, "the bare scenario command opened the ship picker")
check(re.search(r"reply overlay=false: Your ship: Endeavour", text) is not None, "Launch started the sandbox with the Endeavour")
stops = re.search(r"TURBOLIFT panel here=(.+?) stops=(.*)", text)
check(stops is not None and stops.group(2).count("[") == 2, "the turbolift panel listed both pads"
      + (f" ({stops.group(2).strip()})" if stops else ""))
for label in ("arrived-engineering", "back-on-bridge"):
    m = re.search(r"WHERE " + label + r" .* horizontalOffset=([\d.]+) heightAbovePadTop=(-?[\d.]+)", text)
    ok = m is not None and float(m.group(1)) <= 1.0 and -0.1 <= float(m.group(2)) <= 0.6
    check(ok, f"the ride landed on the pad ({label}: " + (f"offset {m.group(1)} m, height {m.group(2)} m" if m else "no reading") + ")")
# Under way: the ride is decided on one tick and reaches the client a few later, while she flies on.
# The rider must stand on the engineering pad in her own frame all the same (ADR-0079).
speed = re.search(r"SPEED before-underway-ride ([\d.]+) m/s", text)
under = re.search(r"WHERE arrived-underway .* held heldOffset=([\d.]+)", text)
check(speed is not None and float(speed.group(1)) >= 2.0,
      f"she was under way for the second ride ({speed.group(1) if speed else '?'} m/s)")
check(under is not None and float(under.group(1)) <= 0.3,
      "a ride under way landed the held rider on the pad in her frame ("
      + (f"offset {under.group(1)} m" if under else "no held reading") + ")")
check("tab voidcraft.helm.page.nav pressed" in text, "the Helm's NAV page turned")
moved = [float(v) for v in re.findall(r"AUTOPILOT t=\d+s moved=([\d.]+) m", text)]
check(bool(moved) and max(moved) > 20.0, f"/helm goto moved her by autopilot (max {max(moved) if moved else 0:.1f} m)")
sys.exit(1 if failures else 0)
PY
status=$?
echo "==> evidence in ${out}"
exit "${status}"
