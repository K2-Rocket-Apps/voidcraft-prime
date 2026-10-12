#!/usr/bin/env bash
#
# Issue #415 (ADR-0113), live: realization in a dimension of another height, on a real dedicated server with one real
# development client under Xvfb standing in voidcraft:space as a spectator (no client-side harness: the client is only the
# player whose presence activates objects).
#
# Stage A  A world saved by slice 1's build (generation 1, 384 m band) on the OLD 384 m dimension (the shipped file, as a
#          world datapack): the station, the rock and the wreck are built, and each is verified.
# Stage B  The same world on the NEW 1,024 m dimension: it stays generation 1 and its band fits, every object is
#          verified (RESTORED_FROM_SAVE) with exactly the blocks it had, the restart wrote no block, and
#          space-objects.dat is byte for byte what it was.
# Stage C  A fresh world (pinned to generation 2) on the new dimension, with two curated objects an operator put at y 500
#          and y -300, outside the old band: both realize in full, centre block included.
# Stage D  A fresh generation 2 world on the OLD 384 m dimension: the boot says the band does not fit (an error), the
#          station is deferred with BAND_NOT_IN_DIMENSION (a warning), and no block of it is written.
#
# What it does NOT show: frame times (Xvfb with a software rasteriser), or anything about a 320 m object (the largest
# built here is 40 m).
#
# Usage: scripts/space-taller-live-smoke.sh
#   SPACE_TALLER_DISPLAY   X display for the client (default :99)
#   SPACE_TALLER_STAGES    which stages to run, in order (default ABCD; B needs A's world)
# Exit:  0 only when every assertion passes.
set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
summary_file="${report_dir}/space-taller-live-smoke.txt"
run_dir="run"
fixture="verification/issue-415-taller-space/fixture-g1-384/world"
old_dimension="verification/issue-415-taller-space/shipped-dimension-type.json"
client_dir="${run_dir}/space-taller-witness"
player="TallerWitness"
display_number="${SPACE_TALLER_DISPLAY:-:99}"
stages="${SPACE_TALLER_STAGES:-ABCD}"
world_a="voidcraft-taller-live-a"
world_c="voidcraft-taller-live-c"
world_d="voidcraft-taller-live-d"

# The Cradle's three curated objects (default-pack.json).
station_x=150700; station_y=140; station_z=150; station_r=40
rock_x=150300;    rock_y=128;    rock_z=-200;    rock_r=24
wreck_x=149600;   wreck_y=150;   wreck_z=250;    wreck_r=22
# The two an operator adds in stage C, outside generation 1's band.
high_x=150300; high_y=500; high_z=-600; high_r=20
low_x=150300;  low_y=-300; low_z=600;   low_r=20

mkdir -p "${report_dir}" "${run_dir}" "${client_dir}"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${summary_file}"
client_log="${report_dir}/space-taller-live-client.log"
: > "${client_log}"
xvfb_pid=""
client_group=""

stop_client() {
    [ -n "${client_group}" ] && kill -TERM "-${client_group}" 2>/dev/null || true
    [ -n "${xvfb_pid}" ] && kill "${xvfb_pid}" 2>/dev/null || true
    client_group=""
    xvfb_pid=""
    sleep 3
}
trap 'set +e; stop_client' EXIT

free_port() {
    python3 -I - <<'PY'
import socket
with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    print(probe.getsockname()[1])
PY
}

write_properties() {
    local level="$1" port="$2"
    cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=10
simulation-distance=4
max-players=2
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${port}
PROPERTIES
}

# The shipped 384 m dimension type as a world datapack, which is what the world had before the change.
install_old_dimension() {
    local world="$1" pack="${run_dir}/${1}/datapacks/h415-old"
    mkdir -p "${pack}/data/voidcraft/dimension_type"
    printf '{"pack":{"pack_format":15,"description":"Issue 415: the old 384 m dimension"}}' > "${pack}/pack.mcmeta"
    cp "${old_dimension}" "${pack}/data/voidcraft/dimension_type/space.json"
}

