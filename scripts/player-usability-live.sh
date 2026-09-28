#!/usr/bin/env bash
#
# The player-usability acceptance run: a real dedicated server, a real development client, and a
# pair of hands on that client (verification/player-usability/PlayerDriver.java.txt) doing what a
# player does — walking with the movement keys, right-clicking consoles, pressing their buttons —
# while the server console reads authoritative state (`/voidcraftdev inspect ...`, `scenario status`).
#
# Phases (PLAYER_USABILITY_PHASES, default "airlock tactical condition flight fleet ghost"):
#   airlock  survival player on the pad outside the sandbox Endeavour walks up to the outer door,
#            waits for the lock, walks through both doors to the bridge, and back out again
#   flight   at her Helm console, from rest on the pad: UP, All Stop (hover), Forward, Back, Port,
#            Starboard, Down, both yaws, both pitches, both rolls, Emergency Stop; the server's
#            `inspect flight` pose line is recorded before and after each
#   tactical at her Tactical console: Next target, lock, Fire W1 and Launch L1 at the drone, the
#            console's fire-result line, then her main viewscreen as the drone fires back
#   condition `inspect condition` NOMINAL, a developer hull hit on her trunk (authorised for actor:1
#            in the world's claims file), the Captain's MSD and Damage Control, then each Damage
#            Control task repaired by hand with the matching tool until she reads NOMINAL again
#   fleet    `fleet start` with nothing staged is refused, `scenario fleet 2` stages (player put on
#            her bridge, nothing fires), `fleet start` starts it once, a second start is refused, the
#            torpedo boat launches, `fleet 8` stages and starts, and stop cleans up
#   ghost    two fixture plates built on by hand with /setblock — a beam, generators and a Tactical
#            console on one, a stone block with a powered shield emitter on the other — and the
#            player blind-fires W1 from that console: HIT SHIELD, then HIT HULL, then (emitter
#            removed) HIT HULL on an unshielded hull; no scenario, claim or lock involved
#
# Output: build/reports/player-usability/{server,client}.log, screenshots, video, checks.
# The harness is copied into the client source tree for the run and removed afterwards.
#
# Usage: scripts/player-usability-live.sh     Needs: JDK 17, Xvfb, ffmpeg.

set -uo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"
phases="${PLAYER_USABILITY_PHASES:-airlock tactical condition flight fleet ghost}"
out_dir="${PLAYER_USABILITY_OUT:-build/reports/player-usability}"
server_log="${out_dir}/server.log"
client_log="${out_dir}/client.log"
video="${out_dir}/player-usability.mp4"
state_file="${out_dir}/state.txt"
run_dir="run"
client_dir="${repository_root}/run/usability-client"
control_file="${client_dir}/driver-control.txt"
level_name="voidcraft-player-usability"
display_number="${PLAYER_USABILITY_DISPLAY:-:97}"
player="Pilot"

harness_src="verification/player-usability/PlayerDriver.java.txt"
harness_dst="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/PlayerDriver.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
server_pattern="-Dfabric.dli.config=${repository_root}/.gradle/loom-cache/launch.cfg -Dfabric.dli.env=server"

mkdir -p "${out_dir}" "${run_dir}" "${client_dir}"
backup_dir="$(mktemp -d)"
started_server=""

