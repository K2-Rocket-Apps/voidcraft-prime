#!/usr/bin/env bash
#
# Master plan Phase 9's live acceptance for the single-seat Halcyon (ADR-0129, ADR-0130, ADR-0131): one real
# development client flies, fights and leaves her Conn seat on a real dedicated server, and every beat is judged from
# the server's own output by scripts/solo-shuttle-judge.py, PASS or FAIL per assertion.
#
# WHO DOES WHAT
#
#   * The pilot is a real development client, username Pilot, connected over TCP with --quickPlayMultiplayer. The
#     harness copied into it for this run (verification/solo-shuttle/SoloPilot.java.txt) is the pilot's hands: it
#     right-clicks the seat with MultiPlayerGameMode.useItemOn and holds and clicks keys through Minecraft's own
#     KeyMapping, so every packet the server receives is one a player's input would have sent. No screen is ever
#     opened: everything is the seat's own keys (ADR-0130 D6).
#   * This script decides WHEN, by appending one action a line to the client's solo-control.txt and waiting for the
#     harness to say it did it. The server console does what a player cannot do with keys, and what the judge needs
#     to read: it starts the scenario as the player (`execute as Pilot`), lands one shield hit off her nose
#     (`voidcraftdev shield hit`), cuts her plant (`fill`), moves, kills and kicks the pilot, and asks the `inspect`
#     questions whose answers the judge reads.
#
# THE BEATS (each a "say SOLO-..." marker in the server log)
#
#   seat     she is built, the pilot sits, and her one CONN station has his session and a lease;
#   axis-*   fourteen stick axes from the seat's keys (the keys fly, ADR-0130 Amendment 1: W/S pitch, A/D yaw,
#            Q/E roll, Space/Ctrl lift and lower; and the Helm's arrows and Z C beside them): while each is held, the
#            Helm's stick holds that axis at full deflection under his lease, and the hull's velocity or turn rate
#            moves the way that axis says;
#   throttle F twice then R once move the lever down and back up (F stepped it down in G's place, ADR-0130 Am. 1);
#   pips     F6 puts 8 pips on her engines, F9 balances them;
#   shields  keypad 8 focuses her forward shield: the six Engineering allocation requests go out, none is refused;
#   lock     Y (or U) designates the drone and her lock completes;
#   fire     the left mouse button fires a bank and the right a torpedo salvo, both answered on the fire-result log;
#   hit      one real impact off her nose drains her forward face, and the pilot's own client sees it drop;
#   release  Backspace held gives up control and leaves him seated; a tap takes it back;
#   stand    with her plant cut out (no generation), holding Sneak stands him up within 20 ticks and frees the station;
#   resit    he sits again with her plant still dead;
#   dimension a teleport to the overworld ends the seat and frees the station;
#   death    `kill` ends it, and he sits again after respawning;
#   kick     a disconnect ends it, and nothing is left holding the station.
#
# WHAT IS TEMPORARY, AND RESTORED ON EXIT: SoloPilot.java and its one registration line in the client bootstrap.
#
# Usage: scripts/solo-shuttle-smoke.sh
# Needs: JDK 17, Xvfb, libX11 and libXtst. Takes about ten minutes.
# Exit:  0 only when every assertion in scripts/solo-shuttle-judge.py holds.

set -euo pipefail
export PYTHONDONTWRITEBYTECODE=1

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

out_dir="${SOLO_SHUTTLE_OUT:-build/reports/solo-shuttle}"
server_log="${out_dir}/server.log"
client_log="${out_dir}/client.log"
state_file="${out_dir}/state.txt"
run_dir="run"
client_dir="${repository_root}/run/solo-client"
control_file="${client_dir}/solo-control.txt"
level_name="voidcraft-solo-shuttle"
display_number="${SOLO_SHUTTLE_DISPLAY:-:94}"
player="Pilot"

harness_src="verification/solo-shuttle/SoloPilot.java.txt"
harness_dst="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/seat/SoloPilot.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

