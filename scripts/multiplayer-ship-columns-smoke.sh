#!/usr/bin/env bash
#
# Live check that EVERY client of a multiplayer game draws every spawned ship whole, with TWO real development clients
# under Xvfb. It replays the 2026-10-31 report: a player hosted from their own game (a singleplayer world opened to LAN,
# the guest joined through a tunnel), the guest spawned an Endeavour and each of them a USS Strake, and the host saw
# chunk-sized pieces of most ships missing while the guest saw them whole (docs/multiplayer-ship-sync.md).
#
# Temporary witnesses are copied in for the run and removed afterwards (verification/multiplayer-ship-columns/):
#   ShipColumnsServerWitness / ShipColumnsClientWitness  the same census of every ship once a second, from the server's
#       level and from each client's own: active chunk columns (what Valkyrien Skies' renderer draws), solid blocks and
#       their digest, solid columns that are not active ("hidden"), the shipyard and world boxes. The client one also
#       turns to a given world point and saves its own framebuffer on request.
#   ShipColumnsCreateWitnessMixin  every ship create VS's server sends, to whom, with the active columns it carried.
#   ShipColumnsDeltaWitnessMixin   every per-tick ship-data delta pass that sent anything: the players it iterated, in
#       order, and per player each ship encoded (VS id, delta bytes, which encoder) and the buffer's total.
# scripts/multiplayer-ship-columns-judge.py compares them and prints PASS/FAIL per assertion.
#
# Usage: scripts/multiplayer-ship-columns-smoke.sh
#   SHIP_COLUMNS_HOST         integrated (default: client A opens its own world and publishes it to LAN, as the report's
#                             host did) or dedicated
#   SHIP_COLUMNS_CRASH       1 runs the #643 two-client hull mutation and reconnect scenario
#   SHIP_COLUMNS_TAG          a name for this run's reports (default "run")
#   SHIP_COLUMNS_WITHOUT_FIX  1 takes ADR-0146's mixin out for this run, for the before half of a before-and-after (it is
#                             put back on exit)
#   SHIP_COLUMNS_DISPLAY_A / _B  X displays (default :91 and :90)
# Reports go to build/reports/runtime/ship-columns-<tag>/, screenshots to its screenshots/ directory.
# Exit: 0 only when the judge passes every assertion.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

tag="${SHIP_COLUMNS_TAG:-run}"
report_dir="build/reports/runtime/ship-columns-${tag}"
run_dir="run"
world="voidcraft-ship-columns"
display_a="${SHIP_COLUMNS_DISPLAY_A:-:91}"
display_b="${SHIP_COLUMNS_DISPLAY_B:-:90}"
host="${SHIP_COLUMNS_HOST:-integrated}"
case "${host}" in dedicated|integrated) ;; *) echo "SHIP_COLUMNS_HOST must be dedicated or integrated" >&2; exit 2 ;; esac
evidence="verification/multiplayer-ship-columns"
adapter_vs="modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs"
adapter_vs_client="modules/voidcraft-adapter-vs-client/src/main/java/dev/voidcraft/adapter/vs/client"
host_witness_dst="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/ShipSyncHostWitness.java"
census_dst="${adapter_vs}/ShipColumnsCensus.java"
server_witness_dst="${adapter_vs}/ShipColumnsServerWitness.java"
client_witness_dst="${adapter_vs_client}/ShipColumnsClientWitness.java"
create_mixin_dst="${adapter_vs}/mixin/ShipColumnsCreateWitnessMixin.java"
delta_mixin_dst="${adapter_vs}/mixin/ShipColumnsDeltaWitnessMixin.java"
server_mixins="modules/voidcraft-bootstrap/src/main/resources/voidcraft.mixins.json"
server_bootstrap="modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
fix_mixin="VsShipDeltaFanOutMixin"
name_a="ColumnsHost"
name_b="ColumnsGuest"

