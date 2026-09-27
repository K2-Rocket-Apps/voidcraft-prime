#!/usr/bin/env bash
#
# Proves, against a real dedicated server and a real Valkyrien Skies ship, that
# a thruster a *player placed* becomes a commandable actuator with the thrust
# axis its block's facing names — with no `fixture install` anywhere in the run.
#
# WHY THIS SCRIPT EXISTS
#
# `scripts/helm-flight-smoke.sh` proves the flight chain end to end, and every
# actuator in it comes from `/voidcraftdev fixture install`, which authors
# components straight into the registry. So the whole chain was green while the
# thing a player can actually do — bolt a thruster onto a hull — reached
# nothing: there was no `ThrusterDiscoveryRules`, no registered block, and no
# way for a placed block to become thrust. A gate that only ever exercises the
# fixture cannot tell a working placement path from an absent one, and for the
# whole of Issues #12 through #157 it was absent.
#
# This run therefore never installs a fixture. It asserts, in order:
#
#   1. a fresh world genuinely starts with no ships;
#   2. `/voidcraftdev ship spawnfixture` assembles a real Valkyrien Skies ship
#      and Voidcraft discovers it through the ordinary adapter lifecycle;
#   3. that ship has NO actuators — the negative control. If this line ever
#      passes with actuators present, something installed a fixture and every
#      assertion below is measuring the fixture instead of the placement path;
#   4. `/setblock voidcraft:thruster[facing=...]` in the ship's own shipyard
#      region authors `thruster/maneuvering` components, whose reported
#      ship-local `forward=` is the OPPOSITE of the face each nozzle points —
#      read off the server's own `inspect component` output, not computed here;
#   5. a placed `voidcraft:main_engine` authors a `thruster/main_engine`
#      carrying its rated thrust and its alignment cone;
#   6. rotating one placed block re-authors its actuator with the new axis, and
#      breaking one removes its actuator;
#   7. `/voidcraftdev helm <ship> forward` takes the stick and
#      `/voidcraftdev inspect flight` tells the whole story for this
#      block-built hull: the demand, the allocation, the achieved wrench, the
#      published frame, and the physics thread's own view of the body.
#
# WHAT IT DELIBERATELY DOES NOT ESTABLISH, and why — THREE SEPARATE LIMITS
#
# (a) IT CANNOT OBSERVE MOTION AT ALL, for exactly the reason
# `scripts/helm-flight-smoke.sh` documents at length: Valkyrien Skies does not
# integrate a ship's rigid body on a server with no player connected, which is
# why every run that ever measured motion in this repository was run with
# clients attached. Observing the hull move needs the with-a-client walkthrough
# in docs/dev-commands.md. Do not "fix" this by lowering the bar here.
#
# (b) THE BLOCK-BUILT HULL HAS NO WATTS, and that is a missing prerequisite
# rather than a defect in the placement path. ADR-0016 attaches an actuator to
# a power network by adjacency, and the only power blocks registered today are
# the conduit and the emergency cable — Issue #127 is the issue that registers
# the generator, storage, consumer, breaker and reactor core. A conduit with
# nothing generating into it serves nothing, so every placed actuator here is
# correctly `POWER_STARVED` and the achieved wrench is correctly zero. This
# script asserts that exclusion *by name*: it is the honest reading of the
# state, and when #127 lands the same run should report a feasible set and a
# non-zero wrench with nothing else changed. `/voidcraftdev propulsion
# setpowerfraction` is not a way around it — `PowerAllocationSystem` owns that
# field and rewrites it at the next P5, one tick later.
#
# (c) It never presses a console key, for the same station-lease reason
# `helm-flight-smoke.sh` gives: a PHYSICAL session needs a real player entity
# near a console block. `/voidcraftdev helm` takes the stick with a
# server-origin grant and bypasses the station lease and nothing else.
#
# Usage: scripts/block-built-flight-smoke.sh
# Exit:  0 only when every assertion below holds.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
log_file="${report_dir}/block-built-flight-smoke.log"
summary_file="${report_dir}/block-built-flight-smoke.txt"
run_dir="run"

# The plate's centre, on the same reasoning as scripts/helm-flight-smoke.sh:
# chunk 0,0 is inside the always-loaded spawn radius and the 7x7 footprint fits
# in it, so the whole plate stays loaded without a player standing on it.
plate_x=8
plate_y=-60
plate_z=8

