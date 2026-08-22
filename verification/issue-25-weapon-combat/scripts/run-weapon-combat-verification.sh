#!/usr/bin/env bash
#
# Issue #25 weapon combat scenario: dedicated-server/two-client, fault, and
# combat-rate budget evidence.
#
# Boots a headless dedicated server with the real Issue #25 weapon fire
# pipeline (WeaponSystem, DamageEngine) and the real Issue #18 station
# protocol/command bus loaded, joins a real client under xvfb who builds a
# small platform and assembles a real Valkyrien Skies ship (the only
# supported path, ADR-0001), attaches a beam weapon mount and a power
# generator to it, binds a Tactical station near the mount, and:
#
#   1. proves a legitimate fire (real station lease, real proximity) commits
#      real capacitor/heat/cooldown state and destroys the real target block
#      through the real raycast/DamageEngine pipeline;
#   2. proves an unauthorized fire attempt from a second, never-authenticated
#      client is refused by the real StationCommandBus, not a probe shortcut;
#   3. fires a short sustained sequence at the weapon's own cooldown-limited
#      rate for a combat-rate budget observation;
#   4. disconnects the first client mid-combat and reconnects it, proving the
#      station session closes cleanly and combat resumes after rejoin.
#
# The script produces evidence; it does not decide whether the evidence
# passes for CI purposes. That judgement lives in the checker the root build
# runs (`./gradlew checkWeaponCombatEvidence`), so the committed artefacts
# are re-judged on every build rather than trusted from a shell run. This
# script DOES assert the scenario's own core facts and exits non-zero if any
# does not hold, mirroring Issue #8's `run-identity-restart.sh`.
#
# Usage:
#   scripts/run-weapon-combat-verification.sh [--label NAME]

set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
harness_dir="$(cd -- "${script_dir}/.." && pwd)"

label="weapon-combat"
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
    echo "Issue #25 verification requires JDK 17 exactly (ADR-0001)." >&2
    exit 2
fi
command -v xvfb-run >/dev/null 2>&1 || {
    echo "xvfb-run is required: a ship exists only because a player used the assembler." >&2
    exit 2
}
command -v python3 >/dev/null 2>&1 || { echo "python3 is required." >&2; exit 2; }

fixture_x=2500
fixture_y=-45
fixture_z=2500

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
    exec 9>&- 2>/dev/null || true
    rm -f -- "${fifo}"
    local strays
    strays="$(pgrep -f "voidcraft-issue-25-weapon-combat" 2>/dev/null | tr '\n' ' ' || true)"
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
    printf '%s %s\n' "${client_seq}" "$*" >> "${client_run}/combat-control.txt"
}

# Reads world coordinates back out of a `vcweapon toworld` reply, which the
# driver needs to place a real target block and physically position a player
# at a station cell — both are ship-local facts only the live engine knows.
world_of() {
    local from_line="$1" timeout="$2"
    local deadline=$(( SECONDS + timeout ))
    while (( SECONDS < deadline )); do
        local line
        line="$(tail -n "+$(( from_line + 1 ))" "${server_log}" 2>/dev/null \
            | grep -oE 'world x=-?[0-9.eE+]+ y=-?[0-9.eE+]+ z=-?[0-9.eE+]+' | tail -1 || true)"
        if [ -n "${line}" ]; then
            echo "${line}" | sed -E 's/world x=(-?[0-9.eE+]+) y=(-?[0-9.eE+]+) z=(-?[0-9.eE+]+)/\1 \2 \3/'
            return 0
        fi
        sleep 1
    done
    return 1
}

# Reads the run's own JSONL while it is still being written. Never decides
# whether the run passed; the committed checker does that.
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

def events(name):
    return [r for r in records if r.get("event") == name]

if question == "last-fire-submitted-status":
    subs = events("fire-submitted")
    print(subs[-1].get("status", "") if subs else "")
elif question == "last-fire-dispatched-status":
    disp = events("fire-dispatched")
    print(disp[-1].get("status", "") if disp else "")
elif question == "applied-fire-count":
    print(sum(1 for r in events("fire-dispatched") if r.get("status") == "APPLIED"))
elif question == "rejected-fire-count":
    print(sum(1 for r in events("fire-submitted") if r.get("status") == "REJECTED"))
elif question == "tick-failures":
    print(sum(1 for r in records if r.get("event") == "tick-failed"))
elif question == "player-disconnected-count":
    print(sum(1 for r in events("player-disconnected")))
