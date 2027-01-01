#!/usr/bin/env bash
#
# Live acceptance for Issue #267's shared shield boundary. It uses two real Valkyrien Skies ships:
# the target's six-deck cascade hull is committed as ordinary blocks and discovered normally; the
# second hull supplies independent, charged inside-bubble TNT controls. Vanilla TNT is summoned from
# the real server console, not imitated by /voidcraftdev shield hit or a model fixture.
#
# The `issue21` profile (96 watt-ticks a face) keeps the drain leg short enough for a runtime check.
# A vanilla TNT carries 64 energy (ADR-0064's October 2026 amendment), so the first blast is held
# (96 to 32) and the second outweighs what is left and collapses the face. The target's four reactors
# are scrammed so observed depletion cannot be hidden by recharge. A TNT lists only blocks vanilla
# can destroy, and a hull's plating is not one (resistance 12), so each blast is aimed at a patch of
# stone set into the roof of the real hull: still a block of that hull, and one a single blast can
# destroy deterministically once nothing holds it.
#
# LIVE RUN (2026-10-06): the moving-TNT and inside-bubble-gap checks passed on a dedicated
# server with one real development client under Xvfb. The field annulus changed 5,812 pixels.
# The first run of its re-cut failed and found five defects, all in the script and its harness: the client's
# `--gameDir` was a relative path that became run/run/... under Loom's working directory, so the client never
# started (on main too); the observer's camera entity never had its previous-tick head yaw set, so it rendered at a
# yaw between zero and the one asked for; the camera looked at a point 12 m over the hull (the roof's model-space
# offset applied to a world coordinate); the capture came after the ripple's 1.5 s life was spent (and a fixed 0.5 s
# delay after the TNT, which suited this VM, captured a frame without the ripple on the CI runner: 14 pixels changed
# where 11,794 do here, so the observer now arms the capture and takes it once the renderer has drawn the impact
# disc in three frames, and the runner then passed the pixel oracle at 8,236 pixels); the draw and decode assertions
# read the live ripple a command round trip after the capture, so on the runner they saw it already expired
# (`dorsal=false draws=22 flareDraws=11`), and they now read the ripple and the draw count from the captured frame
# itself; and the breach
# assertions could not hold, because a TNT cannot breach plating (resistance 12), so each leg now counts the stone it
# destroyed with /clone ... filtered, as scripts/explosion-ingress-smoke.sh does (with the destination force-loaded).
# What the real client frame proves is that its framebuffer changes around the impact on the DORSAL face and the
# shield renderer made impact-disc draws while the ripple was live; it does not prove what the ripple looks like to
# a player, and says nothing about the USS Cosco.
# On 2026-12-29 (PR #1068) the CI run passed the pixel oracle (21,696 changed, 19,166 brightened) but its capture timed
# out. The redone Plasma shield, the default, returns before Legacy's draw and draws no disc, so the Legacy-only probe
# never counted. The probe now also counts Plasma frames whose shell showed the watched hit (see
# verification/issue-267-shield-boundary-tnt/README.md); a Plasma frame is still not proof of what a player sees.
#
# CI: the `shield-boundary-tnt-live` job in .github/workflows/ci.yml runs it on the shared self-hosted runner, after the
# dedicated-server smoke and the client/hull evidence, for internal pull requests and authorized manual dispatches,
# and retains build/reports/runtime/shield-boundary-tnt-* as the `issue-267-shield-boundary-tnt` artifact.
#
# Usage: scripts/shield-boundary-tnt-smoke.sh
# Exit: 0 only when fast moving external TNT is shielded once, a second contact collapses DORSAL, a
#        later blast breaches the block-built hull through the down face, and TNT spawned inside the
#        visible bubble (both in its roof gap and inside the hull) bypasses shield charge.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
log_file="${report_dir}/shield-boundary-tnt-smoke.log"
summary_file="${report_dir}/shield-boundary-tnt-smoke.txt"
run_dir="run"
level_name="voidcraft-shield-boundary-tnt"
environment_actor="9223372036854775807"
client_dir="${run_dir}/shield-boundary-observer"
client_log="${report_dir}/shield-boundary-tnt-client.log"
control_file="${client_dir}/shield-boundary-control.txt"
player="ShieldWitness"
display_number="${SHIELD_BOUNDARY_DISPLAY:-:98}"
observer_source="verification/issue-267-shield-boundary-tnt/ShieldBoundaryObserver.java.txt"
observer_destination="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/ShieldBoundaryObserver.java"
ground_source="verification/issue-267-shield-boundary-tnt/ShieldBoundaryGround.java.txt"
ground_destination="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/ShieldBoundaryGround.java"
render_probe_source="verification/issue-267-shield-boundary-tnt/ShieldBoundaryRenderProbe.java.txt"
render_probe_destination="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/shield/ShieldBoundaryRenderProbe.java"
shield_renderer="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/shield/ShieldFieldRenderer.java"
plasma_shield="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/shield/PlasmaShield.java"
render_probe_installer="verification/issue-267-shield-boundary-tnt/install-render-probe.py"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

