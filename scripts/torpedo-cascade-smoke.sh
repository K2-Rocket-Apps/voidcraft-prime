#!/usr/bin/env bash
#
# Issue #107 and Issue #31: fires a real torpedo on a real dedicated server at Issue #31's canonical
# multi-deck hull, asserts the cascade from the server's own inspection output, and then restarts the
# server twice while the hit is still venting to prove the outcome is neither lost nor applied twice.
#
# WHAT RUNS, IN ORDER
#
#   Every boot runs -Dvoidcraft.shieldTuning=issue21, the balance the canonical hull was designed
#   against (see the note above the boots below).
#
#   Boot 1, with -Dvoidcraft.devCommands=true:
#     1. a fresh flat world; a Valkyrien Skies plate assembled with `ship spawnfixture`;
#     2. `fixture cascade` commits Issue #31's hull onto it — the same DevCascadeHull map the
#        in-process gate builds from — through the Ship API's block commit, and production discovery
#        authors every conduit, reactor, thruster, life-support unit, door, emitter, and console;
#     3. a second plate is spawned exactly abeam of the hull's Deck 6 starboard flank, at the aim point the
#        rig reports, and armed by hand with /setblock: a launcher facing +X, the magazine that feeds
#        it, a reactor core, and — after the refusal checks below — a Tactical console;
#     4. the refusal paths are exercised against the live server: an unknown ship, a missing mount,
#        a component that is not a weapon, a ship with no fire-control station, and a guided launch
#        with no target, which the shipped launcher refuses a tick later without spending a round;
#     5. the server's damage claims are written to the world's own claims file and reloaded, naming
#        the console actor as entitled to damage the target — the configured protection policy, not
#        an allow-all, decides whether the hit commits;
#     6. the blast door is opened and armed AUTOMATIC through `door`, which is the Damage Control
#        station path, and the run waits for Deck 6's life support to pressurise both rooms;
#     7. `fire` launches one torpedo through the Tactical station pipeline and the run asserts, from
#        `inspect` output only: a round left the magazine; the critical conduit's block is gone;
#        compartment topology and the power graph both advanced; a room is breached with durable
#        breach cells; the forward run is isolated and the starboard thruster reports POWER_STARVED; the
#        armed door closed itself; and Deck 6 starboard is venting while port holds;
#     8. the server is stopped.
#   Boot 2, WITHOUT the flag: /voidcraftdev does not exist at all; the world ticks and saves again.
#   Boot 3, with the flag: every outcome above is read back and compared with what boot 1 left —
#     the same components, the same breach cells, the same isolation, the door still shut, and
#     Deck 6 starboard no higher than boot 1 left it. Then a second round is fired down the same bearing,
#     through the hole the first one made and into the blast door, and the server is stopped on the
#     first tick the hit is visible — while Deck 6 port is still venting through the lost door.
#   Boot 4, with the flag: the venting the last boot was stopped in the middle of has finished, the
#     second hit's damage is present exactly once, and the first hit's is not counted again.
#
# WHAT IT DOES NOT ESTABLISH, and why
#
#   * No client is connected, so nothing here observes a rendered frame or a played sound, and the
#     torpedo is unguided: guidance quality comes from the firing crew's sensor knowledge, and a
#     headless server has no seated observer to hold a lock. The round flies the launcher's own axis,
#     which is why the attacker is placed exactly abeam of the aim point. Guidance, disclosure, and
#     the client half are Issue #31's in-process gate (CascadeCompositionTest and the client suites).
#   * The Helm half — the allocator's changed envelope — is read from `inspect propulsion`, not from
#     a moving hull: nobody holds the stick. Note that this run does see Valkyrien Skies integrate
#     gravity with no player connected (a plate assembled ten metres up falls to the ground), which
#     is why both plates stand on the ground and the launcher is carried up on a column.
#   * Decks 1 to 5 have no life support, so on a hull built from blocks they stay at vacuum; only
#     Deck 6 is pressurised, which is the deck the breach is about.
#
# Usage: scripts/torpedo-cascade-smoke.sh
# Exit:  0 only when every assertion below holds.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
summary_file="${report_dir}/torpedo-cascade-smoke.txt"
log_one="${report_dir}/torpedo-cascade-smoke-boot1.log"
log_two="${report_dir}/torpedo-cascade-smoke-boot2.log"
log_three="${report_dir}/torpedo-cascade-smoke-boot3.log"
log_four="${report_dir}/torpedo-cascade-smoke-boot4.log"
state_file="${report_dir}/torpedo-cascade-smoke.state"
run_dir="run"
level_name="voidcraft-torpedo-cascade-smoke"