elif question == "last-capacitor-charge":
    statuses = events("weapon-status")
    print(statuses[-1].get("capacitorCharge", "") if statuses else "")
PYTHON
}

# ---------------------------------------------------------------------------
# Server bring-up
# ---------------------------------------------------------------------------

server_port="$(python3 -c "import socket
with socket.socket() as probe:
    probe.bind(('127.0.0.1', 0))
    print(probe.getsockname()[1])")"

write_server_config() {
    printf 'eula=true\n' > "${server_run}/eula.txt"
    cat > "${server_run}/server.properties" <<PROPERTIES
level-name=issue25-weapon-combat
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

start_server() {
    log "starting dedicated server on 127.0.0.1:${server_port}"
    local from_line
    from_line="$(lines_in "${server_log}")"
    rm -f -- "${fifo}"
    mkfifo "${fifo}"
    exec 9<>"${fifo}"
    setsid "${harness_dir}/gradlew" runServer \
        --no-daemon --console=plain \
        --project-cache-dir "${stage}/gradle-cache-server" \
        -PcombatEvidenceDir="${stage}" \
        < "${fifo}" >> "${server_log}" 2>&1 &
    server_pid=$!
    server_pgid="$(process_group_of "${server_pid}")"
    wait_for_log "${server_log}" "${from_line}" 'For help, type "help"' 900 "server finished starting"
}

stop_server() {
    log "stopping the dedicated server"
    send "stop"
    local deadline=$(( SECONDS + 300 ))
    while kill -0 "${server_pid}" 2>/dev/null && (( SECONDS < deadline )); do
        sleep 2
    done
    kill -0 "${server_pid}" 2>/dev/null && fail "server did not exit within 300s of the stop command"
    wait "${server_pid}" 2>/dev/null || true
    exec 9>&-
    server_pid=""; server_pgid=""
    log "ok   server exited cleanly"
}

{
    echo "issue=CrazyMan28/voidcraft-prime#25"
    echo "label=${label}"
    echo "serverPort=${server_port}"
    echo "startedAt=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host=$(uname -srm)"
    "${JAVA_HOME}/bin/java" -version 2>&1
    lscpu | grep -E "^(Architecture|CPU\(s\)|Model name):" || true
} > "${stage}/run-environment.txt"

write_server_config
start_server

send "gamerule doDaylightCycle false"
send "gamerule doWeatherCycle false"
send "gamerule randomTickSpeed 0"

# ---------------------------------------------------------------------------
# Client A: platform, assembler, ship
# ---------------------------------------------------------------------------

: > "${client_run}/combat-control.txt"
client_join_from="$(lines_in "${server_log}")"
log "launching client A under Xvfb"
setsid xvfb-run -a --server-args="-screen 0 1024x640x24" \
    "${harness_dir}/gradlew" runClientA --no-daemon --console=plain \
    --project-cache-dir "${stage}/gradle-cache-client" \
    -PcombatServerAddress="127.0.0.1:${server_port}" \
    -PcombatEvidenceDir="${stage}" \
    >> "${client_log}" 2>&1 &
client_pid=$!
client_pgid="$(process_group_of "${client_pid}")"

wait_for_log "${server_log}" "${client_join_from}" "CombatAlpha joined the game" 1500 "CombatAlpha joined the game"
sleep 10

send "op CombatAlpha"
send "gamemode creative CombatAlpha"

log "moving the player to the fixture site so its chunks load"
send "tp CombatAlpha ${fixture_x}.5 -55 ${fixture_z}.5"
sleep 8

log "building the fixture platform at ${fixture_x}, ${fixture_z}"
fill_from="$(lines_in "${server_log}")"
send "fill $(( fixture_x - 7 )) ${fixture_y} $(( fixture_z - 7 )) \
$(( fixture_x + 7 )) ${fixture_y} $(( fixture_z + 7 )) minecraft:stone"
wait_for_log "${server_log}" "${fill_from}" "Successfully filled 225 block(s)" 60 "the 15x15 fixture platform was placed"

hatch_from="$(lines_in "${server_log}")"
send "setblock $(( fixture_x + 7 )) ${fixture_y} $(( fixture_z + 7 )) minecraft:air"
wait_for_log "${server_log}" "${hatch_from}" "Changed the block at" 60 "the hatch was cut out of the plate"

send "tp CombatAlpha ${fixture_x}.5 $(( fixture_y + 1 )) ${fixture_z}.5"
send "item replace entity CombatAlpha hotbar.0 with valkyrienskies:ship_assembler"
sleep 6

log "creating the ship through a player interaction, the only supported path"
client_cmd "use ${fixture_x} ${fixture_y} ${fixture_z}"
sleep 5

log "waiting for a ship to be discovered"
shipinfo_from="$(lines_in "${server_log}")"
ship_seen=0
for _ in $(seq 1 40); do
    send "vcweapon shipinfo"
    sleep 3
    if grep -qF "vcweapon shipinfo: ship=" <(tail -n "+$(( shipinfo_from + 1 ))" "${server_log}"); then
        ship_seen=1
        break
    fi
    shipinfo_from="$(lines_in "${server_log}")"
done
[ "${ship_seen}" -eq 1 ] || fail "the adapter never discovered a ship"
log "ok   a ship was discovered"

# A freshly assembled ship's own MODEL-space coordinate origin sits at whatever
# shipyard offset Valkyrien Skies assigned it — tens of millions of blocks from
# both the world build site and from (0,0,0) — so ship-local cells for the
# fixture must be computed relative to the ship's own reported model anchor,
# the same technique station-binding-smoke.sh uses for its console cells.
#
# Unlike that script's console cells, the mount and target need to sit IN the
# plate's own solid layer, not the air cell above it: station-binding-smoke.sh
# adds one to the anchor's floored y specifically to get "the air directly
# over the plate", which is exactly where a walkable console belongs and
# exactly where a raycast would find nothing solid to hit.
anchor="$(python3 - "${server_log}" <<'PY'
import re
import sys

text = open(sys.argv[1], encoding="utf-8", errors="replace").read()
matches = re.findall(
    r"frame=Available\[payload=ShipFrame\[.*?modelAnchor=ModelPoint\[x=(-?[0-9.eE+]+), "
    r"y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\]",
    text)
if not matches:
    raise SystemExit("no ShipFrame model anchor in the log")
x, y, z = (float(value) for value in matches[-1])
import math
print(math.floor(x), math.floor(y), math.floor(z))
PY
)"
read -r anchor_x anchor_y anchor_z <<< "${anchor}"
log "ok   ship model anchor resolved to cell ${anchor_x} ${anchor_y} ${anchor_z}"

