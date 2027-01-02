#!/usr/bin/env bash
#
# The Survival economy (ADR-0196) with two real clients on one dedicated server. The clients act only as players
# do: they type /sell, /worth and /ah, click the chest screens' slots and close them. A reads the price in a
# tooltip, sells 64 sugar cane through the sell chest, lists 10 diamonds on the auction house, and takes back a
# listing; B is refused in Creative and for an unsellable block, then buys A's diamonds with operator-given money.
# A then sells everything with /sell all and the server is killed with kill -KILL two seconds later. On the
# next boot the balances, the inventories and the journal must agree with what happened before the kill: nothing
# sold comes back and nothing paid is lost.
#
# Judged by scripts/survival-economy-judge.py. Exit 0 only when that judge exits 0.
# Run nothing else under Gradle meanwhile: the witness is compiled into the shared build outputs.
#
#   ECON_DISPLAY_A / ECON_DISPLAY_B   X displays (default :77 and :76)

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime/survival-economy"
run_dir="run"
world="voidcraft-economy-smoke"
display_a="${ECON_DISPLAY_A:-:77}"
display_b="${ECON_DISPLAY_B:-:76}"
witness_src="verification/survival-economy/EconomyWitness.java.txt"
witness_dst="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/economy/EconomyWitness.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
name_a="TradeA"
name_b="TradeB"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${witness_dst}" ] && { echo "FAIL: ${witness_dst} already exists; a previous run was not cleaned up" >&2; exit 2; }

mkdir -p "${report_dir}" "${run_dir}" "${run_dir}/econ-a" "${run_dir}/econ-b"
rm -rf "${run_dir:?}/${world}"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${run_dir}/econ-a/econ-requests.txt"
: > "${run_dir}/econ-b/econ-requests.txt"
summary_file="${report_dir}/summary.txt"
server_log="${report_dir}/boot1.log"
restart_log="${report_dir}/boot2.log"
client_log_a="${report_dir}/client-a.log"
client_log_b="${report_dir}/client-b.log"
: > "${summary_file}"; : > "${server_log}"; : > "${restart_log}"; : > "${client_log_a}"; : > "${client_log_b}"
cp "${client_bootstrap}" "${report_dir}/VoidcraftClientBootstrap.java.before"

installed=0
restore() {
    set +e
    local who group xvfb
    for who in a b; do
        group="$(grep -E "^CLIENT_GROUP_${who}=" "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
        xvfb="$(grep -E "^XVFB_PID_${who}=" "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
        [ -n "${group}" ] && kill -TERM "-${group}" 2>/dev/null
        [ -n "${xvfb}" ] && kill "${xvfb}" 2>/dev/null
        pgrep -f -- "--gameDir ${repository_root}/${run_dir}/econ-${who}( |$)" | xargs -r kill -TERM 2>/dev/null || true
    done
    if [ "${installed}" = 1 ]; then
        rm -f "${witness_dst}"
        cp "${report_dir}/VoidcraftClientBootstrap.java.before" "${client_bootstrap}"
    fi
}
trap restore EXIT

mkdir -p "$(dirname "${witness_dst}")"
cp "${witness_src}" "${witness_dst}"
installed=1
python3 -I - "${client_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
needle = "public void onInitializeClient() {"
text = open(path, encoding="utf-8").read()
if text.count(needle) != 1:
    raise SystemExit("initializer signature was not unique in " + path)
open(path, "w", encoding="utf-8").write(text.replace(
    needle,
    needle + "\n        dev.voidcraft.adapter.fabric.client.economy.EconomyWitness.register();",
    1))
PY

export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
./gradlew classes clientClasses --no-daemon --console=plain -q

port="$(python3 -I -c 'import socket
s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1]); s.close()')"
cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${world}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=4
simulation-distance=4
max-players=4
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
spawn-protection=0
server-ip=127.0.0.1
server-port=${port}
PROPERTIES

