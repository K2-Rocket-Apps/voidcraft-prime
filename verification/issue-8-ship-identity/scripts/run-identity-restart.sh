#!/usr/bin/env bash
#
# Issue #8 ship identity persistence restart scenario.
#
# Boots a headless dedicated server with the real Voidcraft Valkyrien Skies
# adapter loaded, joins a real Minecraft client, creates a ship through the
# only supported path (a player using the assembler), records the ShipKey the
# adapter minted for it, cleanly stops the server, restarts the SAME server
# process against the SAME world save, and asserts the adapter resolves the
# SAME ShipKey for the same physical ship after the restart. A second client
# then joins post-restart to demonstrate reconnect/late join against the
# rehydrated ship.
#
# This is the one property no unit test can prove: ShipIdentityRegistryTest
# proves the resolution algorithm is correct given a snapshot, and
# FileShipIdentityStoreTest proves the file round-trips; neither can kill a
# JVM and start a new one against the same on-disk world, which is what
# Issue #8's acceptance criterion "stable Voidcraft IDs survive... save/restart"
# actually requires evidence of.
#
# The script produces evidence; it does not decide whether the evidence
# passes for CI purposes. That judgement lives in the checker the root build
# runs (`./gradlew checkIdentityPersistenceEvidence`), so the committed
# artefacts are re-judged on every build rather than trusted from a shell
# run. This script DOES assert the core K1==K2 fact itself, though, and exits
# non-zero if it does not hold — the whole scenario is worthless evidence
# otherwise.
#
# Usage:
#   scripts/run-identity-restart.sh [--label NAME]
#
# Exit: 0 when the scenario ran to completion, both servers shut down (or, for
#       the first boot, were stopped) cleanly, and the pre-restart ShipKey
#       equals the post-restart ShipKey.

set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
harness_dir="$(cd -- "${script_dir}/.." && pwd)"

label="identity-restart"
while [ $# -gt 0 ]; do
    case "$1" in
        --label) label="${2:-}"; shift 2 ;;
        *) echo "unknown option $1" >&2; exit 2 ;;
    esac
done
if [[ ! "${label}" =~ ^[A-Za-z0-9._-]+$ ]]; then
    echo "--label must contain only letters, digits, dot, underscore, or dash" >&2
    exit 2
fi

: "${JAVA_HOME:?Set JAVA_HOME to an installed JDK 17 before running this script.}"
if [[ "$("${JAVA_HOME}/bin/javac" -version 2>&1)" != javac\ 17.* ]]; then
    echo "Issue #8 verification requires JDK 17 exactly (ADR-0001)." >&2
    exit 2
fi
command -v xvfb-run >/dev/null 2>&1 || {
    echo "xvfb-run is required: a ship exists only because a player used the assembler." >&2
    exit 2
}
command -v python3 >/dev/null 2>&1 || { echo "python3 is required." >&2; exit 2; }

# Deliberately far from world spawn, same reasoning as Issue #7's fixture: a
# dedicated server keeps its spawn chunks loaded permanently, and building
# there would make chunk-residency behaviour untestable.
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

# ---------------------------------------------------------------------------
# Process control
# ---------------------------------------------------------------------------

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
    exec 9>&- 2>/dev/null || true
    rm -f -- "${fifo}"
    local strays
    strays="$(pgrep -f "voidcraft-issue-8-ship-identity" 2>/dev/null | tr '\n' ' ' || true)"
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
client_cmd() {
    client_seq=$(( client_seq + 1 ))
    log "client-a> $*"
    printf '%s %s\n' "${client_seq}" "$*" >> "${client_run}/identity-control.txt"
}

# Reads the run's own JSONL while it is still being written, to answer questions
# the scenario needs in order to continue. It never decides whether the run
# passed; the committed checker does that. `query_evidence latest-ship-key`
# returns the ShipKey of the most recent identity-status event that reported
# exactly one active ship, or empty if there has been none yet.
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

def status_events():
    return [r for r in records if r.get("event") == "identity-status"]

if question == "latest-ship-key":
    statuses = [r for r in status_events() if r.get("activeShipCount") == 1]
    if statuses:
        keys = statuses[-1].get("shipKeys") or []
        print(keys[0] if keys else "")
    else:
        print("")
elif question == "latest-active-count":
    statuses = status_events()
    print(statuses[-1].get("activeShipCount", 0) if statuses else 0)
elif question == "tick-failures":
    print(sum(1 for r in records if r.get("event") == "tick-failed"))
elif question == "server-stopping-count":
    print(sum(1 for r in records if r.get("event") == "server-stopping"))
elif question == "adapter-attached-count":
    print(sum(1 for r in records if r.get("event") == "adapter-attached"))
PYTHON
}

# ---------------------------------------------------------------------------
# Server bring-up (called twice: once for the first boot, once after restart)
# ---------------------------------------------------------------------------

server_port="$(python3 -c "import socket
with socket.socket() as probe:
    probe.bind(('127.0.0.1', 0))
    print(probe.getsockname()[1])")"

