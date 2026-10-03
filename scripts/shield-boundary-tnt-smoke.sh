#!/usr/bin/env bash
#
# Live acceptance for Issue #267's shared shield boundary. It uses two real Valkyrien Skies ships:
# the target's six-deck cascade hull is committed as ordinary blocks and discovered normally; the
# second hull supplies an independent, charged interior-TNT control. Vanilla TNT is summoned from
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
# STATUS (2026-10-03): this script does NOT pass. Its legs were re-cut for the 64-energy TNT but the re-cut
# was first run live on this date, with the real client now starting (`--gameDir` was a relative path that
# became run/run/... under Loom's working directory, so the client never started). That run failed
#   - the client's framebuffer check: the observer's camera did not frame the target (screen centre was sky) and
#     the two PNGs were identical, although the real client did decode a DORSAL ripple and the shield renderer
#     made 49 draws, 25 of them impact-disc draws, while it was live (the probe lines it logs);
#   - three server legs: "the post-collapse blast recovered DORSAL before inspection" (the face read 0/96 with
#     collapsed=false), and "did not breach the hull" for both the post-collapse blast and the inside-envelope
#     one. A TNT cannot breach plating (resistance 12), so the breach assertions cannot hold; the stone patches
#     are what a blast destroys, as scripts/explosion-ingress-smoke.sh counts them.
# scripts/explosion-ingress-smoke.sh is the passing headless check of the same boundary and supersedes the
# server legs; what is left to repair here is the client camera and the leg assertions. ADR-0064 records this.
#
# Usage: scripts/shield-boundary-tnt-smoke.sh
# Exit: 0 only when external TNT is shielded, a second collapses its DORSAL face, a later blast breaches
#        the block-built hull through it, and interior TNT bypasses shield charge.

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
render_probe_source="verification/issue-267-shield-boundary-tnt/ShieldBoundaryRenderProbe.java.txt"
render_probe_destination="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/shield/ShieldBoundaryRenderProbe.java"
shield_renderer="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/shield/ShieldFieldRenderer.java"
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
    rm -f "${observer_destination}"
    rm -f "${render_probe_destination}"
    [ -f "${backup_dir}/client-bootstrap" ] && cp "${backup_dir}/client-bootstrap" "${client_bootstrap}"
    [ -f "${backup_dir}/shield-renderer" ] && cp "${backup_dir}/shield-renderer" "${shield_renderer}"
    rm -rf "${backup_dir}"
}
trap restore EXIT

if [ -e "${observer_destination}" ] || [ -e "${render_probe_destination}" ] \
    || grep -q "ShieldBoundaryObserver.register()" "${client_bootstrap}"; then
    echo "FAIL: a previous shield-boundary observer harness is still installed; restore it first" >&2
    exit 2
fi
cp "${client_bootstrap}" "${backup_dir}/client-bootstrap"
cp "${shield_renderer}" "${backup_dir}/shield-renderer"
cp "${observer_source}" "${observer_destination}"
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
python3 - "${shield_renderer}" <<'PY'
import sys
path = sys.argv[1]
text = open(path, encoding="utf-8").read()
needle = """        } finally {
            tesselator.end();
        }
"""
replacement = """        } finally {
            tesselator.end();
            ShieldBoundaryRenderProbe.record(vertices.size(), disc);
        }
"""
if text.count(needle) != 1:
    raise SystemExit("shield renderer draw completion was not unique")
open(path, "w", encoding="utf-8").write(text.replace(needle, replacement, 1))
PY
grep -q "ShieldBoundaryRenderProbe.record" "${shield_renderer}" || {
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
    local external_y witness_x internal_x internal_z
    # 3.5 m over the aim cell is 2 m over the roof, which sits 1.5 above that cell's centre, and so half
    # a metre clear of the field box (1.5 m off the hull): a blast on the box face counts as inside it.
    external_y="$(python3 - "${twy}" <<'PY'
import sys
print(float(sys.argv[1]) + 3.5)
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
    sleep 4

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
    camera_target_y="$(python3 - "${twy}" <<'PY'
import sys
print(float(sys.argv[1]) + 12.0)
PY
)"
    observer "camera ${camera_x} ${camera_y} ${camera_z} ${twx} ${camera_target_y} ${twz}" \
        || { echo "stop"; return 0; }
    sleep 2
    observer "capture 01-dorsal-before-tnt" || { echo "stop"; return 0; }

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

    # External source: the world-space point sits four metres above the real top deck. It crosses
    # DORSAL before it reaches the same exterior hull cell the source engine selected.
    mark EXTERNAL_HOLD
    echo "summon minecraft:tnt ${twx} ${external_y} ${twz} {Fuse:0}"
    sleep 1
    observer "effects" || { echo "stop"; return 0; }
    observer "rendered" || { echo "stop"; return 0; }
    observer "capture 02-dorsal-external-tnt" || { echo "stop"; return 0; }
    sleep 2
    echo "voidcraftdev inspect shield ${target}"
    echo "voidcraftdev inspect atmosphere ${target}"
    sleep 2

    # A second TNT outweighs the 32 the face has left: it collapses, and the 32 it could not absorb reach
    # the stone patch beneath it. The witness is out of this blast's reach.
    mark COLLAPSED
    echo "summon minecraft:tnt ${twx} ${external_y} ${twz} {Fuse:0}"
    sleep 3
    echo "voidcraftdev inspect shield ${target}"
    sleep 2

    mark EXTERNAL_BREACH
    echo "summon minecraft:tnt ${witness_x} ${external_y} ${twz} {Fuse:0}"
    sleep 5
    echo "voidcraftdev inspect shield ${target}"
    echo "voidcraftdev inspect atmosphere ${target}"
    sleep 2

    # This source is in the control ship's Deck 6 interior (four cells inboard and two forward of
    # its exterior aim cell), while that hull's DORSAL face is still powered and charged. Its
    # resulting breach must leave all shield charge untouched.
    mark INTERNAL_TNT
    echo "summon minecraft:tnt ${internal_x} ${cwy} ${internal_z} {Fuse:0}"
    sleep 5
    echo "voidcraftdev inspect shield ${control}"
    echo "voidcraftdev inspect atmosphere ${control}"
    sleep 2
    echo "stop"
}

