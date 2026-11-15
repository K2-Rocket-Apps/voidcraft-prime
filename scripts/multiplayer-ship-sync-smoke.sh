#!/usr/bin/env bash
#
# Live check of Valkyrien Skies ship synchronization between a dedicated server and TWO real development clients
# under Xvfb, replaying the 2026-10-30 two-player playtest that ended with the remote client logging
# "Received ship create packet for already loaded ship?!", "Removing ship id:N failed because it couldn't be found"
# and hundreds of "Received ship data delta for ship with unknown ID!" (docs/multiplayer-ship-sync.md).
#
# Two temporary witnesses are copied in for the run and removed afterwards (verification/multiplayer-ship-sync/):
# the server one logs, once a second and for every player, which ships Valkyrien Skies believes that player's client
# holds and whether the key it keeps for the player belongs to the live player entity; the client one logs which ships
# the client's ship world actually holds. scripts/multiplayer-ship-sync-judge.py compares them and prints PASS/FAIL per
# assertion.
#
# Phases, in order (SHIP_SYNC_PHASES picks some):
#   spawn      A and B in voidcraft:space at the same spot, creative; an Endeavour and a Halcyon spawned beside A.
#   vacuum     B is put in survival without a suit, suffocates, respawns in the overworld (doImmediateRespawn) and is
#              teleported back to A: twice, as in the playtest.
#   kill       B is /kill-ed in space, respawns in the overworld, and is teleported back to A.
#   despawn    three Endeavours spawned in the overworld 600 m from everyone and despawned in one tick (no client ever
#              held them), then the Halcyon B does hold despawned.
#   travel     B goes to the overworld by /execute in ... tp (no death) and back.
#   reconnect  B's client is stopped and started again, then dies and is teleported back once more.
# Every phase ends with both clients' held sets compared against the server's tracked sets.
#
# Usage: scripts/multiplayer-ship-sync-smoke.sh
#   SHIP_SYNC_DISPLAY_A / SHIP_SYNC_DISPLAY_B   X displays (default :93 and :92)
#   SHIP_SYNC_PHASES                            default "spawn vacuum kill despawn travel reconnect"
#   SHIP_SYNC_TAG                               a name for this run's reports (default "run")
#   SHIP_SYNC_HOST                              dedicated (default) or integrated: client A opens a singleplayer world,
#                                               publishes it to LAN and is the server, as a player hosting from their
#                                               own game does; client B joins it
#   SHIP_SYNC_WITHOUT_FIX                       1 takes ADR-0145's two mixins out for this run, for the before half of
#                                               a before-and-after (they are put back on exit)
# Exit: 0 only when the judge passes every assertion.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

tag="${SHIP_SYNC_TAG:-run}"
report_dir="build/reports/runtime/ship-sync-${tag}"
run_dir="run"
world="voidcraft-ship-sync"
display_a="${SHIP_SYNC_DISPLAY_A:-:93}"
display_b="${SHIP_SYNC_DISPLAY_B:-:92}"
phases="${SHIP_SYNC_PHASES:-spawn vacuum kill despawn travel reconnect}"
host="${SHIP_SYNC_HOST:-dedicated}"
case "${host}" in dedicated|integrated) ;; *) echo "SHIP_SYNC_HOST must be dedicated or integrated" >&2; exit 2 ;; esac
host_witness_dst="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/ShipSyncHostWitness.java"
host_commands="run/ship-sync-a/ship-sync-host-commands.txt"
evidence="verification/multiplayer-ship-sync"
server_witness_dst="modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/ShipSyncServerWitness.java"
client_witness_dst="modules/voidcraft-adapter-vs-client/src/main/java/dev/voidcraft/adapter/vs/client/ShipSyncClientWitness.java"
send_mixin_dst="modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/mixin/ShipSyncSendWitnessMixin.java"
receive_mixin_dst="modules/voidcraft-adapter-vs-client/src/main/java/dev/voidcraft/adapter/vs/client/mixin/ShipSyncReceiveWitnessMixin.java"
server_mixins="modules/voidcraft-bootstrap/src/main/resources/voidcraft.mixins.json"
client_mixins="modules/voidcraft-bootstrap/src/main/resources/voidcraft.vs.client.mixins.json"
server_bootstrap="modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
name_a="ShipSyncA"
name_b="ShipSyncB"
sx=150000; sy=128; sz=3000