target_x=8
target_y=-60
target_z=8
control_x=40
control_y=-60
control_z=8

mkdir -p "${report_dir}" "${run_dir}" "${client_dir}"
rm -rf "${run_dir}/${level_name}" "${run_dir}/crash-reports" "${client_dir}/screenshots"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${client_log}"
: > "${control_file}"

backup_dir="$(mktemp -d)"

restore() {
    set +e
    local client_group="${client_group:-$(grep -E '^CLIENT_GROUP=' "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)}"
    local xvfb_pid="${xvfb_pid:-$(grep -E '^XVFB_PID=' "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)}"
    [ -n "${client_group}" ] && kill -TERM "-${client_group}" 2>/dev/null
    [ -n "${xvfb_pid}" ] && kill "${xvfb_pid}" 2>/dev/null
    rm -f "${observer_destination}" "${ground_destination}"
    rm -f "${render_probe_destination}"
    [ -f "${backup_dir}/client-bootstrap" ] && cp "${backup_dir}/client-bootstrap" "${client_bootstrap}"
    [ -f "${backup_dir}/shield-renderer" ] && cp "${backup_dir}/shield-renderer" "${shield_renderer}"
    [ -f "${backup_dir}/plasma-shield" ] && cp "${backup_dir}/plasma-shield" "${plasma_shield}"
    rm -rf "${backup_dir}"
}
trap restore EXIT

if [ -e "${observer_destination}" ] || [ -e "${ground_destination}" ] || [ -e "${render_probe_destination}" ] \
    || grep -q "ShieldBoundaryObserver.register()" "${client_bootstrap}" \
    || grep -q "ShieldBoundaryRenderProbe" "${shield_renderer}" "${plasma_shield}"; then
    echo "FAIL: a previous shield-boundary observer harness is still installed; restore it first" >&2
    exit 2
fi
cp "${client_bootstrap}" "${backup_dir}/client-bootstrap"
cp "${shield_renderer}" "${backup_dir}/shield-renderer"
cp "${plasma_shield}" "${backup_dir}/plasma-shield"
cp "${observer_source}" "${observer_destination}"
cp "${ground_source}" "${ground_destination}"
cp "${render_probe_source}" "${render_probe_destination}"
python3 - "${client_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
text = open(path, encoding="utf-8").read()
needle = "public void onInitializeClient() {"
if text.count(needle) != 1:
    raise SystemExit("client bootstrap initializer signature was not unique")
open(path, "w", encoding="utf-8").write(text.replace(
    needle, needle + "\n        ShieldBoundaryObserver.register();", 1))
PY
grep -q "ShieldBoundaryObserver.register()" "${client_bootstrap}" || {
    echo "FAIL: could not install the client observer harness" >&2
    exit 2
}
# Legacy draws a hit as its impact disc. Plasma, the default, has no disc: it lights the hit on its shell, and throws
# arcs only above ground with motion and flashes allowed. So the probe counts each where it is really drawn. Every
# anchor must match once or the installer stops the run naming it, and the trap restores both renderers.
python3 "${render_probe_installer}" "${shield_renderer}" "${plasma_shield}" || {
    echo "FAIL: could not install the shield renderer draw probe" >&2
    exit 2
}
grep -q "ShieldBoundaryRenderProbe.record" "${shield_renderer}" \
    && grep -q "ShieldBoundaryRenderProbe.plasmaDrawn" "${plasma_shield}" || {
    echo "FAIL: could not install the shield renderer draw probe" >&2
    exit 2
}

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
max-players=2
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

: > "${log_file}"
: > "${summary_file}"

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

mark() {
    echo "say SHIELD-BOUNDARY-$1"
    sleep 1
}

last_two_ships() {
    python3 - "${log_file}" <<'PY'
import re, sys
lines = open(sys.argv[1], encoding="utf-8", errors="replace").read().splitlines()
found = []
for line in lines:
    if "active ships:" in line:
        ids = re.findall(r"ship#(\d+)", line)
        if len(ids) >= 2:
            found = ids
if len(found) < 2:
    print("NONE")
else:
    print(found[0], found[1])
PY
}