mkdir -p "${report_dir}" "${run_dir}"
rm -rf "${run_dir}/voidcraft-block-built-smoke" "${run_dir}/crash-reports"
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
level-name=voidcraft-block-built-smoke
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

# The driver reads the log the server is still writing, because the ship id and
# — the part that matters here — the ship's own shipyard coordinates are minted
# by the run rather than known in advance. Valkyrien Skies puts a ship's model
# space tens of millions of blocks from the origin, so the cells to place
# thrusters in cannot be hard-coded; they are read off the frame the engine
# itself reported. Asserting coordinates this script computed would be
# asserting its own arithmetic instead of the engine's.
drive_console() {
    wait_for_line 'For help, type' 300 || {
        echo "stop"
        return 0
    }
    echo "voidcraftdev ship list"
    sleep 2
    echo "voidcraftdev ship spawnfixture ${plate_x} ${plate_y} ${plate_z}"
    wait_for_line 'Voidcraft developer test ship assembled' 60 || true
    # Long enough for the ship to be discovered, promoted to ACTIVE, and
    # reported on by the physics thread at least once, which is when the frame
    # this run reads its shipyard coordinates out of becomes readable.
    sleep 25
    echo "voidcraftdev ship list"
    wait_for_line 'active ships: ship#[0-9]+' 60 || {
        echo "stop"
        return 0
    }

    local ship_id
    ship_id="$(grep -oE 'active ships: ship#[0-9]+' "${log_file}" | tail -1 | grep -oE '[0-9]+$')"
    printf 'SHIP %s\n' "${ship_id}" >> "${summary_file}"

    echo "voidcraftdev inspect ship ${ship_id}"
    wait_for_line 'frame: ShipFrame\[' 60 || {
        echo "stop"
        return 0
    }

    # The negative control, before a single block is placed: this hull has no
    # actuators at all. Every assertion after this one is about blocks.
    echo "voidcraftdev inspect propulsion ${ship_id}"
    sleep 2
    echo "voidcraftdev inspect component ${ship_id}"
    sleep 3

    # Where to place. The frame's modelAnchor is the ship's own model-space
    # anchor, which in Valkyrien Skies is a shipyard block coordinate, so the
    # plate's blocks sit around it and the layer above it is empty.
    local anchor
    anchor="$(python3 - "${log_file}" <<'PY'
import re
import sys

log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
# Scoped to the inspector's own line and tolerant of every float spelling Java can print,
# copied verbatim from scripts/station-binding-smoke.sh rather than narrowed: a shipyard
# coordinate that printed a lowercase exponent or a sign would otherwise fail the run.
matches = re.findall(
    r"frame: ShipFrame\[.*?modelAnchor=ModelPoint\[x=(-?[0-9.eE+]+), "
    r"y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\]",
    log)
if not matches:
    print("NONE")
    raise SystemExit(0)
x, y, z = (float(v) for v in matches[-1])
import math
# The plate is one layer thick and its centre of mass sits half a cell above
# it, so the layer itself is the floor of the anchor's height and the free
# layer a thruster bolts onto is one above that.
print(f"{math.floor(x)} {math.floor(y) + 1} {math.floor(z)}")
PY
)"
    if [ "${anchor}" = "NONE" ]; then
        printf 'FAIL no modelAnchor in the frame the engine reported\n' >> "${summary_file}"
        echo "stop"
        return 0
    fi
    local ax ay az
    read -r ax ay az <<< "${anchor}"
    printf 'SHIPYARD_LAYER %s %s %s\n' "${ax}" "${ay}" "${az}" >> "${summary_file}"

    # Keep the shipyard column ticking, exactly as helm-flight-smoke.sh does
    # for the hull, so a placed block is observed rather than sitting in an
    # unloaded chunk.
    echo "forceload add $((ax - 8)) $((az - 8)) $((ax + 8)) $((az + 8))"
    sleep 2

    # Bolt on a mirrored pair pushing the hull toward +Z. A nozzle facing north
    # is -Z, so the force is +Z: that is the convention under test.
    #
    # The pair is at ax-1 and ax+1, which genuinely straddle the hull's centre
    # of mass. `ax` is floor(anchor.x) and the anchor IS the centre of mass, so
    # the plate's centre of mass sits at ax+0.5 — meaning cells ax-1 and ax+1
    # have cell centres at ax-0.5 and ax+1.5, equal and opposite arms about it,
    # and their yaw torques cancel. An earlier revision of this script used ax
    # and ax+1 and claimed the same thing: those arms are 0 and +1, both on the
    # same side, so nothing cancelled. Nothing here asserts zero torque, so the
    # claim mattered only as documentation — which is exactly why it was wrong
    # for a while without anything noticing.
    echo "setblock $((ax - 1)) ${ay} ${az} voidcraft:thruster[facing=north]"
    echo "setblock $((ax + 1)) ${ay} ${az} voidcraft:thruster[facing=north]"
    # One facing the other way, so the run covers a second axis end.
    echo "setblock $((ax - 1)) ${ay} $((az + 2)) voidcraft:thruster[facing=south]"
    # One pointing down, which pushes the hull up: the axis the fixture rig
    # could not answer for its first four revisions.
    echo "setblock $((ax + 1)) ${ay} $((az + 2)) voidcraft:thruster[facing=down]"
    # And a main engine, which carries an alignment cone the thrusters do not.
    # At az+3, the last row of the 7x7 plate (VsTestShipPlan.PLATE_RADIUS = 3),
    # so it is bolted to hull rather than hanging off the end of it.
    echo "setblock ${ax} ${ay} $((az + 3)) voidcraft:main_engine[facing=north]"
    sleep 6

    echo "voidcraftdev inspect component ${ship_id}"
    sleep 4
    echo "voidcraftdev inspect propulsion ${ship_id}"
    sleep 3
    echo "voidcraftdev inspect power ${ship_id}"
    sleep 3

    # Fly it. The stick is held until something replaces it, so one command is
    # all it takes.
    echo "voidcraftdev helm ${ship_id} forward"
    sleep 8
    echo "voidcraftdev inspect flight ${ship_id}"
    sleep 5
    echo "voidcraftdev inspect propulsion ${ship_id}"
    sleep 3

    # Rotate one of the pair in place. In Minecraft this is an ordinary
    # setblock of a new block state, which is the hook LevelBlockChangeMixin
    # observes, so discovery has to notice and re-author the axis.
    # `say` rather than a bare word: a bare word is an unknown command and logs a parse
    # error, and a run whose evidence contains errors it caused on purpose is harder to read.
    echo "say ROTATE-MARKER"
    echo "setblock $((ax - 1)) ${ay} ${az} voidcraft:thruster[facing=up]"
    sleep 6
    echo "voidcraftdev inspect component ${ship_id}"
    sleep 4

    # Break one. Its component must go with it.
    echo "say BREAK-MARKER"
    echo "setblock $((ax + 1)) ${ay} ${az} air"
    sleep 6
    echo "voidcraftdev inspect component ${ship_id}"
    sleep 4
    echo "voidcraftdev inspect propulsion ${ship_id}"
    sleep 3

    echo "voidcraftdev helm ${ship_id} stop"
    sleep 2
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
        echo "FAIL ${description}" >&2
        grep -nE -- "${pattern}" "${log_file}" | head -20 >&2
        fail "${description}"
    fi
    echo "ok   ${description}"
    echo "ok   ${description}" >> "${summary_file}"
}

