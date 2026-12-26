#!/usr/bin/env bash
#
# Live check of weather, snow, space dust and planet skies: a dedicated server started twice on one world and one real
# development client under Xvfb, which joins again after the restart. `scripts/world-weather-judge.py` prints PASS or
# FAIL per assertion from the server's own answers and from the client's rain level, frames and particles.
#
#   first boot, started in clear weather
#     leak     Earth's weather is turned on and off while the client is on Luna, in the Nether, in space and on Earth
#     sky      Luna's and Mars's clouds, sunrise colours and moon, and the Sun's size over each
#     climb    rain over Earth photographed at y 250, 300, 350, 400, 450, 500 and 5,000: the fraction of pixels that
#              move between two frames of a still sky is the snow or rain being drawn
#     ship     a real ship held still in snow at y 200 gathers snow on her deck, and at y 700 gathers none; at y 450
#              in rain nothing splashes on her
#     fire     a survival player set on fire under a roof is put out by the rain at y 280 and burns on at y 480
#     dust     no space mote is drawn in a black room, once in a ship and once in world blocks; the control is a black
#              wall seen from open space, where the same measure has to find them
#   second boot, started while it rains on Earth
#     snow     a ship and a roof of world blocks at y 500 in space (above y 400, where the_void is cold enough for snow),
#              and a roof on Luna and one on Mars, gather no snow; the server says none of the three worlds is raining
#
# What it does NOT show: the client runs on Mesa's software rasteriser, so nothing here is a frame time, and Sodium and
# Iris are only there when WORLD_WEATHER_MODS names a directory holding their jars.
#
# Environment:
#   WORLD_WEATHER_DISPLAY   X display for the client (default :78)
#   WORLD_WEATHER_MODS      a directory of extra client mod jars for this run
#   WORLD_WEATHER_EVIDENCE  a tag: keeps the frames and the verdict under verification/world-weather/<tag>/
#
# It shares Gradle's build outputs: run nothing else under Gradle meanwhile.
# Usage: scripts/world-weather-smoke.sh
# Exit:  0 only when every assertion holds.
set -uo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime/world-weather"
summary_file="${report_dir}/summary.txt"
client_log="${report_dir}/client.log"
run_dir="run"
level_name="voidcraft-world-weather-smoke"
client_dir="${run_dir}/world-weather-client"
control_file="${client_dir}/wx-control.txt"
player="WeatherWitness"
display_number="${WORLD_WEATHER_DISPLAY:-:78}"
witness_source="verification/world-weather/WorldWeatherWitness.java.txt"
client_package="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
witness_destination="${client_package}/WorldWeatherWitness.java"
client_bootstrap="${client_package}/VoidcraftClientBootstrap.java"
log_file=""

command -v Xvfb > /dev/null 2>&1 || { echo "FAIL: Xvfb is missing" >&2; exit 2; }
if [ -e "${witness_destination}" ] || grep -q "WorldWeatherWitness.register()" "${client_bootstrap}"; then
    echo "FAIL: a previous world weather witness is still installed; restore it first" >&2
    exit 2
fi

rm -rf "${run_dir:?}/${level_name}" "${report_dir}" "${client_dir}"
mkdir -p "${report_dir}" "${client_dir}/mods" "${run_dir}/${level_name}/datapacks/wx/data/wx/predicates"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${control_file}"
: > "${client_log}"
printf '{"pack": {"pack_format": 15, "description": "world weather check"}}\n' \
    > "${run_dir}/${level_name}/datapacks/wx/pack.mcmeta"
printf '{"condition": "minecraft:weather_check", "raining": true}\n' \
    > "${run_dir}/${level_name}/datapacks/wx/data/wx/predicates/raining.json"
printf 'renderDistance:8\nonboardAdvancementTutorial:false\ntutorialStep:none\npauseOnLostFocus:false\nskipMultiplayerWarning:true\n' \
    > "${client_dir}/options.txt"