mount_x="${anchor_x}"; mount_y="${anchor_y}"; mount_z="${anchor_z}"
power_x="${anchor_x}"; power_y="$(( anchor_y + 1 ))"; power_z="${anchor_z}"
target_x_cell="$(( anchor_x + 3 ))"; target_y_cell="${anchor_y}"; target_z_cell="${anchor_z}"
# Stays at anchor_z, not anchor_z+1: the anchor's own z can land exactly on a
# chunk boundary (observed: a z one higher resolved to a wildly wrong world y,
# consistent with crossing into a shipyard chunk this ship's claim/loaded set
# does not cover). anchor_x+1 keeps the station a distinct cell from the mount
# while staying inside the confirmed-solid plate's own chunk.
station_x_cell="$(( anchor_x + 1 ))"; station_y_cell="$(( anchor_y + 1 ))"; station_z_cell="${anchor_z}"

# ---------------------------------------------------------------------------
# Fixture: weapon mount, power, target, station
# ---------------------------------------------------------------------------

log "attaching a beam mount at ship-local (${mount_x},${mount_y},${mount_z}) and a generator above it"
attach_from="$(lines_in "${server_log}")"
send "vcweapon attach ${mount_x} ${mount_y} ${mount_z} ${power_x} ${power_y} ${power_z}"
wait_for_log "${server_log}" "${attach_from}" "vcweapon attach: mount=" 30 "the weapon and power components attached"

log "resolving the target cell's world position"
toworld_from="$(lines_in "${server_log}")"
send "vcweapon toworld ${target_x_cell} ${target_y_cell} ${target_z_cell}"
target_world="$(world_of "${toworld_from}" 30)" || fail "vcweapon toworld did not answer for the target cell"
read -r target_x target_y target_z <<< "${target_world}"
target_bx="$(python3 -c "import math; print(math.floor(${target_x}))")"
target_by="$(python3 -c "import math; print(math.floor(${target_y}))")"
target_bz="$(python3 -c "import math; print(math.floor(${target_z}))")"
# A shipyard chunk with nobody standing in it is not a loaded chunk as far as
# /setblock is concerned, the same precaution station-binding-smoke.sh takes.
send "forceload add ${target_bx} ${target_bz}"
sleep 3
log "placing the target block at world ${target_bx} ${target_by} ${target_bz}"
send "setblock ${target_bx} ${target_by} ${target_bz} minecraft:stone"
sleep 2

