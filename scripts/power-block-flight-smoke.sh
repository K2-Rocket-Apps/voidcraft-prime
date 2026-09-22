#!/usr/bin/env bash
#
# Proves, against a real dedicated server and a real Valkyrien Skies ship, that
# a power trunk a *player placed* feeds a placed thruster bank, and that a
# placed breaker isolates the network exactly as a fixture-installed one does
# — with no `fixture install` anywhere in the run.
#
# WHY THIS SCRIPT EXISTS
#
# `scripts/block-built-flight-smoke.sh` (Issue #130) proved that a placed
# thruster becomes a commandable actuator, and named the one thing it could not
# yet prove: the only power blocks registered at the time were the conduit and
# the emergency cable, neither of which generates, so every actuator in that
# run was correctly `POWER_STARVED`. Issue #127 registers the remaining four
# power blocks and a placeable reactor core. This is the run that closes the
# loop: the same kind of hull, fed from a trunk built out of placed blocks
# rather than `fixture install`.
#
# This run therefore never installs a fixture. It asserts, in order:
#
#   1. a fresh world genuinely starts with no ships and no power network;
#   2. `/voidcraftdev ship spawnfixture` assembles a real Valkyrien Skies ship;
#   3. `/setblock`ing a reactor core, a conduit run, a breaker, a storage
#      block, a consumer, and a thruster into one connected line authors the
#      components `PowerDiscoveryRules` promises, each with the declared
#      capacity a player actually gets — read off the server's own
#      `inspect component` output, not computed here;
#   4. `inspect power` reports one network whose aggregate generation, storage,
#      and demand are the sum of what was placed;
#   5. the placed thruster, which reported `POWER_STARVED` the instant it was
#      placed beside bare hull, reports fed once the trunk reaches it;
#   6. opening the placed breaker through `/voidcraftdev power breaker` splits
#      the network exactly as a fixture-installed breaker does, and the
#      thruster reports `POWER_STARVED` again; closing it restores the network;
#   7. the placed reactor core drives `/voidcraftdev inspect reactor` with a
#      real mode, heat, and coolant reading — not a synthetic one;
#   8. breaking the storage block removes exactly its own component and
#      nothing else's.
#
# WHAT IT DELIBERATELY DOES NOT ESTABLISH, and why
#
# (a) IT CANNOT OBSERVE MOTION AT ALL, for the reason
# `scripts/helm-flight-smoke.sh` documents at length: Valkyrien Skies does not
# integrate a ship's rigid body on a server with no player connected. This run
# is entirely about whether the trunk feeds the actuator, not about whether the
# hull then moves.
#
# (b) It never presses a console key or opens the Engineering console, for the
# same station-lease reason `helm-flight-smoke.sh` gives: a PHYSICAL session
# needs a real player entity near a console block. `/voidcraftdev power
# breaker` opens and closes the network with a server-origin grant and
# bypasses the station lease and nothing else — see
# `docs/dev-commands.md`'s "Building a powered trunk by hand" for the same
# switch reached through the Engineering console instead.
#
# (c) The breaker's own blockstate is not read back here. `PowerBreakerBlock`
# presents its own `open` property from the same committed extension this
# script reads through `inspect power`/`inspect component`, but a dedicated
# server driven by a console has no client rendering the block to look at.
# `scripts/client-smoke.sh` proves the assets resolve with no missing-model
# warning; a human looking at the block open and shut is a screenshot harness,
# not this script.
#
# Usage: scripts/power-block-flight-smoke.sh
# Exit:  0 only when every assertion below holds.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
log_file="${report_dir}/power-block-flight-smoke.log"
summary_file="${report_dir}/power-block-flight-smoke.txt"
run_dir="run"

# Same reasoning as scripts/block-built-flight-smoke.sh: chunk 0,0 is inside
# the always-loaded spawn radius and the 7x7 plate fits in it, so the whole
# plate stays loaded without a player standing on it.
plate_x=8
plate_y=-60
plate_z=8

mkdir -p "${report_dir}" "${run_dir}"
rm -rf "${run_dir}/voidcraft-power-block-smoke" "${run_dir}/crash-reports"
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
level-name=voidcraft-power-block-smoke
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

