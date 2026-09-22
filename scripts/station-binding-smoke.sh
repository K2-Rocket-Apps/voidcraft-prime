#!/usr/bin/env bash
#
# Proves, against a real dedicated server and a real Valkyrien Skies ship, that a
# physical Voidcraft console block placed on that ship binds itself to a station.
#
# This is the runtime counterpart of `PhysicalStationBindingTest`. The unit suite
# reproduces the geometry that broke — a ship whose shipyard coordinates are tens
# of millions of blocks from its world coordinates — but it reproduces it from a
# hand-written locator. Only a live run can show that the *engine's* answer for a
# stored block position is the one the port promises, because "a level stores a
# ship's blocks in the ship's own shipyard region, and that region's coordinates
# are the ship's BLOCK-space cells" is a statement about Valkyrien Skies 2.4.11's
# runtime behaviour rather than about Voidcraft's code.
#
# What the assertions establish, in order:
#
#   1. a fresh world genuinely starts with no ships, so the ship seen later
#      cannot have come from anywhere else;
#   2. `/voidcraftdev ship spawnfixture` assembles a real ship and Voidcraft
#      discovers it through the ordinary adapter lifecycle;
#   3. the ship's model anchor really is tens of millions of blocks from the
#      world position the plate was built at — that is, this run reproduces the
#      exact geometry the defect needed, rather than a world-hugging fixture
#      where a world-space reading would have worked by accident;
#   4. all six console blocks — `voidcraft:helm_console`, `voidcraft:engineering_console`,
#      `voidcraft:tactical_console`, `voidcraft:science_console`, `voidcraft:captain_console`,
#      and `voidcraft:damage_control_console` (Issue #135) — placed at shipyard coordinates
#      each bind a station of their own role, at their own ship-local cell, as reported by
#      `/voidcraftdev inspect station`, proving a full six-station bridge is buildable from
#      blocks alone;
#   5. the binding diagnostic names each console, its ship, and its cell, so a
#      future failure is visible in the log rather than silent.
#
# What it deliberately does not establish: right-click seating and the control
# lease. Those need a real player, which needs a real client; the seat/lease path
# is proved by `PhysicalStationBindingTest` against the real `StationProtocol`
# instead. See verification/issue-19-bridge-vertical-slice/physical-binding.
#
# Usage: scripts/station-binding-smoke.sh
# Exit:  0 only when every assertion below holds.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
log_file="${report_dir}/station-binding-smoke.log"
summary_file="${report_dir}/station-binding-smoke.txt"
run_dir="run"

# The plate's centre, on the same reasoning as scripts/dev-ship-spawn-smoke.sh:
# chunk 0,0 is inside the always-loaded spawn radius and the 7x7 footprint fits
# in it, so the whole plate stays loaded without a player standing on it.
plate_x=8
plate_y=-60
plate_z=8

mkdir -p "${report_dir}" "${run_dir}"
rm -rf "${run_dir}/voidcraft-station-smoke" "${run_dir}/crash-reports"
printf 'eula=true\n' > "${run_dir}/eula.txt"

server_port="$(python3 - <<'PY'
import socket
with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    print(probe.getsockname()[1])
PY
)"
echo "==> using loopback port ${server_port}" >&2

cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=voidcraft-station-smoke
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

