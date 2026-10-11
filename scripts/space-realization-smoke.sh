#!/usr/bin/env bash
#
# Issue #38 slice 2, live: the space content made real, on a real dedicated server with one real development
# client under Xvfb (ADR-0109 D6, D7, D8). Like scripts/space-content-smoke.sh it decides: every assertion is PASS
# or FAIL and the exit status says which.
#
# Stage A, a fresh world, the client present (a spectator, so nothing falls in vacuum, teleported with `tp`):
#   - the client is sent to space with `space go` (and the sky it is then in is the one the rest of the stage looks at);
#   - nothing is held while nobody is in the dimension;
#   - approaching the Cradle's station, then its landmark rock, then its wreck, each ACTIVATES with the cause
#     PLAYER_RANGE and is BUILT: `space objects verify` finds every block of the blueprint in the world, the
#     client's own level holds the blocks, the client is told SIMULATED and its scene builder draws no glyph for
#     it, and the wreck's chests hold loot;
#   - held by hysteresis 230 m out, beyond the client's view distance, the station's chunks are still loaded:
#     only its renewed tickets can explain that;
#   - retreating releases it (RELEASING with GRACE, then gone), its chunk is no longer loaded a few seconds later
#     (the ticket lapsed) and the glyph is back in the client's sky;
#   - at an active-object cap of one, an object a player is at is not evicted while a second demand is deferred
#     (CAP_DEFERRED, warned once), and when the player moves so that the first is held by hysteresis alone, it is
#     evicted (CAP_EVICTED) for the second;
#   - a player standing inside an object that is being built is not built into: the object says OCCUPIED, is not
#     finished, the cell the player stands in is still air, and when they step away it finishes;
#   - a block a real client breaks in the rock marks it modified;
#   - the placer never wrote more than its budget in one tick;
#   - the server stops, and space-objects.dat holds the records on disk.
# Stage B, the same world restarted, the client back (standing first inside the station's ring): the records are as
# they were, the station is verified with the player in the ring, no matter who is near it,
# (RESTORED_FROM_SAVE) and holds exactly the blocks it did, the modified rock is checked for chunks a crash lost and
# nothing is refilled (the one block the client broke is still missing), the restart wrote no block at all, and the
# file is byte for byte unchanged.
# Stage C, two more worlds, no client: one whose space-objects.dat is garbage and one whose is from a newer
# build. Each file is left byte for byte as it was, procedural placement is off, and the curated rock is still
# there.
#
# What it does NOT show, and says so: the client runs under Xvfb with Mesa's software rasteriser, so frame times
# mean nothing for a player's hardware and are not recorded; whether the result is *convincing* is a judgement,
# made by looking at the screenshots it keeps.
#
# Usage: scripts/space-realization-smoke.sh
#   SPACE_REALIZATION_DISPLAY   X display for the client (default :98)
#   SPACE_REALIZATION_STAGES    which stages to run, in order (default ABC; B needs A's world)
#   SPACE_REALIZATION_EVIDENCE  1 copies the screenshots, the summary and the evidence lines into
#                               verification/issue-38-space-content/pr2/ (default 0)
# Exit: 0 only when every assertion passes.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
summary_file="${report_dir}/space-realization-smoke.txt"
evidence_dir="verification/issue-38-space-content/pr2"
run_dir="run"
world_a="voidcraft-space-realization"
world_corrupt="voidcraft-space-corrupt"
world_newer="voidcraft-space-newer"
client_dir="${run_dir}/space-realization-witness"
control_file="${client_dir}/realization-witness-control.txt"
player="SpaceWitness"
display_number="${SPACE_REALIZATION_DISPLAY:-:98}"
stages="${SPACE_REALIZATION_STAGES:-ABC}"
witness_source="verification/issue-38-space-content/SpaceRealizationWitness.java.txt"
witness_destination="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/SpaceRealizationWitness.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

