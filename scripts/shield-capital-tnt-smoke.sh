#!/usr/bin/env bash
set -euo pipefail

# Live diagnostic for capital-ship TNT presentation. A real dedicated server and
# Minecraft client are required; the same temporary observer used by the
# shield-boundary smoke captures the client's decoded effect and framebuffer.
repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"
report_dir="build/reports/runtime"
run_dir="run"
level_name="voidcraft-capital-tnt"
client_dir="${run_dir}/shield-boundary-observer"
log_file="${report_dir}/shield-capital-tnt-smoke.log"
client_log="${report_dir}/shield-capital-tnt-client.log"
summary_file="${report_dir}/shield-capital-tnt-smoke.txt"
control_file="${client_dir}/shield-boundary-control.txt"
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
player="ShieldWitness"
display_number="${SHIELD_BOUNDARY_DISPLAY:-:98}"
mkdir -p "${report_dir}" "${run_dir}" "${client_dir}"
rm -rf "${run_dir}/${level_name}" "${client_dir}/screenshots"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${log_file}"
: > "${client_log}"
: > "${summary_file}"
: > "${control_file}"
backup_dir="$(mktemp -d)"
restore() {
    set +e
    [ -n "${client_group:-}" ] && kill -TERM "-${client_group}" 2>/dev/null
    [ -n "${xvfb_pid:-}" ] && kill "${xvfb_pid}" 2>/dev/null
    rm -f "${observer_destination}" "${ground_destination}" "${render_probe_destination}"
    [ -f "${backup_dir}/client-bootstrap" ] && cp "${backup_dir}/client-bootstrap" "${client_bootstrap}"
    [ -f "${backup_dir}/shield-renderer" ] && cp "${backup_dir}/shield-renderer" "${shield_renderer}"
    [ -f "${backup_dir}/plasma-shield" ] && cp "${backup_dir}/plasma-shield" "${plasma_shield}"
    rm -rf "${backup_dir}"
}
trap restore EXIT
if [ -e "${observer_destination}" ] || [ -e "${ground_destination}" ] || [ -e "${render_probe_destination}" ] \
    || grep -q 'ShieldBoundaryRenderProbe' "${shield_renderer}" "${plasma_shield}"; then
    echo 'A shield observer is already installed' >&2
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
bootstrap = sys.argv[1]
text = open(bootstrap, encoding='utf-8').read()
needle = 'public void onInitializeClient() {'
assert text.count(needle) == 1
open(bootstrap, 'w', encoding='utf-8').write(text.replace(needle, needle + '\n        ShieldBoundaryObserver.register();', 1))
PY
# The same probe as the shield-boundary smoke: Legacy's impact disc, and Plasma's shell lit by the watched hit.
python3 "${render_probe_installer}" "${shield_renderer}" "${plasma_shield}"
server_port="$(python3 - <<'PY'
import socket
with socket.socket() as s:
    s.bind(('127.0.0.1', 0))
    print(s.getsockname()[1])
