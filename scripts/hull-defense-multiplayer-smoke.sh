#!/usr/bin/env bash
#
# ADR-0148's (Issue #548) live check of who sees a camouflaged or cloaked ship, with TWO real development clients
# under Xvfb on one dedicated server. A spawned USS Strake in voidcraft:space; player A (HDAboard) stands on her
# bridge, player B (HDOutside) watches her from 50 m off her quarter. The server's console drives her stealth with
# `/voidcraftdev defense`; each client's temporary witness (verification/hull-defense/HullDefenseMpWitness.java.txt,
# copied in for the run and removed afterwards) logs how that client draws her every frame and once a second, which
# events it was sent, and takes the frames and positions the script asks for. scripts/hull-defense-multiplayer-judge.py
# then decides each assertion, PASS or FAIL, from both clients' logs, the server's `inspect defense` replies and the
# frames:
#
#   - before stealth both draw her; under camouflage B draws a moving ghost and A her real interior; under the cloak B
#     draws nothing of her (her hull's pixels are the background's) and keeps A's body out of the frame, while A's
#     bridge is unchanged;
#   - A walks bridge -> airlock -> outside (A loses her at the hatch) -> bridge (A has her again); B goes to her side,
#     into her bounding box in open air (never sees her), then through her airlock to her bridge (aboard, sees her);
#   - B quits while she is cloaked and joins again 25 m from her: the first frame in which B's client holds her is
#     already HIDDEN, so the stealth list reached B before Valkyrien Skies' ship create did;
#   - a breaching hit while she is cloaked: A is told the breach field, B is told no field and no event but the
#     cloaked-hit ripple;
#   - the decloak: both draw her again;
#   - the payload bytes the server sent on every hull-field channel, per client per second;
#   - a second boot of the same world: the hull-field file written at shutdown is read back intact (a developer-spawned
#     ship is given back when the server stops, so restoring her own state is decided in process instead).
#
# Usage: scripts/hull-defense-multiplayer-smoke.sh
#   HDMP_TAG                a name for this run's reports (default "run")
#   HDMP_DISPLAY_A / _B     X displays (default :89 and :88)
#   HDMP_MODS_B             a directory of extra mod jars (Sodium, Iris) for client B only, put in its own game
#                           directory's mods/ for the run (client A stays vanilla)
#   HDMP_RENDERER_B         a label for client B's renderer, recorded in the report (default vanilla)
# Reports go to build/reports/runtime/hull-defense-mp-<tag>/, frames to its screenshots/ directory.
# Run nothing else under Gradle meanwhile: the witness is compiled into the shared build outputs.
# Exit: 0 only when the judge passes every assertion.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

tag="${HDMP_TAG:-run}"
report_dir="build/reports/runtime/hull-defense-mp-${tag}"
run_dir="run"
world="voidcraft-hull-defense-mp"
display_a="${HDMP_DISPLAY_A:-:89}"
display_b="${HDMP_DISPLAY_B:-:88}"
mods_b="${HDMP_MODS_B:-}"
renderer_b="${HDMP_RENDERER_B:-vanilla}"
witness_src="verification/hull-defense/HullDefenseMpWitness.java.txt"
witness_dst="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/defense/HullDefenseMpWitness.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
name_a="HDAboard"
name_b="HDOutside"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${witness_dst}" ] && { echo "FAIL: ${witness_dst} already exists; a previous run was not cleaned up" >&2; exit 2; }