last_cascade() {
    python3 - "${log_file}" "$1" <<'PY'
import re, sys
log, ship = open(sys.argv[1], encoding="utf-8", errors="replace").read(), sys.argv[2]
pattern = (r"built the Issue #31 cascade hull on ship#" + re.escape(ship)
           + r".*? origin=\((-?\d+),(-?\d+),(-?\d+)\).*?"
           + r"aimWorld=\((-?[0-9.eE+]+),(-?[0-9.eE+]+),(-?[0-9.eE+]+)\)")
matches = re.findall(pattern, log)
print("NONE" if not matches else " ".join(matches[-1]))
PY
}

wait_for_client_line() {
    local pattern="$1"
    local timeout_seconds="$2"
    local waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if grep -qE -- "${pattern}" "${client_log}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

start_client() {
    command -v Xvfb >/dev/null 2>&1 || {
        echo "FAIL: Xvfb is required for the live client visual leg" >&2
        return 1
    }
    echo "==> starting the real client observer on ${display_number}" >&2
    Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp \
        > "${report_dir}/shield-boundary-tnt-xvfb.log" 2>&1 &
    xvfb_pid=$!
    sleep 2
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${repository_root}/${client_dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${client_log}" 2>&1 < /dev/null &
    client_pid=$!
    sleep 1
    client_group="$(ps -o pgid= -p "${client_pid}" 2>/dev/null | tr -d ' ' || true)"
    printf 'CLIENT_GROUP=%s\nXVFB_PID=%s\n' "${client_group}" "${xvfb_pid}" >> "${summary_file}"
}

observer_sequence=0
observer() {
    observer_sequence=$((observer_sequence + 1))
    printf '%s %s\n' "${observer_sequence}" "$*" >> "${control_file}"
    wait_for_client_line "SHIELD-BOUNDARY-OBSERVER ${observer_sequence} " 60
}

drive_console() {
    wait_for_line 'For help, type' 300 || { echo "stop"; return 0; }

    # Two separate block-built ship hulls are required: the target proves outside interception and
    # the control proves an inside-origin blast does not spend its otherwise active shield charge.
    echo "forceload add $((target_x - 16)) $((target_z - 16)) $((control_x + 16)) $((control_z + 16))"
    echo "voidcraftdev ship spawnfixture ${target_x} ${target_y} ${target_z}"
    echo "voidcraftdev ship spawnfixture ${control_x} ${control_y} ${control_z}"
    sleep 30
    echo "voidcraftdev ship list"
    wait_for_line 'active ships:.*ship#[0-9]+.*ship#[0-9]+' 90 || { echo "stop"; return 0; }

    local target control
    read -r target control <<< "$(last_two_ships)"
    if [ "${target}" = "NONE" ] || [ -z "${control:-}" ]; then
        echo "stop"
        return 0
    fi
    printf 'TARGET=%s\nCONTROL=%s\n' "${target}" "${control}" >> "${summary_file}"

    echo "voidcraftdev inspect ship ${target}"
    echo "voidcraftdev inspect ship ${control}"
    sleep 3
    # The cascade command itself commits ordinary hull/power/emitter blocks through ShipBlockPort;
    # component discovery subsequently authors every runtime component from those block samples.
    echo "voidcraftdev fixture cascade ${target}"
    echo "voidcraftdev fixture cascade ${control}"
    wait_for_line "built the Issue #31 cascade hull on ship#${target}" 60 || { echo "stop"; return 0; }
    wait_for_line "built the Issue #31 cascade hull on ship#${control}" 60 || { echo "stop"; return 0; }
    sleep 20

    local target_cascade control_cascade
    target_cascade="$(last_cascade "${target}")"
    control_cascade="$(last_cascade "${control}")"
    if [ "${target_cascade}" = "NONE" ] || [ "${control_cascade}" = "NONE" ]; then
        echo "stop"
        return 0
    fi
    local tox toy toz twx twy twz cox coy coz cwx cwy cwz
    read -r tox toy toz twx twy twz <<< "${target_cascade}"
    read -r cox coy coz cwx cwy cwz <<< "${control_cascade}"
    local external_y moving_y gap_y witness_x internal_x internal_z
    # 3.5 m over the aim cell is 2 m over the roof. It is inside the visible ellipsoid at
    # this bearing, despite being beyond the older fitted field box. Reserve it for the down-face
    # witness after collapse; active-face TNT must start outside and cross the visible shell.
    external_y="$(python3 - "${twy}" <<'PY'
import sys
print(float(sys.argv[1]) + 3.5)
PY
)"
    # At the aim cell the fitted cascade bubble stands about 4.2 m above the cell centre. A
    # spawn 9 m above is unambiguously outside it; -6 m/tick crosses the shell in one swept move.
    moving_y="$(python3 - "${twy}" <<'PY'
import sys
print(float(sys.argv[1]) + 9.0)
PY
)"
    # 2.5 m above the control aim cell is 1 m above its roof and still inside the visible bubble.
    # The source is in open air, not in any hull cell.
    gap_y="$(python3 - "${cwy}" <<'PY'
import sys
print(float(sys.argv[1]) + 2.5)
PY
)"
    witness_x="$(python3 - "${twx}" <<'PY'