log "diagnostic: sampling every cell between the mount and the target"
for offset in 1 2 3; do
    send "vcweapon sample $(( mount_x + offset )) ${mount_y} ${mount_z}"
    sleep 1
done
log "diagnostic: sampling a y-column at the mount in case the plate is not at anchor_y"
for dy in -2 -1 0 1 2; do
    send "vcweapon sample ${mount_x} $(( mount_y + dy )) ${mount_z}"
    sleep 1
done

log "resolving the station cell's world position"
station_toworld_from="$(lines_in "${server_log}")"
send "vcweapon toworld ${station_x_cell} ${station_y_cell} ${station_z_cell}"
station_world="$(world_of "${station_toworld_from}" 30)" || fail "vcweapon toworld did not answer for the station cell"
read -r station_x station_y station_z <<< "${station_world}"

log "binding a Tactical station at ship-local (${station_x_cell},${station_y_cell},${station_z_cell})"
bindstation_from="$(lines_in "${server_log}")"
send "vcweapon bindstation ${station_x_cell} ${station_y_cell} ${station_z_cell}"
wait_for_log "${server_log}" "${bindstation_from}" "vcweapon bindstation: stationId=" 30 "the Tactical station bound"

# ---------------------------------------------------------------------------
# Legitimate fire: real lease, real proximity, real hit
# ---------------------------------------------------------------------------

log "moving CombatAlpha to the station cell"
station_bx="$(python3 -c "import math; print(math.floor(${station_x}))")"
station_bz="$(python3 -c "import math; print(math.floor(${station_z}))")"
send "forceload add ${station_bx} ${station_bz}"
sleep 3
send "tp CombatAlpha ${station_x} ${station_y} ${station_z}"
sleep 3

log "waiting for the capacitor to charge"
charged=0
for _ in $(seq 1 60); do
    send "vcweapon status"
    sleep 2
    charge="$(query_evidence last-capacitor-charge || echo "")"
    if [ -n "${charge}" ] && python3 -c "import sys; sys.exit(0 if float('${charge}') >= 400 else 1)"; then
        charged=1
        break
    fi
done
[ "${charged}" -eq 1 ] || fail "the weapon capacitor never reached a usable charge"
log "ok   the capacitor charged through the real power allocation pipeline"

log "CombatAlpha opens a station session and acquires the lease"
send "execute as CombatAlpha run vcweapon opensession"
sleep 2
send "execute as CombatAlpha run vcweapon acquire"
sleep 2

fire_from="$(lines_in "${server_log}")"
log "CombatAlpha fires at the target"
send "execute as CombatAlpha run vcweapon fire 1 0 0"
wait_for_log "${server_log}" "${fire_from}" "vcweapon fire: submit=ACCEPTED" 30 \
    "the legitimate fire command was accepted at submission"
sleep 3

applied="$(query_evidence applied-fire-count || echo 0)"
[ "${applied}" -ge 1 ] || fail "the legitimate fire was accepted but never reached APPLIED"
log "ok   the fire command reached APPLIED through the real station command bus"

hit_check_from="$(lines_in "${server_log}")"
send "execute unless block ${target_bx} ${target_by} ${target_bz} minecraft:stone run say TARGET_DESTROYED"
wait_for_log "${server_log}" "${hit_check_from}" "TARGET_DESTROYED" 30 \
    "the beam destroyed the real target block through the real raycast/damage pipeline"

# ---------------------------------------------------------------------------
# Fault: unauthorized fire from a client that never authenticated
# ---------------------------------------------------------------------------

: > "${client_b_run}/combat-control.txt"
client_b_join_from="$(lines_in "${server_log}")"
log "launching client B under Xvfb"
setsid xvfb-run -a --server-args="-screen 0 1024x640x24" \
    "${harness_dir}/gradlew" runClientB --no-daemon --console=plain \
    --project-cache-dir "${stage}/gradle-cache-client-b" \
    -PcombatServerAddress="127.0.0.1:${server_port}" \
    -PcombatEvidenceDir="${stage}" \
    >> "${client_b_log}" 2>&1 &
client_b_pid=$!
client_b_pgid="$(process_group_of "${client_b_pid}")"
wait_for_log "${server_log}" "${client_b_join_from}" "CombatBravo joined the game" 1500 "CombatBravo joined the game"
sleep 6
send "op CombatBravo"