PY
)"
cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level_name}
level-type=minecraft\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=16
simulation-distance=12
max-players=2
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES
wait_for_line() {
    local pattern="$1" timeout_seconds="$2" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        grep -qE -- "${pattern}" "${log_file}" && return 0
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}
wait_for_client_line() {
    local pattern="$1" timeout_seconds="$2" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        grep -qE -- "${pattern}" "${client_log}" && return 0
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}
observer_sequence=0
observer() {
    observer_sequence=$((observer_sequence + 1))
    printf '%s %s\n' "${observer_sequence}" "$*" >> "${control_file}"
    wait_for_client_line "SHIELD-BOUNDARY-OBSERVER ${observer_sequence} " 60
}
start_client() {
    Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${report_dir}/shield-capital-tnt-xvfb.log" 2>&1 &
    xvfb_pid=$!
    sleep 2
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${repository_root}/${client_dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${client_log}" 2>&1 < /dev/null &
    client_pid=$!
    sleep 1
    client_group="$(ps -o pgid= -p "${client_pid}" 2>/dev/null | tr -d ' ' || true)"
}
drive_console() {
    wait_for_line 'For help, type' 300 || { echo stop; return; }
    start_client
    wait_for_line "${player} joined the game" 180 || { echo stop; return; }
    wait_for_client_line 'SHIELD-BOUNDARY-OBSERVER joined' 120 || { echo stop; return; }
    echo "op ${player}"
    echo "gamemode spectator ${player}"
    echo "tp ${player} 0 130 0"
    sleep 3
    echo "execute as ${player} at @s run voidcraftdev ship spawn tempest"
    wait_for_line 'USS Tempest spawned as ship#' 300 || { echo stop; return; }
    local ship sx sy sz
    read -r ship sx sy sz <<< "$(python3 - "${log_file}" <<'PY'
import re, sys
log = open(sys.argv[1], encoding='utf-8', errors='replace').read()
matches = re.findall(r'USS Tempest spawned as ship#(\d+) at cell\((-?\d+), (-?\d+), (-?\d+)\)', log)
print(' '.join(matches[-1]) if matches else 'NONE 0 0 0')
PY
)"
    printf 'TEMPEST=%s CENTRE=%s,%s,%s\n' "${ship}" "${sx}" "${sy}" "${sz}" >> "${summary_file}"
    if [ "${ship}" = NONE ]; then echo stop; return; fi
    echo "voidcraftdev inspect shield ${ship}"
    sleep 8
    local impact_y camera_y
    impact_y=$((sy + 150))
    camera_y=$((sy + 108))
    echo "tp ${player} ${sx} ${camera_y} ${sz}"
    sleep 6
    observer "camera $((sx + 25)) ${camera_y} $((sz + 25)) ${sx} $((sy + 118)) ${sz}" || { echo stop; return; }
    observer 'capture 01-tempest-before-tnt' || { echo stop; return; }
    observer "capture-live 02-tempest-first-tnt ${sx} ${sz}" || { echo stop; return; }
    echo 'say SHIELD-CAPITAL-FIRST'
    echo "summon minecraft:tnt ${sx} ${impact_y} ${sz} {Fuse:80s,NoGravity:1b,Motion:[0.0d,-6.0d,0.0d]}"
    wait_for_client_line 'SHIELD-BOUNDARY-OBSERVER CAPTURE 02-tempest-first-tnt' 45 || true
    observer effects || true
    observer rendered || true
    echo "voidcraftdev inspect shield ${ship}"
    sleep 5
    observer 'capture 03-tempest-near-blast-before' || { echo stop; return; }
    observer "capture-live 04-tempest-near-blast ${sx} ${sz}" || { echo stop; return; }
    echo 'say SHIELD-CAPITAL-NEAR-BLAST'
    # Above this plate the elongated ellipse slopes below its crown. The TNT
    # is outside that local shell and within four metres of it, far above hull.
    echo "summon minecraft:tnt ${sx} $((sy + 119)) ${sz} {Fuse:0s,NoGravity:1b}"
    wait_for_client_line 'SHIELD-BOUNDARY-OBSERVER CAPTURE 04-tempest-near-blast' 45 || true
    observer effects || true
    observer rendered || true
    echo "voidcraftdev inspect shield ${ship}"
    echo "tp ${player} 400 130 0"
    sleep 3
    echo "execute as ${player} at @s run voidcraftdev ship spawn endeavour"
    wait_for_line 'Endeavour spawned as ship#' 180 || { echo stop; return; }
    local endeavour ex ey ez blast_x blast_y blast_z camera_endeavour_y
    read -r endeavour ex ey ez <<< "$(python3 - "${log_file}" <<'PY'
import re, sys
log = open(sys.argv[1], encoding='utf-8', errors='replace').read()
matches = re.findall(r'Endeavour spawned as ship#(\d+) at cell\((-?\d+), (-?\d+), (-?\d+)\)', log)
print(' '.join(matches[-1]) if matches else 'NONE 0 0 0')
PY
)"
    if [ "${endeavour}" = NONE ]; then echo stop; return; fi
    printf 'ENDEAVOUR=%s CENTRE=%s,%s,%s\n' "${endeavour}" "${ex}" "${ey}" "${ez}" >> "${summary_file}"
    echo "voidcraftdev inspect shield ${endeavour}"
    sleep 5
    # The spawn cell is the world plate centre. The assembled plate and field
    # coordinates are ship-local, so their difference yields the world shell top.
    read -r blast_x blast_y blast_z <<< "$(python3 - "${log_file}" "${ex}" "${ey}" "${ez}" <<'PY'
