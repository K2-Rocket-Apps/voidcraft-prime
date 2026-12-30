#!/usr/bin/env bash
#
# ADR-0058: the one-command combat scenarios, verified the way a developer would use them — a real
# dedicated server, a real development client, and ONE command typed by the player. Nothing else is
# sent to the scenario after that: the script only waits, reads the server's log, and records.
#
# WHO DOES WHAT
#
#   * The player, "Watcher", is a real development client under Xvfb, connected over TCP. The
#     witness harness installed into it for this run (verification/combat-scenarios/
#     ScenarioWitness.java.txt) types exactly one chat command, `/voidcraftdev scenario <name>`,
#     through the same call the chat screen makes on Enter, and then only measures frames and bytes.
#   * The server console makes the player an operator before that command (the suite needs
#     permission level 4), and after the scenario has ended it asks for `scenario status`, which
#     only reads. With --stop-restart it then runs `scenario stop`, starts the scenario a second time
#     from the player, stops it again, and checks that nothing was left behind.
#   * Everything between the command and the outcome is the scenario manager's own doing on the
#     server, through the production systems.
#
# WHAT IS TEMPORARY, AND RESTORED ON EXIT
#
#   * ScenarioWitness is copied into the client source tree for the run and removed afterwards,
#     with the one registration line it needs; it is not part of the mod.
#
# SLOW MOTION (ADR-0059)
#
#   * With COMBAT_SCENARIOS_TIMESCALE=<scale> (for example 0.25) the console types
#     `/voidcraftdev timescale <scale>` before the player's command, and `/voidcraftdev timescale 1`
#     once the first run has an outcome, without restarting anything. With --stop-restart the
#     second run is therefore fought at 1.0. The wall-clock seconds from the player's command to
#     each outcome are recorded as DURATION_1 and DURATION_2.
#
# SERVER PROPERTIES
#
#   * COMBAT_SCENARIOS_SERVER_ARGS is appended, word by word, to the `./gradlew runServer` line after
#     -Dvoidcraft.devCommands=true, for a rerun that needs more said about what the server decided —
#     COMBAT_SCENARIOS_SERVER_ARGS=-Dvoidcraft.bridgeDiagnostics=true raises every station command the
#     pipeline refuses at stages 5 to 10 (StationCommandDiagnostics; an APPLIED command is not logged)
#     and the console binding lines to INFO in server.log. A scenario step that times out waiting on a
#     press names that press's drain answer itself, flag or no flag. Empty by default, so a run is
#     unchanged. A -D on the Gradle line reaches the game JVM only when gradle/runtime-checks.gradle
#     forwards that property by name (voidcraft.devCommands, voidcraft.bridgeDiagnostics,
#     voidcraft.scenario.buildMutationsPerTick, voidcraft.runJfr, voidcraft.runHeap); anything else
#     lands on the Gradle JVM and does nothing. What was passed is recorded as SERVER_ARGS in
#     state.txt.
#
# TOW (issue #278, ADR-0072)
#
#   * `tow` is the tractor beam scenario. Valkyrien Skies moves hulls only with a player connected,
#     which is why its motion is proven here and not by the headless smoke: beyond COMPLETED, the
#     checks below require the beats that are measured from the hulls' own frames — the Tug came to
#     rest after a burn it flew with the Drone held, the Drone followed it, and the push carried the
#     Drone out until the beam let go — and the video records the same.
#
# Usage: scripts/combat-scenarios-live.sh <dogfight|ambush|damage-control|tow> [--stop-restart]
# Needs: JDK 17, Xvfb, ffmpeg.
# Exit:  0 when the scenario COMPLETED (and, with --stop-restart, the second run from the same
#        server COMPLETED too); 1 otherwise. What each stop left behind is in the server log: the
#        cleanup lines, `ship list` and `forceload query`.

set -euo pipefail

scenario="${1:?usage: $0 <scenario> [--stop-restart]}"
# ADR-0074: sandbox and fleet ask a player which ship to command; name the Endeavour so the run is
# the same one it always was, instead of stopping at the picker. ADR-0138: tow, capture and dogfight ask
# which ship plays each part; a bare "cast" is every part as written.
start_args="${scenario}"
case "${scenario}" in
    sandbox|fleet) start_args="${scenario} ship endeavour" ;;
    tow|capture|dogfight) start_args="${scenario} cast" ;;
esac
stop_restart="${2:-}"
repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