write_server_config() {
    printf 'eula=true\n' > "${server_run}/eula.txt"
    cat > "${server_run}/server.properties" <<PROPERTIES
level-name=issue8-fixture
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
    cat > "${server_run}/config/valkyrienskies/vs-core-server.toml" <<'TOML'
["Krunch Konfig"]
    physicsBackend = "KRUNCH_CLASSIC"

["Connectivity Settings (Experimental)"]
    enableConnectivity = true
    enableSplitting = true
TOML
}

# Starts (or restarts) the dedicated server against whatever is currently in
# run/server, and waits for it to finish booting. Does NOT touch server.log's
# existing content — the same evidence-server.jsonl file accumulates records
# from both the pre-restart and the post-restart JVM, which is exactly what
# lets the checker and query_evidence compare the two ShipKey observations.
start_server() {
    local boot_description="$1"
    log "starting dedicated server on 127.0.0.1:${server_port} (${boot_description})"
    local from_line
    from_line="$(lines_in "${server_log}")"
    rm -f -- "${fifo}"
    mkfifo "${fifo}"
    exec 9<>"${fifo}"
    setsid "${harness_dir}/gradlew" runServer \
        --no-daemon --console=plain \
        --project-cache-dir "${stage}/gradle-cache-server" \
        -PidentityEvidenceDir="${stage}" \
        < "${fifo}" >> "${server_log}" 2>&1 &
    server_pid=$!
    server_pgid="$(process_group_of "${server_pid}")"
    wait_for_log "${server_log}" "${from_line}" 'For help, type "help"' 900 \
        "server finished starting (${boot_description})"
}

# Sends the console `stop` command and waits for the JVM to actually exit —
# which is what fires SERVER_STOPPING and, through it, Issue #8's
# flushForShutdown(). A server that is killed rather than stopped would not
# prove anything about the persisted mapping, because the synchronous flush
# would never run.
stop_server() {
    local why="$1"
    log "stopping the dedicated server (${why})"
    send "stop"
    local deadline=$(( SECONDS + 300 ))
    while kill -0 "${server_pid}" 2>/dev/null && (( SECONDS < deadline )); do
        sleep 2
    done
    kill -0 "${server_pid}" 2>/dev/null && fail "server did not exit within 300s of the stop command (${why})"
    wait "${server_pid}" 2>/dev/null || true
    exec 9>&-
    server_pid=""; server_pgid=""
    log "ok   server exited cleanly (${why})"
}

{
    echo "issue=CrazyMan28/voidcraft-prime#8"
    echo "label=${label}"
    echo "serverPort=${server_port}"
    echo "startedAt=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host=$(uname -srm)"
    "${JAVA_HOME}/bin/java" -version 2>&1
    lscpu | grep -E "^(Architecture|CPU\(s\)|Model name):" || true
} > "${stage}/run-environment.txt"

write_server_config
start_server "first boot, fresh world"

send "gamerule doDaylightCycle false"
send "gamerule doWeatherCycle false"
send "gamerule randomTickSpeed 0"

# ---------------------------------------------------------------------------
# Client, fixture, and assembly (before the restart)
# ---------------------------------------------------------------------------

: > "${client_run}/identity-control.txt"
client_join_from="$(lines_in "${server_log}")"
log "launching the client under Xvfb"
setsid xvfb-run -a --server-args="-screen 0 1024x640x24" \
    "${harness_dir}/gradlew" runClientA --no-daemon --console=plain \
    --project-cache-dir "${stage}/gradle-cache-client" \
    -PidentityServerAddress="127.0.0.1:${server_port}" \
    -PidentityEvidenceDir="${stage}" \
    >> "${client_log}" 2>&1 &
client_pid=$!
client_pgid="$(process_group_of "${client_pid}")"

wait_for_log "${server_log}" "${client_join_from}" "IdentityAlpha joined the game" 1500 \
    "IdentityAlpha joined the game"
sleep 10

send "op IdentityAlpha"
send "gamemode creative IdentityAlpha"

log "moving the player to the fixture site so its chunks load"
send "tp IdentityAlpha ${fixture_x}.5 -55 ${fixture_z}.5"
sleep 8

log "building the fixture platform at ${fixture_x}, ${fixture_z}"
fill_from="$(lines_in "${server_log}")"
send "fill $(( fixture_x - 3 )) ${fixture_y} $(( fixture_z - 3 )) \
$(( fixture_x + 3 )) ${fixture_y} $(( fixture_z + 3 )) minecraft:stone"
wait_for_log "${server_log}" "${fill_from}" "Successfully filled 49 block(s)" 60 \
    "the 7x7 fixture platform was placed"

hatch_from="$(lines_in "${server_log}")"
send "setblock $(( fixture_x + 3 )) ${fixture_y} $(( fixture_z + 3 )) minecraft:air"
wait_for_log "${server_log}" "${hatch_from}" "Changed the block at" 60 \
    "the hatch was cut out of the plate"

