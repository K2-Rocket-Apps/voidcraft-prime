#!/usr/bin/env bash
# Live check of ADR-0127 Amendment 2, the crew's view of an occupied chair (master plan Phase 2b), on a real dedicated
# server with TWO real development clients under Xvfb: `Pilot` sits in a Conn seat and `Crew` stands in front of it.
#
#   halcyon    The Halcyon has no screen. Crew stands 1.4 m from the seated Pilot, aboard her. The server must never
#              make Crew a reader of her picture through the chair (a chair narrows an entitlement and never opens
#              one), and Crew's client must draw the chair with no picture of its own.
#   endeavour  A Conn seat is set behind the Endeavour's Captain's console with /setblock, Pilot sits in it and Crew
#              stands in front. The Endeavour shows her picture on a live screen, so the server names Crew a reader
#              through the chair (never the seated Pilot), and Crew's client draws the chair from its own manned
#              picture.
#
# Every verdict is read from the server's own log (`voidcraft/tactical-picture` readers lines, `inspect station`) or
# from the client's own drawing line (`voidcraft/crew-rig`), both raised to INFO by -Dvoidcraft.bridgeDiagnostics=true.
# The clients act through verification/crew-view/CrewHand.java.txt, copied in for the run and taken out again.
#
# What it does NOT show: frame time (software rendering), crew-only chairs (not built), the own-ship glass's values
# (the crew-status projection is not built: it reads NO FEED), or a capital hull.
#
# Usage: scripts/crew-view-smoke.sh        # JDK 17 and Xvfb; about ten minutes
# Exit:  0 only when every assertion in scripts/crew-view-judge.py holds.
set -euo pipefail
export PYTHONDONTWRITEBYTECODE=1

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

out_dir="${CREW_VIEW_OUT:-build/reports/crew-view}"
server_log="${out_dir}/server.log"
state_file="${out_dir}/state.txt"
run_dir="run"
level_name="voidcraft-crew-view"
pilot_display="${CREW_VIEW_PILOT_DISPLAY:-:93}"
crew_display="${CREW_VIEW_CREW_DISPLAY:-:92}"

harness_src="verification/crew-view/CrewHand.java.txt"
harness_dst="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/seat/CrewHand.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

mkdir -p "${out_dir}" "${run_dir}"
backup_dir="$(mktemp -d)"
pids_file="${backup_dir}/pids"
: > "${pids_file}"

restore() {
    set +e
    while read -r kind value; do
        case "${kind}" in
            group) kill -TERM "-${value}" 2>/dev/null; sleep 3; kill -KILL "-${value}" 2>/dev/null ;;
            pid) kill "${value}" 2>/dev/null ;;
        esac
    done < "${pids_file}"
    pkill -f -- "-Dfabric.dli.config=${repository_root}/.gradle/loom-cache/launch.cfg -Dfabric.dli.env=server" \
        2>/dev/null
    rm -f "${harness_dst}"
    [ -f "${backup_dir}/client-bootstrap" ] && cp "${backup_dir}/client-bootstrap" "${client_bootstrap}"
    rm -rf "${backup_dir}"
}
trap restore EXIT
trap 'exit 143' TERM
trap 'exit 130' INT

if [ -e "${harness_dst}" ] || grep -q "CrewHand.register()" "${client_bootstrap}"; then
    echo "a previous run's temporary harness is still installed; restore it first:" >&2
    echo "  rm -f ${harness_dst}" >&2
    echo "  git checkout -- ${client_bootstrap}" >&2
    trap - EXIT
    exit 2
fi

cp "${client_bootstrap}" "${backup_dir}/client-bootstrap"
cp "${harness_src}" "${harness_dst}"
python3 - "${client_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
text = open(path).read()
text = text.replace("public void onInitializeClient() {",
                    "public void onInitializeClient() {\n        dev.voidcraft.adapter.fabric.client.seat.CrewHand.register();",
                    1)