mkdir -p "${out_dir}" "${run_dir}" "${client_dir}"
backup_dir="$(mktemp -d)"

restore() {
    set +e
    if [ -f "${state_file}" ]; then
        client_group="${client_group:-$(grep -E '^CLIENT_GROUP=' "${state_file}" | tail -1 | cut -d= -f2-)}"
        xvfb_pid="${xvfb_pid:-$(grep -E '^XVFB_PID=' "${state_file}" | tail -1 | cut -d= -f2-)}"
    fi
    [ -n "${client_group:-}" ] && kill -TERM "-${client_group}" 2>/dev/null && sleep 5 \
        && kill -KILL "-${client_group}" 2>/dev/null
    [ -n "${xvfb_pid:-}" ] && kill "${xvfb_pid}" 2>/dev/null
    pkill -f -- "-Dfabric.dli.config=${repository_root}/.gradle/loom-cache/launch.cfg -Dfabric.dli.env=server" \
        2>/dev/null
    rm -f "${harness_dst}"
    [ -f "${backup_dir}/client-bootstrap" ] && cp "${backup_dir}/client-bootstrap" "${client_bootstrap}"
    rm -rf "${backup_dir}"
}
trap restore EXIT
trap 'exit 143' TERM
trap 'exit 130' INT

if [ -e "${harness_dst}" ] || grep -q "SoloPilot.register()" "${client_bootstrap}"; then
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
                    "public void onInitializeClient() {\n        dev.voidcraft.adapter.fabric.client.seat.SoloPilot.register();",
                    1)
open(path, "w").write(text)
PY
grep -q "SoloPilot.register()" "${client_bootstrap}" || {
    echo "could not register the temporary harness: the client bootstrap's initializer changed" >&2
    exit 2
}

echo "==> compiling once, so the server and client launches below do not race to"
./gradlew classes --no-daemon --console=plain -q

rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${state_file}"
: > "${control_file}"
: > "${server_log}"
: > "${client_log}"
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
cat > "${client_dir}/options.txt" <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:10
simulationDistance:8
narrator:0
tutorialStep:none
joinedFirstServer:true
OPTIONS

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
pilot_seq=0
# One pilot action, without waiting: the harness logs "SOLOPILOT <n> done ..." when it has done it.
pilot_start() {
    pilot_seq=$((pilot_seq + 1))
    printf '%s %s\n' "${pilot_seq}" "$*" >> "${control_file}"
}
pilot_wait() {
    if ! wait_log "${client_log}" "SOLOPILOT ${pilot_seq} done" "${1:-60}"; then
        echo "say SOLO-PILOT-TIMEOUT-${pilot_seq}"
    fi
}
# One pilot action, waited for. Its "done" line is kept in the state file for the judge.
pilot() {
    pilot_start "$@"
    pilot_wait 90
    grep -aoE "SOLOPILOT ${pilot_seq} done .*" "${client_log}" | tail -1 >> "${state_file}" || true
}
pilot_said() { grep -aoE "SOLOPILOT ${pilot_seq} done .*" "${client_log}" | tail -1 | cut -d' ' -f4-; }
beat() { printf 'BEAT %s\n' "$1" >> "${state_file}"; echo "say SOLO-$1"; sleep 0.5; }
inspect() { echo "voidcraftdev inspect $1 $(recall SHIP)"; sleep 1.2; }

start_client() {
    echo "==> starting Xvfb ${display_number} and the development client" >&2
    Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out_dir}/xvfb.log" 2>&1 &
    xvfb_pid=$!
    sleep 2
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${client_dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${client_log}" 2>&1 < /dev/null &
    client_pid=$!
    sleep 1
    client_group="$(ps -o pgid= -p "${client_pid}" 2>/dev/null | tr -d ' ' || true)"
    remember CLIENT_GROUP "${client_group}"
    remember XVFB_PID "${xvfb_pid}"
}

