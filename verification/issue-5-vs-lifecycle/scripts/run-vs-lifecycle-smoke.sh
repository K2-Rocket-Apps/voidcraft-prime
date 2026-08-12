#!/usr/bin/env bash
#
# Issue #5 Valkyrien Skies runtime lifecycle scenario.
#
# Boots a headless dedicated server on one Loader/Fabric-API matrix with one
# physics backend, joins real Minecraft clients to it, creates a controlled
# physics ship fixture through the only supported path (a player interaction),
# and then walks the ship through every lifecycle surface Issue #5 names:
# discovery, transforms, kinematics, a physics-thread force probe, unload and
# reload, client disconnect and reconnect, a server save and restart, and a
# connectivity split and merge.
#
# The script produces evidence; it does not decide whether the evidence passes.
# That judgement lives in the checker the root build runs
# (`./gradlew checkLifecycleEvidence`), so the committed artefacts are re-judged
# by CI rather than by whichever shell run happened to write them.
#
# Usage:
#   scripts/run-vs-lifecycle-smoke.sh --matrix conservative [options]
#
#   --matrix   conservative | candidate          (required)
#   --backend  KRUNCH_CLASSIC | KRUNCH_PHYSX | KRUNCH_JOLT   (default KRUNCH_CLASSIC)
#   --profile  full | backend                    (default full)
#              full    two clients, every phase below
#              backend one client, the phases a backend has to survive
#   --label    evidence directory name           (default <matrix>-<backend>-<profile>)
#
# Exit: 0 when the scenario ran to completion and the server shut down cleanly.
#       Evidence for a failed run is kept; a failure here means the run did not
#       finish, not that the checker rejected it.

set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
harness_dir="$(cd -- "${script_dir}/.." && pwd)"

matrix=""
backend="KRUNCH_CLASSIC"
profile="full"
label=""

while [ $# -gt 0 ]; do
    case "$1" in
        --matrix) matrix="${2:-}"; shift 2 ;;
        --backend) backend="${2:-}"; shift 2 ;;
        --profile) profile="${2:-}"; shift 2 ;;
        --label) label="${2:-}"; shift 2 ;;
        *) echo "unknown option $1" >&2; exit 2 ;;
    esac
done

case "${matrix}" in
    conservative|candidate) ;;
    *) echo "--matrix must be conservative or candidate" >&2; exit 2 ;;
esac
case "${backend}" in
    KRUNCH_CLASSIC|KRUNCH_PHYSX|KRUNCH_JOLT) ;;
    *) echo "--backend must be KRUNCH_CLASSIC, KRUNCH_PHYSX, or KRUNCH_JOLT" >&2; exit 2 ;;
esac
case "${profile}" in
    full|backend) ;;
    *) echo "--profile must be full or backend" >&2; exit 2 ;;
esac
if [ -z "${label}" ]; then
    label="${matrix}-$(echo "${backend}" | tr 'A-Z_' 'a-z-')-${profile}"
fi
if [[ ! "${label}" =~ ^[A-Za-z0-9._-]+$ ]]; then
    echo "--label must contain only letters, digits, dot, underscore, or dash" >&2
    exit 2
fi

: "${JAVA_HOME:?Set JAVA_HOME to an installed JDK 17 before running this script.}"
if [[ "$("${JAVA_HOME}/bin/javac" -version 2>&1)" != javac\ 17.* ]]; then
    echo "Issue #5 verification requires JDK 17 exactly (ADR-0001)." >&2
    exit 2
fi
command -v xvfb-run >/dev/null 2>&1 || {
    echo "xvfb-run is required: the clients are real Minecraft clients." >&2
    exit 2
}

clients=2
if [ "${profile}" = "backend" ]; then
    clients=1
fi

# Where the fixture is built. Deliberately far from world spawn: a dedicated
# server keeps its spawn chunks loaded permanently, and a ship inside them can
# never be observed unloading no matter where the players go.
fixture_x=2000
fixture_y=-45
fixture_z=2000

