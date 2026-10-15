#!/usr/bin/env bash
# ADR-0126's visual acceptance capture: a dedicated server and one real development client under Xvfb, stood at
# named viewpoints in voidcraft:space, each photographed by Minecraft's own screenshot path.
#
# The viewpoints are worked out from the server's own game time and the default pack's orbits, so "Earth at
# 2 R" is two of Earth's drawn radii from where the server says Earth is now. The client turns itself to face
# a body by the direction the server sent it (the witness's `look`), so a shot is aimed by the same data the
# sky is drawn from.
#
# What it does NOT show: the client runs on Mesa's software rasteriser, so nothing here is a frame time, and a
# shader driver on a real GPU may differ. Whether the pictures are *good* is judged by looking at them; the
# script only fails a frame that is blank or a step that did not happen.
#
# Usage: verification/space-visuals/capture.sh
#   SPACE_VISUALS_PROPS  extra -D properties for both JVMs, e.g. "-Dvoidcraft.space.cubeBodies=off"
#   SPACE_VISUALS_TAG    a suffix for the shot names and the evidence directory (default: none)
#   SPACE_VISUALS_DISPLAY  the Xvfb display (default :94)
set -euo pipefail

repository_root="$(cd "$(dirname "$0")/../.." && pwd)"
cd "${repository_root}"

tag="${SPACE_VISUALS_TAG:-}"
report_dir="build/reports/space-visuals${tag:+-${tag}}"
evidence_dir="verification/space-visuals/captures${tag:+-${tag}}"
run_dir="run"
level_name="voidcraft-space-visuals"
client_dir="${run_dir}/space-visuals-witness"
control_file="${client_dir}/visuals-witness-control.txt"
player="VisualsWitness"
display_number="${SPACE_VISUALS_DISPLAY:-:94}"
witness_source="verification/space-visuals/SpaceVisualsWitness.java.txt"
witness_destination="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/SpaceVisualsWitness.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
log_file="${report_dir}/server.log"
client_log="${report_dir}/client.log"
summary_file="${report_dir}/summary.txt"
props="${SPACE_VISUALS_PROPS:-}"

mkdir -p "${report_dir}" "${run_dir}" "${client_dir}" "${evidence_dir}"
rm -rf "${run_dir}/${level_name}" "${client_dir}/screenshots"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${client_log}"
: > "${control_file}"
: > "${log_file}"
: > "${summary_file}"

# The tracking datapack: its tick function teleports the camera to the tracked viewpoint for the current game tick
# (viewpoint.py's `track`), so close views hold their place beside a planet moving at orbital speed.
pack_dir="${run_dir}/${level_name}/datapacks/space-visuals-track"
mkdir -p "${pack_dir}/data/vis/functions" "${pack_dir}/data/minecraft/tags/functions"
printf '{"pack": {"pack_format": 15, "description": "space visuals capture tracking"}}\n' > "${pack_dir}/pack.mcmeta"
printf '{"values": ["vis:tick"]}\n' > "${pack_dir}/data/minecraft/tags/functions/tick.json"
printf 'execute store result score #t vis run time query gametime\nfunction vis:track\n' \
    > "${pack_dir}/data/vis/functions/tick.mcfunction"
: > "${pack_dir}/data/vis/functions/track.mcfunction"
aim_file="${report_dir}/aim.txt"

backup_dir="$(mktemp -d)"
# The client runs in a single-use Gradle daemon that Gradle forks outside the client's process group, so killing the
# group leaves the client JVM and its daemon running (three runs left 9 GB behind and the fourth was killed for memory).
# Stop the development client JVMs this run started, and each one's daemon if this run started that too: never a
# client or daemon that was already running when the script began (another harness, or a developer's own).
script_started="$(date +%s)"
# pgrep exits 1 when nothing matches, which set -e and pipefail would take for a failure.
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

# Ask the server its game time; read it back with read_game_time. Two steps, because the command must go to the
# server's console (this function's stdout) and the answer comes back through its log.
ask_game_time() {
    echo "time query gametime"
    sleep 2
}
read_game_time() {
    grep -oE 'The time is [0-9]+' "${log_file}" | tail -1 | grep -oE '[0-9]+'
}

# Where to stand: "<x> <y> <z>" for a named viewpoint, computed from the default pack at a game time.
viewpoint() {
    python3 -I verification/space-visuals/viewpoint.py "$1" "$2"
}

shoot() {
    local name="$1"
    sleep "${2:-5}"
    witness sky "${name}" || true
    witness shot "${name}${tag:+-${tag}}" || true
    witness pixels "${name}" || true
}

stand() {
    echo "execute in voidcraft:space run tp ${player} $1"
}

# Hold the camera at a named viewpoint for the next 30 s, tick by tick, from 6 s after the server's current time; no
# chunks are generated along the way (nothing is built at a tracked view, and it moves 393 m a tick).
track_view() {
    ask_game_time
    local t
    t="$(read_game_time)"
    python3 -I verification/space-visuals/viewpoint.py track "$1" "$((t + 120))" 600 "${aim_file}" \
        > "${pack_dir}/data/vis/functions/track.mcfunction"
    echo "gamerule spectatorsGenerateChunks false"
    echo "reload"
    sleep 12
}