wait_for_line() {
    local pattern="$1"
    local timeout_seconds="$2"
    local waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if grep -qE -- "${pattern}" "${log_file}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

# The console driver reads the log the server is still writing, because two of
# the values it needs — the Voidcraft ship id and the ship's model anchor — are
# minted by the run rather than known in advance. Hard-coding either would make
# this script assert its own arithmetic instead of the engine's.
drive_console() {
    wait_for_line 'For help, type' 300 || {
        echo "stop"
        return 0
    }
    echo "voidcraftdev ship list"
    sleep 2
    echo "voidcraftdev ship spawnfixture ${plate_x} ${plate_y} ${plate_z}"
    wait_for_line 'Voidcraft developer test ship assembled' 60 || true
    sleep 20
    echo "voidcraftdev ship list"
    wait_for_line 'active ships: ship#[0-9]+' 60 || {
        echo "stop"
        return 0
    }

    local ship_id
    ship_id="$(grep -oE 'active ships: ship#[0-9]+' "${log_file}" | tail -1 | grep -oE '[0-9]+$')"
    echo "voidcraftdev inspect ship ${ship_id}"
    wait_for_line 'frame: ShipFrame\[' 60 || {
        echo "stop"
        return 0
    }
    sleep 2

    # The console cells, derived from the ship's own reported model anchor. One
    # metre above the anchor is the air directly over the plate, which is inside
    # the ship's chunk claim and holds nothing, so neither setblock destroys a
    # hull block.
    local cells
    cells="$(python3 - "${log_file}" <<'PY'
import math
import re
import sys

text = open(sys.argv[1], encoding="utf-8", errors="replace").read()
matches = re.findall(
    r"frame: ShipFrame\[.*?modelAnchor=ModelPoint\[x=(-?[0-9.eE+]+), "
    r"y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\]",
    text)
if not matches:
    raise SystemExit("no ShipFrame model anchor in the log")
x, y, z = (float(value) for value in matches[-1])
cx, cy, cz = math.floor(x), math.floor(y) + 1, math.floor(z)
# Six consoles in a row, two blocks apart, so no two ever occupy the same cell.
print(cx, cy, cz, cx + 2, cy, cz, cx + 4, cy, cz, cx + 6, cy, cz, cx + 8, cy, cz, cx + 10, cy, cz)
PY
)"
    read -r helm_x helm_y helm_z eng_x eng_y eng_z tac_x tac_y tac_z sci_x sci_y sci_z \
        cap_x cap_y cap_z dc_x dc_y dc_z <<< "${cells}"
    # Anything this function prints on stdout is typed at the server console, so
    # progress notes go to stderr and the cells go to the summary file.
    echo "==> placing consoles at shipyard cells ${helm_x} ${helm_y} ${helm_z}" >&2
    printf 'HELM_CELL %s,%s,%s\n' "${helm_x}" "${helm_y}" "${helm_z}" >> "${summary_file}"
    printf 'ENGINEERING_CELL %s,%s,%s\n' "${eng_x}" "${eng_y}" "${eng_z}" >> "${summary_file}"
    printf 'TACTICAL_CELL %s,%s,%s\n' "${tac_x}" "${tac_y}" "${tac_z}" >> "${summary_file}"
    printf 'SCIENCE_CELL %s,%s,%s\n' "${sci_x}" "${sci_y}" "${sci_z}" >> "${summary_file}"
    printf 'CAPTAIN_CELL %s,%s,%s\n' "${cap_x}" "${cap_y}" "${cap_z}" >> "${summary_file}"
    printf 'DAMAGE_CONTROL_CELL %s,%s,%s\n' "${dc_x}" "${dc_y}" "${dc_z}" >> "${summary_file}"

    # A shipyard chunk with nobody standing in it is not a loaded chunk as far as
    # /setblock is concerned — the first run of this script got "That position is
    # not loaded", and Valkyrien Skies' own assembly log warned that the shipyard
    # chunk never started ticking. Force-loading the column is what a player
    # standing at the console does implicitly, and it is also what makes the
    # console's block entity tick at all.
    echo "forceload add ${helm_x} ${helm_z} ${dc_x} ${dc_z}"
    sleep 3
    echo "setblock ${helm_x} ${helm_y} ${helm_z} voidcraft:helm_console"
    sleep 2
    echo "setblock ${eng_x} ${eng_y} ${eng_z} voidcraft:engineering_console"
    sleep 2
    echo "setblock ${tac_x} ${tac_y} ${tac_z} voidcraft:tactical_console"
    sleep 2
    echo "setblock ${sci_x} ${sci_y} ${sci_z} voidcraft:science_console"
    sleep 2
    echo "setblock ${cap_x} ${cap_y} ${cap_z} voidcraft:captain_console"
    sleep 2
    echo "setblock ${dc_x} ${dc_y} ${dc_z} voidcraft:damage_control_console"
    # Binding happens on the console's own next server tick; a few seconds is
    # far more than the one tick it needs and costs nothing.
    sleep 5
    echo "voidcraftdev inspect station ${ship_id}"
    sleep 5
    echo "stop"
}