matrix_dir="${harness_dir}/${matrix}"
stage="${harness_dir}/build/evidence/${label}"
server_run="${matrix_dir}/run/server"
client_a_run="${matrix_dir}/run/client-a"
client_b_run="${matrix_dir}/run/client-b"
server_log="${stage}/server.log"
client_a_log="${stage}/client-a.log"
client_b_log="${stage}/client-b.log"
driver_log="${stage}/driver.log"
fifo="${stage}/server-stdin"

rm -rf -- "${stage}" "${server_run}" "${client_a_run}" "${client_b_run}"
mkdir -p -- "${stage}" "${server_run}" "${client_a_run}" "${client_b_run}"
: > "${server_log}"
: > "${client_a_log}"
: > "${client_b_log}"
: > "${driver_log}"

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

server_pid=""
server_pgid=""
client_a_pid=""
client_a_pgid=""
client_a_running=0
client_b_pid=""
client_b_pgid=""
client_b_running=0

process_group_of() {
    ps -o pgid= -p "$1" 2>/dev/null | tr -d ' ' || true
}

kill_group() {
    local pgid="$1"
    local pid="$2"
    [ -n "${pgid}" ] || return 0
    # Refuse to signal our own process group. `setsid` skips its fork when the
    # caller is already a process-group leader, so under a job-control shell the
    # launched child can end up sharing this script's group — and this function
    # would then SIGTERM and SIGKILL the driver itself.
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
    kill_group "${client_a_pgid}" "${client_a_pid}"
    kill_group "${client_b_pgid}" "${client_b_pid}"
    kill_group "${server_pgid}" "${server_pid}"
    # `exec` with no command word applies every redirection to the shell, so a
    # trailing `2>/dev/null` here would send the driver's own stderr to the void
    # for the rest of the run. Closing an already-closed descriptor is not an
    # error in bash, so nothing needs suppressing.
    exec 9>&-
    rm -f -- "${fifo}"
    # A run that leaves a Krunch-owning JVM behind would poison the next
    # backend cell, which is exactly the "hanging native process" failure the
    # issue asks about. Report it rather than hide it.
    local strays
    strays="$(pgrep -f "voidcraft-issue-5-vs-lifecycle" 2>/dev/null | tr '\n' ' ' || true)"
    if [ -n "${strays}" ]; then
        # A leftover Krunch-owning JVM poisons the next matrix cell. Warning
        # about it while still exiting 0 would let the matrix march on through
        # cells that were never running alone.
        log "FAIL: processes still alive after cleanup: ${strays}"
        status=1
    fi
    exit "${status}"
}
trap cleanup EXIT

# Line count of a log, used to anchor a wait to "from here on".
#
# The server and both clients are restarted during the scenario and keep
# appending to one log each. A wait that grepped the whole file would match the
# previous incarnation's line and let the driver run ahead of a server or client
# that had not actually come back yet.
lines_in() {
    if [ -s "$1" ]; then
        wc -l < "$1" | tr -d ' '
    else
        echo 0
    fi
}

