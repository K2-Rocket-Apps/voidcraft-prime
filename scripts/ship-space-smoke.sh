#!/usr/bin/env bash
#
# Issue #745's live check of `/voidcraftdev ship space` and `ship overworld`: a dedicated server and one real development client under
# Xvfb. Judged by scripts/ship-space-judge.py from the server's own replies:
#
#   1. carried: a fixture plate is assembled in the Overworld, the client's player (creative: an open plate in space is
#      vacuum, which kills a survival player without a suit, as it should) is put on her deck, and
#      `ship space here` is run as that player. The same ship id then answers `inspect flight` in voidcraft:space, the
#      player's dimension is voidcraft:space, the player stands where they stood on her deck (their offset from her
#      anchor is the same before and after, to 1.5 m), they are not flung (three samples over 6 s within 3 m of each
#      other), and they do not die;
#   2. console: a second plate, with nobody aboard, is sent from the console with `ship space <id> x y z`, and her pose
#      in space is at the named point (to 1 m);
#   1b. back: the same player runs `ship overworld here` in space; she returns to where she left (to 1 m) and the
#      player stands on her deck again in the Overworld, alive;
#   3. refused: sending her again is refused because she is already in space, and `ship space here` from the console
#      is refused;
#   4. home: `ship overworld <id>` from the console, with no point, returns the uncrewed ship to where she left.
#
# What it does NOT establish: a ship larger than the fixture plate, a crash mid-move (there is no recovery by design),
# frame times.
#
# Environment:
#   SHIP_SPACE_DISPLAY   X display for the client (default :83)
#
# Usage: scripts/ship-space-smoke.sh
# Exit:  0 only when every assertion holds. Shares Gradle's build outputs: run nothing else under Gradle meanwhile.

set -uo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
export PATH="${JAVA_HOME}/bin:${PATH}"

report_dir="build/reports/runtime"
log_file="${report_dir}/ship-space-smoke.log"
summary_file="${report_dir}/ship-space-smoke.txt"
run_dir="run"
client_dir="run/ship-space-client"
level_name="voidcraft-ship-space-smoke"
display_number="${SHIP_SPACE_DISPLAY:-:83}"
player="ShipSpace"
plate_x=8
plate_y=-60
plate_z=8
second_x=40
console_target="150200.5 300 9000.5"

mkdir -p "${report_dir}" "${run_dir}" "${client_dir}"
rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${log_file}"
: > "${summary_file}"

server_port="$(python3 - <<'PY'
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
view-distance=10
simulation-distance=6
max-players=2
online-mode=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

client_pid=""
cleanup() {
    local pid
    for pid in $(pgrep java; pgrep -f gradlew); do
        if tr '\0' '\n' < "/proc/${pid}/environ" 2>/dev/null | grep -qx "DISPLAY=${display_number}"; then
            kill "${pid}" 2>/dev/null
        fi
    done
    [ -n "${client_pid}" ] && kill "${client_pid}" 2>/dev/null
    pkill -f "Xvfb ${display_number} " 2>/dev/null
    sleep 5
}
trap cleanup EXIT

wait_for_line() {
    local pattern="$1"
    local timeout_seconds="$2"
    local waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if grep -qE -- "${pattern}" "${log_file}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

start_client() {
    printf 'renderDistance:10\nonboardAdvancementTutorial:false\ntutorialStep:none\n' > "${client_dir}/options.txt"
    command -v Xvfb >/dev/null 2>&1 || { echo "say SHIPSPACE NOCLIENT xvfb-missing"; return; }
    Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${report_dir}/ship-space-xvfb.log" 2>&1 &
    sleep 2
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${repository_root}/${client_dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${report_dir}/ship-space-client.log" 2>&1 &
    client_pid=$!
}

mark() {
    echo "say SHIPSPACE MARK $1"
    sleep 1
}

# The newest `active ships:` id that is not in the given list.
newest_ship() {
    local known="$1"
    grep -oE 'active ships:.*' "${log_file}" | tail -1 | grep -oE 'ship#[0-9]+' | grep -oE '[0-9]+' \
        | while read -r id; do
            case " ${known} " in *" ${id} "*) ;; *) echo "${id}" ;; esac
        done | tail -1
}

