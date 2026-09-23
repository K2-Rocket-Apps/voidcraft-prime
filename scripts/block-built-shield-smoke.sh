#!/usr/bin/env bash
#
# Proves, against a real dedicated server and a real Valkyrien Skies ship, that a shield emitter a
# *player placed* becomes part of a region's own coverage — with the region it serves derived from
# where the block sits on the hull, and with no `fixture install` anywhere in the run.
#
# WHY THIS SCRIPT EXISTS
#
# Before Issue #131, every emitter in this repository came from `/voidcraftdev fixture install`,
# which authors the component directly and assigns its region by a hard-coded loop index over
# `ShieldRegion.values()` — so a player could not choose where an emitter went, and ADR-0021's
# positional consequences (a region recharges only from its own operational emitters, and a damaged
# emitter degrades only its own region) were unreachable from the placement path. That is the exact
# shape of gap `scripts/block-built-flight-smoke.sh` closed for thrusters in Issue #130, and this
# script is its shield counterpart: it never installs a fixture. It asserts, in order:
#
#   1. a fresh world genuinely starts with no ships;
#   2. `/voidcraftdev ship spawnfixture` assembles a real Valkyrien Skies ship and Voidcraft
#      discovers it through the ordinary adapter lifecycle;
#   3. that ship's shield bank has NO emitters in ANY of its six regions — the negative control. If
#      this line ever passes with an emitter present, something installed a fixture and every
#      assertion below is measuring the fixture instead of the placement path;
#   4. `/setblock voidcraft:shield_emitter` at four ship-local shipyard positions — chosen, from the
#      server's own `inspect ship`-reported shipyard anchor, to sit far along +X, -X, +Z and -Z of
#      the hull's own centre — authors four `voidcraft:shield/emitter` components, and `ShieldSystem`
#      reacting to those component-registry events associates each with the region its position
#      implies: STARBOARD, PORT, FORWARD and AFT respectively;
#   5. `/voidcraftdev inspect shield` reports those four regions going from `emitters=0` to
#      `emitters=1` each, read off the command's own printed per-region line — not computed here;
#   6. `/voidcraftdev shield hit` against a world point near the hull produces a normal resolved-hit
#      reply (region, bypass permille, absorbed/overflow energy, severity) rather than a refusal,
#      proving the placement→discovery→region-association chain feeds a real hit resolution;
#   7. breaking one placed emitter removes its component and `inspect shield` reports that region's
#      emitter count back down to zero — association does not outlive the block.
#
# WHAT IT DELIBERATELY DOES NOT ESTABLISH, and why — the same missing prerequisite
# `block-built-flight-smoke.sh` already documents at length for thrusters
#
# THE BLOCK-BUILT HULL HAS NO WATTS, and that is a missing prerequisite rather than a defect in the
# placement path. ADR-0016 attaches an emitter to a power network by adjacency exactly as it already
# does for a fixture-installed one, and the only power blocks registered today are the conduit and
# the emergency cable — Issue #127 is the issue that registers the generator, storage, consumer,
# breaker and reactor core. A conduit with nothing generating into it serves nothing, so every placed
# emitter here is unpowered and its region's charge sits at `ShieldSystem.DEFAULT_CAPACITY` (1.0,
# fully "charged" only because there is no power system driving it toward a different steady state)
# rather than at whatever a real generator would carry it to. This run therefore CANNOT observe
# actual shield recharge — that needs `ShieldPowerSystem`'s recharge tick to have real served watts
# to work with, and a hand-built hull has none until #127 lands — but it DOES prove the
# placement→discovery→region-association→hit-resolution chain executes for real against a live
# server, which is everything upstream of watts. `/voidcraftdev shield hit` still resolves a full
# energy outcome against each region's existing (unpowered-default) charge, which is why step 6
# above is honest rather than a workaround: the hit pipeline does not need power to run, only the
# recharge does.
#
# Usage: scripts/block-built-shield-smoke.sh
# Exit:  0 only when every assertion below holds.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
log_file="${report_dir}/block-built-shield-smoke.log"
summary_file="${report_dir}/block-built-shield-smoke.txt"
run_dir="run"

# The plate's centre, on the same reasoning as scripts/block-built-flight-smoke.sh: chunk 0,0 is
# inside the always-loaded spawn radius and the 7x7 footprint fits in it, so the whole plate stays
# loaded without a player standing on it. A separate run directory (and world name) from the
# thruster smoke's own so the two scripts can never collide on the same level lock.
plate_x=8
plate_y=-60
plate_z=8

mkdir -p "${report_dir}" "${run_dir}" "verification/issue-131-shield-emitter-blocks"
rm -rf "${run_dir}/voidcraft-block-built-shield-smoke" "${run_dir}/crash-reports"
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
level-name=voidcraft-block-built-shield-smoke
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

