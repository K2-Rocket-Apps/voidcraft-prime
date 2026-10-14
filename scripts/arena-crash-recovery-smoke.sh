#!/usr/bin/env bash
#
# Issue #315's live check of the fixed match arena, its reset and its crash sweep (ADR-0124), on a real dedicated server.
# Three boots of one world, judged by PASS/FAIL lines in build/reports/runtime/arena-crash-recovery-smoke.txt:
#
#   crash    (no developer flag) `vcmatch start 1 300`: the match takes the fixed arena in voidcraft:space and builds
#            its two Endeavours with no pad, side B turned by Valkyrien Skies' own /vs teleport; once it is LIVE, two
#            armour stands tagged as the match's crew (#336's stand-in) and one untagged control are summoned beside
#            Endeavour A1, `save-all flush` writes the world as an autosave would, and the server is killed with
#            `kill -KILL`. Nothing of the match's reset runs.
#   recover  (no developer flag) before any match: the sweep logs what it removed, naming both ships, every chunk the
#            match forced and both crew stand-ins; `forceload query` in voidcraft:space and the overworld lists nothing;
#            `vcmatch status` reports 0 engine ships named voidcraft-match-*, 0 crew entities and an empty ledger;
#            A1's spawn chunk is then force-loaded by hand and holds the control stand but no tagged one. Then ten
#            consecutive matches (`vcmatch start 1 20`), each a time-limit DRAW that resets "verified clean", with the
#            world folder's size measured after a `save-all flush` once each is IDLE: the save growth per match.
#   fly      (developer flag, ONE REAL CLIENT under Xvfb on ARENA_DISPLAY, default :94: Valkyrien Skies integrates no
#            ship's motion on a server with no player connected, scripts/helm-flight-smoke.sh) with a small play volume
#            (-Dvoidcraft.match.arena.halfExtents=96,64,192): the client is the match's participant (put in spectator,
#            so space's vacuum cannot kill them); Endeavour A1 is flown by her autopilot out through the volume's
#            south... north edge, and her own status lines must show her pose changing near the edge, her crew warned,
#            her leaving, her counted out after 10 s, and the match ending in side A's DEFEAT and resetting clean. Then
#            Issue #294 is re-run for a small ship: `ship spawn endeavour` far from the arena, flown 400 m out of every
#            chunk anything forced, left to come to rest, then flown again: her pose must keep changing.
#
# WHAT IT DOES NOT ESTABLISH: NPC crew (#336 is not built; armour stands carry its tags); a crash with no save at all
# (an entity summoned since the last save is simply lost, which is no leftover); a client's view of the arena (the
# client is a participant and a physics anchor, not a camera); the reference server's timings (ADR-0124 records this
# container's, not the R710's).
#
# Usage: scripts/arena-crash-recovery-smoke.sh            (ARENA_PHASES=crash,recover,fly by default)
# Exit:  0 only when every assertion holds.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
summary_file="${report_dir}/arena-crash-recovery-smoke.txt"
run_dir="run"
level="voidcraft-arena-smoke"
client_dir="${run_dir}/arena-client"
client_log="${report_dir}/arena-crash-recovery-client.log"
client_name="ArenaPilot"
display="${ARENA_DISPLAY:-:94}"
phases="${ARENA_PHASES:-crash,recover,fly}"
# The default arena (MatchArena.DEFAULT): voidcraft:space, centred at x = z = 40,000, y = 128.
arena_x=40000
arena_y=128
arena_z=40000

mkdir -p "${report_dir}" "${run_dir}"
: > "${summary_file}"

recorded() {
    { grep -E "^$1=" "${summary_file}" 2>/dev/null || true; } | tail -1 | cut -d= -f2-
}

server_pid() {
    local pid
    for pid in $(pgrep -f 'knot.KnotServer' || true); do
        if [ "$(readlink "/proc/${pid}/cwd" 2>/dev/null)" = "${repository_root}/${run_dir}" ]; then
            echo "${pid}"
            return 0
        fi
    done
    return 1
}

stop_client() {
    local group xvfb
    group="$(recorded CLIENT_GROUP)"
    xvfb="$(recorded XVFB_PID)"
    if [ -n "${group}" ] && [ "${group}" != "0" ] && [ "${group}" != "$(ps -o pgid= -p $$ | tr -d ' ')" ]; then
        kill -TERM "-${group}" 2>/dev/null || true
        sleep 2
        kill -KILL "-${group}" 2>/dev/null || true
    fi
    [ -n "${xvfb}" ] && kill "${xvfb}" 2>/dev/null || true
    sed -i '/^CLIENT_GROUP=/d;/^XVFB_PID=/d' "${summary_file}" 2>/dev/null || true
}

