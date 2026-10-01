#!/usr/bin/env bash
#
# Proves, against a real dedicated server and two real Valkyrien Skies ships, that a placed
# `voidcraft:tractor_emitter` block becomes an emitter component oriented by its facing, latches the
# other hull in boresight when fire control commands it, and that the force it applies is published
# equal and opposite on both ships' one actuator frame (`inspect flight` line 4b) — with no
# `fixture install` anywhere in the run. Issue #274's live check (ADR-0072), in the shape of
# `scripts/block-built-weapons-smoke.sh`.
#
# WHAT IT ASSERTS, in order:
#
#   1. a fresh world starts with no ships;
#   2. two `/voidcraftdev ship spawnfixture` plates become two real Valkyrien Skies ships, 24 blocks
#      apart along +X on the same ground;
#   3. `/setblock`-ing a `voidcraft:tractor_emitter[facing=east]` one cell past the source plate's
#      east edge, on the plate's own layer, authors exactly one `voidcraft:tractor/emitter` whose
#      ship-local forward axis is +X (the facing itself, not its opposite), fed by a
#      `voidcraft:reactor_core` placed on it;
#   4. `/voidcraftdev tractor <ship> <emitter> pull` — submitted through a server seat at the placed
#      `voidcraft:tactical_console`, the station pipeline a Tactical console uses — is APPLIED;
#   5. `inspect tractor` reports a link to the other ship, and in the same solve the force on the
#      source is the negation of the force on the target;
#   6. `inspect flight` of both ships, issued back to back, prints line 4b on each with a non-zero
#      tractor force, the two equal and opposite (both hulls are unturned, so their ship-local frames
#      agree; the tolerance absorbs the two reads landing a tick apart);
#   7. breaking the emitter block removes the component, and the target's 4b line reads `none` —
#      the beam no longer pulls. (That its link ended as EMITTER_DESTROYED is asserted by name in
#      TractorEmitterPlacementIntegrationTest; `inspect tractor` shows emitters, and a destroyed one is
#      no longer there to show.)
#
# WHAT IT DOES NOT ESTABLISH
#
# It does not judge how the hulls move: two plates resting on the ground are held by contact and
# friction, and whether Valkyrien Skies lets the pull slide them is the physics backend's business,
# which Issue #11's force evidence already covers for the one-frame path. What this run shows is
# that the placed block reaches that path, on both ships, in one frame each.
#
# Usage: scripts/block-built-tractor-smoke.sh
# Exit:  0 only when every assertion below holds.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
log_file="${report_dir}/block-built-tractor-smoke.log"
summary_file="${report_dir}/block-built-tractor-smoke.txt"
run_dir="run"
level_name="voidcraft-block-built-tractor-smoke"

source_x=8
target_x=32
plate_y=-60
plate_z=8

mkdir -p "${report_dir}" "${run_dir}"
rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports"
printf 'eula=true\n' > "${run_dir}/eula.txt"

server_port="$(python3 - <<'PY'
import socket
with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    print(probe.getsockname()[1])
PY
)"
echo "==> using loopback port ${server_port}" >&2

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

# Prints "x y z" of the last modelAnchor the log reports, floored: the plate's centre cell, whose
# y is the plate's own layer (a one-layer plate's centre of mass is half a block above it).
last_anchor() {
    python3 - "${log_file}" <<'PY'
import math, re, sys
log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
found = re.findall(r"modelAnchor=ModelPoint\[x=(-?[0-9.eE+]+), y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\]", log)
print(" ".join(str(math.floor(float(v))) for v in found[-1]) if found else "NONE")
PY
}

# The one active ship id that is not the given one, from the last `ship list` line.
other_ship() {
    grep -oE 'active ships: .*' "${log_file}" | tail -1 | grep -oE 'ship#[0-9]+' \
        | grep -oE '[0-9]+' | grep -vx "$1" | head -1
}

# The component number the last `inspect component` printed for a type.
component_id() {
    python3 - "${log_file}" "$1" <<'PY'
import re, sys
lines = open(sys.argv[1], encoding="utf-8", errors="replace").read().splitlines()
hits = [l for l in lines if re.search(r"component#\d+ " + re.escape(sys.argv[2]) + " ", l)]
print(re.search(r"component#(\d+)", hits[-1]).group(1) if hits else "NONE")
PY
}