restore() {
    set +e
    ffmpeg_pid="$(grep -E '^FFMPEG_PID=' "${state_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
    client_group="$(grep -E '^CLIENT_GROUP=' "${state_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
    xvfb_pid="$(grep -E '^XVFB_PID=' "${state_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
    [ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3
    [ -n "${client_group}" ] && kill -TERM "-${client_group}" 2>/dev/null && sleep 5 && kill -KILL "-${client_group}" 2>/dev/null
    [ -n "${xvfb_pid}" ] && kill "${xvfb_pid}" 2>/dev/null
    [ -n "${started_server}" ] && pkill -f -- "${server_pattern}" 2>/dev/null
    rm -f "${harness_dst}"
    [ -f "${backup_dir}/client-bootstrap" ] && cp "${backup_dir}/client-bootstrap" "${client_bootstrap}"
    if [ -f "${backup_dir}/server.properties" ]; then
        cp "${backup_dir}/server.properties" "${run_dir}/server.properties"
    else
        rm -f "${run_dir}/server.properties"
    fi
    rm -rf "${backup_dir}"
}
trap restore EXIT
trap 'exit 143' TERM
trap 'exit 130' INT

if [ -e "${harness_dst}" ] || grep -q "PlayerDriver.register()" "${client_bootstrap}"; then
    echo "a previous run's harness is still installed; rm ${harness_dst}; git checkout -- ${client_bootstrap}" >&2
    trap - EXIT; exit 2
fi
if pgrep -f -- "${server_pattern}" > /dev/null; then
    echo "a development server from this checkout is already running" >&2
    trap - EXIT; exit 2
fi

cp "${client_bootstrap}" "${backup_dir}/client-bootstrap"
cp "${harness_src}" "${harness_dst}"
python3 - "${client_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
text = open(path).read()
text = text.replace("public void onInitializeClient() {",
                    "public void onInitializeClient() {\n        PlayerDriver.register();", 1)
open(path, "w").write(text)
PY

echo "==> compiling once"
./gradlew classes --no-daemon --console=plain -q --offline || exit 1

rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports" "${client_dir}/screenshots"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${state_file}"; : > "${control_file}"; : > "${server_log}"; : > "${client_log}"
rm -f "${video}"
[ -f "${run_dir}/server.properties" ] && cp "${run_dir}/server.properties" "${backup_dir}/server.properties"
server_port="$(python3 -c 'import socket;s=socket.socket();s.bind(("127.0.0.1",0));print(s.getsockname()[1])')"
cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level_name}
level-type=minecraft\:flat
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
difficulty=peaceful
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
autoJump:true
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
# wait_new <pattern> <seconds>: waits for one more occurrence than there is now.
wait_new() {
    local before waited=0
    before="$(count_server "$1")"
    while [ "${waited}" -lt "$2" ]; do
        [ "$(count_server "$1")" -gt "${before}" ] && return 0
        sleep 1; waited=$((waited + 1))
    done
    return 1
}
seq_no=0
# d <verb> [args]: hands one line to the driver and waits for its acknowledgement.
d() {
    seq_no=$((seq_no + 1))
    printf '%s %s\n' "${seq_no}" "$*" >> "${control_file}"
    local waited=0
    while [ "${waited}" -lt "${D_TIMEOUT:-120}" ]; do
        if grep -qE "DRIVER ${seq_no} (OK|FAIL) " "${client_log}"; then
            grep -E "DRIVER ${seq_no} (OK|FAIL) " "${client_log}" | tail -1 | sed -E 's/^.*DRIVER /DRIVER /' >> "${out_dir}/steps.txt"
            grep -qE "DRIVER ${seq_no} OK " "${client_log}" && return 0
            return 1
        fi
        sleep 1; waited=$((waited + 1))
    done
    echo "DRIVER ${seq_no} LOST $*" >> "${out_dir}/steps.txt"
    return 1
}
note() { echo "say MARK $*"; echo "MARK $*" >> "${out_dir}/steps.txt"; sleep 1; }
ship_id() {
    grep -oE "Endeavour=ship#[0-9]+" "${server_log}" | tail -1 | sed 's/.*#//'
}
ensure_sandbox() {
    if ! grep -q "Endeavour=ship#" "${server_log}" || [ -n "${1:-}" ]; then
        echo "voidcraftdev scenario stop"
        sleep 8
        : > "${out_dir}/.sandbox-mark"
        local before
        before="$(count_server '\[SANDBOX\] .*Bridge, forward')"
        d cmd voidcraftdev scenario sandbox ship endeavour
        local waited=0
        until [ "$(count_server '\[SANDBOX\] .*Bridge, forward')" -gt "${before}" ] || [ "${waited}" -ge 600 ]; do
            sleep 1; waited=$((waited + 1))
        done
        sleep 3
    fi
    d find
}
# The lines one server command printed after a `say` marker, as the server log has them.
after_marker() {
    python3 - "${server_log}" "$1" <<'PY'
import sys
lines = open(sys.argv[1], errors="replace").read().splitlines()
marker = sys.argv[2]
last = max((i for i, line in enumerate(lines) if line.endswith("[Server] " + marker)), default=None)
if last is not None:
    for line in lines[last + 1:]:
        print(line.split("(Minecraft) ", 1)[-1])
PY
}
flight() {
    # $1 label: records the server's own reading of the flight chain.
    echo "say FLIGHT $1"
    echo "voidcraftdev inspect flight $(ship_id)"
    sleep 1
}

start_client() {
    Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out_dir}/xvfb.log" 2>&1 &
    remember XVFB_PID $!
    sleep 2
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${client_dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${client_log}" 2>&1 < /dev/null &
    local client_pid=$!
    sleep 1
    remember CLIENT_GROUP "$(ps -o pgid= -p "${client_pid}" 2>/dev/null | tr -d ' ')"
}
start_recording() {
    ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 12 -i "${display_number}" \
        -c:v libx264 -preset veryfast -crf 28 -pix_fmt yuv420p "${video}" < /dev/null > "${out_dir}/ffmpeg.log" 2>&1 &
    remember FFMPEG_PID $!
}

phase_airlock() {
    note "PHASE airlock"
    d cmd voidcraftdev scenario sandbox ship endeavour
    wait_server "\[SANDBOX\] .*Bridge, forward" 600 || { note "sandbox never became ready"; return; }
    sleep 3
    d find || return
    echo "gamemode survival ${player}"
    sleep 2
    d tpship -12.5 0.2 4.5 -7 2.5 4.5
    d wait 40
    d pos
    d shot 01-outside-the-hull
    note "walk up to the outer door"
    d walk -9.5 4.5
    D_TIMEOUT=200 d waitdoors outer open 2400
    d look -7 2.8 4.5
    d shot 02-outer-door-open
    d doors
    note "through the outer door into the lock"
    d walk -8.6 4.5
    d walk -5.5 4.5
    d pos
    D_TIMEOUT=200 d waitdoors outer open 40 || true
    D_TIMEOUT=300 d waitdoors inner open 3600
    d doors
    d look -2 2.8 4.5
    d shot 03-inner-door-open
    note "through the inner door and forward to the bridge"
    d walk -2.5 4.5
    d walk 0.5 4.5
    d walk 0.5 8.5
    d walk 0.5 10.5
    d walk 1.5 11.2
    d walk 1.5 13.5
    d walk 0.5 14.5
    d look 0.5 4 18.5
    d pos
    d shot 04-on-the-bridge
    note "back out the way she came"
    d walk 1.5 13.5
    d walk 1.5 11.2
    d walk 0.5 10.5
    d walk 0.5 8.5
    d walk 0.5 4.5
    d walk -2.5 4.5
    D_TIMEOUT=300 d waitdoors inner open 3600
    d walk -5.5 4.5
    D_TIMEOUT=300 d waitdoors inner open 40 || true
    D_TIMEOUT=300 d waitdoors outer open 3600
    d look -9 2.8 4.5
    d shot 05-outer-door-open-to-leave
    d walk -8.6 4.5
    d walk -12.5 4.5
    d pos
    d shot 06-back-outside
    note "PHASE airlock done"
}

phase_tactical() {
    note "PHASE tactical"
    ensure_sandbox fresh
    echo "gamemode creative ${player}"
    local drone gun
    drone="$(grep -oE 'drone shoot back: /voidcraftdev fire [0-9]+ [0-9]+' "${server_log}" | tail -1 | awk '{print $6}')"
    gun="$(grep -oE 'drone shoot back: /voidcraftdev fire [0-9]+ [0-9]+' "${server_log}" | tail -1 | awk '{print $7}')"
    d tpship 2.5 2.05 15.1 2.5 2.6 16.5
    d wait 30
    d slot 8
    d use 2 2 16 north
    d shot 30-tactical-console
    note "Next target"
    d press 37
    d wait 60
    d shot 31-designated
    d wait 200
    echo "voidcraftdev inspect lock $(ship_id)"
    d shot 32-lock
    note "Fire W1"
    d press 32
    d wait 60
    d shot 33-fire-result
    echo "voidcraftdev inspect shield ${drone}"
    note "Launch L1"
    d press 33
    d wait 30
    d shot 34-launched
    d wait 120
    d shot 35-launch-result
    note "View mode: the same target through the hull, then zoomed"
    d button View
    d wait 20
    d shot 38-view-mode
    D_TIMEOUT=30 d button ZOOM || true
    D_TIMEOUT=30 d button ZOOM || true
    d wait 10
    d shot 39-view-zoomed
    d close
    d look 0.5 4 18.5
    d wait 20
    d shot 36-viewscreen
    note "the drone fires back"
    # As the player types it: the sandbox authorises the player's actor, not the console's actor:1.
    d cmd voidcraftdev fire "${drone}" "${gun}"
    d wait 4
    d shot 37-viewscreen-incoming
    d wait 40
    echo "voidcraftdev inspect shield $(ship_id)"
    sleep 2
    note "PHASE tactical done"
}

condition_now() {
    note "CONDITION $1"
    echo "voidcraftdev inspect condition $(ship_id)"
    sleep 2
}

phase_condition() {
    note "PHASE condition"
    ensure_sandbox
    echo "gamemode creative ${player}"
    mkdir -p "${run_dir}/${level_name}/voidcraft"
    printf 'ship.%s=actor:1\n' "$(ship_id)" > "${run_dir}/${level_name}/voidcraft/damage-claims.txt"
    echo "voidcraft protection reload"
    sleep 2
    for tool in conduit_splicer component_kit hull_sealer console_kit coolant_patch; do
        echo "give ${player} voidcraft:${tool}"
    done
    echo "give ${player} voidcraft:power_conduit 64"
    for material in hull_plating component_parts console_parts coolant_conduit; do
        echo "give ${player} voidcraft:${material} 32"
    done
    sleep 2
    condition_now before
    note "a hull hit on her trunk amidships"
    d inject 0 1 8 900
    d wait 80
    condition_now after-hit
    d tpship 0.5 2.05 10.9 0.5 2.6 12.5
    d wait 20
    d slot 8
    d use 0 2 12 north
    d wait 20
    d shot 40-msd-damaged
    d close
    d tpship -3.5 2.05 11.5 -5 2.6 11.5
    d wait 20
    d slot 8
    d use -5 2 11 east
    d wait 20
    d shot 41-damage-control-damaged
    d close
    local origin ox oy oz round
    origin="$(grep -oE 'DRIVER [0-9]+ OK find ship [0-9]+ origin -?[0-9]+ -?[0-9]+ -?[0-9]+' "${out_dir}/steps.txt" | tail -1)"
    read -r ox oy oz <<< "$(echo "${origin}" | awk '{print $(NF-2), $(NF-1), $NF}')"
    for round in 1 2 3 4; do
        local tasks
        condition_now "round-${round}-start"
        tasks="$(after_marker "MARK CONDITION round-${round}-start" \
            | grep -oE '^  [A-Z_]+ at cell\(-?[0-9]+, -?[0-9]+, -?[0-9]+\)' | head -12)"
        [ -z "${tasks}" ] && break
        while read -r kind _ cell; do
            local x y z slot
            read -r x y z <<< "$(echo "${cell}" | tr -d 'cel(),' )"
            case "${kind}" in
                REPAIR_CONDUIT) slot=0 ;;
                REPAIR_COMPONENT) slot=1 ;;
                REPAIR_HULL|SEAL_BREACH|ISOLATE_PRESSURE_PATH|REPAIR_BULKHEAD) slot=2 ;;
                REPAIR_CONSOLE) slot=3 ;;
                REPAIR_COOLANT_PATH) slot=4 ;;
                *) slot=2 ;;
            esac
            d tpship $(awk -v x="$((x - ox))" -v y="$((y - oy))" -v z="$((z - oz))" \
                'BEGIN { printf "%.2f %.2f %.2f %.2f %.2f %.2f", x + 0.5, y + 1.05, z + 0.5, x + 0.5, y + 0.5, z + 1.5 }')
            d wait 10
            d slot "${slot}"
            d useabs "${x}" "${y}" "${z}" up
            d wait 60
        done <<< "${tasks}"
        d wait 100
    done
    condition_now after-repair
    d tpship 0.5 2.05 10.9 0.5 2.6 12.5
    d wait 20
    d slot 8
    d use 0 2 12 north
    d wait 20
    d shot 42-msd-repaired
    d close
    note "PHASE condition done"
}

