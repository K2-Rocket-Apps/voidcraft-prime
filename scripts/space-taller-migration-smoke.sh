#!/usr/bin/env bash
#
# Issue #415, live: a world saved before voidcraft:space became 1,024 m tall (generation 1, a 384 m band, built
# at the old top and bottom, with a Valkyrien Skies ship) is booted on a dedicated server with the new dimension.
# It must load without losing or moving anything, stay on generation 1, report that its band fits, accept blocks
# in the new space, and survive a second boot.
#
# The fixture is verification/issue-415-taller-space/fixture-g1-384/, written by the shipped build before the
# change, and expected.json is what that world reported then: the objects near the Cradle Field, the chest, the
# entities, the ship's frame and the hashes of space.dat and space-objects.dat.
#
# What it does NOT show: block light after the change (a vanilla command cannot read it; the probe-based experiment
# in verification/issue-415-taller-space/ did) and Valkyrien Skies physics motion (needs a client).
#
# The fixture's expected.json was recorded against the pack of the build that wrote the world. When a later build
# changes the default pack (as Issue #38 slice 2 did), the content line and the objects near the Cradle Field differ
# for a reason that has nothing to do with the dimension, so the control is re-recorded on the build under test: the
# same fixture is booted on the OLD 384 m dimension (the shipped file, as a world datapack) and what it reports is
# written to fixture-g1-384/control.json. The assertions then compare the tall dimension with that control.
#
# Usage: scripts/space-taller-migration-smoke.sh              the migration, judged against control.json if there is
#                                                              one and expected.json otherwise
#        H415_CONTROL=1 scripts/space-taller-migration-smoke.sh   record control.json on the old dimension and stop
# Exit:  0 only when every assertion holds.
set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
first_log="${report_dir}/space-taller-migration-first.log"
second_log="${report_dir}/space-taller-migration-second.log"
summary_file="${report_dir}/space-taller-migration.txt"
run_dir="run"
level_name="voidcraft-migration"
fixture="verification/issue-415-taller-space/fixture-g1-384/world"
expected="verification/issue-415-taller-space/fixture-g1-384/expected.json"
control="verification/issue-415-taller-space/fixture-g1-384/control.json"
control_mode="${H415_CONTROL:-0}"
shipped_dimension="verification/issue-415-taller-space/shipped-dimension-type.json"

mkdir -p "${report_dir}" "${run_dir}"
rm -rf "${run_dir}/${level_name}" "${run_dir}/crash-reports"
cp -r "${fixture}" "${run_dir}/${level_name}"
printf 'eula=true\n' > "${run_dir}/eula.txt"
if [ "${control_mode}" = "1" ]; then
    pack="${run_dir}/${level_name}/datapacks/h415-control"
    mkdir -p "${pack}/data/voidcraft/dimension_type"
    printf '{"pack":{"pack_format":15,"description":"Issue 415 control: the old 384 m dimension"}}' > "${pack}/pack.mcmeta"
    cp "${shipped_dimension}" "${pack}/data/voidcraft/dimension_type/space.json"
fi
: > "${first_log}"; : > "${second_log}"; : > "${summary_file}"

server_port="$(python3 -I - <<'PY'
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
max-players=1
online-mode=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

# Every block the pre-change world recorded, one per line: "<n> <x> <y> <z> <block id>".
python3 -I - "${expected}" > "${report_dir}/space-taller-migration.blocks.txt" <<'PY'
import json, sys
for n, (at, block) in enumerate(json.load(open(sys.argv[1]))["observation"]["blocks"].items()):
    print(n, *at.split(","), block)
PY

current_log="${first_log}"
wait_for_line() {
    local pattern="$1" timeout_seconds="$2" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        grep -qE -- "${pattern}" "${current_log}" && return 0
        sleep 1; waited=$((waited + 1))
    done
    return 1
}
ask() { # label command...
    local label="$1"; shift
    echo "say MIGRATION-BEGIN-${label}"; echo "$*"; echo "say MIGRATION-END-${label}"
    wait_for_line "MIGRATION-END-${label}([^a-z_0-9]|\$)" 60 || true
}

