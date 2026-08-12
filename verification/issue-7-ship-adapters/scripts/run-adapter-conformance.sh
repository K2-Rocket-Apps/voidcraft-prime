#!/usr/bin/env bash
#
# Issue #7 Ship API adapter conformance scenario.
#
# Boots a headless dedicated server with the real Voidcraft Valkyrien Skies
# adapter loaded, joins two real Minecraft clients, creates a ship through the
# only supported path (a player using the assembler), and then runs the same
# ShipApiConformance suite the fake is held to on every build — against the live
# adapter, inside the running server — followed by an allocation and latency
# baseline for the operations a later index build will call in a loop.
#
# The second client exists because Issue #7 asks for two-client observation. It
# joins only after the ship exists, because two clients in an empty world would
# establish nothing.
#
# The script produces evidence; it does not decide whether the evidence passes.
# That judgement lives in the checker the root build runs
# (`./gradlew checkAdapterConformanceEvidence`), so the committed artefacts are
# re-judged by CI rather than by whichever shell run happened to write them.
#
# Usage:
#   scripts/run-adapter-conformance.sh [--label NAME]
#
# Exit: 0 when the scenario ran to completion and the server shut down cleanly.
#       Evidence for a failed run is kept; a failure here means the run did not
#       finish, not that the checker rejected it.

set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
harness_dir="$(cd -- "${script_dir}/.." && pwd)"

label="live-vs-conformance"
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
    echo "Issue #7 verification requires JDK 17 exactly (ADR-0001)." >&2
    exit 2
fi
command -v xvfb-run >/dev/null 2>&1 || {
    echo "xvfb-run is required: a ship exists only because a player used the assembler." >&2
    exit 2
}
command -v python3 >/dev/null 2>&1 || { echo "python3 is required." >&2; exit 2; }

# Where the fixture is built. Deliberately far from world spawn: a dedicated
# server keeps its spawn chunks loaded permanently, and building there would make
# the chunk-residency behaviour of the block ports untestable.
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
    # Refuse to signal our own process group. `setsid` skips its fork when the
    # caller is already a process-group leader, so the launched child can end up
    # sharing this script's group — and this would then kill the driver itself.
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
    strays="$(pgrep -f "voidcraft-issue-7-ship-adapters" 2>/dev/null | tr '\n' ' ' || true)"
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
        # Process substitution, not a pipeline: `tail | grep -q` reports "no
        # match" precisely when it matched, because grep closes the pipe and
        # tail dies of SIGPIPE under `set -o pipefail`.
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
    printf '%s %s\n' "${client_seq}" "$*" >> "${client_run}/conform-control.txt"
}

client_b_cmd() {
    client_b_seq=$(( client_b_seq + 1 ))
    log "client-b> $*"
    printf '%s %s\n' "${client_b_seq}" "$*" >> "${client_b_run}/conform-control.txt"
}

# Reads the run's own JSONL while it is still being written, to answer questions
# the scenario needs in order to continue. It never decides whether the run
# passed; the committed checker does that.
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
    print(values[-1] if values else 0)
elif question == "report-count":
    print(sum(1 for r in records if r.get("event") == "conformance-report"))
elif question == "report-summary":
    reports = [r for r in records if r.get("event") == "conformance-report"]
    if reports:
        r = reports[-1]
        print(f"checks={r.get('checks')} passed={r.get('passed')} "
              f"failed={r.get('failed')} skipped={r.get('skipped')}")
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
level-name=issue7-fixture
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

# Only the keys this run changes. Forge Config API Port fills in every other key
# from Valkyrien Skies' own defaults, so this file cannot drift from the upstream
# schema. KRUNCH_CLASSIC is ADR-0005's default-qualified backend.
mkdir -p "${server_run}/config/valkyrienskies"
cat > "${server_run}/config/valkyrienskies/vs-core-server.toml" <<'TOML'
["Krunch Konfig"]
    physicsBackend = "KRUNCH_CLASSIC"