restore() {
    set +e
    stop_client
    local server
    server="$(server_pid || true)"
    [ -n "${server}" ] && kill -KILL "${server}" 2>/dev/null
}
trap restore EXIT

server_port="$(python3 -I - <<'PY'
import socket
with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    print(probe.getsockname()[1])
PY
)"

if [[ ",${phases}," == *",crash,"* ]]; then
    rm -rf "${run_dir:?}/${level}" "${run_dir}/crash-reports"
fi
printf 'eula=true\n' > "${run_dir}/eula.txt"
cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=4
simulation-distance=4
max-players=2
online-mode=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

current_log=""

wait_for_line() {
    local pattern="$1" timeout_seconds="$2" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if grep -qE -- "${pattern}" "${current_log}" 2>/dev/null; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

count_lines() {
    { grep -cE -- "$1" "${current_log}" 2>/dev/null || true; } | tail -1
}

# One console command, bracketed by markers so the judge reads exactly its answer.
ask() {
    local label="$1"
    shift
    echo "say ARENA-BEGIN-${label}"
    echo "$*"
    sleep 2
    echo "say ARENA-END-${label}"
    sleep 1
}

ready() {
    wait_for_line 'For help, type' 420 || return 1
    wait_for_line 'match crash sweep:' 120 || return 1
    wait_for_line 'match arena (ready|refused)' 60 || return 1
}

boot() {
    # $1 name, $2 driver function, $3 extra JVM flags for the server
    local name="$1" driver="$2" flags="${3:-}"
    current_log="${report_dir}/arena-crash-recovery-${name}.log"
    : > "${current_log}"
    echo "==> boot ${name}" >&2
    set +e
    # shellcheck disable=SC2086
    "${driver}" | ./gradlew runServer --no-daemon --console=plain ${flags} 2>&1 | tee -a "${current_log}" > /dev/null
    local status="${PIPESTATUS[1]}"
    set -e
    printf 'EXIT_%s=%s\n' "${name}" "${status}" >> "${summary_file}"
}

hold_until_killed() {
    local waited=0
    while server_pid > /dev/null 2>&1 && [ "${waited}" -lt 600 ]; do
        sleep 1
        waited=$((waited + 1))
    done
}

status_field() {
    # $1 the python regex with one group, read from the last vcmatch status answer in the log
    python3 -I - "${current_log}" "$1" <<'PY'
import re, sys
text = open(sys.argv[1], encoding="utf-8", errors="replace").read()
found = re.findall(sys.argv[2], text)
print(found[-1] if found else "")
PY
}

world_bytes() {
    du -sb "${run_dir}/${level}" | cut -f1
}

# ---------------------------------------------------------------------------------------------------------------------
# crash
# ---------------------------------------------------------------------------------------------------------------------

drive_crash() {
    ready || { echo "stop"; return 0; }
    ask baseline "vcmatch status"
    echo "vcmatch start 1 300"
    wait_for_line 'match 1: COUNTDOWN -> LIVE' 400 || { echo "stop"; return 0; }
    ask live "vcmatch status"
    local tag x y z
    tag="$(status_field 'crew tag (voidcraft\.match\.[0-9a-f]+\.1)')"
    x="$(status_field 'Endeavour A1=ship#\d+[^\n]*, at (-?[0-9.]+) -?[0-9.]+ -?[0-9.]+')"
    y="$(status_field 'Endeavour A1=ship#\d+[^\n]*, at -?[0-9.]+ (-?[0-9.]+) -?[0-9.]+')"
    z="$(status_field 'Endeavour A1=ship#\d+[^\n]*, at -?[0-9.]+ -?[0-9.]+ (-?[0-9.]+)')"
    printf 'CREW_TAG=%s\nA1_AT=%s %s %s\n' "${tag}" "${x}" "${y}" "${z}" >> "${summary_file}"
    local sx sy sz
    sx="$(python3 -c "print(int(float('${x:-0}')))")"
    sy="$(python3 -c "print(int(float('${y:-0}')) + 12)")"
    sz="$(python3 -c "print(int(float('${z:-0}')))")"
    printf 'STANDS_AT=%s %s %s\n' "${sx}" "${sy}" "${sz}" >> "${summary_file}"
    for offset in 0 2; do
        echo "execute in voidcraft:space run summon minecraft:armor_stand $((sx + offset)) ${sy} ${sz} {NoGravity:1b,Tags:[\"voidcraft.match.crew\",\"${tag}\"]}"
    done
    echo "execute in voidcraft:space run summon minecraft:armor_stand $((sx + 4)) ${sy} ${sz} {NoGravity:1b,Tags:[\"arena.smoke.control\"]}"
    sleep 2
    ask crew "execute in voidcraft:space run execute if entity @e[tag=voidcraft.match.crew]"
    ask forced "execute in voidcraft:space run forceload query"
    echo "save-all flush"
    wait_for_line 'Saved the game' 120 || true
    sleep 2
    echo "say ARENA-KILL-NOW"
    sleep 1
    local pid
    pid="$(server_pid || true)"
    if [ -n "${pid}" ] && kill -KILL "${pid}" 2>/dev/null; then
        echo "KILLED_crash=1" >> "${summary_file}"
    fi
    hold_until_killed
}

# ---------------------------------------------------------------------------------------------------------------------
# recover, then ten matches
# ---------------------------------------------------------------------------------------------------------------------

drive_recover() {
    ready || { echo "stop"; return 0; }
    ask status "vcmatch status"
    ask forced_space "execute in voidcraft:space run forceload query"
    ask forced_overworld "forceload query"
    local stands sx sy sz
    stands="$(recorded STANDS_AT)"
    read -r sx sy sz <<< "${stands:-0 0 0}"
    # The stands' chunk, loaded by hand: its entities load, and the guard and the sweep have removed the tagged ones.
    echo "execute in voidcraft:space run forceload add ${sx} ${sz}"
    sleep 12
    ask crew_after "execute in voidcraft:space run execute if entity @e[tag=voidcraft.match.crew]"
    ask control_after "execute in voidcraft:space run execute if entity @e[tag=arena.smoke.control]"
    echo "execute in voidcraft:space run kill @e[tag=arena.smoke.control]"
    echo "execute in voidcraft:space run forceload remove ${sx} ${sz}"
    sleep 1
    echo "save-all flush"
    wait_for_line 'Saved the game' 120 || true
    sleep 2
    echo "say ARENA-SAVE-0-$(world_bytes)"
    local n
    for n in 1 2 3 4 5 6 7 8 9 10; do
        echo "vcmatch start 1 20"
        wait_for_line "match ${n}: RESETTING -> IDLE" 400 || break
        # Each deleted ship's saved shipyard is purged once none of its chunks is loaded (ADR-0124 D7): two a match,
        # and the two of the dead match the crash sweep deleted.
        local purge_wait=0
        while [ "$(count_lines 'purged the deleted ship.s saved shipyard')" -lt $((2 * n + 2)) ] \
                && [ "${purge_wait}" -lt 120 ]; do
            sleep 1
            purge_wait=$((purge_wait + 1))
        done
        echo "say ARENA-PURGED-${n}-$(count_lines 'purged the deleted ship.s saved shipyard')"
        sleep 1
        echo "save-all flush"
        local saves
        saves="$(count_lines 'Saved the game')"
        local waited=0
        while [ "$(count_lines 'Saved the game')" -le "${saves}" ] && [ "${waited}" -lt 120 ]; do
            sleep 1
            waited=$((waited + 1))
        done
        sleep 2
        echo "say ARENA-SAVE-${n}-$(world_bytes)"
    done
    ask final "vcmatch status"
    ask final_forced "execute in voidcraft:space run forceload query"
    echo "stop"
}

# ---------------------------------------------------------------------------------------------------------------------
# fly: bounds and the #294 re-run, with a real client connected
# ---------------------------------------------------------------------------------------------------------------------

start_client() {
    command -v Xvfb >/dev/null 2>&1 || { echo "CLIENT=no Xvfb" >> "${summary_file}"; return 1; }
    mkdir -p "${client_dir}"
    : > "${client_log}"
    Xvfb "${display}" -screen 0 854x480x24 -nolisten tcp > "${report_dir}/arena-crash-recovery-xvfb.log" 2>&1 &
    local xvfb_pid=$!
    sleep 2
    DISPLAY="${display}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${repository_root}/${client_dir} --width 854 --height 480 --username ${client_name} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        >> "${client_log}" 2>&1 < /dev/null &
    local pid=$!
    sleep 1
    printf 'CLIENT_GROUP=%s\nXVFB_PID=%s\n' "$(ps -o pgid= -p "${pid}" 2>/dev/null | tr -d ' ')" "${xvfb_pid}" \
        >> "${summary_file}"
}

pose_of() {
    # $1 ship id: asks inspect flight and prints the last "9 pose: at (x, y, z)" for it
    ask "pose-$1-$2" "voidcraftdev inspect flight $1"
}

drive_fly() {
    ready || { echo "stop"; return 0; }
    if [ "${ARENA_CLIENT:-0}" = 1 ]; then
        start_client || { echo "stop"; return 0; }
        wait_for_line "${client_name} joined the game" 600 || { echo "stop"; return 0; }
        sleep 5
        echo "gamemode spectator ${client_name}"
        echo "execute in voidcraft:space run tp ${client_name} ${arena_x} $((arena_y + 40)) ${arena_z}"
    fi
    echo "vcmatch start 1 300"
    wait_for_line 'match 1: COUNTDOWN -> LIVE' 400 || { echo "stop"; return 0; }
    [ "${ARENA_CLIENT:-0}" = 1 ] && echo "gamemode spectator ${client_name}"
    ask live "vcmatch status"
    local a1
    a1="$(status_field 'Side A Endeavour A1=ship#(\d+)')"
    printf 'FLY_A1=%s\n' "${a1}" >> "${summary_file}"
    # North, out through the volume's north face (z = 40,000 - 192), 120 m beyond it.
    echo "voidcraftdev helm ${a1} autopilot goto ${arena_x} ${arena_y} $((arena_z - 320))"
    local i
    for i in $(seq 1 24); do
        sleep 4
        ask "edge-${i}" "vcmatch status"
        if grep -q 'counted out after' "${current_log}"; then
            break
        fi
    done
    pose_of "${a1}" out
    sleep 2
    ask out_status "vcmatch status"
    wait_for_line 'match 1: LIVE -> ENDED' 120 || true
    wait_for_line 'match 1: RESETTING -> IDLE' 120 || true
    ask after_match "vcmatch status"

    # Issue #315's performance ask, on a match of its own (headless, ADR-0120 D4 rule 6 abandons a match 60 s after it
    # goes live, so it cannot share the flight's): the whole server tick and the chunks held while the alpha arena's
    # match is live and nobody flies, over 40 s.
    echo "vcmatch start 1 300"
    wait_for_line 'match 2: COUNTDOWN -> LIVE' 400 || true
    echo "voidcraftdev space stats reset"
    sleep 40
    ask live_stats "voidcraftdev space stats"
    ask live_forced "execute in voidcraft:space run forceload query"
    echo "vcmatch abort"
    wait_for_line 'match 2: RESETTING -> IDLE' 120 || true

    # Issue #294 re-run, in the overworld where it happened (gravity, terrain the physics must have loaded): a small
    # ship flown out of every chunk anything forced, held at rest by the Helm's All Stop, keeps moving when flown.
    local far_x=60000 far_z=60000
    [ "${ARENA_CLIENT:-0}" = 1 ] && echo "execute in minecraft:overworld run tp ${client_name} ${far_x} 40 $((far_z - 200))"
    echo "execute in minecraft:overworld run voidcraftdev ship spawn endeavour ${far_x} -60 ${far_z}"
    wait_for_line 'spawn [0-9]+ .*(built|BUILT|stands)' 400 || true
    sleep 5
    ask spawned "voidcraftdev ship spawned"
    local ship
    ship="$(status_field 'ship#(\d+)')"
    printf 'REST_SHIP=%s\n' "${ship}" >> "${summary_file}"
    pose_of "${ship}" built
    local alt
    alt="$(status_field '9 pose: at \(-?[0-9.]+, (-?[0-9.]+), -?[0-9.]+\)')"
    alt="$(python3 -c "print(int(float('${alt:-0}')) + 20)")"
    echo "voidcraftdev helm ${ship} autopilot goto ${far_x} ${alt} $((far_z - 400))"
    for i in $(seq 1 40); do
        sleep 4
        pose_of "${ship}" "out-${i}"
        if grep -qE 'lastRelease=(ARRIVED|arrived)|autopilot=OFF.*lastRelease=[A-Z]' "${current_log}"; then
            break
        fi
    done
    echo "voidcraftdev helm ${ship} stop"
    sleep 20
    ask forced_far "execute in minecraft:overworld run forceload query"
    pose_of "${ship}" rest-1
    sleep 5
    pose_of "${ship}" rest-2
    echo "voidcraftdev helm ${ship} forward"
    sleep 6
    pose_of "${ship}" move-1
    sleep 6
    pose_of "${ship}" move-2
    echo "voidcraftdev helm ${ship} stop"
    sleep 2
    echo "voidcraftdev ship despawn all"
    sleep 5
    echo "stop"
}

# ---------------------------------------------------------------------------------------------------------------------
# the boots
# ---------------------------------------------------------------------------------------------------------------------

if [[ ",${phases}," == *",crash,"* ]]; then
    boot crash drive_crash
fi
if [[ ",${phases}," == *",recover,"* ]]; then
    boot recover drive_recover
fi
if [[ ",${phases}," == *",fly,"* ]]; then
    boot fly drive_fly "-Dvoidcraft.devCommands=true -Dvoidcraft.match.arena.halfExtents=96,64,192"
    stop_client
fi

set +e
python3 -I scripts/arena-crash-recovery-judge.py "${report_dir}" "${summary_file}" "${phases}" \
    | tee -a "${summary_file}"
verdict="${PIPESTATUS[0]}"
set -e
exit "${verdict}"