mkdir -p "${report_dir}/screenshots" "${run_dir}"
printf 'eula=true\n' > "${run_dir}/eula.txt"
summary_file="${report_dir}/processes.txt"
: > "${summary_file}"
server_log="${report_dir}/server.log"
client_log_a="${report_dir}/client-a.log"
client_log_b="${report_dir}/client-b.log"
: > "${server_log}"; : > "${client_log_a}"; : > "${client_log_b}"
cp "${server_bootstrap}" "${report_dir}/VoidcraftBootstrap.java.before"
cp "${client_bootstrap}" "${report_dir}/VoidcraftClientBootstrap.java.before"
cp "${server_mixins}" "${report_dir}/voidcraft.mixins.json.before"

installed=0
restore() {
    set +e
    local who group xvfb
    for who in a b; do
        group="$(grep -E "^CLIENT_GROUP_${who}=" "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
        xvfb="$(grep -E "^XVFB_PID_${who}=" "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
        [ -n "${group}" ] && kill -TERM "-${group}" 2>/dev/null
        [ -n "${xvfb}" ] && kill "${xvfb}" 2>/dev/null
    done
    if [ "${installed}" = 1 ]; then
        rm -f "${census_dst}" "${server_witness_dst}" "${client_witness_dst}" "${create_mixin_dst}" "${delta_mixin_dst}" \
            "${host_witness_dst}"
        # Byte for byte what was there before the run.
        cp "${report_dir}/VoidcraftBootstrap.java.before" "${server_bootstrap}"
        cp "${report_dir}/VoidcraftClientBootstrap.java.before" "${client_bootstrap}"
        cp "${report_dir}/voidcraft.mixins.json.before" "${server_mixins}"
    fi
}
trap restore EXIT

for path in "${census_dst}" "${server_witness_dst}" "${client_witness_dst}" "${create_mixin_dst}" "${delta_mixin_dst}" \
        "${host_witness_dst}"; do
    if [ -e "${path}" ]; then
        echo "FAIL: a witness harness is still installed (${path}); restore it first" >&2
        exit 2
    fi
done
cp "${evidence}/ShipColumnsCensus.java.txt" "${census_dst}"
cp "${evidence}/ShipColumnsServerWitness.java.txt" "${server_witness_dst}"
cp "${evidence}/ShipColumnsClientWitness.java.txt" "${client_witness_dst}"
cp "${evidence}/ShipColumnsCreateWitnessMixin.java.txt" "${create_mixin_dst}"
cp "${evidence}/ShipColumnsDeltaWitnessMixin.java.txt" "${delta_mixin_dst}"
installed=1
python3 -I - "${server_bootstrap}" "${client_bootstrap}" "${server_mixins}" "${host}" "${SHIP_COLUMNS_WITHOUT_FIX:-0}" \
        "${fix_mixin}" <<'PY'
import json, sys
server_bootstrap, client_bootstrap, mixins, host, without_fix, fix = sys.argv[1:7]
client_lines = ["dev.voidcraft.adapter.vs.client.ShipColumnsClientWitness.register();"]
if host == "integrated":
    client_lines.append("ShipSyncHostWitness.register();")
for path, needle, lines in (
        (server_bootstrap, "public void onInitialize() {", ["dev.voidcraft.adapter.vs.ShipColumnsServerWitness.register();"]),
        (client_bootstrap, "public void onInitializeClient() {", client_lines)):
    text = open(path, encoding="utf-8").read()
    if text.count(needle) != 1:
        raise SystemExit("initializer signature was not unique in " + path)
    open(path, "w", encoding="utf-8").write(
        text.replace(needle, needle + "".join("\n        " + line for line in lines), 1))
config = json.load(open(mixins, encoding="utf-8"))
if without_fix == "1":
    if fix not in config["mixins"]:
        raise SystemExit("SHIP_COLUMNS_WITHOUT_FIX: %s is not in %s" % (fix, mixins))
    config["mixins"].remove(fix)