wait_for_log() {
    local file="$1"
    local from_line="$2"
    local pattern="$3"
    local timeout="$4"
    local description="$5"
    local deadline=$(( SECONDS + timeout ))
    while (( SECONDS < deadline )); do
        # Process substitution, not a pipeline. `grep -q` exits at the first
        # match and closes the pipe, `tail` then dies of SIGPIPE with 141, and
        # under `set -o pipefail` the pipeline's status is that 141 — so a
        # `tail | grep -q` here reports "no match" precisely when it matched.
        # It only bites once the tailed region exceeds the pipe buffer, which is
        # to say once the log has grown, so it would have made this wait less
        # reliable the longer a run went on.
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

# ---------------------------------------------------------------------------
# Client control channel
# ---------------------------------------------------------------------------

client_a_seq=0
client_b_seq=0

client_cmd() {
    local which="$1"
    shift
    local file seq
    if [ "${which}" = "a" ]; then
        client_a_seq=$(( client_a_seq + 1 ))
        seq="${client_a_seq}"
        file="${client_a_run}/smoke-control.txt"
    else
        client_b_seq=$(( client_b_seq + 1 ))
        seq="${client_b_seq}"
        file="${client_b_run}/smoke-control.txt"
    fi
    log "client-${which}> $*"
    printf '%s %s\n' "${seq}" "$*" >> "${file}"
}

# Only clients that are actually running are addressed. A command written to a
# control file that no process is reading would be silently discarded when that
# client is next launched, which would make the evidence claim a phase was
# observed by a client that was not there.
active_clients() {
    local running=""
    if [ "${client_a_running}" -eq 1 ]; then
        running="a"
    fi
    if [ "${client_b_running}" -eq 1 ]; then
        running="${running} b"
    fi
    echo "${running}"
}

mark_all() {
    local phase="$1"
    send "vcsmoke mark ${phase}"
    for which in $(active_clients); do
        client_cmd "${which}" "mark ${phase}"
    done
}

sample_all() {
    local phase="$1"
    send "vcsmoke sample ${phase}"
    for which in $(active_clients); do
        client_cmd "${which}" "sample ${phase}"
    done
    # Three seconds is sixty client ticks and sixty server ticks: enough for the
    # control file poll and the command to land before the next phase moves on.
    sleep 3
}

phase() {
    log "=== phase: $1"
    mark_all "$1"
    sample_all "$1"
}

# ---------------------------------------------------------------------------
# Evidence queries
#
# These read the run's own JSONL while it is still being written. They answer
# questions the scenario needs in order to continue (which ship id was created,
# how heavy it is, which shipyard blocks it occupies); they never decide whether
# the run passed.
# ---------------------------------------------------------------------------

query_evidence() {
    python3 "${script_dir}/evidence_query.py" "${stage}/evidence-server.jsonl" "$@"
}

# ---------------------------------------------------------------------------
# Server bring-up
# ---------------------------------------------------------------------------

server_port="$(python3 -c "import socket
with socket.socket() as probe:
    probe.bind(('127.0.0.1', 0))
    print(probe.getsockname()[1])")"

write_server_configuration() {
    printf 'eula=true\n' > "${server_run}/eula.txt"
    cat > "${server_run}/server.properties" <<PROPERTIES
level-name=issue5-fixture
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=8
simulation-distance=8
max-players=4
online-mode=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

    # Written before the first boot on purpose. ADR-0001 requires a fresh JVM per
    # backend and rejects `/vs backend` as proof of the active pipeline, so the
    # backend is selected in configuration and the run is judged on behaviour.
    #
    # Only the keys this experiment changes are written: Forge Config API Port
    # fills in every other key from Valkyrien Skies' own defaults, so this file
    # cannot drift away from the upstream schema.
    mkdir -p "${server_run}/config/valkyrienskies"
    cat > "${server_run}/config/valkyrienskies/vs-core-server.toml" <<TOML
["Krunch Konfig"]
	physicsBackend = "${backend}"

["Connectivity Settings (Experimental)"]
	enableConnectivity = true
	enableSplitting = true
TOML
}

start_server() {
    local reason="$1"
    log "starting dedicated server (${reason}) on 127.0.0.1:${server_port}"
    local from_line
    from_line="$(lines_in "${server_log}")"
    rm -f -- "${fifo}"
    mkfifo "${fifo}"
    # Hold the write end open for the whole run: a FIFO whose only writer closes
    # sends EOF, and the server would read that as its console being closed.
    exec 9<>"${fifo}"
    setsid "${harness_dir}/gradlew" ":${matrix}:runServer" \
        --no-daemon --console=plain \
        --project-cache-dir "${stage}/gradle-cache-server" \
        -PsmokeEvidenceDir="${stage}" \
        -PsmokeRequestedBackend="${backend}" \
        < "${fifo}" >> "${server_log}" 2>&1 &
    server_pid=$!
    server_pgid="$(process_group_of "${server_pid}")"
    wait_for_log "${server_log}" "${from_line}" 'For help, type "help"' 900 \
        "server finished starting (${reason})"
}

stop_server() {
    local reason="$1"
    log "stopping dedicated server (${reason})"
    send "stop"
    local deadline=$(( SECONDS + 300 ))
    while kill -0 "${server_pid}" 2>/dev/null && (( SECONDS < deadline )); do
        sleep 2
    done
    if kill -0 "${server_pid}" 2>/dev/null; then
        fail "server did not exit within 300s of the stop command"
    fi
    wait "${server_pid}" 2>/dev/null || true
    # `exec` with no command word applies every redirection to the shell, so a
    # trailing `2>/dev/null` here would send the driver's own stderr to the void
    # for the rest of the run. Closing an already-closed descriptor is not an
    # error in bash, so nothing needs suppressing.
    exec 9>&-
    server_pid=""
    server_pgid=""
}

client_join_from=0

start_client() {
    local which="$1"
    local run_dir task client_log
    client_join_from="$(lines_in "${server_log}")"
    if [ "${which}" = "a" ]; then
        run_dir="${client_a_run}"
        task=":${matrix}:runClientA"
        client_log="${client_a_log}"
        # A relaunched client is a new process with no memory of what it already
        # executed, so its control file starts empty and its numbering restarts.
        client_a_seq=0
    else
        run_dir="${client_b_run}"
        task=":${matrix}:runClientB"
        client_log="${client_b_log}"
        client_b_seq=0
    fi
    : > "${run_dir}/smoke-control.txt"

    log "launching client ${which} under Xvfb"
    setsid xvfb-run -a --server-args="-screen 0 1024x640x24" \
        "${harness_dir}/gradlew" "${task}" --no-daemon --console=plain \
        --project-cache-dir "${stage}/gradle-cache-client-${which}" \
        -PsmokeServerAddress="127.0.0.1:${server_port}" \
        -PsmokeEvidenceDir="${stage}" \
        -PsmokeRequestedBackend="${backend}" \
        >> "${client_log}" 2>&1 &
    local launched=$!
    if [ "${which}" = "a" ]; then
        client_a_pid="${launched}"
        client_a_pgid="$(process_group_of "${launched}")"
        client_a_running=1
    else
        client_b_pid="${launched}"
        client_b_pgid="$(process_group_of "${launched}")"
        client_b_running=1
    fi
}

stop_client() {
    local which="$1"
    if [ "${which}" = "a" ]; then
        kill_group "${client_a_pgid}" "${client_a_pid}"
        client_a_pid=""
        client_a_pgid=""
        client_a_running=0
    else
        kill_group "${client_b_pgid}" "${client_b_pid}"
        client_b_pid=""
        client_b_pgid=""
        client_b_running=0
    fi
}

wait_for_join() {
    local username="$1"
    wait_for_log "${server_log}" "${client_join_from}" "${username} joined the game" 1500 \
        "${username} joined the game"
    # Joining is not the same as having a level and a player on the client side.
    sleep 10
}

# ---------------------------------------------------------------------------
# Scenario
# ---------------------------------------------------------------------------

{
    echo "issue=CrazyMan28/voidcraft-prime#5"
    echo "label=${label}"
    echo "matrix=${matrix}"
    echo "requestedBackend=${backend}"
    echo "profile=${profile}"
    echo "clients=${clients}"
    echo "serverPort=${server_port}"
    echo "startedAt=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host=$(uname -srm)"
    "${JAVA_HOME}/bin/java" -version 2>&1 | sed -n '1,3p'
    ldd --version 2>&1 | sed -n '1p'
    lscpu | sed -n '1,12p'
} > "${stage}/run-environment.txt"

write_server_configuration
start_server "first boot"

send "gamerule doDaylightCycle false"
send "gamerule randomTickSpeed 0"
send "gamerule doMobSpawning false"
send "gamerule keepInventory true"
send "difficulty peaceful"
# Continuous sampling is switched on only where the ship is moving. Every phase
# takes an explicit sample regardless, so an idle wait costs nothing in evidence
# and the committed files stay small enough to read.
send "vcsmoke watch 0"
sleep 2

phase "boot"

# The idle baseline Issue #5 asks for: an empty world, no ship, no players, with
# continuous sampling on. ADR-0003's budgets assume a per-tick reserve underneath
# Minecraft and Valkyrien Skies, and this is the first time anyone has measured
# what the floor actually costs.
log "recording the idle baseline"
send "vcsmoke watch 40"
sleep 30
phase "idle-baseline"
send "vcsmoke watch 0"

start_client a
wait_for_join "SmokeAlpha"
send "op SmokeAlpha"
send "gamemode creative SmokeAlpha"

# The fixture: a 7x7 stone plate floating at y=-45 over a superflat world whose
# surface is y=-61. Valkyrien Skies' ship assembler assembles exactly the 7x7
# region around the clicked block, so the plate's shape is the fixture's shape,
# and the 16 blocks of clear air beneath it turn "does gravity act on this ship"
# into a measurement rather than a hope.
#
# It is built two thousand blocks from world spawn, not at it. A dedicated server
# keeps its spawn chunks loaded forever, so a fixture at the origin can never be
# observed unloading however far the players walk — an earlier calibration run
# reported "no unload observed" for exactly that reason, and the honest reading
# was that the experiment was wrong rather than that Valkyrien Skies was.
#
# The player is moved there first because `/fill` silently does nothing in a
# chunk nobody has loaded, which is how the same calibration run went on to
# right-click a block that was never placed.
log "moving the player to the fixture site so its chunks load"
send "tp SmokeAlpha ${fixture_x}.5 -55 ${fixture_z}.5"
sleep 8

log "building the fixture platform at ${fixture_x}, ${fixture_z}"
fill_from="$(lines_in "${server_log}")"
send "fill $(( fixture_x - 3 )) ${fixture_y} $(( fixture_z - 3 )) \
$(( fixture_x + 3 )) ${fixture_y} $(( fixture_z + 3 )) minecraft:stone"
wait_for_log "${server_log}" "${fill_from}" "Successfully filled 49 block(s)" 60 \
    "the 7x7 fixture platform was placed"

send "tp SmokeAlpha ${fixture_x}.5 $(( fixture_y + 1 )) ${fixture_z}.5"
send "item replace entity SmokeAlpha hotbar.0 with valkyrienskies:ship_assembler"
# Long enough for the teleport to land and the client to settle on the plate:
# the server rejects an interaction from a player who is not near the block, and
# a falling player is not near anything for long.
sleep 6

if [ "${clients}" -ge 2 ]; then
    start_client b
    wait_for_join "SmokeBravo"
    send "gamemode creative SmokeBravo"
    send "tp SmokeBravo $(( fixture_x + 6 )).5 $(( fixture_y + 1 )) ${fixture_z}.5"
    sleep 3
fi

phase "clients-joined"

log "creating the ship fixture through a player interaction"
# Half-second sampling across the assembly and the fall that follows it. This is
# the only window where the ship moves quickly, and a 2-second cadence would
# reduce sixteen blocks of free fall to a before and an after.
send "vcsmoke watch 10"
client_cmd a "use ${fixture_x} ${fixture_y} ${fixture_z}"
sleep 5

ship_id=""
for _ in $(seq 1 30); do
    send "vcsmoke sample await-ship"
    sleep 3
    ship_id="$(query_evidence ship-id || true)"
    if [ -n "${ship_id}" ]; then
        break
    fi
done
[ -n "${ship_id}" ] || fail "no ship was created by the assembler interaction"
log "ship id ${ship_id}"
# The fall is over by the time the polling loop above has seen the ship, so the
# half-second cadence has done its job and can stand down to one sample every
# two seconds for the rest of the run.
send "vcsmoke watch 40"

send "vcsmoke stamp ${ship_id} fixture-marker"
sleep 2
phase "ship-created"

# Valkyrien Skies holds a ship still for shipLoadFreezeSeconds (5 by default)
# after it loads, so the fall starts late and then takes under two seconds from
# sixteen blocks. Sampling stays fast until it has settled.
log "letting the fixture settle after its fall"
sleep 25
phase "ship-fell"

log "probing mass before choosing a force"
send "vcsmoke force ${ship_id} 0 0 0 1 mass-probe"
sleep 4
ship_mass="$(query_evidence ship-mass || true)"
[ -n "${ship_mass}" ] || fail "the physics thread published no mass sample"
log "ship mass ${ship_mass}"

# Twelve times the ship's weight for five seconds. An earlier calibration at
# thirty times for three seconds launched the fixture sixty blocks into the air,
# which proves the force arrived but makes a poor measurement: the ship spends
# the phase in ballistic flight instead of under the force being probed. Twelve
# leaves roughly two metres per second squared of net upward acceleration
# against the gravity these runs measured.
lift_force="$(python3 -c "print(round(float('${ship_mass}') * 12.0, 3))")"

# The mark goes down before the burst starts, not after it ends. An earlier
# calibration marked the phase four seconds after scheduling a two-second burst,
# so every sample "after the force was applied" was of a ship that had already
# landed again, and the checker correctly called it a force with no effect.
phase "force-applied"
log "applying an upward world force of ${lift_force} for 300 physics ticks"
send "vcsmoke force ${ship_id} 0 ${lift_force} 0 300 lift-burst"
sleep 3
phase "force-peak"
sleep 12
phase "force-released"
sleep 15
send "vcsmoke watch 0"

if [ "${profile}" = "full" ]; then
    # Valkyrien Skies unloads a ship whose distance from every player exceeds
    # shipUnloadDistance (196 blocks by default). World spawn is two thousand
    # blocks away and its chunks stay loaded anyway, so this both removes the
    # players and puts them somewhere the server was keeping loaded regardless.
    log "moving every player out of ship load range"
    send "tp SmokeAlpha 0.5 -55 0.5"
    if [ "${clients}" -ge 2 ]; then
        send "tp SmokeBravo 10.5 -55 0.5"
    fi
    # Two minutes, not thirty seconds. Valkyrien Skies' shipUnloadDistance is
    # 196 blocks and the players are two thousand away, so if a server-side
    # unload happens at all it has had every chance.
    sleep 120
    phase "ship-unloaded"

    log "bringing players back into range"
    send "tp SmokeAlpha ${fixture_x}.5 -55 ${fixture_z}.5"
    if [ "${clients}" -ge 2 ]; then
        send "tp SmokeBravo $(( fixture_x + 6 )).5 -55 ${fixture_z}.5"
    fi
    sleep 30
    phase "ship-reloaded"

    log "disconnecting client B"
    leave_from="$(lines_in "${server_log}")"
    client_cmd b "disconnect"
    wait_for_log "${server_log}" "${leave_from}" "SmokeBravo left the game" 180 "SmokeBravo left the game"
    stop_client b
    sleep 5
    phase "client-b-disconnected"

    log "reconnecting client B"
    start_client b
    wait_for_join "SmokeBravo"
    send "gamemode creative SmokeBravo"
    send "tp SmokeBravo $(( fixture_x + 6 )).5 -55 ${fixture_z}.5"
    sleep 10
    phase "client-b-reconnected"
fi

log "saving and restarting the server"
send "save-all flush"
sleep 5
phase "pre-restart"
send "vcsmoke watch 0"
stop_server "restart"

# Clients cannot survive their server; they are restarted after it comes back,
# which is also the only honest way to observe a reconnect across a restart.
stop_client a
if [ "${client_b_running}" -eq 1 ]; then
    stop_client b
fi

start_server "after restart"
send "vcsmoke sample post-restart-no-players"
sleep 5

start_client a
wait_for_join "SmokeAlpha"
send "op SmokeAlpha"
send "gamemode creative SmokeAlpha"
send "tp SmokeAlpha ${fixture_x}.5 -55 ${fixture_z}.5"
# A ship is not loaded the instant a player is nearby; give the reload the same
# room the unload phase got, so "loaded after restart" is a measurement and not
# a race.
sleep 25
if [ "${profile}" = "full" ]; then
    start_client b
    wait_for_join "SmokeBravo"
    send "gamemode creative SmokeBravo"
    send "tp SmokeBravo $(( fixture_x + 6 )).5 -55 ${fixture_z}.5"
    sleep 10
fi
phase "post-restart"

if [ "${profile}" = "full" ]; then
    log "reading the ship's shipyard block region"
    shipyard="$(query_evidence ship-aabb || true)"
    [ -n "${shipyard}" ] || fail "the ship reported no shipyard bounding box"
    # shellcheck disable=SC2086
    set -- ${shipyard}
    min_x="$1"; min_y="$2"; min_z="$3"; max_x="$4"; max_y="$5"; max_z="$6"
    # The ship-space AABB reports an exclusive maximum: the 7x1x7 plate spans 8
    # on each horizontal axis. Convert to the inclusive block coordinates that
    # /fill and the connectivity queries actually take. An earlier calibration
    # skipped this and queried the air block one past the corner, which answered
    # UNKNOWN for every phase and said nothing about splitting at all.
    max_x=$(( max_x - 1 ))
    max_y=$(( max_y - 1 ))
    max_z=$(( max_z - 1 ))
    width=$(( max_x - min_x + 1 ))
    height=$(( max_y - min_y + 1 ))
    depth=$(( max_z - min_z + 1 ))
    log "shipyard region ${min_x},${min_y},${min_z} .. ${max_x},${max_y},${max_z} (${width}x${height}x${depth})"
    if [ "${width}" -ne 7 ] || [ "${height}" -ne 1 ] || [ "${depth}" -ne 7 ]; then
        fail "the fixture occupies ${width}x${height}x${depth} shipyard blocks; this phase assumes 7x1x7"
    fi

    mid_x=$(( (min_x + max_x) / 2 ))
    # Two views of the same question, recorded together so it is visible when
    # they disagree. `connectivity` asks whether two named corners are joined;
    # `components` asks the connectivity graph how many solid islands the ship's
    # claim holds and how big each one is.
    observe_connectivity() {
        send "vcsmoke connectivity ${min_x} ${min_y} ${min_z} ${max_x} ${min_y} ${max_z} $1"
        send "vcsmoke components ${ship_id} $1"
        # A one-tick, zero-magnitude burst purely to make the physics thread
        # publish the ship's current mass. Whether removing seven blocks changed
        # the mass is the difference between "Valkyrien Skies did not see the
        # edit" and "it saw the edit but its connectivity graph did not react".
        send "vcsmoke force ${ship_id} 0 0 0 1 $1"
        sleep 4
    }

    observe_connectivity "before-split"

    # First, the player-driven attempt, recorded whatever it does. A client can
    # synthesise a break packet for a shipyard block, but the server's reach
    # check is what decides, and whether that is reachable from a player standing
    # on the ship out in the world is exactly the sort of thing this issue is
    # supposed to find out rather than assume.
    log "putting client A on the ship and attempting a player-driven break"
    send "tp SmokeAlpha ${fixture_x}.5 -58 ${fixture_z}.5"
    send "item replace entity SmokeAlpha hotbar.0 with minecraft:stone 64"
    sleep 6
    for cut_z in $(seq "${min_z}" "${max_z}"); do
        client_cmd a "break ${mid_x} ${min_y} ${cut_z}"
    done
    sleep 12
    observe_connectivity "after-player-break"

    # Then the edit that the server itself makes, which is the one this phase
    # measures. The ship's mass is sampled with every observation, so "did
    # Valkyrien Skies notice seven blocks leave" is answered by a number rather
    # than by whether an experimental graph happened to update.
    log "cutting the plate in half from the server console"
    send "execute in minecraft:overworld run fill ${mid_x} ${min_y} ${min_z} ${mid_x} ${max_y} ${max_z} minecraft:air"
    sleep 12
    observe_connectivity "after-split"
    phase "connectivity-split"

    log "restoring the cut"
    send "execute in minecraft:overworld run fill ${mid_x} ${min_y} ${min_z} ${mid_x} ${max_y} ${max_z} minecraft:stone"
    sleep 12
    observe_connectivity "after-merge"
    phase "connectivity-merge"
fi

phase "shutdown"
send "vcsmoke watch 0"
stop_server "end of scenario"

# ---------------------------------------------------------------------------
# Collection
# ---------------------------------------------------------------------------

log "collecting evidence"
if compgen -G "${server_run}/crash-reports/*.txt" > /dev/null; then
    mkdir -p "${stage}/crash-reports"
    cp "${server_run}"/crash-reports/*.txt "${stage}/crash-reports/"
    fail "the server wrote a crash report"
fi

{
    echo "finishedAt=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "shipId=${ship_id}"
    echo "shipMass=${ship_mass}"
    echo "liftForce=${lift_force}"
} >> "${stage}/run-environment.txt"

# The raw logs are mostly Gradle. What is kept is the game's own timestamped
# output, compressed, plus a plain-text extract of the lines Issue #5 asks to be
# recorded: the native loader, the physics thread, mod resolution, and anything
# that failed to load.
signature_pattern="KrunchPhysicsAPISharedLibraryLoader|UnsatisfiedLinkError|Physics thread"
signature_pattern="${signature_pattern}|valkyrienskies |Done \(|Stopping server|Saving worlds"
signature_pattern="${signature_pattern}|NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError"
signature_pattern="${signature_pattern}|Mod resolution|Could not (execute|find) entrypoint"
signature_pattern="${signature_pattern}|A fatal error|ran into a problem|Exception in server tick loop"
signature_pattern="${signature_pattern}|FAILED TO BIND|joined the game|left the game|MixinExtras"
# The backend line is the one the evidence gate reads. An unrecognised backend
# name is corrected to KRUNCH_CLASSIC with exactly this warning and a server that
# starts anyway, so its absence is what says the requested backend was accepted.
signature_pattern="${signature_pattern}|physicsBackend was corrected|Failed to load Krunch"

{
    echo "# Issue #5 log signatures — ${label}"
    echo "# Extracted from the dedicated server and client logs of this run."
    echo
} > "${stage}/log-signatures.txt"

for source_log in "${server_log}" "${client_a_log}" "${client_b_log}"; do
    [ -s "${source_log}" ] || continue
    name="$(basename "${source_log}" .log)"
    {
        echo "## ${name}"
        # Minecraft indents its mod list with tabs. Quoting those lines under a
        # two-space indent produces "space before tab", which CI's
        # `git diff --check` rejects, so tabs become spaces on the way in.
        grep -hE -- "${signature_pattern}" "${source_log}" | sed 's/\t/    /g; s/^/  /' \
            || echo "  (no matching lines)"
        echo
    } >> "${stage}/log-signatures.txt"
    grep -E "^\[[0-9]{2}:[0-9]{2}:[0-9]{2}\]" "${source_log}" > "${stage}/${name}-minecraft.log" || true
    gzip -9 -f "${stage}/${name}-minecraft.log"
    rm -f "${source_log}"
done

# `git diff --check` in CI rejects trailing whitespace, a tab after a space, and
# a blank line at end of file. All three arrive from third-party output — the
# mod list's tabs, `lscpu`'s padding — rather than from anything written here,
# so they are normalised once, in the place that writes the evidence.
find "${stage}" -maxdepth 1 -type f \( -name "*.txt" -o -name "*.log" \) \
    -exec sed -i 's/\t/    /g; s/[[:space:]]*$//' {} +
find "${stage}" -maxdepth 1 -type f \( -name "*.txt" -o -name "*.log" \) \
    -exec sed -i -e ':a' -e '/^$/{$d;N;ba' -e '}' {} +

log "PASS: scenario ${label} completed; evidence in ${stage}"