echo "==> compiling the temporary client observer before the live run" >&2
./gradlew classes --no-daemon --console=plain -q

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
python3 scripts/shield-boundary-visual-assert.py "${baseline_png}" "${impact_png}" \
    || fail "the DORSAL field annulus did not change in the real client framebuffer"
grep -qE 'SHIELD-BOUNDARY-OBSERVER EFFECTS .*region=DORSAL' "${client_log}" \
    || fail "the real client did not decode a DORSAL ripple for external TNT"
grep -qE 'SHIELD-BOUNDARY-OBSERVER RENDERED .*dorsal=true.*flareDraws=[1-9]' "${client_log}" \
    || fail "the shield renderer did not complete a localized impact-disc draw while the DORSAL ripple was live"
mkdir -p "${visual_dir}"
cp "${baseline_png}" "${visual_dir}/01-dorsal-before-tnt.png"
cp "${impact_png}" "${visual_dir}/02-dorsal-external-tnt.png"
grep 'SHIELD-BOUNDARY-OBSERVER' "${client_log}" > "${visual_dir}/client-observer.txt"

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
breached_text = section("EXTERNAL_BREACH", "INTERNAL_TNT")
breached = last_dorsal(breached_text, "post-collapse TNT")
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
if breached and not breached[3]:
    failures.append("the post-collapse blast recovered DORSAL before inspection: " + repr(breached))
if not re.search(r"[1-9][0-9]* durable breach cells", breached_text):
    failures.append("a post-collapse TNT blast did not breach the block-built target hull")
if internal and pre:
    # The control hull follows the same DORSAL tuning and remains powered, so its exact full
    # capacity is the explicit oracle that inside-envelope TNT did not touch shield charge.
    if not (internal[0] == internal[1] == 96.0 and internal[2] and not internal[3]):
        failures.append("inside-envelope TNT changed the control DORSAL shield: " + repr(internal))
# The control is powered and recharges within ticks, so its full charge cannot tell an untouched face from one
# that was hit and recovered. No shield hit recorded on it can.
control_last_hit = re.findall(r"shield: revision=[0-9]+ lastHit=(\S+)", internal_text)
if not control_last_hit:
    failures.append("the control hull has no shield line after its inside-envelope TNT")
elif not control_last_hit[0].startswith("none"):
    failures.append("inside-envelope TNT was recorded as a shield hit on the control hull: " + control_last_hit[0])
if not re.search(r"[1-9][0-9]* durable breach cells", internal_text):
    failures.append("inside-envelope TNT did not damage the control hull")

# The committed `lastHit` is the exact boundary entry in model space. The cascade hull's top is
# origin.y + 12, so a DORSAL exterior entry must be above it; an interior or hull-cell anchor fails
# this independent check. It also verifies the source-engine cause survives into presentation.
origin = re.search(r"TARGET_ORIGIN=(-?\d+) (-?\d+) (-?\d+)", open(sys.argv[2]).read())
hits = re.findall(
    r"lastHit=ShieldHitResult\[.*?region=DORSAL, localImpact=ModelPoint\[x=[^,]+, y=([^,]+),"
    r" z=[^]]+\].*?causeRef=minecraft:explosion", held_text, re.DOTALL)
if not origin:
    failures.append("target cascade origin was not recorded")
elif not hits:
    failures.append("external TNT did not publish a DORSAL minecraft:explosion shield impact")
elif float(hits[-1]) <= int(origin.group(2)) + 12.0:
    failures.append("external TNT impact was not outside the cascade hull top: y=" + hits[-1])

for failure in failures:
    print("FAIL: " + failure, file=sys.stderr)
    summary.write("FAIL: " + failure + "\n")
if failures:
    raise SystemExit(1)
for line in (
    "ok   external TNT drained 64 from a live DORSAL face and did not breach the hull while it held",
    "ok   a second external TNT collapsed DORSAL before a later blast breached the hull",
    "ok   inside-envelope TNT breached its hull without consuming a live shield face",
    "ok   external TNT published a DORSAL impact at the exterior shield boundary",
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
