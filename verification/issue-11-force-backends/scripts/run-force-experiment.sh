#!/usr/bin/env bash
#
# Issue #11 force, torque, cadence, and physics-backend scenario.
#
# Boots a headless dedicated server with the real Voidcraft Valkyrien Skies
# adapter loaded, joins two real Minecraft clients, creates a ship through the
# only supported path (a player using the assembler), and then drives wrenches
# through ShipPhysicsPort on one configured physics backend. The probe's own
# tick-driven suite records cadence, units, translation, off-centre torque,
# centre-of-mass change, sleep/wake, invalid input, excessive force, result-ring
# overflow, inertia, timing, the diagnostic force-at mapping, and the two
# capability gaps (server unload, split events) that ADR-0005 already named.
#
# The script produces evidence; it does not decide whether the evidence passes.
# That judgement lives in the checker the root build runs
# (`./gradlew checkForceEvidence`), so the committed artefacts are re-judged by
# CI rather than by whichever shell run happened to write them.
#
# Usage:
#   scripts/run-force-experiment.sh --backend KRUNCH_CLASSIC [--label NAME]
#
# Exit: 0 when the scenario ran to completion and the server shut down cleanly.
#       Evidence for a failed run is kept; a failure here means the run did not
#       finish, not that the checker rejected it.

set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
harness_dir="$(cd -- "${script_dir}/.." && pwd)"

backend=""
label=""
while [ $# -gt 0 ]; do
    case "$1" in
        --backend) backend="${2:-}"; shift 2 ;;
        --label) label="${2:-}"; shift 2 ;;
        *) echo "unknown option $1" >&2; exit 2 ;;
    esac
done
case "${backend}" in
    KRUNCH_CLASSIC|KRUNCH_PHYSX|KRUNCH_JOLT) ;;
    *)
        echo "--backend must be KRUNCH_CLASSIC, KRUNCH_PHYSX, or KRUNCH_JOLT" >&2
        exit 2
        ;;
esac
if [ -z "${label}" ]; then
    label="conservative-$(echo "${backend}" | tr '[:upper:]' '[:lower:]' | tr '_' '-')"
fi
if [[ ! "${label}" =~ ^[A-Za-z0-9._-]+$ ]]; then
    echo "--label must contain only letters, digits, dot, underscore, or dash" >&2
    exit 2
fi

: "${JAVA_HOME:?Set JAVA_HOME to an installed JDK 17 before running this script.}"
if [[ "$("${JAVA_HOME}/bin/javac" -version 2>&1)" != javac\ 17.* ]]; then
    echo "Issue #11 verification requires JDK 17 exactly (ADR-0001)." >&2
    exit 2
fi
command -v xvfb-run >/dev/null 2>&1 || {
    echo "xvfb-run is required: a ship exists only because a player used the assembler." >&2
    exit 2
}
command -v python3 >/dev/null 2>&1 || { echo "python3 is required." >&2; exit 2; }

# Far from spawn for the same reason Issue #7's fixture is: spawn chunks stay
# loaded forever, which would make residency and sleep behaviour untestable.
fixture_x=2000
fixture_y=-45
fixture_z=2000

stage="${harness_dir}/build/evidence/${label}"
server_run="${harness_dir}/run/server"
client_run="${harness_dir}/run/client-a"
client_b_run="${harness_dir}/run/client-b"
server_log="${stage}/server.log"
client_log="${stage}/client-a.log"
client_b_log="${stage}/client-b.log"
driver_log="${stage}/driver.log"
fifo="${stage}/server-stdin"

rm -rf -- "${stage}" "${server_run}" "${client_run}" "${client_b_run}"
mkdir -p -- "${stage}" "${server_run}" "${client_run}" "${client_b_run}"
: > "${server_log}"; : > "${client_log}"; : > "${client_b_log}"; : > "${driver_log}"

log() {
    printf '[%s] %s\n' "$(date -u +%H:%M:%S)" "$*" | tee -a "${driver_log}"
}