# The Cradle's three curated objects (default-pack.json) and what the proof is stood beside.
station_x=150700; station_y=140; station_z=150; station_r=40
rock_x=150300;    rock_y=128;    rock_z=-200;    rock_r=24
wreck_x=149600;   wreck_y=150;   wreck_z=250;    wreck_r=22

mkdir -p "${report_dir}" "${run_dir}" "${client_dir}"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${summary_file}"
backup_dir="$(mktemp -d)"

restore() {
    set +e
    local client_group="${client_group:-$(grep -E '^CLIENT_GROUP=' "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)}"
    local xvfb_pid="${xvfb_pid:-$(grep -E '^XVFB_PID=' "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)}"
    [ -n "${client_group}" ] && kill -TERM "-${client_group}" 2>/dev/null
    [ -n "${xvfb_pid}" ] && kill "${xvfb_pid}" 2>/dev/null
    rm -f "${witness_destination}"
    [ -f "${backup_dir}/client-bootstrap" ] && cp "${backup_dir}/client-bootstrap" "${client_bootstrap}"
    rm -rf "${backup_dir}"
}
trap restore EXIT

if [ -e "${witness_destination}" ] || grep -q "SpaceRealizationWitness.register()" "${client_bootstrap}"; then
    echo "FAIL: a previous space-realization witness harness is still installed; restore it first" >&2
    exit 2
fi
cp "${client_bootstrap}" "${backup_dir}/client-bootstrap"
cp "${witness_source}" "${witness_destination}"
python3 -I - "${client_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
text = open(path, encoding="utf-8").read()
needle = "public void onInitializeClient() {"
if text.count(needle) != 1:
    raise SystemExit("client bootstrap initializer signature was not unique")
open(path, "w", encoding="utf-8").write(text.replace(
    needle, needle + "\n        SpaceRealizationWitness.register();", 1))
PY
grep -q "SpaceRealizationWitness.register()" "${client_bootstrap}" || {
    echo "FAIL: could not install the client witness harness" >&2
    exit 2
}

free_port() {
    python3 -I - <<'PY'
import socket
with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    print(probe.getsockname()[1])
PY
}

write_properties() {
    local level="$1" port="$2"
    cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=10
simulation-distance=4
max-players=2
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${port}
PROPERTIES
}

current_log=""
client_log="${report_dir}/space-realization-client.log"
: > "${client_log}"