import math, re, sys
log = open(sys.argv[1], encoding='utf-8', errors='replace').read()
ex, ey, ez = map(int, sys.argv[2:])
plate = re.findall(r'Endeavour assembled.*plate centre cell\((-?\d+), (-?\d+), (-?\d+)\)', log)[-1]
field = re.findall(r'field: centre=\(([-\d.E]+), ([-\d.E]+), ([-\d.E]+)\) '
                   r'halfExtents=\(([-\d.E]+), ([-\d.E]+), ([-\d.E]+)\)', log)[-1]
px, py, pz = map(int, plate)
cx, cy, cz, hx, hy, hz = map(float, field)
growth = min(math.sqrt(3), max(1, math.sqrt(sum(
    (max(0, half - 1.5) / half) ** 2 for half in (hx, hy, hz)))))
print(round(ex + cx - px), math.ceil(ey + cy - py + hy * growth + 2), round(ez + cz - pz))
PY
)"
    printf 'ENDEAVOUR_NEAR_BLAST=%s,%s,%s\n' "${blast_x}" "${blast_y}" "${blast_z}" >> "${summary_file}"
    camera_endeavour_y=$((blast_y - 10))
    echo "tp ${player} ${blast_x} ${camera_endeavour_y} ${blast_z}"
    sleep 5
    observer "camera $((blast_x + 16)) ${camera_endeavour_y} $((blast_z + 16)) ${blast_x} ${blast_y} ${blast_z}" \
        || { echo stop; return; }
    observer 'capture 07-endeavour-before' || { echo stop; return; }
    observer "capture-live 08-endeavour-near-blast ${blast_x} ${blast_z}" || { echo stop; return; }
    echo 'say SHIELD-ENDEAVOUR-NEAR-BLAST'
    echo "summon minecraft:tnt ${blast_x} ${blast_y} ${blast_z} {Fuse:0s,NoGravity:1b}"
    wait_for_client_line 'SHIELD-BOUNDARY-OBSERVER CAPTURE 08-endeavour-near-blast' 45 || true
    observer effects || true
    observer rendered || true
    echo "voidcraftdev inspect shield ${endeavour}"
    sleep 3
    observer "capture-live 09-endeavour-falling-tnt ${blast_x} ${blast_z}" || { echo stop; return; }
    echo 'say SHIELD-ENDEAVOUR-FALLING'
    echo "summon minecraft:tnt ${blast_x} $((blast_y + 30)) ${blast_z} {Fuse:80s,NoGravity:1b,Motion:[0.0d,-6.0d,0.0d]}"
    wait_for_client_line 'SHIELD-BOUNDARY-OBSERVER CAPTURE 09-endeavour-falling-tnt' 45 || true
    observer effects || true
    for wave in 1 2 3; do
        echo "say SHIELD-ENDEAVOUR-200-WAVE-${wave}"
        echo "fill $((blast_x - 2)) $((blast_y + 1)) $((blast_z - 2)) $((blast_x + 2)) $((blast_y + 8)) $((blast_z + 2)) minecraft:tnt"
        sleep 2
        echo "summon minecraft:tnt ${blast_x} $((blast_y + 3)) ${blast_z} {Fuse:0s,NoGravity:1b}"
        sleep 4
        echo "voidcraftdev inspect shield ${endeavour}"
        sleep 8
    done
    # Endeavour's one-emitter DORSAL face can recharge from empty in about 13 s.
    sleep 25
    echo "voidcraftdev inspect shield ${endeavour}"
    observer 'capture 10-endeavour-recovered-before' || { echo stop; return; }
    observer "capture-live 11-endeavour-recovered-blast ${blast_x} ${blast_z}" || { echo stop; return; }
    echo 'say SHIELD-ENDEAVOUR-RECOVERED-BLAST'
    echo "summon minecraft:tnt ${blast_x} ${blast_y} ${blast_z} {Fuse:0s,NoGravity:1b}"
    wait_for_client_line 'SHIELD-BOUNDARY-OBSERVER CAPTURE 11-endeavour-recovered-blast' 45 || true
    observer effects || true
    observer rendered || true
    echo "voidcraftdev inspect shield ${endeavour}"
    sleep 3
    echo stop
}
./gradlew classes --no-daemon --console=plain -q
set +e
drive_console | ./gradlew runServer --no-daemon --console=plain \
    -Dvoidcraft.devCommands=true -Dvoidcraft.bridgeDiagnostics=true 2>&1 | tee -a "${log_file}"
