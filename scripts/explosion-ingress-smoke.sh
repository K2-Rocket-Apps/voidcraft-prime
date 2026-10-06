#!/usr/bin/env bash
#
# Live acceptance for ADR-0064's October 2026 amendment: what vanilla explosions do to real
# Valkyrien Skies ships on a headless dedicated server. No client, no display.
#
# Vanilla TNT and creepers are summoned from the real server console, so every blast goes through
# the real Explosion, Valkyrien Skies' own per-ship re-run of it, the Fabric mixin and bridge, the
# ExternalExplosionIngress and the authoritative damage pipeline. Nothing is imitated by
# `shield hit` or a model fixture.
#
# Two block-built cascade hulls (Issue #31) are the targets, at the production shield balance
# (1,000 watt-ticks an emitter). The first has its four reactors scrammed so its DORSAL face cannot
# recharge, and two patches of stone set into its roof: a stone block is something vanilla can
# destroy, so it is what a blast aimed at the roof lists. The second stays powered.
#
#   HOLD       a TNT above the roof drains DORSAL by exactly its energy (64) and breaches nothing
#   OVERFLOW   a radius-16 creeper (4,096) outweighs the face: it collapses, and what it could not
#              absorb breaches the hull
#   COLLAPSED  a TNT through the spent face destroys stone: the hull takes the whole blast
#   INTERNAL   a TNT inside the powered hull destroys stone in it and does not touch its charged face
#   SCALE      four fresh plate ships, each under a 9x9x3 slab of capital armour (2,368 energy a
#              cell, so what a blast cuts is its energy and not the plan's cell budget), take a
#              creeper of radius 4, 16, 32 and 64. An explosion's energy is 64 x (radius / 4)^3, so
#              the cells cut must rise with the radius while the plan's unit budget has room. They
#              are 80 m apart, further than the largest of the first three can reach, and Valkyrien
#              Skies' own explosion force is set to zero so no blast moves a hull.
#
# Cells are counted with `/clone ... filtered`, which reports how many blocks of a type it found.
#
# Usage: scripts/explosion-ingress-smoke.sh
# Exit:  0 only when every leg above holds and the server stopped cleanly.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
log_file="${report_dir}/explosion-ingress-smoke.log"
summary_file="${report_dir}/explosion-ingress-smoke.txt"
run_dir="run"
level_name="voidcraft-explosion-ingress"
vs_config="${run_dir}/config/valkyrienskies/valkyrienskies-server.toml"

# World x of each plate ship. The target and control carry the cascade hull; the four after them
# carry the armour slabs and are 80 m apart.
target_x=8
control_x=40
scale_xs=(72 152 232 312)
scale_radii=(4 16 32 64)

mkdir -p "${report_dir}" "${run_dir}"
rm -rf "${run_dir}/${level_name}" "${run_dir}/crash-reports"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${log_file}"
: > "${summary_file}"

backup_dir="$(mktemp -d)"
restore() {
    set +e
    if [ -f "${backup_dir}/vs-config" ]; then
        cp "${backup_dir}/vs-config" "${vs_config}"
    elif [ -f "${backup_dir}/vs-config-absent" ]; then
        rm -f "${vs_config}"
    fi
    if [ -f "${backup_dir}/server.properties" ]; then
        cp "${backup_dir}/server.properties" "${run_dir}/server.properties"
    elif [ -f "${backup_dir}/server.properties-absent" ]; then
        rm -f "${run_dir}/server.properties"
    fi
    rm -rf "${backup_dir}"
}
trap restore EXIT

mkdir -p "$(dirname "${vs_config}")"
if [ -f "${vs_config}" ]; then
    cp "${vs_config}" "${backup_dir}/vs-config"
else
    : > "${backup_dir}/vs-config-absent"
fi
if [ -f "${run_dir}/server.properties" ]; then
    cp "${run_dir}/server.properties" "${backup_dir}/server.properties"
else
    : > "${backup_dir}/server.properties-absent"
fi

# Valkyrien Skies throws a ship its own way when a blast reaches it. That is its behaviour, not
# Voidcraft's, and it would carry each hull out from under the next leg.
if [ -f "${vs_config}" ] && grep -q '^explosionBlastForce' "${vs_config}"; then
    sed -i 's/^explosionBlastForce = .*/explosionBlastForce = 0.0/' "${vs_config}"