import sys
print(float(sys.argv[1]) + 10.0)
PY
)"
    internal_x="$(python3 - "${cwx}" <<'PY'
import sys
print(float(sys.argv[1]) + 4.0)
PY
)"
    internal_z="$(python3 - "${cwz}" <<'PY'
import sys
print(float(sys.argv[1]) + 2.0)
PY
)"
    printf 'TARGET_ORIGIN=%s %s %s\nTARGET_AIM=%s %s %s\n' \
        "${tox}" "${toy}" "${toz}" "${twx}" "${twy}" "${twz}" >> "${summary_file}"
    printf 'CONTROL_ORIGIN=%s %s %s\nCONTROL_AIM=%s %s %s\n' \
        "${cox}" "${coy}" "${coz}" "${cwx}" "${cwy}" "${cwz}" >> "${summary_file}"

    # Stone in the roof (its single plating layer is y = origin + 12): a patch under the first two
    # blasts, and a light witness ten cells away that the first two cannot reach. Each is still a block
    # of the real hull, and one a vanilla blast can list and a collapsed face cannot hold off.
    echo "fill ${tox} $((toy + 12)) $((toz + 3)) $((tox + 1)) $((toy + 12)) $((toz + 5)) minecraft:stone"
    echo "setblock $((tox + 10)) $((toy + 12)) $((toz + 4)) minecraft:stone"
    # Stone in the control hull's Deck 6 floor too: what an inside-envelope TNT can destroy there.
    local c_min_x=$((cox + 3)) c_max_x=$((cox + 5)) c_min_z=$((coz + 5)) c_max_z=$((coz + 7)) c_floor=$((coy + 10))
    echo "fill ${c_min_x} ${c_floor} ${c_min_z} ${c_max_x} ${c_floor} ${c_max_z} minecraft:stone"
    # A separate roof patch is close to a TNT spawned in the gap between hull and visible bubble.
    echo "fill ${cox} $((coy + 12)) $((coz + 3)) $((cox + 1)) $((coy + 12)) $((coz + 5)) minecraft:stone"
    sleep 4
    # Cells are counted with /clone ... filtered, which reports how many blocks of a type it found: a TNT
    # cannot breach plating (resistance 12), so the blocks it destroys are what show what reached the hull.
    # /clone refuses a destination that is not loaded.
    echo "forceload add 190 190 215 215"
    sleep 2
    count_stone() { # label min_x min_y min_z max_x max_y max_z
        echo "say SHIELD-BOUNDARY-COUNT-$1"
        echo "clone $2 $3 $4 $5 $6 $7 200 -60 200 filtered minecraft:stone"
        sleep 2
    }
    local patch="${tox} $((toy + 12)) $((toz + 3)) $((tox + 1)) $((toy + 12)) $((toz + 5))"
    local witness="$((tox + 10)) $((toy + 12)) $((toz + 4)) $((tox + 10)) $((toy + 12)) $((toz + 4))"
    local floor_patch="${c_min_x} ${c_floor} ${c_min_z} ${c_max_x} ${c_floor} ${c_max_z}"
    local gap_patch="${cox} $((coy + 12)) $((coz + 3)) $((cox + 1)) $((coy + 12)) $((coz + 5))"

    # Protection stays in force: only this explicit environmental actor is entitled on either hull.
    mkdir -p "${run_dir}/${level_name}/voidcraft"
    printf 'ship.%s=actor:%s\nship.%s=actor:%s\n' \
        "${target}" "${environment_actor}" "${control}" "${environment_actor}" \
        > "${run_dir}/${level_name}/voidcraft/damage-claims.txt"
    echo "voidcraft protection reload"
    sleep 3

    # A real client must receive and render the impact—not merely decode model state. Position its
    # player within the broadcast radius, then hold a free camera over the target's DORSAL face.
    start_client || { echo "stop"; return 0; }
    wait_for_line "${player} joined the game" 180 || { echo "stop"; return 0; }
    wait_for_client_line "SHIELD-BOUNDARY-OBSERVER joined" 120 || { echo "stop"; return 0; }
    echo "op ${player}"
    echo "gamemode spectator ${player}"
    echo "tp ${player} ${twx} ${external_y} ${twz}"
    sleep 4
    local camera_x camera_y camera_z camera_target_y
    camera_x="$(python3 - "${twx}" <<'PY'
import sys
print(float(sys.argv[1]) + 18.0)
PY
)"
    camera_y="$(python3 - "${external_y}" <<'PY'
