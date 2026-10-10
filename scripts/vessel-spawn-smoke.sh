#!/usr/bin/env bash
#
# Issue #414, live: a vessel declared in content with a spawn is built once, found again after a restart or a hard
# stop, never duplicated, and keeps what players do to it (ADR-0111). A real dedicated server, one real development
# client under Xvfb for the last leg. Like scripts/space-content-smoke.sh it decides: every assertion is PASS or FAIL
# and the exit status says which.
#
# Boots, in order, all on one world and one operator file that the script rewrites between them:
#   1  baseline   no vessel declared: `space vessels status` says so, and `space objects near` shows the site is clear;
#   2  build      voidcraft:cradle_skiff from voidcraft:survey_skiff is declared: the log says SPAWNING then STANDING
#                 with a ship number, the ship stands at the declared place, and the ledger file exists;
#   3  restart    the same file again: the same ship number, no SPAWNING or STANDING line (nothing was built), the
#                 ledger file byte for byte what it was;
#   4  modified   a hit takes blocks out of the hull;
#   5  restart    the hull has exactly the blocks it had after the hit, and nothing was rebuilt;
#   6  kill       a second vessel is declared and the server is killed with `kill -KILL` the moment its SPAWNING line
#                 is in the log;
#   7  recovery   exactly one ship carries the second vessel's label and the ledger says STANDING for it; the first
#                 vessel is untouched; the log says whether the unfinished ship was adopted or the vessel built again;
#                 then, with no `save-all` and no `stop`, the process is killed with `kill -KILL` the moment the status
#                 answer is out: a second hard stop with the second ship made since the identity mapping was written;
#   8  keys       after that second hard stop both vessels have the ship numbers they had before it;
#   9  malformed  a declaration of an unknown template, one outside the slab, one on top of the first vessel, one whose
#                 template names a block the game does not have, and a template file with a duplicate key: each is
#                 refused by name, the server is up, and the good vessels are untouched;
#   10 client     a real client looks at the hull, is put aboard it (the despawn is refused), leaves, and the despawn
#                 succeeds: the ledger says REMOVED and the framebuffer no longer holds the hull; a restart builds
#                 nothing.
#
# What it does NOT show: frame times (Xvfb with a software rasteriser), a hull above the patrol class, or the despawn
# of a ship whose label an operator changed (that is a unit test).
#
# Usage: scripts/vessel-spawn-smoke.sh
#   VESSEL_SMOKE_DISPLAY    X display for the client (default :100)
#   VESSEL_SMOKE_EVIDENCE   1 to copy the screenshots and the summary into verification/issue-414-vessel-spawning/phase-b
#   VESSEL_SMOKE_PHASES     which boots to run, a subset of "1 2 3 4 5 6 7 8 9 10" in order (default: all); a run that
#                           does not start at 1 continues the world the last run left
#   VESSEL_SMOKE_KILL_DELAY seconds between the second vessel's SPAWNING line and the kill (default 0.15)
# Exit:  0 only when every assertion passes.
set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
summary_file="${report_dir}/vessel-spawn-smoke.txt"
evidence_dir="verification/issue-414-vessel-spawning/phase-b"
run_dir="run"
level_name="voidcraft-vessel-smoke"
world_dir="${run_dir}/${level_name}"
content_dir="${world_dir}/voidcraft"
client_dir="${run_dir}/vessel-smoke-witness"
control_file="${client_dir}/content-witness-control.txt"
client_log="${report_dir}/vessel-spawn-smoke-client-output.log"
player="VesselWitness"
display_number="${VESSEL_SMOKE_DISPLAY:-:100}"
phases="${VESSEL_SMOKE_PHASES:-1 2 3 4 5 6 7 8 9 10}"
witness_source="verification/issue-38-space-content/SpaceContentWitness.java.txt"
witness_destination="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/SpaceContentWitness.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

# The first vessel's place (plate centre), a clear stretch of the Cradle Field; the second 300 m along x.
site_x=150000; site_y=128; site_z=900
second_x=150300