# One stick axis: the stick centred first (X, all-stop: no brake, so the judge compares readings, not one), the flight
# chain read once before the key goes down, then the key held six seconds (120 ticks, past both readings) with the
# chain read twice while it is, about 1.5 s apart.
axis() {
    local name="$1" key="$2"
    pilot holdmap key.voidcraft.helm.all_stop 30
    sleep 1
    beat "AXIS-${name}"
    inspect flight
    if [[ "${key}" == map:* ]]; then
        pilot_start holdmap "${key#map:}" 120
    else
        pilot_start hold "${key}" 120
    fi
    wait_log "${client_log}" "SOLOPILOT ${pilot_seq} holding" 20 || true
    sleep 0.8
    echo "say SOLO-AXIS-${name}-A"; sleep 0.3
    inspect flight
    echo "say SOLO-AXIS-${name}-B"; sleep 0.3
    inspect flight
    pilot_wait 30
}

drive() {
    wait_log "${server_log}" 'For help, type' 400 || { echo stop; return 0; }
    start_client
    wait_log "${server_log}" "${player} joined the game" 400 || { echo "say SOLO-NO-CLIENT"; echo stop; return 0; }
    sleep 8
    echo "op ${player}"
    echo "gamemode creative ${player}"
    sleep 1

    # ------------------------------------------------------------ seat: built, and sat in
    echo "execute as ${player} at ${player} run voidcraftdev space go"
    sleep 12
    echo "execute as ${player} at ${player} run voidcraftdev scenario solo"
    sleep 40
    pilot find
    local found ship chair
    found="$(pilot_said)"
    ship="$(sed -n 's/.*ship=\([0-9-]*\).*/\1/p' <<< "${found}")"
    chair="$(sed -n 's/.*chair=\([0-9,-]*\).*/\1/p' <<< "${found}")"
    [ -n "${ship}" ] && [ -n "${chair}" ] || { echo "say SOLO-NO-HALCYON"; echo stop; return 0; }
    # The client knows her by Valkyrien Skies' id; every console command names her by Voidcraft's, which the
    # scenario logs as it assembles her.
    local server_ship
    server_ship="$(grep -aoE 'Halcyon assembled as Halcyon=ship#[0-9]+' "${server_log}" | tail -1 | grep -oE '[0-9]+$')"
    [ -n "${server_ship}" ] || { echo "say SOLO-NO-HALCYON"; echo stop; return 0; }
    remember CLIENT_SHIP "${ship}"
    remember SHIP "${server_ship}"
    remember CHAIR "${chair}"
    beat SHIPS
    echo "voidcraftdev ship list"
    sleep 1
    beat SEAT-BEFORE
    inspect station
    pilot boardsit
    sleep 2
    # ADR-0140: Conn defaults to fighter. Select capital with the actual mode key before the legacy axis beats.
    pilot window
    local window
    window="$(sed -n 's/.*window=\([0-9]*\).*/\1/p' <<< "$(pilot_said)")"
    python3 - "${display_number}" "${window}" <<'PYINPUT' >&2
import importlib.util
import sys
spec = importlib.util.spec_from_file_location("fighter_input", "verification/halcyon-fighter-flight/run.py")
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)
module.XInput(sys.argv[1], int(sys.argv[2])).tap("F10")
PYINPUT
    sleep 1
    beat SEATED
    inspect station
    pilot status

    # ------------------------------------------------------------ lock, fire, torpedo
    beat LOCK
    pilot click y
    sleep 2
    inspect lock
    if ! grep -aqE "state=(LOCKED|ACQUIRING)" <(sed -n '/SOLO-LOCK$/,$p' "${server_log}"); then
        pilot click u
        sleep 2
    fi
    local polls=0
    while [ "${polls}" -lt 30 ]; do
        echo "say SOLO-LOCK-POLL"; sleep 0.3
        inspect lock
        sleep 1
        grep -aqE "state=LOCKED |->LOCKED cause=" <(tail -40 "${server_log}") && break
        polls=$((polls + 1))
    done
    beat FIRE
    pilot click mouse-left
    sleep 6
    beat TORPEDO
    pilot click mouse-right
    sleep 6
    pilot shot solo-after-fire

    # ------------------------------------------------------------ a hit off her nose
    pilot holdmap key.voidcraft.helm.all_stop 30
    sleep 1
    beat HIT-BEFORE
    inspect shield
    pilot status
    pilot nose
    local nose
    nose="$(pilot_said | sed -n 's/^nose //p')"
    beat HIT
    echo "voidcraftdev shield hit $(recall SHIP) ${nose} 320"
    sleep 2
    beat HIT-AFTER
    inspect shield
    sleep 1
    pilot status
    pilot shot solo-after-hit

    # ------------------------------------------------------------ release and take back
    beat RELEASE
    pilot hold backspace 26
    sleep 1
    beat RELEASED
    inspect station
    pilot status
    beat TAKE
    pilot hold backspace 2
    sleep 1
    beat TAKEN
    inspect station

    # ------------------------------------------------------------ the fourteen stick axes
    axis up space
    axis down left.control
    axis pitch-up s
    axis pitch-down w
    axis yaw-port a
    axis yaw-starboard d
    axis roll-port q
    axis roll-starboard e
    axis pitch-up-arrow up
    axis pitch-down-arrow down
    axis yaw-port-arrow left
    axis yaw-starboard-arrow right
    axis roll-port-z z
    axis roll-starboard-c map:key.voidcraft.helm.roll_right
    pilot holdmap key.voidcraft.helm.all_stop 40
    sleep 1

    # ------------------------------------------------------------ throttle, pips and shields
    beat THROTTLE-0
    inspect flight
    pilot click f
    sleep 0.6
    pilot click f
    sleep 1
    beat THROTTLE-1
    inspect flight
    pilot click r
    sleep 1
    beat THROTTLE-2
    inspect flight
    pilot click r
    sleep 1
    beat PIPS-ENGINES
    pilot click f6
    sleep 1
    inspect flight
    beat PIPS-BALANCE
    pilot click f9
    sleep 1
    inspect flight
    beat SHIELDS
    pilot click keypad.8
    sleep 2
    beat SHIELDS-DONE

    # ------------------------------------------------------------ blackout, then stand up
    local cx cy cz
    IFS=, read -r cx cy cz <<< "$(recall CHAIR)"
    beat BLACKOUT
    echo "execute in voidcraft:space run fill $((cx - 1)) $((cy - 2)) $((cz - 14)) $((cx + 1)) $((cy - 2)) $((cz - 13)) air"
    local dark=0
    while [ "${dark}" -lt 20 ]; do
        sleep 1
        pilot status
        pilot_said | grep -q " generation=0" && break
        dark=$((dark + 1))
    done
    inspect power
    beat STAND
    pilot stand
    sleep 1
    beat STOOD
    inspect station
    pilot status

    # ------------------------------------------------------------ the other ways a seat ends
    beat RESIT
    pilot boardsit
    sleep 1
    inspect station
    beat DIMENSION
    echo "execute in minecraft:overworld run tp ${player} 0 -50 0"
    sleep 3
    beat DIMENSION-AFTER
    inspect station
    pilot status
    pilot goto
    pilot boardsit
    sleep 1
    beat RESIT-2
    inspect station
    beat DEATH
    echo "kill ${player}"
    sleep 3
    beat DEATH-AFTER
    inspect station
    pilot respawn
    pilot goto
    pilot boardsit
    sleep 1
    beat RESIT-3
    inspect station
    beat KICK
    echo "kick ${player} solo smoke disconnect"
    sleep 3
    beat KICK-AFTER
    inspect station
    beat END
    sleep 2
    echo "stop"
}

echo "==> dedicated server: build the Halcyon, connect the pilot, fly and fight from the seat"
set +e
drive | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true \
    -Dvoidcraft.bridgeDiagnostics=true 2>&1 | tee -a "${server_log}" > /dev/null &
wait $!
set -e

echo "==> judging"
python3 scripts/solo-shuttle-judge.py "${server_log}" "${state_file}" "${out_dir}/summary.txt"