send "tp IdentityAlpha ${fixture_x}.5 $(( fixture_y + 1 )) ${fixture_z}.5"
send "item replace entity IdentityAlpha hotbar.0 with valkyrienskies:ship_assembler"
sleep 6

log "creating the ship through a player interaction, the only supported path"
client_cmd "use ${fixture_x} ${fixture_y} ${fixture_z}"
sleep 5

log "waiting for the adapter to discover and activate the ship (pre-restart)"
key1=""
for _ in $(seq 1 40); do
    send "vcidentity status"
    sleep 3
    key1="$(query_evidence latest-ship-key || true)"
    if [ -n "${key1}" ]; then
        break
    fi
done
[ -n "${key1}" ] || fail "the adapter never reported an ACTIVE ship before the restart"
log "ok   pre-restart ShipKey = ${key1}"

# ---------------------------------------------------------------------------
# Restart: stop the server, restart it against the same world, and let the
# adapter rediscover the ship from Valkyrien Skies' own save data plus Issue
# #8's persisted identity mapping.
# ---------------------------------------------------------------------------

stop_server "before restart"

log "disconnecting the first client"
kill_group "${client_pgid}" "${client_pid}"
client_pid=""; client_pgid=""

log "restarting the server against the same world save at ${server_run}"
start_server "restart, same world"

send "gamerule doDaylightCycle false"
send "gamerule doWeatherCycle false"
send "gamerule randomTickSpeed 0"

log "waiting for the adapter to rediscover and reactivate the ship (post-restart)"
key2=""
for _ in $(seq 1 60); do
    send "vcidentity status"
    sleep 3
    key2="$(query_evidence latest-ship-key || true)"
    if [ -n "${key2}" ]; then
        break
    fi
done
[ -n "${key2}" ] || fail "the adapter never reported an ACTIVE ship after the restart"
log "ok   post-restart ShipKey = ${key2}"

if [ "${key1}" != "${key2}" ]; then
    fail "identity did not survive the restart: pre-restart ShipKey=${key1}, post-restart ShipKey=${key2}"
fi
log "ok   Issue #8's core guarantee held: ShipKey ${key1} survived a full server restart"

# ---------------------------------------------------------------------------
# A second client, joined only after the restart, to demonstrate reconnect
# and late join against the rehydrated ship.
# ---------------------------------------------------------------------------

log "launching the second client under Xvfb (post-restart reconnect/late-join)"
client_b_join_from="$(lines_in "${server_log}")"
setsid xvfb-run -a --server-args="-screen 0 1024x640x24" \
    "${harness_dir}/gradlew" runClientB --no-daemon --console=plain \
    --project-cache-dir "${stage}/gradle-cache-client-b" \
    -PidentityServerAddress="127.0.0.1:${server_port}" \
    -PidentityEvidenceDir="${stage}" \
    >> "${client_b_log}" 2>&1 &
client_b_pid=$!
client_b_pgid="$(process_group_of "${client_b_pid}")"
wait_for_log "${server_log}" "${client_b_join_from}" "IdentityBravo joined the game" 1500 \
    "IdentityBravo joined the game (late join after restart)"
sleep 10
send "gamemode creative IdentityBravo"
send "tp IdentityBravo $(( fixture_x + 8 )).5 $(( fixture_y + 2 )) ${fixture_z}.5"
sleep 5

send "vcidentity status"
sleep 3
key3="$(query_evidence latest-ship-key || true)"
[ "${key3}" = "${key2}" ] || fail "the ship's identity changed after the second client joined:" \
    "expected ${key2}, saw ${key3}"
log "ok   the rehydrated ship's identity is unchanged with a second client connected: ${key3}"

# ---------------------------------------------------------------------------
# Shutdown and evidence
# ---------------------------------------------------------------------------

stop_server "end of scenario"

kill_group "${client_b_pgid}" "${client_b_pid}"
client_b_pid=""; client_b_pgid=""

tick_failures="$(query_evidence tick-failures || echo 0)"
if [ "${tick_failures}" -ne 0 ]; then
    log "WARNING: ${tick_failures} tick(s) threw; the checker will reject this run"
fi
stopping_count="$(query_evidence server-stopping-count || echo 0)"
attached_count="$(query_evidence adapter-attached-count || echo 0)"

{
    echo "finishedAt=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "tickFailures=${tick_failures}"
    echo "serverStoppingEvents=${stopping_count}"
    echo "adapterAttachedEvents=${attached_count}"
    echo "preRestartShipKey=${key1}"
    echo "postRestartShipKey=${key2}"
    echo "identitySurvivedRestart=$([ "${key1}" = "${key2}" ] && echo true || echo false)"
} >> "${stage}/run-environment.txt"

gzip -f "${server_log}" "${client_log}" "${client_b_log}" 2>/dev/null || true

log "COMPLETED: scenario ${label} ran to the end; ShipKey ${key1} survived a restart; evidence in ${stage}"