if [ -n "${WORLD_WEATHER_MODS:-}" ]; then
    cp "${WORLD_WEATHER_MODS}"/*.jar "${client_dir}/mods/" || exit 2
fi
server_port="$(python3 -I -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')"
printf '127.0.0.1:%s\n' "${server_port}" > "${client_dir}/wx-server.txt"
cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level_name}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=8
simulation-distance=6
max-players=2
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

backup_dir="$(mktemp -d)"
export WORLD_WEATHER_RUN="$$-$(date +%s)"
cleanup() {
    set +e
    local pid
    # Loom keeps the arguments off both command lines, so this run's client and server are known by their environment.
    for pid in $(pgrep java; pgrep -f gradlew); do
        if { tr '\0' '\n' < "/proc/${pid}/environ"; } 2>/dev/null | grep -qx "WORLD_WEATHER_RUN=${WORLD_WEATHER_RUN}"; then
            kill "${pid}" 2>/dev/null
        fi
    done
    sleep 3
    [ -f "${report_dir}/xvfb.pid" ] && kill "$(cat "${report_dir}/xvfb.pid")" 2>/dev/null
    rm -f "${witness_destination}" "${report_dir}/xvfb.pid"
    cp "${backup_dir}/client-bootstrap" "${client_bootstrap}" && rm -rf "${backup_dir}"
}
cp "${client_bootstrap}" "${backup_dir}/client-bootstrap"
trap cleanup EXIT
trap 'exit 143' TERM INT HUP # without this a run that is stopped from outside leaves its client and server behind
cp "${witness_source}" "${witness_destination}"
python3 -I - "${client_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
text = open(path, encoding="utf-8").read()
needle = "public void onInitializeClient() {"
if text.count(needle) != 1:
    raise SystemExit("client bootstrap initializer signature was not unique")
open(path, "w", encoding="utf-8").write(text.replace(needle, needle + "\n        WorldWeatherWitness.register();", 1))
PY

wait_for() {
    local file="$1" pattern="$2" timeout_seconds="$3" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        grep -qE -- "${pattern}" "${file}" && return 0
        grep -q '^BUILD FAILED' "${file}" && break
        sleep 1
        waited=$((waited + 1))
    done
    echo "say WX TIMEOUT ${pattern//[^A-Za-z0-9 ]/ }"
    return 1
}

sequence_file="${report_dir}/sequence"
echo 0 > "${sequence_file}"
witness() {
    local sequence
    sequence=$(($(cat "${sequence_file}") + 1))
    echo "${sequence}" > "${sequence_file}"
    printf '%s %s\n' "${sequence}" "$*" >> "${control_file}"
    wait_for "${client_log}" "WX-WITNESS ${sequence} " 120
}

mark() {
    echo "say WX MARK $1"
    sleep 1
}

# Waits until the server has run this many more ticks, however slowly it runs.
wait_ticks() {
    local asked first now
    echo "time query gametime"
    sleep 2
    first="$(grep -oE 'The time is [0-9]+' "${log_file}" | tail -1 | grep -oE '[0-9]+')"
    for asked in $(seq 1 200); do
        sleep 5
        echo "time query gametime"
        sleep 1
        now="$(grep -oE 'The time is [0-9]+' "${log_file}" | tail -1 | grep -oE '[0-9]+')"
        [ $((now - first)) -ge "$1" ] && return
    done
    echo "say WX TIMEOUT ticks"
}

stand() {
    echo "execute in $1 run tp ${player} $2 $3 $4"
    sleep "${5:-10}"
}

# Takes the snow off a box and says how many blocks of it there were.
count_snow() {
    mark "snow-$1"
    echo "execute in $2 run fill $3 $4 $5 $6 $7 $8 air replace snow"
    sleep 2
}

raining() {
    local world
    mark "server-$1"
    for world in minecraft:overworld voidcraft:space voidcraft:luna voidcraft:mars; do
        echo "say WX ASKED $1 ${world}"
        echo "execute in ${world} if predicate wx:raining run say WX RAINING $1 ${world}"
    done
    sleep 2
}

ship_id=""
engine_id=""
ax=0
ay=0
az=0
# Reads where the ship's blocks are kept: her frame's anchor is a shipyard position, and her plate is the layer it is in.
read_frame() {
    echo "voidcraftdev inspect ship ${ship_id}"
    sleep 3
    read -r ax ay az wx wy wz <<< "$(python3 -I - "${log_file}" <<'PY'
import math, re, sys
n = r"(-?[0-9.eE+-]+)"
log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
found = re.findall(r"frame: ShipFrame\[.*?modelAnchor=ModelPoint\[x=" + n + ", y=" + n + ", z=" + n
                   + r"\], worldAnchor=WorldPoint\[x=" + n + ", y=" + n + ", z=" + n + r"\]", log)
print(*[math.floor(float(v)) for v in found[-1]] if found else [0] * 6)
PY
)"
}

# Builds a real ship at a point of a world, holds her still, and lays a 15 x 15 deck over her plate.
build_ship() {
    local world="$1" x="$2" y="$3" z="$4" before waited=0
    before="$(grep -c 'Voidcraft developer test ship assembled' "${log_file}")"
    echo "execute in ${world} run voidcraftdev ship spawnfixture ${x} ${y} ${z}"
    while [ "$(grep -c 'Voidcraft developer test ship assembled' "${log_file}")" -le "${before}" ] \
            && [ "${waited}" -lt 60 ]; do
        sleep 1
        waited=$((waited + 1))
    done
    engine_id="$(grep -oE 'assembled: Valkyrien Skies ship [0-9]+' "${log_file}" | tail -1 | grep -oE '[0-9]+$')"
    echo "vs set-static @v[id=${engine_id}] true"
    sleep 20
    echo "voidcraftdev ship list"
    sleep 2
    # The ship just built has the highest number, wherever the list puts her.
    ship_id="$(grep -oE 'active ships:.*' "${log_file}" | tail -1 | grep -oE 'ship#[0-9]+' | grep -oE '[0-9]+' \
        | sort -n | tail -1)"
    read_frame
    echo "execute in ${world} run fill $((ax - 7)) ${ay} $((az - 7)) $((ax + 7)) ${ay} $((az + 7)) stone"
    sleep 3
    echo "say WX SHIP ${1} engine ${engine_id} ship ${ship_id} deck ${ax} ${ay} ${az}"
}

deck_snow() {
    count_snow "$1" "$2" $((ax - 7)) "$((ay + 1))" $((az - 7)) $((ax + 7)) "$((ay + 1))" $((az + 7))
}

start_client() {
    Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${report_dir}/xvfb.log" 2>&1 &
    echo $! > "${report_dir}/xvfb.pid"
    sleep 2
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${repository_root}/${client_dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${client_log}" 2>&1 < /dev/null &
}

# Sets the player on fire in lava under a roof, moves them up into the rain, and says how many ticks they burn before
# and after some seconds of it. Lava lights a fire of 300 ticks. The effects keep them alive and near that height, and
# put nothing out.
burn() {
    stand minecraft:overworld 300 99 300 8
    echo "fill 296 98 296 304 103 304 stone hollow"
    echo "setblock 300 99 300 lava"
    echo "effect give ${player} minecraft:fire_resistance 120 0 true"
    echo "effect give ${player} minecraft:slow_falling 120 0 true"
    echo "gamemode survival ${player}"
    stand minecraft:overworld 300 99 300 4
    mark "lit-$1"
    echo "data get entity ${player} Fire"
    stand minecraft:overworld 300 "$1" 300 3
    mark "burn-$1"
    echo "data get entity ${player} Fire"
    echo "data get entity ${player} Pos[1]"
    sleep 1
    echo "gamemode creative ${player}"
    echo "effect clear ${player}"
}

leak() {
    local world="$1" tag="$2" y="$3"
    stand "${world}" 200 "${y}" 200 12
    witness rain-start
    echo "weather thunder"
    sleep 12
    [ "${tag}" = luna ] && raining toggled
    echo "weather clear"
    sleep 12
    witness rain "leak-${tag}"
}

first_boot() {
    wait_for "${log_file}" 'For help, type' 600 || { echo "stop"; return 0; }
    echo "gamerule doDaylightCycle false"
    echo "gamerule doWeatherCycle false"
    echo "gamerule doImmediateRespawn true" # a death must not leave the death screen in every later picture
    echo "gamerule commandModificationBlockLimit 4000000"
    echo "time set 6000"
    echo "weather clear"
    start_client
    wait_for "${client_log}" 'WX-WITNESS JOINED' 900 || { echo "stop"; return 0; }
    echo "op ${player}"
    echo "gamemode creative ${player}"
    sleep 5

    leak voidcraft:luna luna 300
    leak minecraft:the_nether nether 200
    leak voidcraft:space space 500
    leak minecraft:overworld earth 250

    # Skies. The moon is straight overhead at 18,000, and full on the first night.
    local world
    for world in luna mars; do
        stand "voidcraft:${world}" 200 380 200 15
        witness sky "${world}"
        witness aim 0 -90
        sleep 2
        # The Sun's square alone: brighter than this on Luna's black sky, and on Mars's tan one.
        case "${world}" in luna) witness lit luna-sun 100 ;; mars) witness lit mars-sun 230 ;; esac
        witness shot "${world}-sun"
        witness aim 0 15
        sleep 2
        witness shot "${world}-noon"
        echo "time set 18000"
        sleep 3
        witness aim 0 -90
        sleep 2
        witness lit "${world}-midnight" 100
        witness shot "${world}-midnight"
        echo "time set 6000"
    done

    # The climb, in snow so that any height would show it.
    echo "weather rain"
    stand minecraft:overworld 8 250 8 12
    echo "fillbiome -48 0 -48 63 319 63 minecraft:snowy_plains"
    sleep 5
    witness aim 0 -20
    local y
    for y in 250 300 350 400 450 500 5000; do
        stand minecraft:overworld 8 "${y}" 8 6
        witness motion "climb-${y}"
        witness shot "climb-${y}"
    done

    # A ship in that snow, below the clouds' reach and above it, then in rain.
    stand minecraft:overworld 8 206 8 6
    build_ship minecraft:overworld 8 200 8
    wait_ticks 1200
    deck_snow ship-low minecraft:overworld
    echo "execute in minecraft:overworld run vs teleport @v[id=${engine_id}] 8 700 8"
    stand minecraft:overworld 8 706 8 8
    witness aim 0 40
    witness shot ship-high
    read_frame
    echo "say WX HEIGHT ship-high ${wy}"
    deck_snow ship-high-before minecraft:overworld
    wait_ticks 1200
    deck_snow ship-high minecraft:overworld
    stand minecraft:overworld 408 250 408 8
    echo "execute in minecraft:overworld run vs teleport @v[id=${engine_id}] 408 450 408"
    stand minecraft:overworld 408 453 408 8
    witness rain-start
    sleep 8
    witness rain splash-450
    # The same ship below the clouds' reach: the rain that does splash.
    echo "execute in minecraft:overworld run vs teleport @v[id=${engine_id}] 408 250 408"
    stand minecraft:overworld 408 253 408 8
    witness rain-start
    sleep 8
    witness rain splash-250

    burn 480
    burn 280

    # Dust: a black room round the player, first a ship's, then world blocks.
    stand voidcraft:space 2000 500 2000 8
    build_ship voidcraft:space 2000 490 2000
    echo "execute in voidcraft:space run fill $((ax - 10)) ${ay} $((az - 10)) $((ax + 10)) $((ay + 20)) $((az + 10)) black_concrete hollow"
    sleep 8
    read_frame
    # The room's middle in the world: her anchor moved when the room changed her centre of mass.
    stand voidcraft:space "${wx}.5" "$((wy + 1))" "${wz}.5" 8
    dust hull-room
    stand voidcraft:space 2400 499 2400 8
    echo "execute in voidcraft:space run fill 2368 482 2420 2432 518 2420 black_concrete"
    sleep 5
    witness aim 0 0
    sleep 2
    witness specks open-space 6
    witness shot open-space
    stand voidcraft:space 2200 500 2200 8
    echo "execute in voidcraft:space run fill 2190 490 2190 2210 510 2210 black_concrete hollow"
    sleep 5
    dust block-room

    echo "weather rain"
    sleep 12
    raining before-restart
    echo "save-all flush"
    sleep 8
    echo "stop"
}

dust() {
    local yaw
    for yaw in 0 90 180 270; do
        witness aim "${yaw}" 0
        sleep 2
        witness specks "$1-${yaw}" 6
    done
    witness shot "$1"
}

second_boot() {
    local joins waited=0
    joins="$(grep -c 'WX-WITNESS JOINED' "${client_log}")"
    wait_for "${log_file}" 'For help, type' 600 || { echo "stop"; return 0; }
    raining after-restart
    while [ "$(grep -c 'WX-WITNESS JOINED' "${client_log}")" -le "${joins}" ]; do
        sleep 1
        waited=$((waited + 1))
        [ "${waited}" -lt 240 ] || { echo "say WX TIMEOUT rejoin"; echo "stop"; return 0; }
    done
    sleep 5

    # Above y 400 in space, where the_void is cold enough: a ship, and a roof of world blocks.
    stand voidcraft:space 3000 506 3000 8
    build_ship voidcraft:space 3000 500 3000
    echo "say WX HEIGHT space-ship ${wy}"
    echo "execute in voidcraft:space run fill 3020 500 3000 3043 500 3023 stone"
    witness rain-start
    wait_ticks 1200
    witness rain space-in-rain
    deck_snow space-ship voidcraft:space
    count_snow space-roof voidcraft:space 3020 501 3000 3043 501 3023

    local world
    for world in luna mars; do
        stand "voidcraft:${world}" 200 366 200 12
        echo "execute in voidcraft:${world} run fill 188 360 188 211 360 211 stone"
        witness rain-start
        wait_ticks 600
        witness rain "${world}-in-rain"
        count_snow "${world}-roof" "voidcraft:${world}" 188 361 188 211 361 211
    done
    mark done
    echo "stop"
}

status=0
for boot in first second; do
    log_file="${report_dir}/server-${boot}.log"
    : > "${log_file}"
    echo "==> ${boot} boot" >&2
    "${boot}_boot" | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true 2>&1 \
        | tee -a "${log_file}" > /dev/null
    [ "${PIPESTATUS[1]}" -eq 0 ] || { echo "FAIL: the ${boot} boot's server did not exit cleanly" >&2; status=1; }
done

{
    echo "# world weather live check"
    echo "commit: $(git rev-parse --short HEAD)"
    echo "client mods:$(cd "${client_dir}/mods" && ls | sed 's/^/ /' | tr -d '\n')"
} > "${summary_file}"
python3 -I scripts/world-weather-judge.py "${report_dir}" | tee -a "${summary_file}"
[ "${PIPESTATUS[0]}" -eq 0 ] || status=1
if [ -n "${WORLD_WEATHER_EVIDENCE:-}" ]; then
    evidence="verification/world-weather/${WORLD_WEATHER_EVIDENCE}"
    mkdir -p "${evidence}"
    cp "${summary_file}" "${evidence}/summary.txt"
    python3 -I - "${client_dir}/screenshots" "${evidence}" <<'PY'
import os, sys
from PIL import Image
for name in sorted(os.listdir(sys.argv[1])):
    Image.open(os.path.join(sys.argv[1], name)).convert("RGB").resize((640, 360)).save(
        os.path.join(sys.argv[2], name[:-4] + ".jpg"), quality=80)
PY
fi
exit "${status}"