wait_for() {
    local file="$1" pattern="$2" timeout_seconds="$3" offset="${4:-0}" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if tail -n "+$((offset + 1))" "${file}" | grep -qE -- "${pattern}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

client_log_of() { if [ "$1" = a ]; then echo "${client_log_a}"; else echo "${client_log_b}"; fi; }
display_of() { if [ "$1" = a ]; then echo "${display_a}"; else echo "${display_b}"; fi; }
name_of() { if [ "$1" = a ]; then echo "${name_a}"; else echo "${name_b}"; fi; }

start_client() {
    local who="$1" display log name offset client_offset
    display="$(display_of "${who}")"; log="$(client_log_of "${who}")"; name="$(name_of "${who}")"
    offset="$(wc -l < "${server_log}")"
    Xvfb "${display}" -screen 0 1280x720x24 -nolisten tcp > "${report_dir}/xvfb-${who}.log" 2>&1 &
    local xvfb_pid=$!
    sleep 2
    client_offset="$(wc -l < "${log}")"
    DISPLAY="${display}" ALSOFT_DRIVERS=null setsid ./gradlew runClient --no-daemon --console=plain \
        -Dvoidcraft.space.motes=off \
        --args="--gameDir ${repository_root}/${run_dir}/econ-${who} --width 1280 --height 720 --username ${name} --quickPlayMultiplayer 127.0.0.1:${port}" \
        >> "${log}" 2>&1 < /dev/null &
    local pid=$!
    sleep 1
    printf 'CLIENT_GROUP_%s=%s\nXVFB_PID_%s=%s\n' "${who}" "$(ps -o pgid= -p "${pid}" | tr -d ' ')" "${who}" "${xvfb_pid}" \
        >> "${summary_file}"
    wait_for "${server_log}" "${name} joined the game" 600 "${offset}" || return 1
    wait_for "${log}" "ECON harness installed" 120 "${client_offset}" || true
}

stop_clients() {
    local who group xvfb
    for who in a b; do
        group="$(grep -E "^CLIENT_GROUP_${who}=" "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
        xvfb="$(grep -E "^XVFB_PID_${who}=" "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
        [ -n "${group}" ] && kill -TERM "-${group}" 2>/dev/null || true
        pgrep -f -- "--gameDir ${repository_root}/${run_dir}/econ-${who}( |$)" | xargs -r kill -TERM 2>/dev/null || true
        [ -n "${xvfb}" ] && kill "${xvfb}" 2>/dev/null || true
    done
    sleep 4
}

sequence_a=0
sequence_b=0
# ask <a|b> <verb> [args...]: the client does it, and this waits until it says it did.
ask() {
    local who="$1"; shift
    local log offset seq
    log="$(client_log_of "${who}")"
    offset="$(wc -l < "${log}")"
    if [ "${who}" = a ]; then sequence_a=$((sequence_a + 1)); seq="${sequence_a}"
    else sequence_b=$((sequence_b + 1)); seq="${sequence_b}"; fi
    printf '%s %s\n' "${seq}" "$*" >> "${run_dir}/econ-${who}/econ-requests.txt"
    wait_for "${log}" "ECON-REQUEST player=$(name_of "${who}") ${seq} " 40 "${offset}" || true
    sleep 1
}

mark() { echo "say $1"; sleep 1; }

server_pid() { pgrep -f -- "fabric.dli.env=server" | head -1; }

drive() {
    wait_for "${server_log}" 'For help, type' 600 || { echo "stop"; return 0; }
    start_client a || { echo "stop"; return 0; }
    start_client b || { echo "stop"; return 0; }
    echo "gamerule doDaylightCycle false"
    echo "gamerule doImmediateRespawn true"
    echo "gamemode survival ${name_a}"
    echo "gamemode survival ${name_b}"
    echo "clear ${name_a}"
    echo "clear ${name_b}"
    echo "give ${name_a} minecraft:sugar_cane 64"
    sleep 2

    mark "MARKER-sell-chest"
    ask a slot 0
    ask a tooltip
    ask a command worth minecraft:sugar_cane
    ask a command sell
    ask a screen Sell_to
    ask a quick 54 89
    ask a close
    sleep 2
    echo "vceconomy balance ${name_a}"
    echo "clear ${name_a} minecraft:sugar_cane 0"
    sleep 1

    mark "MARKER-refusals"
    echo "gamemode creative ${name_b}"
    echo "give ${name_b} minecraft:dirt 1"
    sleep 1
    ask b slot 0
    ask b command sell hand
    echo "gamemode survival ${name_b}"
    echo "clear ${name_b}"
    echo "give ${name_b} minecraft:bedrock 1"
    sleep 1
    ask b command sell hand
    echo "clear ${name_b}"
    sleep 1

    mark "MARKER-auction"
    echo "give ${name_a} minecraft:diamond 10"
    sleep 1
    ask a slot 0
    ask a command ah sell 500
    echo "vceconomy give ${name_b} 1000"
    sleep 1
    ask b command ah
    ask b screen Auction_house
    ask b click 0
    ask b screen Buy_for
    ask b click 11
    sleep 2
    echo "vceconomy balance ${name_a}"
    echo "vceconomy balance ${name_b}"
    echo "clear ${name_b} minecraft:diamond 0"
    echo "clear ${name_a} minecraft:diamond 0"
    sleep 1

    mark "MARKER-reclaim"
    echo "give ${name_a} minecraft:emerald 5"
    sleep 1
    ask a slot 0
    ask a command ah sell 100
    ask a command ah mine
    ask a screen Your_listings
    ask a click 0
    ask a close
    sleep 2
    echo "clear ${name_a} minecraft:emerald 0"
    echo "vceconomy status"
    sleep 1

    # Vanilla saves a leaving player before it closes their screen: B leaves with the sell chest open, holding
    # sugar cane (sold) and bedrock (handed back), and after the restart must still have the bedrock.
    mark "MARKER-disconnect"
    echo "give ${name_b} minecraft:sugar_cane 3"
    echo "give ${name_b} minecraft:bedrock 1"
    sleep 1
    ask b command sell
    ask b screen Sell_to
    # Only the cane and the bedrock (hotbar 2 and 3, menu slots 82 and 83): hotbar 1 holds the diamonds B bought.
    ask b quick 82 83
    sleep 1
    echo "kick ${name_b} leaving with the sell chest open"
    sleep 3

    mark "MARKER-kill"
    echo "give ${name_a} minecraft:wheat 64"
    sleep 1
    ask a command sell all
    sleep 2
    echo "vceconomy balance ${name_a}"
    echo "clear ${name_a} minecraft:wheat 0"
    echo "clear ${name_a} minecraft:emerald 0"
    echo "vceconomy status"
    sleep 2
    local pid
    pid="$(server_pid)"
    echo "KILLED_PID=${pid:-none}" >> "${summary_file}"
    [ -n "${pid}" ] && kill -KILL "${pid}"
    sleep 2
}

run_server() {
    ./gradlew runServer --no-daemon --console=plain 2>&1
}

echo "==> boot 1" >&2
set +e
drive | run_server | tee -a "${server_log}" > /dev/null
echo "BOOT1=${PIPESTATUS[1]}" >> "${summary_file}"
set -e
stop_clients
cp "${run_dir}/${world}/voidcraft/economy/journal.log" "${report_dir}/journal-after-kill.log" 2>/dev/null || true

echo "==> boot 2" >&2
: > "${run_dir}/econ-a/econ-requests.txt"
: > "${run_dir}/econ-b/econ-requests.txt"
sequence_a=0
sequence_b=0
server_log="${restart_log}"
drive_restart() {
    wait_for "${restart_log}" 'For help, type' 600 || { echo "stop"; return 0; }
    start_client a || { echo "stop"; return 0; }
    start_client b || { echo "stop"; return 0; }
    sleep 2
    mark "MARKER-after-restart"
    echo "vceconomy balance ${name_a}"
    echo "vceconomy balance ${name_b}"
    echo "clear ${name_a} minecraft:wheat 0"
    echo "clear ${name_a} minecraft:emerald 0"
    echo "clear ${name_a} minecraft:sugar_cane 0"
    echo "clear ${name_b} minecraft:diamond 0"
    echo "clear ${name_b} minecraft:bedrock 0"
    echo "clear ${name_b} minecraft:sugar_cane 0"
    echo "vceconomy status"
    sleep 2
    echo "stop"
}
set +e
drive_restart | run_server | tee -a "${restart_log}" > /dev/null
echo "BOOT2=${PIPESTATUS[1]}" >> "${summary_file}"
set -e
stop_clients
cp "${run_dir}/${world}/voidcraft/economy/journal.log" "${report_dir}/journal-after-restart.log" 2>/dev/null || true

python3 -I scripts/survival-economy-judge.py "${report_dir}" | tee "${report_dir}/judge.txt"
exit "${PIPESTATUS[0]}"