drive_console() {
    wait_for_line 'For help, type' 300 || { echo "stop"; return 0; }
    echo "voidcraftdev ship list"
    sleep 2
    echo "forceload add $((source_x - 8)) $((plate_z - 8)) $((target_x + 8)) $((plate_z + 8))"
    sleep 2

    echo "voidcraftdev ship spawnfixture ${source_x} ${plate_y} ${plate_z}"
    wait_for_line 'Voidcraft developer test ship assembled' 60 || true
    sleep 20
    echo "voidcraftdev ship list"
    wait_for_line 'active ships: ship#[0-9]+' 60 || { echo "stop"; return 0; }
    local source
    source="$(grep -oE 'active ships: ship#[0-9]+' "${log_file}" | tail -1 | grep -oE '[0-9]+$')"
    printf 'SOURCE %s\n' "${source}" >> "${summary_file}"
    echo "voidcraftdev inspect ship ${source}"
    wait_for_line 'frame: ShipFrame\[' 30 || { echo "stop"; return 0; }
    local sx sy sz
    read -r sx sy sz <<< "$(last_anchor)"
    if [ "${sx}" = "NONE" ]; then
        echo "stop"
        return 0
    fi
    printf 'SOURCE_PLATE_CENTRE %s %s %s\n' "${sx}" "${sy}" "${sz}" >> "${summary_file}"

    echo "voidcraftdev ship spawnfixture ${target_x} ${plate_y} ${plate_z}"
    sleep 22
    echo "voidcraftdev ship list"
    sleep 2
    local target
    target="$(other_ship "${source}")"
    if [ -z "${target}" ]; then
        echo "stop"
        return 0
    fi
    printf 'TARGET %s\n' "${target}" >> "${summary_file}"

    echo "forceload add $((sx - 16)) $((sz - 16)) $((sx + 16)) $((sz + 16))"
    sleep 2
    echo "say BEFORE-PLACEMENT-MARKER"
    echo "voidcraftdev inspect component ${source}"
    sleep 2

    # The emitter one cell past the 7x7 plate's east edge on the plate's own layer, so its beam
    # runs +X at the height of the other plate; a reactor core on top of it feeds it by face
    # adjacency; a Tactical console on the plate is the fire-control station the verb seats at.
    local ex=$((sx + 4))
    printf 'EMITTER_CELL (%s,%s,%s)\n' "${ex}" "${sy}" "${sz}" >> "${summary_file}"
    echo "setblock ${ex} ${sy} ${sz} voidcraft:tractor_emitter[facing=east]"
    echo "setblock ${ex} $((sy + 1)) ${sz} voidcraft:reactor_core"
    echo "setblock $((sx - 2)) $((sy + 1)) ${sz} voidcraft:tactical_console"
    sleep 8

    echo "say AFTER-PLACEMENT-MARKER"
    echo "voidcraftdev inspect component ${source}"
    sleep 2
    echo "voidcraftdev inspect tractor ${source}"
    sleep 2
    local emitter
    emitter="$(component_id 'voidcraft:tractor/emitter')"
    printf 'EMITTER %s\n' "${emitter}" >> "${summary_file}"
    if [ "${emitter}" = "NONE" ]; then
        echo "stop"
        return 0
    fi

    echo "say ENGAGE-MARKER"
    echo "voidcraftdev tractor ${source} ${emitter} pull"
    wait_for_line 'voidcraftdev station command: voidcraft:tractor.set_mode .* was' 20 || true
    sleep 4

    echo "say LATCHED-MARKER"
    echo "voidcraftdev inspect tractor ${source}"
    # Back to back, so both reads are served from the same tick's published frames.
    echo "voidcraftdev inspect flight ${source}"
    echo "voidcraftdev inspect flight ${target}"
    sleep 3

    echo "say AFTER-BREAK-MARKER"
    echo "setblock ${ex} ${sy} ${sz} air"
    sleep 4
    echo "voidcraftdev inspect tractor ${source}"
    echo "voidcraftdev inspect flight ${target}"
    sleep 3

    echo "stop"
}

echo "==> booting dedicated server with the developer commands enabled"
set +e
drive_console | ./gradlew runServer --no-daemon --console=plain \
    -Dvoidcraft.devCommands=true 2>&1 | tee -a "${log_file}"
gradle_status="${PIPESTATUS[1]}"
set -e

fail() {
    echo "FAIL: $*" >&2
    echo "FAIL: $*" >> "${summary_file}"
    exit 1
}

require_line() {
    local description="$1"
    local pattern="$2"
    if grep -qE -- "${pattern}" "${log_file}"; then
        echo "ok   ${description}"
        echo "ok   ${description}" >> "${summary_file}"
    else
        fail "${description} (expected to match: ${pattern})"
    fi
}

reject_line() {
    local description="$1"
    local pattern="$2"
    if grep -qE -- "${pattern}" "${log_file}"; then
        grep -nE -- "${pattern}" "${log_file}" | head -20 >&2
        fail "${description}"
    fi
    echo "ok   ${description}"
    echo "ok   ${description}" >> "${summary_file}"
}