open(path, "w").write(text)
PY
grep -q "CrewHand.register()" "${client_bootstrap}" || {
    echo "could not register the temporary harness: the client bootstrap's initializer changed" >&2
    exit 2
}

echo "==> compiling once, so the server and client launches below do not race to"
./gradlew classes --no-daemon --console=plain -q

rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${state_file}"
: > "${server_log}"
server_port="$(python3 -c 'import socket;s=socket.socket();s.bind(("127.0.0.1",0));print(s.getsockname()[1])')"
cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level_name}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
spawn-protection=0
allow-flight=true
view-distance=10
simulation-distance=8
max-players=2
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

for who in pilot crew; do
    dir="${repository_root}/run/crew-${who}"
    mkdir -p "${dir}"
    : > "${dir}/crew-control.txt"
    : > "${out_dir}/client-${who}.log"
    cat > "${dir}/options.txt" <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:10
simulationDistance:8
narrator:0
tutorialStep:none
joinedFirstServer:true
OPTIONS
done

# --- helpers ---------------------------------------------------------------------------------------
remember() { printf '%s=%s\n' "$1" "$2" >> "${state_file}"; }
recall() { grep -E "^$1=" "${state_file}" | tail -1 | cut -d= -f2-; }
wait_log() {
    local file="$1" pattern="$2" limit="$3" waited=0
    while [ "${waited}" -lt "${limit}" ]; do
        grep -qaE -- "${pattern}" "${file}" && return 0
        sleep 1; waited=$((waited + 1))
    done
    return 1
}
declare -A seq=([pilot]=0 [crew]=0)
# One action by one client, waited for; its "done" line is kept in the state file for the judge.
hand() {
    local who="$1"; shift
    local log="${out_dir}/client-${who}.log"
    seq[${who}]=$((seq[${who}] + 1))
    local n="${seq[${who}]}"
    printf '%s %s\n' "${n}" "$*" >> "${repository_root}/run/crew-${who}/crew-control.txt"
    if ! wait_log "${log}" "CREWHAND ${n} done" 90; then
        echo "say CREW-${who^^}-TIMEOUT-${n}"
    fi
    printf '%s ' "${who^^}" >> "${state_file}"
    grep -aoE "CREWHAND ${n} done .*" "${log}" | tail -1 >> "${state_file}" || echo >> "${state_file}"
}
said() { grep -aoE "CREWHAND ${seq[$1]} done .*" "${out_dir}/client-$1.log" | tail -1 | cut -d' ' -f4-; }
beat() { printf 'BEAT %s\n' "$1" >> "${state_file}"; echo "say CREW-$1"; sleep 0.5; }
inspect() { echo "voidcraftdev inspect $1 $2"; sleep 1.2; }

start_client() {
    local who="$1" name="$2" display="$3"
    echo "==> starting Xvfb ${display} and the ${who} client" >&2
    Xvfb "${display}" -screen 0 1280x720x24 -nolisten tcp > "${out_dir}/xvfb-${who}.log" 2>&1 &
    printf 'pid %s\n' "$!" >> "${pids_file}"
    sleep 2
    DISPLAY="${display}" setsid ./gradlew runClient --no-daemon --console=plain -Dvoidcraft.bridgeDiagnostics=true \
        --args="--gameDir ${repository_root}/run/crew-${who} --width 1280 --height 720 --username ${name} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${out_dir}/client-${who}.log" 2>&1 < /dev/null &
    local pid=$!
    sleep 1
    printf 'group %s\n' "$(ps -o pgid= -p "${pid}" 2>/dev/null | tr -d ' ')" >> "${pids_file}"
}