import sys
print(float(sys.argv[1]) + 10.0)
PY
)"
    camera_z="$(python3 - "${twz}" <<'PY'
import sys
print(float(sys.argv[1]) + 18.0)
PY
)"
    # The DORSAL field's face stands 3 m over the aim cell (the roof is 1.5 above its centre and the box 1.5
    # beyond that), and the ripple is drawn there. The aim cell's own y is world space already; the +12 this
    # looked at was the roof's offset in the hull's model space, which put the target 11 m over the hull.
    camera_target_y="$(python3 - "${twy}" <<'PY'
import sys
print(float(sys.argv[1]) + 3.0)
PY
)"
    observer "camera ${camera_x} ${camera_y} ${camera_z} ${twx} ${camera_target_y} ${twz}" \
        || { echo "stop"; return 0; }
    # Taken by the observer once it has proof the view is drawn: the ship on the line to her and her own section built,
    # the ground round the camera and the target that is in view built (1.20.1 builds nothing outside its culling
    # frustum: run 53026913708 waited a minute on the chunk behind the camera), a quarter of the picture unlike its
    # sky, nothing queued, and
    # the picture still for two seconds. Two seconds after the camera was placed, a slow CI client had drawn neither
    # the ship nor most of the ground (runs 51012063687, 51904365605 and 51927788266); and stillness with an empty queue
    # passed a picture of nothing but sky (run 53005145209). The observer gives up at 60 s and says so; 100 s here.
    observer "capture-finished 01-dorsal-before-tnt ${twx} ${twy} ${twz}" || { echo "stop"; return 0; }
    wait_for_client_line "SHIELD-BOUNDARY-OBSERVER CAPTURE 01-dorsal-before-tnt" 100 \
        || { echo "stop"; return 0; }

    mark PRECHARGED
    echo "voidcraftdev inspect shield ${target}"
    echo "voidcraftdev inspect shield ${control}"
    sleep 3

    # Freeze only the target's recharge after it is full. Its region charge is now an observable
    # accounting of TNT absorption rather than a race with the power solver.
    echo "voidcraftdev inspect component ${target} voidcraft:power/generator"
    sleep 2
    local reactors
    reactors="$(grep -oE 'component#[0-9]+ voidcraft:power/generator' "${log_file}" | tail -4 | grep -oE '[0-9]+' | tr '\n' ' ')"
    if [ -z "${reactors}" ]; then
        echo "stop"
        return 0
    fi
    for reactor in ${reactors}; do
        echo "voidcraftdev reactor scram ${target} ${reactor}"
    done
    sleep 3

    # The first two TNT entities start outside the visible bubble and move through its DORSAL
    # shell fast enough to require a swept contact check in a single server tick.
    count_stone PATCH-BEFORE ${patch}
    count_stone WITNESS-BEFORE ${witness}
    count_stone FLOOR-BEFORE ${floor_patch}
    count_stone GAP-BEFORE ${gap_patch}
    mark EXTERNAL_HOLD
    # The capture is armed before the TNT and taken by the observer once the renderer has drawn the impact disc in
    # a few frames, so the frame it grabs has the ripple in it at any machine speed. (A fixed delay after the TNT
    # captured a frame without it on the CI runner: 14 pixels changed, where 11,794 do locally.) The ripple lives
    # about 1.5 s on the client, so the read-back of what it decoded and drew follows the capture, not the other way.
    # It counts only the hit this TNT makes: a fresh impact on the shell in its world column, the target's alone.
    observer "capture-live 02-dorsal-external-tnt ${twx} ${twz}" || { echo "stop"; return 0; }
    echo "summon minecraft:tnt ${twx} ${moving_y} ${twz} {Fuse:80s,NoGravity:1b,Motion:[0.0d,-6.0d,0.0d]}"
    wait_for_client_line "SHIELD-BOUNDARY-OBSERVER CAPTURE 02-dorsal-external-tnt" 40 \
        || { echo "stop"; return 0; }
    observer "effects" || { echo "stop"; return 0; }
    observer "rendered" || { echo "stop"; return 0; }
    sleep 2
    echo "voidcraftdev inspect shield ${target}"
    echo "voidcraftdev inspect atmosphere ${target}"
    sleep 2
    count_stone PATCH-HELD ${patch}

    # A second outside-to-inside contact outweighs the 32 the face has left: it collapses, and
    # the 32 it could not absorb reach the nearby stone patch. The witness is out of blast reach.
    mark COLLAPSED
    echo "summon minecraft:tnt ${twx} ${moving_y} ${twz} {Fuse:80s,NoGravity:1b,Motion:[0.0d,-6.0d,0.0d]}"
    sleep 3
    echo "voidcraftdev inspect shield ${target}"
    sleep 2

    count_stone PATCH-COLLAPSED ${patch}

    mark EXTERNAL_BREACH
    echo "summon minecraft:tnt ${witness_x} ${external_y} ${twz} {Fuse:0}"
    sleep 5
    echo "voidcraftdev inspect shield ${target}"
    echo "voidcraftdev inspect atmosphere ${target}"
    sleep 2
    count_stone WITNESS-AFTER ${witness}

    # Source already within the visible ellipsoid but above the roof: the nearby roof stone can
    # take the normal TNT blast, while the control ship's charged DORSAL face records no contact.
    mark INTERNAL_GAP
    echo "summon minecraft:tnt ${cwx} ${gap_y} ${cwz} {Fuse:0}"
    sleep 5
    echo "voidcraftdev inspect shield ${control}"
    sleep 2
    count_stone GAP-AFTER ${gap_patch}

    # This source is in the control ship's Deck 6 interior (four cells inboard and two forward of
    # its exterior aim cell), while that hull's DORSAL face is still powered and charged. Its
    # resulting breach must leave all shield charge untouched.
    mark INTERNAL_TNT
    echo "summon minecraft:tnt ${internal_x} ${cwy} ${internal_z} {Fuse:0}"
    sleep 5
    echo "voidcraftdev inspect shield ${control}"
    echo "voidcraftdev inspect atmosphere ${control}"
    sleep 2
    count_stone FLOOR-AFTER ${floor_patch}
    echo "stop"
}