phase_flight() {
    note "PHASE flight"
    if ! grep -q "Endeavour=ship#" "${server_log}"; then
        d cmd voidcraftdev scenario sandbox ship endeavour
        wait_server "\[SANDBOX\] .*Bridge, forward" 600 || return
        sleep 3
        d find || return
    fi
    echo "voidcraftdev scenario status"
    sleep 2
    echo "gamemode creative ${player}"
    d tpship -1.5 2.05 15.1 -1.5 2.6 16.5
    d wait 30
    d slot 8
    d use -2 2 16 north
    d shot 10-helm-console
    flight rest
    local key
    for step in "UP 12 80" "ALL_STOP 18 60" "FORWARD 10 60" "ALL_STOP 18 40" "BACK 11 60" "ALL_STOP 18 40" \
            "PORT 15 60" "ALL_STOP 18 40" "STARBOARD 14 60" "ALL_STOP 18 40" "DOWN 13 60" "ALL_STOP 18 40" \
            "YAW_LEFT 17 60" "ALL_STOP 18 40" "YAW_RIGHT 16 60" "ALL_STOP 18 40" \
            "PITCH_UP 80 40" "ALL_STOP 18 60" "PITCH_DOWN 81 40" "ALL_STOP 18 60" \
            "ROLL_LEFT 82 40" "ALL_STOP 18 60" "ROLL_RIGHT 83 40" "ALL_STOP 18 60" "EMERGENCY_STOP 19 100"; do
        set -- ${step}
        d press "$2"
        flight "${1}-start"
        d wait "$3"
        flight "${1}-end"
        [ "$1" = "UP" ] && d shot 11-climbing
    done
    d close
    d shot 12-after-the-envelope
    note "PHASE flight done"
}