mkdir -p "${report_dir}" "${run_dir}"
printf 'eula=true\n' > "${run_dir}/eula.txt"
summary_file="${report_dir}/processes.txt"
: > "${summary_file}"
server_log="${report_dir}/server.log"
client_log_a="${report_dir}/client-a.log"
client_log_b="${report_dir}/client-b.log"
: > "${server_log}"; : > "${client_log_a}"; : > "${client_log_b}"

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
        rm -f "${server_witness_dst}" "${client_witness_dst}" "${send_mixin_dst}" "${receive_mixin_dst}" "${host_witness_dst}"
        sed -i '/^        ShipSyncHostWitness\.register();$/d' "${client_bootstrap}"
        # Byte for byte what was there before the run: the witness entries, and the fix's when it was taken out.
        cp "${report_dir}/voidcraft.mixins.json.before" "${server_mixins}"
        cp "${report_dir}/voidcraft.vs.client.mixins.json.before" "${client_mixins}"
        sed -i '/^        dev\.voidcraft\.adapter\.vs\.ShipSyncServerWitness\.register();$/d' "${server_bootstrap}"
        sed -i '/^        dev\.voidcraft\.adapter\.vs\.client\.ShipSyncClientWitness\.register();$/d' "${client_bootstrap}"
    fi
}
trap restore EXIT

if [ -e "${server_witness_dst}" ] || [ -e "${client_witness_dst}" ] || [ -e "${host_witness_dst}" ] || grep -q ShipSyncSendWitnessMixin "${server_mixins}" \
        || grep -q ShipSyncReceiveWitnessMixin "${client_mixins}" || grep -q 'Witness\.register()' "${client_bootstrap}" \
        || grep -q 'ShipSyncServerWitness' "${server_bootstrap}"; then
    echo "FAIL: a witness harness is still installed; restore it first" >&2
    exit 2
fi
cp "${server_mixins}" "${report_dir}/voidcraft.mixins.json.before"
cp "${client_mixins}" "${report_dir}/voidcraft.vs.client.mixins.json.before"
cp "${evidence}/ShipSyncServerWitness.java.txt" "${server_witness_dst}"
cp "${evidence}/ShipSyncClientWitness.java.txt" "${client_witness_dst}"
cp "${evidence}/ShipSyncSendWitnessMixin.java.txt" "${send_mixin_dst}"
cp "${evidence}/ShipSyncReceiveWitnessMixin.java.txt" "${receive_mixin_dst}"
installed=1
python3 -I - "${server_bootstrap}" "${client_bootstrap}" "${server_mixins}" "${client_mixins}" <<'PY'
import sys
for path, needle, line in (
        (sys.argv[1], "public void onInitialize() {", "dev.voidcraft.adapter.vs.ShipSyncServerWitness.register();"),
        (sys.argv[2], "public void onInitializeClient() {", "dev.voidcraft.adapter.vs.client.ShipSyncClientWitness.register();")):
    text = open(path, encoding="utf-8").read()
    if text.count(needle) != 1:
        raise SystemExit("initializer signature was not unique in " + path)
    open(path, "w", encoding="utf-8").write(text.replace(needle, needle + "\n        " + line, 1))
import json
for path, key, name in ((sys.argv[3], "mixins", "ShipSyncSendWitnessMixin"),
                        (sys.argv[4], "client", "ShipSyncReceiveWitnessMixin")):
    text = open(path, encoding="utf-8").read()
    entries = json.loads(text)[key]
    anchor = '"%s"' % entries[-1]
    if text.count(anchor) != 1:
        raise SystemExit("cannot place the witness mixin in " + path)
    open(path, "w", encoding="utf-8").write(text.replace(anchor, anchor + ',\n    "%s"' % name, 1))
PY
if [ "${SHIP_SYNC_WITHOUT_FIX:-0}" = 1 ]; then
    # The before half of a before-and-after: ADR-0145's two mixins out for this run only (put back on exit).
    python3 -I - "${server_mixins}" "${client_mixins}" <<'PY'
import json, sys
for path, key, names in ((sys.argv[1], "mixins", ["MinecraftPlayerIdentityMixin", "ServerPlayerVsIdentityMixin"]),):
    config = json.load(open(path, encoding="utf-8"))
    missing = [name for name in names if name not in config[key]]
    if missing:
        raise SystemExit("SHIP_SYNC_WITHOUT_FIX: not in %s: %s" % (path, missing))
    config[key] = [entry for entry in config[key] if entry not in names]
    open(path, "w", encoding="utf-8").write(json.dumps(config, indent=2) + "\n")
PY
    echo "WITHOUT_FIX=1" >> "${summary_file}"
fi

if [ "${host}" = integrated ]; then
    cp "${evidence}/ShipSyncHostWitness.java.txt" "${host_witness_dst}"
    python3 -I - "${client_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