drive() { # pass: first or second
    wait_for_line 'For help, type' 420 || { echo "stop"; return 0; }
    wait_for_line 'Voidcraft space content: types=' 90 || { echo "stop"; return 0; }
    sleep 8   # the fixture's forced chunks load just after the server reports it is done
    ask blocks_top "execute in voidcraft:space if block 8 319 8 minecraft:glowstone"
    ask blocks_bottom "execute in voidcraft:space if block 8 -64 8 minecraft:glowstone"
    while read -r n x y z id; do
        ask "blk_${n}" "execute in voidcraft:space if block ${x} ${y} ${z} ${id}"
    done < "${report_dir}/space-taller-migration.blocks.txt"
    ask chest "execute in voidcraft:space run data get block 20 317 22 Items"
    ask chest_bottom "execute in voidcraft:space run data get block 20 -62 22 Items"
    ask stand_top "execute in voidcraft:space if entity @e[tag=h415top]"
    ask stand_bottom "execute in voidcraft:space if entity @e[tag=h415bottom]"
    ask stand_sky "execute in voidcraft:space if entity @e[tag=h415sky]"
    ask ships "voidcraftdev ship list"
    ask ship "voidcraftdev inspect ship 1"
    ask objects "execute positioned 150000.5 128.5 0.5 run voidcraftdev space objects near 4000 500"
    ask status "voidcraftdev space content status"
    if [ "$1" = "first" ]; then
        ask new_top "execute in voidcraft:space run setblock 0 639 0 minecraft:stone"
        ask above_top "execute in voidcraft:space run setblock 0 640 0 minecraft:stone"
        ask high "execute in voidcraft:space run setblock 1 600 1 minecraft:stone"
        ask new_bottom "execute in voidcraft:space run setblock 41 -384 41 minecraft:stone"
        ask below_bottom "execute in voidcraft:space run setblock 41 -385 41 minecraft:stone"
    else
        ask high_kept "execute in voidcraft:space if block 1 600 1 minecraft:stone"
        ask new_bottom_kept "execute in voidcraft:space if block 41 -384 41 minecraft:stone"
    fi
    echo "stop"
}

echo "==> first boot: the pre-change world on the $([ "${control_mode}" = "1" ] && echo "OLD (control)" || echo "new") dimension" >&2
set +e
current_log="${first_log}"
drive first | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true 2>&1 | tee -a "${first_log}"
first_status="${PIPESTATUS[1]}"
sha256sum "${run_dir}/${level_name}/voidcraft/space-objects.dat" "${run_dir}/${level_name}/voidcraft/space.dat" \
    > "${report_dir}/space-taller-migration.first.sha"
second_status=0
if [ "${control_mode}" != "1" ]; then
    echo "==> second boot: the same world again" >&2
    current_log="${second_log}"
    drive second | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true 2>&1 | tee -a "${second_log}"
    second_status="${PIPESTATUS[1]}"
fi
sha256sum "${run_dir}/${level_name}/voidcraft/space-objects.dat" "${run_dir}/${level_name}/voidcraft/space.dat" \
    > "${report_dir}/space-taller-migration.second.sha"
set -e

python3 -I - "${first_log}" "${second_log}" "${expected}" "${report_dir}/space-taller-migration.first.sha" \
    "${report_dir}/space-taller-migration.second.sha" "${first_status}" "${second_status}" "${summary_file}" \
    "${control}" "${control_mode}" <<'PY'
import json, os, re, sys

first_log, second_log, expected_path, first_sha, second_sha, first_exit, second_exit, summary, control_path, control_mode = sys.argv[1:11]
expected = json.load(open(expected_path))["observation"]
files = json.load(open(expected_path))["files"]
read = lambda path: open(path, encoding="utf-8", errors="replace").read()
first, second = read(first_log), read(second_log)
results = []


def check(description, passed, detail=""):
    results.append(passed)
    line = ("PASS " if passed else "FAIL ") + description + ((" -- " + detail) if detail else "")
    print(line)
    open(summary, "a").write(line + "\n")


def block(log, label):
    lines, inside = [], False
    for line in log.splitlines():
        if re.search(r"MIGRATION-BEGIN-" + re.escape(label) + r"(?![a-z_0-9])", line):
            lines, inside = [], True
        elif re.search(r"MIGRATION-END-" + re.escape(label) + r"(?![a-z_0-9])", line):
            inside = False
        elif inside:
            # a dev-environment log line is "[time] [thread/LEVEL] (logger) text", a packaged one "[time] [thread/LEVEL]: text"
            lines.append(re.sub(r"^\[[^\]]*\] \[[^\]]*\](?::| \([^)]*\)) ?", "", line))
    return "\n".join(lines)


def hashes(path):
    return {line.split()[1].rsplit("/", 1)[-1]: line.split()[0] for line in read(path).splitlines() if line.strip()}


boot = re.search(r"Voidcraft space content: types=\S+ regions=\S+ distributions=\S+ curated=\S+ addressable=\d+ "
                 r"generation=\d+ fingerprint=[0-9a-f]{16} refused=\d+", first)
# Every object the server tells an observer at the Cradle Field about, of every class: a station, a wreck and the hidden
# ion current as well as the rocks, so a loss or a change of any of them fails.
OBJECT = re.compile(r"^(\S+:\S+) (\w+) ([0-9.]+) m ([0-9.]+) rad lod=(\w+)")
objects = lambda text: [l for l in text.splitlines() if OBJECT.match(l)]
near = objects(block(first, "objects"))
if control_mode == "1":
    json.dump({"contentBoot": boot.group(0) if boot else None, "objectsNear": near}, open(control_path, "w"), indent=1)
    print("recorded %s: %s, %d objects" % (control_path, boot.group(0) if boot else None, len(near)))
    sys.exit(0 if boot and len(near) >= 60 else 1)
