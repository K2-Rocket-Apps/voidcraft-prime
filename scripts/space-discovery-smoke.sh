#!/usr/bin/env bash
#
# Issue #38 slice 3, live: per-player discovery, the ion current, vessels, and the reconnect and restart of all of
# them, on a real dedicated server with TWO real development clients under two Xvfb displays (ADR-0109 D8 to D11).
# Like scripts/space-content-smoke.sh and scripts/space-realization-smoke.sh it decides: scripts/space-discovery-judge.py
# prints PASS or FAIL per assertion and the exit status says which.
#
# Stage A, a fresh world (a fixed level seed, so the rocks are the same every run), SpaceWitnessA on the first display and
# SpaceWitnessB on the second. Phases, in order (SPACE_DISCOVERY_PHASES picks some):
#   discovery  Both stand 400 m from the Cradle's ion current in spectator: neither sky holds it, `space discoveries` is
#              empty and `space objects near` lists it as hidden. A steps into its 96 m field: the server logs the
#              discovery on the same or the next tick, A's own client holds the key (SIMULATED) within a few ticks,
#              B's client has NEVER held it (and the witness counted every sky it received, so a skipped sky cannot hide a
#              leak), and the server counts one discovery. A backs off 600 m and its sky holds the glow while B's does
#              not; each client's framebuffer is read and a screenshot kept.
#   push       A, in survival in a full suit with a full tank, is put at rest in the field's centre and its position is
#              sampled with the server tick every second for 15 s: a quadratic fit gives the acceleration, which must be
#              0.3 m/s^2 within 20% along the direction `space objects inspect` prints. B, in survival in a suit inside a
#              glass box with water in it (so not weightless), is NOT pushed and so enters the field and discovers it only
#              after the assertion that it had never held the key. A control sample of A outside the field sits still.
#              Health stays 20 and the server log has no rewind for the whole stage.
#   vessel     A fixture ship is built in space, `space vessels bind` binds the declared vessel to it, and both clients are
#              placed 19,980 m away: both hold it. A is placed 20,040 m away: gone, while B still holds it. A stands on the
#              plate: its sky never holds the key while aboard, B's does. Unbinding drops it from B's next sky and rebinding
#              brings it back.
#   fly        The same ship is given engines and flies 1.5 km east under its autopilot, past a curated rock 150 m off its line,
#              with A parked 19,500 m west of it and B 20,500 m east, nobody within 19 km of the rock: A's sky holds the
#              vessel at the start and not at the end, B's the other way round (the naked-eye range crossed by a moving
#              hull, seen by two clients), and the server holds the rock ACTIVE with the cause HULL_RANGE and built while the
#              hull is near, and not once it has gone and the grace has passed.
#   reconnect  A's client is stopped and started again with the same name: its first sky holds the anomaly, B's client is
#              unchanged.
# Stage B, the same world restarted, A back and a NEW player C (never discovered anything) on the second display: the
# discoveries and the binding are what stage A ended with, A is told the anomaly in its first sky, C is not until it enters
# the field, and the bound ship resolves again once it is loaded and is told to an observer 19,980 m away.
# Stage C, four worlds, no client: a corrupt space-objects.dat, one from a newer schema (4), each left byte for byte with
# procedural placement off and the curated anomaly still listed; and a hand-built schema 2 file with one object state that
# boots, is reported and is left byte for byte.
#
# What it does NOT show, and says so: the clients run under Xvfb with Mesa's software rasteriser, so frame times mean
# nothing for a player's hardware and are not recorded; whether the glow is *convincing* is a judgement made by looking
# at the screenshots it keeps.
#
# Usage: scripts/space-discovery-smoke.sh
#   SPACE_DISCOVERY_DISPLAY_A    X display for the first client (default :97)
#   SPACE_DISCOVERY_DISPLAY_B    X display for the second client (default :95)
#   SPACE_DISCOVERY_STAGES       which stages to run, in order (default ABC; B needs A's world)
#   SPACE_DISCOVERY_PHASES       which phases of stage A to run (default "discovery push vessel fly reconnect"; fly needs vessel)
#   SPACE_DISCOVERY_EVIDENCE     1 copies the screenshots, the summary and the evidence lines into
#                                verification/issue-38-space-content/pr3/ (default 0)
# Exit: 0 only when every assertion passes.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
summary_file="${report_dir}/space-discovery-smoke.txt"
evidence_dir="verification/issue-38-space-content/pr3"
run_dir="run"
world_a="voidcraft-space-discovery"
world_corrupt="voidcraft-space-disc-corrupt"
world_newer="voidcraft-space-disc-newer"
world_legacy="voidcraft-space-disc-legacy"
display_a="${SPACE_DISCOVERY_DISPLAY_A:-:97}"
display_b="${SPACE_DISCOVERY_DISPLAY_B:-:95}"
stages="${SPACE_DISCOVERY_STAGES:-ABC}"
phases="${SPACE_DISCOVERY_PHASES:-discovery push vessel fly reconnect}"
witness_source="verification/issue-38-space-content/SpaceDiscoveryWitness.java.txt"
witness_destination="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/SpaceDiscoveryWitness.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
level_seed=38038