fail() {
    log "FAIL: $*"
    exit 1
}

server_pid=""; server_pgid=""; client_pid=""; client_pgid=""
client_b_pid=""; client_b_pgid=""

process_group_of() {
    ps -o pgid= -p "$1" 2>/dev/null | tr -d ' ' || true
}

kill_group() {
    local pgid="$1" pid="$2"
    [ -n "${pgid}" ] || return 0
    if [ "${pgid}" = "$(process_group_of $$)" ]; then
        log "WARNING: refusing to signal process group ${pgid}; it is this script's own"
        return 0
    fi
    kill -TERM "-${pgid}" 2>/dev/null || true
    local deadline=$(( SECONDS + 90 ))
    while [ -n "${pid}" ] && kill -0 "${pid}" 2>/dev/null && (( SECONDS < deadline )); do
        sleep 2
    done
    kill -KILL "-${pgid}" 2>/dev/null || true
}

cleanup() {
    local status=$?
    kill_group "${client_b_pgid}" "${client_b_pid}"
    kill_group "${client_pgid}" "${client_pid}"
    kill_group "${server_pgid}" "${server_pid}"
    exec 9>&- || true
    rm -f -- "${fifo}"
    local strays
    strays="$(pgrep -f "voidcraft-issue-11-force-backends" 2>/dev/null | tr '\n' ' ' || true)"
    if [ -n "${strays}" ]; then
        log "FAIL: processes still alive after cleanup: ${strays}"
        status=1
    fi
    exit "${status}"
}
trap cleanup EXIT

lines_in() {
    if [ -s "$1" ]; then wc -l < "$1" | tr -d ' '; else echo 0; fi
}

wait_for_log() {
    local file="$1" from_line="$2" pattern="$3" timeout="$4" description="$5"
    local deadline=$(( SECONDS + timeout ))
    while (( SECONDS < deadline )); do
        if grep -qF -- "${pattern}" <(tail -n "+$(( from_line + 1 ))" "${file}" 2>/dev/null); then
            log "ok   ${description}"
            return 0
        fi
        sleep 2
    done
    fail "timed out after ${timeout}s waiting for ${description}"
}

send() {
    log "server> $*"
    printf '%s\n' "$*" >&9
}

client_seq=0
client_b_seq=0
client_cmd() {
    client_seq=$(( client_seq + 1 ))
    log "client-a> $*"
    printf '%s %s\n' "${client_seq}" "$*" >> "${client_run}/force-control.txt"
}

client_b_cmd() {
    client_b_seq=$(( client_b_seq + 1 ))
    log "client-b> $*"
    printf '%s %s\n' "${client_b_seq}" "$*" >> "${client_b_run}/force-control.txt"
}