mkdir -p "${report_dir}/screenshots" "${run_dir}"
rm -f "${report_dir}"/screenshots/*.png
printf 'eula=true\n' > "${run_dir}/eula.txt"
summary_file="${report_dir}/processes.txt"
server_log="${report_dir}/server.log"
restart_log="${report_dir}/server-restart.log"
client_log_a="${report_dir}/client-a.log"
client_log_b="${report_dir}/client-b.log"
: > "${summary_file}"; : > "${server_log}"; : > "${restart_log}"; : > "${client_log_a}"; : > "${client_log_b}"
echo "RENDERER_B=${renderer_b}" >> "${summary_file}"
cp "${client_bootstrap}" "${report_dir}/VoidcraftClientBootstrap.java.before"

installed=0
added_mods=()
restore() {
    set +e
    local who group xvfb
    for who in a b; do
        group="$(grep -E "^CLIENT_GROUP_${who}=" "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
        xvfb="$(grep -E "^XVFB_PID_${who}=" "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
        [ -n "${group}" ] && kill -TERM "-${group}" 2>/dev/null
        [ -n "${xvfb}" ] && kill "${xvfb}" 2>/dev/null
    done
    if [ "${installed}" = 1 ]; then
        rm -f "${witness_dst}"
        cp "${report_dir}/VoidcraftClientBootstrap.java.before" "${client_bootstrap}"
    fi
    for jar in "${added_mods[@]}"; do rm -f "${run_dir}/hdmp-b/mods/${jar}"; done
}
trap restore EXIT

cp "${witness_src}" "${witness_dst}"
installed=1
python3 -I - "${client_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
needle = "public void onInitializeClient() {"
text = open(path, encoding="utf-8").read()
if text.count(needle) != 1:
    raise SystemExit("initializer signature was not unique in " + path)
open(path, "w", encoding="utf-8").write(text.replace(
    needle, needle + "\n        dev.voidcraft.adapter.fabric.client.defense.HullDefenseMpWitness.register();", 1))
PY

for who in a b; do
    mkdir -p "${run_dir}/hdmp-${who}/mods"
    rm -rf "${run_dir:?}/hdmp-${who}/screenshots"
    : > "${run_dir}/hdmp-${who}/hdmp-requests.txt"
done
if [ -n "${mods_b}" ]; then
    for jar in "${mods_b}"/*.jar; do
        [ -e "${jar}" ] || continue
        cp "${jar}" "${run_dir}/hdmp-b/mods/"
        added_mods+=("$(basename "${jar}")")
    done
fi

# Compile once with the witness in, so the Gradle runs below find everything up to date.
./gradlew classes clientClasses --no-daemon --console=plain -q

port="$(python3 -I -c 'import socket
s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1]); s.close()')"
cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${world}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=10
simulation-distance=8
max-players=4
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
spawn-protection=0
server-ip=127.0.0.1
server-port=${port}
PROPERTIES
rm -rf "${run_dir:?}/${world}"

wait_for() {
    # wait_for <file> <pattern> <seconds> [offset-lines]
    local file="$1" pattern="$2" timeout_seconds="$3" offset="${4:-0}" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if tail -n "+$((offset + 1))" "${file}" | grep -qE -- "${pattern}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    echo "WAIT-TIMEOUT ${pattern}" >> "${summary_file}"
    return 1
}

client_log_of() { if [ "$1" = a ]; then echo "${client_log_a}"; else echo "${client_log_b}"; fi; }
display_of() { if [ "$1" = a ]; then echo "${display_a}"; else echo "${display_b}"; fi; }
name_of() { if [ "$1" = a ]; then echo "${name_a}"; else echo "${name_b}"; fi; }

start_client() {
    local who="$1" display log name offset client_offset
    display="$(display_of "${who}")"; log="$(client_log_of "${who}")"; name="$(name_of "${who}")"
    offset="$(wc -l < "${server_log}")"
    Xvfb "${display}" -screen 0 1280x720x24 -nolisten tcp > "${report_dir}/xvfb-${who}.log" 2>&1 &
    local xvfb_pid=$!
    sleep 2
    echo "CLIENT-START ${who} $(date +%s)" >> "${log}"
    client_offset="$(wc -l < "${log}")"
    # ADR-0126's moving cube planets and motes are off, so two frames of one view differ only by what this mod draws.
    DISPLAY="${display}" setsid ./gradlew runClient --no-daemon --console=plain -Dvoidcraft.space.cubeBodies=off \
        -Dvoidcraft.space.motes=off \
        --args="--gameDir ${repository_root}/${run_dir}/hdmp-${who} --width 1280 --height 720 --username ${name} --quickPlayMultiplayer 127.0.0.1:${port}" \
        >> "${log}" 2>&1 < /dev/null &
    local pid=$!
    sleep 1
    printf 'CLIENT_GROUP_%s=%s\nXVFB_PID_%s=%s\n' "${who}" "$(ps -o pgid= -p "${pid}" | tr -d ' ')" "${who}" "${xvfb_pid}" \
        >> "${summary_file}"
    wait_for "${server_log}" "${name} joined the game" 600 "${offset}" || return 1
    wait_for "${log}" "HDMP harness installed" 60 "${client_offset}" || true
}

stop_client() {
    local who="$1" group xvfb
    group="$(grep -E "^CLIENT_GROUP_${who}=" "${summary_file}" | tail -1 | cut -d= -f2-)"
    xvfb="$(grep -E "^XVFB_PID_${who}=" "${summary_file}" | tail -1 | cut -d= -f2-)"
    [ -n "${group}" ] && kill -TERM "-${group}" 2>/dev/null || true
    [ -n "${xvfb}" ] && kill "${xvfb}" 2>/dev/null || true
    sleep 6
}

sequence=0
# ask <a|b> <verb> [arguments]: one request to one client's witness, waited for until that client picked it up.
ask() {
    local who="$1"; shift
    local log offset
    log="$(client_log_of "${who}")"
    offset="$(wc -l < "${log}")"
    sequence=$((sequence + 1))
    printf '%s %s\n' "${sequence}" "$*" >> "${run_dir}/hdmp-${who}/hdmp-requests.txt"
    wait_for "${log}" "HDMP-REQUEST player=$(name_of "${who}") ${sequence} " 60 "${offset}" || true
}

# shot <a|b> <label>: a frame from that client, waited for until it is saved.
shot() {
    local log offset
    log="$(client_log_of "$1")"
    offset="$(wc -l < "${log}")"
    ask "$1" shot "$2"
    wait_for "${log}" "HDMP-SHOT label=$2 " 60 "${offset}" || true
}

mark() { echo "say HDMP-$1"; sleep 1; }
inspect() { echo "voidcraftdev inspect defense ${ship}"; sleep 2; }

# Ship-local positions (from her plate centre; docs/uss-strake.md): her bridge, her airlock's chamber, just outside
# its outer door, a point off her starboard side, a point inside her bounding box in open air, and B's vantage.
BRIDGE="0.5 2.0 26.5 0.5 3.5 40"
AIRLOCK="-8.5 2.0 18.5 -14 2.5 18.5"
HATCH_OUT="-13.5 2.0 18.5 0 3 18.5"
SIDE="-24 4 8 0 4 8"
OPEN_AIR="-17 12 -40 0 6 -40"
VANTAGE="-46 22 40 0 6 2"

drive() {
    wait_for "${server_log}" 'For help, type' 600 || { echo "stop"; return 0; }
    start_client a || { echo "stop"; return 0; }
    echo "op ${name_a}"
    echo "gamerule doDaylightCycle false"
    echo "time set 1000"
    echo "gamemode creative ${name_a}"
    echo "execute as ${name_a} run voidcraftdev space go"
    sleep 6
    start_client b || { echo "stop"; return 0; }
    echo "op ${name_b}"
    echo "gamemode creative ${name_b}"
    echo "tp ${name_b} ${name_a}"
    sleep 8
    mark "PHASE spawn"
    local offset
    offset="$(wc -l < "${server_log}")"
    echo "execute as ${name_a} at @s run voidcraftdev ship spawn strake"
    wait_for "${server_log}" "Strake spawned as ship#[0-9]+" 600 "${offset}" || { echo "stop"; return 0; }
    # The developer commands take the ship's number alone.
    ship="$(tail -n "+$((offset + 1))" "${server_log}" | grep -oE 'Strake spawned as ship#[0-9]+' | head -1 \
        | grep -oE '[0-9]+$')"
    echo "SHIP=${ship}" >> "${summary_file}"
    # Her hull scan, power and shields settle; both clients find her.
    sleep 20
    ask a find
    ask b find
    wait_for "${client_log_a}" "HDMP-SHIP player=${name_a} id=" 60 || true
    wait_for "${client_log_b}" "HDMP-SHIP player=${name_b} id=" 60 || true
    ask a local ${BRIDGE}
    ask b gamemode spectator
    ask b camera ${VANTAGE}
    sleep 6
    mark "PHASE before"
    inspect
    shot a before
    shot b before

    mark "PHASE camouflage"
    echo "voidcraftdev defense ${ship} stealth camouflage"
    sleep 9
    inspect
    shot b camouflage-1
    shot b camouflage-2
    shot a camouflage
    echo "voidcraftdev defense ${ship} stealth off"
    # Disengaging (40 ticks) and recovery (100 ticks).
    sleep 10

    mark "PHASE cloak"
    echo "voidcraftdev defense ${ship} stealth cloak"
    sleep 9
    echo "BYTES_START_LINE=$(wc -l < "${server_log}")" >> "${summary_file}"
    inspect
    ask b camera ${VANTAGE}
    sleep 3
    ask b remember vantage
    shot b cloak
    shot a cloak

    mark "PHASE walk-out"
    ask a local ${AIRLOCK}
    sleep 3
    inspect
    shot a airlock
    ask a gamemode spectator
    ask a local ${HATCH_OUT}
    sleep 3
    inspect
    shot a outside
    ask a gamemode creative
    ask a local ${BRIDGE}
    sleep 3
    inspect
    shot a back-aboard

    mark "PHASE outsider"
    ask b camera ${SIDE}
    sleep 3
    inspect
    shot b side
    ask b camera ${OPEN_AIR}
    sleep 3
    inspect
    shot b open-air
    ask b gamemode creative
    ask b local ${AIRLOCK}
    sleep 3
    ask b local ${BRIDGE}
    sleep 3
    inspect
    shot b aboard
    ask b gamemode spectator
    # The same world camera as the first cloaked frame, so the two can be compared.
    ask b recall vantage
    sleep 4
    inspect
    shot b cloak-again

    mark "PHASE late-join"
    # B quits while she is cloaked and joins again 25 m from her.
    ask b camera -30 10 30 0 6 10
    sleep 3
    stop_client b
    # A new client starts its witness from nothing: it must not replay the requests the first one ran.
    : > "${run_dir}/hdmp-b/hdmp-requests.txt"
    sleep 4
    start_client b || { echo "stop"; return 0; }
    sleep 12
    ask b find
    shot b late-join

    mark "PHASE breach"
    echo "BREACH_LINE=$(wc -l < "${server_log}")" >> "${summary_file}"
    echo "voidcraftdev defense ${ship} strike starboard 2400 0"
    sleep 1
    echo "voidcraftdev defense ${ship} strike starboard 2400 3"
    sleep 6
    inspect
    echo "BYTES_END_LINE=$(wc -l < "${server_log}")" >> "${summary_file}"
    sleep 4

    mark "PHASE decloak"
    echo "voidcraftdev defense ${ship} stealth off"
    sleep 9
    inspect
    ask b camera ${VANTAGE}
    sleep 3
    shot b after
    shot a after

    mark "PHASE restart-prep"
    # Cloak her again, with her breach fields still up, for the second boot.
    echo "voidcraftdev defense ${ship} stealth cloak"
    sleep 9
    inspect
    mark "PHASE end"
    stop_client a
    stop_client b
    sleep 3
    echo "stop"
}

restart_drive() {
    # The second boot. A developer-spawned ship is given back when the server stops (ShipSpawnService), so there is
    # no Strake to restore here: this boot decides only that the hull-field file her state was written to at
    # shutdown is read back intact. That restored state is applied to a ship that comes back is
    # HullDefenseIntegrationTest's aBreachFieldRestoredFromDiskIsPresentedOnItsFirstTick.
    wait_for "${restart_log}" 'For help, type' 600 || { echo "stop"; return 0; }
    sleep 5
    echo "stop"
}

set +e
drive | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true 2>&1 \
    | tee -a "${server_log}" > /dev/null
server_status="${PIPESTATUS[1]}"
echo "SERVER_STATUS=${server_status}" >> "${summary_file}"
ship="$(sed -n 's/^SHIP=//p' "${summary_file}" | tail -1)"
if [ -n "${ship}" ]; then
    restart_drive | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true 2>&1 \
        | tee -a "${restart_log}" > /dev/null
    echo "RESTART_STATUS=${PIPESTATUS[1]}" >> "${summary_file}"
fi
set -e
stop_client a
stop_client b
for who in a b; do
    cp "${run_dir}/hdmp-${who}/screenshots/"hdmp-*.png "${report_dir}/screenshots/" 2>/dev/null || true
done

python3 -I scripts/hull-defense-multiplayer-judge.py "${report_dir}" "${name_a}" "${name_b}" | tee "${report_dir}/judge.txt"
exit "${PIPESTATUS[0]}"