echo "==> compiling the temporary client observer before the live run" >&2
# The observer is client code: compile the client source set here too, so the 180 s the run gives the client to join
# times its launch, not a compile of the whole client source set on a cold CI workspace.
./gradlew classes clientClasses --no-daemon --console=plain -q

echo "==> booting the live two-ship shield-boundary TNT run on ${server_port}" >&2
set +e
drive_console | ./gradlew runServer --no-daemon --console=plain \
    -Dvoidcraft.devCommands=true -Dvoidcraft.shieldTuning=issue21 2>&1 | tee -a "${log_file}"
gradle_status="${PIPESTATUS[1]}"
set -e

fail() {
    echo "FAIL: $*" >&2
    echo "FAIL: $*" >> "${summary_file}"
    exit 1
}

test "${gradle_status}" -eq 0 || fail "runServer exited with status ${gradle_status}"

visual_dir="${report_dir}/shield-boundary-tnt-visual"
baseline_png="${client_dir}/screenshots/01-dorsal-before-tnt.png"
impact_png="${client_dir}/screenshots/02-dorsal-external-tnt.png"
test -s "${baseline_png}" || fail "the real client did not capture its DORSAL baseline"
test -s "${impact_png}" || fail "the real client did not capture its external-TNT DORSAL frame"
# Kept before they are judged, so a run that fails on them uploads them too.
mkdir -p "${visual_dir}"
cp "${baseline_png}" "${visual_dir}/01-dorsal-before-tnt.png"
cp "${impact_png}" "${visual_dir}/02-dorsal-external-tnt.png"
grep 'SHIELD-BOUNDARY-OBSERVER' "${client_log}" > "${visual_dir}/client-observer.txt"
# 560 px of the 1280x720 capture: Plasma lights the whole shell round the ship, not a small disc round the hit, and in
# this fixed view the shell's lit pixels end 518 px from the centre (467 px by the check's own threshold; run
# 52964055406). How far it lights is the shell's fixed reach, not how far its ring has travelled when the picture is
# taken, so a later capture lights no more. Beyond 560 px lie 174,868 pixels (the four corners), and an unfinished
# first picture changes 39.5 % of them (run 52773353688) against the 1 % allowed. The old 200 px fitted the Legacy disc.
python3 scripts/shield-boundary-visual-assert.py --observer-log "${visual_dir}/client-observer.txt" \
    --still-beyond 560 "${baseline_png}" "${impact_png}" \
    || fail "the real client DORSAL baseline or impact failed the visual check"
grep -qE 'SHIELD-BOUNDARY-OBSERVER FINISHED-CAPTURE 01-dorsal-before-tnt still for [0-9]+ ms, ship=true shipSections=true ground=([0-9]+)/\1 picture=[0-9.]+ drawn=true changed=[0-9.]+ chunksPresent=' \
    "${client_log}" || fail "the real client never held a finished, still view of the ship before the TNT"