: > "${summary_file}"

echo "==> booting dedicated server with the developer commands and bridge diagnostics enabled"
set +e
drive_console | ./gradlew runServer --no-daemon --console=plain \
    -Dvoidcraft.devCommands=true -Dvoidcraft.bridgeDiagnostics=true 2>&1 | tee -a "${log_file}"
gradle_status="${PIPESTATUS[1]}"
set -e

fail() {
    echo "FAIL: $*" >&2
    echo "FAIL: $*" >> "${summary_file}"
    exit 1
}

require_line() {
    local description="$1"
    local pattern="$2"
    if grep -qE -- "${pattern}" "${log_file}"; then
        echo "ok   ${description}"
        echo "ok   ${description}" >> "${summary_file}"
    else
        fail "${description} (expected to match: ${pattern})"
    fi
}

reject_line() {
    local description="$1"
    local pattern="$2"
    if grep -qE -- "${pattern}" "${log_file}"; then
        echo "FAIL ${description}" >&2
        grep -nE -- "${pattern}" "${log_file}" | head -20 >&2
        fail "${description}"
    fi
    echo "ok   ${description}"
    echo "ok   ${description}" >> "${summary_file}"
}

helm_cell="$(grep -oE '^HELM_CELL .*$' "${summary_file}" | tail -1 | awk '{print $2}')"
engineering_cell="$(grep -oE '^ENGINEERING_CELL .*$' "${summary_file}" | tail -1 | awk '{print $2}')"
tactical_cell="$(grep -oE '^TACTICAL_CELL .*$' "${summary_file}" | tail -1 | awk '{print $2}')"
science_cell="$(grep -oE '^SCIENCE_CELL .*$' "${summary_file}" | tail -1 | awk '{print $2}')"
captain_cell="$(grep -oE '^CAPTAIN_CELL .*$' "${summary_file}" | tail -1 | awk '{print $2}')"
damage_control_cell="$(grep -oE '^DAMAGE_CONTROL_CELL .*$' "${summary_file}" | tail -1 | awk '{print $2}')"

{
    echo "# physical console station binding runtime smoke"
    echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host: $(uname -srm)"
    echo "java: $("${JAVA_HOME:-/usr}/bin/java" -version 2>&1 | head -1)"
    echo "plate: ${plate_x} ${plate_y} ${plate_z}"
    echo "helmCell: ${helm_cell:-<unresolved>}"
    echo "engineeringCell: ${engineering_cell:-<unresolved>}"
    echo "tacticalCell: ${tactical_cell:-<unresolved>}"
    echo "scienceCell: ${science_cell:-<unresolved>}"
    echo "captainCell: ${captain_cell:-<unresolved>}"
    echo "damageControlCell: ${damage_control_cell:-<unresolved>}"
    echo "serverPort: ${server_port}"
    echo "gradleExitStatus: ${gradle_status}"
    echo
} >> "${summary_file}"

test "${gradle_status}" -eq 0 || fail "runServer exited with status ${gradle_status}"
test -n "${helm_cell}" || fail "the run never resolved a shipyard cell to place a console at"

require_line "server finished starting" "For help, type"
require_line "the developer command flag reached the game JVM" \
    "Voidcraft developer commands are ENABLED"
require_line "the fresh world started with no ships" "no active ships"
require_line "the command assembled a Valkyrien Skies ship" \
    "Voidcraft developer test ship assembled: Valkyrien Skies ship [0-9]+"
require_line "Voidcraft discovered the ship through the normal adapter lifecycle" \
    "active ships: ship#[0-9]+"