# The Cradle's ion current (default-pack.json): a 96 m field centred on (150000.5, 128.5, 400.5).
cx=150000.5; cy=128.5; cz=400.5
# Where the harness vessel's fixture ship is built, far from every region and every belt.
vx=1000000; vy=128; vz=1000000

mkdir -p "${report_dir}" "${run_dir}"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${summary_file}"
backup_dir="$(mktemp -d)"

restore() {
    set +e
    local who group xvfb
    for who in a b; do
        group="$(grep -E "^CLIENT_GROUP_${who}=" "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
        xvfb="$(grep -E "^XVFB_PID_${who}=" "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
        [ -n "${group}" ] && kill -TERM "-${group}" 2>/dev/null
        [ -n "${xvfb}" ] && kill "${xvfb}" 2>/dev/null
    done
    # Put back only what this run put there: a harness another run installed is not this run's to remove.
    if [ "${witness_installed}" = 1 ]; then
        rm -f "${witness_destination}"
        [ -f "${backup_dir}/client-bootstrap" ] && cp "${backup_dir}/client-bootstrap" "${client_bootstrap}"
    fi
    rm -rf "${backup_dir}"
}
witness_installed=0
trap restore EXIT

if [ -e "${witness_destination}" ] || grep -q "SpaceDiscoveryWitness.register()" "${client_bootstrap}"; then
    echo "FAIL: a previous space-discovery witness harness is still installed; restore it first" >&2
    exit 2
fi
cp "${client_bootstrap}" "${backup_dir}/client-bootstrap"
cp "${witness_source}" "${witness_destination}"
witness_installed=1
python3 -I - "${client_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
text = open(path, encoding="utf-8").read()
needle = "public void onInitializeClient() {"
if text.count(needle) != 1:
    raise SystemExit("client bootstrap initializer signature was not unique")
open(path, "w", encoding="utf-8").write(text.replace(
    needle, needle + "\n        SpaceDiscoveryWitness.register();", 1))
PY
grep -q "SpaceDiscoveryWitness.register()" "${client_bootstrap}" || {
    echo "FAIL: could not install the client witness harness" >&2
    exit 2
}

free_port() {
    python3 -I - <<'PY'
import socket
with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    print(probe.getsockname()[1])
PY
}

write_properties() {
    local level="$1" port="$2"
    cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level}
level-type=minecraft\\:flat
level-seed=${level_seed}
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=10
simulation-distance=4
max-players=4
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${port}
PROPERTIES
}

current_log=""
client_log_a="${report_dir}/space-discovery-client-a.log"
client_log_b="${report_dir}/space-discovery-client-b.log"
: > "${client_log_a}"
: > "${client_log_b}"
offset_a=0; offset_b=0
seq_a=0; seq_b=0

