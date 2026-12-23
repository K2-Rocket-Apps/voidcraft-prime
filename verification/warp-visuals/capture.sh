#!/usr/bin/env bash
# Issue #43, ADR-0171 D9 and Amendment 8: the warp drive seen from a real client. A dedicated server and one real
# development client under Xvfb, in two parts.
#
# The poses (WARP_VISUALS_POSES): exact moments of every stage, held still by BoreshotWitness and photographed from the
# Halcyon's cockpit ahead and to the side, from the Endeavour's bridge at her main viewscreen and at her windows, and
# from outside on her hull; in normal, emergency, reduced motion, reduced flash, colour-safe and Fast (poses.py). The
# records up to each moment are made up by the witness; the conductor, the sky pass, the room light and the view are
# the mod's own. Every picture goes to build/reports/, and sheets.py puts them on contact sheets for the evidence.
#
# The warp (WARP_VISUALS_LIVE): the client's player stands on the Endeavour's bridge while she charges, spins up, flies
# the bore and drops out at Alpha Centauri, then watches her from outside as she warps back to Sol, every record the
# server's own. Stills are taken by Minecraft's own screenshot path (the space-visuals witness, copied in for the run
# and removed after); the transit is filmed off the Xvfb display with ffmpeg.
#
# What it does NOT show: the client runs on Mesa's software rasteriser, so nothing here is a frame time, and how good
# the pictures are is judged by looking at them. The script fails a frame that is blank, a stage that did not happen
# (it reads the server's own WARP- lines and the client's WARP-CLIENT lines), an OpenGL error, and a light map that is
# not the very same after the warp as before it.
#
# Usage: verification/warp-visuals/capture.sh
#   WARP_VISUALS_POSES    a pattern for the poses' names (default: all; "off" for none)
#   WARP_VISUALS_LIVE     0 to leave the real warp out (default 1)
#   WARP_VISUALS_SIZE     the client's window (default 1280x720, the prototype's)
#   WARP_VISUALS_MODS     a folder of mod jars to play with (Sodium, Iris), and maybe one shader pack (.zip) with its
#                         settings (.zip.txt), which is switched on for the poses called pack.* alone (default none)
#   WARP_VISUALS_HOLD     seconds to stay open after the poses for lines written into the client's
#                         boreshot-witness-control.txt by hand; ends early when boreshot-done is put beside it (default 0)
#   WARP_VISUALS_PROPS    extra -D properties for both JVMs (e.g. "-Dvoidcraft.warp.tunnel=off")
#   WARP_VISUALS_TAG      a suffix for the evidence directory
#   WARP_VISUALS_DISPLAY  the Xvfb display (default :82)
#   WARP_VISUALS_FILM     1 to film the transit with ffmpeg (default 1)
# Run nothing else under Gradle meanwhile.
set -euo pipefail

repository_root="$(cd "$(dirname "$0")/../.." && pwd)"
cd "${repository_root}"

tag="${WARP_VISUALS_TAG:-}"
report_dir="build/reports/warp-visuals${tag:+-${tag}}"
evidence_dir="verification/warp-visuals/captures${tag:+-${tag}}"
run_dir="run"
level_name="voidcraft-warp-visuals"
client_dir="${run_dir}/warp-visuals-witness"
control_file="${client_dir}/visuals-witness-control.txt"
player="WarpWitness"
display_number="${WARP_VISUALS_DISPLAY:-:82}"
film="${WARP_VISUALS_FILM:-1}"
poses="${WARP_VISUALS_POSES:-.}"
live="${WARP_VISUALS_LIVE:-1}"
size="${WARP_VISUALS_SIZE:-1280x720}"
hold="${WARP_VISUALS_HOLD:-0}"
boreshot_source="verification/warp-visuals/BoreshotWitness.java.txt"
warp_package="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/warp"
boreshot_destination="${warp_package}/BoreshotWitness.java"
warp_client="${warp_package}/WarpClient.java"
boreshot_control="${client_dir}/boreshot-witness-control.txt"
witness_source="verification/space-visuals/SpaceVisualsWitness.java.txt"
witness_destination="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/SpaceVisualsWitness.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
log_file="${report_dir}/server.log"
client_log="${report_dir}/client.log"
summary_file="${report_dir}/summary.txt"
props="${WARP_VISUALS_PROPS:-}"

