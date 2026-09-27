#!/usr/bin/env bash
#
# Issue #171: the first playable combat scenario, fought on a real dedicated server with a real
# client connected, recorded on video, and asserted from the server's own output.
#
# docs/combat-scenario.md defines the scenario; docs/dev-commands.md ("Fighting the Issue #171
# engagement") is the by-hand version of this script; verification/issue-171-combat-scenario/README.md
# is the record of what a run of it showed.
#
# WHO DOES WHAT
#
#   * The Resolute's crew member is a real development client, username Gunner, connected over TCP
#     with --quickPlayMultiplayer. The harness installed into it for this run
#     (verification/issue-171-combat-scenario/CombatCrew.java.txt) is the crew member's hands: it
#     right-clicks console blocks with MultiPlayerGameMode.useItemOn and presses console keys with
#     handleInventoryButtonClick, which are the calls a mouse click makes, so every packet the
#     server receives is one a player's input would have sent. This script decides WHEN; the server
#     decides everything else. The crew member flies at Helm, fights at Tactical, and repairs with a
#     tool in hand. Getting aboard is a server-console /tp onto the roof, not a walk: the player is
#     also made an operator (a repair needs permission level 2), put in creative (so the return fire
#     cannot kill the only witness), and given night vision for the camera.
#   * The raider's crew is a scripted dev-command sequence, which Issue #171 names as the honest
#     answer while no enemy AI exists (#46, #47): `voidcraftdev fire` at the raider's own Tactical
#     console through the station pipeline, from a server-origin seat that waives only proximity.
#   * Nobody engineers. The server console caps every warp core on BOTH ships below what it can
#     shed, with `voidcraftdev reactor settarget` and `restart`: a developer substitute that runs with
#     a server origin and no station, needed because a placed reactor core declares more than it can
#     cool (#241). It happens before the fight, and the raider's plant is touched only then.
#
# WHAT IS TEMPORARY, AND RESTORED ON EXIT
#
#   * CombatCrew (client) and CombatTickProbe (server) are copied into the source tree for the run
#     and removed afterwards, with the one registration line each needs; neither is part of the mod.
#   * run/config/valkyrienskies/vs-core-server.toml gets shipLoadDistance=320: Valkyrien Skies sends a
#     ship to a client only within 128 m by default, and a torpedo does not arm until about 153 m.
#
# Usage: scripts/combat-scenario-smoke.sh
# Needs: JDK 17, Xvfb, ffmpeg. Takes about fifteen minutes.
# Exit:  0 only when every assertion in scripts/combat-scenario-assert.py holds.

set -euo pipefail
export PYTHONDONTWRITEBYTECODE=1

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

out_dir="${COMBAT_SCENARIO_OUT:-build/reports/combat-scenario}"
server_log="${out_dir}/server.log"
client_log="${out_dir}/client.log"
video="${out_dir}/engagement.mp4"
state_file="${out_dir}/state.txt"
summary_file="${out_dir}/summary.txt"
run_dir="run"
client_dir="${repository_root}/run/combat-client"
control_file="${client_dir}/combat-control.txt"
level_name="voidcraft-combat-scenario"
display_number="${COMBAT_SCENARIO_DISPLAY:-:99}"
player="Gunner"

plate_x=8
plate_y=-60
plate_z=8
# The raider stands this far west of the Resolute's Deck 6 aim point: beyond a torpedo's ~153 m
# arming run, inside the spinal mount's 256-cell reach.
standoff=200
# ...and this far along +Z, so its launcher sits six cells off its own centre of mass (see
# scripts/combat-scenario-layout.py).
raider_shift=6

client_harness_src="verification/issue-171-combat-scenario/CombatCrew.java.txt"
client_harness_dst="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/CombatCrew.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
server_probe_src="verification/issue-171-combat-scenario/CombatTickProbe.java.txt"
server_probe_dst="modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/CombatTickProbe.java"
server_bootstrap="modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java"
vs_config="${run_dir}/config/valkyrienskies/vs-core-server.toml"

mkdir -p "${out_dir}" "${run_dir}" "${client_dir}"
backup_dir="$(mktemp -d)"