gradle_status="${PIPESTATUS[1]}"
set -e
[ "${gradle_status}" -eq 0 ] || exit "${gradle_status}"
grep 'SHIELD-BOUNDARY-OBSERVER' "${client_log}" > "${summary_file}.client"
grep -E 'SHIELD-CAPITAL|SHIELD-ENDEAVOUR|DORSAL:charge=|lastHit=' "${log_file}" \
    > "${summary_file}.server"
if grep -q 'LIVE-CAPTURE 02-tempest-first-tnt after [1-9][0-9]* impact-disc draws$' "${client_log}"; then
    echo 'PASS: real Tempest client drew the falling TNT impact' | tee -a "${summary_file}"
else
    echo 'FAIL: real Tempest client did not draw the falling TNT impact' | tee -a "${summary_file}"
    exit 1
fi
if grep -q 'LIVE-CAPTURE 04-tempest-near-blast after [1-9][0-9]* impact-disc draws$' "${client_log}"; then
    echo 'PASS: real Tempest client drew the near-boundary TNT blast impact' | tee -a "${summary_file}"
else
    echo 'FAIL: real Tempest client did not draw the near-boundary TNT blast impact' | tee -a "${summary_file}"
    exit 1
fi
for test_case in '08-endeavour-near-blast' '09-endeavour-falling-tnt' '11-endeavour-recovered-blast'; do
    if grep -q "LIVE-CAPTURE ${test_case} after [1-9][0-9]* impact-disc draws$" "${client_log}"; then
        echo "PASS: real Minecraft client drew ${test_case}" | tee -a "${summary_file}"
    else
        echo "FAIL: real Minecraft client did not draw ${test_case}" | tee -a "${summary_file}"
        exit 1
    fi
done
if [ "$(grep -c 'Successfully filled 200 block(s)' "${log_file}")" -eq 3 ]; then
    echo 'PASS: three 200-block TNT waves were placed above the Endeavour bubble' | tee -a "${summary_file}"
else
    echo 'FAIL: three 200-block TNT waves were not placed' | tee -a "${summary_file}"
    exit 1
fi
if grep -q 'DORSAL:charge=.*collapsed=true' "${log_file}"; then
    echo 'PASS: Endeavour DORSAL collapsed during the TNT waves' | tee -a "${summary_file}"
else
    echo 'FAIL: Endeavour DORSAL never collapsed during the TNT waves' | tee -a "${summary_file}"
    exit 1
fi
python3 - "${log_file}" <<'PY' | tee -a "${summary_file}"
import re, sys
lines = open(sys.argv[1], encoding='utf-8', errors='replace').read().splitlines()
marker = next(i for i, line in enumerate(lines) if 'SHIELD-ENDEAVOUR-RECOVERED-BLAST' in line)
before = next(line for line in reversed(lines[:marker]) if 'DORSAL:charge=' in line)
after = next(line for line in lines[marker:] if 'lastHit=ShieldHitResult' in line)
previous = next(line for line in reversed(lines[:marker]) if 'lastHit=ShieldHitResult' in line)
assert 'collapsed=false' in before and float(re.search(r'DORSAL:charge=([\d.]+)', before)[1]) > 0, before
assert int(re.search(r'sequence=(\d+)', after)[1]) > int(re.search(r'sequence=(\d+)', previous)[1]), after
print('PASS: Endeavour recharged, then committed a new authoritative TNT shield hit')
PY
python3 scripts/shield-boundary-visual-assert.py \
    "${client_dir}/screenshots/03-tempest-near-blast-before.png" \
    "${client_dir}/screenshots/04-tempest-near-blast.png" | tee -a "${summary_file}"
python3 scripts/shield-boundary-visual-assert.py \
    "${client_dir}/screenshots/10-endeavour-recovered-before.png" \
    "${client_dir}/screenshots/11-endeavour-recovered-blast.png" | tee -a "${summary_file}"
