#!/usr/bin/env bash
#
# Proves that a real dedicated server and a real Valkyrien Skies hull discover
# player-placed search and survey arrays. The sweep's per-observer result is
# asserted by SensorArrayPlacementIntegrationTest: a server terminal has no
# seated player and must not impersonate one just to make a smoke test green.
#
# Usage: scripts/block-built-sensor-smoke.sh
# Exit: 0 only when every assertion below holds.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
log_file="${report_dir}/block-built-sensor-smoke.log"
summary_file="${report_dir}/block-built-sensor-smoke.txt"
run_dir="run"
plate_x=8
plate_y=-60
plate_z=8

mkdir -p "${report_dir}" "${run_dir}"
rm -rf "${run_dir}/voidcraft-block-built-sensor-smoke" "${run_dir}/crash-reports"
printf 'eula=true\n' > "${run_dir}/eula.txt"

server_port="$(python3 - <<'PY'
import socket
with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    print(probe.getsockname()[1])
PY
)"

cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=voidcraft-block-built-sensor-smoke
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=4
simulation-distance=4
max-players=1
online-mode=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

: > "${log_file}"
: > "${summary_file}"

wait_for_line() {
    local pattern="$1" timeout_seconds="$2" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        grep -qE -- "${pattern}" "${log_file}" && return 0
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

drive_console() {
    wait_for_line 'For help, type' 300 || { echo stop; return 0; }
    echo 'voidcraftdev ship list'
    sleep 2
    echo "voidcraftdev ship spawnfixture ${plate_x} ${plate_y} ${plate_z}"
    wait_for_line 'Voidcraft developer test ship assembled' 60 || true
    sleep 25
    echo 'voidcraftdev ship list'
    wait_for_line 'active ships: ship#[0-9]+' 60 || { echo stop; return 0; }

    local ship_id
    ship_id="$(grep -oE 'active ships: ship#[0-9]+' "${log_file}" | tail -1 | grep -oE '[0-9]+$')"
    printf 'SHIP %s\n' "${ship_id}" >> "${summary_file}"
    echo "voidcraftdev inspect ship ${ship_id}"
    wait_for_line 'frame: ShipFrame\[' 60 || { echo stop; return 0; }
    sleep 2

    local anchor
    anchor="$(python3 - "${log_file}" <<'PY'
import math
import re
import sys

log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
matches = re.findall(
    r"frame: ShipFrame\[.*?modelAnchor=ModelPoint\[x=(-?[0-9.eE+]+), "
    r"y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\]", log)
if not matches:
    print("NONE")
else:
    x, y, z = (float(value) for value in matches[-1])
    print(f"{math.floor(x)} {math.floor(y) + 1} {math.floor(z)}")
PY
)"
    [ "${anchor}" != NONE ] || { echo stop; return 0; }
    local ax ay az
    read -r ax ay az <<< "${anchor}"
    printf 'SHIPYARD_LAYER %s %s %s\n' "${ax}" "${ay}" "${az}" >> "${summary_file}"

    # The core/conduit is a real ADR-0016 trunk, not a fixture power fraction.
    echo "forceload add $((ax - 8)) $((az - 8)) $((ax + 8)) $((az + 8))"
    echo "setblock ${ax} ${ay} ${az} voidcraft:reactor_core"
    echo "setblock ${ax} ${ay} $((az + 1)) voidcraft:power_conduit"
    echo "setblock ${ax} ${ay} $((az + 2)) voidcraft:search_array[facing=north]"
    # Both arrays must touch a power node. Search touches the conduit's north face;
    # survey touches its east face. Attached loads are not power nodes and therefore
    # cannot relay power through a second sensor cell.
    echo "setblock $((ax + 1)) ${ay} $((az + 1)) voidcraft:survey_array[facing=east]"
    sleep 8
    echo 'say SENSOR-PLACED-MARKER'
    echo "voidcraftdev inspect component ${ship_id}"
    echo "voidcraftdev inspect power ${ship_id}"
    sleep 4

    # A Minecraft state replacement must re-author the sensor axis.
    echo 'say SENSOR-ROTATED-MARKER'
    echo "setblock ${ax} ${ay} $((az + 2)) voidcraft:search_array[facing=south]"
    sleep 6
    echo "voidcraftdev inspect component ${ship_id}"
    sleep 3

    # A destroyed dish must have no remaining physical component.
    echo 'say SENSOR-BROKEN-MARKER'
    echo "setblock $((ax + 1)) ${ay} $((az + 1)) air"
    sleep 6
    echo "voidcraftdev inspect component ${ship_id}"
    sleep 3
    echo stop
}

set +e
drive_console | ./gradlew runServer --no-daemon --console=plain \
    -Dvoidcraft.devCommands=true 2>&1 | tee -a "${log_file}"
gradle_status="${PIPESTATUS[1]}"
set -e

fail() {
    echo "FAIL: $*" >&2
    echo "FAIL: $*" >> "${summary_file}"
    exit 1
}

require_line() {
    local description="$1" pattern="$2"
    if grep -qE -- "${pattern}" "${log_file}"; then
        echo "ok   ${description}" | tee -a "${summary_file}"
    else
        fail "${description} (expected: ${pattern})"
    fi
}