wait_for_line() {
    local pattern="$1" timeout_seconds="$2" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if grep -qE -- "${pattern}" "${current_log}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

# The client log is one file for the whole run (the judge splits it by session), so every wait reads only what the
# current client has written since it started: a line a client of an earlier stage left behind must not satisfy it.
client_offset=0

wait_for_client_line() {
    local pattern="$1" timeout_seconds="$2" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if tail -n "+$((client_offset + 1))" "${client_log}" | grep -qE -- "${pattern}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

start_client() {
    local port="$1"
    command -v Xvfb >/dev/null 2>&1 || {
        echo "FAIL: Xvfb is required for the live client leg" >&2
        return 1
    }
    echo "==> starting the real client on ${display_number}" >&2
    : > "${control_file}"
    client_offset="$(wc -l < "${client_log}")"
    witness_sequence=0
    Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp \
        > "${report_dir}/space-realization-xvfb.log" 2>&1 &
    xvfb_pid=$!
    sleep 2
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${repository_root}/${client_dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer 127.0.0.1:${port}" \
        >> "${client_log}" 2>&1 < /dev/null &
    client_pid=$!
    sleep 1
    client_group="$(ps -o pgid= -p "${client_pid}" 2>/dev/null | tr -d ' ' || true)"
    printf 'CLIENT_GROUP=%s\nXVFB_PID=%s\n' "${client_group}" "${xvfb_pid}" >> "${summary_file}"
}

stop_client() {
    local group
    group="$(grep -E '^CLIENT_GROUP=' "${summary_file}" | tail -1 | cut -d= -f2-)"
    [ -n "${group}" ] && kill -TERM "-${group}" 2>/dev/null || true
    local xvfb
    xvfb="$(grep -E '^XVFB_PID=' "${summary_file}" | tail -1 | cut -d= -f2-)"
    [ -n "${xvfb}" ] && kill "${xvfb}" 2>/dev/null || true
    sleep 3
}

witness_sequence=0
witness() {
    witness_sequence=$((witness_sequence + 1))
    printf '%s %s\n' "${witness_sequence}" "$*" >> "${control_file}"
    wait_for_client_line "REALIZATION-WITNESS ${witness_sequence} " 90
}

# Ask the console a question and bracket the answer, so it can be cut out of the log afterwards.
ask() {
    local label="$1"
    shift
    echo "say SPACE-REALIZATION-BEGIN-${label}"
    echo "$*"
    echo "say SPACE-REALIZATION-END-${label}"
    wait_for_line "SPACE-REALIZATION-END-${label}" 60 || true
}

poll_serial=0
# Ask for the activity until a line of the answer matches an extended regular expression.
await_activity() {
    local pattern="$1" timeout_seconds="$2" waited=0 label
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        poll_serial=$((poll_serial + 1))
        label="poll${poll_serial}"
        ask "${label}" "voidcraftdev space activity"
        if sed -n "/SPACE-REALIZATION-BEGIN-${label}/,/SPACE-REALIZATION-END-${label}/p" "${current_log}" \
                | grep -qE -- "${pattern}"; then
            return 0
        fi
        sleep 2
        waited=$((waited + 3))
    done
    return 1
}

# Ask for the activity until NO line of the answer matches.
await_absent() {
    local pattern="$1" timeout_seconds="$2" waited=0 label
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        poll_serial=$((poll_serial + 1))
        label="poll${poll_serial}"
        ask "${label}" "voidcraftdev space activity"
        if ! sed -n "/SPACE-REALIZATION-BEGIN-${label}/,/SPACE-REALIZATION-END-${label}/p" "${current_log}" \
                | grep -qE -- "${pattern}"; then
            return 0
        fi
        sleep 2
        waited=$((waited + 3))
    done
    return 1
}

# Stand the player at x y z facing a point, in voidcraft:space.
tp_facing() {
    echo "execute in voidcraft:space run tp ${player} $1 $2 $3 facing $4 $5 $6"
}

# A point the given number of metres from an object's edge, on its -x side, facing its centre.
beside() {
    local cx="$1" cy="$2" cz="$3" radius="$4" away="$5"
    tp_facing "$((cx - radius - away)).5" "${cy}.5" "${cz}.5" "${cx}.5" "${cy}.5" "${cz}.5"
}

# Walk the player up to an object, wait until the server holds it and has built it, and record what it holds.
approach() {
    local name="$1" cx="$2" cy="$3" cz="$4" radius="$5" away="$6" key="$7" klass="$8"
    beside "${cx}" "${cy}" "${cz}" "${radius}" "${away}"
    await_activity "${key} ${klass} ACTIVE [A-Z_]+ since=[0-9]+ chunks=[0-9]+ resident=[0-9]+ realized=true" 240 \
        || echo "approach: ${key} never reached ACTIVE and realized" >&2
    sleep 3
    ask "verify_${name}" "voidcraftdev space objects verify ${key}"
    ask "activity_${name}" "voidcraftdev space activity"
    witness sky "${name}" || true
    witness blocks "${name}" "${cx}" "${cy}" "${cz}" "$((radius + 2))" || true
}

# ---------------------------------------------------------------------------------------------------------
# Stage A
# ---------------------------------------------------------------------------------------------------------

drive_a() {
    wait_for_line 'For help, type' 420 || { echo "stop"; return 0; }
    wait_for_line 'Voidcraft space content: types=' 60 || { echo "stop"; return 0; }
    ask status "voidcraftdev space content status"
    ask activity_boot "voidcraftdev space activity"

    start_client "${server_port}" || { echo "stop"; return 0; }
    wait_for_client_line 'REALIZATION-WITNESS JOINED' 480 || { echo "stop"; return 0; }
    echo "gamemode spectator ${player}"
    sleep 2
    witness hidegui on || true

    # `space go`, as the developer who wants to be in space types it (execute as is how a console names the player):
    # the client must be in voidcraft:space at the default arrival, facing the station.
    witness report before-go || true
    echo "execute as ${player} at ${player} run voidcraftdev space go"
    # Asked until the client says it is in space (a fixed wait would fail on a busy host for a reason that has nothing to
    # do with the command), at most 60 s.
    for attempt in $(seq 1 30); do
        sleep 2
        witness report "go-${attempt}" || true
        if tail -n "+$((client_offset + 1))" "${client_log}" | grep -qE "REPORT go-${attempt} .*dimension=voidcraft:space"; then
            break
        fi
    done
    witness report after-go || true

    # The station: from 120 m of its edge, then close to its hull.
    approach station "${station_x}" "${station_y}" "${station_z}" "${station_r}" 80 voidcraft:cradle_station station
    sleep 3
    witness shot station-near || true
    witness pixels station-near || true
    beside "${station_x}" "${station_y}" "${station_z}" "${station_r}" 30
    sleep 4
    witness shot station-close || true
    # From above the ring, looking down at its hub and spokes.
    tp_facing "${station_x}.5" "$((station_y + 150)).5" "$((station_z - 60)).5" "${station_x}.5" "${station_y}.5" "${station_z}.5"
    sleep 5
    witness shot station-above || true
    witness pixels station-above || true

    # The landmark rock.
    approach rock "${rock_x}" "${rock_y}" "${rock_z}" "${rock_r}" 50 voidcraft:first_rock asteroid
    sleep 3
    witness shot rock-near || true
    witness pixels rock-near || true

    # The wreck, and where its chests are.
    approach wreck "${wreck_x}" "${wreck_y}" "${wreck_z}" "${wreck_r}" 40 voidcraft:cradle_wreck derelict
    ask inspect_wreck "voidcraftdev space objects inspect voidcraft:cradle_wreck"
    sleep 3
    witness shot wreck-near || true
    witness pixels wreck-near || true
    local chest_index=0 chest
    while IFS= read -r chest; do
        [ -n "${chest}" ] || continue
        chest_index=$((chest_index + 1))
        ask "chest${chest_index}" "execute in voidcraft:space run data get block ${chest} Items"
    done < <(sed -n '/SPACE-REALIZATION-BEGIN-inspect_wreck/,/SPACE-REALIZATION-END-inspect_wreck/p' "${current_log}" \
        | grep -oE 'chest at \(-?[0-9]+, -?[0-9]+, -?[0-9]+\)' | sed -E 's/chest at \((-?[0-9]+), (-?[0-9]+), (-?[0-9]+)\)/\1 \2 \3/')

    # Held by hysteresis 230 m out, beyond the 160 m the client can see: only the tickets keep the chunks. The
    # station has been let go while the rock and the wreck were visited, so it is approached and built again
    # (verified once this run, so it is held at once) before the player steps back out of its range.
    beside "${station_x}" "${station_y}" "${station_z}" "${station_r}" 80
    await_activity "voidcraft:cradle_station station ACTIVE [A-Z_]+ since=[0-9]+ chunks=[0-9]+ resident=[0-9]+ realized=true" 120 \
        || echo "held: the station was not held again" >&2
    tp_facing "$((station_x - station_r - 230)).5" "${station_y}.5" "${station_z}.5" "${station_x}.5" "${station_y}.5" "${station_z}.5"
    await_activity "voidcraft:cradle_station station [A-Z]+ HYSTERESIS" 60 \
        || echo "held: the station never read HYSTERESIS" >&2
    # "if block" refuses a position whose chunk is not loaded ("That position is not loaded") without loading it, so
    # it answers whether the chunk is resident; "if loaded" is true only for an entity-ticking chunk, which a
    # level-33 ticket must not make.
    ask loaded_held "execute in voidcraft:space if block ${station_x} ${station_y} ${station_z} minecraft:air"
    ask ticking_held "execute in voidcraft:space if loaded ${station_x} ${station_y} ${station_z}"
    ask activity_held "voidcraftdev space activity"

    # Retreat 3 km: RELEASING with GRACE, then gone, then the chunk is no longer loaded, and the glyph is back.
    tp_facing "150000.5" "128.5" "3000.5" "${station_x}.5" "${station_y}.5" "${station_z}.5"
    sleep 1
    ask activity_grace "voidcraftdev space activity"
    date +%s > "${report_dir}/space-realization.released-at"
    await_absent "voidcraft:cradle_station station" 60 || echo "release: the station was never released" >&2
    date +%s > "${report_dir}/space-realization.gone-at"
    local lapsed=0
    for attempt in 1 2 3 4 5 6 7 8 9 10 11 12; do
        ask "loaded_after${attempt}" \
            "execute in voidcraft:space if block ${station_x} ${station_y} ${station_z} minecraft:air"
        if sed -n "/SPACE-REALIZATION-BEGIN-loaded_after${attempt}/,/SPACE-REALIZATION-END-loaded_after${attempt}/p" \
                "${current_log}" | grep -q 'not loaded'; then
            lapsed=1
            break
        fi
        sleep 5
    done
    echo "lapsed=${lapsed}" > "${report_dir}/space-realization.lapse"
    witness sky retreat || true
    ask activity_retreat "voidcraftdev space activity"

    # A cap of one: a player at one object is not evicted while a second demand is deferred; when they move so
    # that the first is held by hysteresis alone, it is evicted for the second.
    cat > "${run_dir}/${world_a}/voidcraft/space-content.json" <<'JSON'
{"schema": 1,
 "curated": [
   {"id": "test:cap_a", "type": "voidcraft:rock", "at": [-1000000, 128, 1000], "radius_m": 10},
   {"id": "test:cap_b", "type": "voidcraft:rock", "at": [-1000000, 128, 1250], "radius_m": 10}],
 "limits": {"max_active_objects": 1}}
JSON
    ask reload_cap "voidcraftdev space content reload"
    tp_facing "-1000000.5" "128.5" "1125.5" "-1000000.5" "128.5" "1000.5"
    await_activity "test:cap_b asteroid DEFERRED CAP_DEFERRED" 60 || echo "cap: test:cap_b was never deferred" >&2
    sleep 12
    ask activity_cap_protected "voidcraftdev space activity"
    # Inside the second object first: a build never places a block where a player stands (ADR-0109 D7), so it goes round
    # them, says OCCUPIED, is not finished, and the cell they stand in is still air; then they step beside it and it
    # finishes.
    tp_facing "-1000000.5" "128.5" "1250.5" "-1000000.5" "128.5" "1260.5"
    await_activity "test:cap_b asteroid ACTIVATING OCCUPIED" 90 || echo "occupied: test:cap_b never waited" >&2
    sleep 3
    ask activity_occupied "voidcraftdev space activity"
    ask air_at_player "execute in voidcraft:space if block -1000000 128 1250 minecraft:air"
    tp_facing "-1000000.5" "128.5" "1205.5" "-1000000.5" "128.5" "1250.5"
    await_activity "test:cap_b asteroid ACTIVE" 90 || echo "cap: test:cap_b was never admitted" >&2
    ask activity_cap_evicted "voidcraftdev space activity"
    rm -f "${run_dir}/${world_a}/voidcraft/space-content.json"
    ask reload_default "voidcraftdev space content reload"

    # A block a real client breaks marks the rock modified.
    tp_facing "${rock_x}.5" "${rock_y}.5" "${rock_z}.5" "${rock_x}.5" "$((rock_y + 40)).5" "${rock_z}.5"
    await_activity "voidcraft:first_rock asteroid ACTIVE" 90 || echo "break: the rock was not held again" >&2
    echo "gamemode creative ${player}"
    sleep 3
    witness break rock || true
    sleep 3
    ask activity_modified "voidcraftdev space activity"
    echo "gamemode spectator ${player}"
    sleep 1
    ask activity_end "voidcraftdev space activity"
    echo "stop"
}

# ---------------------------------------------------------------------------------------------------------
# Stage B
# ---------------------------------------------------------------------------------------------------------

drive_b() {
    wait_for_line 'For help, type' 420 || { echo "stop"; return 0; }
    wait_for_line 'Voidcraft space content: types=' 60 || { echo "stop"; return 0; }
    ask status "voidcraftdev space content status"
    ask activity_boot "voidcraftdev space activity"
    sha256sum "${run_dir}/${world_a}/voidcraft/space-objects.dat" > "${report_dir}/space-realization.b-before.sha"

    start_client "${server_port}" || { echo "stop"; return 0; }
    wait_for_client_line 'REALIZATION-WITNESS JOINED' 480 || { echo "stop"; return 0; }
    echo "gamemode spectator ${player}"
    sleep 2
    witness hidegui on || true

    # First stand inside the station's ring, so the check of its blocks happens with a player standing in its walls' keep-out:
    # nothing needs writing there, so it must finish and the client must be told SIMULATED (review N1; a check that asked who
    # was in the way before asking whether a cell was already a block waited for ever).
    tp_facing "$((station_x + 31)).5" "${station_y}.5" "${station_z}.5" "${station_x}.5" "${station_y}.5" "${station_z}.5"
    await_activity "voidcraft:cradle_station station ACTIVE [A-Z_]+ since=[0-9]+ chunks=[0-9]+ resident=[0-9]+ realized=true" 120 \
        || echo "inside: the station never finished its check with a player in its ring" >&2
    sleep 3
    ask activity_inside "voidcraftdev space activity"
    witness sky inside || true
    approach station "${station_x}" "${station_y}" "${station_z}" "${station_r}" 80 voidcraft:cradle_station station
    sleep 3
    witness shot station-restart || true
    approach rock "${rock_x}" "${rock_y}" "${rock_z}" "${rock_r}" 50 voidcraft:first_rock asteroid
    approach wreck "${wreck_x}" "${wreck_y}" "${wreck_z}" "${wreck_r}" 40 voidcraft:cradle_wreck derelict
    ask activity_end "voidcraftdev space activity"
    echo "stop"
}

# ---------------------------------------------------------------------------------------------------------
# Stage C
# ---------------------------------------------------------------------------------------------------------

drive_c() {
    wait_for_line 'For help, type' 420 || { echo "stop"; return 0; }
    wait_for_line 'Voidcraft space content: types=' 60 || { echo "stop"; return 0; }
    ask status "voidcraftdev space content status"
    ask near "execute positioned 150000.5 128.5 0.5 run voidcraftdev space objects near 4000 500"
    ask activity "voidcraftdev space activity"
    echo "stop"
}

run_server() {
    # run_server <driver> <log>
    local driver="$1"
    current_log="$2"
    : > "${current_log}"
    set +e
    "${driver}" | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true 2>&1 | tee -a "${current_log}"
    last_status="${PIPESTATUS[1]}"
    set -e
}

log_a="${report_dir}/space-realization-a.log"
log_b="${report_dir}/space-realization-b.log"
log_c1="${report_dir}/space-realization-c1.log"
log_c2="${report_dir}/space-realization-c2.log"
status_a=skipped; status_b=skipped; status_c1=skipped; status_c2=skipped

if [[ "${stages}" == *A* ]]; then
    echo "==> stage A: a fresh world, one real client, the station, the rock and the wreck" >&2
    rm -rf "${run_dir}/${world_a}" "${run_dir}/crash-reports" "${client_dir}/screenshots"
    mkdir -p "${run_dir}/${world_a}/voidcraft"
    server_port="$(free_port)"
    write_properties "${world_a}" "${server_port}"
    run_server drive_a "${log_a}"
    status_a="${last_status}"
    stop_client
    cp "${run_dir}/${world_a}/voidcraft/space-objects.dat" "${report_dir}/space-realization.after-a.dat" 2>/dev/null || true
fi

if [[ "${stages}" == *B* ]]; then
    echo "==> stage B: the same world restarted, the client back" >&2
    server_port="$(free_port)"
    write_properties "${world_a}" "${server_port}"
    run_server drive_b "${log_b}"
    status_b="${last_status}"
    stop_client
    sha256sum "${run_dir}/${world_a}/voidcraft/space-objects.dat" > "${report_dir}/space-realization.b-after.sha"
fi

if [[ "${stages}" == *C* ]]; then
    echo "==> stage C: a corrupt space-objects.dat, then one from a newer build" >&2
    rm -rf "${run_dir}/${world_corrupt}" "${run_dir}/${world_newer}"
    mkdir -p "${run_dir}/${world_corrupt}/voidcraft" "${run_dir}/${world_newer}/voidcraft"
    python3 -I - "${run_dir}/${world_corrupt}/voidcraft/space-objects.dat" "${run_dir}/${world_newer}/voidcraft/space-objects.dat" <<'PY'
import struct, sys, zlib
corrupt, newer = sys.argv[1:3]
open(corrupt, "wb").write(bytes(range(1, 40)))
# A well-formed file in a schema this build does not know: version 99, a valid checksum.
payload = struct.pack(">i", 99) + struct.pack(">qiqi", 1_000_000, 6, 7, 1)
open(newer, "wb").write(struct.pack(">q", zlib.crc32(payload)) + payload)
PY
    sha256sum "${run_dir}/${world_corrupt}/voidcraft/space-objects.dat" > "${report_dir}/space-realization.c1-before.sha"
    sha256sum "${run_dir}/${world_newer}/voidcraft/space-objects.dat" > "${report_dir}/space-realization.c2-before.sha"
    server_port="$(free_port)"
    write_properties "${world_corrupt}" "${server_port}"
    run_server drive_c "${log_c1}"
    status_c1="${last_status}"
    sha256sum "${run_dir}/${world_corrupt}/voidcraft/space-objects.dat" > "${report_dir}/space-realization.c1-after.sha"
    server_port="$(free_port)"
    write_properties "${world_newer}" "${server_port}"
    run_server drive_c "${log_c2}"
    status_c2="${last_status}"
    sha256sum "${run_dir}/${world_newer}/voidcraft/space-objects.dat" > "${report_dir}/space-realization.c2-after.sha"
fi

printf 'STAGES=%s\nSTATUS_A=%s\nSTATUS_B=%s\nSTATUS_C1=%s\nSTATUS_C2=%s\n' "${stages}" "${status_a}" "${status_b}" \
    "${status_c1}" "${status_c2}" >> "${summary_file}"

echo "==> judging the evidence" >&2
set +e
python3 -I scripts/space-realization-judge.py "${report_dir}" "${client_dir}" "${stages}" \
    "${status_a}" "${status_b}" "${status_c1}" "${status_c2}"
judged="$?"
set -e

if [ "${SPACE_REALIZATION_EVIDENCE:-0}" = "1" ]; then
    rm -rf "${evidence_dir}"
    mkdir -p "${evidence_dir}"
    cp "${report_dir}/space-realization-judgement.txt" "${evidence_dir}/summary.txt"
    for shot in "${client_dir}"/screenshots/*.png; do
        [ -f "${shot}" ] && cp "${shot}" "${evidence_dir}/"
    done
    grep -hE "REALIZATION-WITNESS|Voidcraft space|SPACE-REALIZATION-|voidcraft:.* (asteroid|station|derelict) |space (activity|placer|causes|events|verify)" \
        "${client_log}" "${log_a}" "${log_b}" "${log_c1}" "${log_c2}" > "${evidence_dir}/evidence-lines.txt" 2>/dev/null || true
    # The repository's whitespace check refuses trailing blanks, and a log line may end in one.
    sed -i 's/[[:space:]]*$//' "${evidence_dir}/summary.txt" "${evidence_dir}/evidence-lines.txt"
    echo "==> evidence copied to ${evidence_dir}" >&2
fi

exit "${judged}"
