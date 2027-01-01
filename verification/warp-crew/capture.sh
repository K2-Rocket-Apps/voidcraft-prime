#!/usr/bin/env bash
# ADR-0171 Amendment 3: the crew stay aboard when she leaves warp. A dedicated server and one real development client
# under Xvfb; the client's player stands in survival on the Endeavour's bridge while she warps from Sol to Alpha
# Centauri at the default arrival speed (120 m/s), then warps home and is ordered ABORT mid-transit (an emergency
# drop-out, 40 m/s). After each drop-out the server is asked, at 1, 5 and 15 s, where the player is and where the hull
# is (`data get entity`, `inspect flight`'s pose line), and judge.py decides whether the player stayed aboard.
# The owner's playtest of 2026-11-22: both times the player was put aboard and the hull flew on without them.
#
# Usage: verification/warp-crew/capture.sh
#   WARP_VISUALS_PROPS    extra -D properties for both JVMs (e.g. "-Dvoidcraft.warp.tunnel=off")
#   WARP_VISUALS_TAG      a suffix for the evidence directory
#   WARP_VISUALS_DISPLAY  the Xvfb display (default :82)
#   WARP_VISUALS_FILM     1 to film the transit with ffmpeg (default 1)
# Run nothing else under Gradle meanwhile.
set -euo pipefail

repository_root="$(cd "$(dirname "$0")/../.." && pwd)"
cd "${repository_root}"

tag="${WARP_VISUALS_TAG:-}"
report_dir="build/reports/warp-crew${tag:+-${tag}}"
evidence_dir="verification/warp-crew/results${tag:+-${tag}}"
run_dir="run"
level_name="voidcraft-warp-crew"
client_dir="${run_dir}/warp-crew-witness"
control_file="${client_dir}/visuals-witness-control.txt"
player="WarpWitness"
display_number="${WARP_VISUALS_DISPLAY:-:81}"
film="${WARP_VISUALS_FILM:-0}"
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
# A fast transit for the capture (WARP_VISUALS_SPLY, default 2): 2 s a standard-coil light-year (the Endeavour's light coils: about 12 s to Centauri).
printf 'enabled=true\nseconds_per_light_year=%s\narrival_standoff_metres=120000\n' "${WARP_VISUALS_SPLY:-2}" \
    > "${run_dir}/config/voidcraft-warp.properties"
: > "${client_log}"
: > "${control_file}"
: > "${log_file}"
: > "${summary_file}"
printf 'gamma:1.0\ntutorialStep:none\n' > "${client_dir}/options.txt"

backup_dir="$(mktemp -d)"
script_started="$(date +%s)"
clients_before=" $( (pgrep -f -- '-Dfabric.dli.env=client' || true) | tr '\n' ' ')"
started_by_us() {
    local age
    age="$(ps -o etimes= -p "$1" | tr -d ' ')"
    [ -n "${age}" ] && [ "${age}" -le "$(( $(date +%s) - script_started ))" ]
}
stop_client() {
    local pid parent
    [ -n "${client_group:-}" ] && kill -TERM "-${client_group}" 2>/dev/null
    for pid in $(pgrep -f -- '-Dfabric.dli.env=client' || true); do
        case "${clients_before}" in *" ${pid} "*) continue ;; esac
        started_by_us "${pid}" || continue
        parent="$(ps -o ppid= -p "${pid}" | tr -d ' ')"
        kill -TERM "${pid}" 2>/dev/null
        if [ -n "${parent}" ] && ps -o args= -p "${parent}" | grep -q GradleDaemon && started_by_us "${parent}"; then
            kill -TERM "${parent}" 2>/dev/null
        fi
    done
}
restore() {
    set +e
    stop_client
    [ -n "${film_pid:-}" ] && kill -INT "${film_pid}" 2>/dev/null
    [ -n "${xvfb_pid:-}" ] && kill "${xvfb_pid}" 2>/dev/null
    rm -f "${witness_destination}"
    [ -f "${backup_dir}/client-bootstrap" ] && cp "${backup_dir}/client-bootstrap" "${client_bootstrap}"
    rm -rf "${backup_dir}"
}
trap restore EXIT

if [ -e "${witness_destination}" ] || grep -q "SpaceVisualsWitness.register()" "${client_bootstrap}"; then
    echo "FAIL: a previous space-visuals witness is still installed; restore it first" >&2
    exit 2
fi
cp "${client_bootstrap}" "${backup_dir}/client-bootstrap"
cp "${witness_source}" "${witness_destination}"
python3 -I - "${client_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
text = open(path, encoding="utf-8").read()
needle = "public void onInitializeClient() {"
if text.count(needle) != 1:
    raise SystemExit("client bootstrap initializer signature was not unique")
open(path, "w", encoding="utf-8").write(text.replace(needle, needle + "\n        SpaceVisualsWitness.register();", 1))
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
    ffmpeg -loglevel error -y -f x11grab -framerate 20 -video_size 1600x900 -i "${display_number}" \
        -c:v libx264 -preset veryfast -pix_fmt yuv420p "${evidence_dir}/$1.mp4" > "${report_dir}/ffmpeg-$1.log" 2>&1 &
    film_pid=$!
}

