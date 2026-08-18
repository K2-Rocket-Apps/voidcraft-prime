#!/usr/bin/env bash
#
# Proves, against a real dedicated server and a real Valkyrien Skies ship, that
# the dev fixture rig is sized to fly the hull it is installed on, and that the
# whole flight chain down to the physics thread is live and observable.
#
# WHY THIS SCRIPT EXISTS
#
# A Helm console on a real ship reported `Control: HELD`, four feasible
# actuators, no `POWER_STARVED`, and a velocity that stayed at exactly
# `0.0 m/s` forever. Nothing had failed. Every thruster was rated a flat
# 10 kN whatever hull it was bolted to, so the 7x7 plate's two forward
# thrusters answered a full-deflection ask with 20 kN — 0.16 m/s² on a
# 122 500 kg hull, against the 735 kN of static friction a landed hull of that
# mass has. ADR-0011's own live run had already measured that regime:
# "horizontal force into a landed hull produced no measurable Δv (collision
# friction)", at ten times this acceleration. The command was never lost; the
# rig was simply too small to move its own ship, and no gate in the repository
# looked at the ratio between the two.
#
# WHAT THIS RUN ESTABLISHES, in order:
#
#   1. a fresh world genuinely starts with no ships;
#   2. `/voidcraftdev ship spawnfixture` assembles a real Valkyrien Skies ship
#      and Voidcraft discovers it through the ordinary adapter lifecycle;
#   3. `/voidcraftdev fixture install` reads that hull's real mass from the
#      engine and reports a per-thruster rating derived from it, NOT the
#      unsized floor — the assertion the original defect would have failed;
#   4. the rating is large enough that the rig's forward bank out-pushes the
#      hull's own weight, which is the precondition for moving a landed ship at
#      all;
#   5. `/voidcraftdev inspect flight` reports every link of the chain, and the
#      physics-thread end of it is alive: a frame version, a physics tick index,
#      and a body Valkyrien Skies has not pinned static.
#
# WHAT IT DELIBERATELY DOES NOT ESTABLISH, and why
#
# It never presses the Forward key, so it never observes motion. Pressing it
# needs a control lease, a lease needs a station session, and a PHYSICAL
# session needs a real player entity within `StationPolicy.proximityMetres` of
# the console — which needs a real client. `StationPolicy.standard()`
# authorises no role for REMOTE access, and weakening that from a developer
# command to make a smoke test greener would be exactly the shortcut this
# script exists to catch. The button-to-published-wrench half is proved instead
# by `HelmForwardPublishedWrenchTest` (the real station pipeline, from
# `CommandEnvelope` to the published `ActuatorFrame`) and `HelmManeuversTest`
# (the console key to the intent), and the with-a-client walkthrough is written
# down in docs/dev-commands.md. Do not add a headless flight path here to close
# the gap: add a client-driven run.
#
# Usage: scripts/helm-flight-smoke.sh
# Exit:  0 only when every assertion below holds.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
log_file="${report_dir}/helm-flight-smoke.log"
summary_file="${report_dir}/helm-flight-smoke.txt"
run_dir="run"

# The plate's centre, on the same reasoning as scripts/dev-ship-spawn-smoke.sh:
# chunk 0,0 is inside the always-loaded spawn radius and the 7x7 footprint fits
# in it, so the whole plate stays loaded without a player standing on it.
plate_x=8
plate_y=-60
plate_z=8

mkdir -p "${report_dir}" "${run_dir}"
rm -rf "${run_dir}/voidcraft-flight-smoke" "${run_dir}/crash-reports"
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
level-name=voidcraft-flight-smoke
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
# the hull's mass are minted by the run rather than known in advance. Asserting
# numbers this script computed itself would be asserting its own arithmetic
# instead of the engine's.
drive_console() {
    wait_for_line 'For help, type' 300 || {
        echo "stop"
        return 0
    }
    echo "voidcraftdev ship list"
    sleep 2
    echo "voidcraftdev ship spawnfixture ${plate_x} ${plate_y} ${plate_z}"
    wait_for_line 'Voidcraft developer test ship assembled' 60 || true
    # Long enough for the ship to be discovered, promoted to ACTIVE, and — the
    # part that matters here — reported on by the physics thread at least once.
    # `fixture install` sizes its thrust from the hull's mass, and a hull with
    # no physics view yet has no readable mass, so installing too early is the
    # one way to legitimately get the unsized floor.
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
    sleep 3
    echo "voidcraftdev fixture install ${ship_id}"
    wait_for_line 'installed fixture on ' 60 || {
        echo "stop"
        return 0
    }
    # A couple of seconds of live ticks: the power topology has to converge and
    # P5 has to serve the actuators before the flight chain reads as anything
    # but starved, exactly as `smoke run` has always needed.
    sleep 5
    echo "voidcraftdev inspect flight ${ship_id}"
    sleep 5
    echo "voidcraftdev inspect propulsion ${ship_id}"
    sleep 3
    echo "stop"
}

echo "==> booting dedicated server with the developer commands enabled"
set +e
drive_console | ./gradlew runServer --no-daemon --console=plain \
    -Dvoidcraft.devCommands=true -Dvoidcraft.bridgeDiagnostics=true 2>&1 | tee -a "${log_file}"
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
    echo "# helm flight chain runtime smoke"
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
require_line "the rig installed on the real hull" "installed fixture on "