phase_fleet() {
    note "PHASE fleet"
    echo "voidcraftdev scenario stop"
    sleep 8
    echo "gamemode creative ${player}"
    d cmd voidcraftdev scenario fleet start
    sleep 2
    local staged
    staged="$(count_server '\[FLEET ACTION\] STAGED:')"
    d cmd voidcraftdev scenario fleet ship endeavour 2
    local waited=0
    until [ "$(count_server '\[FLEET ACTION\] STAGED:')" -gt "${staged}" ] || [ "${waited}" -ge 900 ]; do
        sleep 1; waited=$((waited + 1))
    done
    sleep 4
    d find
    d pos
    d shot 20-staged-on-the-bridge
    echo "voidcraftdev scenario fleet status"
    d wait 400
    echo "voidcraftdev scenario fleet status"
    sleep 2
    d cmd voidcraftdev scenario fleet start
    sleep 2
    d cmd voidcraftdev scenario fleet start
    wait_server "OPEN FIRE: 2 corvettes" 60
    d look 0.5 4 18.5
    d wait 400
    d shot 21-active-viewscreen
    echo "voidcraftdev scenario fleet status"
    sleep 2
    d cmd voidcraftdev scenario fleet stop
    sleep 10
    staged="$(count_server '\[FLEET ACTION\] STAGED:')"
    d cmd voidcraftdev scenario fleet ship endeavour 8
    waited=0
    until [ "$(count_server '\[FLEET ACTION\] STAGED:')" -gt "${staged}" ] || [ "${waited}" -ge 1500 ]; do
        sleep 1; waited=$((waited + 1))
    done
    d find
    sleep 3
    d pos
    d shot 22-staged-eight
    d cmd voidcraftdev scenario fleet start
    wait_server "OPEN FIRE: 8 corvettes" 60
    d look 0.5 4 18.5
    d wait 400
    d shot 23-eight-active
    echo "voidcraftdev scenario fleet status"
    sleep 2
    d cmd voidcraftdev scenario fleet stop
    sleep 10
    echo "voidcraftdev ship list"
    note "PHASE fleet done"
}