restore() {
    set +e
    # The ids live in the state file too, because the drive subshell records them there and this
    # trap can run before the parent ever reads them back.
    if [ -f "${state_file}" ]; then
        ffmpeg_pid="${ffmpeg_pid:-$(grep -E '^FFMPEG_PID=' "${state_file}" | tail -1 | cut -d= -f2-)}"
        client_group="${client_group:-$(grep -E '^CLIENT_GROUP=' "${state_file}" | tail -1 | cut -d= -f2-)}"
        xvfb_pid="${xvfb_pid:-$(grep -E '^XVFB_PID=' "${state_file}" | tail -1 | cut -d= -f2-)}"
    fi
    [ -n "${ffmpeg_pid:-}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3
    [ -n "${client_group:-}" ] && kill -TERM "-${client_group}" 2>/dev/null && sleep 5 \
        && kill -KILL "-${client_group}" 2>/dev/null
    [ -n "${xvfb_pid:-}" ] && kill "${xvfb_pid}" 2>/dev/null
    # This repository's development server, if an interrupted run left it up.
    pkill -f -- "-Dfabric.dli.config=${repository_root}/.gradle/loom-cache/launch.cfg -Dfabric.dli.env=server" \
        2>/dev/null
    rm -f "${client_harness_dst}" "${server_probe_dst}"
    [ -f "${backup_dir}/client-bootstrap" ] && cp "${backup_dir}/client-bootstrap" "${client_bootstrap}"
    [ -f "${backup_dir}/server-bootstrap" ] && cp "${backup_dir}/server-bootstrap" "${server_bootstrap}"
    if [ -f "${backup_dir}/vs-config" ]; then
        cp "${backup_dir}/vs-config" "${vs_config}"
    elif [ -f "${backup_dir}/vs-config-absent" ]; then
        rm -f "${vs_config}"
    fi
    rm -rf "${backup_dir}"
}
trap restore EXIT
trap 'exit 143' TERM
trap 'exit 130' INT

# A run that was killed outright (SIGKILL, a reboot) never restored, and backing up its patched
# files as the originals would make that permanent. Refuse instead, and say how to recover.
if [ -e "${client_harness_dst}" ] || [ -e "${server_probe_dst}" ] \
        || grep -q "CombatCrew.register()" "${client_bootstrap}" \
        || grep -q "CombatTickProbe.register()" "${server_bootstrap}"; then
    echo "a previous run's temporary harness is still installed; restore it first:" >&2
    echo "  rm -f ${client_harness_dst} ${server_probe_dst}" >&2
    echo "  git checkout -- ${client_bootstrap} ${server_bootstrap}" >&2
    trap - EXIT
    exit 2
fi

# --- temporary harness, probe, and server configuration -------------------------------------------
cp "${client_bootstrap}" "${backup_dir}/client-bootstrap"
cp "${server_bootstrap}" "${backup_dir}/server-bootstrap"
cp "${client_harness_src}" "${client_harness_dst}"
cp "${server_probe_src}" "${server_probe_dst}"
python3 - "${client_bootstrap}" "${server_bootstrap}" <<'PY'
import sys
client, server = sys.argv[1:3]
text = open(client).read()
text = text.replace("public void onInitializeClient() {",
                    "public void onInitializeClient() {\n        CombatCrew.register();", 1)
open(client, "w").write(text)
text = open(server).read()
text = text.replace("public void onInitialize() {",
                    "public void onInitialize() {\n        CombatTickProbe.register();", 1)
open(server, "w").write(text)
PY
grep -q "CombatCrew.register()" "${client_bootstrap}" && grep -q "CombatTickProbe.register()" "${server_bootstrap}" || {
    echo "could not register the temporary harness: a bootstrap's initializer signature changed" >&2
    exit 2
}
mkdir -p "$(dirname "${vs_config}")"
if [ -f "${vs_config}" ]; then
    cp "${vs_config}" "${backup_dir}/vs-config"
    sed -i 's/^shipLoadDistance = .*/shipLoadDistance = 320.0/; s/^shipUnloadDistance = .*/shipUnloadDistance = 400.0/' \
        "${vs_config}"
    grep -q '^shipLoadDistance = 320.0' "${vs_config}" || { echo "could not set shipLoadDistance in ${vs_config}" >&2; exit 2; }
else
    : > "${backup_dir}/vs-config-absent"
    printf 'shipLoadDistance = 320.0\nshipUnloadDistance = 400.0\n' > "${vs_config}"
fi

echo "==> compiling once, so the server and client launches below do not race to"
./gradlew classes --no-daemon --console=plain -q

# --- world, client directory -----------------------------------------------------------------------
rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports" "${client_dir:?}/screenshots"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${state_file}"
: > "${control_file}"
: > "${server_log}"
: > "${client_log}"
rm -f "${video}" "${summary_file}" "${out_dir}"/conduits-*.txt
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
view-distance=16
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
renderDistance:16
simulationDistance:10
narrator:0
tutorialStep:none
joinedFirstServer:true
OPTIONS

# The offline-mode UUID the server gives the client's player, as Java's UUID.nameUUIDFromBytes does.
player_uuid="$(python3 - "${player}" <<'PY'
import hashlib, sys, uuid
digest = bytearray(hashlib.md5(("OfflinePlayer:" + sys.argv[1]).encode()).digest())
digest[6] = (digest[6] & 0x0F) | 0x30
digest[8] = (digest[8] & 0x3F) | 0x80
print(uuid.UUID(bytes=bytes(digest)))
PY
)"