out_dir="${COMBAT_SCENARIOS_OUT:-build/reports/combat-scenarios}/${scenario}"
server_log="${out_dir}/server.log"
client_log="${out_dir}/client.log"
video="${out_dir}/${scenario}.mp4"
state_file="${out_dir}/state.txt"
run_dir="run"
client_dir="${repository_root}/run/scenario-client"
control_file="${client_dir}/witness-control.txt"
level_name="voidcraft-combat-scenarios"
display_number="${COMBAT_SCENARIOS_DISPLAY:-:98}"
player="Watcher"
timeout_seconds="${COMBAT_SCENARIOS_TIMEOUT:-1800}"
timescale="${COMBAT_SCENARIOS_TIMESCALE:-}"
# Split on whitespace into an array, so each property is one argument and an empty value is none.
read -r -a server_args <<< "${COMBAT_SCENARIOS_SERVER_ARGS:-}"
title="$(printf '%s' "${scenario}" | tr 'a-z-' 'A-Z_')"
[ "${scenario}" = "damage-control" ] && title="DAMAGE CONTROL"

harness_src="verification/combat-scenarios/ScenarioWitness.java.txt"
harness_dst="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/ScenarioWitness.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

mkdir -p "${out_dir}" "${run_dir}" "${client_dir}"
backup_dir="$(mktemp -d)"

server_pattern="-Dfabric.dli.config=${repository_root}/.gradle/loom-cache/launch.cfg -Dfabric.dli.env=server"
started_server=""

restore() {
    set +e
    if [ -f "${state_file}" ]; then
        ffmpeg_pid="${ffmpeg_pid:-$(grep -E '^FFMPEG_PID=' "${state_file}" | tail -1 | cut -d= -f2-)}"
        client_group="${client_group:-$(grep -E '^CLIENT_GROUP=' "${state_file}" | tail -1 | cut -d= -f2-)}"
        xvfb_pid="${xvfb_pid:-$(grep -E '^XVFB_PID=' "${state_file}" | tail -1 | cut -d= -f2-)}"
    fi
    [ -n "${ffmpeg_pid:-}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3
    [ -n "${client_group:-}" ] && kill -TERM "-${client_group}" 2>/dev/null && sleep 5 \
        && kill -KILL "-${client_group}" 2>/dev/null
    [ -n "${xvfb_pid:-}" ] && kill "${xvfb_pid}" 2>/dev/null
    # Only the server this script started: the guard below refused to run beside any other.
    [ -n "${started_server}" ] && pkill -f -- "${server_pattern}" 2>/dev/null
    rm -f "${harness_dst}"
    [ -f "${backup_dir}/client-bootstrap" ] && cp "${backup_dir}/client-bootstrap" "${client_bootstrap}"
    if [ -f "${backup_dir}/server.properties" ]; then
        cp "${backup_dir}/server.properties" "${run_dir}/server.properties"
    elif [ -n "${wrote_properties:-}" ]; then
        rm -f "${run_dir}/server.properties"
    fi
    rm -rf "${backup_dir}"
}
trap restore EXIT
trap 'exit 143' TERM
trap 'exit 130' INT

if [ -e "${harness_dst}" ] || grep -q "ScenarioWitness.register()" "${client_bootstrap}"; then
    echo "a previous run's temporary harness is still installed; restore it first:" >&2
    echo "  rm -f ${harness_dst}" >&2
    echo "  git checkout -- ${client_bootstrap}" >&2
    trap - EXIT
    exit 2
fi

# The server and client load classes lazily from build/classes. Another Gradle build recompiling
# them mid-run hands the server a mix of old and new classes: a stale scenario catalog, then a
# NoClassDefFoundError on the first start, which a player's command reports as nothing at all.
# Only a build in this checkout can do that; one in another worktree compiles into its own build/.
gradle_here=""
for pid in $(pgrep -f 'org.gradle.wrapper.GradleWrapperMain|GradleDaemon'); do
    if [ "$(readlink -f "/proc/${pid}/cwd" 2>/dev/null)" = "$(pwd -P)" ]; then
        gradle_here="${pid}"
    fi
done
if [ -n "${gradle_here}" ]; then
    echo "a Gradle build or daemon is running; it could recompile classes under the live server. Wait for it, then ./gradlew --stop." >&2
    trap - EXIT
    exit 2
fi
if pgrep -f -- "${server_pattern}" > /dev/null; then
    echo "a development server from this checkout is already running (an IDE, or an earlier run); stop it first" >&2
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
                    "public void onInitializeClient() {\n        ScenarioWitness.register();", 1)
open(path, "w").write(text)
PY
grep -q "ScenarioWitness.register()" "${client_bootstrap}" || { echo "could not register the witness" >&2; exit 2; }

echo "==> compiling once, so the server and client launches below do not race to"
./gradlew classes --no-daemon --console=plain -q

rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${state_file}"
: > "${control_file}"
: > "${server_log}"
: > "${client_log}"
rm -f "${video}"
[ -f "${run_dir}/server.properties" ] && cp "${run_dir}/server.properties" "${backup_dir}/server.properties"
wrote_properties=1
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
view-distance=12
simulation-distance=10
max-players=2
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES
cat > "${client_dir}/options.txt" <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:12
simulationDistance:10
narrator:0
tutorialStep:none
joinedFirstServer:true
chatScale:0.8
OPTIONS

remember() { printf '%s=%s\n' "$1" "$2" >> "${state_file}"; }
wait_server() {
    local waited=0
    while [ "${waited}" -lt "$2" ]; do
        grep -qE -- "$1" "${server_log}" && return 0
        sleep 1; waited=$((waited + 1))
    done
    return 1
}
count_server() { grep -cE -- "$1" "${server_log}" || true; }
seq_no=0
witness() {
    seq_no=$((seq_no + 1))
    printf '%s %s\n' "${seq_no}" "$*" >> "${control_file}"
    local waited=0
    while [ "${waited}" -lt 60 ]; do
        grep -qE "WITNESS ${seq_no} " "${client_log}" && return 0
        sleep 1; waited=$((waited + 1))
    done
    remember WITNESS_LOST "${seq_no} $*"
    return 1
}

start_client() {
    Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out_dir}/xvfb.log" 2>&1 &
    xvfb_pid=$!
    remember XVFB_PID "${xvfb_pid}"
    sleep 2
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${client_dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${client_log}" 2>&1 < /dev/null &
    client_pid=$!
    sleep 1
    client_group="$(ps -o pgid= -p "${client_pid}" 2>/dev/null | tr -d ' ' || true)"
    remember CLIENT_GROUP "${client_group}"
}

start_recording() {
    ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 15 -i "${display_number}" \
        -vf "scale=1280:720" -c:v libx264 -preset veryfast -crf 26 -pix_fmt yuv420p "${video}" \
        < /dev/null > "${out_dir}/ffmpeg.log" 2>&1 &
    ffmpeg_pid=$!
    remember FFMPEG_PID "${ffmpeg_pid}"
}

# Waits until the scenario has an outcome; prints COMPLETED, FAILED or TIMEOUT.
await_outcome() {
    local before_done before_failed waited=0
    before_done="$1"
    before_failed="$2"
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        [ "$(count_server "\[${title}\] COMPLETED")" -gt "${before_done}" ] && { echo COMPLETED; return; }
        [ "$(count_server "\[${title}\] FAILED")" -gt "${before_failed}" ] && { echo FAILED; return; }
        sleep 2; waited=$((waited + 2))
    done
    echo TIMEOUT
}

drive() {
    wait_server 'For help, type' 400 || { echo stop; return 0; }
    start_client
    wait_server "${player} joined the game" 900 || { echo stop; return 0; }
    local waited=0
    until grep -q "WITNESS JOINED" "${client_log}" || [ "${waited}" -ge 120 ]; do sleep 1; waited=$((waited + 1)); done
    echo "op ${player}"
    echo "time set noon"
    echo "gamerule doDaylightCycle false"
    sleep 8
    start_recording
    if [ -n "${timescale}" ]; then
        echo "voidcraftdev timescale ${timescale}"
        sleep 2
    fi
    witness mark START || { echo stop; return 0; }
    # THE command. Everything after this line only reads.
    local began outcome
    began="$(date +%s)"
    witness command "voidcraftdev scenario ${start_args}" || { echo stop; return 0; }
    outcome="$(await_outcome 0 0)"
    remember OUTCOME_1 "${outcome}"
    remember DURATION_1 "$(( $(date +%s) - began ))"
    sleep 6
    echo "voidcraftdev scenario status"
    sleep 3
    if [ -n "${timescale}" ]; then
        echo "voidcraftdev timescale 1"
        sleep 2
        echo "voidcraftdev timescale"
        sleep 2
    fi
    witness report END
    witness mark END
    if [ "${stop_restart}" = "--stop-restart" ]; then
        echo "voidcraftdev scenario stop"
        sleep 6
        echo "voidcraftdev ship list"
        sleep 4
        witness report AFTER-STOP
        began="$(date +%s)"
        witness command "voidcraftdev scenario ${start_args}" || { echo stop; return 0; }
        outcome="$(await_outcome "$(count_server "\[${title}\] COMPLETED")" "$(count_server "\[${title}\] FAILED")")"
        remember OUTCOME_2 "${outcome}"
        remember DURATION_2 "$(( $(date +%s) - began ))"
        sleep 4
        echo "voidcraftdev scenario status"
        sleep 3
        echo "voidcraftdev scenario stop"
        sleep 6
        echo "voidcraftdev ship list"
        # The ambush is fought in voidcraft:space (AmbushScenario.settle), so its chunks are forced there, and
        # the console's own forceload query reads only the overworld: ask both.
        echo "forceload query"
        echo "execute in voidcraft:space run forceload query"
        sleep 4
        witness report AFTER-SECOND-STOP
    fi
    echo "say MARKER-END"
    sleep 2
    echo stop
}