["Connectivity Settings (Experimental)"]
    enableConnectivity = true
    enableSplitting = true
TOML

{
    echo "issue=CrazyMan28/voidcraft-prime#7"
    echo "label=${label}"
    echo "serverPort=${server_port}"
    echo "startedAt=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host=$(uname -srm)"
    "${JAVA_HOME}/bin/java" -version 2>&1
    lscpu | grep -E "^(Architecture|CPU\(s\)|Model name):" || true
} > "${stage}/run-environment.txt"

log "starting dedicated server on 127.0.0.1:${server_port}"
from_line="$(lines_in "${server_log}")"
rm -f -- "${fifo}"
mkfifo "${fifo}"
# Hold the write end open for the whole run: a FIFO whose only writer closes
# sends EOF, and the server would read that as its console being closed.
exec 9<>"${fifo}"
setsid "${harness_dir}/gradlew" runServer \
    --no-daemon --console=plain \
    --project-cache-dir "${stage}/gradle-cache-server" \
    -PconformanceEvidenceDir="${stage}" \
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

: > "${client_run}/conform-control.txt"
client_join_from="$(lines_in "${server_log}")"
log "launching the client under Xvfb"
setsid xvfb-run -a --server-args="-screen 0 1024x640x24" \
    "${harness_dir}/gradlew" runClientA --no-daemon --console=plain \
    --project-cache-dir "${stage}/gradle-cache-client" \
    -PconformanceServerAddress="127.0.0.1:${server_port}" \
    -PconformanceEvidenceDir="${stage}" \
    >> "${client_log}" 2>&1 &
client_pid=$!
client_pgid="$(process_group_of "${client_pid}")"

wait_for_log "${server_log}" "${client_join_from}" "ConformAlpha joined the game" 1500 \
    "ConformAlpha joined the game"
# Joining is not the same as having a level and a player on the client side.
sleep 10

send "op ConformAlpha"
send "gamemode creative ConformAlpha"

# `/fill` silently does nothing in a chunk nobody has loaded, so the player is
# moved to the fixture site first and given time for its chunks to load.
log "moving the player to the fixture site so its chunks load"
send "tp ConformAlpha ${fixture_x}.5 -55 ${fixture_z}.5"
sleep 8

log "building the fixture platform at ${fixture_x}, ${fixture_z}"
fill_from="$(lines_in "${server_log}")"
send "fill $(( fixture_x - 3 )) ${fixture_y} $(( fixture_z - 3 )) \
$(( fixture_x + 3 )) ${fixture_y} $(( fixture_z + 3 )) minecraft:stone"
wait_for_log "${server_log}" "${fill_from}" "Successfully filled 49 block(s)" 60 \
    "the 7x7 fixture platform was placed"

# A hatch, and it is load-bearing rather than decorative. ADR-0006 D6's
# claim-is-not-occupancy rule needs a cell that is inside the ship's own extent
# and empty; a solid rectangle has none, so every point the locator answers for
# would also sample as solid and a consumer treating a locator hit as a block hit
# would pass. Removing one corner leaves the remaining 48 blocks connected, so
# the assembler still takes the whole plate and the ship's bound is unchanged.
hatch_from="$(lines_in "${server_log}")"
send "setblock $(( fixture_x + 3 )) ${fixture_y} $(( fixture_z + 3 )) minecraft:air"
wait_for_log "${server_log}" "${hatch_from}" "Changed the block at" 60 \
    "the hatch was cut out of the plate"

send "tp ConformAlpha ${fixture_x}.5 $(( fixture_y + 1 )) ${fixture_z}.5"
send "item replace entity ConformAlpha hotbar.0 with valkyrienskies:ship_assembler"
# The server rejects an interaction from a player who is not near the block, and
# a falling player is not near anything for long.
sleep 6

log "creating the ship through a player interaction, the only supported path"
client_cmd "use ${fixture_x} ${fixture_y} ${fixture_z}"
sleep 5