# --- helpers ---------------------------------------------------------------------------------------
current_log="${server_log}"
layout() { python3 scripts/combat-scenario-layout.py "$@"; }
remember() { printf '%s=%s\n' "$1" "$2" >> "${state_file}"; }
recall() { grep -E "^$1=" "${state_file}" | tail -1 | cut -d= -f2-; }
count_server() { grep -cE -- "$1" "${server_log}" || true; }
wait_server() {
    local waited=0
    while [ "${waited}" -lt "$2" ]; do
        grep -qE -- "$1" "${server_log}" && return 0
        sleep 1; waited=$((waited + 1))
    done
    return 1
}
wait_new_server() {
    local before="$2" waited=0
    while [ "${waited}" -lt "$3" ]; do
        [ "$(count_server "$1")" -gt "${before}" ] && return 0
        sleep 1; waited=$((waited + 1))
    done
    return 1
}
crew_seq=0
# One crew action: appended to the control file, and waited for until the client says it did it.
crew() {
    crew_seq=$((crew_seq + 1))
    printf '%s %s\n' "${crew_seq}" "$*" >> "${control_file}"
    local waited=0
    while [ "${waited}" -lt 120 ]; do
        grep -qE "CREW ${crew_seq} " "${client_log}" && return 0
        sleep 0.5; waited=$((waited + 1))
    done
    echo "say MARKER-CREW-TIMEOUT-${crew_seq}"
    return 0
}
marker() {
    echo "say MARKER-$1"
    crew mark "$1"
}
last_anchor() {
    python3 - "${server_log}" <<'PY'
import math, re, sys
log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
found = re.findall(r"modelAnchor=ModelPoint\[x=(-?[0-9.eE+]+), y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\]", log)
print(" ".join(str(math.floor(float(v))) for v in found[-1]) if found else "NONE")
PY
}
other_ship() {
    grep -oE 'active ships: .*' "${server_log}" | tail -1 | grep -oE 'ship#[0-9]+' | grep -oE '[0-9]+' \
        | grep -vx "$1" | head -1
}
# The component id of the last listed component of a type, optionally at a shipyard cell.
component_id() {
    python3 - "${server_log}" "$1" "${2:-}" <<'PY'
import re, sys
log, kind, cell = sys.argv[1], sys.argv[2], sys.argv[3]
lines = open(log, encoding="utf-8", errors="replace").read().splitlines()
hits = [l for l in lines if re.search(r"component#\d+ " + re.escape(kind) + " ", l)
        and (not cell or "at=" + cell in l)]
print(re.search(r"component#(\d+)", hits[-1]).group(1) if hits else "NONE")
PY
}
# Every component id in the most recent `inspect component <ship> <type>` listing.
listed_ids() {
    python3 - "${server_log}" "$1" <<'PY'
import re, sys
lines = open(sys.argv[1], encoding="utf-8", errors="replace").read().splitlines()
heads = [i for i, l in enumerate(lines) if "components of " + sys.argv[2] + ":" in l]
ids = []
if heads:
    for l in lines[heads[-1] + 1:]:
        m = re.search(r"component#(\d+) " + re.escape(sys.argv[2]) + " ", l)
        if m:
            ids.append(m.group(1))
        elif "components of" in l or "MARKER" in l:
            break
print(" ".join(ids))
PY
}
# Every cell in the most recent `inspect component` listing of one type, as "x,y,z" per line.
listed_cells() {
    python3 - "${server_log}" "$1" <<'PY'
import re, sys
lines = open(sys.argv[1], encoding="utf-8", errors="replace").read().splitlines()
heads = [i for i, l in enumerate(lines) if "components of " + sys.argv[2] + ":" in l]
if heads:
    for l in lines[heads[-1] + 1:]:
        m = re.search(r"component#\d+ " + re.escape(sys.argv[2]) + r" .*? at=\(([^)]*)\)", l)
        if m:
            print(m.group(1))
        elif "components of" in l or "MARKER" in l:
            break
PY
}
inspect_ship() {
    echo "voidcraftdev inspect ship $1"
    wait_new_server "ship#$1@" "$(count_server "ship#$1@")" 20 || true
    sleep 1
}
world_of() { layout world "${server_log}" "$1" "$2" centre; }
# Caps every warp core on a ship at 450 W, below the ~538 W one can shed, and restarts any that
# already scrammed: the Engineering console's own reactor commands.
# Asks for one ship's components of one type and waits until that listing has printed, so the
# listing read back is this one and not the previous ship's.
list_type() {
    local before
    before="$(count_server "components of $2:")"
    echo "voidcraftdev inspect component $1 $2"
    wait_new_server "components of $2:" "${before}" 20 || true
    sleep 1
}
# Presses nothing; asks for the Resolute's locks until one reads LOCKED on a line printed after
# this was called. "LOCKED" alone would match UNLOCKED and RESTART_BLOCKED.
wait_locked() {
    local before polls=0
    before="$(count_server "state=LOCKED |->LOCKED ")"
    until [ "${polls}" -ge "$2" ]; do
        echo "voidcraftdev inspect lock $1"
        sleep 1.5
        polls=$((polls + 1))
        [ "$(count_server "state=LOCKED |->LOCKED ")" -gt "${before}" ] && return 0
    done
    return 1
}
engineer_caps() {
    list_type "$1" voidcraft:power/generator
    for reactor in $(listed_ids voidcraft:power/generator); do
        echo "voidcraftdev reactor settarget $1 ${reactor} 450"
        echo "voidcraftdev reactor restart $1 ${reactor}"
        sleep 0.3
    done
}
inspect_fight() {
    for ship in "$@"; do
        # Names the ship the next block of inspection lines belongs to, for the assert script.
        echo "say INSPECT-SHIP-${ship}"
        echo "voidcraftdev inspect shield ${ship}"
        echo "voidcraftdev inspect power ${ship}"
        echo "voidcraftdev inspect reactor ${ship}"
        sleep 1
    done
}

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