text = open(path, encoding="utf-8").read()
needle = "public void onInitializeClient() {"
open(path, "w", encoding="utf-8").write(text.replace(needle, needle + "\n        ShipSyncHostWitness.register();", 1))
PY
fi

# Compile once with the witnesses in, so the three Gradle runs below find everything up to date.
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
view-distance=10
simulation-distance=6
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

if [ "${host}" = integrated ]; then
    # A fresh flat world for the host to open, made by the dedicated server with the same properties and stopped as
    # soon as it is up.
    worldgen_log="${report_dir}/worldgen.log"
    : > "${worldgen_log}"
    (until grep -q 'For help, type' "${worldgen_log}"; do sleep 2; done; echo "stop") \
        | ./gradlew runServer --no-daemon --console=plain >> "${worldgen_log}" 2>&1 || true
    [ -f "${run_dir}/${world}/level.dat" ] || { echo "FAIL: the host's world was not generated" >&2; exit 2; }
    mkdir -p "${run_dir}/ship-sync-a/saves"
    rm -rf "${run_dir:?}/ship-sync-a/saves/${world}"
    cp -r "${run_dir}/${world}" "${run_dir}/ship-sync-a/saves/${world}"
    printf '%s\n' "${port}" > "${run_dir}/ship-sync-a/ship-sync-host-port.txt"
    : > "${host_commands}"
    # In this mode the server's lines are written into the host client's log.
    server_log="${client_log_a}"
fi

client_log_of() { if [ "$1" = a ]; then echo "${client_log_a}"; else echo "${client_log_b}"; fi; }
display_of() { if [ "$1" = a ]; then echo "${display_a}"; else echo "${display_b}"; fi; }
name_of() { if [ "$1" = a ]; then echo "${name_a}"; else echo "${name_b}"; fi; }

start_client() {
    local who="$1" display dir log name offset
    display="$(display_of "${who}")"; log="$(client_log_of "${who}")"; name="$(name_of "${who}")"
    dir="${run_dir}/ship-sync-${who}"
    mkdir -p "${dir}"
    offset="$(wc -l < "${server_log}")"
    local join="--quickPlayMultiplayer 127.0.0.1:${port}" joined="${name} joined the game"
    if [ "${host}" = integrated ] && [ "${who}" = a ]; then
        join="--quickPlaySingleplayer ${world}"
        joined="SHIPSYNC-HOST published port=${port} ok=true"
    fi
    Xvfb "${display}" -screen 0 854x480x24 -nolisten tcp > "${report_dir}/xvfb-${who}.log" 2>&1 &
    local xvfb_pid=$!
    sleep 2
    echo "CLIENT-START ${who} $(date +%s)" >> "${log}"
    local client_offset
    client_offset="$(wc -l < "${log}")"
    # The flag reaches the client's JVM, and with it the integrated server a host runs (gradle/runtime-checks.gradle).
    DISPLAY="${display}" setsid ./gradlew runClient --no-daemon --console=plain -Dvoidcraft.devCommands=true \
        --args="--gameDir ${repository_root}/${dir} --width 854 --height 480 --username ${name} ${join}" \
        >> "${log}" 2>&1 < /dev/null &
    local pid=$!
    sleep 1
    printf 'CLIENT_GROUP_%s=%s\nXVFB_PID_%s=%s\n' "${who}" "$(ps -o pgid= -p "${pid}" | tr -d ' ')" "${who}" "${xvfb_pid}" \
        >> "${summary_file}"
    wait_for "${server_log}" "${joined}" 600 "${offset}" || return 1
    # Joined is not yet in the world: a check is only meaningful once this client's witness has reported from it.
    wait_for "${log}" "SHIPSYNC-CLIENT t=[0-9]+ player=${name} " 300 "${client_offset}"
}

stop_client() {
    local who="$1" group xvfb
    group="$(grep -E "^CLIENT_GROUP_${who}=" "${summary_file}" | tail -1 | cut -d= -f2-)"
    xvfb="$(grep -E "^XVFB_PID_${who}=" "${summary_file}" | tail -1 | cut -d= -f2-)"
    [ -n "${group}" ] && kill -TERM "-${group}" 2>/dev/null || true
    [ -n "${xvfb}" ] && kill "${xvfb}" 2>/dev/null || true
    sleep 5
}

# One console line for the server: on the dedicated server's stdin, or run by the host witness on the integrated one.
host_sequence=0
send() {
    if [ "${host}" = dedicated ]; then
        echo "$1"
    else
        host_sequence=$((host_sequence + 1))
        printf '%s %s\n' "${host_sequence}" "$1" >> "${host_commands}"
    fi
}
finish_server() {
    if [ "${host}" = dedicated ]; then
        echo "stop"
    else
        send "!quit"
    fi
}