query_evidence() {
    python3 - "${stage}/evidence-server.jsonl" "$@" <<'PYTHON'
import json, sys
path, question = sys.argv[1], sys.argv[2]
records = []
try:
    with open(path, encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if not line:
                continue
            try:
                records.append(json.loads(line))
            except json.JSONDecodeError:
                pass
except FileNotFoundError:
    pass
if question == "active-ships":
    values = [r.get("activeShips", 0) for r in records if r.get("event") == "status"]
    print(int(values[-1]) if values else 0)
elif question == "suite-complete":
    print(sum(1 for r in records if r.get("event") == "suite-complete"))
elif question == "experiment-count":
    names = {r.get("name") for r in records if r.get("event") == "experiment-result"}
    print(len(names))
elif question == "tick-failures":
    print(sum(1 for r in records if r.get("event") == "tick-failed"))
PYTHON
}

# ---------------------------------------------------------------------------
# Server bring-up
# ---------------------------------------------------------------------------

server_port="$(python3 -c "import socket
with socket.socket() as probe:
    probe.bind(('127.0.0.1', 0))
    print(probe.getsockname()[1])")"

printf 'eula=true\n' > "${server_run}/eula.txt"
cat > "${server_run}/server.properties" <<PROPERTIES
level-name=issue11-fixture
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=8
simulation-distance=8
max-players=2
online-mode=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

mkdir -p "${server_run}/config/valkyrienskies"
cat > "${server_run}/config/valkyrienskies/vs-core-server.toml" <<TOML
["Krunch Konfig"]
    physicsBackend = "${backend}"

["Connectivity Settings (Experimental)"]
    enableConnectivity = true
    enableSplitting = true
TOML

{
    echo "issue=CrazyMan28/voidcraft-prime#11"
    echo "label=${label}"
    echo "physicsBackend=${backend}"
    echo "serverPort=${server_port}"
    echo "startedAt=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host=$(uname -srm)"
    "${JAVA_HOME}/bin/java" -version 2>&1
    lscpu | grep -E "^(Architecture|CPU\(s\)|Model name):" || true
} > "${stage}/run-environment.txt"

log "starting dedicated server on 127.0.0.1:${server_port} backend=${backend}"
from_line="$(lines_in "${server_log}")"
rm -f -- "${fifo}"
mkfifo "${fifo}"
exec 9<>"${fifo}"
setsid "${harness_dir}/gradlew" runServer \
    --no-daemon --console=plain \
    --project-cache-dir "${stage}/gradle-cache-server" \
    -PforceEvidenceDir="${stage}" \
    < "${fifo}" >> "${server_log}" 2>&1 &
server_pid=$!
server_pgid="$(process_group_of "${server_pid}")"
wait_for_log "${server_log}" "${from_line}" 'For help, type "help"' 900 "server finished starting"

send "gamerule doDaylightCycle false"
send "gamerule doWeatherCycle false"
send "gamerule randomTickSpeed 0"

# ---------------------------------------------------------------------------
# Client, fixture, and assembly
# ---------------------------------------------------------------------------

: > "${client_run}/force-control.txt"
client_join_from="$(lines_in "${server_log}")"
log "launching the client under Xvfb"
setsid xvfb-run -a --server-args="-screen 0 1024x640x24" \
    "${harness_dir}/gradlew" runClientA --no-daemon --console=plain \
    --project-cache-dir "${stage}/gradle-cache-client" \
    -PforceServerAddress="127.0.0.1:${server_port}" \
    -PforceEvidenceDir="${stage}" \
    >> "${client_log}" 2>&1 &
client_pid=$!
client_pgid="$(process_group_of "${client_pid}")"

wait_for_log "${server_log}" "${client_join_from}" "ForceAlpha joined the game" 1500 \
    "ForceAlpha joined the game"
sleep 10

send "op ForceAlpha"
send "gamemode creative ForceAlpha"

log "moving the player to the fixture site so its chunks load"
send "tp ForceAlpha ${fixture_x}.5 -55 ${fixture_z}.5"
sleep 8

log "building the asymmetric fixture at ${fixture_x}, ${fixture_z}"
fill_from="$(lines_in "${server_log}")"
send "fill $(( fixture_x - 3 )) ${fixture_y} $(( fixture_z - 1 )) \
$(( fixture_x + 3 )) ${fixture_y} $(( fixture_z + 1 )) minecraft:stone"
wait_for_log "${server_log}" "${fill_from}" "Successfully filled 21 block(s)" 60 \
    "the 7x3 plate was placed"

pad_from="$(lines_in "${server_log}")"
send "fill $(( fixture_x + 4 )) ${fixture_y} $(( fixture_z - 1 )) \
$(( fixture_x + 6 )) ${fixture_y} $(( fixture_z + 1 )) minecraft:stone"
wait_for_log "${server_log}" "${pad_from}" "Successfully filled 9 block(s)" 60 \
    "the 3x3 +X pad was placed"

send "tp ForceAlpha ${fixture_x}.5 $(( fixture_y + 1 )) ${fixture_z}.5"
send "item replace entity ForceAlpha hotbar.0 with valkyrienskies:ship_assembler"
sleep 6

log "creating the ship through a player interaction, the only supported path"
client_cmd "use ${fixture_x} ${fixture_y} ${fixture_z}"
sleep 5

log "waiting for the adapter to discover and activate the ship"
active=0
for _ in $(seq 1 40); do
    send "vcforce status"
    sleep 3
    active="$(query_evidence active-ships || echo 0)"
    if [ "${active}" -ge 1 ]; then
        break
    fi
done
[ "${active}" -ge 1 ] || fail "the adapter never reported an ACTIVE ship"
log "ok   the adapter reports ${active} active ship(s)"

log "launching the second client under Xvfb"
client_b_join_from="$(lines_in "${server_log}")"
: > "${client_b_run}/force-control.txt"
setsid xvfb-run -a --server-args="-screen 0 1024x640x24" \
    "${harness_dir}/gradlew" runClientB --no-daemon --console=plain \
    --project-cache-dir "${stage}/gradle-cache-client-b" \
    -PforceServerAddress="127.0.0.1:${server_port}" \
    -PforceEvidenceDir="${stage}" \
    >> "${client_b_log}" 2>&1 &
client_b_pid=$!
client_b_pgid="$(process_group_of "${client_b_pid}")"
wait_for_log "${server_log}" "${client_b_join_from}" "ForceBravo joined the game" 1500 \
    "ForceBravo joined the game"
sleep 10
send "gamemode creative ForceBravo"
send "tp ForceBravo $(( fixture_x + 8 )).5 $(( fixture_y + 2 )) ${fixture_z}.5"
sleep 5

log "letting the physics bridge turn for 10s before starting the suite"
sleep 10

log "asking both clients what they can see of the adapter-driven ship"
client_cmd "sample two-clients"
client_b_cmd "sample two-clients"
sleep 6

log "starting the tick-driven force/torque suite"
send "vcforce start-suite"
for _ in $(seq 1 90); do
    sleep 2
    if [ "$(query_evidence suite-complete || echo 0)" -ge 1 ]; then
        break
    fi
done
[ "$(query_evidence suite-complete || echo 0)" -ge 1 ] || fail "the force suite never completed"
log "ok   suite recorded $(query_evidence experiment-count) experiment-result names"

log "asking both clients what they can see of the adapter-driven ship"
client_cmd "sample two-clients"
client_b_cmd "sample two-clients"
sleep 6

send "vcforce status"
sleep 3

log "stopping the dedicated server"
send "stop"
deadline=$(( SECONDS + 300 ))
while kill -0 "${server_pid}" 2>/dev/null && (( SECONDS < deadline )); do
    sleep 2
done
kill -0 "${server_pid}" 2>/dev/null && fail "server did not exit within 300s of the stop command"
wait "${server_pid}" 2>/dev/null || true
exec 9>&-
server_pid=""; server_pgid=""

kill_group "${client_pgid}" "${client_pid}"
client_pid=""; client_pgid=""

tick_failures="$(query_evidence tick-failures || echo 0)"
if [ "${tick_failures}" -ne 0 ]; then
    log "WARNING: ${tick_failures} tick(s) threw; the checker will reject this run"
fi

{
    echo "finishedAt=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "tickFailures=${tick_failures}"
    echo "expectedSolidCells=30"
} >> "${stage}/run-environment.txt"

gzip -f "${server_log}" "${client_log}" "${client_b_log}" 2>/dev/null || true

committed="${harness_dir}/evidence/${label}"
mkdir -p "${committed}"
cp -f "${stage}/run-environment.txt" "${committed}/"
cp -f "${stage}/evidence-server.jsonl" "${committed}/" 2>/dev/null || true
cp -f "${stage}/evidence-clientA.jsonl" "${committed}/" 2>/dev/null || true
cp -f "${stage}/evidence-clientB.jsonl" "${committed}/" 2>/dev/null || true
cp -f "${stage}/driver.log" "${committed}/"

log "COMPLETED: scenario ${label} backend=${backend}; evidence in ${committed}"