# The driver reads the log the server is still writing, because the ship id and — the part that
# matters here — the ship's own shipyard coordinates are minted by the run rather than known in
# advance. Valkyrien Skies puts a ship's model space tens of millions of blocks from the origin, so
# the cells to place emitters in cannot be hard-coded; they are read off the frame the engine itself
# reported. Asserting coordinates this script computed would be asserting its own arithmetic instead
# of the engine's.
drive_console() {
    wait_for_line 'For help, type' 300 || {
        echo "stop"
        return 0
    }
    echo "voidcraftdev ship list"
    sleep 2
    echo "voidcraftdev ship spawnfixture ${plate_x} ${plate_y} ${plate_z}"
    wait_for_line 'Voidcraft developer test ship assembled' 60 || true
    # Long enough for the ship to be discovered, promoted to ACTIVE, and reported on by the physics
    # thread at least once, which is when the frame this run reads its shipyard coordinates out of
    # becomes readable.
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

    # The negative control, before a single block is placed: this hull has no emitters in any
    # region at all. Everything after this marker is about blocks.
    echo "say BEFORE-PLACEMENT-MARKER"
    echo "voidcraftdev inspect component ${ship_id}"
    sleep 2
    echo "voidcraftdev inspect shield ${ship_id}"
    sleep 3

    # Where to place. The frame's modelAnchor is the ship's own model-space anchor, which in
    # Valkyrien Skies is a shipyard block coordinate, so the plate's blocks sit around it and the
    # layer above it is empty — copied verbatim from block-built-flight-smoke.sh's own arithmetic.
    local anchor
    anchor="$(python3 - "${log_file}" <<'PY'
import re
import sys

log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
# Scoped to the inspector's own line and tolerant of every float spelling Java can print, copied
# verbatim from scripts/station-binding-smoke.sh rather than narrowed: a shipyard coordinate that
# printed a lowercase exponent or a sign would otherwise fail the run.
matches = re.findall(
    r"frame: ShipFrame\[.*?modelAnchor=ModelPoint\[x=(-?[0-9.eE+]+), "
    r"y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\]",
    log)
if not matches:
    print("NONE")
    raise SystemExit(0)
x, y, z = (float(v) for v in matches[-1])
import math
# The plate is one layer thick and its centre of mass sits half a cell above it, so the layer
# itself is the floor of the anchor's height and the free layer an emitter bolts onto is one above
# that — the same free layer block-built-flight-smoke.sh's thrusters use.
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

    # Keep the shipyard column ticking, exactly as block-built-flight-smoke.sh does for the hull,
    # so a placed block is observed rather than sitting in an unloaded chunk.
    echo "forceload add $((ax - 8)) $((az - 8)) $((ax + 8)) $((az + 8))"
    sleep 2

    # Four emitters at the plate's own radius (VsTestShipPlan.PLATE_RADIUS = 3), straddling the
    # hull's centre on both the +/-X and +/-Z axes. Each one's ship-local offset from the hull's
    # centre of mass is dominated by the axis it sits on — the x/z arm is 3 model metres against a
    # fitted half-extent of 5 (radius 3 plus the 1.5 m field standoff), while the vertical offset
    # from being one layer above the plate is at most 0.5 metres against a fitted half-extent of at
    # least 2 — so `ShieldClassifier.classifyLocalPoint` names STARBOARD/PORT/FORWARD/AFT for these
    # four with a comfortable margin (0.6 normalised on the dominant axis against 0.2 on the other
    # two), not a coin flip this script would have to hope landed the right way.
    echo "setblock $((ax + 3)) ${ay} ${az} voidcraft:shield_emitter"
    echo "setblock $((ax - 3)) ${ay} ${az} voidcraft:shield_emitter"
    echo "setblock ${ax} ${ay} $((az + 3)) voidcraft:shield_emitter"
    echo "setblock ${ax} ${ay} $((az - 3)) voidcraft:shield_emitter"
    sleep 8

    echo "say AFTER-PLACEMENT-MARKER"
    echo "voidcraftdev inspect component ${ship_id}"
    sleep 3
    echo "voidcraftdev inspect shield ${ship_id}"
    sleep 3

    # A synthetic impact near the hull. `shield hit` takes WORLD-space coordinates (unlike the
    # ship-local cells above), and the ship has not moved — Valkyrien Skies does not integrate a
    # ship's rigid body with no player connected, the same limit block-built-flight-smoke.sh and
    # helm-flight-smoke.sh both measure — so the plate's own build coordinates are still where the
    # hull sits. Occupancy (interior/surface/exterior) never refuses a hit on the production
    # geometry; only a point past the far-field bound would, and this is well inside it.
    echo "voidcraftdev shield hit ${ship_id} ${plate_x} $((plate_y + 2)) ${plate_z}"
    sleep 3

    # Break the STARBOARD emitter. Its region's association must not outlive it.
    echo "say AFTER-BREAK-MARKER"
    echo "setblock $((ax + 3)) ${ay} ${az} air"
    sleep 8
    echo "voidcraftdev inspect component ${ship_id}"
    sleep 3
    echo "voidcraftdev inspect shield ${ship_id}"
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
    echo "# block-built shield emitter placement runtime smoke"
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

# (3) The negative control. `fixture install` is the only other way an emitter reaches this
# registry, and it is never run here; if one appears before the first setblock, this whole run is
# measuring the wrong thing.
reject_line "no fixture was installed at any point in this run" "installed fixture on "
require_line "the hull had no components at all before a block was placed" \
    "components: live=0 shown=0 truncated=false"

shipyard_layer="$(grep -E '^SHIPYARD_LAYER ' "${summary_file}" | tail -1)"
read -r _ ax ay az <<< "${shipyard_layer}"
test -n "${az:-}" || fail "the run never resolved the shipyard layer it placed into"

# (4)/(5)/(7) Component authorship, region association, and its removal, split on the markers the
# driver echoed into the log — the same technique block-built-flight-smoke.sh uses for its own
# rotate/break markers.
python3 - "${log_file}" "${summary_file}" "${ax}" "${ay}" "${az}" <<'PYEOF'
import re
import sys

log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
summary = open(sys.argv[2], "a", encoding="utf-8")
ax, ay, az = int(sys.argv[3]), int(sys.argv[4]), int(sys.argv[5])
failures = []

BEFORE = "BEFORE-PLACEMENT-MARKER"
AFTER_PLACEMENT = "AFTER-PLACEMENT-MARKER"
AFTER_BREAK = "AFTER-BREAK-MARKER"

before_at = log.find(BEFORE)
placed_at = log.find(AFTER_PLACEMENT, before_at + 1 if before_at >= 0 else 0)
broken_at = log.find(AFTER_BREAK, placed_at + 1 if placed_at >= 0 else 0)
if before_at < 0 or placed_at < 0 or broken_at < 0:
    print("FAIL: the run never reached all three markers", file=sys.stderr)
    summary.write("FAIL: the run never reached all three markers\n")
    raise SystemExit(1)

before_section = log[before_at:placed_at]
placed_section = log[placed_at:broken_at]
broken_section = log[broken_at:]

EMITTER = r"voidcraft:shield/emitter "
REGION_LINE = re.compile(
    r"\b(FORWARD|AFT|PORT|STARBOARD|DORSAL|VENTRAL):charge=[^:]+:enabled=\w+"
    r":collapsed=\w+:freq=[^:]+:emitters=(\d+)")


def last_block(text, marker):
    """The final block starting with `marker` in one section, which is its end state."""
    start = text.rfind(marker)
    return text[start:] if start >= 0 else ""


def region_counts(text):
    counts = {}
    for region, count in REGION_LINE.findall(text):
        counts[region] = int(count)
    return counts


def emitter_cells(text):
    return set(re.findall(r"from=voidcraft:shield_emitter@(\([^)]*\))", text))


REGIONS = ["FORWARD", "AFT", "PORT", "STARBOARD", "DORSAL", "VENTRAL"]

before_shield = region_counts(last_block(before_section, "shield: revision="))
before_components = last_block(before_section, "components: live=")

if len(before_shield) != 6:
    failures.append(
        f"the pre-placement inspect shield reported {len(before_shield)}/6 regions, expected all six")
for region in REGIONS:
    if before_shield.get(region, -1) != 0:
        failures.append(
            f"region {region} reported {before_shield.get(region)} emitters before any block was "
            "placed, expected 0 (the negative control)")
before_live = re.search(r"components: live=(\d+)", before_components)
if not before_live or before_live.group(1) != "0":
    failures.append("the hull reported live components before any block was placed")

placed_shield = region_counts(last_block(placed_section, "shield: revision="))
placed_components = last_block(placed_section, "components: live=")
placed_count = len(re.findall(EMITTER, placed_components))
if placed_count != 4:
    failures.append(f"{placed_count} shield/emitter components after placing four blocks")
placed_cells = emitter_cells(placed_components)
if len(placed_cells) != 4:
    failures.append("the four placed emitters did not each report the block they came from")

expected_cells = {
    "STARBOARD": f"({ax + 3},{ay},{az})",
    "PORT": f"({ax - 3},{ay},{az})",
    "FORWARD": f"({ax},{ay},{az + 3})",
    "AFT": f"({ax},{ay},{az - 3})",
}
placed_regions_grown = []
for region, cell in expected_cells.items():
    if cell not in placed_cells:
        failures.append(f"no placed emitter reported coming from {cell}, expected for {region}")
    before_count = before_shield.get(region, 0)
    after_count = placed_shield.get(region, -1)
    if after_count == before_count + 1:
        placed_regions_grown.append(region)
    else:
        failures.append(
            f"region {region} reported {after_count} emitters after placing its emitter, "
            f"expected {before_count + 1}")

if len(placed_regions_grown) < 2:
    failures.append(
        f"only {len(placed_regions_grown)} region(s) grew an emitter after placement, expected "
        "multiple (FORWARD, AFT, PORT, STARBOARD)")

for region in ("DORSAL", "VENTRAL"):
    if placed_shield.get(region, -1) != 0:
        failures.append(
            f"region {region} reported {placed_shield.get(region)} emitters after placement, "
            "expected 0 — nothing was placed off the horizontal plane")

broken_shield = region_counts(last_block(broken_section, "shield: revision="))
broken_components = last_block(broken_section, "components: live=")
broken_count = len(re.findall(EMITTER, broken_components))
if broken_count != 3:
    failures.append(f"{broken_count} shield/emitter components after breaking one of four")
starboard_before_break = placed_shield.get("STARBOARD", -1)
starboard_after_break = broken_shield.get("STARBOARD", -1)
summary.write(f"placedEmitterComponents: {placed_count}\n")
summary.write(f"regionsWithEmittersAfterPlacement: {sorted(placed_regions_grown)}\n")
summary.write(f"starboardEmittersBeforeBreak: {starboard_before_break}\n")
summary.write(f"starboardEmittersAfterBreak: {starboard_after_break}\n")
if not (starboard_after_break == starboard_before_break - 1 and starboard_after_break == 0):
    failures.append(
        f"breaking the STARBOARD emitter left it at {starboard_after_break} emitters, "
        f"expected {starboard_before_break - 1}")
broken_cells = emitter_cells(broken_components)
if expected_cells["STARBOARD"] in broken_cells:
    failures.append("the broken emitter's cell is still reported by a live component")

for failure in failures:
    print(f"FAIL: {failure}", file=sys.stderr)
    summary.write(f"FAIL: {failure}\n")
if failures:
    raise SystemExit(1)
print("ok   a fresh ship's shield bank had no emitters in any region (negative control)")
print("ok   four placed emitters authored components and grew their implied regions")
print("ok   breaking a placed emitter removed exactly its own region association")
summary.write("ok   a fresh ship's shield bank had no emitters in any region (negative control)\n")
summary.write("ok   four placed emitters authored components and grew their implied regions\n")
summary.write("ok   breaking a placed emitter removed exactly its own region association\n")
PYEOF

# (6) The hit-resolution chain, read from the command's own reply rather than re-derived here. A
# refusal at any of the three stages `shieldHit` can fail at (`resolve refused`, `commit refused`,
# `energy resolution refused`) would mean this whole exercise measured nothing.
reject_line "the synthetic impact was not refused" \
    "shield hit at .*: (resolve refused|commit refused|classified [A-Z]+ but energy resolution refused)"
require_line "the synthetic impact produced a resolved hit naming its region" \
    "shield hit at .*ShieldHitResult\[.*region=(FORWARD|AFT|PORT|STARBOARD|DORSAL|VENTRAL)"
require_line "the resolved hit carries a full energy outcome" \
    "shield hit at .*bypass=[0-9]+.*absorbed=[0-9]+.*overflow=[0-9]+.*severity=[A-Z]+"

# (8) The guards scripts/block-built-flight-smoke.sh carries for the identical reason: this change
# added a brand-new call path from a dev command into the discovery view and a new listener wired
# into the composition root, and a devcommand executor that threw part-way would swallow it into one
# log line while several of the existence assertions above stayed satisfied from an earlier
# inspection.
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
    cp -r "${run_dir}/crash-reports" "${report_dir}/block-built-shield-crash-reports" || true
    fail "the run produced crash reports; copied to ${report_dir}/block-built-shield-crash-reports"
fi
echo "ok   no crash report file was written"
echo "ok   no crash report file was written" >> "${summary_file}"

verification_dir="verification/issue-131-shield-emitter-blocks"
if [ -d "${verification_dir}" ]; then
    cp "${summary_file}" "${verification_dir}/block-built-shield-smoke.txt"
    echo "==> copied summary to ${verification_dir}/block-built-shield-smoke.txt"
fi

echo
echo "PASS: a hand-placed shield emitter joins the region its ship-local position implies"
echo "PASS" >> "${summary_file}"
echo "summary: ${summary_file}"