{
    echo "# block-built thruster placement runtime smoke"
    echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host: $(uname -srm)"
    echo "java: $("${JAVA_HOME:-/usr}/bin/java" -version 2>&1 | head -1)"
    echo "plate: ${plate_x} ${plate_y} ${plate_z}"
    echo "serverPort: ${server_port}"
    echo "gradleExitStatus: ${gradle_status}"
    echo
} >> "${summary_file}"

test "${gradle_status}" -eq 0 || fail "runServer exited with status ${gradle_status}"

require_line "server finished starting" "For help, type"
require_line "the developer command flag reached the game JVM" \
    "Voidcraft developer commands are ENABLED"
require_line "the fresh world started with no ships" "no active ships"
require_line "the command assembled a Valkyrien Skies ship" \
    "Voidcraft developer test ship assembled: Valkyrien Skies ship [0-9]+"
require_line "Voidcraft discovered the ship through the normal adapter lifecycle" \
    "active ships: ship#[0-9]+"

# (3) The negative control. `fixture install` is the only other way an actuator
# reaches this registry, and it is never run here; if one appears before the
# first setblock, this whole run is measuring the wrong thing.
reject_line "no fixture was installed at any point in this run" "installed fixture on "
require_line "the hull had no components at all before a block was placed" \
    "components: live=0 shown=0 truncated=false"
require_line "the propulsion solve had no actuator to reduce before a block was placed" \
    "propulsion: outcome=ACHIEVED .* feasible=0 excluded=0 saturated=0"