config["mixins"] += ["ShipColumnsCreateWitnessMixin", "ShipColumnsDeltaWitnessMixin"]
open(mixins, "w", encoding="utf-8").write(json.dumps(config, indent=2) + "\n")
PY
[ "${SHIP_COLUMNS_WITHOUT_FIX:-0}" = 1 ] && echo "WITHOUT_FIX=1" >> "${summary_file}"
grep -q "\"${fix_mixin}\"" "${server_mixins}" && echo "FIX_INSTALLED=1" >> "${summary_file}" || echo "FIX_INSTALLED=0" >> "${summary_file}"
if [ "${host}" = integrated ]; then
    cp "verification/multiplayer-ship-sync/ShipSyncHostWitness.java.txt" "${host_witness_dst}"
fi

# Compile once with the witnesses in, so the Gradle runs below find everything up to date.
./gradlew classes clientClasses --no-daemon --console=plain -q

free_port() {
    python3 -I -c 'import socket
s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1]); s.close()'
}
port="$(free_port)"
cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${world}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=12
simulation-distance=8
max-players=4
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
spawn-protection=0
server-ip=127.0.0.1
server-port=${port}
PROPERTIES
rm -rf "${run_dir:?}/${world}"

wait_for() {
    # wait_for <file> <pattern> <seconds> [offset-lines]
    local file="$1" pattern="$2" timeout_seconds="$3" offset="${4:-0}" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if tail -n "+$((offset + 1))" "${file}" | grep -qE -- "${pattern}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    echo "WAIT-TIMEOUT ${pattern}" >> "${summary_file}"
    return 1
}

host_commands="${run_dir}/ship-columns-a/ship-sync-host-commands.txt"
if [ "${host}" = integrated ]; then
    # A fresh flat world for the host to open, made by the dedicated server and stopped as soon as it is up.
    worldgen_log="${report_dir}/worldgen.log"
    : > "${worldgen_log}"
    (until grep -q 'For help, type' "${worldgen_log}"; do sleep 2; done; echo "stop") \
        | ./gradlew runServer --no-daemon --console=plain >> "${worldgen_log}" 2>&1 || true
    [ -f "${run_dir}/${world}/level.dat" ] || { echo "FAIL: the host's world was not generated" >&2; exit 2; }
    mkdir -p "${run_dir}/ship-columns-a/saves"
    rm -rf "${run_dir:?}/ship-columns-a/saves/${world}"
    cp -r "${run_dir}/${world}" "${run_dir}/ship-columns-a/saves/${world}"
    printf '%s\n' "${port}" > "${run_dir}/ship-columns-a/ship-sync-host-port.txt"
    : > "${host_commands}"
    # In this mode the server's lines are written into the host client's log.
    server_log="${client_log_a}"
fi
for who in a b; do
    mkdir -p "${run_dir}/ship-columns-${who}"
    rm -rf "${run_dir:?}/ship-columns-${who}/screenshots"
    : > "${run_dir}/ship-columns-${who}/shipcols-shot.txt"
    if [ "${SHIP_COLUMNS_CRASH:-0}" = 1 ]; then
        printf '%s\n' 'onboardAccessibility:false' 'pauseOnLostFocus:false' 'renderDistance:8' 'tutorialStep:none' \
            'skipMultiplayerWarning:true' 'joinedFirstServer:true' > "${run_dir}/ship-columns-${who}/options.txt"
    fi
done

client_log_of() { if [ "$1" = a ]; then echo "${client_log_a}"; else echo "${client_log_b}"; fi; }
display_of() { if [ "$1" = a ]; then echo "${display_a}"; else echo "${display_b}"; fi; }
name_of() { if [ "$1" = a ]; then echo "${name_a}"; else echo "${name_b}"; fi; }