# Both facts are read from the frame that was captured: the observer logs the live ripples and the number of
# impact-disc draws since arming in the same client tick it grabs the framebuffer. The EFFECTS and RENDERED lines
# that follow are read a command round trip (about a second, longer on the CI runner) later, after the ripple's
# 1.5 s life, so they are evidence for the report, not what is asserted: asserting `dorsal=true` there failed on
# the runner with `dorsal=false draws=22 flareDraws=11` while the captured frame itself was right.
grep -qE 'SHIELD-BOUNDARY-OBSERVER CAPTURE 02-dorsal-external-tnt .*region=DORSAL' "${client_log}" \
    || fail "the real client did not hold a decoded DORSAL ripple in the frame it captured for external TNT"
grep -qE 'SHIELD-BOUNDARY-OBSERVER LIVE-CAPTURE 02-dorsal-external-tnt after [0-9]+ impact-disc draws$' "${client_log}" \
    || fail "the shield renderer did not draw the localized impact disc before the frame was captured (the capture timed out)"
grep -qE 'SHIELD-BOUNDARY-OBSERVER RENDERED .*flareDraws=[1-9]' "${client_log}" \
    || fail "the shield renderer never completed a localized impact-disc draw"

python3 - "${log_file}" "${summary_file}" <<'PY'
import re
import sys

log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
summary = open(sys.argv[2], "a", encoding="utf-8")
failures = []

def section(start, end=None):
    at = log.find("SHIELD-BOUNDARY-" + start)
    if at < 0:
        failures.append("missing marker " + start)
        return ""
    finish = len(log) if end is None else log.find("SHIELD-BOUNDARY-" + end, at + 1)
    if finish < 0:
        failures.append("missing marker " + end)
        return ""
    return log[at:finish]

region = re.compile(
    r"DORSAL:charge=([0-9.]+)/([0-9.]+):enabled=(true|false):collapsed=(true|false)"
    r":freq=[0-9.]+:emitters=(\d+)")

def last_dorsal(text, label):
    values = region.findall(text)
    if not values:
        failures.append(label + " has no DORSAL inspector line")
        return None
    charge, capacity, enabled, collapsed, emitters = values[-1]
    return float(charge), float(capacity), enabled == "true", collapsed == "true", int(emitters)

pre = last_dorsal(section("PRECHARGED", "EXTERNAL_HOLD"), "precharge")
held_text = section("EXTERNAL_HOLD", "COLLAPSED")
held = last_dorsal(held_text, "held external TNT")
collapsed = last_dorsal(section("COLLAPSED", "EXTERNAL_BREACH"), "collapse TNT")
breached_text = section("EXTERNAL_BREACH", "INTERNAL_GAP")
breached = last_dorsal(breached_text, "post-collapse TNT")
gap_text = section("INTERNAL_GAP", "INTERNAL_TNT")
gap = last_dorsal(gap_text, "inside-bubble gap TNT")
internal_text = section("INTERNAL_TNT")
internal = last_dorsal(internal_text, "internal TNT")

if pre:
    if not (pre[0] == pre[1] == 96.0 and pre[2] and not pre[3] and pre[4] >= 1):
        failures.append("target DORSAL was not a full, active issue21 face before TNT: " + repr(pre))
if held:
    if not (held[0] == 96.0 - 64.0 and held[2] and not held[3]):
        failures.append("one external TNT did not drain DORSAL by exactly its 64 energy and hold: " + repr(held))
if "0 durable breach cells" not in held_text:
    failures.append("held external TNT produced a durable hull breach")
if collapsed and not collapsed[3]:
    failures.append("a second external TNT did not collapse DORSAL: " + repr(collapsed))
# The face stays spent: whether its collapsed flag has already cleared (issue21 recovers within seconds) it holds
# no charge, so it absorbs nothing more.
if breached and breached[0] != 0.0:
    failures.append("the spent DORSAL held charge it did not have after the third blast: " + repr(breached))
if gap and not (gap[0] == gap[1] == 96.0 and gap[2] and not gap[3]):
    failures.append("inside-bubble gap TNT changed the control DORSAL shield: " + repr(gap))
if internal and pre:
    # The control hull follows the same DORSAL tuning and remains powered, so its exact full
    # capacity is the explicit oracle that inside-envelope TNT did not touch shield charge.
    if not (internal[0] == internal[1] == 96.0 and internal[2] and not internal[3]):
        failures.append("inside-envelope TNT changed the control DORSAL shield: " + repr(internal))
# The control is powered and recharges within ticks, so its full charge cannot tell an untouched face from one
# that was hit and recovered. No shield hit recorded on it can.
for label, text in (("inside-bubble gap", gap_text), ("inside-hull", internal_text)):
    control_last_hit = re.findall(r"shield: revision=[0-9]+ lastHit=(\S+)", text)
    if not control_last_hit:
        failures.append("the control hull has no shield line after its " + label + " TNT")
    elif not control_last_hit[0].startswith("none"):
        failures.append(label + " TNT was recorded as a shield hit on the control hull: " + control_last_hit[0])