start_recording() {
    ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 12 -i "${display_number}" \
        -vf "scale=960:540" -c:v libx264 -preset veryfast -crf 30 -pix_fmt yuv420p "${video}" \
        < /dev/null > "${out_dir}/ffmpeg.log" 2>&1 &
    ffmpeg_pid=$!
    remember FFMPEG_PID "${ffmpeg_pid}"
}

# --- the fight --------------------------------------------------------------------------------------
drive() {
    wait_server 'For help, type' 400 || { echo stop; return 0; }
    echo "forceload add $((plate_x - 8)) $((plate_z - 8)) $((plate_x + 8)) $((plate_z + 8))"
    sleep 1
    # ICE. The fitted Resolute is about 2.4 kt resting on the ground, 13 m tall and 9 m long, and
    # the live runs that built this script measured what that means: a push hard enough to beat the
    # ground's static friction tipped the hull onto its face, because the friction acts six metres
    # below the centre of mass. On packed ice four 2.5 MN engines slide it upright. The ice is the
    # world's ground under and ahead of the hull, not the ship: nothing about the ship is changed.
    echo "fill -20 $((plate_y - 1)) -10 36 $((plate_y - 1)) 90 minecraft:packed_ice"
    sleep 2

    # ------------------------------------------------------------ the Resolute, built and fitted
    echo "voidcraftdev ship spawnfixture ${plate_x} ${plate_y} ${plate_z}"
    sleep 22
    echo "voidcraftdev ship list"
    wait_server 'active ships: ship#[0-9]+' 60 || { echo stop; return 0; }
    local resolute
    resolute="$(grep -oE 'active ships: ship#[0-9]+' "${server_log}" | tail -1 | grep -oE '[0-9]+$')"
    remember RESOLUTE "${resolute}"
    inspect_ship "${resolute}"
    local tx ty tz
    read -r tx ty tz <<< "$(last_anchor)"
    echo "forceload add $((tx - 40)) $((tz - 40)) $((tx + 40)) $((tz + 40))"
    sleep 2
    echo "voidcraftdev fixture cascade ${resolute}"
    wait_server 'built the Issue #31 cascade hull|NOT_A_FRESH_PLATE|REGION_NOT_RESIDENT' 30 || true
    sleep 2
    python3 - "${server_log}" >> "${state_file}" <<'PY'
import re, sys
log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
line = re.findall(r"built the Issue #31 cascade hull.*", log)
if line:
    for key, value in re.findall(r"(\w+)=(\([^)]*\))", line[-1]):
        print(f"{key}={value}")
PY
    local origin
    origin="$(recall origin)"
    [ -n "${origin}" ] || { echo stop; return 0; }
    echo "say MARKER-FITTING"
    layout resolute "${origin}"
    sleep 6
    engineer_caps "${resolute}"
    sleep 8
    echo "say MARKER-FITTED"
    for type in voidcraft:weapon/spinal_mount voidcraft:launcher/mount voidcraft:launcher/magazine \
            voidcraft:sensor/survey_array voidcraft:shield/emitter voidcraft:thruster/main_engine \
            voidcraft:thruster/maneuvering; do
        echo "voidcraftdev inspect component ${resolute} ${type}"
        sleep 1
    done
    list_type "${resolute}" voidcraft:weapon/spinal_mount
    remember SPINAL "$(listed_ids voidcraft:weapon/spinal_mount)"
    list_type "${resolute}" voidcraft:launcher/mount
    remember LAUNCHER "$(listed_ids voidcraft:launcher/mount)"
    inspect_fight "${resolute}"

    # ------------------------------------------------------------ the crew member connects
    start_client
    wait_server "${player} joined the game" 900 || { echo stop; return 0; }
    local waited=0
    until grep -q "CREW JOINED" "${client_log}" || [ "${waited}" -ge 120 ]; do sleep 1; waited=$((waited + 1)); done
    start_recording
    echo "op ${player}"
    echo "gamemode creative ${player}"
    echo "give ${player} voidcraft:conduit_splicer"
    echo "give ${player} voidcraft:power_conduit 4"
    echo "effect give ${player} minecraft:night_vision infinite 0 true"
    echo "time set noon"
    echo "gamerule doDaylightCycle false"
    sleep 2

    # ------------------------------------------------------------ beat 1: board
    inspect_ship "${resolute}"
    local stand
    stand="$(world_of "${resolute}" "$(layout cell "${origin}" "(8,13,4)" | tr ' ' ',')")"
    marker BEAT01-BOARD
    read -r sx sy sz <<< "${stand}"
    echo "tp ${player} ${sx} $(python3 -c "print(${sy} - 0.45)") ${sz} 0 20"
    sleep 4
    crew report BEAT01
    echo "voidcraftdev inspect station ${resolute}"

    # ------------------------------------------------------------ beat 2: take Helm, hold the lease
    marker BEAT02-STATION
    local helm tactical
    helm="$(layout cell "${origin}" "(8,13,6)")"
    tactical="$(layout cell "${origin}" "(9,13,6)")"
    remember HELM_CONSOLE "${helm}"
    remember TACTICAL_CONSOLE "${tactical}"
    # An empty hand: a console is used with nothing held, or the held tool takes the click.
    crew select 8
    crew use ${helm} up
    sleep 2
    crew report BEAT02
    echo "voidcraftdev inspect station ${resolute}"
    sleep 1
    echo "voidcraftdev inspect helm ${resolute}"
    sleep 1

    # ------------------------------------------------------------ beat 3: move under Helm
    marker BEAT03-HELM
    inspect_ship "${resolute}"
    # Console keys: Helm's maneuvers start at BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE (10):
    # Forward is 10 and All Stop 18. Tactical's Fire is 32, Launch 33, and Next Target 37.
    crew hide
    crew press 10
    sleep 1
    echo "voidcraftdev inspect flight ${resolute}"
    sleep 1
    echo "voidcraftdev inspect flight ${resolute}"
    inspect_ship "${resolute}"
    crew press 18
    sleep 8
    inspect_ship "${resolute}"
    echo "voidcraftdev inspect flight ${resolute}"
    crew show
    crew report BEAT03
    crew close
    sleep 2

    # ------------------------------------------------------------ the raider arrives
    marker RAIDER-ARRIVES
    inspect_ship "${resolute}"
    local aim ax ay az
    aim="$(world_of "${resolute}" "$(recall aim | tr -d '()')")"
    remember AIM_WORLD "${aim}"
    read -r ax ay az <<< "${aim}"
    local rx rz
    rx="$(python3 -c "import math;print(math.floor(${ax}) - ${standoff})")"
    rz="$(python3 -c "import math;print(math.floor(${az}) + ${raider_shift})")"
    echo "forceload add $((rx - 24)) $((rz - 24)) $((rx + 24)) $((rz + 24))"
    sleep 2
    echo "voidcraftdev ship spawnfixture ${rx} ${plate_y} ${rz}"
    sleep 22
    local raider="" polls=0
    until [ -n "${raider}" ] || [ "${polls}" -ge 15 ]; do
        echo "voidcraftdev ship list"
        sleep 2
        raider="$(other_ship "${resolute}")"
        polls=$((polls + 1))
    done
    [ -n "${raider}" ] || { echo stop; return 0; }
    remember RAIDER "${raider}"
    inspect_ship "${raider}"
    local cx cy cz ly lz
    read -r cx cy cz ly lz <<< "$(layout raider-cells "${server_log}" "${raider}" "${aim}")"
    remember RAIDER_CENTRE "(${cx},${cy},${cz})"
    remember RAIDER_LAUNCH "${ly} ${lz}"
    echo "forceload add $((cx - 32)) $((cz - 32)) $((cx + 32)) $((cz + 32))"
    sleep 2
    layout raider "(${cx},${cy},${cz})" "${ly}" "${lz}"
    sleep 8
    engineer_caps "${raider}"
    sleep 6
    list_type "${raider}" voidcraft:launcher/mount
    remember RAIDER_LAUNCHER "$(listed_ids voidcraft:launcher/mount)"
    list_type "${raider}" voidcraft:power/generator
    remember RAIDER_GENERATORS "$(listed_ids voidcraft:power/generator | wc -w)"
    # Damage claims: the Resolute's gunner may damage the raider, and the raider's crew (the
    # console, actor:1) the Resolute. The configured policy decides every hit, not an allow-all.
    mkdir -p "${run_dir}/${level_name}/voidcraft"
    printf 'ship.%s=%s\nship.%s=actor:1\n' "${raider}" "${player_uuid}" "${resolute}" \
        > "${run_dir}/${level_name}/voidcraft/damage-claims.txt"
    echo "voidcraft protection reload"
    sleep 2
    inspect_fight "${raider}"
    inspect_ship "${raider}"

    # ------------------------------------------------------------ beat 4: discover the enemy
    marker BEAT04-SENSORS
    crew select 8
    crew use ${tactical} up
    sleep 2
    polls=0
    until grep -qE "CREW REPORT BEAT04 science=.*tier=DEEP" "${client_log}" || [ "${polls}" -ge 45 ]; do
        crew report BEAT04
        sleep 2
        polls=$((polls + 1))
    done
    crew report BEAT04

    # ------------------------------------------------------------ beat 5: lock
    marker BEAT05-LOCK
    crew press 37
    wait_locked "${resolute}" 40 || true
    sleep 3
    echo "voidcraftdev inspect lock ${resolute}"
    crew report BEAT05

    # ------------------------------------------------------------ beats 6-10: first volley
    local raider_launch_world
    raider_launch_world="$(world_of "${raider}" "$((cx + 1)),$((cy + ly)),$((cz + lz))")"
    remember RAIDER_LAUNCHER_WORLD "${raider_launch_world}"
    read -r rlx rly rlz <<< "${raider_launch_world}"
    # A camera abeam of the line between the ships, far enough out to see both.
    local mid_x cam_x cam_y cam_z
    mid_x="$(python3 -c "print((${ax} + ${rlx}) / 2)")"
    marker BEAT06-BEAM
    inspect_fight "${raider}"
    echo "voidcraftdev inspect component ${raider}"
    crew hide
    # Behind and above the pod, looking down the beam's line at the raider's face.
    crew camera "$(python3 -c "print(${ax} + 12)")" "$(python3 -c "print(${ay} + 12)")" \
        "$(python3 -c "print(${az} - 20)")" "${rlx}" "$(python3 -c "print(${rly} + 6)")" "$(python3 -c "print(${rlz} - 3)")"
    sleep 2
    crew press 32
    sleep 4
    inspect_fight "${raider}"
    echo "voidcraftdev inspect component ${raider}"
    sleep 2

    marker BEAT07-TORPEDO
    crew camera "${mid_x}" "$(python3 -c "print(${ay} + 12)")" "$(python3 -c "print(${az} - 70)")" \
        "${mid_x}" "${ay}" "${az}"
    crew press 33
    sleep 1
    echo "voidcraftdev inspect component ${resolute} voidcraft:launcher/magazine"
    sleep 5
    crew camera "$(python3 -c "print(${rlx} + 30)")" "$(python3 -c "print(${rly} + 6)")" \
        "$(python3 -c "print(${rlz} - 25)")" "${rlx}" "${rly}" "${rlz}"
    sleep 6
    marker BEAT08-10-ENEMY-DAMAGE
    inspect_fight "${raider}"
    echo "voidcraftdev inspect component ${raider}"
    sleep 2
    # Hull damage, asked of the world itself: the cell the torpedo struck, read off the raider's own
    # last shield hit, should now be air.
    local struck
    struck="$(python3 - "${server_log}" "${raider}" <<'PY'
import math, re, sys
log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
hits = re.findall(r"lastHit=ShieldHitResult\[ship=ship#%s@\d+, region=\w+, localImpact=ModelPoint\[x=([^,]+), y=([^,]+), z=([^\]]+)\].*?causeRef=projectile:" % sys.argv[2], log)
print(" ".join(str(math.floor(float(v))) for v in hits[-1]) if hits else "")
PY
)"
    remember RAIDER_STRUCK_CELL "${struck}"
    echo "say MARKER-HULL-CHECK"
    [ -n "${struck}" ] && echo "execute if block ${struck} minecraft:air"
    sleep 2

    # ------------------------------------------------------------ beat 11: return fire
    marker BEAT11-RETURN-FIRE
    # Every conduit the Resolute has before it is hit, so the repair beat can find the ones the hit
    # actually destroyed rather than assume which: where a round lands varies by a cell run to run.
    echo "voidcraftdev inspect component ${resolute} voidcraft:power/conduit"
    sleep 2
    listed_cells voidcraft:power/conduit > "${out_dir}/conduits-before.txt"
    inspect_fight "${resolute}"
    echo "voidcraftdev inspect propulsion ${resolute}"
    echo "voidcraftdev inspect atmosphere ${resolute}"
    sleep 2
    crew camera "$(python3 -c "print(${ax} - 25)")" "$(python3 -c "print(${ay} + 5)")" \
        "$(python3 -c "print(${az} + 20)")" "${ax}" "${ay}" "${az}"
    echo "voidcraftdev fire ${raider} $(recall RAIDER_LAUNCHER) ${resolute}"
    sleep 3
    crew camera player
    crew show
    crew report BEAT11
    sleep 3
    crew report BEAT12

    # ------------------------------------------------------------ beats 12-13: alerts, consequence
    marker BEAT12-13-CONSEQUENCE
    inspect_fight "${resolute}"
    echo "voidcraftdev inspect propulsion ${resolute}"
    echo "voidcraftdev inspect atmosphere ${resolute}"
    echo "voidcraftdev inspect component ${resolute} voidcraft:power/conduit"
    sleep 4
    crew report BEAT13

    # ------------------------------------------------------------ beat 14: repair
    marker BEAT14-REPAIR
    crew close
    inspect_ship "${resolute}"
    # The conduits the return fire destroyed: listed before it, gone now. Where the round lands
    # varies by a cell between runs, so the script repairs what the fight broke, nearest the
    # cascade's critical conduit first, rather than assuming which one it was.
    list_type "${resolute}" voidcraft:power/conduit
    listed_cells voidcraft:power/conduit > "${out_dir}/conduits-after.txt"
    local destroyed
    destroyed="$(python3 - "${out_dir}/conduits-before.txt" "${out_dir}/conduits-after.txt" \
        "$(recall criticalConduit | tr -d '()')" <<'PY'