# (4) The placement path itself, read off the server's own inspector. A nozzle
# facing north points at -Z, so the force on the hull is +Z.
#
# Every axis assertion is anchored to the cell whose block it is about. An
# earlier revision was anchored only to the component type, and because the run
# places both a north- and a south-facing thruster, a global sign inversion of
# the conversion would have left both z assertions satisfied — on each other's
# blocks. The cells come out of the same shipyard layer the driver placed into,
# recorded in the summary above.
shipyard_layer="$(grep -E '^SHIPYARD_LAYER ' "${summary_file}" | tail -1)"
read -r _ ax ay az <<< "${shipyard_layer}"
test -n "${az:-}" || fail "the run never resolved the shipyard layer it placed into"

require_line "a placed thruster block authored a maneuvering actuator" \
    "voidcraft:thruster/maneuvering .*from=voidcraft:thruster@"
require_line "the nozzle facing north at the starboard column authored thrust toward +Z" \
    "voidcraft:thruster/maneuvering .*forward=\(0\.0,0\.0,1\.0\).*from=voidcraft:thruster@\($((ax - 1)),${ay},${az}\)"
require_line "the nozzle facing north at the port column authored thrust toward +Z" \
    "voidcraft:thruster/maneuvering .*forward=\(0\.0,0\.0,1\.0\).*from=voidcraft:thruster@\($((ax + 1)),${ay},${az}\)"
require_line "the nozzle facing south authored thrust toward -Z" \
    "voidcraft:thruster/maneuvering .*forward=\(0\.0,0\.0,-1\.0\).*from=voidcraft:thruster@\($((ax - 1)),${ay},$((az + 2))\)"
require_line "the nozzle facing down authored thrust toward +Y" \
    "voidcraft:thruster/maneuvering .*forward=\(0\.0,1\.0,0\.0\).*from=voidcraft:thruster@\($((ax + 1)),${ay},$((az + 2))\)"

# (5) The main engine, which is the same capability with a different payload.
require_line "a placed main engine authored a main-engine actuator" \
    "voidcraft:thruster/main_engine .*forward=\(0\.0,0\.0,1\.0\).*from=voidcraft:main_engine@\(${ax},${ay},$((az + 3))\)"
require_line "the main engine carries its rating and its alignment cone" \
    "thruster:max=2500000N state=ENABLED power=0\.00 demand=0\.000 aligned=true"

# (6) The whole flight chain, for a hull whose actuators came from blocks.
require_line "the Helm stick was taken with a server-origin grant" \
    "ok, holding forward on ship#[0-9]+"
require_line "the flight chain reports the live Helm stick" "1 helm: status="
require_line "the flight chain reports the demanded acceleration" "2 demand: "
require_line "the flight chain reports the allocation outcome" "3 allocation: outcome="
require_line "the flight chain reports the achieved wrench" "4 achieved:F="
require_line "the flight chain reports what P10 published" "5 published:v[0-9]+:tick="
require_line "the physics thread end of the chain is alive" "6 physics consumed: engineShip="

# (7) The honest stop, asserted by name rather than skipped. See limit (b) at
# the top of this file: no power block that generates anything is registered
# yet, so a block-built hull's actuators are correctly starved and the achieved
# wrench is correctly zero. When Issue #127 lands, these two assertions are the
# ones to replace with a feasible set and a non-zero wrench.
require_line "the block-built actuators are excluded for the reason that is true" \
    "excluded=POWER_STARVED"
require_line "the power inspector agrees there is no network to serve them" \
    "power: networks=0"

# (8) Rotation and removal, split on the markers the driver echoed into the log.
python3 - "${log_file}" "${summary_file}" <<'PYEOF'
import re
import sys

log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
summary = open(sys.argv[2], "a", encoding="utf-8")
failures = []

MANEUVERING = r"voidcraft:thruster/maneuvering "
ROTATE = "ROTATE-MARKER"
BREAK = "BREAK-MARKER"

rotate_at = log.find(ROTATE)
break_at = log.find(BREAK, rotate_at + 1 if rotate_at >= 0 else 0)
if rotate_at < 0 or break_at < 0:
    print("FAIL: the run never reached the rotate and break markers", file=sys.stderr)
    summary.write("FAIL: the run never reached the rotate and break markers\n")
    raise SystemExit(1)

placed_section = log[:rotate_at]
rotated_section = log[rotate_at:break_at]
broken_section = log[break_at:]