player_sample() {
    mark "$1"
    echo "data get entity ${player} Dimension"
    echo "data get entity ${player} Pos"
    echo "data get entity ${player} Health"
    sleep 2
}

drive() {
    wait_for_line 'For help, type' 300 || { echo "stop"; return 0; }
    echo "execute in minecraft:overworld run forceload add -32 -32 96 96"
    start_client
    if wait_for_line "${player} joined the game" 480; then
        echo "op ${player}"
        echo "gamemode creative ${player}"
        sleep 5
    else
        echo "say SHIPSPACE NOCLIENT join-timeout"
    fi

    # 1. carried.
    echo "voidcraftdev ship spawnfixture ${plate_x} ${plate_y} ${plate_z}"
    wait_for_line 'Voidcraft developer test ship assembled' 60 || true
    sleep 25
    echo "voidcraftdev ship list"
    sleep 2
    local carried
    carried="$(newest_ship "")"
    if [ -z "${carried}" ]; then echo "say SHIPSPACE NOSHIP carried"; echo "stop"; return 0; fi
    echo "say SHIPSPACE SHIP carried ${carried}"
    echo "execute in minecraft:overworld run tp ${player} $((plate_x)).5 $((plate_y + 1)).2 $((plate_z)).5"
    sleep 6
    mark before
    echo "voidcraftdev inspect flight ${carried}"
    sleep 2
    player_sample before-player
    echo "execute as ${player} at @s run voidcraftdev ship space here"
    sleep 15
    mark carried-status
    echo "voidcraftdev ship space status"
    sleep 2
    mark after
    echo "voidcraftdev inspect flight ${carried}"
    sleep 2
    player_sample after1
    sleep 2
    player_sample after2
    sleep 2
    player_sample after3

    # 1b. back: the same player, still aboard in space, brings her home with `ship overworld here`.
    mark back-before
    echo "voidcraftdev inspect flight ${carried}"
    sleep 2
    echo "execute as ${player} at @s run voidcraftdev ship overworld here"
    sleep 15
    mark back-status
    echo "voidcraftdev ship space status"
    sleep 2
    mark back-pose
    echo "voidcraftdev inspect flight ${carried}"
    sleep 2
    player_sample back1
    sleep 4
    player_sample back2

    # 2. console.
    echo "voidcraftdev ship spawnfixture ${second_x} ${plate_y} ${plate_z}"
    sleep 30
    echo "voidcraftdev ship list"
    sleep 2
    local uncrewed
    uncrewed="$(newest_ship "${carried}")"
    if [ -z "${uncrewed}" ]; then echo "say SHIPSPACE NOSHIP console"; echo "stop"; return 0; fi
    echo "say SHIPSPACE SHIP console ${uncrewed}"
    echo "voidcraftdev ship space ${uncrewed} ${console_target}"
    sleep 15
    mark console-status
    echo "voidcraftdev ship space status"
    sleep 2
    mark console-pose
    echo "voidcraftdev inspect flight ${uncrewed}"
    sleep 2

    # 3. refused.
    mark refused-again
    echo "voidcraftdev ship space ${uncrewed}"
    sleep 2
    mark refused-here
    echo "voidcraftdev ship space here"
    sleep 2

    # 4. home from the console: no point, so to where `ship space` took her from.
    echo "voidcraftdev ship overworld ${uncrewed}"
    sleep 15
    mark home-status
    echo "voidcraftdev ship space status"
    sleep 2
    mark home-pose
    echo "voidcraftdev inspect flight ${uncrewed}"
    sleep 2
    mark done
    echo "stop"
}

drive | ./gradlew runServer -Dvoidcraft.devCommands=true --console=plain 2>&1 | tee "${log_file}"
status="${PIPESTATUS[1]}"

{
    echo "# ship space live smoke (Issue #745)"
    echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host: $(uname -srm)"
    echo "commit: $(git rev-parse --short HEAD)$(git diff --quiet || echo '+dirty')"
    echo "gradleExitStatus: ${status}"
} >> "${summary_file}"

python3 scripts/ship-space-judge.py "${log_file}" "${console_target}" | tee -a "${summary_file}"
verdict="${PIPESTATUS[0]}"
if [ "${status}" -ne 0 ]; then
    echo "FAIL: runServer exited with status ${status}" | tee -a "${summary_file}"
    verdict=1
fi
exit "${verdict}"
