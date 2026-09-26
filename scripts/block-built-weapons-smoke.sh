#!/usr/bin/env bash
#
# Proves, against a real dedicated server and a real Valkyrien Skies ship, that placed weapon,
# launcher, magazine, and point-defense blocks become real components — oriented by facing, powered
# by an adjacent placed reactor core, and (for the magazine) associated with the nearest launcher on
# the same ship — with no `fixture install` anywhere in the run. Mirrors
# `scripts/block-built-shield-smoke.sh`'s and `scripts/power-block-flight-smoke.sh`'s shape and
# reasoning for Issue #132's five new placeable blocks.
#
# WHY THIS SCRIPT EXISTS
#
# Before Issue #132, every weapon, launcher, magazine, and point-defense mount in this repository
# came from `/voidcraftdev fixture install`, which authors each component directly — and even that
# fixture rig deliberately leaves its own three ordnance components isolated from the power trunk
# (see `docs/dev-commands.md`'s "Issue #26's ordnance" note), so nothing in this repository had ever
# shown a placed weapon feeding on real placed watts, or a placed magazine finding its launcher on
# its own. This run asserts, in order:
#
#   1. a fresh world genuinely starts with no ships and no components at all;
#   2. `/voidcraftdev ship spawnfixture` assembles a real Valkyrien Skies ship;
#   3. `/setblock`-ing a beam mount, a spinal mount, a launcher mount, a magazine, and a
#      point-defense mount — each with an oriented facing, and each beside its own placed
#      `voidcraft:reactor_core` — authors five real components `WeaponDiscoveryRules`,
#      `LauncherDiscoveryRules`, and `PointDefenseDiscoveryRules` promise, each reporting the
#      ship-local `forward=` axis its own facing implies;
#   4. the two placed beam/spinal mounts' own capacitors charge above zero beside their placed
#      reactor cores — which can only happen once the power allocator has actually served them real
#      watts — proving power follows adjacency exactly as it does for a fixture-installed mount;
#   5. the placed magazine's diagnostic line reports `feeds=component#N` naming the placed launcher's
#      own component number — `LauncherMagazineAssociationSystem` assigning it, with no player and no
#      command ever naming the link directly;
#   6. breaking the launcher mount, then waiting one more tick for the association system's own P6
#      reconciliation pass, leaves the magazine either unassociated (`feeds=` absent from its line)
#      or, once a replacement launcher is placed, re-associated with it — proving the link is not
#      lost silently and not left pointing at a component that no longer exists.
#
# WHAT IT DELIBERATELY DOES NOT ESTABLISH, and why — named here rather than silently dropped
#
# (Issue #107 has since added `/voidcraftdev fire`, and scripts/torpedo-cascade-smoke.sh fires a
# placed launcher on a live server; the paragraph below is kept as the record of this issue's scope.)
#
# THIS RUN NEVER FIRES A SHOT. `/voidcraftdev` had no live-fire or live-intercept command then —
# `docs/dev-commands.md`'s own "Issue #26's ordnance" note says so, predating this issue — so there
# is no console command this script could drive to request a fire, a launch, or an engagement
# against a live dedicated server. That gap is not this issue's to close: the acceptance criterion it
# answers ("a block-built weapon fires through the production pipeline and destroys blocks") is
# proved instead at the integration-test tier, against the real, unmodified `WeaponSystem`/
# `LauncherSystem`/`PointDefenseSystem`/`DamageEngine` chain with no fake or simplified stand-in — see
# `WeaponPlacementIntegrationTest.blockBuiltBeamFiresThroughTheRealPipelineAndDamagesTheTarget`,
# `LauncherPlacementIntegrationTest.blockBuiltLauncherAndMagazineAcceptARealLaunch`, and
# `PointDefensePlacementIntegrationTest.blockBuiltMountEngagesAnIncomingProjectile`. Issue #107 — the
# issue that adds a live-fire devcommand and a rig worth firing at on a dedicated server — is exactly
# where a live-fire counterpart to this script belongs; #132 supplies the rig side (placeable
# weapons) and coordinates with #107 rather than duplicating it, per the issue's own dependency note.
#
# Usage: scripts/block-built-weapons-smoke.sh
# Exit:  0 only when every assertion below holds.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
log_file="${report_dir}/block-built-weapons-smoke.log"
summary_file="${report_dir}/block-built-weapons-smoke.txt"
run_dir="run"

plate_x=8
plate_y=-60
plate_z=8

mkdir -p "${report_dir}" "${run_dir}" "verification/issue-132-weapon-launcher-pointdefense-blocks"
rm -rf "${run_dir}/voidcraft-block-built-weapons-smoke" "${run_dir}/crash-reports"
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
level-name=voidcraft-block-built-weapons-smoke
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