import sys
before = [l.strip() for l in open(sys.argv[1]) if l.strip()]
after = set(l.strip() for l in open(sys.argv[2]) if l.strip())
reference = [int(v) for v in sys.argv[3].split(",")]
gone = [c for c in before if c not in after]
gone.sort(key=lambda c: sum((int(v) - r) ** 2 for v, r in zip(c.split(","), reference)))
print(" ".join(gone[:3]))
PY
)"
    remember DESTROYED_CONDUITS "${destroyed}"
    crew select 0
    crew report BEAT14-HELD
    local cell cx0 cy0 cz0 over ox oy oz finished
    for cell in ${destroyed}; do
        IFS=, read -r cx0 cy0 cz0 <<< "${cell}"
        # Stand on the roof two cells above it, as a crew member reaching down would.
        over="$(world_of "${resolute}" "${cx0},$((cy0 + 2)),${cz0}")"
        read -r ox oy oz <<< "${over}"
        echo "tp ${player} ${ox} $(python3 -c "print(${oy} - 0.45)") ${oz} 90 60"
        sleep 3
        crew use ${cx0} ${cy0} ${cz0} up
        # The server tells the player when a repair starts, not when it finishes: done is the
        # conduit component back at its cell, read off the server's own listing.
        polls=0
        until [ "${polls}" -ge 30 ]; do
            sleep 2
            list_type "${resolute}" voidcraft:power/conduit
            polls=$((polls + 1))
            listed_cells voidcraft:power/conduit | grep -qx "${cell}" && break
            grep -qiE "repair (refused|interrupted)" <(tail -5 "${client_log}") && break
        done
    done
    sleep 4
    inspect_fight "${resolute}"
    echo "voidcraftdev inspect propulsion ${resolute}"
    list_type "${resolute}" voidcraft:power/conduit
    listed_cells voidcraft:power/conduit > "${out_dir}/conduits-repaired.txt"
    crew report BEAT14

    # ------------------------------------------------------------ beat 15: keep fighting
    marker BEAT15-KEEP-FIGHTING
    # Back to the roof, where the hull is now: the Helm beat moved it, so the standing point
    # beat 1 computed is tens of metres behind the console.
    inspect_ship "${resolute}"
    stand="$(world_of "${resolute}" "$(layout cell "${origin}" "(8,13,4)" | tr ' ' ',')")"
    read -r sx sy sz <<< "${stand}"
    echo "tp ${player} ${sx} $(python3 -c "print(${sy} - 0.45)") ${sz} 0 20"
    sleep 3
    crew select 8
    crew use ${tactical} up
    sleep 2
    crew report BEAT15-SEATED
    local volley=0
    while [ "${volley}" -lt 3 ]; do
        volley=$((volley + 1))
        crew press 37
        wait_locked "${resolute}" 30 || true
        crew hide
        crew camera "$(python3 -c "print(${rlx} + 35)")" "$(python3 -c "print(${rly} + 8)")" \
            "$(python3 -c "print(${rlz} + 30)")" "${rlx}" "$(python3 -c "print(${rly} - 4)")" "${rlz}"
        crew press 32
        sleep 2
        crew press 33
        sleep 12
        crew camera player
        crew show
        echo "say MARKER-VOLLEY-${volley}"
        inspect_fight "${raider}"
        echo "voidcraftdev inspect component ${raider} voidcraft:power/generator"
        sleep 2
        if grep -qE "components of voidcraft:power/generator: live=0" <(tail -40 "${server_log}"); then
            break
        fi
        sleep 8
    done

    # ------------------------------------------------------------ beat 16: the outcome
    marker BEAT16-OUTCOME
    sleep 5
    inspect_fight "${raider}"
    echo "voidcraftdev inspect component ${raider} voidcraft:power/generator"
    echo "voidcraftdev inspect component ${raider} voidcraft:launcher/mount"
    echo "voidcraftdev inspect component ${raider} voidcraft:sensor/survey_array"
    echo "voidcraftdev inspect component ${raider} voidcraft:shield/emitter"
    sleep 3
    crew report BEAT16
    # The raider's crew tries once more.
    echo "voidcraftdev fire ${raider} $(recall RAIDER_LAUNCHER) ${resolute}"
    sleep 4
    echo "voidcraftdev inspect lock ${resolute}"
    echo "voidcraftdev inspect station ${resolute}"
    sleep 2
    marker END
    sleep 3
    echo "stop"
}

echo "==> dedicated server: build, connect the crew, fight"
set +e
# In the background and waited on, so Ctrl-C or TERM reaches the trap at once instead of after the
# whole fight: bash defers a trap until a foreground pipeline finishes.
# Issue #171's rig is Issue #31's hull, and its in-process twin (CascadeEngagementTest) runs the
# Issue #21 reference shield balance that hull was designed against; the live run names it too.
drive | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true \
    -Dvoidcraft.bridgeDiagnostics=true -Dvoidcraft.shieldTuning=issue21 2>&1 | tee -a "${server_log}" > /dev/null &
wait $!
set -e

ffmpeg_pid="$(recall FFMPEG_PID || true)"
client_group="$(recall CLIENT_GROUP || true)"
xvfb_pid="$(recall XVFB_PID || true)"
if [ -n "${ffmpeg_pid}" ]; then
    kill -INT "${ffmpeg_pid}" 2>/dev/null || true
    sleep 5
    ffmpeg_pid=""
fi

echo "==> asserting"
python3 scripts/combat-scenario-assert.py "${state_file}" "${server_log}" "${client_log}" "${video}" "${summary_file}"