start_client() {
    local who="$1" display dir log name offset
    display="$(display_of "${who}")"; log="$(client_log_of "${who}")"; name="$(name_of "${who}")"
    dir="${run_dir}/ship-columns-${who}"
    offset="$(wc -l < "${server_log}")"
    local join="--quickPlayMultiplayer 127.0.0.1:${port}" joined="${name} joined the game"
    if [ "${host}" = integrated ] && [ "${who}" = a ]; then
        join="--quickPlaySingleplayer ${world}"
        joined="SHIPSYNC-HOST published port=${port} ok=true"
    fi
    Xvfb "${display}" -screen 0 1280x720x24 -nolisten tcp > "${report_dir}/xvfb-${who}.log" 2>&1 &
    local xvfb_pid=$!
    sleep 2
    echo "CLIENT-START ${who} $(date +%s)" >> "${log}"
    local client_offset
    client_offset="$(wc -l < "${log}")"
    # The flag reaches the client's JVM, and with it the integrated server a host runs (gradle/runtime-checks.gradle).
    DISPLAY="${display}" setsid ./gradlew runClient --no-daemon --console=plain -Dvoidcraft.devCommands=true \
        --args="--gameDir ${repository_root}/${dir} --width 1280 --height 720 --username ${name} ${join}" \
        >> "${log}" 2>&1 < /dev/null &
    local pid=$!
    sleep 1
    printf 'CLIENT_GROUP_%s=%s\nXVFB_PID_%s=%s\n' "${who}" "$(ps -o pgid= -p "${pid}" | tr -d ' ')" "${who}" "${xvfb_pid}" \
        >> "${summary_file}"
    wait_for "${server_log}" "${joined}" 600 "${offset}" || return 1
    wait_for "${log}" "Loaded [0-9]+ advancements|SHIPCOLS-CLIENT t=" 300 "${client_offset}"
}

stop_client() {
    local who="$1" group xvfb
    group="$(grep -E "^CLIENT_GROUP_${who}=" "${summary_file}" | tail -1 | cut -d= -f2-)"
    xvfb="$(grep -E "^XVFB_PID_${who}=" "${summary_file}" | tail -1 | cut -d= -f2-)"
    [ -n "${group}" ] && kill -TERM "-${group}" 2>/dev/null || true
    [ -n "${xvfb}" ] && kill "${xvfb}" 2>/dev/null || true
    sleep 5
}

host_sequence=0
send() {
    if [ "${host}" = dedicated ]; then
        echo "$1"
    else
        host_sequence=$((host_sequence + 1))
        printf '%s %s\n' "${host_sequence}" "$1" >> "${host_commands}"
    fi
}
finish_server() { if [ "${host}" = dedicated ]; then echo "stop"; else send "!quit"; fi; }
mark() { send "say SHIPCOLS-$1"; sleep 2; }

spawn_as() {
    # spawn_as <player> <hull> <Name in the stands line> <x>: both players are put on fresh ground at x first, so the
    # survey's arena is beside them and the hull is built within their ship load distance, as in the report (the
    # Strakes were assembled about 45 m from the players).
    local offset
    send "tp ${name_a} $4 -59 0"
    send "tp ${name_b} $(( $4 + 2 )) -59 0"
    # The arena survey refuses candidates whose chunks are not loaded and moves out to its next ring (24, 96, 320 m);
    # at 320 m the hull is beyond VS's 128 m load distance and is created whole later, which exercises nothing.
    sleep 25
    offset="$(wc -l < "${server_log}")"
    send "execute as $1 at @s run voidcraftdev ship spawn $2"
    wait_for "${server_log}" "step stands: the $3 is yours" 180 "${offset}" || true
}

shot_sequence=0
photograph() {
    # photograph <VS ship id> <label>: both players to one vantage point off the ship (from the server's census), and
    # each client saves its own frame of her.
    local id="$1" label="$2" line vantage
    line="$(grep -E "SHIPCOLS-SERVER t=[0-9]+ ship=${id} " "${server_log}" | tail -1 || true)"
    [ -n "${line}" ] || { echo "NO-SERVER-CENSUS ${id}" >> "${summary_file}"; return 0; }
    vantage="$(python3 -I -c '
import re, sys
box = re.search(r"worldBox=([-0-9.,]+)\.\.([-0-9.,]+)", sys.argv[1])
lo = [float(v) for v in box.group(1).split(",")]; hi = [float(v) for v in box.group(2).split(",")]
c = [(a + b) / 2 for a, b in zip(lo, hi)]
dx, dz = hi[0] - lo[0], hi[2] - lo[2]
reach = max(dx, dz) * 0.6 + 12
# Stand off the long side, raised, so the whole hull is in one frame, well inside the 128 m ship load distance.
if dx >= dz:
    p = (c[0] + reach * 0.35, hi[1] + 22, c[2] - reach)
else:
    p = (c[0] - reach, hi[1] + 22, c[2] + reach * 0.35)
print("%.1f %.1f %.1f %.1f %.1f %.1f" % (p + tuple(c)))
' "${line}")"
    read -r px py pz cx cy cz <<< "${vantage}"
    # Three blocks apart, so neither camera is inside the other player.
    send "tp ${name_a} ${px} ${py} ${pz}"
    send "tp ${name_b} ${px} ${py} $(python3 -I -c "print(${pz} + 3)")"
    sleep 6
    shot_sequence=$((shot_sequence + 1))
    local who
    for who in a b; do
        printf '%s %s %s %s %s\n' "${shot_sequence}" "${label}" "${cx}" "${cy}" "${cz}" \
            >> "${run_dir}/ship-columns-${who}/shipcols-shot.txt"
    done
    wait_for "${client_log_a}" "SHIPCOLS-SHOT label=${label} " 60 || true
    wait_for "${client_log_b}" "SHIPCOLS-SHOT label=${label} " 60 || true
}