def clone_count(marker):
    """Blocks of stone `/clone ... filtered` found at the cells counted after SHIELD-BOUNDARY-COUNT-<marker>."""
    at = log.find("SHIELD-BOUNDARY-COUNT-" + marker)
    if at < 0:
        failures.append("missing marker COUNT-" + marker)
        return None
    found = re.search(r"Successfully cloned ([0-9]+) block|No blocks were cloned", log[at:at + 6000])
    if not found:
        failures.append("COUNT-" + marker + " has no clone count")
        return None
    return int(found.group(1)) if found.group(1) else 0


patch_before = clone_count("PATCH-BEFORE")
patch_held = clone_count("PATCH-HELD")
patch_collapsed = clone_count("PATCH-COLLAPSED")
witness_before = clone_count("WITNESS-BEFORE")
witness_after = clone_count("WITNESS-AFTER")
floor_before = clone_count("FLOOR-BEFORE")
floor_after = clone_count("FLOOR-AFTER")
gap_before = clone_count("GAP-BEFORE")
gap_after = clone_count("GAP-AFTER")
# What reached the hull, in the one currency a TNT can spend: stone. Hull plating is not something a TNT lists.
if patch_before != 6 or witness_before != 1 or floor_before != 9 or gap_before != 6:
    failures.append("the stone was not in place before the first blast: patch %r witness %r floor %r gap %r"
                    % (patch_before, witness_before, floor_before, gap_before))
if patch_held is not None and patch_held != patch_before:
    failures.append("the TNT the face held destroyed roof stone: %r of %r left" % (patch_held, patch_before))
if patch_collapsed is not None and patch_before is not None and not patch_collapsed < patch_before:
    failures.append("the TNT through the spent face destroyed no roof stone: %r of %r left"
                    % (patch_collapsed, patch_before))
if witness_after is not None and witness_after != 0:
    failures.append("the post-collapse blast did not destroy the witness stone in the roof: %r left" % witness_after)
if floor_after is not None and floor_before is not None and not floor_after < floor_before:
    failures.append("the inside-envelope TNT destroyed no stone in the control hull: %r of %r left"
                    % (floor_after, floor_before))
if gap_after is not None and gap_before is not None and not gap_after < gap_before:
    failures.append("the TNT spawned inside the visible bubble destroyed no nearby roof stone: %r of %r left"
                    % (gap_after, gap_before))

# The committed `lastHit` is the shell-contact request's field anchor in model space. The cascade
# hull's top is origin.y + 13 at its outer surface, so a DORSAL entry must be above it; an interior
# or hull-cell anchor fails this independent check. The source-specific cause also proves the
# moving-TNT contact hook ran instead of a later vanilla fuse explosion.
origin = re.search(r"TARGET_ORIGIN=(-?\d+) (-?\d+) (-?\d+)", open(sys.argv[2]).read())
hits = re.findall(
    r"lastHit=ShieldHitResult\[.*?region=DORSAL, localImpact=ModelPoint\[x=[^,]+, y=([^,]+),"
    r" z=[^]]+\].*?causeRef=minecraft:primed_tnt:shield_contact", held_text, re.DOTALL)
if not origin:
    failures.append("target cascade origin was not recorded")
elif not hits:
    failures.append("moving external TNT did not publish a DORSAL primed-TNT shell-contact impact")
elif float(hits[-1]) <= int(origin.group(2)) + 13.5:
    failures.append("external TNT impact was not outside the cascade hull top: y=" + hits[-1])

for failure in failures:
    print("FAIL: " + failure, file=sys.stderr)
    summary.write("FAIL: " + failure + "\n")
if failures:
    raise SystemExit(1)
for line in (
    "ok   fast moving TNT crossed the visible bubble and drained DORSAL exactly once by 64 without a hull breach",
    "ok   a second moving TNT collapsed DORSAL before a later blast breached the hull",
    "ok   TNT spawned in the bubble-to-roof gap damaged roof stone without a shield hit",
    "ok   inside-hull TNT breached its hull without consuming a live shield face",
    "ok   moving TNT published a DORSAL primed-TNT impact at the exterior shield boundary",
):
    print(line)
    summary.write(line + "\n")
PY

grep -qF "Stopping server" "${log_file}" || fail "the dedicated server did not stop cleanly"
if grep -qE "(Exception in server tick loop|Crash report saved|Preparing crash report)" "${log_file}"; then
    fail "the live run reported a server failure"
fi

echo "PASS: live TNT obeyed the shared external shield boundary"
echo "PASS" >> "${summary_file}"
echo "summary: ${summary_file}"