mkdir -p "${report_dir}" "${run_dir}" "${client_dir}"
case " ${phases} " in
    *" 1 "*) rm -rf "${world_dir}" ;;   # only the first boot starts a world: later phases continue the one that is there
esac
rm -rf "${run_dir}/crash-reports" "${client_dir}/screenshots"
case " ${phases} " in
    # A whole run reads only what it wrote: a previous run's logs and ledgers are not left for the oracle to find.
    *" 1 "*) rm -f "${report_dir}"/vessel-spawn-smoke-*.log "${report_dir}"/vessel-ledger-*.dat ;;
esac
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${summary_file}"
: > "${client_log}"
: > "${control_file}"

backup_dir="$(mktemp -d)"
client_group=""
xvfb_pid=""

# The client is started by the server boot's driver, a subshell, so what it started is recorded in the summary file,
# the one place the driver and this shell both see (a variable set there is gone when the pipeline ends).
recorded() {
    { grep -E "^$1=" "${summary_file}" 2>/dev/null || true; } | tail -1 | cut -d= -f2-
}

stop_client() {
    local group xvfb
    group="$(recorded CLIENT_GROUP)"
    xvfb="$(recorded XVFB_PID)"
    # A group of 0 or one's own would be this script's: never signal either.
    if [ -n "${group}" ] && [ "${group}" != "0" ] && [ "${group}" != "$(ps -o pgid= -p $$ | tr -d ' ')" ]; then
        kill -TERM "-${group}" 2>/dev/null || true
        sleep 2
        kill -KILL "-${group}" 2>/dev/null || true
    fi
    if [ -n "${xvfb}" ]; then
        kill "${xvfb}" 2>/dev/null || true
    fi
    # What was stopped is not signalled again by a later call (a recorded pid minutes old may belong to someone else).
    sed -i '/^CLIENT_GROUP=/d;/^XVFB_PID=/d' "${summary_file}" 2>/dev/null || true
}

witness_installed=0

restore() {
    set +e
    stop_client
    # A watcher still waiting to kill a server, and a server still running, are this run's: neither outlives it.
    local watcher_pid server
    watcher_pid="$(recorded WATCHER_PID)"
    [ -n "${watcher_pid}" ] && kill "${watcher_pid}" 2>/dev/null
    server="$(server_pid || true)"
    [ -n "${server}" ] && kill -KILL "${server}" 2>/dev/null
    # The witness is put back only if this run put it there: a harness another run installed is not ours to remove.
    if [ "${witness_installed}" = 1 ]; then
        rm -f "${witness_destination}"
        [ -f "${backup_dir}/client-bootstrap" ] && cp "${backup_dir}/client-bootstrap" "${client_bootstrap}"
    fi
    rm -rf "${backup_dir}"
}
trap restore EXIT

server_port="$(python3 -I - <<'PY'
import socket
with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    print(probe.getsockname()[1])
PY
)"

cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level_name}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=6
simulation-distance=6
max-players=2
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

current_log=""

wants() {
    for phase in ${phases}; do
        [ "${phase}" = "$1" ] && return 0
    done
    return 1
}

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