stop_film() {
    [ -n "${film_pid:-}" ] || return 0
    kill -INT "${film_pid}" 2>/dev/null
    wait "${film_pid}" 2>/dev/null || true
    film_pid=""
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


# Where the player and the hull are, three times over 15 s, each reading marked in the server log for judge.py.
measure() {
    local label="$1"
    for at in 1 5 15; do
        case "${at}" in 1) sleep 1 ;; 5) sleep 4 ;; 15) sleep 10 ;; esac
        echo "say MEASURE ${label} ${at}"
        echo "data get entity ${player} Pos"
        echo "voidcraftdev inspect flight ${ship}"
        sleep 1
        echo "say MEASURED ${label} ${at}"
    done
}

wait_idle() {
    for _ in $(seq 1 40); do
        echo "voidcraftdev warp ${ship} inspect"
        sleep 3
        [ "$(grep -cE "warp ship#${ship}: IDLE" "${log_file}")" -ge "$1" ] && break
    done
}

wait_ready_n() {
    for _ in $(seq 1 30); do
        echo "voidcraftdev warp ${ship} inspect"
        sleep 3
        [ "$(grep -cE "warp ship#${ship}: READY" "${log_file}")" -ge "$1" ] && break
    done
}

drive() {
    wait_for "${log_file}" 'For help, type' 600 || { echo "stop"; return 0; }
    echo "==> spawning the Endeavour in voidcraft:space" >&2
    echo "execute in voidcraft:space run voidcraftdev ship spawn endeavour 600 64 40000"
    wait_for "${log_file}" "spawned as ship#[0-9]+ at cell" 900 || { echo "stop"; return 0; }
    ship="$(grep -oE "spawned as ship#[0-9]+" "${log_file}" | tail -1 | grep -oE '[0-9]+$')"
    read -r cx cy cz <<< "$(spawn_cell)"

    echo "==> starting the client on ${display_number}" >&2
    Xvfb "${display_number}" -screen 0 1600x900x24 -nolisten tcp > "${report_dir}/xvfb.log" 2>&1 &
    xvfb_pid=$!
    sleep 2
    # shellcheck disable=SC2086
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain ${props} \
        --args="--gameDir ${repository_root}/${client_dir} --width 1600 --height 900 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${client_log}" 2>&1 < /dev/null &
    client_group="$(ps -o pgid= -p $! | tr -d ' ')"
    wait_for "${client_log}" 'VISUALS-WITNESS JOINED' 900 || { echo "stop"; return 0; }
    echo "op ${player}"
    echo "gamemode survival ${player}"
    sleep 2
    # On her bridge, facing her bow (+z), behind the Helm and in front of the Captain's chair.
    echo "execute in voidcraft:space run tp ${player} ${cx}.5 $((cy + 2)) $((cz + 10)).5 0 0"
    sleep 12
    measure sol

    echo "==> Sol to Alpha Centauri, arriving at the default 120 m/s" >&2
    echo "voidcraftdev nav plan ${ship} confirm voidcraft:centauri fastest"
    sleep 3
    echo "voidcraftdev warp ${ship} arm"
    wait_ready_n 1
    echo "voidcraftdev warp ${ship} confirm"
    sleep 2
    echo "voidcraftdev warp ${ship} engage"
    wait_for "${log_file}" "WARP-ARRIVE ship=ship#${ship}" 180 || true
    shot 01-arrived
    measure arrival
    shot 02-arrived-15s

    echo "==> home to Sol, and ABORT mid-transit: an emergency drop-out" >&2
    wait_idle 1
    echo "voidcraftdev nav plan ${ship} confirm voidcraft:sol fastest"
    sleep 3
    echo "voidcraftdev warp ${ship} arm"
    wait_ready_n 2
    echo "voidcraftdev warp ${ship} confirm"
    sleep 2
    echo "voidcraftdev warp ${ship} engage"
    wait_for "${log_file}" "WARP-DEPART ship=ship#${ship} request=2" 60 || {
        echo "Second departure missing, stopping the warp witness" >&2
        echo "stop"
        return 1
    }
    sleep 4
    echo "voidcraftdev warp ${ship} abort"
    wait_for "${log_file}" "WARP-DROPOUT ship=ship#${ship}" 120 || true
    shot 03-dropped-out
    measure dropout
    shot 04-dropped-out-15s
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
stop_client
printf 'SERVER_EXIT=%s\n' "${status}" >> "${summary_file}"
shots="${client_dir}/screenshots"
[ -d "${shots}" ] && cp "${shots}"/*.png "${evidence_dir}/" 2>/dev/null || true
cp "${log_file}" "${report_dir}/server-full.log"
python3 -I verification/warp-crew/judge.py "${log_file}" "${client_log}" | tee -a "${summary_file}" "${evidence_dir}/summary.txt"
exit "${PIPESTATUS[0]}"