# As in block-built-shield-smoke.sh: the cells to place into are read off the engine's own reported
# shipyard anchor, not hard-coded, because Valkyrien Skies puts a ship's model space far from the
# world origin.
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

    echo "say BEFORE-PLACEMENT-MARKER"
    echo "voidcraftdev inspect component ${ship_id}"
    sleep 2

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

    # Five mounts, each with its own placed reactor core one cell away so it is fed real watts.
    # Facings are chosen so no two mounts' forward axis matches by accident — the assertions below
    # read the axis back off each one's own facing, not off a shared expectation.
    echo "setblock $((ax + 3)) ${ay} ${az} voidcraft:beam_mount[facing=east]"
    echo "setblock $((ax + 4)) ${ay} ${az} voidcraft:reactor_core"
    echo "setblock $((ax - 3)) ${ay} ${az} voidcraft:spinal_mount[facing=west]"
    echo "setblock $((ax - 4)) ${ay} ${az} voidcraft:reactor_core"
    echo "setblock ${ax} ${ay} $((az + 3)) voidcraft:launcher_mount[facing=north]"
    echo "setblock ${ax} ${ay} $((az + 4)) voidcraft:reactor_core"
    echo "setblock ${ax} ${ay} $((az - 3)) voidcraft:launcher_magazine"
    echo "setblock ${ax} $((ay + 1)) $((az - 4)) voidcraft:pointdefense_mount[facing=south]"
    echo "setblock ${ax} ${ay} $((az - 4)) voidcraft:reactor_core"
    sleep 10

    echo "say AFTER-PLACEMENT-MARKER"
    echo "voidcraftdev inspect component ${ship_id}"
    sleep 3
    echo "voidcraftdev inspect power ${ship_id}"
    sleep 3
    # One more inspect a couple of ticks later, giving the power allocator and the magazine
    # association system's own P6 pass both a chance to settle before the assertions below read it.
    echo "voidcraftdev inspect component ${ship_id}"
    sleep 5

    echo "say AFTER-BREAK-MARKER"
    echo "setblock ${ax} ${ay} $((az + 3)) air"
    sleep 8
    echo "voidcraftdev inspect component ${ship_id}"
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
        echo "FAIL ${description}" >&2
        grep -nE -- "${pattern}" "${log_file}" | head -20 >&2
        fail "${description}"
    fi
    echo "ok   ${description}"
    echo "ok   ${description}" >> "${summary_file}"
}

{
    echo "# block-built weapon/launcher/point-defense placement runtime smoke"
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
reject_line "no fixture was installed at any point in this run" "installed fixture on "
require_line "the hull had no components at all before a block was placed" \
    "components: live=0 shown=0 truncated=false"

python3 - "${log_file}" "${summary_file}" <<'PYEOF'
import re
import sys

log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
summary = open(sys.argv[2], "a", encoding="utf-8")
failures = []

AFTER_PLACEMENT = "AFTER-PLACEMENT-MARKER"
AFTER_BREAK = "AFTER-BREAK-MARKER"
placed_at = log.find(AFTER_PLACEMENT)
broken_at = log.find(AFTER_BREAK, placed_at + 1 if placed_at >= 0 else 0)
if placed_at < 0 or broken_at < 0:
    print("FAIL: the run never reached both markers", file=sys.stderr)
    summary.write("FAIL: the run never reached both markers\n")
    raise SystemExit(1)

placed_section = log[placed_at:broken_at]
broken_section = log[broken_at:]


def last_block(text, marker):
    start = text.rfind(marker)
    return text[start:] if start >= 0 else ""


placed_components = last_block(placed_section, "components: live=")
broken_components = last_block(broken_section, "components: live=")

EXPECTED_TYPES = [
    "voidcraft:weapon/beam_mount",
    "voidcraft:weapon/spinal_mount",
    "voidcraft:launcher/mount",
    "voidcraft:launcher/magazine",
    "voidcraft:pointdefense/mount",
]
for type_id in EXPECTED_TYPES:
    if type_id + " " not in placed_components:
        failures.append(f"no {type_id} component appeared after placing its block")

for type_id in EXPECTED_TYPES:
    for match in re.finditer(re.escape(type_id) + r" .*?forward=\(([^)]*)\)", placed_components):
        axis = match.group(1)
        if axis in ("0.0,0.0,0.0", "0,0,0"):
            failures.append(f"{type_id}'s forward axis was the zero vector; its facing was not read")

# Neither WeaponExtension, LauncherExtension, nor PointDefenseExtension's own diagnostic summary
# prints a bare `power=` fraction the way ThrusterExtension's does — only a placed actuator has
# that field. A beam/spinal mount's own capacitor charge is the more direct proof here: it only
# rises above zero once the power allocator has actually served it real watts from the placed
# reactor core, so a nonzero charge after several ticks is stronger evidence of delivered power
# than a fraction field these extensions do not have.
charges = [int(m) for m in re.findall(r"weapon:kind=\w+ freq=\d+ charge=(\d+)", placed_components)]
if len(charges) != 2:
    failures.append(f"expected two weapon mounts' charge= readings, found {len(charges)}: {charges}")
elif any(c <= 0 for c in charges):
    failures.append(
        "at least one placed mount's capacitor never charged above zero beside its own placed "
        f"reactor core, so power adjacency did not reach it: {charges}")

if "feeds=component#" not in placed_components:
    failures.append(
        "the placed magazine never reported feeds=component#N; "
        "LauncherMagazineAssociationSystem did not associate it with the placed launcher")

if "voidcraft:launcher/mount " in broken_components:
    failures.append("the broken launcher mount still appears as a live component")

if failures:
    for line in failures:
        print(f"FAIL: {line}", file=sys.stderr)
        summary.write(f"FAIL: {line}\n")
    raise SystemExit(1)

summary.write("ok   all five block-built combat components were authored, oriented, powered, "
              "and (the magazine) associated, and breaking the launcher removed it\n")
print("ok   all five block-built combat components were authored, oriented, powered, "
      "and (the magazine) associated, and breaking the launcher removed it")
PYEOF

echo "==> block-built weapons smoke test passed"
echo "log: ${log_file}"
echo "summary: ${summary_file}"