drive() {
    if [ "${host}" = dedicated ]; then
        wait_for "${server_log}" 'For help, type' 600 || { finish_server; return 0; }
    fi
    start_client a || { finish_server; return 0; }
    send "gamerule doDaylightCycle false"
    send "time set 1000"
    send "gamemode creative ${name_a}"
    start_client b || { finish_server; return 0; }
    send "gamemode creative ${name_b}"
    send "tp ${name_b} ${name_a}"
    sleep 10
    if [ "${SHIP_COLUMNS_CRASH:-0}" = 1 ]; then
        source verification/progressive-collisions/multiplayer.sh
        collision_run
        finish_server
        return
    fi
    mark "PHASE spawn"
    # As in the report: the guest spawns an Endeavour, then each of them a USS Strake, beside both players. Each ship is
    # checked and photographed while both players are still beside her, before they move on: a player who leaves a
    # ship's range (Valkyrien Skies' 196 m unload distance) and comes back is sent her whole in a fresh create, which
    # is exactly how the defect hides in play.
    local who hull name x id
    for spec in "${name_b} endeavour Endeavour 0" "${name_a} strake Strake 400" "${name_b} strake Strake 800"; do
        read -r who hull name x <<< "${spec}"
        spawn_as "${who}" "${hull}" "${name}" "${x}"
        sleep 15
        id="$(grep -oE 'Voidcraft developer test ship assembled: Valkyrien Skies ship [0-9]+' "${server_log}" \
            | tail -1 | grep -oE '[0-9]+$')"
        mark "CHECK ship${id}"
        sleep 3
        photograph "${id}" "ship${id}"
    done
    mark "PHASE end"
    send "voidcraftdev ship despawn all"
    sleep 4
    finish_server
}

set +e
if [ "${host}" = dedicated ]; then
    drive | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true 2>&1 \
        | tee -a "${server_log}" > /dev/null
    server_status="${PIPESTATUS[1]}"
else
    drive
    wait_for "${client_log_a}" "All dimensions are saved" 120 || true
    if grep -q "All dimensions are saved" "${client_log_a}" && ! grep -qE "Exception in server tick loop|crash report" \
            "${client_log_a}"; then
        server_status=0
    else
        server_status=1
    fi
fi
set -e
stop_client a
stop_client b
echo "SERVER_STATUS=${server_status}" >> "${summary_file}"
if [ "${host}" = integrated ]; then
    cp "${client_log_a}" "${report_dir}/server.log"
fi
for who in a b; do
    cp "${run_dir}/ship-columns-${who}/screenshots/"shipcols-*.png "${report_dir}/screenshots/" 2>/dev/null || true
done

judge=scripts/multiplayer-ship-columns-judge.py
if [ "${SHIP_COLUMNS_CRASH:-0}" = 1 ]; then
    judge=verification/progressive-collisions/multiplayer.py
fi
python3 -I "${judge}" "${report_dir}" "${name_a}" "${name_b}" | tee "${report_dir}/judge.txt"
exit "${PIPESTATUS[0]}"