echo "==> dedicated server + client: one command, then hands off"
remember SERVER_ARGS "${server_args[*]+${server_args[*]}}"
started_server=1
set +e
drive | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true \
    ${server_args[@]+"${server_args[@]}"} \
    2>&1 | tee -a "${server_log}" > /dev/null &
wait $!
set -e

ffmpeg_pid="$(grep -E '^FFMPEG_PID=' "${state_file}" | tail -1 | cut -d= -f2- || true)"
if [ -n "${ffmpeg_pid}" ]; then
    kill -INT "${ffmpeg_pid}" 2>/dev/null || true
    sleep 5
    ffmpeg_pid=""
fi

echo "==> result"
grep -E "^(OUTCOME|DURATION)_" "${state_file}" || true
grep -E "\[${title}\]" "${server_log}" | sed -E 's/^.*\[voidcraft-scenario\/]: //' | tail -80 || true
verdict=0
check() {
    if eval "$2"; then echo "  PASS $1"; else echo "  FAIL $1"; verdict=1; fi
}
starts="$(count_server 'starting scenario .* for [0-9a-f-]{36}$')"
first="$(grep -E '^OUTCOME_1=' "${state_file}" | cut -d= -f2 || true)"
echo "==> checks"
check "the scenario COMPLETED from the player's one command" '[ "${first}" = "COMPLETED" ]'
check "the witness acknowledged every command it was given" '! grep -q "^WITNESS_LOST=" "${state_file}"'
if [ "${scenario}" = "tow" ]; then
    check "the port beam was refused by the Bastion's raised face" \
        '[ "$(count_server "\[TOW\] Tug: port beam REFUSED TARGET_SHIELDED")" -ge 1 ]'
    check "the running Corvette tore the forward beam off" \
        '[ "$(count_server "\[TOW\] Tug: forward beam BROKE OVERSTRAINED")" -ge 1 ]'
    check "the Tug flew a Helm burn with the Drone held and came to rest" \
        '[ "$(count_server "\[TOW\] Tug: at rest after the burn")" -ge 1 ]'
    check "the Drone moved with the Tug under tow" \
        '[ "$(count_server "\[TOW\] Tug: Drone followed under tow")" -ge 1 ]'
    check "the push carried the Drone out until the beam let go" \
        '[ "$(count_server "\[TOW\] Tug: stern beam LET GO PUSHED_CLEAR")" -ge 1 ]'
fi
if [ -n "${timescale}" ] && [ "${timescale}" != "1" ] && [ "${timescale}" != "1.0" ]; then
    check "the console slowed the simulation before the command" \
        '[ "$(count_server "Voidcraft simulation timescale: [0-9.]+x \(was 1\.0x\)")" -ge 1 ]'
    check "the console restored 1.0 without a restart" \
        '[ "$(count_server "Voidcraft simulation timescale: 1\.0x \(was [0-9.]+x\)")" -ge 1 ]'
fi
if [ "${stop_restart}" = "--stop-restart" ]; then
    second="$(grep -E '^OUTCOME_2=' "${state_file}" | cut -d= -f2 || true)"
    check "the second start from the same server COMPLETED" '[ "${second}" = "COMPLETED" ]'
    check "exactly two starts, both from the player" '[ "${starts}" = "2" ]'
    # The scenario's own log line, once per stop (the command's feedback repeats it untagged).
    check "both stops reported a complete cleanup" \
        '[ "$(count_server "\[${title}\] Cleanup complete: ships, pads")" -ge 2 ]'
    check "no stop reported a cleanup problem" '[ "$(count_server "Cleanup finished with")" = "0" ]'
    # What these two can see: ships Voidcraft discovered, and the forced chunks of the overworld and of
    # voidcraft:space, where the ambush is fought. An engine ship that was never discovered would be
    # named in the cleanup problems above instead.
    check "no ship left after either stop" '[ "$(count_server "\(Minecraft\) no active ships$")" -ge 2 ]'
    check "no chunk left force-loaded in the overworld" \
        '[ "$(count_server "No force loaded chunks were found in minecraft:overworld")" -ge 1 ]'
    check "no chunk left force-loaded in voidcraft:space" \
        '[ "$(count_server "No force loaded chunks were found in voidcraft:space")" -ge 1 ]'
else
    check "exactly one start, from the player" '[ "${starts}" = "1" ]'
fi
exit "${verdict}"