log "waiting for the adapter to discover and activate the ship"
active=0
for _ in $(seq 1 40); do
    send "vcconform status"
    sleep 3
    active="$(query_evidence active-ships || echo 0)"
    if [ "${active}" -ge 1 ]; then
        break
    fi
done
[ "${active}" -ge 1 ] || fail "the adapter never reported an ACTIVE ship"
log "ok   the adapter reports ${active} active ship(s)"

# A second client, joined only now. Issue #7 asks for two-client observation, and
# the moment worth observing is a ship that already exists and is being driven
# through the adapter — joining both before the ship is built would only prove
# that two clients can sit in an empty world.
log "launching the second client under Xvfb"
client_b_join_from="$(lines_in "${server_log}")"
: > "${client_b_run}/conform-control.txt"
setsid xvfb-run -a --server-args="-screen 0 1024x640x24" \
    "${harness_dir}/gradlew" runClientB --no-daemon --console=plain \
    --project-cache-dir "${stage}/gradle-cache-client-b" \
    -PconformanceServerAddress="127.0.0.1:${server_port}" \
    -PconformanceEvidenceDir="${stage}" \
    >> "${client_b_log}" 2>&1 &
client_b_pid=$!
client_b_pgid="$(process_group_of "${client_b_pid}")"
wait_for_log "${server_log}" "${client_b_join_from}" "ConformBravo joined the game" 1500 \
    "ConformBravo joined the game"
sleep 10
send "gamemode creative ConformBravo"
send "tp ConformBravo $(( fixture_x + 8 )).5 $(( fixture_y + 2 )) ${fixture_z}.5"
sleep 5

# The probe publishes a zero wrench every tick and drains results every tick, so
# a few seconds of ticks is what turns kinematicsOf from PHYSICS_VIEW_UNAVAILABLE
# into a real physics view. Waiting here rather than retrying the suite keeps the
# run honest: the suite gets one attempt, on a ship that has been simulating.
log "letting the physics bridge turn for 10s before running the suite"
sleep 10

log "asking both clients what they can see of the adapter-driven ship"
client_cmd "sample two-clients"
client_b_cmd "sample two-clients"
sleep 6

# ---------------------------------------------------------------------------
# The suite
# ---------------------------------------------------------------------------

# Arm first: the probe stops draining for two seconds so the result ring is
# genuinely non-empty when the suite runs. Two rows assert what happens to a
# queued physics result, and over an empty ring they assert 0 == 0 ΓÇö a reviewer
# proved that by deleting the bridge's handle guard and watching every row pass.
log "arming the probe so a physics result is queued when the suite runs"
send "vcconform arm"
sleep 3

log "running the shared Ship API contract suite against the live adapter"
send "vcconform run"
for _ in $(seq 1 30); do
    sleep 2
    if [ "$(query_evidence report-count || echo 0)" -ge 1 ]; then
        break
    fi
done
[ "$(query_evidence report-count || echo 0)" -ge 1 ] || fail "no conformance report was produced"
log "ok   $(query_evidence report-summary)"

log "measuring the allocation and latency baseline"
send "vcconform baseline"
sleep 8

send "vcconform status"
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

# What this driver actually built, so the gate can compare the adapter's answers
# against ground truth rather than only against the adapter's other answers. The
# plate is 7x7 = 49 cells with one corner removed, so 48 of them hold stone.
{
    echo "finishedAt=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "tickFailures=${tick_failures}"
    echo "expectedExtentCells=49"
    echo "expectedSolidCells=48"
} >> "${stage}/run-environment.txt"

gzip -f "${server_log}" "${client_log}" "${client_b_log}" 2>/dev/null || true

# COMPLETED rather than PASS. This script produces evidence and does not judge
# it ΓÇö checkAdapterConformanceEvidence does ΓÇö and printing PASS beside a tick
# that threw would be the script grading its own run.
log "COMPLETED: scenario ${label} ran to the end; evidence in ${stage}"