current_log=""

wait_for_line() {
    local pattern="$1" timeout_seconds="$2" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        grep -qE -- "${pattern}" "${current_log}" && return 0
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

ask() {
    local label="$1"
    shift
    echo "say TALLER-BEGIN-${label}"
    echo "$*"
    echo "say TALLER-END-${label}"
    wait_for_line "TALLER-END-${label}" 60 || true
}

poll_serial=0
await_activity() {
    local pattern="$1" timeout_seconds="$2" waited=0 label
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        poll_serial=$((poll_serial + 1))
        label="poll${poll_serial}"
        ask "${label}" "voidcraftdev space activity"
        if sed -n "/TALLER-BEGIN-${label}/,/TALLER-END-${label}/p" "${current_log}" | grep -qE -- "${pattern}"; then
            return 0
        fi
        sleep 2
        waited=$((waited + 3))
    done
    return 1
}

start_client() {
    local port="$1"
    command -v Xvfb >/dev/null 2>&1 || {
        echo "FAIL: Xvfb is required for the live client leg" >&2
        return 1
    }
    echo "==> starting the real client on ${display_number}" >&2
    Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${report_dir}/space-taller-live-xvfb.log" 2>&1 &
    xvfb_pid=$!
    sleep 2
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${repository_root}/${client_dir} --width 854 --height 480 --username ${player} --quickPlayMultiplayer 127.0.0.1:${port}" \
        >> "${client_log}" 2>&1 < /dev/null &
    local client_pid=$!
    sleep 1
    client_group="$(ps -o pgid= -p "${client_pid}" 2>/dev/null | tr -d ' ' || true)"
}

# Stand the player at x y z facing a point, in voidcraft:space.
tp_facing() {
    echo "execute in voidcraft:space run tp ${player} $1 $2 $3 facing $4 $5 $6"
}

beside() {
    local cx="$1" cy="$2" cz="$3" radius="$4" away="$5"
    tp_facing "$((cx - radius - away)).5" "${cy}.5" "${cz}.5" "${cx}.5" "${cy}.5" "${cz}.5"
}

join_and_spectate() {
    wait_for_line 'For help, type' 420 || return 1
    wait_for_line 'Voidcraft space content: types=' 90 || return 1
    start_client "${server_port}" || return 1
    wait_for_line "${player} joined the game" 480 || return 1
    echo "gamemode spectator ${player}"
    sleep 3
}

# Walk the player up to an object, wait until it is held and built, and record what it holds.
approach() {
    local name="$1" cx="$2" cy="$3" cz="$4" radius="$5" away="$6" key="$7" klass="$8"
    beside "${cx}" "${cy}" "${cz}" "${radius}" "${away}"
    await_activity "${key} ${klass} ACTIVE [A-Z_]+ since=[0-9]+ chunks=[0-9]+ resident=[0-9]+ realized=true" 240 \
        || echo "approach: ${key} never reached ACTIVE and realized" >&2
    sleep 3
    ask "verify_${name}" "voidcraftdev space objects verify ${key}"
    ask "activity_${name}" "voidcraftdev space activity"
}

drive_a() {
    join_and_spectate || { echo "stop"; return 0; }
    ask status "voidcraftdev space content status"
    approach station "${station_x}" "${station_y}" "${station_z}" "${station_r}" 80 voidcraft:cradle_station station
    approach rock "${rock_x}" "${rock_y}" "${rock_z}" "${rock_r}" 50 voidcraft:first_rock asteroid
    approach wreck "${wreck_x}" "${wreck_y}" "${wreck_z}" "${wreck_r}" 40 voidcraft:cradle_wreck derelict
    ask activity_end "voidcraftdev space activity"
    echo "stop"
}

drive_b() {
    join_and_spectate || { echo "stop"; return 0; }
    ask status "voidcraftdev space content status"
    approach station "${station_x}" "${station_y}" "${station_z}" "${station_r}" 80 voidcraft:cradle_station station
    approach rock "${rock_x}" "${rock_y}" "${rock_z}" "${rock_r}" 50 voidcraft:first_rock asteroid
    approach wreck "${wreck_x}" "${wreck_y}" "${wreck_z}" "${wreck_r}" 40 voidcraft:cradle_wreck derelict
    ask activity_end "voidcraftdev space activity"
    echo "stop"
}

drive_c() {
    join_and_spectate || { echo "stop"; return 0; }
    ask status "voidcraftdev space content status"
    ask inspect_high "voidcraftdev space objects inspect test:high_rock"
    approach high "${high_x}" "${high_y}" "${high_z}" "${high_r}" 60 test:high_rock asteroid
    ask high_centre "execute in voidcraft:space unless block ${high_x} ${high_y} ${high_z} minecraft:air"
    approach low "${low_x}" "${low_y}" "${low_z}" "${low_r}" 60 test:low_rock asteroid
    ask low_centre "execute in voidcraft:space unless block ${low_x} ${low_y} ${low_z} minecraft:air"
    ask activity_end "voidcraftdev space activity"
    echo "stop"
}

drive_d() {
    join_and_spectate || { echo "stop"; return 0; }
    ask status "voidcraftdev space content status"
    beside "${station_x}" "${station_y}" "${station_z}" "${station_r}" 80
    await_activity "voidcraft:cradle_station station DEFERRED BAND_NOT_IN_DIMENSION" 120 \
        || echo "band: the station was never deferred for the band" >&2
    sleep 5
    ask verify_station "voidcraftdev space objects verify voidcraft:cradle_station"
    ask station_centre "execute in voidcraft:space if block ${station_x} ${station_y} ${station_z} minecraft:air"
    ask activity_end "voidcraftdev space activity"
    echo "stop"
}

run_server() {
    # run_server <driver> <log>
    local driver="$1"
    current_log="$2"
    : > "${current_log}"
    set +e
    "${driver}" | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true 2>&1 | tee -a "${current_log}"
    last_status="${PIPESTATUS[1]}"
    set -e
    stop_client
}

log_a="${report_dir}/space-taller-live-a.log"
log_b="${report_dir}/space-taller-live-b.log"
log_c="${report_dir}/space-taller-live-c.log"
log_d="${report_dir}/space-taller-live-d.log"
status_a=skipped; status_b=skipped; status_c=skipped; status_d=skipped

if [[ "${stages}" == *A* ]]; then
    echo "==> stage A: a generation 1 world saved by slice 1, on the old 384 m dimension" >&2
    rm -rf "${run_dir}/${world_a}" "${run_dir}/crash-reports"
    cp -r "${fixture}" "${run_dir}/${world_a}"
    install_old_dimension "${world_a}"
    server_port="$(free_port)"
    write_properties "${world_a}" "${server_port}"
    run_server drive_a "${log_a}"
    status_a="${last_status}"
    sha256sum "${run_dir}/${world_a}/voidcraft/space-objects.dat" > "${report_dir}/space-taller-live.a-after.sha"
fi

if [[ "${stages}" == *B* ]]; then
    echo "==> stage B: the same world on the new 1,024 m dimension" >&2
    rm -rf "${run_dir}/${world_a}/datapacks/h415-old"
    server_port="$(free_port)"
    write_properties "${world_a}" "${server_port}"
    run_server drive_b "${log_b}"
    status_b="${last_status}"
    sha256sum "${run_dir}/${world_a}/voidcraft/space-objects.dat" > "${report_dir}/space-taller-live.b-after.sha"
fi

if [[ "${stages}" == *C* ]]; then
    echo "==> stage C: a fresh generation 2 world, two operator objects at y 500 and y -300" >&2
    rm -rf "${run_dir}/${world_c}"
    mkdir -p "${run_dir}/${world_c}/voidcraft"
    cat > "${run_dir}/${world_c}/voidcraft/space-content.json" <<JSON
{"schema": 1,
 "curated": [
   {"id": "test:high_rock", "type": "voidcraft:rock", "at": [${high_x}, ${high_y}, ${high_z}], "radius_m": ${high_r}},
   {"id": "test:low_rock", "type": "voidcraft:rock", "at": [${low_x}, ${low_y}, ${low_z}], "radius_m": ${low_r}}]}
JSON
    server_port="$(free_port)"
    write_properties "${world_c}" "${server_port}"
    run_server drive_c "${log_c}"
    status_c="${last_status}"
fi

if [[ "${stages}" == *D* ]]; then
    echo "==> stage D: a fresh generation 2 world on the old 384 m dimension" >&2
    rm -rf "${run_dir}/${world_d}"
    mkdir -p "${run_dir}/${world_d}/voidcraft"
    install_old_dimension "${world_d}"
    server_port="$(free_port)"
    write_properties "${world_d}" "${server_port}"
    run_server drive_d "${log_d}"
    status_d="${last_status}"
fi

printf 'STAGES=%s\nSTATUS_A=%s\nSTATUS_B=%s\nSTATUS_C=%s\nSTATUS_D=%s\n' "${stages}" "${status_a}" "${status_b}" \
    "${status_c}" "${status_d}" >> "${summary_file}"

echo "==> judging the evidence" >&2
set +e
python3 -I - "${report_dir}" "${stages}" "${status_a}" "${status_b}" "${status_c}" "${status_d}" <<'PY'
import re, sys

report, stages, st_a, st_b, st_c, st_d = sys.argv[1:7]
results = []
PREFIX = re.compile(r"^\[[^\]]*\] \[[^\]]*\](?::| \([^)]*\)) ?")


def read(name):
    try:
        return open("%s/space-taller-live-%s.log" % (report, name), encoding="utf-8", errors="replace").read()
    except OSError:
        return ""


def check(description, passed, detail=""):
    results.append(bool(passed))
    line = ("PASS " if passed else "FAIL ") + description + ((" -- " + str(detail)[:300]) if detail else "")
    print(line)
    with open("%s/space-taller-live-judgement.txt" % report, "a") as out:
        out.write(line.rstrip() + "\n")


def block(log, label):
    lines, inside = [], False
    for line in log.splitlines():
        if "TALLER-BEGIN-" + label in line:
            lines, inside = [], True
        elif "TALLER-END-" + label in line:
            inside = False
        elif inside:
            lines.append(PREFIX.sub("", line).rstrip())
    return "\n".join(lines)


def verify(log, name):
    m = re.search(r"expected=(\d+) present=(\d+) missing=(\d+) unloaded=(\d+) realized=(\w+) modified=(\w+)",
                  block(log, "verify_" + name))
    return m.groups() if m else None


def whole(group):
    return group is not None and int(group[0]) > 0 and group[0] == group[1] and group[2] == "0" and group[3] == "0" \
        and group[4] == "true"


def errors(log):
    return [l for l in log.splitlines() if "/ERROR]" in l and "No data fixer registered for valkyrienskies" not in l
            and "No key layers in MapLike" not in l]


open("%s/space-taller-live-judgement.txt" % report, "w").close()
a, b, c, d = read("a"), read("b"), read("c"), read("d")
OLD = "dimension y=-64..319"
NEW = "dimension y=-384..639"
objects = [("station", 9016), ("rock", None), ("wreck", None)]

if "A" in stages:
    check("A: the server exited cleanly", st_a == "0", st_a)
    check("A: the saved world is generation 1 and runs on the old 384 m dimension, and its band fits",
          "Voidcraft space band: generation=1 y=-64..319 (384 m) %s fits=true" % OLD in a)
    for name, _ in objects:
        check("A: the %s was built and verified in full in the old dimension" % name, whole(verify(a, name)),
              verify(a, name))
    check("A: no error was logged", not errors(a), "; ".join(errors(a)[:2]))

if "B" in stages:
    check("B: the server exited cleanly", st_b == "0", st_b)
    check("B: the world stays generation 1, its band fits the new 1,024 m dimension",
          "Voidcraft space band: generation=1 y=-64..319 (384 m) %s fits=true" % NEW in b)
    check("B: it was not re-pinned", "pinned this world to placement generation" not in b)
    for name, _ in objects:
        before, after = verify(a, name), verify(b, name)
        check("B: the %s holds exactly the blocks it did, none missing" % name,
              whole(after) and before is not None and before[:2] == after[:2], "%s then %s" % (before, after))
        key = {"station": "cradle_station", "rock": "first_rock", "wreck": "cradle_wreck"}[name]
        check("B: the %s was verified from the save, not built again (RESTORED_FROM_SAVE)" % name,
              re.search(r"voidcraft:%s \S+->\S+ RESTORED_FROM_SAVE" % key, b) is not None)
    last = block(b, "activity_end")
    placed = re.search(r"space placer:.* placed=(\d+)", last)
    check("B: the restart wrote no block at all", placed is not None and placed.group(1) == "0", last[:200])
    sha_a = open("%s/space-taller-live.a-after.sha" % report).read().split()[0]
    sha_b = open("%s/space-taller-live.b-after.sha" % report).read().split()[0]
    check("B: space-objects.dat is byte for byte what stage A left", sha_a == sha_b, "%s | %s" % (sha_a[:16], sha_b[:16]))
    check("B: no error was logged", not errors(b), "; ".join(errors(b)[:2]))

if "C" in stages:
    check("C: the server exited cleanly", st_c == "0", st_c)
    check("C: a fresh world is generation 2 and its band fits",
          "Voidcraft space band: generation=2 y=-384..639 (1024 m) %s fits=true" % NEW in c)
    check("C: both operator objects were admitted", "test:high_rock" in block(c, "inspect_high"),
          block(c, "inspect_high")[:200])
    for name, y in (("high", 500), ("low", -300)):
        check("C: the rock at y %d, outside generation 1's band, was built and verified in full" % y,
              whole(verify(c, name)), verify(c, name))
        check("C: its centre block at y %d is not air" % y, "Test passed" in block(c, name + "_centre"),
              block(c, name + "_centre"))
    check("C: no error was logged", not errors(c), "; ".join(errors(c)[:2]))

if "D" in stages:
    check("D: the server exited cleanly", st_d == "0", st_d)
    check("D: a generation 2 world on the 384 m dimension says its band does not fit, as an error",
          re.search(r"/ERROR\].*Voidcraft space band: generation=2 y=-384\.\.639 \(1024 m\) %s fits=false" % re.escape(OLD), d)
          is not None)
    check("D: the station is deferred with BAND_NOT_IN_DIMENSION",
          "voidcraft:cradle_station station DEFERRED BAND_NOT_IN_DIMENSION" in d)
    check("D: the deferral is warned about", re.search(r"/WARN\].*Voidcraft space deferred voidcraft:cradle_station: "
                                                     r"BAND_NOT_IN_DIMENSION", d) is not None)
    check("D: nothing of the station was built", "realization has not begun" in block(d, "verify_station"),
          block(d, "verify_station"))
    check("D: its centre cell is still air", "Test passed" in block(d, "station_centre"), block(d, "station_centre"))
    check("D: the cause is counted", re.search(r"BAND_NOT_IN_DIMENSION=[1-9]", block(d, "activity_end")) is not None)

failed = results.count(False)
line = ("PASS" if not failed else "FAIL") + ": %d of %d assertions" % (len(results) - failed, len(results))
print(line)
with open("%s/space-taller-live-judgement.txt" % report, "a") as out:
    out.write(line + "\n")
sys.exit(1 if failed else 0)
PY
judged="$?"
set -e
exit "${judged}"