# (3) The root-cause assertion. The install summary reports the anchor it used
# and the thrust it rated each thruster for. A rig that reports the unsized
# floor is a rig that was installed before the engine could say what the hull
# masses, and the flat 10 kN rating it falls back to is precisely the defect
# this script exists to catch.
require_line "the rig read the hull's real mass from the engine" \
    "anchor=com@ModelPoint\[.*\]\(mass=[0-9]+kg\)"
reject_line "the rig did NOT fall back to the unsized thrust floor" \
    "thrust=[0-9]+N/thruster\(unsized:"

# (4) The rating has to beat the hull's own weight or a landed ship cannot move
# whatever the command chain does. Both numbers come out of the install summary
# the server itself wrote.
python3 - "${log_file}" "${summary_file}" <<'PY'
import re
import sys

log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
summary = open(sys.argv[2], "a", encoding="utf-8")

mass = re.findall(r"anchor=com@ModelPoint\[[^\]]*\]\(mass=(\d+)kg\)", log)
thrust = re.findall(r"thrust=(\d+)N/thruster", log)
if not mass or not thrust:
    print("FAIL: the install summary named no hull mass or no thrust rating", file=sys.stderr)
    summary.write("FAIL: the install summary named no hull mass or no thrust rating\n")
    raise SystemExit(1)

hull_kg = int(mass[-1])
per_thruster = int(thrust[-1])
# Two of the rig's four thrusters push any one axial direction; the other pair
# faces the other way and is commanded nothing.
bank_newtons = 2 * per_thruster
# Minecraft's gravity, which Valkyrien Skies integrates a ship under. Stated
# here rather than read from the log because it is an engine constant, not a
# per-run value: AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED carries the same
# number on the Java side.
weight_newtons = hull_kg * 10.0

summary.write(f"hullMassKg: {hull_kg}\n")
summary.write(f"thrustPerThrusterNewtons: {per_thruster}\n")
summary.write(f"forwardBankNewtons: {bank_newtons}\n")
summary.write(f"hullWeightNewtons: {weight_newtons:.0f}\n")
summary.write(f"thrustToWeight: {bank_newtons / weight_newtons:.3f}\n")

if bank_newtons <= weight_newtons:
    message = (f"FAIL: the rig's forward bank is {bank_newtons} N against a hull weighing"
               f" {weight_newtons:.0f} N; it cannot lift or unstick its own ship")
    print(message, file=sys.stderr)
    summary.write(message + "\n")
    raise SystemExit(1)
print(f"ok   the rig's forward bank ({bank_newtons} N) out-pushes the hull's weight"
      f" ({weight_newtons:.0f} N), ratio {bank_newtons / weight_newtons:.2f}")
summary.write(f"ok   the rig's forward bank out-pushes the hull's weight\n")
PY

# (5) The physics end of the chain is alive and the body is not pinned. A static
# body silently discards every applied force on the engine's side of the
# boundary, which is a total loss of thrust that used to be entirely unlogged.
require_line "the flight inspection reported the Helm link" "1 helm: status="
require_line "the flight inspection reported the demand" "2 demand: requested:F="
require_line "the flight inspection reported the allocation" "3 allocation: outcome="
require_line "the flight inspection reported the published frame" "5 published:v[0-9]+"
require_line "the physics thread consumed a frame and reported its own account" \
    "6 physics consumed: frame=v[0-9]+ applied=(true|false)"
require_line "the physics thread reported the body's own speed either side of the step" \
    "7 body: static=false sleeping=(true|false) speed "
reject_line "Valkyrien Skies has NOT pinned the hull static" "7 body: static=true"
reject_line "the flight chain reported no missing physics probe" \
    "6-7 physics: this ship has no flight probe"
require_line "kinematicsOf answers for the hull" "8 kinematicsOf: [0-9]"

reject_line "the fixture install did not refuse on its own balance numbers" \
    "the fixture rig cannot be installed against this balance configuration"
reject_line "no actuator was power-starved" "excluded=POWER_STARVED"
reject_line "no unexpected error escaped a dev command executor" \
    "(unexpected error:|unexpected failure in a devcommand executor)"
reject_line "no Voidcraft class failed to load" \
    "dev[./]voidcraft.*(NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError)"
reject_line "no crash report" \
    "(Failed to start the minecraft server|A fatal error|Minecraft ran into a problem)"
reject_line "no server initialisation failure" \
    "(Failed to initialize server|Exception in server tick loop)"

require_line "server stopped on the console command" "Stopping server"
require_line "world saved during shutdown" "Saving worlds"

if compgen -G "${run_dir}/crash-reports/*.txt" > /dev/null; then
    for crash in "${run_dir}"/crash-reports/*.txt; do
        cp "${crash}" "${report_dir}/"
    done
    fail "the server wrote a crash report"
fi
echo "ok   no crash report file was written" >> "${summary_file}"

echo "PASS: the dev rig is sized to fly the hull it was installed on, and the flight chain" \
    "reaches a live, unpinned physics body" | tee -a "${summary_file}"