drive() {
    wait_log "${server_log}" 'For help, type' 400 || { echo stop; return 0; }
    start_client pilot Pilot "${pilot_display}"
    wait_log "${server_log}" "Pilot joined the game" 400 || { echo "say CREW-NO-PILOT"; echo stop; return 0; }
    start_client crew Crew "${crew_display}"
    wait_log "${server_log}" "Crew joined the game" 400 || { echo "say CREW-NO-CREW"; echo stop; return 0; }
    sleep 8
    for name in Pilot Crew; do
        echo "op ${name}"
        echo "gamemode creative ${name}"
    done
    sleep 1

    # ------------------------------------------------------------ the Halcyon: no screen, so no reader through her chair
    echo "execute as Pilot at Pilot run voidcraftdev space go"
    sleep 12
    echo "execute as Pilot at Pilot run voidcraftdev scenario solo"
    sleep 40
    local halcyon
    halcyon="$(grep -aoE 'Halcyon assembled as Halcyon=ship#[0-9]+' "${server_log}" | tail -1 | grep -oE '[0-9]+$')"
    [ -n "${halcyon}" ] || { echo "say CREW-NO-HALCYON"; echo stop; return 0; }
    remember HALCYON "${halcyon}"
    echo "execute in voidcraft:space run tp Crew Pilot"
    sleep 4
    hand pilot find
    hand crew find
    beat HALCYON-BEFORE
    inspect station "${halcyon}"
    hand pilot boardsit
    hand crew board
    hand crew lookchair
    sleep 2
    beat HALCYON-SEATED
    inspect station "${halcyon}"
    # Two picture refreshes and the client's drawing settle within this.
    sleep 8
    hand crew shot crew-view-halcyon
    beat HALCYON-HELD
    inspect station "${halcyon}"
    hand pilot stand
    sleep 1

    # ------------------------------------------------------------ the Endeavour: her screen is live, so the chair adds
    beat MOVE
    # Far from the Halcyon, so each client's search for a Conn seat finds only the one set on the Endeavour.
    for name in Pilot Crew; do
        echo "execute as ${name} at ${name} run voidcraftdev space go 6000 140 6000"
    done
    sleep 12
    echo "execute as Pilot at Pilot run voidcraftdev ship spawn endeavour"
    local built=0
    while [ "${built}" -lt 240 ]; do
        sleep 2
        built=$((built + 2))
        grep -aqE "Endeavour spawned as ship#[0-9]+" "${server_log}" && break
    done
    local endeavour
    endeavour="$(grep -aoE 'Endeavour spawned as ship#[0-9]+' "${server_log}" | tail -1 | grep -oE '[0-9]+$')"
    [ -n "${endeavour}" ] || { echo "say CREW-NO-ENDEAVOUR"; echo stop; return 0; }
    remember ENDEAVOUR "${endeavour}"
    sleep 10
    echo "execute as Pilot at Pilot run voidcraftdev ship spawn drone"
    sleep 25
    echo "voidcraftdev ship spawned"
    sleep 1
    local placed=0
    while [ "${placed}" -lt 6 ]; do
        hand pilot placeconn
        said pilot | grep -q "^placed ship=" && break
        sleep 5
        placed=$((placed + 1))
    done
    sleep 3
    hand crew find
    hand pilot boardsit
    hand crew board
    hand crew lookchair
    sleep 2
    beat ENDEAVOUR-SEATED
    inspect station "${endeavour}"
    sleep 10
    hand crew shot crew-view-endeavour
    beat ENDEAVOUR-HELD
    inspect station "${endeavour}"
    beat END
    sleep 2
    echo "stop"
}

echo "==> dedicated server: a Conn seat on the Halcyon and on the Endeavour, a crewmate in front of each"
set +e
drive | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true \
    -Dvoidcraft.bridgeDiagnostics=true 2>&1 | tee -a "${server_log}" > /dev/null &
wait $!
set -e

for who in pilot crew; do
    cp "run/crew-${who}/screenshots/"crew-view-*.png "${out_dir}/" 2>/dev/null || true
done
echo "==> judging"
python3 scripts/crew-view-judge.py "${server_log}" "${state_file}" "${out_dir}/client-crew.log" \
    "${out_dir}/summary.txt"