{
    echo "# block-built tractor emitter runtime smoke (issue #274, ADR-0072)"
    echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host: $(uname -srm)"
    echo "java: $("${JAVA_HOME:-/usr}/bin/java" -version 2>&1 | head -1)"
    echo "plates: source ${source_x} ${plate_y} ${plate_z}, target ${target_x} ${plate_y} ${plate_z}"
    echo "serverPort: ${server_port}"
    echo "gradleExitStatus: ${gradle_status}"
    echo
} >> "${summary_file}"

test "${gradle_status}" -eq 0 || fail "runServer exited with status ${gradle_status}"

require_line "server finished starting" "For help, type"
require_line "the developer command flag reached the game JVM" "Voidcraft developer commands are ENABLED"
require_line "the fresh world started with no ships" "no active ships"
require_line "Voidcraft discovered two ships through the normal adapter lifecycle" \
    "active ships: ship#[0-9]+@[0-9]+ ship#[0-9]+"
reject_line "no fixture was installed at any point in this run" "installed fixture on "
require_line "the tractor command was applied through the station pipeline" \
    "voidcraftdev station command: voidcraft:tractor.set_mode .* was APPLIED"

python3 - "${log_file}" "${summary_file}" <<'PYEOF'
import math
import re
import sys

log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
summary_text = open(sys.argv[2], encoding="utf-8").read()
summary = open(sys.argv[2], "a", encoding="utf-8")
failures = []


def section(start, end=None):
    a = log.find(start)
    if a < 0:
        return None
    b = log.find(end, a + 1) if end else len(log)
    return log[a:b if b >= 0 else len(log)]


def vector(text):
    return tuple(float(v) for v in text.split(","))


target = re.search(r"^TARGET (\d+)$", summary_text, re.M).group(1)
placed = section("AFTER-PLACEMENT-MARKER", "ENGAGE-MARKER")
latched = section("LATCHED-MARKER", "AFTER-BREAK-MARKER")
broken = section("AFTER-BREAK-MARKER")
if placed is None or latched is None or broken is None:
    print("FAIL: the run never reached every marker", file=sys.stderr)
    summary.write("FAIL: the run never reached every marker\n")
    raise SystemExit(1)

emitters = re.findall(r"component#\d+ voidcraft:tractor/emitter .*", placed)
if len(emitters) != 1:
    failures.append(f"expected exactly one tractor emitter after placing one block, found {len(emitters)}")
forward = re.search(r"voidcraft:tractor/emitter .*?forward=\(([^)]*)\)", placed)
if not forward or vector(forward.group(1)) != (1.0, 0.0, 0.0):
    failures.append("the placed emitter's forward axis is not +X, the facing it was placed with: "
                    + (forward.group(1) if forward else "absent"))

link = re.search(r"link#\d+ target=\S*?(\d+)\S* .*?onSource=F\(([^)]*)\) onTarget=F\(([^)]*)\)", latched)
if not link:
    failures.append("inspect tractor printed no link after the pull: the emitter did not latch in boresight")
else:
    if link.group(1) != target:
        failures.append(f"the beam latched ship {link.group(1)}, not the other plate {target}")
    on_source, on_target = vector(link.group(2)), vector(link.group(3))
    if any(abs(s + t) > 0.1 for s, t in zip(on_source, on_target)):
        failures.append(f"one solve's forces are not equal and opposite: {on_source} vs {on_target}")

externals = re.findall(r"4b external: tractor F=\(([^)]*)\) T=\(([^)]*)\)", latched)
if len(externals) != 2:
    failures.append(f"expected a tractor 4b line on each of the two ships, found {len(externals)}")
else:
    first, second = vector(externals[0][0]), vector(externals[1][0])
    magnitude = max(math.sqrt(sum(v * v for v in first)), math.sqrt(sum(v * v for v in second)))
    residual = math.sqrt(sum((a + b) ** 2 for a, b in zip(first, second)))
    summary.write(f"4b source F={first} target F={second} |F|={magnitude:.1f} residual={residual:.1f}\n")
    if magnitude <= 0.0:
        failures.append("both 4b lines carry a zero tractor force: the pull did no work")
    elif residual > 0.02 * magnitude + 0.1:
        failures.append(f"the published forces are not equal and opposite: {first} vs {second}")

if re.search(r"component#\d+ voidcraft:tractor/emitter ", broken) or "tractor: emitters=1" in broken:
    failures.append("the broken emitter is still a live component")
if "4b external: none" not in broken:
    failures.append("after the emitter was broken the target still has a tractor force published")

if failures:
    for line in failures:
        print(f"FAIL: {line}", file=sys.stderr)
        summary.write(f"FAIL: {line}\n")
    raise SystemExit(1)

message = ("ok   a placed emitter was authored along its facing, latched the other ship in boresight, "
           "published equal and opposite 4b forces on both, and stopped when broken")
summary.write(message + "\n")
print(message)
PYEOF

echo "==> block-built tractor smoke test passed"
echo "log: ${log_file}"
echo "summary: ${summary_file}"