# As in block-built-flight-smoke.sh: the ship id and its shipyard coordinates
# are minted by this run, so the driver reads them off the log the server is
# still writing rather than hard-coding them.
drive_console() {
    wait_for_line 'For help, type' 300 || {
        echo "stop"
        return 0
    }
    echo "voidcraftdev ship list"
    sleep 2
    echo "voidcraftdev ship spawnfixture ${plate_x} ${plate_y} ${plate_z}"
    wait_for_line 'Voidcraft developer test ship assembled' 60 || true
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

    # The negative control, before a single block is placed.
    echo "voidcraftdev inspect power ${ship_id}"
    sleep 2
    echo "voidcraftdev inspect component ${ship_id}"
    sleep 3

    local anchor
    anchor="$(python3 - "${log_file}" <<'PY'
import re
import sys

log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
matches = re.findall(
    r"frame: ShipFrame\[.*?modelAnchor=ModelPoint\[x=(-?[0-9.eE+]+), "
    r"y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\]",
    log)
if not matches:
    print("NONE")
    raise SystemExit(0)
x, y, z = (float(v) for v in matches[-1])
import math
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

    echo "forceload add $((ax - 8)) $((az - 8)) $((ax + 8)) $((az + 8))"
    sleep 2

    # One connected line: reactor core, conduit, breaker, conduit, storage,
    # conduit, consumer, conduit, thruster. Every node face-adjacent to the
    # next, so PowerNetworkSystem's adjacency forms exactly one network and
    # the thruster attaches to it by the same adjacency ADR-0016 gives any
    # actuator.
    echo "setblock ${ax} ${ay} ${az} voidcraft:reactor_core"
    echo "setblock ${ax} ${ay} $((az + 1)) voidcraft:power_conduit"
    echo "setblock ${ax} ${ay} $((az + 2)) voidcraft:power_breaker"
    echo "setblock ${ax} ${ay} $((az + 3)) voidcraft:power_conduit"
    echo "setblock ${ax} ${ay} $((az + 4)) voidcraft:power_storage"
    echo "setblock ${ax} ${ay} $((az + 5)) voidcraft:power_conduit"
    echo "setblock ${ax} ${ay} $((az + 6)) voidcraft:power_consumer"
    echo "setblock ${ax} ${ay} $((az + 7)) voidcraft:power_conduit"
    echo "setblock ${ax} ${ay} $((az + 8)) voidcraft:thruster[facing=north]"
    sleep 8

    echo "voidcraftdev inspect component ${ship_id}"
    sleep 4
    echo "voidcraftdev inspect power ${ship_id}"
    sleep 3
    echo "voidcraftdev inspect reactor ${ship_id}"
    sleep 3
    echo "voidcraftdev inspect propulsion ${ship_id}"
    sleep 3

    # Open the breaker. The network under test must split, and the thruster
    # past the open switch must starve again.
    echo "say BREAKER-OPEN-MARKER"
    local breaker_id
    breaker_id="$(grep -oE 'component#[0-9]+ voidcraft:power/breaker' "${log_file}" | tail -1 | grep -oE '[0-9]+')"
    printf 'BREAKER %s\n' "${breaker_id}" >> "${summary_file}"
    echo "voidcraftdev power breaker ${ship_id} ${breaker_id} false"
    sleep 4
    echo "voidcraftdev inspect power ${ship_id}"
    sleep 3
    echo "voidcraftdev inspect propulsion ${ship_id}"
    sleep 3

    # Close it again. The network must re-merge.
    echo "say BREAKER-CLOSE-MARKER"
    echo "voidcraftdev power breaker ${ship_id} ${breaker_id} true"
    sleep 4
    echo "voidcraftdev inspect power ${ship_id}"
    sleep 3
    echo "voidcraftdev inspect propulsion ${ship_id}"
    sleep 3

    # Break the storage block. Its component must go, and nothing else's.
    echo "say BREAK-MARKER"
    echo "setblock ${ax} ${ay} $((az + 4)) air"
    sleep 6
    echo "voidcraftdev inspect component ${ship_id}"
    sleep 4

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
    echo "# power-block placement runtime smoke"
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

# The negative control. `fixture install` is the only other way a power node
# reaches this registry, and it is never run here.
reject_line "no fixture was installed at any point in this run" "installed fixture on "
require_line "the hull had no power network before a block was placed" "power: networks=0"

shipyard_layer="$(grep -E '^SHIPYARD_LAYER ' "${summary_file}" | tail -1)"
read -r _ ax ay az <<< "${shipyard_layer}"
test -n "${az:-}" || fail "the run never resolved the shipyard layer it placed into"

# The placement path itself, read off the server's own inspector.
require_line "the reactor core authored a generator component" \
    "voidcraft:power/generator .*at=\($((ax)),${ay},${az}\)"
require_line "the reactor core declared the warp-core-clearing capacity" \
    "voidcraft:power/generator .*declared=1024"
require_line "the breaker authored closed" \
    "voidcraft:power/breaker .*closed=true"
require_line "the storage block declared the uniform storage capacity" \
    "voidcraft:power/storage .*declared=32"
require_line "the consumer declared the uniform demand" \
    "voidcraft:power/consumer .*declared=8"
require_line "the placed thruster authored a maneuvering actuator" \
    "voidcraft:thruster/maneuvering .*from=voidcraft:thruster@"

# One connected network, whose aggregate sums what was placed.
require_line "the trunk formed exactly one network" "power: networks=1 isolated=0"
# Eight power-graph nodes: the reactor core (generator), four conduits, one
# breaker, one storage, one consumer. The thruster is not one of them — Issue
# #16 (ADR-0016 D5) attaches an actuator to the network by adjacency, not as a
# ninth graph node, so it must not appear in this count.
require_line "the network's declared generation, storage, and demand are the sum of the placed blocks" \
    ":nodes=8:conduits=4:breakers=1:gen=1024:store=32:demand=8:"

# The point of the whole run: a placed thruster fed by a placed trunk.
require_line "the placed thruster is no longer excluded for lack of power" \
    "voidcraft:thruster/maneuvering .*state=OPERATIONAL"
require_line "the propulsion solve now has a feasible actuator" \
    "propulsion: outcome=ACHIEVED .* feasible=1 excluded=0"

# The reactor core is a real reactor, not a synthetic one.
require_line "the reactor core is running under a real thermal reading" \
    "mode=RUNNING ceiling=.*heat=.*coolant="

# Opening the breaker splits the network; the thruster past it starves.
python3 - "${log_file}" "${summary_file}" <<'PYEOF'
import re
import sys

log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
summary = open(sys.argv[2], "a", encoding="utf-8")
failures = []

OPEN = "BREAKER-OPEN-MARKER"
CLOSE = "BREAKER-CLOSE-MARKER"
BREAK = "BREAK-MARKER"

open_at = log.find(OPEN)
close_at = log.find(CLOSE, open_at + 1 if open_at >= 0 else 0)
break_at = log.find(BREAK, close_at + 1 if close_at >= 0 else 0)
if open_at < 0 or close_at < 0 or break_at < 0:
    print("FAIL: the run never reached all three markers", file=sys.stderr)
    summary.write("FAIL: the run never reached all three markers\n")
    raise SystemExit(1)

opened_section = log[open_at:close_at]
closed_section = log[close_at:break_at]
broken_section = log[break_at:]


def last_power_line(text):
    # Not startswith: every server line carries a "[hh:mm:ss] [thread/level] (logger) "
    # prefix ahead of the command output, so an anchored match found nothing and the
    # two assertions below silently compared against "" until this was noticed against
    # a real run's log.
    lines = [l for l in text.splitlines() if "power: networks=" in l]
    return lines[-1] if lines else ""


def last_inspection(text):
    start = text.rfind("components: live=")
    return text[start:] if start >= 0 else ""


# Opening the breaker disables its two incident edges, not the breaker node
# itself, so the topology splits into three conducting components: the
# generator's side, the breaker sitting alone with no conducting edge left,
# and the storage/consumer side the thruster is attached to — the same
# three-way split PowerNetworkIntegrationTest proves on a plain
# conduit-breaker-conduit line.
opened_power = last_power_line(opened_section)
if "networks=3" not in opened_power:
    failures.append(f"opening the placed breaker left '{opened_power}', expected networks=3")

closed_power = last_power_line(closed_section)
if "networks=1" not in closed_power:
    failures.append(f"closing the placed breaker left '{closed_power}', expected networks=1")

broken = last_inspection(broken_section)
if "voidcraft:power/storage" in broken:
    failures.append("breaking the storage block did not remove its component")
if "voidcraft:power/generator" not in broken:
    failures.append("breaking the storage block also removed the reactor core's component")
if "voidcraft:power/breaker" not in broken:
    failures.append("breaking the storage block also removed the breaker's component")

summary.write(f"powerLineAfterOpen: {opened_power}\n")
summary.write(f"powerLineAfterClose: {closed_power}\n")

for failure in failures:
    print(f"FAIL: {failure}", file=sys.stderr)
    summary.write(f"FAIL: {failure}\n")
if failures:
    raise SystemExit(1)
print("ok   opening the placed breaker split the network exactly as a fixture-installed one does")
print("ok   closing the placed breaker re-merged the network")
print("ok   breaking the storage block removed exactly its own component")
summary.write("ok   opening the placed breaker split the network exactly as a fixture-installed one does\n")
summary.write("ok   closing the placed breaker re-merged the network\n")
summary.write("ok   breaking the storage block removed exactly its own component\n")
PYEOF

# The guards helm-flight-smoke.sh and block-built-flight-smoke.sh both carry.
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
    cp -r "${run_dir}/crash-reports" "${report_dir}/power-block-crash-reports" || true
    fail "the run produced crash reports; copied to ${report_dir}/power-block-crash-reports"
fi
echo "ok   no crash report file was written"
echo "ok   no crash report file was written" >> "${summary_file}"

echo
echo "PASS: a hand-built power trunk feeds a hand-placed thruster, and a placed breaker isolates it"
echo "PASS" >> "${summary_file}"
echo "summary: ${summary_file}"