wait_for_line() {
    local pattern="$1" timeout_seconds="$2" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if grep -qE -- "${pattern}" "${current_log}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

# A client's log is one file for the whole run (the judge splits it by session), so every wait reads only what the
# current client has written since it started.
client_log_of() { if [ "$1" = a ]; then echo "${client_log_a}"; else echo "${client_log_b}"; fi; }
client_dir_of() { echo "${run_dir}/space-discovery-$1"; }
display_of() { if [ "$1" = a ]; then echo "${display_a}"; else echo "${display_b}"; fi; }
offset_of() { if [ "$1" = a ]; then echo "${offset_a}"; else echo "${offset_b}"; fi; }

wait_for_client_line() {
    local who="$1" pattern="$2" timeout_seconds="$3" waited=0 log offset
    log="$(client_log_of "${who}")"
    offset="$(offset_of "${who}")"
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if tail -n "+$((offset + 1))" "${log}" | grep -qE -- "${pattern}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

start_client() {
    local who="$1" port="$2" name="$3" display dir log group pid
    display="$(display_of "${who}")"
    dir="$(client_dir_of "${who}")"
    log="$(client_log_of "${who}")"
    mkdir -p "${dir}"
    : > "${dir}/discovery-witness-control.txt"
    if [ "${who}" = a ]; then offset_a="$(wc -l < "${log}")"; seq_a=0; else offset_b="$(wc -l < "${log}")"; seq_b=0; fi
    command -v Xvfb >/dev/null 2>&1 || {
        echo "FAIL: Xvfb is required for the live client leg" >&2
        return 1
    }
    echo "==> starting the real client ${name} (${who}) on ${display}" >&2
    Xvfb "${display}" -screen 0 1280x720x24 -nolisten tcp > "${report_dir}/space-discovery-xvfb-${who}.log" 2>&1 &
    local xvfb_pid=$!
    sleep 2
    DISPLAY="${display}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${repository_root}/${dir} --width 1280 --height 720 --username ${name} --quickPlayMultiplayer 127.0.0.1:${port}" \
        >> "${log}" 2>&1 < /dev/null &
    pid=$!
    sleep 1
    group="$(ps -o pgid= -p "${pid}" 2>/dev/null | tr -d ' ' || true)"
    printf 'CLIENT_GROUP_%s=%s\nXVFB_PID_%s=%s\n' "${who}" "${group}" "${who}" "${xvfb_pid}" >> "${summary_file}"
}

stop_client() {
    local who="$1" group xvfb
    group="$(grep -E "^CLIENT_GROUP_${who}=" "${summary_file}" | tail -1 | cut -d= -f2-)"
    xvfb="$(grep -E "^XVFB_PID_${who}=" "${summary_file}" | tail -1 | cut -d= -f2-)"
    [ -n "${group}" ] && kill -TERM "-${group}" 2>/dev/null || true
    [ -n "${xvfb}" ] && kill "${xvfb}" 2>/dev/null || true
    sleep 3
}

witness() {
    local who="$1" sequence
    shift
    if [ "${who}" = a ]; then seq_a=$((seq_a + 1)); sequence="${seq_a}"; else seq_b=$((seq_b + 1)); sequence="${seq_b}"; fi
    printf '%s %s\n' "${sequence}" "$*" >> "$(client_dir_of "${who}")/discovery-witness-control.txt"
    wait_for_client_line "${who}" "DISCOVERY-WITNESS ${sequence} " 90
}

both() {
    witness a "$@" || true
    witness b "$@" || true
}

# Ask the console a question and bracket the answer, so it can be cut out of the log afterwards.
ask() {
    local label="$1"
    shift
    echo "say SPACE-DISCOVERY-BEGIN-${label}"
    echo "$*"
    echo "say SPACE-DISCOVERY-END-${label}"
    wait_for_line "SPACE-DISCOVERY-END-${label}" 60 || true
}

begin() { echo "say SPACE-DISCOVERY-BEGIN-$1"; }
finish() {
    echo "say SPACE-DISCOVERY-END-$1"
    wait_for_line "SPACE-DISCOVERY-END-$1" 60 || true
}

# Stand a player in voidcraft:space, optionally facing a point.
tp_to() {
    local name="$1" x="$2" y="$3" z="$4"
    if [ "$#" -ge 7 ]; then
        echo "execute in voidcraft:space run tp ${name} ${x} ${y} ${z} facing $5 $6 $7"
    else
        echo "execute in voidcraft:space run tp ${name} ${x} ${y} ${z}"
    fi
}

suit_up() {
    local name="$1"
    echo "item replace entity ${name} armor.head with voidcraft:space_helmet"
    echo "item replace entity ${name} armor.chest with voidcraft:space_suit{\"voidcraft:air_ticks\":6000}"
    echo "item replace entity ${name} armor.legs with voidcraft:space_leggings"
    echo "item replace entity ${name} armor.feet with voidcraft:space_boots"
}

# Every second for <count> seconds: the server's game tick, then each named player's position, in one burst.
sample() {
    local label="$1" count="$2" name i
    shift 2
    begin "${label}"
    for ((i = 0; i < count; i++)); do
        echo "time query gametime"
        for name in "$@"; do
            echo "data get entity ${name} Pos"
        done
        sleep 1
    done
    finish "${label}"
}

# Ask until a line of the answer matches. The answer is bracketed and read back from the current log.
await_answer() {
    local pattern="$1" timeout_seconds="$2" command="$3" waited=0 label
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        poll_serial=$((poll_serial + 1))
        label="poll${poll_serial}"
        ask "${label}" "${command}"
        if sed -n "/SPACE-DISCOVERY-BEGIN-${label}/,/SPACE-DISCOVERY-END-${label}/p" "${current_log}" \
                | grep -qE -- "${pattern}"; then
            return 0
        fi
        sleep 2
        waited=$((waited + 3))
    done
    return 1
}
poll_serial=0

# The last `label` answer as one line each, for the shell's own use (the judge reads the log itself).
answer() {
    sed -n "/SPACE-DISCOVERY-BEGIN-$1/,/SPACE-DISCOVERY-END-$1/p" "${current_log}"
}

# ---------------------------------------------------------------------------------------------------------
# Stage A
# ---------------------------------------------------------------------------------------------------------

has_phase() { [[ " ${phases} " == *" $1 "* ]]; }

drive_a() {
    local name_a="SpaceWitnessA" name_b="SpaceWitnessB"
    wait_for_line 'For help, type' 420 || { echo "stop"; return 0; }
    wait_for_line 'Voidcraft space content: types=' 60 || { echo "stop"; return 0; }
    ask status "voidcraftdev space content status"
    ask d0 "voidcraftdev space discoveries"
    ask v0 "voidcraftdev space vessels"
    ask inspect_current "voidcraftdev space objects inspect voidcraft:cradle_current"

    start_client a "${server_port}" "${name_a}" || { echo "stop"; return 0; }
    wait_for_client_line a 'DISCOVERY-WITNESS JOINED' 480 || { echo "stop"; return 0; }
    start_client b "${server_port}" "${name_b}" || { echo "stop"; return 0; }
    wait_for_client_line b 'DISCOVERY-WITNESS JOINED' 480 || { echo "stop"; return 0; }
    echo "gamemode spectator ${name_a}"
    echo "gamemode spectator ${name_b}"
    sleep 2
    both hidegui on

    if has_phase discovery; then
        # 400 m from the field's centre, facing it.
        tp_to "${name_a}" "${cx}" "${cy}" "800.5" "${cx}" "${cy}" "${cz}"
        tp_to "${name_b}" "150030.5" "${cy}" "800.5" "${cx}" "${cy}" "${cz}"
        sleep 5
        both mark s1
        sleep 8
        both sky s1
        both report s1
        ask d1 "voidcraftdev space discoveries"
        ask near1 "execute positioned ${cx} ${cy} 800.5 run voidcraftdev space objects near 1000 50"
        witness a shot a_s1_before || true
        witness b shot b_s1_before || true
        both pixels s1

        # A steps into the field, 20 m from its centre.
        both mark s2
        begin enter
        echo "time query gametime"
        tp_to "${name_a}" "${cx}" "${cy}" "420.5" "${cx}" "${cy}" "${cz}"
        echo "time query gametime"
        finish enter
        sleep 6
        both sky s2
        both report s2
        ask d2 "voidcraftdev space discoveries"
        ask d2a "voidcraftdev space discoveries ${name_a}"
        ask d2b "voidcraftdev space discoveries ${name_b}"
        witness a shot a_s2_inside || true

        # A backs off 600 m from the centre; B comes to the same distance, undiscovered.
        tp_to "${name_a}" "${cx}" "${cy}" "1000.5" "${cx}" "${cy}" "${cz}"
        tp_to "${name_b}" "150030.5" "${cy}" "1000.5" "${cx}" "${cy}" "${cz}"
        sleep 8
        both mark s3
        sleep 6
        both sky s3
        witness a shot a_s3_glow || true
        witness b shot b_s3_noglow || true
        both pixels s3
        witness a hidegui off || true
        witness a shot a_s3_glow_hud || true
        witness a hidegui on || true
    fi

    if has_phase push; then
        # Both come to 120 m from the field's centre first: a command that reads or writes a block needs its chunk
        # loaded, and a spectator 600 m away loads none of the field's.
        tp_to "${name_a}" "${cx}" "${cy}" "520.5" "${cx}" "${cy}" "${cz}"
        tp_to "${name_b}" "150030.5" "${cy}" "520.5" "${cx}" "${cy}" "${cz}"
        sleep 8
        # The field is clear at its centre, and nothing but the anomaly is within 140 m of it.
        ask air_centre "execute in voidcraft:space if block 150000 128 400 minecraft:air"
        ask near_centre "execute positioned ${cx} ${cy} ${cz} run voidcraftdev space objects near 140 20"
        # B's glass box, 40 m from the centre, with a layer of water in it.
        echo "execute in voidcraft:space run fill 150038 126 418 150042 130 422 minecraft:glass hollow"
        echo "execute in voidcraft:space run fill 150039 127 419 150041 127 421 minecraft:water"
        sleep 2
        ask water_box "execute in voidcraft:space if block 150040 127 420 minecraft:water"
        echo "gamemode survival ${name_a}"
        echo "gamemode survival ${name_b}"
        suit_up "${name_a}"
        suit_up "${name_b}"
        both mark s4
        # B was never in the field: this is the last thing its client is asked before it enters.
        witness b sky s4_before || true
        begin push_start
        echo "time query gametime"
        tp_to "${name_a}" "${cx}" "${cy}" "${cz}"
        tp_to "${name_b}" "150040.5" "127.0" "420.5"
        echo "time query gametime"
        finish push_start
        sleep 8
        sample push 16 "${name_a}" "${name_b}"
        ask health_a "data get entity ${name_a} Health"
        ask health_b "data get entity ${name_b} Health"
        ask d4 "voidcraftdev space discoveries"
        both sky s4
        both report s4
        witness a shot a_s4_field || true
        witness b shot b_s4_box || true
        # The control: A outside the field, weightless, at rest, for the same 15 seconds.
        tp_to "${name_a}" "${cx}" "${cy}" "800.5"
        sleep 8
        sample control 16 "${name_a}"
        ask health_a2 "data get entity ${name_a} Health"
        # Back to spectators.
        echo "gamemode spectator ${name_a}"
        echo "gamemode spectator ${name_b}"
        sleep 2
    fi

    if has_phase vessel; then
        # The fixture ship, built where nothing else is, with its chunks held while it is assembled.
        echo "execute in voidcraft:space run forceload add $((vx - 16)) $((vz - 16)) $((vx + 16)) $((vz + 16))"
        sleep 6
        echo "execute in voidcraft:space if loaded ${vx} ${vy} ${vz} run say SPACE-DISCOVERY-LOADED"
        wait_for_line 'SPACE-DISCOVERY-LOADED' 120 || echo "vessel: the ship's chunk never loaded" >&2
        echo "execute in voidcraft:space run voidcraftdev ship spawnfixture ${vx} ${vy} ${vz}"
        wait_for_line 'test ship assembled' 120 || echo "vessel: no ship was assembled" >&2
        sleep 25
        ask shiplist "voidcraftdev ship list"
        local ship_id
        ship_id="$(answer shiplist | grep -oE 'ship#[0-9]+' | grep -oE '[0-9]+' | tail -1 || true)"
        echo "ship id ${ship_id}" >&2
        ask bind "voidcraftdev space vessels bind voidcraft:harness_vessel ${ship_id:-1}"
        ask bind_again "voidcraftdev space vessels bind voidcraft:harness_vessel ${ship_id:-1}"
        ask bind_bad "voidcraftdev space vessels bind voidcraft:nothing_declared ${ship_id:-1}"
        sleep 3
        ask v1 "voidcraftdev space vessels"
        local pose x y z
        pose="$(answer v1 | grep -oE 'resolves at \(-?[0-9.]+, -?[0-9.]+, -?[0-9.]+\)' | head -1 || true)"
        read -r x y z < <(echo "${pose}" | sed -E 's/resolves at \((-?[0-9.]+), (-?[0-9.]+), (-?[0-9.]+)\)/\1 \2 \3/') || true
        x="${x:-${vx}.5}"; y="${y:-${vy}.5}"; z="${z:-${vz}.5}"
        echo "vessel pose ${x} ${y} ${z}" >&2
        local near far
        near="$(python3 -I -c "print(f'{float(\"${x}\") + 19980:.1f}')")"
        far="$(python3 -I -c "print(f'{float(\"${x}\") + 20040:.1f}')")"
        both mark s6a
        tp_to "${name_a}" "${near}" "${y}" "${z}" "${x}" "${y}" "${z}"
        tp_to "${name_b}" "${near}" "${y}" "$(python3 -I -c "print(f'{float(\"${z}\") + 30:.1f}')")" "${x}" "${y}" "${z}"
        sleep 10
        both sky s6a
        both mark s6b
        tp_to "${name_a}" "${far}" "${y}" "${z}" "${x}" "${y}" "${z}"
        sleep 10
        both sky s6b
        # A stands in the plate's own volume (the Ship API's aboard rule asks whether a player is inside a ship's
        # volume, and a one-block plate has no deck to stand above); B stays 19,980 m out.
        both mark s6c
        tp_to "${name_a}" "${x}" "${y}" "${z}"
        sleep 10
        both sky s6c
        both report s6c
        witness a shot a_s6_aboard || true
        # Unbound, then bound again.
        both mark s6d
        ask unbind "voidcraftdev space vessels unbind voidcraft:harness_vessel"
        ask v2 "voidcraftdev space vessels"
        sleep 8
        both sky s6d
        both mark s6e
        ask rebind "voidcraftdev space vessels bind voidcraft:harness_vessel ${ship_id:-1}"
        sleep 8
        both sky s6e
        ask v3 "voidcraftdev space vessels"
        tp_to "${name_a}" "${near}" "${y}" "${z}" "${x}" "${y}" "${z}"
        sleep 8
        witness a shot a_s6_vessel_far || true
        echo "execute in voidcraft:space run forceload remove $((vx - 16)) $((vz - 16)) $((vx + 16)) $((vz + 16))"
    fi

    # The ship's pose when stage A ends, for stage B to look for it where it is (the fly phase moves it).
    local ship_pose_file="${report_dir}/space-discovery.ship-pose"
    if has_phase fly && has_phase vessel; then
        # The vessel phase left the plate bound at (x, y, z). It is given engines, A is parked 19,500 m west of it and B
        # 20,500 m east, and it flies east: the naked-eye range of 20,000 m is crossed by a moving hull, in both
        # directions, and a curated rock 150 m off its line is held by the hull alone (no player is within 19 km).
        local west east goal poll arrived pose_x
        west="$(python3 -I -c "print(f'{float(\"${x}\") - 19500:.1f}')")"
        east="$(python3 -I -c "print(f'{float(\"${x}\") + 20500:.1f}')")"
        goal="$(python3 -I -c "print(int(float(\"${x}\")) + 1500)")"
        tp_to "${name_a}" "${west}" "${y}" "${z}" "${x}" "${y}" "${z}"
        tp_to "${name_b}" "${east}" "${y}" "${z}" "${x}" "${y}" "${z}"
        both mark f0
        sleep 10
        both sky f0
        ask fa0 "voidcraftdev space activity"
        ask finstall "voidcraftdev fixture install ${ship_id:-1}"
        sleep 5
        ask fgoto "voidcraftdev helm ${ship_id:-1} autopilot goto ${goal} ${vy} ${vz}"
        arrived=0
        for poll in $(seq 1 100); do
            ask "fa${poll}" "voidcraftdev space activity"
            ask "fv${poll}" "voidcraftdev space vessels"
            pose_x="$(answer "fv${poll}" | grep -oE 'resolves at \(-?[0-9.]+' | head -1 | grep -oE -- '-?[0-9.]+$' || true)"
            echo "fly poll ${poll} x=${pose_x:-?}" >&2
            if [ -n "${pose_x}" ] && python3 -I -c "import sys; sys.exit(0 if float('${pose_x}') >= float('${x}') + 1000 else 1)"; then
                arrived=1
                break
            fi
            sleep 3
        done
        echo "fly arrived ${arrived} after ${poll} polls" >&2
        # Past 1,000 m the hull is 650 m from the rock's edge, well outside its 320 m: after the 10 s grace the rock is
        # released, and the two skies have crossed the naked-eye range.
        ask fa_near "voidcraftdev space activity"
        both mark f1
        sleep 16
        both sky f1
        ask fa_end "voidcraftdev space activity"
        ask fv_end "voidcraftdev space vessels"
        ask fstop "voidcraftdev helm ${ship_id:-1} stop"
        sleep 3
        ask fv_stopped "voidcraftdev space vessels"
        answer fv_stopped | grep -oE 'resolves at \(-?[0-9.]+, -?[0-9.]+, -?[0-9.]+\)' | head -1 \
            | sed -E 's/resolves at \((-?[0-9.]+), (-?[0-9.]+), (-?[0-9.]+)\)/\1 \2 \3/' > "${ship_pose_file}" || true
    fi

    if has_phase reconnect; then
        # A goes back 300 m outside the field, is saved there, and its client is stopped and started again.
        tp_to "${name_a}" "${cx}" "${cy}" "700.5" "${cx}" "${cy}" "${cz}"
        sleep 5
        both sky s7_before
        ask d7_before "voidcraftdev space discoveries"
        echo "save-all flush"
        sleep 4
        stop_client a
        sleep 4
        start_client a "${server_port}" "${name_a}" || { echo "stop"; return 0; }
        wait_for_client_line a 'DISCOVERY-WITNESS JOINED' 480 || { echo "stop"; return 0; }
        sleep 12
        witness a sky s7_after || true
        witness a report s7_after || true
        witness b sky s7_b_after || true
        witness a hidegui on || true
        witness a shot a_s7_reconnected || true
        ask d7_after "voidcraftdev space discoveries"
    fi
    ask d_end "voidcraftdev space discoveries"
    ask v_end "voidcraftdev space vessels"
    echo "save-all flush"
    sleep 3
    echo "stop"
}

# ---------------------------------------------------------------------------------------------------------
# Stage B
# ---------------------------------------------------------------------------------------------------------

drive_b() {
    local name_a="SpaceWitnessA" name_c="SpaceWitnessC"
    wait_for_line 'For help, type' 420 || { echo "stop"; return 0; }
    wait_for_line 'Voidcraft space content: types=' 60 || { echo "stop"; return 0; }
    ask status "voidcraftdev space content status"
    ask d0 "voidcraftdev space discoveries"
    ask v0 "voidcraftdev space vessels"
    sha256sum "${run_dir}/${world_a}/voidcraft/space-objects.dat" > "${report_dir}/space-discovery.b-before.sha"

    start_client a "${server_port}" "${name_a}" || { echo "stop"; return 0; }
    wait_for_client_line a 'DISCOVERY-WITNESS JOINED' 480 || { echo "stop"; return 0; }
    start_client b "${server_port}" "${name_c}" || { echo "stop"; return 0; }
    wait_for_client_line b 'DISCOVERY-WITNESS JOINED' 480 || { echo "stop"; return 0; }
    echo "gamemode spectator ${name_a}"
    echo "gamemode spectator ${name_c}"
    sleep 2
    both hidegui on
    # Both 300 m outside the field.
    tp_to "${name_a}" "${cx}" "${cy}" "700.5" "${cx}" "${cy}" "${cz}"
    tp_to "${name_c}" "150030.5" "${cy}" "700.5" "${cx}" "${cy}" "${cz}"
    sleep 12
    both sky sb1
    both report sb1
    witness a shot a_sb1_restart || true
    witness b shot b_sb1_undiscovered || true
    ask db1 "voidcraftdev space discoveries"
    # C enters the field.
    both mark sb2
    begin enter_c
    echo "time query gametime"
    tp_to "${name_c}" "${cx}" "${cy}" "420.5" "${cx}" "${cy}" "${cz}"
    echo "time query gametime"
    finish enter_c
    sleep 6
    both sky sb2
    ask db2 "voidcraftdev space discoveries"
    ask db2c "voidcraftdev space discoveries ${name_c}"
    # The bound ship, held loaded so it resolves, and told to an observer 19,980 m away.
    # Where stage A left the ship (the fly phase moves it), else where it was built.
    local bx="${vx}" by="${vy}" bz="${vz}"
    if [ -s "${report_dir}/space-discovery.ship-pose" ]; then
        read -r bx by bz < "${report_dir}/space-discovery.ship-pose" || true
        bx="${bx%.*}"; by="${by%.*}"; bz="${bz%.*}"
    fi
    echo "execute in voidcraft:space run forceload add $((bx - 16)) $((bz - 16)) $((bx + 16)) $((bz + 16))"
    tp_to "${name_a}" "${bx}.5" "$((by + 3)).5" "${bz}.5"
    sleep 12
    ask vb1 "voidcraftdev space vessels"
    local pose x y z near
    pose="$(answer vb1 | grep -oE 'resolves at \(-?[0-9.]+, -?[0-9.]+, -?[0-9.]+\)' | head -1 || true)"
    read -r x y z < <(echo "${pose}" | sed -E 's/resolves at \((-?[0-9.]+), (-?[0-9.]+), (-?[0-9.]+)\)/\1 \2 \3/') || true
    x="${x:-${vx}.5}"; y="${y:-${vy}.5}"; z="${z:-${vz}.5}"
    near="$(python3 -I -c "print(f'{float(\"${x}\") + 19980:.1f}')")"
    both mark sb3
    tp_to "${name_a}" "${near}" "${y}" "${z}" "${x}" "${y}" "${z}"
    sleep 10
    witness a sky sb3 || true
    ask vb2 "voidcraftdev space vessels"
    echo "execute in voidcraft:space run forceload remove $((bx - 16)) $((bz - 16)) $((bx + 16)) $((bz + 16))"
    echo "save-all flush"
    sleep 3
    echo "stop"
}

# ---------------------------------------------------------------------------------------------------------
# Stage C
# ---------------------------------------------------------------------------------------------------------

drive_c() {
    wait_for_line 'For help, type' 420 || { echo "stop"; return 0; }
    wait_for_line 'Voidcraft space content: types=' 60 || { echo "stop"; return 0; }
    ask status "voidcraftdev space content status"
    ask near "execute positioned 150000.5 128.5 0.5 run voidcraftdev space objects near 4000 500"
    ask activity "voidcraftdev space activity"
    ask d0 "voidcraftdev space discoveries"
    echo "stop"
}

run_server() {
    # run_server <driver> <log>
    local driver="$1"
    current_log="$2"
    : > "${current_log}"
    set +e
    "${driver}" | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true 2>&1 | tee -a "${current_log}"
    last_status="${PIPESTATUS[1]}"
    set -e
}

log_a="${report_dir}/space-discovery-a.log"
log_b="${report_dir}/space-discovery-b.log"
log_c1="${report_dir}/space-discovery-c1.log"
log_c2="${report_dir}/space-discovery-c2.log"
log_c3="${report_dir}/space-discovery-c3.log"
status_a=skipped; status_b=skipped; status_c1=skipped; status_c2=skipped; status_c3=skipped

if [[ "${stages}" == *A* ]]; then
    echo "==> stage A: a fresh world, two real clients, discovery, the push, a vessel, a reconnect" >&2
    rm -f "${report_dir}/space-discovery.ship-pose"
    rm -rf "${run_dir}/${world_a}" "${run_dir}/crash-reports" "$(client_dir_of a)/screenshots" "$(client_dir_of b)/screenshots"
    mkdir -p "${run_dir}/${world_a}/voidcraft"
    # The operator's file declares the one vessel the proof binds. (The default pack declares none.)
    cat > "${run_dir}/${world_a}/voidcraft/space-content.json" <<'JSON'
{"schema": 1,
 "vessels": [{"id": "voidcraft:harness_vessel", "appearance": "vessel_hull"}],
 "curated": [{"id": "voidcraft:fly_rock", "type": "voidcraft:rock", "at": [1000350, 128, 1000150], "radius_m": 16}]}
JSON
    server_port="$(free_port)"
    write_properties "${world_a}" "${server_port}"
    run_server drive_a "${log_a}"
    status_a="${last_status}"
    stop_client a
    stop_client b
    cp "${run_dir}/${world_a}/voidcraft/space-objects.dat" "${report_dir}/space-discovery.after-a.dat" 2>/dev/null || true
fi

if [[ "${stages}" == *B* ]]; then
    echo "==> stage B: the same world restarted, A back, and a new player C" >&2
    server_port="$(free_port)"
    write_properties "${world_a}" "${server_port}"
    run_server drive_b "${log_b}"
    status_b="${last_status}"
    stop_client a
    stop_client b
    sha256sum "${run_dir}/${world_a}/voidcraft/space-objects.dat" > "${report_dir}/space-discovery.b-after.sha"
fi

if [[ "${stages}" == *C* ]]; then
    echo "==> stage C: a corrupt space-objects.dat, one from a newer schema, and a hand-built schema 2 one" >&2
    rm -rf "${run_dir}/${world_corrupt}" "${run_dir}/${world_newer}" "${run_dir}/${world_legacy}"
    mkdir -p "${run_dir}/${world_corrupt}/voidcraft" "${run_dir}/${world_newer}/voidcraft" \
        "${run_dir}/${world_legacy}/voidcraft"
    python3 -I - "${run_dir}/${world_corrupt}/voidcraft/space-objects.dat" \
        "${run_dir}/${world_newer}/voidcraft/space-objects.dat" \
        "${run_dir}/${world_legacy}/voidcraft/space-objects.dat" <<'PY'
import struct, sys, zlib
corrupt, newer, legacy = sys.argv[1:4]
open(corrupt, "wb").write(bytes(range(1, 40)))


def framed(version, body):
    payload = struct.pack(">i", version) + body
    return struct.pack(">q", zlib.crc32(payload)) + payload


def part(text):
    data = text.encode("ascii")
    return struct.pack(">H", len(data)) + data


# A well-formed file in schema 4, which this build does not know: version 4, a valid checksum.
open(newer, "wb").write(framed(4, struct.pack(">qiqi", 1_000_000, 6, 7, 1)))
# A hand-built schema 2 file: the standard lattice, seed 7, generation 1, and one begun (not finished) rock.
body = struct.pack(">qiqi", 1_000_000, 6, 7, 1) + struct.pack(">i", 1)
body += part("voidcraft") + part("first_rock") + bytes([0]) + struct.pack(">qq", 24, 123456789)
body += struct.pack(">iii", 150300, 128, -200)
open(legacy, "wb").write(framed(2, body))
PY
    for world in "${world_corrupt}" "${world_newer}" "${world_legacy}"; do
        sha256sum "${run_dir}/${world}/voidcraft/space-objects.dat" > "${report_dir}/space-discovery.${world}-before.sha"
    done
    server_port="$(free_port)"
    write_properties "${world_corrupt}" "${server_port}"
    run_server drive_c "${log_c1}"
    status_c1="${last_status}"
    sha256sum "${run_dir}/${world_corrupt}/voidcraft/space-objects.dat" > "${report_dir}/space-discovery.${world_corrupt}-after.sha"
    server_port="$(free_port)"
    write_properties "${world_newer}" "${server_port}"
    run_server drive_c "${log_c2}"
    status_c2="${last_status}"
    sha256sum "${run_dir}/${world_newer}/voidcraft/space-objects.dat" > "${report_dir}/space-discovery.${world_newer}-after.sha"
    server_port="$(free_port)"
    write_properties "${world_legacy}" "${server_port}"
    run_server drive_c "${log_c3}"
    status_c3="${last_status}"
    sha256sum "${run_dir}/${world_legacy}/voidcraft/space-objects.dat" > "${report_dir}/space-discovery.${world_legacy}-after.sha"
fi

printf 'STAGES=%s\nPHASES=%s\nSTATUS_A=%s\nSTATUS_B=%s\nSTATUS_C1=%s\nSTATUS_C2=%s\nSTATUS_C3=%s\n' "${stages}" \
    "${phases}" "${status_a}" "${status_b}" "${status_c1}" "${status_c2}" "${status_c3}" >> "${summary_file}"

echo "==> judging the evidence" >&2
set +e
python3 -I scripts/space-discovery-judge.py "${report_dir}" "$(client_dir_of a)" "$(client_dir_of b)" "${stages}" \
    "${phases}" "${status_a}" "${status_b}" "${status_c1}" "${status_c2}" "${status_c3}"
judged="$?"
set -e

if [ "${SPACE_DISCOVERY_EVIDENCE:-0}" = "1" ]; then
    rm -rf "${evidence_dir}"
    mkdir -p "${evidence_dir}"
    cp "${report_dir}/space-discovery-judgement.txt" "${evidence_dir}/summary.txt"
    for dir in "$(client_dir_of a)" "$(client_dir_of b)"; do
        for shot in "${dir}"/screenshots/*.png; do
            [ -f "${shot}" ] && cp "${shot}" "${evidence_dir}/"
        done
    done
    grep -hE "DISCOVERY-WITNESS|Voidcraft space|SPACE-DISCOVERY-|space (discoveries|vessels|activity)|The time is|entity data|rewound" \
        "${client_log_a}" "${client_log_b}" "${log_a}" "${log_b}" "${log_c1}" "${log_c2}" "${log_c3}" \
        > "${evidence_dir}/evidence-lines.txt" 2>/dev/null || true
    # The repository's whitespace check refuses trailing blanks, and a log line may end in one.
    sed -i 's/[[:space:]]*$//' "${evidence_dir}/summary.txt" "${evidence_dir}/evidence-lines.txt"
    echo "==> evidence copied to ${evidence_dir}" >&2
fi

exit "${judged}"