reference = json.load(open(control_path)) if os.path.exists(control_path) else {
    "contentBoot": json.load(open(expected_path))["contentBoot"], "objectsNear": expected["objectsNear"]}
check("both boots exited cleanly", first_exit == "0" and second_exit == "0", first_exit + " " + second_exit)
check("the content booted on generation 1 with nothing refused, exactly as it did on the old dimension",
      boot is not None and boot.group(0) == reference["contentBoot"], boot.group(0) if boot else "no content line")
check("the world's band is generation 1's 384 m and it fits the new 1,024 m dimension",
      "Voidcraft space band: generation=1 y=-64..319 (384 m) dimension y=-384..639 fits=true" in first)
check("the server did not repin the world", "pinned this world to placement generation" not in first)
for label, pattern in (("blocks_top", "Test passed"), ("blocks_bottom", "Test passed"), ("stand_top", "Test passed"),
                       ("stand_bottom", "Test passed"), ("stand_sky", "Test passed")):
    check("pre-change %s survives" % label, pattern in block(first, label), block(first, label)[:80])
blocks = json.load(open(expected_path))["observation"]["blocks"]
for n, (at, block_id) in enumerate(blocks.items()):
    check("pre-change block %s at %s is still there" % (block_id, at), "Test passed" in block(first, "blk_%d" % n),
          block(first, "blk_%d" % n)[:80])
check("the chest at the old bottom still holds its emeralds", "minecraft:emerald" in block(first, "chest_bottom")
      and "Count: 3b" in block(first, "chest_bottom"), block(first, "chest_bottom")[:120])
check("the chest at the old top still holds its diamonds", "minecraft:diamond" in block(first, "chest")
      and "Count: 5b" in block(first, "chest"), block(first, "chest")[:120])
check("the ship is still an ACTIVE ship", "active ships: ship#1" in block(first, "ships"), block(first, "ships")[:80])
ship = re.sub(r", sourceTick=TickStamp\[tick=\d+\], physTickIndex=\d+", "", block(first, "ship"))
check("the ship's frame is exactly what it was, shipyard y 128.5 included",
      expected["ships"]["1"]["text"].split("\n")[0] in ship, ship[:160])
check("every object near the Cradle Field, of every class, is the same as on the old dimension: the same list, at "
      "the same distance and level of detail, and nothing lost or added",
      near == reference["objectsNear"] and len(near) >= 60,
      "%d objects against the control's %d" % (len(near), len(reference["objectsNear"])))
# What the pre-change build itself reported (expected.json) must still be there: the key, class, distance, angular size and
# level of detail of each, with the "told to this observer" verdict (which new curated content may change) set aside.
fields = lambda line: OBJECT.match(line).groups()
recorded = {fields(line) for line in objects("\n".join(expected["objectsNear"]))}
present = {fields(line) for line in near}
check("every object the pre-change world reported is still there with the same key, class, distance, size and level "
      "of detail", bool(recorded) and recorded <= present,
      "%d of %d" % (len(recorded & present), len(recorded)))
check("the content status says generation 1 with procedural placement on",
      "generation=1 procedural=on" in block(first, "status"))
check("the new space accepts blocks: y 639 and y 600 placed",
      "Changed the block" in block(first, "new_top") and "Changed the block" in block(first, "high"))
check("the new bottom accepts a block at y -384", "Changed the block" in block(first, "new_bottom"))
check("one above the new top and one below the new bottom are refused",
      "out of this world" in block(first, "above_top") and "out of this world" in block(first, "below_bottom"))
check("the old heightmaps were recomputed, not misread: the server said so and nothing else is wrong",
      "Ignoring heightmap data" in first and "wrong location" not in first and "Tried to load a block entity" not in first)
errors = [l for l in first.splitlines() if "/ERROR]" in l and "No data fixer registered for valkyrienskies" not in l]
check("no error is logged (Valkyrien Skies' two data-fixer lines excepted, as before the change)", not errors,
      "; ".join(errors[:2]))
before, after = hashes(first_sha), hashes(second_sha)
check("space-objects.dat is byte for byte what the pre-change world wrote",
      before.get("space-objects.dat") == files["space-objects.dat"] == after.get("space-objects.dat"))
check("space.dat is byte for byte what the pre-change world wrote",
      before.get("space.dat") == files["space.dat"] == after.get("space.dat"))
check("after a restart the blocks placed in the new space are still there",
      "Test passed" in block(second, "high_kept") and "Test passed" in block(second, "new_bottom_kept"))
check("after a restart the same objects, the same ship and no new heightmap warning",
      objects(block(second, "objects")) == near
      and "active ships: ship#1" in block(second, "ships") and "Ignoring heightmap data" not in second)
failed = results.count(False)
line = ("PASS" if not failed else "FAIL") + ": %d of %d assertions" % (len(results) - failed, len(results))
print(line)
open(summary, "a").write(line + "\n")
sys.exit(1 if failed else 0)
PY