wait_for_client_line() {
    local pattern="$1" timeout_seconds="$2" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if grep -qE -- "${pattern}" "${client_log}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

# Ask the console a question and bracket the answer, so it can be cut out of the log afterwards.
ask() {
    local label="$1"
    shift
    echo "say VESSEL-BEGIN-${label}"
    echo "$*"
    echo "say VESSEL-END-${label}"
    wait_for_line "VESSEL-END-${label}" 60 || true
}

status_serial=0
# Poll `space vessels status` until a line matches, so a build is waited for by what the server says and not by a
# guessed number of seconds.
await_status() {
    local pattern="$1" timeout_seconds="$2" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        status_serial=$((status_serial + 1))
        ask "poll${status_serial}" "voidcraftdev space vessels status"
        if python3 -I - "${current_log}" "poll${status_serial}" "${pattern}" <<'PY'
import re, sys
log, label, pattern = sys.argv[1:4]
text = open(log, encoding="utf-8", errors="replace").read()
match = re.search(r"VESSEL-BEGIN-" + re.escape(label) + r"(.*?)VESSEL-END-" + re.escape(label), text, re.S)
raise SystemExit(0 if match and re.search(pattern, match.group(1)) else 1)
PY
        then
            return 0
        fi
        sleep 3
        waited=$((waited + 4))
    done
    return 1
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

operator_file() {
    # $1: the vessels array body, $2: extra top-level members (may be empty)
    mkdir -p "${content_dir}"
    printf '{"schema": 1, "vessels": [%s]%s}\n' "$1" "$2" > "${content_dir}/space-content.json"
}

skiff() {
    # $1 id, $2 x, $3 z, $4 facing, $5 revision, $6 template (default the worked example), $7 y (default the site's)
    printf '{"id": "voidcraft:%s", "spawn": {"template": "%s", "at": [%s, %s, %s], "facing": "%s", "revision": %s}}' \
        "$1" "${6:-voidcraft:survey_skiff}" "$2" "${7:-${site_y}}" "$3" "$4" "$5"
}

boot() {
    # $1 name, $2 driver function. Runs one server to its end and records the exit status.
    local name="$1" driver="$2"
    current_log="${report_dir}/vessel-spawn-smoke-${name}.log"
    : > "${current_log}"
    echo "==> boot ${name}" >&2
    set +e
    "${driver}" | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true 2>&1 \
        | tee -a "${current_log}"
    local status="${PIPESTATUS[1]}"
    set -e
    printf 'EXIT_%s=%s\n' "${name}" "${status}" >> "${summary_file}"
    cp "${content_dir}/space-vessels.dat" "${report_dir}/vessel-ledger-${name}.dat" 2>/dev/null || true
}

ready() {
    wait_for_line 'For help, type' 420 || return 1
    wait_for_line 'Voidcraft space content: types=' 60 || return 1
}

# Kill the server process the moment a log line appears, from a background watcher. $1 names the kill in the summary
# (KILLED_<name>=<pattern> only when a process was really killed), $2 is the log pattern, $3 the delay in seconds after
# it. The watcher has a deadline of 400 s: past it the server is killed anyway and the summary says so
# (KILL_TIMEOUT_<name>), so a boot that never gets to the line cannot hang the run.
kill_when() {
    local name="$1" pattern="$2" delay="$3"
    (
        waited=0
        until grep -qE -- "${pattern}" "${current_log}" 2>/dev/null; do
            sleep 0.1
            waited=$((waited + 1))
            if [ "${waited}" -ge 4000 ]; then
                echo "KILL_TIMEOUT_${name}=${pattern}" >> "${summary_file}"
                break
            fi
        done
        sleep "${delay}"
        pid="$(server_pid || true)"
        if [ -n "${pid}" ] && kill -KILL "${pid}" 2>/dev/null; then
            echo "KILLED_${name}=${pattern}" >> "${summary_file}"
        fi
    ) &
    watcher=$!
    echo "WATCHER_PID=${watcher}" >> "${summary_file}"
}

ledger_sha() {
    sha256sum "${content_dir}/space-vessels.dat" 2>/dev/null | cut -d' ' -f1 || true
}

# ---------------------------------------------------------------------------------------------------------------------
# The boots
# ---------------------------------------------------------------------------------------------------------------------

drive_baseline() {
    ready || { echo "stop"; return 0; }
    ask status "voidcraftdev space vessels status"
    ask near "execute in voidcraft:space positioned ${site_x} ${site_y} ${site_z} run voidcraftdev space objects near 200 50"
    echo "stop"
}

drive_build() {
    ready || { echo "stop"; return 0; }
    await_status 'cradle_skiff r1 STANDING ship#[0-9]+' 150 || { echo "stop"; return 0; }
    ask ships "voidcraftdev ship list"
    ask status "voidcraftdev space vessels status"
    echo "stop"
}

drive_restart() {
    ready || { echo "stop"; return 0; }
    await_status 'cradle_skiff r1 STANDING ship#[0-9]+' 150 || { echo "stop"; return 0; }
    sleep 10
    ask ships "voidcraftdev ship list"
    ask status "voidcraftdev space vessels status"
    echo "stop"
}

drive_modify() {
    ready || { echo "stop"; return 0; }
    await_status 'cradle_skiff r1 STANDING ship#[0-9]+' 150 || { echo "stop"; return 0; }
    ask before "voidcraftdev space vessels status"
    local ship
    ship="$(python3 -I - "${current_log}" <<'PY'
import re, sys
text = open(sys.argv[1], encoding="utf-8", errors="replace").read()
m = re.search(r"VESSEL-BEGIN-before(.*?)VESSEL-END-before", text, re.S)
n = re.search(r"cradle_skiff r1 STANDING ship#(\d+)", m.group(1)) if m else None
print(n.group(1) if n else "")
PY
)"
    # Hits on the hull's roof and flank, hard enough to take blocks out.
    for offset in 0 1 -1; do
        echo "voidcraftdev damage inject ${ship} $((site_x + offset)).5 $((site_y + 5)).5 $((site_z)).5 30000"
        sleep 1
    done
    sleep 8
    ask after "voidcraftdev space vessels status"
    echo "stop"
}

# Held open until the watcher kills the server: a pipeline waits for its writer as well as the server.
hold_until_killed() {
    local waited=0
    while server_pid > /dev/null 2>&1 && [ "${waited}" -lt 600 ]; do
        sleep 1
        waited=$((waited + 1))
    done
}

drive_second_vessel_killed() {
    ready || { echo "stop"; return 0; }
    hold_until_killed
}

drive_recover() {
    ready || { echo "stop"; return 0; }
    await_status 'cradle_skiff_b r1 STANDING ship#[0-9]+' 200 || { echo "stop"; return 0; }
    ask ships "voidcraftdev ship list"
    ask status "voidcraftdev space vessels status"
    # No `stop` and no `save-all`: the watcher kills the process the moment the status answer is out, a second hard stop
    # with the second ship made since the last write of the identity mapping.
    hold_until_killed
}

drive_after_second_kill() {
    ready || { echo "stop"; return 0; }
    await_status 'cradle_skiff_b r1 STANDING ship#[0-9]+' 150 || { echo "stop"; return 0; }
    ask ships "voidcraftdev ship list"
    ask status "voidcraftdev space vessels status"
    echo "stop"
}

drive_malformed() {
    ready || { echo "stop"; return 0; }
    await_status 'cradle_skiff r1 STANDING ship#[0-9]+' 150 || { echo "stop"; return 0; }
    ask before "voidcraftdev space vessels status"
    ask reload "voidcraftdev space content reload"
    sleep 3
    ask after "voidcraftdev space vessels status"
    echo "stop"
}

# ---------------------------------------------------------------------------------------------------------------------
# The client leg
# ---------------------------------------------------------------------------------------------------------------------

install_witness() {
    if [ -e "${witness_destination}" ] || grep -q "SpaceContentWitness.register()" "${client_bootstrap}"; then
        echo "FAIL: a previous space-content witness harness is still installed; restore it first" >&2
        exit 2
    fi
    cp "${client_bootstrap}" "${backup_dir}/client-bootstrap"
    cp "${witness_source}" "${witness_destination}"
    witness_installed=1
    python3 -I - "${client_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
text = open(path, encoding="utf-8").read()
needle = "public void onInitializeClient() {"
if text.count(needle) != 1:
    raise SystemExit("client bootstrap initializer signature was not unique")
open(path, "w", encoding="utf-8").write(text.replace(needle, needle + "\n        SpaceContentWitness.register();", 1))
PY
}

start_client() {
    command -v Xvfb >/dev/null 2>&1 || { echo "FAIL: Xvfb is required for the client leg" >&2; return 1; }
    echo "==> starting the real client on ${display_number}" >&2
    Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${report_dir}/vessel-spawn-smoke-xvfb.log" 2>&1 &
    xvfb_pid=$!
    sleep 2
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${repository_root}/${client_dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${client_log}" 2>&1 < /dev/null &
    local client_pid=$!
    sleep 1
    client_group="$(ps -o pgid= -p "${client_pid}" 2>/dev/null | tr -d ' ' || true)"
    printf 'CLIENT_GROUP=%s\nXVFB_PID=%s\n' "${client_group}" "${xvfb_pid}" >> "${summary_file}"
}

witness_sequence=0
witness() {
    witness_sequence=$((witness_sequence + 1))
    printf '%s %s\n' "${witness_sequence}" "$*" >> "${control_file}"
    wait_for_client_line "CONTENT-WITNESS ${witness_sequence} " 90
}

drive_client() {
    ready || { echo "stop"; return 0; }
    await_status 'cradle_skiff r1 STANDING ship#[0-9]+' 150 || { echo "stop"; return 0; }
    start_client || { echo "stop"; return 0; }
    wait_for_client_line 'CONTENT-WITNESS JOINED' 480 || { echo "stop"; return 0; }
    echo "gamemode spectator ${player}"
    sleep 2
    witness hidegui on || true
    # 40 m off the stern, facing the hull's centre, level with it.
    echo "execute in voidcraft:space run tp ${player} $((site_x + 40)).5 ${site_y}.5 ${site_z}.5 facing ${site_x}.5 ${site_y}.5 ${site_z}.5"
    sleep 12
    witness pixels with-1 || true
    witness pixels with-2 || true
    witness shot with-hull || true
    # Aboard: on the plate, so the server's membership rule holds the player to the ship.
    echo "execute in voidcraft:space run tp ${player} ${site_x}.5 $((site_y + 3)).5 ${site_z}.5"
    sleep 4
    ask occupied "voidcraftdev space vessels despawn voidcraft:cradle_skiff"
    echo "execute in voidcraft:space run tp ${player} $((site_x + 40)).5 ${site_y}.5 ${site_z}.5 facing ${site_x}.5 ${site_y}.5 ${site_z}.5"
    sleep 6
    ask despawn "voidcraftdev space vessels despawn voidcraft:cradle_skiff"
    sleep 12
    witness pixels without-1 || true
    witness pixels without-2 || true
    witness shot without-hull || true
    ask after "voidcraftdev space vessels status"
    echo "stop"
}

drive_after_despawn() {
    ready || { echo "stop"; return 0; }
    sleep 60
    ask status "voidcraftdev space vessels status"
    echo "stop"
}

# ---------------------------------------------------------------------------------------------------------------------
# Run
# ---------------------------------------------------------------------------------------------------------------------

if wants 1; then
    operator_file "" ""
    boot baseline drive_baseline
fi

if wants 2; then
    operator_file "$(skiff cradle_skiff "${site_x}" "${site_z}" west 1)" ""
    boot build drive_build
    printf 'LEDGER_AFTER_BUILD=%s\n' "$(ledger_sha)" >> "${summary_file}"
fi

if wants 3; then
    boot restart drive_restart
    printf 'LEDGER_AFTER_RESTART=%s\n' "$(ledger_sha)" >> "${summary_file}"
fi

if wants 4; then
    boot modify drive_modify
fi

if wants 5; then
    boot restart-modified drive_restart
    printf 'LEDGER_AFTER_MODIFIED_RESTART=%s\n' "$(ledger_sha)" >> "${summary_file}"
fi

if wants 6; then
    operator_file "$(skiff cradle_skiff "${site_x}" "${site_z}" west 1), $(skiff cradle_skiff_b "${second_x}" "${site_z}" south 1)" ""
    current_log="${report_dir}/vessel-spawn-smoke-kill.log"
    : > "${current_log}"
    kill_when kill 'vessel voidcraft:cradle_skiff_b r1 SPAWNING' "${VESSEL_SMOKE_KILL_DELAY:-0.15}"
    boot kill drive_second_vessel_killed
    wait "${watcher}" 2>/dev/null || true
    sleep 3
fi

if wants 7; then
    current_log="${report_dir}/vessel-spawn-smoke-recover.log"
    : > "${current_log}"
    kill_when recover 'VESSEL-END-status' 1
    boot recover drive_recover
    wait "${watcher}" 2>/dev/null || true
    sleep 3
fi

if wants 8; then
    boot after-second-kill drive_after_second_kill
fi

if wants 9; then
    # The two good vessels, and five that must each be refused by name: a template that is not there, a template that names
    # a block the game does not have, a template file with a duplicate key, a hull outside the slab, and a hull on top of
    # the first vessel.
    bad="$(skiff cradle_skiff "${site_x}" "${site_z}" west 1), $(skiff cradle_skiff_b "${second_x}" "${site_z}" south 1)"
    bad="${bad}, $(skiff no_such "$((site_x + 600))" "${site_z}" north 1 voidcraft:no_such_template)"
    bad="${bad}, $(skiff ghost_block "$((site_x + 700))" "${site_z}" north 1 voidcraft:ghost_hull)"
    bad="${bad}, $(skiff dup_key "$((site_x + 800))" "${site_z}" north 1 voidcraft:dup_hull)"
    bad="${bad}, $(skiff in_the_slab "$((site_x + 900))" "${site_z}" north 1 voidcraft:survey_skiff 5000)"
    bad="${bad}, $(skiff on_top "${site_x}" "${site_z}" west 1)"
    operator_file "${bad}" ""
    mkdir -p "${content_dir}/vessels/voidcraft"
    printf '%s' '{"schema":1,"id":"voidcraft:ghost_hull","palette":{"a":{"block":"nonexistent:block"}},"ops":[{"op":"set","at":[0,1,0],"with":"a"}]}' \
        > "${content_dir}/vessels/voidcraft/ghost_hull.json"
    printf '%s' '{"schema":1,"schema":1,"id":"voidcraft:dup_hull","palette":{"a":{"block":"minecraft:stone"}},"ops":[{"op":"set","at":[0,1,0],"with":"a"}]}' \
        > "${content_dir}/vessels/voidcraft/dup_hull.json"
    boot malformed drive_malformed
fi

if wants 10; then
    install_witness
    operator_file "$(skiff cradle_skiff "${site_x}" "${site_z}" west 1)" ""
    boot client drive_client
    stop_client
    sleep 3
    boot after-despawn drive_after_despawn
fi

echo "==> judging the evidence" >&2
python3 -I scripts/vessel-spawn-oracle.py "${report_dir}" "${summary_file}" "${client_log}" "${client_dir}" \
    "${phases}" "${site_x}" "${site_y}" "${site_z}" | tee -a "${summary_file}"
verdict="${PIPESTATUS[0]}"

if [ "${VESSEL_SMOKE_EVIDENCE:-0}" = "1" ]; then
    mkdir -p "${evidence_dir}/screenshots"
    cp "${client_dir}"/screenshots/*.png "${evidence_dir}/screenshots/" 2>/dev/null || true
    sed -E 's/[[:space:]]+$//' "${summary_file}" > "${evidence_dir}/summary.txt"
    for log in "${report_dir}"/vessel-spawn-smoke-*.log; do
        case "${log}" in *-xvfb.log|*-client-output.log) continue ;; esac
        grep -E 'vessel |Voidcraft vessel|space vessels|SPAWNING|STANDING|REMOVED|VESSEL-|ship#|DRIFTED|content refused|test ship assembled|adopting' "${log}" \
            | sed -E 's/[[:space:]]+$//' > "${evidence_dir}/$(basename "${log}")" || true
    done
fi

exit "${verdict}"