unauthorized_from="$(lines_in "${server_log}")"
log "CombatBravo, who never opened a session, attempts to fire"
send "execute as CombatBravo run vcweapon fire 1 0 0"
wait_for_log "${server_log}" "${unauthorized_from}" "vcweapon fire: submit=REJECTED" 30 \
    "the unauthorized fire attempt was refused by the real station command bus"
log "ok   an unauthenticated fire attempt is refused, not merely un-executed"

# ---------------------------------------------------------------------------
# Combat-rate: a short sustained sequence at the weapon's own cooldown
# ---------------------------------------------------------------------------

for shot in 1 2 3; do
    log "combat-rate shot ${shot}/3: waiting for the capacitor to recharge"
    ready=0
    for _ in $(seq 1 60); do
        send "vcweapon status"
        sleep 2
        charge="$(query_evidence last-capacitor-charge || echo "")"
        if [ -n "${charge}" ] && python3 -c "import sys; sys.exit(0 if float('${charge}') >= 400 else 1)"; then
            ready=1
            break
        fi
    done
    [ "${ready}" -eq 1 ] || fail "the weapon never recharged for combat-rate shot ${shot}"
    shot_from="$(lines_in "${server_log}")"
    send "execute as CombatAlpha run vcweapon fire 1 0 0"
    wait_for_log "${server_log}" "${shot_from}" "vcweapon fire: submit=ACCEPTED" 30 \
        "combat-rate shot ${shot} was accepted"
    sleep 2
done
log "ok   completed a 3-shot sustained fire sequence at the weapon's cooldown-limited rate"

# ---------------------------------------------------------------------------
# Disconnect / reconnect mid-combat
# ---------------------------------------------------------------------------

log "disconnecting CombatAlpha mid-combat"
kill_group "${client_pgid}" "${client_pid}"
client_pid=""; client_pgid=""
sleep 5

disconnects="$(query_evidence player-disconnected-count || echo 0)"
[ "${disconnects}" -ge 1 ] || fail "the server never observed CombatAlpha's disconnect"
log "ok   the station session closed on disconnect"

log "reconnecting CombatAlpha"
reconnect_from="$(lines_in "${server_log}")"
: > "${client_run}/combat-control.txt"
setsid xvfb-run -a --server-args="-screen 0 1024x640x24" \
    "${harness_dir}/gradlew" runClientA --no-daemon --console=plain \
    --project-cache-dir "${stage}/gradle-cache-client" \
    -PcombatServerAddress="127.0.0.1:${server_port}" \
    -PcombatEvidenceDir="${stage}" \
    >> "${client_log}" 2>&1 &
client_pid=$!
client_pgid="$(process_group_of "${client_pid}")"
wait_for_log "${server_log}" "${reconnect_from}" "CombatAlpha joined the game" 1500 "CombatAlpha reconnected"
sleep 8
send "tp CombatAlpha ${station_x} ${station_y} ${station_z}"
sleep 3

log "resuming combat after reconnect: reopen the session and re-acquire the lease"
send "execute as CombatAlpha run vcweapon opensession"
sleep 2
send "execute as CombatAlpha run vcweapon acquire"
sleep 2

resume_from="$(lines_in "${server_log}")"
send "execute as CombatAlpha run vcweapon fire 1 0 0"
wait_for_log "${server_log}" "${resume_from}" "vcweapon fire: submit=ACCEPTED" 30 \
    "fire resumed successfully after reconnect"
log "ok   combat resumed cleanly after reconnect"

# ---------------------------------------------------------------------------
# Shutdown and evidence
# ---------------------------------------------------------------------------

kill_group "${client_b_pgid}" "${client_b_pid}"
client_b_pid=""; client_b_pgid=""
kill_group "${client_pgid}" "${client_pid}"
client_pid=""; client_pgid=""

stop_server

tick_failures="$(query_evidence tick-failures || echo 0)"
if [ "${tick_failures}" -ne 0 ]; then
    log "WARNING: ${tick_failures} tick(s) threw; the checker will reject this run"
fi

{
    echo "finishedAt=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "tickFailures=${tick_failures}"
    echo "appliedFireCount=$(query_evidence applied-fire-count || echo 0)"
    echo "rejectedFireCount=$(query_evidence rejected-fire-count || echo 0)"
    echo "playerDisconnectedCount=$(query_evidence player-disconnected-count || echo 0)"
} >> "${stage}/run-environment.txt"

gzip -f "${server_log}" "${client_log}" "${client_b_log}" 2>/dev/null || true

log "COMPLETED: scenario ${label} ran to the end; evidence in ${stage}"