# The geometry this whole issue is about. A console cell whose x is within a few
# thousand of the plate's world x would mean the shipyard happened to sit near
# the world origin, and a world-space reading of a stored position would have
# worked by accident — so this run would prove nothing.
helm_cell_x="${helm_cell%%,*}"
if [ "${helm_cell_x#-}" -lt 1000000 ]; then
    fail "the shipyard sat at x=${helm_cell_x}, close to the plate's world x=${plate_x};" \
        "this run cannot demonstrate the world-versus-shipyard split"
fi
echo "ok   the shipyard coordinates are millions of blocks from the world ones" \
    | tee -a "${summary_file}"

# The assertions this script exists for.
require_line "the Helm console bound a helm station at its own ship-local cell" \
    "StationLine\[stationId=[0-9]+, role=voidcraft:helm, cell=${helm_cell},"
require_line "the Engineering console bound an engineering station at its own cell" \
    "StationLine\[stationId=[0-9]+, role=voidcraft:engineering, cell=${engineering_cell},"
require_line "the binding diagnostic named the Helm console, its ship, and its cell" \
    "voidcraft:helm console at .* is bound: (BOUND|ALREADY_BOUND) on ship#[0-9]+"
require_line "the binding diagnostic named the Engineering console too" \
    "voidcraft:engineering console at .* is bound: (BOUND|ALREADY_BOUND) on ship#[0-9]+"

# Issue #135: the four new console roles bind exactly the same way, proving the whole
# six-station bridge is buildable from blocks alone.
require_line "the Tactical console bound a tactical station at its own ship-local cell" \
    "StationLine\[stationId=[0-9]+, role=voidcraft:tactical, cell=${tactical_cell},"
require_line "the Science console bound a science station at its own ship-local cell" \
    "StationLine\[stationId=[0-9]+, role=voidcraft:science, cell=${science_cell},"
require_line "the Captain console bound a captain station at its own ship-local cell" \
    "StationLine\[stationId=[0-9]+, role=voidcraft:captain, cell=${captain_cell},"
require_line "the Damage Control console bound a damage_control station at its own cell" \
    "StationLine\[stationId=[0-9]+, role=voidcraft:damage_control, cell=${damage_control_cell},"
require_line "the binding diagnostic named the Tactical console" \
    "voidcraft:tactical console at .* is bound: (BOUND|ALREADY_BOUND) on ship#[0-9]+"
require_line "the binding diagnostic named the Science console" \
    "voidcraft:science console at .* is bound: (BOUND|ALREADY_BOUND) on ship#[0-9]+"
require_line "the binding diagnostic named the Captain console" \
    "voidcraft:captain console at .* is bound: (BOUND|ALREADY_BOUND) on ship#[0-9]+"
require_line "the binding diagnostic named the Damage Control console" \
    "voidcraft:damage_control console at .* is bound: (BOUND|ALREADY_BOUND) on ship#[0-9]+"

require_line "server stopped on the console command" "Stopping server"
require_line "world saved during shutdown" "Saving worlds"

reject_line "no console reported that nothing owns its block" \
    "console at .* bound nothing: no ACTIVE ship owns"
reject_line "every console block was really placed" "That position is not loaded"
reject_line "the spawn command did not report a failure" \
    "(Valkyrien Skies did not create a ship|the Valkyrien Skies ship assembler failed|no item is registered as)"
reject_line "no unexpected error escaped a dev command executor" \
    "(unexpected error:|unexpected failure in a devcommand executor)"
reject_line "no Voidcraft class failed to load" \
    "dev[./]voidcraft.*(NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError)"
reject_line "no crash report" \
    "(Failed to start the minecraft server|A fatal error|Minecraft ran into a problem)"
reject_line "no server initialisation failure" \
    "(Failed to initialize server|Exception in server tick loop)"

if compgen -G "${run_dir}/crash-reports/*.txt" > /dev/null; then
    for crash in "${run_dir}"/crash-reports/*.txt; do
        cp "${crash}" "${report_dir}/"
    done
    fail "the server wrote a crash report"
fi
echo "ok   no crash report file was written" >> "${summary_file}"

echo "PASS: all six physical bridge consoles on a real Valkyrien Skies ship bound their own stations" \
    | tee -a "${summary_file}"