# The target plate sits in the always-loaded spawn chunks; the attacker's site is derived from the
# aim point the rig reports, STANDOFF metres to the west along the Deck 6 starboard approach bearing.
plate_x=8
plate_y=-60
plate_z=8
# Well beyond the torpedo's arming run (about 153 m under the shipped tuning) and well inside its
# 2 km range, so the fuse is armed on the tick its swept path reaches the hull.
standoff=200
# The console's actor, which the claims file names as entitled to damage the target.
console_actor=1

mkdir -p "${report_dir}" "${run_dir}"
rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${summary_file}"
: > "${state_file}"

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
view-distance=4
simulation-distance=4
max-players=1
online-mode=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

current_log=""

wait_for_line() {
    local pattern="$1"
    local timeout_seconds="$2"
    local waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if grep -qE -- "${pattern}" "${current_log}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

# Counts matches so a wait can require a *new* occurrence rather than any earlier one.
count_lines() {
    grep -cE -- "$1" "${current_log}" || true
}

wait_for_new_line() {
    local pattern="$1"
    local before="$2"
    local timeout_seconds="$3"
    local waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if [ "$(count_lines "${pattern}")" -gt "${before}" ]; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

remember() {
    printf '%s=%s\n' "$1" "$2" >> "${state_file}"
}

recall() {
    grep -E "^$1=" "${state_file}" | tail -1 | cut -d= -f2-
}

# Prints "x y z" of the last modelAnchor the log reports, floored — the plate's centre cell.
last_anchor() {
    python3 - "${current_log}" <<'PY'
import math, re, sys
log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
found = re.findall(r"modelAnchor=ModelPoint\[x=(-?[0-9.eE+]+), y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\]", log)
if not found:
    print("NONE")
else:
    print(" ".join(str(math.floor(float(v))) for v in found[-1]))
PY
}

# The one active ship id that is not the given one, from the last `ship list` line.
other_ship() {
    grep -oE 'active ships: .*' "${current_log}" | tail -1 | grep -oE 'ship#[0-9]+' \
        | grep -oE '[0-9]+' | grep -vx "$1" | head -1
}

# The component key the last `inspect component` printed for a type, optionally at a cell.
component_id() {
    python3 - "${current_log}" "$1" "${2:-}" <<'PY'
import re, sys
log, kind, cell = sys.argv[1], sys.argv[2], sys.argv[3]
lines = open(log, encoding="utf-8", errors="replace").read().splitlines()
hits = [l for l in lines if re.search(r"component#\d+ " + re.escape(kind) + " ", l)
        and (not cell or "at=" + cell in l)]
print(re.search(r"component#(\d+)", hits[-1]).group(1) if hits else "NONE")
PY
}

marker() {
    echo "say MARKER-$1"
    sleep 1
}

drive_boot_one() {
    wait_for_line 'For help, type' 300 || { echo "stop"; return 0; }
    echo "forceload add $((plate_x - 8)) $((plate_z - 8)) $((plate_x + 8)) $((plate_z + 8))"
    sleep 1
    # A fire at a ship that does not exist is refused by the ship resolution every verb shares.
    echo "voidcraftdev fire 987654 1"
    sleep 1
    echo "voidcraftdev ship spawnfixture ${plate_x} ${plate_y} ${plate_z}"
    wait_for_line 'Voidcraft developer test ship assembled|assembled Valkyrien Skies ship' 60 || true
    sleep 20
    echo "voidcraftdev ship list"
    wait_for_line 'active ships: ship#[0-9]+' 60 || { echo "stop"; return 0; }
    local target
    target="$(grep -oE 'active ships: ship#[0-9]+' "${current_log}" | tail -1 | grep -oE '[0-9]+$')"
    remember TARGET "${target}"

    echo "voidcraftdev inspect ship ${target}"
    wait_for_line 'frame: ShipFrame\[' 30 || { echo "stop"; return 0; }
    local tx ty tz
    read -r tx ty tz <<< "$(last_anchor)"
    echo "forceload add $((tx - 24)) $((tz - 24)) $((tx + 24)) $((tz + 24))"
    sleep 2
    echo "voidcraftdev fixture cascade ${target}"
    wait_for_line 'built the Issue #31 cascade hull|NOT_A_FRESH_PLATE|REGION_NOT_RESIDENT' 30 || true
    sleep 3
    python3 - "${current_log}" >> "${state_file}" <<'PY'
import re, sys
log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
line = re.findall(r"built the Issue #31 cascade hull.*", log)
if line:
    for key, value in re.findall(r"(\w+)=(\([^)]*\))", line[-1]):
        print(f"{key}={value}")
PY
    local aim
    aim="$(recall aimWorld)"
    if [ -z "${aim}" ]; then
        echo "stop"
        return 0
    fi
    local wx wz
    read -r wx wz <<< "$(python3 -c "import math;v='${aim}'.strip('()').split(',');print(math.floor(float(v[0])), math.floor(float(v[2])))")"
    # The attacker stands on the same ground as the target, STANDOFF metres west of the aim point.
    # A plate spawned in mid-air falls under Valkyrien Skies' gravity, so the launcher is carried
    # up to Deck 6's height on a column rather than the plate being floated there.
    local ax_site=$((wx - standoff)) az_site=${wz}
    remember ATTACKER_SITE "${ax_site} ${plate_y} ${az_site}"
    echo "forceload add $((ax_site - 8)) $((az_site - 8)) $((ax_site + 8)) $((az_site + 8))"
    sleep 2
    echo "voidcraftdev ship spawnfixture ${ax_site} ${plate_y} ${az_site}"
    sleep 22
    echo "voidcraftdev ship list"
    sleep 2
    local attacker
    attacker="$(other_ship "${target}")"
    if [ -z "${attacker}" ]; then
        echo "stop"
        return 0
    fi
    remember ATTACKER "${attacker}"
    echo "voidcraftdev inspect ship ${attacker}"
    sleep 2
    # The launcher's cell is read off the attacker's own reported frame: the shipyard cell whose
    # centre maps to the aim point's height and bearing, directly above the plate's centre.
    local ax ay az plate_top
    read -r ax ay az plate_top <<< "$(python3 - "${current_log}" "${aim}" <<'PY'
import math, re, sys
log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
aim = [float(v) for v in sys.argv[2].strip("()").split(",")]
frame = re.findall(
    r"modelAnchor=ModelPoint\[x=(-?[0-9.eE+]+), y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\], "
    r"worldAnchor=WorldPoint\[x=(-?[0-9.eE+]+), y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\]", log)[-1]
mx, my, mz, wx, wy, wz = (float(v) for v in frame)
cell_x = math.floor(mx)
cell_y = math.floor(my + (aim[1] - wy))
cell_z = math.floor(mz + (aim[2] - wz))
print(cell_x, cell_y, cell_z, math.floor(my))
PY
)"
    remember LAUNCHER_CELL "(${ax},${ay},${az})"
    echo "forceload add $((ax - 16)) $((az - 16)) $((ax + 16)) $((az + 16))"
    sleep 2
    echo "fill ${ax} $((plate_top + 1)) ${az} ${ax} $((ay - 1)) ${az} minecraft:stone"
    echo "setblock ${ax} ${ay} ${az} voidcraft:launcher_mount[facing=east]"
    echo "setblock $((ax - 1)) ${ay} ${az} voidcraft:launcher_magazine"
    echo "setblock ${ax} ${ay} $((az - 1)) voidcraft:reactor_core"
    sleep 6
    echo "voidcraftdev inspect component ${attacker}"
    sleep 2
    local launcher magazine
    launcher="$(component_id 'voidcraft:launcher/mount')"
    magazine="$(component_id 'voidcraft:launcher/magazine')"
    remember LAUNCHER "${launcher}"
    remember MAGAZINE "${magazine}"

    marker REFUSALS
    echo "voidcraftdev fire ${attacker} ${launcher} ${target}"
    sleep 1
    echo "voidcraftdev fire ${attacker} 999999 ${target}"
    sleep 1
    echo "voidcraftdev fire ${attacker} ${magazine} ${target}"
    sleep 1
    echo "setblock ${ax} $((plate_top + 1)) $((az + 2)) voidcraft:tactical_console"
    sleep 4
    # Guided with no target: accepted at submission, refused by the launcher on the drain.
    echo "voidcraftdev fire ${attacker} ${launcher}"
    sleep 3

    # Damage claims are server configuration read from the world save; the console actor is made
    # entitled to damage the target, and the reload is the operator command production ships.
    mkdir -p "${run_dir}/${level_name}/voidcraft"
    printf 'ship.%s=actor:%s\n' "${target}" "${console_actor}" \
        > "${run_dir}/${level_name}/voidcraft/damage-claims.txt"
    echo "voidcraft protection reload"
    sleep 1

    echo "voidcraftdev inspect component ${target}"
    sleep 2
    local door
    door="$(component_id 'voidcraft:atmosphere/door')"
    remember DOOR "${door}"
    echo "voidcraftdev door ${target} ${door} open"
    sleep 2
    echo "voidcraftdev door ${target} ${door} automatic"
    sleep 2

    # Deck 6's two rooms fill from their own life support. Wait for both to pass 60 kPa.
    local waited=0
    while [ "${waited}" -lt 360 ]; do
        echo "voidcraftdev inspect atmosphere ${target}"
        sleep 5
        waited=$((waited + 5))
        if python3 - "${current_log}" <<'PY'
import re, sys
log = open(sys.argv[1], encoding="utf-8", errors="replace").read().splitlines()
last = [i for i, l in enumerate(log) if "compartments," in l and "cells of volume" in l]
if not last:
    raise SystemExit(1)
rooms = [l for l in log[last[-1]:] if "life support x" in l]
pressures = [float(re.search(r"(\d+) Pa", l).group(1)) for l in rooms[:2]]
raise SystemExit(0 if len(pressures) == 2 and min(pressures) >= 60000 else 1)
PY
        then
            break
        fi
    done

    marker BEFORE
    echo "voidcraftdev inspect component ${target}"
    sleep 2
    echo "voidcraftdev inspect power ${target}"
    sleep 1
    echo "voidcraftdev inspect atmosphere ${target}"
    sleep 1
    echo "voidcraftdev inspect propulsion ${target}"
    sleep 1
    echo "voidcraftdev inspect shield ${target}"
    sleep 1
    echo "voidcraftdev inspect component ${attacker}"
    sleep 2

    marker FIRE
    local applied_before
    applied_before="$(count_lines 'voidcraftdev station command: voidcraft:launcher.request_launch .* was APPLIED')"
    echo "voidcraftdev fire ${attacker} ${launcher} ${target}"
    wait_for_new_line 'voidcraftdev station command: voidcraft:launcher.request_launch .* was APPLIED' \
        "${applied_before}" 10 || true
    # Read the magazine at once: a torpedo magazine racks a replacement round every 200 ticks, so
    # ten seconds from now it would read full again and prove nothing about the launch.
    marker LAUNCHED
    echo "voidcraftdev inspect component ${attacker}"
    # Flight: about 25 ticks under the shipped tuning, then one tick of convergence.
    sleep 4

    marker AFTER
    echo "voidcraftdev inspect component ${target}"
    sleep 2
    echo "voidcraftdev inspect power ${target}"
    sleep 1
    echo "voidcraftdev inspect atmosphere ${target}"
    sleep 1
    echo "voidcraftdev inspect propulsion ${target}"
    sleep 1
    echo "voidcraftdev inspect shield ${target}"
    sleep 1
    echo "voidcraftdev inspect component ${attacker}"
    sleep 1
    echo "voidcraftdev inspect atmosphere ${target}"
    sleep 1
    # Straight to a save and stop while Deck 6 starboard is still venting.
    marker STOP
    echo "stop"
}

drive_boot_two() {
    wait_for_line 'For help, type' 300 || { echo "stop"; return 0; }
    echo "voidcraftdev fire $(recall ATTACKER) $(recall LAUNCHER) $(recall TARGET)"
    sleep 12
    echo "stop"
}

drive_boot_three() {
    wait_for_line 'For help, type' 300 || { echo "stop"; return 0; }
    sleep 10
    local target attacker launcher
    target="$(recall TARGET)"
    attacker="$(recall ATTACKER)"
    launcher="$(recall LAUNCHER)"
    echo "voidcraftdev ship list"
    sleep 2
    marker RESTORED
    echo "voidcraftdev inspect component ${target}"
    sleep 2
    echo "voidcraftdev inspect power ${target}"
    sleep 1
    echo "voidcraftdev inspect atmosphere ${target}"
    sleep 1
    echo "voidcraftdev inspect propulsion ${target}"
    sleep 1
    echo "voidcraftdev inspect component ${attacker}"
    sleep 2

    # The staged-convergence restart. A second round on the same bearing flies through the breach
    # the first one opened and meets the blast door, which opens Deck 6 port to the vented starboard
    # room. The server is stopped on the first poll that sees the round's damage commit (the breach
    # count rising), while port is still venting through the door, so the next boot has to finish a
    # cascade it did not start. The hit is read from the hull, not from the shield: a reload does not
    # bring the fixture's shield back, so the second round meets a bare hull and records no shield hit.
    local known_cells
    known_cells="$(grep -oE '[0-9]+ durable breach cells' "${current_log}" | tail -1 | grep -oE '^[0-9]+' || true)"
    known_cells="${known_cells:-0}"
    marker SECOND
    local applied_before
    applied_before="$(count_lines 'voidcraftdev station command: voidcraft:launcher.request_launch .* was APPLIED')"
    echo "voidcraftdev fire ${attacker} ${launcher} ${target}"
    wait_for_new_line 'voidcraftdev station command: voidcraft:launcher.request_launch .* was APPLIED' \
        "${applied_before}" 10 || true
    local polls=0
    while [ "${polls}" -lt 120 ]; do
        echo "voidcraftdev inspect atmosphere ${target}"
        sleep 0.2
        polls=$((polls + 1))
        local newest
        newest="$(grep -oE '[0-9]+ durable breach cells' "${current_log}" | tail -1 | grep -oE '^[0-9]+' || true)"
        if [ -n "${newest}" ] && [ "${newest}" -gt "${known_cells}" ]; then
            break
        fi
    done
    # Everything the next boot is compared against, read in the same breath as the stop.
    marker INTERRUPTED
    echo "voidcraftdev inspect component ${target}"
    echo "voidcraftdev inspect power ${target}"
    echo "voidcraftdev inspect atmosphere ${target}"
    echo "stop"
}

drive_boot_four() {
    wait_for_line 'For help, type' 300 || { echo "stop"; return 0; }
    local target
    target="$(recall TARGET)"
    # The first atmosphere the reloaded ship reports, as soon as it reports one: a reload that kept
    # the gas is still venting it here; one that dropped it shows empty rooms and nothing moving.
    marker FIRST
    local polls=0
    while [ "${polls}" -lt 120 ]; do
        echo "voidcraftdev inspect atmosphere ${target}"
        sleep 0.25
        polls=$((polls + 1))
        if [ "$(count_lines 'atmosphere solved, active')" -gt 0 ]; then
            break
        fi
    done
    sleep 10
    echo "voidcraftdev ship list"
    sleep 2
    marker RESUMED
    echo "voidcraftdev inspect component ${target}"
    sleep 2
    echo "voidcraftdev inspect atmosphere ${target}"
    sleep 1
    echo "voidcraftdev inspect power ${target}"
    sleep 2
    echo "stop"
}

boot() {
    local log="$1"
    local driver="$2"
    shift 2
    : > "${log}"
    current_log="${log}"
    set +e
    "${driver}" | ./gradlew runServer --no-daemon --console=plain "$@" 2>&1 | tee -a "${log}" > /dev/null
    local status="${PIPESTATUS[1]}"
    set -e
    return "${status}"
}

# Issue #31's canonical hull is a lightly shielded ship — one emitter on its starboard face — and its
# whole cascade is sized for one torpedo that defeats that face and carries about 1900 of its 2000
# onward. That is the Issue #21 reference balance (96 watt-ticks per emitter). The standard balance
# gives an emitter 1000, which stops the same torpedo at the armour, so every boot names the profile
# the fixture was designed against rather than depending on whatever the default happens to be.
shields="-Dvoidcraft.shieldTuning=issue21"

echo "==> boot 1: build, arm, fire, and stop while venting"
boot "${log_one}" drive_boot_one -Dvoidcraft.devCommands=true "${shields}" || true
echo "==> boot 2: restart without the developer flag"
boot "${log_two}" drive_boot_two "${shields}" || true
echo "==> boot 3: restart with the flag, read the outcome back, fire again, and stop mid-cascade"
boot "${log_three}" drive_boot_three -Dvoidcraft.devCommands=true "${shields}" || true
echo "==> boot 4: resume the cascade the last boot was stopped in the middle of"
boot "${log_four}" drive_boot_four -Dvoidcraft.devCommands=true "${shields}" || true

echo "==> asserting"
python3 scripts/torpedo-cascade-assert.py \
    "${state_file}" "${log_one}" "${log_two}" "${log_three}" "${log_four}" "${summary_file}"