else
    printf 'explosionBlastForce = 0.0\n' >> "${vs_config}"
fi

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
    echo "say EXPL-$1"
    sleep 1
}

# How many explosions that reached a ship the bridge has logged so far.
explosions_logged() {
    grep -cE 'voidcraft/explosion-ingress\) explosion at' "${log_file}" || true
}

# Sends a console command that detonates something, waits for the bridge to log the explosion it makes
# (a large one takes the server seconds of its own, in the vanilla engine), then a few seconds more for the
# damage request it queued to resolve and commit on the ticks that follow.
detonate() {
    local before waited=0
    before="$(explosions_logged)"
    echo "$1"
    while [ "${waited}" -lt 120 ] && [ "$(explosions_logged)" -le "${before}" ]; do
        sleep 1
        waited=$((waited + 1))
    done
    sleep 6
}

# The Voidcraft id of the plate ship whose world anchor is at this x, read from `inspect ship`.
ship_at() {
    python3 - "${log_file}" "$1" <<'PY'
import re, sys
log, want = open(sys.argv[1], encoding="utf-8", errors="replace").read(), float(sys.argv[2])
found = "NONE"
for ship, frame in re.findall(r"\(Minecraft\) ship#(\d+)@\d+\n.*?\(Minecraft\) frame: ShipFrame\[(.*?), rotation", log, re.DOTALL):
    anchor = re.search(r"worldAnchor=WorldPoint\[x=([-0-9.eE+]+)", frame)
    if anchor and abs(float(anchor.group(1)) - want) < 1.0:
        found = ship
print(found)
PY
}

# "model world" anchors of one ship, as `ax ay az wx wy wz`.
anchors_of() {
    python3 - "${log_file}" "$1" <<'PY'
import re, sys
log, ship = open(sys.argv[1], encoding="utf-8", errors="replace").read(), sys.argv[2]
last = None
for number, frame in re.findall(r"\(Minecraft\) ship#(\d+)@\d+\n.*?\(Minecraft\) frame: ShipFrame\[(.*?), rotation", log, re.DOTALL):
    if number == ship:
        last = frame
if last is None:
    print("NONE")
else:
    num = r"([-0-9.eE+]+)"
    model = re.search(r"modelAnchor=ModelPoint\[x=" + num + r", y=" + num + r", z=" + num + r"\]", last)
    world = re.search(r"worldAnchor=WorldPoint\[x=" + num + r", y=" + num + r", z=" + num + r"\]", last)
    print(" ".join(model.groups() + world.groups()))
PY
}