# A marker the judge splits the logs by: on the server console, and in each client's own log through chat.
mark() { send "say SHIPSYNC-PHASE $1"; sleep 1; }
# Let both witnesses report a few times, then mark the point the judge compares held against tracked.
settle() { sleep "${1:-8}"; send "say SHIPSYNC-CHECK $2"; sleep 3; }

in_space() { send "execute in voidcraft:space run tp $1 $2 $3 $4"; }

has_phase() { [[ " ${phases} " == *" $1 "* ]]; }

die_and_return() {
    # die_and_return <how> <label>
    local how="$1" label="$2"
    if [ "${how}" = vacuum ]; then
        send "gamemode survival ${name_b}"
        send "item replace entity ${name_b} armor.head with minecraft:air"
        wait_for "${server_log}" "death\.attack\.voidcraft\.vacuum|${name_b} suffocated|${name_b} died" 60 "$(wc -l < "${server_log}")" || true
    else
        send "kill ${name_b}"
    fi
    sleep 6
    send "gamemode creative ${name_b}"
    settle 6 "${label}-respawned"
    send "tp ${name_b} ${name_a}"
    settle 10 "${label}-returned"
}

drive() {
    if [ "${host}" = dedicated ]; then
        wait_for "${server_log}" 'For help, type' 600 || { finish_server; return 0; }
        start_client a || { finish_server; return 0; }
    else
        # Client A is the host: its singleplayer world, published to LAN by the host witness, is the server.
        start_client a || { finish_server; return 0; }
    fi
    send "gamerule doImmediateRespawn true"
    send "gamerule doDaylightCycle false"
    start_client b || { finish_server; return 0; }
    send "gamemode creative ${name_a}"; send "gamemode creative ${name_b}"

    if has_phase spawn; then
        mark spawn
        in_space "${name_a}" "${sx}.5" "${sy}" "${sz}.5"
        in_space "${name_b}" "$((sx + 2)).5" "${sy}" "${sz}.5"
        sleep 8
        send "execute as ${name_a} at @s run voidcraftdev ship spawn endeavour"
        wait_for "${server_log}" 'step stands: the Endeavour is yours' 120 "$(wc -l < "${server_log}")" || true
        send "execute as ${name_a} at @s run voidcraftdev ship spawn halcyon"
        wait_for "${server_log}" 'step stands: the Halcyon is yours' 120 "$(wc -l < "${server_log}")" || true
        settle 10 spawn
    fi
    if has_phase vacuum; then
        mark vacuum
        die_and_return vacuum vacuum1
        die_and_return vacuum vacuum2
    fi
    if has_phase kill; then
        mark kill
        die_and_return kill kill1
    fi
    if has_phase despawn; then
        mark despawn
        local i
        for i in 1 2 3; do
            send "execute in minecraft:overworld positioned $((600 + i * 60)) 90 600 run voidcraftdev ship spawn endeavour $((600 + i * 60)) 90 600"
            wait_for "${server_log}" "spawned ship $((2 + i)) \(Endeavour\)|Endeavour spawned as ship" 120 "$(wc -l < "${server_log}")" || true
            sleep 3
        done
        sleep 5
        send "voidcraftdev ship despawn all"
        sleep 4
        send "execute as ${name_a} at @s run voidcraftdev ship spawn halcyon"
        wait_for "${server_log}" 'step stands: the Halcyon is yours' 120 "$(wc -l < "${server_log}")" || true
        send "execute as ${name_a} at @s run voidcraftdev ship spawn endeavour"
        wait_for "${server_log}" 'step stands: the Endeavour is yours' 120 "$(wc -l < "${server_log}")" || true
        settle 10 despawn
    fi
    if has_phase travel; then
        mark travel
        send "execute in minecraft:overworld run tp ${name_b} 0 80 0"
        settle 8 travel-out
        send "tp ${name_b} ${name_a}"
        settle 10 travel-back
    fi
    if has_phase reconnect; then
        mark reconnect
        stop_client b
        sleep 5
        start_client b || true
        settle 12 reconnect-joined
        die_and_return vacuum reconnect-vacuum
    fi
    mark end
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
    # The host quits through the witness, which saves and stops its server like a player leaving the world.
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
    # The judge reads the server's lines from server.log: on an integrated host they are in the host client's log.
    cp "${client_log_a}" "${report_dir}/server.log"
fi

python3 -I scripts/multiplayer-ship-sync-judge.py "${report_dir}" "${name_a}" "${name_b}" | tee "${report_dir}/judge.txt"
exit "${PIPESTATUS[0]}"