def last_inspection(text):
    """The final `inspect component` block in one section, which is its end state."""
    start = text.rfind("components: live=")
    return text[start:] if start >= 0 else ""


def cells(text, block):
    return set(re.findall(r"from=voidcraft:" + block + r"@(\([^)]*\))", text))


placed = last_inspection(placed_section)
rotated = last_inspection(rotated_section)
broken = last_inspection(broken_section)

placed_count = len(re.findall(MANEUVERING, placed))
if placed_count != 4:
    failures.append(f"{placed_count} maneuvering actuators after placing four blocks")
# A count, not a grep. `require_line` is satisfied by one matching line out of four, so three
# mis-rated thrusters would have passed the rating check it used to do.
rated = len(re.findall(r"thruster:max=250000N state=ENABLED", placed))
if rated != 4:
    failures.append(
        f"{rated} of {placed_count} placed thrusters carry the 250 kN the rule authors")
if len(cells(placed, "thruster")) != 4:
    failures.append("the four placed thrusters did not each report the block they came from")
if len(cells(placed, "main_engine")) != 1:
    failures.append("the placed main engine did not report the block it came from")

# The rotated block pointed north, which is +Z thrust; it now points up, which
# is -Y thrust. Both the new axis and the actuator count matter: a
# reconciliation that revalidated the old component instead of re-authoring
# would leave the old axis in place, and one that failed to remove it would
# leave two actuators in one cell.
if not re.search(MANEUVERING + r".*forward=\(0\.0,-1\.0,0\.0\)", rotated):
    failures.append("rotating a thruster to point up did not re-author it pushing -Y")
if len(re.findall(MANEUVERING, rotated)) != 4:
    failures.append("a rotation changed the actuator count, so it left the old one behind")
if len(cells(rotated, "thruster")) != 4:
    failures.append("a rotation lost a thruster's provenance")

broken_count = len(re.findall(MANEUVERING, broken))
if broken_count != 3:
    failures.append(f"{broken_count} maneuvering actuators after breaking one of four")
before = cells(rotated, "thruster")
after = cells(broken, "thruster")
summary.write(f"placedManeuveringActuators: {placed_count}\n")
summary.write(f"thrusterCellsBeforeBreak: {sorted(before)}\n")
summary.write(f"thrusterCellsAfterBreak: {sorted(after)}\n")
if not after < before or len(after) != len(before) - 1:
    failures.append(
        f"breaking one thruster block left {len(after)} authored cells,"
        f" expected {len(before) - 1}")

for failure in failures:
    print(f"FAIL: {failure}", file=sys.stderr)
    summary.write(f"FAIL: {failure}\n")
if failures:
    raise SystemExit(1)
print("ok   rotating a placed thruster re-authored its axis and left nothing behind")
print("ok   breaking a placed thruster removed exactly its own actuator")
summary.write("ok   rotating a placed thruster re-authored its axis and left nothing behind\n")
summary.write("ok   breaking a placed thruster removed exactly its own actuator\n")
PYEOF

# (9) The guards scripts/helm-flight-smoke.sh carries and an earlier revision of
# this script dropped. The first matters most here: this change added new field
# dereferences to `inspect component` and a brand-new call path from a dev
# command into the discovery view, and a devcommand executor that threw
# part-way would swallow it into one log line while several of the existence
# assertions above stayed satisfied from an earlier inspection.
reject_line "no devcommand executor failed" \
    "(unexpected error:|unexpected failure in a devcommand executor)"
reject_line "no Voidcraft class failed to resolve" \
    "dev[./]voidcraft.*(NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError)"
reject_line "no server initialisation or tick-loop failure" \
    "(Failed to initialize server|Exception in server tick loop)"
require_line "the server stopped on the console command" "Stopping server"
require_line "the world saved during shutdown" "Saving worlds"
reject_line "no crash report in the log" "Crash report saved|Preparing crash report"
if [ -d "${run_dir}/crash-reports" ] \
        && [ -n "$(ls -A "${run_dir}/crash-reports" 2>/dev/null)" ]; then
    cp -r "${run_dir}/crash-reports" "${report_dir}/block-built-crash-reports" || true
    fail "the run produced crash reports; copied to ${report_dir}/block-built-crash-reports"
fi
echo "ok   no crash report file was written"
echo "ok   no crash report file was written" >> "${summary_file}"

echo
echo "PASS: a hand-placed thruster becomes a commandable actuator on the axis its block faces"
echo "PASS" >> "${summary_file}"
echo "summary: ${summary_file}"