# The shipyard cell one layer above a fixture plate's centre, from its latest `inspect ship`.
layer_of() {
    python3 - "${server_log}" "$1" <<'PY'
import math, re, sys
log = open(sys.argv[1], errors="replace").read()
marker = "[Server] MARK LAYER " + sys.argv[2]
tail = log[log.rindex(marker):] if marker in log else ""
m = re.search(r"modelAnchor=ModelPoint\[x=(-?[0-9.eE+]+), y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\]", tail)
print("NONE" if not m else "%d %d %d" % (math.floor(float(m.group(1))), math.floor(float(m.group(2))) + 1,
                                           math.floor(float(m.group(3)))))
PY
}

spawn_plate() {
    # $1 label, $2 x, $3 z: spawns a fixture plate on the ground and prints its ship id.
    local before
    before="$(grep -oE 'active ships: .*' "${server_log}" | tail -1)"
    echo "forceload add $(($2 - 8)) $(($3 - 8)) $(($2 + 8)) $(($3 + 8))"
    echo "voidcraftdev ship spawnfixture $2 -60 $3"
    sleep 25
}

phase_ghost() {
    note "PHASE ghost"
    echo "voidcraftdev scenario stop"
    sleep 10
    echo "gamemode creative ${player}"
    local px=60 pz=-300
    echo "tp ${player} $((px + 4)) -59 $((pz - 6))"
    sleep 3
    spawn_plate attacker "${px}" "${pz}"
    spawn_plate defender "${px}" "$((pz + 40))"
    echo "voidcraftdev ship list"
    sleep 2
    local ids a b id z best_a best_b
    ids="$(grep -oE 'active ships: .*' "${server_log}" | tail -1 | grep -oE 'ship#[0-9]+' | sed 's/ship#//')"
    for id in ${ids}; do
        note "LAYER ${id}"
        echo "voidcraftdev inspect ship ${id}"
        sleep 2
        z="$(after_marker "MARK LAYER ${id}" | grep -oE 'worldAnchor=WorldPoint\[x=[-0-9.eE+]+, y=[-0-9.eE+]+, z=[-0-9.eE+]+' | head -1 | sed 's/.*z=//')"
        [ -z "${z}" ] && continue
        if python3 -c "import sys; sys.exit(0 if abs(float('${z}') - (${pz} + 0.5)) < 4 else 1)"; then a="${id}"; fi
        if python3 -c "import sys; sys.exit(0 if abs(float('${z}') - (${pz} + 40.5)) < 4 else 1)"; then b="${id}"; fi
    done
    [ -n "${a:-}" ] && [ -n "${b:-}" ] || { note "ghost: plates not found (${ids})"; return; }
    local ax ay az bx by bz
    read -r ax ay az <<< "$(layer_of "${a}")"
    read -r bx by bz <<< "$(layer_of "${b}")"
    note "GHOST attacker ${a} at ${ax} ${ay} ${az}; defender ${b} at ${bx} ${by} ${bz}"
    echo "forceload add $((ax - 8)) $((az - 8)) $((ax + 8)) $((az + 8))"
    echo "forceload add $((bx - 8)) $((bz - 8)) $((bx + 8)) $((bz + 8))"
    sleep 2
    # The attacker: two generators, a conduit run, a beam facing the defender, a Tactical console.
    echo "setblock $((ax - 2)) ${ay} ${az} voidcraft:power_generator"
    echo "setblock $((ax + 2)) ${ay} ${az} voidcraft:power_generator"
    echo "fill $((ax - 1)) ${ay} ${az} $((ax + 1)) ${ay} ${az} voidcraft:power_conduit"
    echo "setblock ${ax} ${ay} $((az + 1)) voidcraft:power_conduit"
    echo "setblock ${ax} ${ay} $((az + 2)) voidcraft:power_conduit"
    echo "setblock ${ax} ${ay} $((az + 3)) voidcraft:beam_mount[facing=south]"
    echo "setblock ${ax} ${ay} $((az - 2)) voidcraft:tactical_console[facing=south]"
    # The defender: a stone block, and on its face toward her a shield emitter fed from its roof.
    echo "fill $((bx - 3)) ${by} $((bz - 2)) $((bx + 3)) $((by + 4)) $((bz + 3)) minecraft:stone"
    echo "setblock $((bx - 3)) $((by + 5)) ${bz} voidcraft:power_generator"
    echo "setblock $((bx + 3)) $((by + 5)) ${bz} voidcraft:power_generator"
    echo "fill $((bx - 2)) $((by + 5)) ${bz} $((bx + 2)) $((by + 5)) ${bz} voidcraft:power_conduit"
    echo "fill ${bx} $((by + 5)) $((bz - 3)) ${bx} $((by + 5)) $((bz - 1)) voidcraft:power_conduit"
    echo "fill ${bx} $((by + 3)) $((bz - 3)) ${bx} $((by + 4)) $((bz - 3)) voidcraft:power_conduit"
    echo "setblock ${bx} $((by + 2)) $((bz - 3)) voidcraft:shield_emitter"
    sleep 30
    echo "voidcraftdev inspect shield ${b}"
    echo "voidcraftdev inspect component ${a}"
    sleep 2
    d origin "${ax}" "$((ay - 1))" "${az}"
    d tpship 0.5 1.05 -3.5 0.5 1.6 -1.5
    d wait 30
    d slot 8
    d use 0 1 -2 north
    d shot 50-attacker-console
    local shot
    for shot in 1 2 3 4 5 6 7 8 9 10; do
        note "GHOST blind fire ${shot}"
        d press 32
        d wait 100
        d shot "51-blind-fire-${shot}"
        echo "voidcraftdev inspect shield ${b}"
        sleep 1
    done
    d close
    note "GHOST the defender's emitter removed"
    echo "setblock ${bx} $((by + 2)) $((bz - 3)) minecraft:air"
    sleep 5
    d use 0 1 -2 north
    for shot in 1 2 3; do
        note "GHOST unshielded fire ${shot}"
        d press 32
        d wait 100
        d shot "52-unshielded-fire-${shot}"
    done
    d close
    echo "voidcraftdev inspect component ${b}"
    sleep 2
    note "PHASE ghost done"
}