reject_line() {
    local description="$1" pattern="$2"
    if grep -qE -- "${pattern}" "${log_file}"; then
        echo "FAIL ${description}" >&2
        grep -nE -- "${pattern}" "${log_file}" | head -20 >&2
        fail "${description}"
    fi
    echo "ok   ${description}" | tee -a "${summary_file}"
}

{
    echo '# block-built sensor placement runtime smoke'
    echo "serverPort: ${server_port}"
    echo "gradleExitStatus: ${gradle_status}"
} >> "${summary_file}"

[ "${gradle_status}" -eq 0 ] || fail "runServer exited with status ${gradle_status}"
require_line 'server started' 'For help, type'
require_line 'developer commands were enabled' 'Voidcraft developer commands are ENABLED'
require_line 'a real Valkyrien Skies ship became active' 'active ships: ship#[0-9]+'
require_line 'no fixture components contaminated the placement run' 'components: live=0 shown=0 truncated=false'

read -r _ ax ay az <<< "$(grep -E '^SHIPYARD_LAYER ' "${summary_file}" | tail -1)"
[ -n "${az:-}" ] || fail 'the server did not report the shipyard layer'
survey_x=$((ax + 1))
survey_z=$((az + 1))
require_line 'search block authored its physical sensor component' \
    "voidcraft:sensor/search_array .*at=\(${ax},${ay},$((az + 2))\).*forward=\(0\.0,0\.0,-1\.0\).*from=voidcraft:search_array@\(${ax},${ay},$((az + 2))\)"
require_line 'survey block authored its physical sensor component' \
    "voidcraft:sensor/survey_array .*at=\(${survey_x},${ay},${survey_z}\).*forward=\(1\.0,0\.0,0\.0\).*from=voidcraft:survey_array@\(${survey_x},${ay},${survey_z}\)"
require_line 'search array invalidates the sensor topology' \
    "voidcraft:sensor/search_array .*from=voidcraft:search_array@\(${ax},${ay},$((az + 2))\).*SENSOR_TOPOLOGY"
require_line 'search array invalidates the power topology' \
    "voidcraft:sensor/search_array .*from=voidcraft:search_array@\(${ax},${ay},$((az + 2))\).*POWER_TOPOLOGY"
require_line 'survey array invalidates the sensor topology' \
    "voidcraft:sensor/survey_array .*from=voidcraft:survey_array@\(${survey_x},${ay},${survey_z}\).*SENSOR_TOPOLOGY"
require_line 'survey array invalidates the power topology' \
    "voidcraft:sensor/survey_array .*from=voidcraft:survey_array@\(${survey_x},${ay},${survey_z}\).*POWER_TOPOLOGY"
require_line 'placed core and conduit formed a real power topology' 'power: networks=1'
require_line 'both placed arrays received their full continuous allocation' \
    'power-net#[0-9]+:.*:alloc=g[0-9]+/c240/'

python3 - "${log_file}" "${summary_file}" <<'PY'
import re
import sys

log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
summary = open(sys.argv[2], "a", encoding="utf-8")
markers = ["SENSOR-PLACED-MARKER", "SENSOR-ROTATED-MARKER", "SENSOR-BROKEN-MARKER"]
offsets = [log.find(marker) for marker in markers]
if any(offset < 0 for offset in offsets):
    raise SystemExit("FAIL: placement, rotation, or break marker missing")

placed = log[offsets[0]:offsets[1]]
rotated = log[offsets[1]:offsets[2]]
broken = log[offsets[2]:]

def last_inspection(text):
    start = text.rfind("components: live=")
    return text[start:] if start >= 0 else ""

placed, rotated, broken = map(last_inspection, (placed, rotated, broken))
failures = []
if "voidcraft:sensor/search_array " not in placed:
    failures.append("placed search array absent from component inspection")
if "voidcraft:sensor/survey_array " not in placed:
    failures.append("placed survey array absent from component inspection")
if not re.search(r"voidcraft:sensor/search_array .*forward=\(0\.0,0\.0,1\.0\)", rotated):
    failures.append("rotating search array south did not re-author +Z boresight")
if "voidcraft:sensor/survey_array " in broken:
    failures.append("broken survey array still appears in the final component inspection")
if failures:
    for failure in failures:
        print("FAIL: " + failure, file=sys.stderr)
        summary.write("FAIL: " + failure + "\n")
    raise SystemExit(1)
summary.write("ok   real placed arrays were authored, rotated, powered, and removed\n")
PY

reject_line "no devcommand executor failed" \
    "(unexpected error:|unexpected failure in a devcommand executor)"
reject_line "no Voidcraft class failed to resolve" \
    "dev[./]voidcraft.*(NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError)"
reject_line "no server initialisation or tick-loop failure" \
    "(Failed to initialize server|Exception in server tick loop)"
require_line "the server stopped on the console command" "Stopping server"
require_line "the world saved during shutdown" "Saving worlds"
reject_line "no crash report in the log" "Crash report saved|Preparing crash report"
if [ -d "${run_dir}/crash-reports" ] \
        && [ -n "$(ls -A "${run_dir}/crash-reports" 2>/dev/null)" ]; then
    cp -r "${run_dir}/crash-reports" "${report_dir}/block-built-sensor-crash-reports" || true
    fail "the run produced crash reports; copied to ${report_dir}/block-built-sensor-crash-reports"
fi
echo "ok   no crash report file was written" | tee -a "${summary_file}"

echo '==> block-built sensor smoke test passed'
echo "log: ${log_file}"
echo "summary: ${summary_file}"