# `origin=(x,y,z)` and `aimWorld=(x,y,z)` of the cascade hull built on one ship.
cascade_of() {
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

# World position of the centre of a shipyard cell on a ship that has not moved: the ship's world
# anchor plus the cell's offset from her model anchor (her rotation is the identity to within 1e-6).
world_of_cell() {
    python3 - "$@" <<'PY'
import sys
ax, ay, az, wx, wy, wz, cx, cy, cz = map(float, sys.argv[1:10])
print("%.3f %.3f %.3f" % (wx + (cx + 0.5 - ax), wy + (cy + 0.5 - ay), wz + (cz + 0.5 - az)))
PY
}

drive_console() {
    wait_for_line 'For help, type' 300 || { echo "stop"; return 0; }

    echo "forceload add -8 -8 330 40"
    echo "forceload add 190 190 215 215"
    echo "voidcraftdev ship spawnfixture ${target_x} -60 8"
    echo "voidcraftdev ship spawnfixture ${control_x} -60 8"
    for x in "${scale_xs[@]}"; do
        echo "voidcraftdev ship spawnfixture ${x} -60 8"
    done
    sleep 40
    echo "voidcraftdev ship list"
    wait_for_line 'active ships:.*(ship#[0-9]+@[0-9]+ ?){6}' 90 || { echo "stop"; return 0; }
    local ids
    ids="$(grep -E 'active ships:' "${log_file}" | tail -1 | grep -oE 'ship#[0-9]+' | tr -d 'ship#')"
    for id in ${ids}; do
        echo "voidcraftdev inspect ship ${id}"
    done
    sleep 6

    local target control
    target="$(ship_at "${target_x}.5")"
    control="$(ship_at "${control_x}.5")"
    local -a scale_ships=()
    for x in "${scale_xs[@]}"; do
        scale_ships+=("$(ship_at "${x}.5")")
    done
    if [ "${target}" = "NONE" ] || [ "${control}" = "NONE" ]; then
        echo "stop"
        return 0
    fi
    printf 'TARGET=%s\nCONTROL=%s\nSCALE_SHIPS=%s\n' "${target}" "${control}" "${scale_ships[*]}" >> "${summary_file}"

    echo "voidcraftdev fixture cascade ${target}"
    echo "voidcraftdev fixture cascade ${control}"
    wait_for_line "built the Issue #31 cascade hull on ship#${target}" 90 || { echo "stop"; return 0; }
    wait_for_line "built the Issue #31 cascade hull on ship#${control}" 90 || { echo "stop"; return 0; }
    sleep 20

    local tox toy toz twx twy twz cox coy coz cwx cwy cwz
    read -r tox toy toz twx twy twz <<< "$(cascade_of "${target}")"
    read -r cox coy coz cwx cwy cwz <<< "$(cascade_of "${control}")"
    if [ -z "${twz:-}" ] || [ -z "${cwz:-}" ]; then
        echo "stop"
        return 0
    fi
    # Under the interior blast, a patch of stone in the control hull's Deck 6 floor: a block the blast can
    # list and destroy, counted like the roof patches. (Beside the life-support block there, a blast spends
    # its 64 on that block and the plating round it before it reaches anything else, which shows as no
    # breach; the stone is the unambiguous witness.)
    local c_min_x=$((cox + 3)) c_max_x=$((cox + 5)) c_min_z=$((coz + 5)) c_max_z=$((coz + 7)) c_floor=$((coy + 10))
    echo "fill ${c_min_x} ${c_floor} ${c_min_z} ${c_max_x} ${c_floor} ${c_max_z} minecraft:stone"
    sleep 3
    printf 'TARGET_ORIGIN=%s %s %s\nCONTROL_AIM=%s %s %s\n' "${tox}" "${toy}" "${toz}" "${cwx}" "${cwy}" "${cwz}" >> "${summary_file}"

    local tax tay taz twax tway twaz
    read -r tax tay taz twax tway twaz <<< "$(anchors_of "${target}")"

    # Two patches of stone in the roof (its single plating layer is y = origin + 12), far enough apart
    # that a blast aimed at one does not sample the other.
    local roof=$((toy + 12))
    local a_min_x=$((tox + 1)) a_max_x=$((tox + 3)) b_min_x=$((tox + 9)) b_max_x=$((tox + 11))
    local min_z=$((toz + 3)) max_z=$((toz + 5))
    echo "fill ${a_min_x} ${roof} ${min_z} ${a_max_x} ${roof} ${max_z} minecraft:stone"
    echo "fill ${b_min_x} ${roof} ${min_z} ${b_max_x} ${roof} ${max_z} minecraft:stone"
    # A blast is aimed 2 m over the top of the roof, above the middle of each patch.
    local ax_w ay_w az_w bx_w by_w bz_w
    read -r ax_w ay_w az_w <<< "$(world_of_cell "${tax}" "${tay}" "${taz}" "${twax}" "${tway}" "${twaz}" $((tox + 2)) $((roof + 1)) $((toz + 4)))"
    read -r bx_w by_w bz_w <<< "$(world_of_cell "${tax}" "${tay}" "${taz}" "${twax}" "${tway}" "${twaz}" $((tox + 10)) $((roof + 1)) $((toz + 4)))"
    # `world_of_cell` answers for the centre of the cell above the roof; the roof's top face is half a
    # cell under it, so 2 m over the top is one and a half metres up. This point is within the visible
    # ellipsoid even though it is outside the fitted field box. It remains the source for overflow and
    # spent-face blasts. The held TNT starts outside the visible bubble and sweeps inward instead.
    ay_w="$(python3 -c "print('%.3f' % (${ay_w} + 1.5))")"
    by_w="$(python3 -c "print('%.3f' % (${by_w} + 1.5))")"
    local hold_y
    hold_y="$(python3 -c "print('%.3f' % (${ay_w} + 6.0))")"
    printf 'PATCH_A_AT=%s %s %s\nPATCH_B_AT=%s %s %s\n' "${ax_w}" "${ay_w}" "${az_w}" "${bx_w}" "${by_w}" "${bz_w}" >> "${summary_file}"
    printf 'HOLD_TNT_START=%s %s %s\n' "${ax_w}" "${hold_y}" "${az_w}" >> "${summary_file}"
    sleep 4

    count_patch() { # label min_x max_x
        echo "say EXPL-COUNT-$1"
        echo "clone $2 ${roof} ${min_z} $3 ${roof} ${max_z} 200 -60 200 filtered minecraft:stone"
        sleep 2
    }
    dump_target() {
        echo "voidcraftdev inspect shield ${target}"
        echo "voidcraftdev inspect atmosphere ${target}"
        sleep 4
    }

    # Freeze the target's recharge, so what a blast drains is readable.
    echo "voidcraftdev inspect component ${target} voidcraft:power/generator"
    sleep 3
    local reactors
    reactors="$(grep -oE 'component#[0-9]+ voidcraft:power/generator' "${log_file}" | tail -4 | grep -oE '[0-9]+' | tr '\n' ' ')"
    if [ -z "${reactors}" ]; then
        echo "stop"
        return 0
    fi
    for reactor in ${reactors}; do
        echo "voidcraftdev reactor scram ${target} ${reactor}"
    done
    sleep 4

    mark PRE
    dump_target
    count_patch PRE-A "${a_min_x}" "${a_max_x}"
    count_patch PRE-B "${b_min_x}" "${b_max_x}"
    echo "say EXPL-CONTROL-PRE"
    echo "voidcraftdev inspect shield ${control}"
    echo "voidcraftdev inspect atmosphere ${control}"
    sleep 4

    mark HOLD
    echo "summon minecraft:tnt ${ax_w} ${hold_y} ${az_w} {Fuse:80s,NoGravity:1b,Motion:[0.0d,-6.0d,0.0d]}"
    sleep 8
    dump_target
    count_patch HOLD-A "${a_min_x}" "${a_max_x}"

    mark OVERFLOW
    detonate "summon minecraft:creeper ${ax_w} ${ay_w} ${az_w} {Fuse:0,ignited:1b,ExplosionRadius:16b,NoAI:1b}"
    dump_target
    count_patch OVERFLOW-A "${a_min_x}" "${a_max_x}"

    mark COLLAPSED
    detonate "summon minecraft:tnt ${bx_w} ${by_w} ${bz_w} {Fuse:0}"
    dump_target
    count_patch COLLAPSED-B "${b_min_x}" "${b_max_x}"

    # Inside the powered control hull's Deck 6, four cells inboard and two forward of its aim cell.
    echo "say EXPL-COUNT-INTERNAL-BEFORE"
    echo "clone ${c_min_x} ${c_floor} ${c_min_z} ${c_max_x} ${c_floor} ${c_max_z} 200 -60 200 filtered minecraft:stone"
    sleep 2
    mark INTERNAL
    local ix iz
    ix="$(python3 -c "print(${cwx} + 4.0)")"
    iz="$(python3 -c "print(${cwz} + 2.0)")"
    detonate "summon minecraft:tnt ${ix} ${cwy} ${iz} {Fuse:0}"
    echo "voidcraftdev inspect shield ${control}"
    echo "voidcraftdev inspect atmosphere ${control}"
    sleep 4
    echo "say EXPL-COUNT-INTERNAL-AFTER"
    echo "clone ${c_min_x} ${c_floor} ${c_min_z} ${c_max_x} ${c_floor} ${c_max_z} 200 -60 200 filtered minecraft:stone"
    sleep 2

    # The scale: a creeper over the middle of each armour slab, 3 m over its top.
    local index
    for index in 0 1 2 3; do
        local ship="${scale_ships[index]}"
        local radius="${scale_radii[index]}"
        if [ "${ship}" = "NONE" ]; then
            continue
        fi
        local sax say saz swx swy swz
        read -r sax say saz swx swy swz <<< "$(anchors_of "${ship}")"
        local ccx ccz
        ccx="$(python3 -c "import math; print(math.floor(${sax} - 0.5))")"
        ccz="$(python3 -c "import math; print(math.floor(${saz} - 0.5))")"
        local ccy=128
        echo "fill $((ccx - 4)) $((ccy + 1)) $((ccz - 4)) $((ccx + 4)) $((ccy + 3)) $((ccz + 4)) voidcraft:capital_armor"
        sleep 3
        echo "say EXPL-SCALE-${radius}-BEFORE"
        echo "clone $((ccx - 4)) $((ccy + 1)) $((ccz - 4)) $((ccx + 4)) $((ccy + 3)) $((ccz + 4)) 200 -60 200 filtered voidcraft:capital_armor"
        sleep 2
        # The slab's top face is 1.5 cells under the origin of the model's top cell; 3 m over it:
        local cx cy cz
        read -r cx cy cz <<< "$(world_of_cell "${sax}" "${say}" "${saz}" "${swx}" "${swy}" "${swz}" "${ccx}" $((ccy + 3)) "${ccz}")"
        cy="$(python3 -c "print('%.3f' % (${cy} + 3.5))")"
        echo "say EXPL-SCALE-${radius}-BLAST"
        detonate "summon minecraft:creeper ${cx} ${cy} ${cz} {Fuse:0,ignited:1b,ExplosionRadius:${radius}b,NoAI:1b}"
        echo "say EXPL-SCALE-${radius}-AFTER"
        echo "clone $((ccx - 4)) $((ccy + 1)) $((ccz - 4)) $((ccx + 4)) $((ccy + 3)) $((ccz + 4)) 200 -60 200 filtered voidcraft:capital_armor"
        sleep 2
    done

    mark DONE
    echo "stop"
}

echo "==> compiling once, so the live run does not race a compile" >&2
./gradlew classes --no-daemon --console=plain -q

echo "==> booting the live explosion run on ${server_port}" >&2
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

test "${gradle_status}" -eq 0 || fail "runServer exited with status ${gradle_status}"

python3 - "${log_file}" "${summary_file}" "${scale_radii[*]}" <<'PY'
import re
import sys

log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
summary = open(sys.argv[2], "a", encoding="utf-8")
radii = [int(value) for value in sys.argv[3].split()]
failures = []
SHIELD_CAPACITY = 1000.0
TNT_ENERGY = 64.0


def section(start, end):
    at = log.find("EXPL-" + start)
    if at < 0:
        failures.append("missing marker " + start)
        return ""
    finish = log.find("EXPL-" + end, at + 1)
    if finish < 0:
        failures.append("missing marker " + end)
        return ""
    return log[at:finish]


region = re.compile(
    r"DORSAL:charge=([0-9.]+)/([0-9.]+):enabled=(true|false):collapsed=(true|false)")


def dorsal(text, label):
    values = region.findall(text)
    if not values:
        failures.append(label + " has no DORSAL inspector line")
        return None
    charge, capacity, enabled, collapsed = values[-1]
    return float(charge), float(capacity), enabled == "true", collapsed == "true"


def breach_cells(text, label):
    values = re.findall(r"([0-9]+) durable breach cells", text)
    if not values:
        failures.append(label + " has no atmosphere line")
        return None
    return int(values[-1])


def cloned(text, label):
    found = [(m.start(), int(m.group(1))) for m in re.finditer(r"Successfully cloned ([0-9]+) block", text)]
    found += [(m.start(), 0) for m in re.finditer(r"No blocks were cloned", text)]
    if not found:
        failures.append(label + " has no clone count")
        return None
    return max(found)[1]


def section_count(label, start, end):
    return cloned(section(start, end), label)


def ingress_lines(text):
    return re.findall(r"voidcraft/explosion-ingress\) (explosion at .*)", text)


# Section boundaries, in the order the driver wrote them.
pre = section("PRE", "HOLD")
hold = section("HOLD", "OVERFLOW")
overflow = section("OVERFLOW", "COLLAPSED")
collapsed_leg = section("COLLAPSED", "COUNT-INTERNAL-BEFORE")
internal = section("INTERNAL", "COUNT-INTERNAL-AFTER")
internal_before = cloned(section("COUNT-INTERNAL-BEFORE", "INTERNAL"), "control floor patch before")
internal_after = cloned(section("COUNT-INTERNAL-AFTER", "SCALE-" + str(radii[0]) + "-BEFORE"),
                        "control floor patch after")

# The section holds the target's readings, then (after EXPL-CONTROL-PRE) the control's. Each is read
# from its own half: taking the last line of the whole section reads the control's for both.
target_pre, _, control_pre_text = pre.partition("EXPL-CONTROL-PRE")
if not control_pre_text:
    failures.append("missing marker CONTROL-PRE")
pre_face = dorsal(target_pre, "target before any blast")
pre_breach = breach_cells(target_pre, "target before any blast")
control_pre_face = dorsal(control_pre_text, "control before its TNT")
patch_a = cloned(target_pre.split("EXPL-COUNT-PRE-A", 1)[-1].split("EXPL-COUNT-PRE-B", 1)[0], "patch A before")
patch_b = cloned(target_pre.split("EXPL-COUNT-PRE-B", 1)[-1], "patch B before")

if pre_face and not (pre_face[0] == pre_face[1] == SHIELD_CAPACITY and pre_face[2] and not pre_face[3]):
    failures.append("target DORSAL was not a full, active production face before any blast: " + repr(pre_face))
if control_pre_face and not (control_pre_face[0] == control_pre_face[1] == SHIELD_CAPACITY
                             and control_pre_face[2] and not control_pre_face[3]):
    failures.append("the control DORSAL was not a full, active face before its blast: " + repr(control_pre_face))
if pre_breach not in (0, None):
    failures.append("the target already had durable breach cells before any blast: " + str(pre_breach))
if patch_a != 9 or patch_b != 9:
    failures.append("the stone patches were not 9 cells each: %r %r" % (patch_a, patch_b))

# HOLD: exactly the blast's energy comes off the face, the hull is untouched.
held = dorsal(hold, "after the held TNT")
if held:
    if abs(held[0] - (SHIELD_CAPACITY - TNT_ENERGY)) > 1e-6 or held[3]:
        failures.append("one TNT did not drain DORSAL by exactly its 64 energy without collapsing it: " + repr(held))
if breach_cells(hold, "after the held TNT") != 0:
    failures.append("a TNT the face held breached the hull")
if section_count("patch A after the held TNT", "HOLD", "OVERFLOW") != 9:
    failures.append("a TNT the face held destroyed stone in the roof")
if not re.search(r"region=DORSAL.*?causeRef=minecraft:primed_tnt:shield_contact", hold, re.DOTALL):
    failures.append("the held TNT did not publish a DORSAL primed-TNT shell contact")

# OVERFLOW: the face fails, the remainder reaches the hull.
over_face = dorsal(overflow, "after the radius-16 creeper")
over_breach = breach_cells(overflow, "after the radius-16 creeper")
if over_face and not (over_face[3] and over_face[0] == 0.0):
    failures.append("a radius-16 creeper did not collapse and drain DORSAL: " + repr(over_face))
if over_breach is not None and not over_breach > 0:
    failures.append("what the face could not absorb did not breach the hull")
patch_a_after = section_count("patch A after the creeper", "OVERFLOW", "COLLAPSED")
if patch_a_after is not None and not patch_a_after < 9:
    failures.append("the overflowing creeper destroyed no stone in the roof")
if not any("4096 energy each" in line for line in ingress_lines(overflow)):
    failures.append("the bridge did not log a 4096-energy request for the radius-16 creeper")

# COLLAPSED: the spent face absorbs nothing, so the whole blast reaches the hull.
spent = dorsal(collapsed_leg, "after the TNT through the spent face")
if spent and spent[0] != 0.0:
    failures.append("the spent face absorbed charge it did not have: " + repr(spent))
patch_b_after = section_count("patch B after the TNT", "COLLAPSED", "COUNT-INTERNAL-BEFORE")
if patch_b_after is not None and not patch_b_after < 9:
    failures.append("a TNT through a spent face destroyed no stone in the roof")

# INTERNAL: inside the powered control hull, the face is not a shield event at all.
control_after = region.findall(internal)
if control_after:
    charge, capacity, enabled, collapsed = control_after[-1]
    if not (float(charge) == float(capacity) == SHIELD_CAPACITY and enabled == "true" and collapsed == "false"):
        failures.append("an inside-envelope TNT changed the control hull's charged face: " + repr(control_after[-1]))
else:
    failures.append("the control hull has no DORSAL line after its blast")
# The control is powered, so a drained face would be recharged within ticks of the blast: the charge above
# cannot tell "untouched" from "hit and recovered". What can is that no shield hit was ever recorded on it.
control_last_hit = re.findall(r"shield: revision=[0-9]+ lastHit=(\S+)", internal)
if not control_last_hit:
    failures.append("the control hull has no shield line after its blast")
elif not control_last_hit[0].startswith("none"):
    failures.append("an inside-envelope TNT was recorded as a shield hit on the control hull: " + control_last_hit[0])
if internal_before != 9:
    failures.append("the control hull's floor patch was not 9 cells before its blast: %r" % internal_before)
if internal_after is not None and not internal_after < 9:
    failures.append("an inside-envelope TNT destroyed no stone in the control hull")
if not any("1 ships submitted" in line for line in ingress_lines(internal)):
    failures.append("the bridge did not log a request for the inside-envelope TNT")

# SCALE: cells of capital armour cut, by radius.
destroyed = []
for radius in radii:
    before = cloned(section("SCALE-%d-BEFORE" % radius, "SCALE-%d-BLAST" % radius), "slab before radius %d" % radius)
    end_marker = "SCALE-%d-BEFORE" % radii[radii.index(radius) + 1] if radius != radii[-1] else "DONE"
    after = cloned(section("SCALE-%d-AFTER" % radius, end_marker), "slab after radius %d" % radius)
    blast = section("SCALE-%d-BLAST" % radius, "SCALE-%d-AFTER" % radius)
    energy = int(round(64 * (radius / 4.0) ** 3))
    lines = ingress_lines(blast)
    if not any(("%d energy each" % energy) in line for line in lines):
        failures.append("the bridge did not log a %d-energy request for radius %d" % (energy, radius))
    if before != 243:
        failures.append("the slab for radius %d was not 243 cells of armour before its blast: %r" % (radius, before))
    if before is not None and after is not None:
        destroyed.append(before - after)
    else:
        destroyed.append(None)

summary.write("SCALE destroyed cells by radius %s: %s\n" % (radii, destroyed))
print("scale: cells of capital armour cut by radius %s: %s" % (radii, destroyed))
if None not in destroyed:
    d4, d16, d32, d64 = destroyed
    if d4 != 0:
        failures.append("a radius-4 blast cut capital armour: %d" % d4)
    if not d16 >= 1:
        failures.append("a radius-16 blast did not open capital armour: %d" % d16)
    if not d32 >= 4 * max(d16, 1):
        failures.append("radius 32 (8x the energy of 16) did not cut at least 4x the cells: %d vs %d" % (d32, d16))
    if not d64 > d32:
        failures.append("radius 64 did not cut more than radius 32: %d vs %d" % (d64, d32))

for failure in failures:
    print("FAIL: " + failure, file=sys.stderr)
    summary.write("FAIL: " + failure + "\n")
if failures:
    raise SystemExit(1)
for line in (
    "ok   a held TNT drained its exact 64 energy from DORSAL and breached nothing",
    "ok   a radius-16 creeper collapsed the face and the remainder breached the hull",
    "ok   a TNT through the spent face destroyed stone",
    "ok   an inside-envelope TNT destroyed stone in its hull and left its charged face untouched",
    "ok   capital armour cut by blast radius: " + repr(destroyed),
):
    print(line)
    summary.write(line + "\n")
PY

grep -qF "Stopping server" "${log_file}" || fail "the dedicated server did not stop cleanly"
if grep -qE "(Exception in server tick loop|Crash report saved|Preparing crash report)" "${log_file}"; then
    fail "the live run reported a server failure"
fi

echo "PASS: live vanilla explosions obeyed the shield boundary and scaled with their radius"
echo "PASS" >> "${summary_file}"
echo "summary: ${summary_file}"