drive() {
    wait_server 'For help, type' 600 || { echo stop; return 0; }
    start_client
    wait_server "${player} joined the game" 900 || { echo stop; return 0; }
    local waited=0
    until grep -q "DRIVER JOINED" "${client_log}" || [ "${waited}" -ge 120 ]; do sleep 1; waited=$((waited + 1)); done
    echo "op ${player}"
    echo "time set noon"
    echo "gamerule doDaylightCycle false"
    echo "gamerule doWeatherCycle false"
    sleep 8
    start_recording
    for phase in ${phases}; do
        "phase_${phase}"
    done
    echo "voidcraftdev scenario stop"
    sleep 6
    echo "say MARKER-END"
    sleep 2
    echo stop
}

echo "==> dedicated server + client"
started_server=1
: > "${out_dir}/steps.txt"
drive | ./gradlew runServer --no-daemon --offline --console=plain -Dvoidcraft.devCommands=true \
    -Dvoidcraft.bridgeDiagnostics=true \
    2>&1 | tee -a "${server_log}" > /dev/null &
wait $!

ffmpeg_pid="$(grep -E '^FFMPEG_PID=' "${state_file}" | tail -1 | cut -d= -f2- || true)"
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 4
cp -f "${client_dir}"/screenshots/*.png "${out_dir}/" 2>/dev/null || true
echo "==> steps"
cat "${out_dir}/steps.txt"