drive() {
    wait_for "${log_file}" 'For help, type' 600 || { echo "stop"; return 0; }
    wait_for "${log_file}" 'Voidcraft space content: types=' 120 || true

    echo "==> starting the client on ${display_number}" >&2
    Xvfb "${display_number}" -screen 0 1600x900x24 -nolisten tcp > "${report_dir}/xvfb.log" 2>&1 &
    xvfb_pid=$!
    sleep 2
    # shellcheck disable=SC2086
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain ${props} \
        --args="--gameDir ${repository_root}/${client_dir} --width 1600 --height 900 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${client_log}" 2>&1 < /dev/null &
    client_group="$(ps -o pgid= -p $! | tr -d ' ')"
    printf 'CLIENT_GROUP=%s\nXVFB_PID=%s\n' "${client_group}" "${xvfb_pid}" >> "${summary_file}"
    wait_for "${client_log}" 'VISUALS-WITNESS JOINED' 900 || { echo "stop"; return 0; }
    echo "gamemode spectator ${player}"
    echo "scoreboard objectives add vis dummy"
    sleep 3
    witness hidegui on || true

    # Home skies.
    stand "150000.5 128.5 0.5"
    sleep 8
    witness look voidcraft:sol/earth || true
    shoot cradle-earth 6
    witness look voidcraft:sol || true
    shoot cradle-sun 3
    witness look voidcraft:sol/venus || true
    shoot cradle-venus 3
    witness aim -70 -28 || true
    shoot cradle-galaxy 2
    stand "40000.5 128.5 40000.5"
    sleep 6
    witness look voidcraft:sol 0 0 || true
    shoot arena-sun 4

    # An approach to Earth, seen from the sunlit side, each view held beside Earth by the tracking datapack.
    for k in 10 4 2; do
        track_view "earth-lit-${k}"
        witness look voidcraft:sol/earth || true
        shoot "earth-${k}R" 3
    done
    # Closer than 1.9 R a turning cube's corner can sweep over the camera, so the last step is taken over the lit
    # pole, which stays over a face's centre.
    track_view earth-pole-1.3
    witness look voidcraft:sol/earth || true
    shoot earth-1.3R 3

    # A crescent: Earth against the Sun's side, the atmosphere's lit limb.
    track_view earth-crescent
    witness look voidcraft:sol/earth || true
    shoot earth-crescent 3

    # Inside Earth's air over its lit pole, looking along the ground toward the Sun; then straight down, and at the
    # Sun itself through the air.
    track_view earth-air
    # shellcheck disable=SC2046
    witness aim $(cat "${aim_file}") || true
    shoot earth-air 3
    witness look voidcraft:sol || true
    shoot earth-air-sun 2

    # Stop tracking before anything is built: the hulls need their chunks. A view over the south pole stands far below
    # the world, where the void kills even a spectator once nothing teleports it each tick (a run lost its camera
    # so), and a reload is asynchronous, so a teleport sent with it is undone by the old function. The function left
    # behind therefore parks the camera at the Cradle whenever it is below the world, and does nothing otherwise.
    # (A volume selector without dx and dz is a column at the command's own position, so the box is put at the
    # player's x and z with `at @s` and spans y from -20,000,000 to -1,000.)
    printf 'execute in voidcraft:space as @a[name=%s] at @s positioned ~ -20000000 ~ if entity @s[dy=19999000] run tp @s 150000.5 128.5 0.5\n' \
        "${player}" > "${pack_dir}/data/vis/functions/track.mcfunction"
    echo "reload"
    echo "gamerule spectatorsGenerateChunks true"
    sleep 5

    # A hull in sunlight, then the same hull in Earth's shadow: a deck and a tower built between the camera and
    # Earth, so one shot pitched a little down holds both.
    ask_game_time
    t="$(read_game_time)"
    at="$(viewpoint earth-lit-3 "$((t + 60))")"
    stand "${at}"
    sleep 4
    python3 -I verification/space-visuals/viewpoint.py hull earth-lit-3 "$((t + 60))"
    sleep 4
    witness look voidcraft:sol/earth 0 14 || true
    shoot hull-sunlit 4
    ask_game_time
    t="$(read_game_time)"
    at="$(viewpoint earth-shadow "$((t + 60))")"
    stand "${at}"
    sleep 4
    python3 -I verification/space-visuals/viewpoint.py hull earth-shadow "$((t + 60))"
    sleep 4
    witness look voidcraft:sol 0 0 || true
    shoot eclipse 4
    witness look voidcraft:sol/earth 0 14 || true
    shoot hull-eclipse 3

    witness report done || true
    echo "stop"
}

echo "==> booting the server" >&2
set +e
# shellcheck disable=SC2086
drive | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true ${props} 2>&1 | tee -a "${log_file}"
status="${PIPESTATUS[1]}"
set -e
stop_client
printf 'SERVER_EXIT=%s\n' "${status}" >> "${summary_file}"

python3 -I - "${client_log}" "${client_dir}" "${evidence_dir}" "${summary_file}" <<'PY'
import os, re, shutil, sys
log, client_dir, evidence, summary = sys.argv[1:5]
text = open(log, encoding="utf-8", errors="replace").read()
failed = 0
lines = []
for match in re.finditer(r"VISUALS-WITNESS PIXELS (\S+) .*?litFraction=([0-9.]+) meanRgb=([0-9.,]+)", text):
    name, lit, rgb = match.group(1), float(match.group(2)), match.group(3)
    ok = lit > 0.0005
    failed += 0 if ok else 1
    lines.append(f"{'PASS' if ok else 'FAIL'} {name}: lit fraction {lit:.4f}, mean rgb {rgb}")
for match in re.finditer(r"VISUALS-WITNESS SKY (\S+) (.*)$", text, re.M):
    lines.append(f"SKY {match.group(1)} {match.group(2)}")
shots = os.path.join(client_dir, "screenshots")
for name in sorted(os.listdir(shots)) if os.path.isdir(shots) else []:
    shutil.copy(os.path.join(shots, name), os.path.join(evidence, name))
    lines.append(f"SHOT {name}")
open(summary, "a").write("\n".join(lines) + "\n")
print("\n".join(lines))
sys.exit(1 if failed or not lines else 0)
PY