mkdir -p "${report_dir}" "${run_dir}/config" "${client_dir}" "${evidence_dir}"
rm -rf "${run_dir}/${level_name}" "${client_dir}/screenshots"
printf 'eula=true\n' > "${run_dir}/eula.txt"
# A fast transit for the capture (WARP_VISUALS_SPLY, seconds a standard coil's light-year, default 6): about 37 s to
# Centauri on the Endeavour's light coils, long enough for every still of the transit at two seconds each.
printf 'enabled=true\nseconds_per_light_year=%s\narrival_standoff_metres=120000\narrival_speed=30\n' "${WARP_VISUALS_SPLY:-6}" \
    > "${run_dir}/config/voidcraft-warp.properties"
: > "${client_log}"
: > "${control_file}"
: > "${boreshot_control}"
: > "${log_file}"
: > "${summary_file}"
printf 'tutorialStep:none\npauseOnLostFocus:false\n' > "${client_dir}/options.txt"
rm -f "${client_dir}/config/voidcraft-accessibility.json"
rm -rf "${client_dir}/mods" "${client_dir}/shaderpacks" "${client_dir}/config/iris.properties"
pack=""
if [ -n "${WARP_VISUALS_MODS:-}" ]; then
    mkdir -p "${client_dir}/mods" "${client_dir}/shaderpacks" "${client_dir}/config"
    cp "${WARP_VISUALS_MODS}"/*.jar "${client_dir}/mods/"
    pack="$(cd "${WARP_VISUALS_MODS}" && ls ./*.zip 2>/dev/null | head -1 || true)"
    [ -z "${pack}" ] || cp "${WARP_VISUALS_MODS}/${pack}"* "${client_dir}/shaderpacks/"
    printf 'enableShaders=false\nshaderPack=%s\n' "${pack#./}" > "${client_dir}/config/iris.properties"
fi

backup_dir="$(mktemp -d)"
script_started="$(date +%s)"
started_by_us() {
    local age
    age="$(ps -o etimes= -p "$1" | tr -d ' ')"
    [ -n "${age}" ] && [ "${age}" -le "$(( $(date +%s) - script_started ))" ]
}
# This run's own programs only: started since it began, and working in this checkout. Another harness may be open beside it.
ours() {
    case "$(readlink "/proc/$1/cwd" 2>/dev/null)/" in "${repository_root}"/*) started_by_us "$1" ;; *) return 1 ;; esac
}
# What was started, a process or a whole group (-n) a line. "drive" runs in a shell of its own, so a variable would not do.
note() { printf '%s\n' "$1" >> "${backup_dir}/started"; }
stop_games() {
    local pid parent games=""
    for pid in $(pgrep -f -- "-Dfabric.dli.env=${1}" || true); do
        ours "${pid}" || continue
        games="${games} ${pid}"
        parent="$(ps -o ppid= -p "${pid}" | tr -d ' ')"
        kill -TERM "${pid}" 2>/dev/null || true
        if [ -n "${parent}" ] && ps -o args= -p "${parent}" | grep -q GradleDaemon && started_by_us "${parent}"; then
            kill -TERM "${parent}" 2>/dev/null || true
        fi
    done
    for pid in ${games}; do
        for _ in $(seq 1 20); do kill -0 "${pid}" 2>/dev/null || break; sleep 1; done
        kill -KILL "${pid}" 2>/dev/null || true
    done
    return 0
}
# The client, then the server if it is still there, then the screen, the film and Gradle, however the run ended.
restore() {
    local noted
    set +e
    stop_games client
    stop_games server
    if [ -f "${backup_dir}/started" ]; then
        tac "${backup_dir}/started" | while read -r noted; do
            ours "${noted#-}" && kill -TERM -- "${noted}" 2>/dev/null
        done
    fi
    rm -f "${witness_destination}" "${boreshot_destination}"
    [ -f "${backup_dir}/client-bootstrap" ] && cp "${backup_dir}/client-bootstrap" "${client_bootstrap}"
    [ -f "${backup_dir}/warp-client" ] && cp "${backup_dir}/warp-client" "${warp_client}"
    rm -rf "${backup_dir}"
}
trap restore EXIT

if [ -e "${witness_destination}" ] || [ -e "${boreshot_destination}" ] || grep -q "SpaceVisualsWitness.register()" "${client_bootstrap}"; then
    echo "FAIL: a previous space-visuals witness is still installed; restore it first" >&2
    exit 2
fi
cp "${client_bootstrap}" "${backup_dir}/client-bootstrap"
cp "${warp_client}" "${backup_dir}/warp-client"
cp "${witness_source}" "${witness_destination}"
cp "${boreshot_source}" "${boreshot_destination}"
python3 -I - "${client_bootstrap}" "${warp_client}" <<'PY'
import sys
def put(path, needle, more):
    text = open(path, encoding="utf-8").read()
    if text.count(needle) != 1:
        raise SystemExit(f"{needle!r} was not unique in {path}")
    open(path, "w", encoding="utf-8").write(text.replace(needle, needle + more, 1))
put(sys.argv[1], "public void onInitializeClient() {", "\n        SpaceVisualsWitness.register();"
    "\n        dev.voidcraft.adapter.fabric.client.warp.BoreshotWitness.register();")
put(sys.argv[2], "public static long now() {",
    "\n        if (BoreshotWitness.clock() != 0) {\n            return BoreshotWitness.clock();\n        }")
PY

server_port="$(python3 -I -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')"
cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level_name}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=6
simulation-distance=4
max-players=2
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

wait_for() {
    local file="$1" pattern="$2" timeout_seconds="$3" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        grep -qE -- "${pattern}" "${file}" && return 0
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

sequence=0
witness() {
    sequence=$((sequence + 1))
    printf '%s %s\n' "${sequence}" "$*" >> "${control_file}"
    wait_for "${client_log}" "VISUALS-WITNESS ${sequence} " 90
}

boreshot_sequence=0
boreshot() {
    boreshot_sequence=$((boreshot_sequence + 1))
    printf '%s %s\n' "${boreshot_sequence}" "$*" >> "${boreshot_control}"
    wait_for "${client_log}" "BORESHOT-WITNESS ${boreshot_sequence} " 90
}

shot() {
    local name="$1"
    witness shot "${name}" || true
    witness pixels "${name}" || true
}

ship=""
# The world anchor the spawn report names: "spawned as ship#N at cell(x, y, z)".
spawn_cell() {
    grep -oE "spawned as ship#[0-9]+ at cell\([-0-9]+, [-0-9]+, [-0-9]+\)" "${log_file}" | tail -1 \
        | grep -oE "\([-0-9]+, [-0-9]+, [-0-9]+\)" | tr -d '(),'
}

start_film() {
    [ "${film}" = "1" ] || return 0
    ffmpeg -loglevel error -y -f x11grab -framerate 20 -video_size "${size}" -i "${display_number}" \
        -c:v libx264 -preset veryfast -pix_fmt yuv420p "${evidence_dir}/$1.mp4" > "${report_dir}/ffmpeg-$1.log" 2>&1 &
    film_pid=$!
    note "${film_pid}"
}

stop_film() {
    [ -n "${film_pid:-}" ] || return 0
    kill -INT "${film_pid}" 2>/dev/null
    wait "${film_pid}" 2>/dev/null || true
    film_pid=""
}

# The poses, all of them written at once; the witness takes them one by one.
take_poses() {
    local last halcyon hx hy hz
    [ "${poses}" != "off" ] || return 0
    echo "==> the poses: ${poses}" >&2
    # On the far side of the Endeavour from where the side views look: she would stand in them, black against the bore.
    echo "execute in voidcraft:space run voidcraftdev ship spawn halcyon 480 64 40000"
    for _ in $(seq 1 120); do
        [ "$(grep -cE "spawned as ship#[0-9]+ at cell" "${log_file}")" -ge 2 ] && break
        sleep 2
    done
    halcyon="$(grep -oE "spawned as ship#[0-9]+" "${log_file}" | tail -1 | grep -oE '[0-9]+$')"
    read -r hx hy hz <<< "$(spawn_cell)"
    # Over her bridge, near enough for her main viewscreen to draw, and for the client to be sent both ships whole.
    echo "gamemode spectator ${player}"
    echo "execute in voidcraft:space run tp ${player} ${cx}.5 $((cy + 27)) $((cz + 10)).5"
    sleep 15
    python3 -I verification/warp-visuals/poses.py 1 "${ship}" "${cx}" "${cy}" "${cz}" "${halcyon}" "${hx}" "${hy}" \
        "${hz}" "${poses}" ${pack:+pack} > "${boreshot_control}"
    last="$(tail -1 "${boreshot_control}" | cut -d' ' -f1)"
    boreshot_sequence="${last}"
    wait_for "${client_log}" "BORESHOT-WITNESS ${last} " 5400 || echo "==> the poses did not finish" >&2
    for _ in $(seq 1 "${hold}"); do
        [ -e "${client_dir}/boreshot-done" ] && break
        sleep 1
    done
    [ "${hold}" = 0 ] || boreshot_sequence="$(tail -1 "${boreshot_control}" | cut -d' ' -f1)"
    # From here the records and the clock are the game's own again, whatever was typed by hand.
    boreshot camera player || true
    boreshot live || true
    echo "gamemode creative ${player}"
}

wait_ready() {
    for _ in $(seq 1 30); do
        echo "voidcraftdev warp ${ship} inspect"
        sleep 3
        grep -qE "warp ship#${ship}: READY" "${log_file}" && break
    done
}

# Stands the player in front of one of her consoles at Sol, where she faces +z, so a model cell is the spawn cell
# plus its own offset, and right-clicks it: model cell of the console, then the cell to stand in.
open_console() {
    local mx=$1 my=$2 mz=$3 sx=$4 sz=$5
    # tp's "facing" aims from the feet: the target is lowered by the eye height (1.62 m) so the eyes look at the
    # console's centre.
    echo "execute in voidcraft:space run tp ${player} $((cx + sx)).5 $((cy + my)) $((cz + sz)).5 facing $((cx + mx)).5 $((cy + my - 2)).88 $((cz + mz)).5"
    sleep 3
    witness usecross || true
    sleep 2
}

# WARP_VISUALS_UI=1: every order through the warp panel's own keys, from the console that gives it, as a crew would.
ui_warp() {
    echo "==> the star map: a contact, a sighted planet, its model and GO THERE" >&2
    # A drone 400 m off her starboard side, for her sensors to hold and the map to draw.
    echo "execute in voidcraft:space run voidcraftdev ship spawn drone $((cx + 400)) ${cy} ${cz}"
    sleep 12
    # Aboard, the camera keeps to the ship's frame and a harness cannot turn it; above her, in open space, it can.
    echo "execute in voidcraft:space run tp ${player} ${cx}.5 $((cy + 30)) $((cz + 10)).5 0 0"
    sleep 4
    witness look voidcraft:sol/earth || true
    sleep 2
    witness hidegui off || true
    shot 16-earth-bracketed
    witness sight || true
    sleep 1
    shot 17-earth-sighted
    witness aim 0 4 || true
    open_console -2 2 16 -2 14
    start_film 15-star-map
    witness click NAV || true
    sleep 1
    witness click STAR_MAP || true
    # The 3D map opens on the sighted Earth: the camera settles on the system, then glides down to her.
    sleep 1
    witness screen star-map || true
    shot 18a-star-map-3d-system
    sleep 1.2
    shot 18b-star-map-gliding-down
    sleep 2.5
    shot 18c-star-map-earth-close-up
    sleep 3
    shot 18d-star-map-earth-turning
    # A press on empty space (bottom left, clear of the cards): she glides back out.
    witness mouse 12 290 || true
    sleep 1
    shot 19a-star-map-gliding-out
    sleep 2.5
    shot 19b-star-map-system-again
    sleep 1
    stop_film
    witness close || true
    sleep 0.5
    witness close || true
    sleep 1

    echo "==> the Helm: ARM from the warp panel" >&2
    open_console -2 2 16 -2 14
    witness screen helm || true
    shot 20-helm-console
    witness click NAV || true
    sleep 1
    shot 21-helm-nav-page
    witness click WARP || true
    sleep 1
    witness screen warp-helm || true
    shot 22-warp-panel-before-arm
    witness click ARM || true
    sleep 5
    shot 23-warp-panel-charging
    witness close || true
    sleep 0.5
    witness close || true
    sleep 1
    shot 02-charging-hud

    echo "==> the Captain: the systems display's warp line and W" >&2
    open_console 0 2 12 0 10
    witness screen captain || true
    shot 24-captain-display-warp-line
    witness key 87 || true
    sleep 1
    shot 25-warp-panel-captain
    witness close || true
    sleep 0.5
    witness close || true
    sleep 1

    echo "==> Engineering: CONFIRM once the field is full" >&2
    open_console 5 2 14 3 14
    witness screen engineering || true
    shot 26-engineering-console
    witness click WARP || true
    sleep 1
    shot 27-warp-panel-engineering-charging
    wait_ready
    shot 28-warp-panel-engineering-ready
    witness click CONFIRM || true
    sleep 2
    shot 29-warp-panel-engineering-confirmed
    witness close || true
    sleep 0.5
    witness close || true
    sleep 1
    shot 03-field-ready-hud

    echo "==> the Helm: ENGAGE" >&2
    open_console -2 2 16 -2 14
    witness click NAV || true
    sleep 1
    witness click WARP || true
    sleep 1
    shot 30-warp-panel-helm-ready
    start_film 10-sol-to-centauri
    witness click ENGAGE || true
    sleep 0.4
    shot 31-warp-panel-engaging
    witness close || true
    sleep 0.2
    witness close || true
    # Still at the Helm (an order needs its console in reach), looking up over it at the main viewscreen.
    echo "execute as ${player} at @s run tp @s ~ ~ ~ 0 -8"
    sleep 0.4
}

drive() {
    wait_for "${log_file}" 'For help, type' 600 || { echo "stop"; return 0; }
    echo "==> spawning the Endeavour in voidcraft:space" >&2
    echo "execute in voidcraft:space run voidcraftdev ship spawn endeavour 600 64 40000"
    wait_for "${log_file}" "spawned as ship#[0-9]+ at cell" 900 || { echo "stop"; return 0; }
    ship="$(grep -oE "spawned as ship#[0-9]+" "${log_file}" | tail -1 | grep -oE '[0-9]+$')"
    read -r cx cy cz <<< "$(spawn_cell)"

    echo "==> starting the client on ${display_number}" >&2
    Xvfb "${display_number}" -screen 0 "${size}x24" -nolisten tcp > "${report_dir}/xvfb.log" 2>&1 &
    note $!
    sleep 2
    # shellcheck disable=SC2086
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain ${props} \
        --args="--gameDir ${repository_root}/${client_dir} --width ${size%x*} --height ${size#*x} --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${client_log}" 2>&1 < /dev/null &
    note "-$!"
    wait_for "${client_log}" 'VISUALS-WITNESS JOINED' 900 || { echo "stop"; return 0; }
    echo "op ${player}"
    echo "gamemode creative ${player}"
    sleep 2
    take_poses
    [ "${live}" = "1" ] || { echo "stop"; return 0; }
    # On her bridge, facing her bow (+z), behind the Helm and in front of the Captain's chair.
    echo "execute in voidcraft:space run tp ${player} ${cx}.5 $((cy + 2)) $((cz + 10)).5 0 0"
    sleep 12
    witness hidegui on || true
    witness aim 0 4 || true
    sleep 2
    shot 01-bridge-at-sol
    witness hidegui off || true
    boreshot anchor "${ship}" "${cx}" "${cy}" "${cz}" || true

    echo "voidcraftdev residency"
    echo "voidcraftdev space activity"
    echo "execute in voidcraft:space run forceload query"
    echo "voidcraftdev nav plan ${ship} confirm voidcraft:centauri fastest"
    sleep 3
    if [ "${WARP_VISUALS_UI:-0}" = "1" ]; then
        ui_warp
    else
        echo "voidcraftdev warp ${ship} arm"
        sleep 6
        shot 02-charging-hud
        wait_ready
        shot 03-field-ready-hud
        echo "voidcraftdev warp ${ship} confirm"
        sleep 3
        start_film 10-sol-to-centauri
        witness hidegui on || true
        # The jump is seen, and filmed, by the player's own eyes on her bridge: they must stay on her deck, keep
        # looking at the main viewscreen, and never see it blank.
        boreshot eyes jump "${ship}" || true
        echo "voidcraftdev warp ${ship} engage"
        sleep 1.6
    fi
    witness hidegui on || true
    witness warp spin-up || true
    shot 04-spin-up
    wait_for "${log_file}" "WARP-DEPART ship=ship#${ship}" 60 || true
    witness report transit-0 || true
    sleep 2
    witness report transit-2 || true
    # A hazard, fired now: turbulence (a wave runs down the bore and the alarm sounds).
    echo "voidcraftdev warp ${ship} hazard turbulence 150000"
    sleep 0.4
    shot 07a-turbulence
    sleep 1
    witness warp transit || true
    shot 05-transit-viewscreen
    boreshot eyes off || true
    # Aboard, the player's own view keeps to the ship's frame and a harness cannot turn it, so for these three the
    # witness's own camera looks; the records are the server's and the clock is the client's.
    boreshot camera "${ship}" 3.4 3.7 11.2 68 4 || true
    shot 06-transit-bridge-side
    boreshot camera "${ship}" 5.5 13.5 -14 -8 4 || true
    shot 07b-transit-on-her-hull
    boreshot camera "${ship}" 26 24 -52 -24 -14 || true
    shot 07c-transit-behind-her
    boreshot camera player || true
    witness hidegui off || true
    shot 07-transit-hud
    # Still under way: every still since the bridge's was of the transit.
    witness warp transit-last-still || true
    witness report transit-late || true
    witness hidegui on || true
    # The drop-out too is the player's own.
    boreshot eyes drop-out "${ship}" || true
    wait_for "${log_file}" "WARP-ARRIVE ship=ship#${ship}" 120 || true
    # Who holds the space level's chunks after an arrival (Issue #43's post-arrival stalls).
    echo "voidcraftdev residency"
    echo "voidcraftdev space activity"
    echo "execute in voidcraft:space run forceload query"
    sleep 0.3
    witness warp drop-out || true
    shot 08-drop-out
    sleep 3
    witness warp arrived || true
    boreshot eyes off || true
    boreshot camera "${ship}" 5.5 13.5 -14 -8 4 || true
    shot 09-arrived-centauri
    boreshot camera player || true
    stop_film

    echo "==> watching her warp home from outside" >&2
    # She dropped out coasting down the lane; All Stop, and wait for her to come under the bubble's speed limit.
    echo "voidcraftdev helm ${ship} stop"
    sleep 20
    for _ in $(seq 1 30); do
        echo "voidcraftdev warp ${ship} inspect"
        sleep 3
        grep -qE "warp ship#${ship}: IDLE" "${log_file}" && break
    done
    echo "voidcraftdev nav plan ${ship} confirm voidcraft:sol fastest"
    sleep 3
    echo "voidcraftdev warp ${ship} arm"
    for _ in $(seq 1 30); do
        echo "voidcraftdev warp ${ship} inspect"
        sleep 3
        grep -cE "warp ship#${ship}: READY" "${log_file}" | grep -q '^[2-9]' && break
    done
    echo "voidcraftdev warp ${ship} confirm"
    sleep 1
    # Her pose last of all: she may still be coasting from her drop-out, so the observer is put beside her only now.
    echo "voidcraftdev inspect flight ${ship}"
    sleep 3
    read -r px py pz <<< "$(grep -oE '9 pose: at \([-0-9.]+, [-0-9.]+, [-0-9.]+\)' "${log_file}" | tail -1 \
        | grep -oE '\([-0-9.]+, [-0-9.]+, [-0-9.]+\)' | tr -d '(),')"
    # 170 m from her toward Alpha Centauri's star (down the lane, +x -z), a little above, looking back at her: the star
    # is behind the observer, so she is seen on her sunlit side.
    echo "execute in voidcraft:space run tp ${player} $(python3 -c "print(${px} + 120)") $(python3 -c "print(${py} + 25)") $(python3 -c "print(${pz} - 120)") facing ${px} ${py} ${pz}"
    # Long enough for her hull to reach the observer's client after the teleport.
    sleep 10
    shot 11-outside-before
    start_film 12-outside-departure
    echo "voidcraftdev warp ${ship} engage"
    wait_for "${log_file}" "WARP-EVENT ship=ship#${ship} kind=DEPART" 60 || true
    sleep 0.2
    shot 13-outside-departure-flash
    sleep 0.6
    shot 14-outside-departure-streak
    sleep 3
    stop_film
    witness report done || true
    echo "stop"
}

echo "==> booting the server" >&2
set +e
# Sol is 40 km off: with its heat and radiation on, the run would be about a burning hull (ADR-0180).
# shellcheck disable=SC2086
drive | ./gradlew runServer -Dvoidcraft.environment=off --no-daemon --console=plain \
    -Dvoidcraft.devCommands=true ${props} 2>&1 | tee -a "${log_file}"
status="${PIPESTATUS[1]}"
set -e
stop_games client
printf 'SERVER_EXIT=%s\n' "${status}" >> "${summary_file}"

python3 -I verification/warp-visuals/judge.py "${report_dir}" "${client_dir}/screenshots" "${evidence_dir}" \
    "${boreshot_control}" "${poses}" "${live}"
