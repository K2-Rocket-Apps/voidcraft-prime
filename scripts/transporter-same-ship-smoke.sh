#!/usr/bin/env bash
#
# Plan T3 item 8's live same-ship transport: a dedicated server and one real development client under Xvfb. The
# Bastion is spawned in voidcraft:space; the client stands at her Transporter console in the D4 transporter room,
# right-clicks it, chooses pad 1 as the source and pad 4 as the destination with the console's own keys, LOCKs,
# presses ENERGIZE SELF, closes the console and steps onto pad 1, as a player does.
#
# The client's temporary witness (verification/transporter-same-ship/TransporterSameShipWitness.java.txt, copied in
# for the run and removed afterwards) runs the script's requests and logs, every two ticks, which of the console's pads
# the player stands on in the Bastion's own frame. Every cell it is given comes from the server's own output: the
# console-binding line for the console, `inspect transporter` for the pads. scripts/transporter-same-ship-judge.py
# decides each assertion, PASS or FAIL.
#
# Usage: scripts/transporter-same-ship-smoke.sh
#   TSS_TAG       a name for this run's reports (default "run")
#   TSS_DISPLAY   the X display (default :84)
# Reports go to build/reports/runtime/transporter-same-ship-<tag>/. Run nothing else under Gradle meanwhile: the
# witness is compiled into the shared build outputs.
# Exit: 0 only when the judge passes every assertion.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

tag="${TSS_TAG:-run}"
report_dir="build/reports/runtime/transporter-same-ship-${tag}"
run_dir="run"
world="voidcraft-transporter-same-ship"
display="${TSS_DISPLAY:-:84}"
witness_src="verification/transporter-same-ship/TransporterSameShipWitness.java.txt"
witness_dst="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/transporter/TransporterSameShipWitness.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
name="TSSOperator"
game_dir="${run_dir}/tss-a"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${witness_dst}" ] && { echo "FAIL: ${witness_dst} already exists; a previous run was not cleaned up" >&2; exit 2; }

mkdir -p "${report_dir}/screenshots" "${run_dir}"
rm -f "${report_dir}"/screenshots/*.png
printf 'eula=true\n' > "${run_dir}/eula.txt"
summary_file="${report_dir}/processes.txt"
server_log="${report_dir}/server.log"
client_log="${report_dir}/client.log"
: > "${summary_file}"; : > "${server_log}"; : > "${client_log}"
cp "${client_bootstrap}" "${report_dir}/VoidcraftClientBootstrap.java.before"

# The wrapper's process group holds only the wrapper (Gradle runs the game in a session of its own), so the client is
# found by its game directory, and the display by its number.
client_pids() { pgrep -f -- "--gameDir ${repository_root}/${game_dir}( |$)"; }
stop_client() {
    local pids waited=0
    pids="$(client_pids)" && kill -TERM ${pids} 2>/dev/null
    while client_pids > /dev/null && [ "${waited}" -lt 20 ]; do sleep 1; waited=$((waited + 1)); done
    pids="$(client_pids)" && kill -KILL ${pids} 2>/dev/null
    pkill -f "^Xvfb ${display} " 2>/dev/null || true
    return 0
}

installed=0
restore() {
    set +e
    stop_client
    if [ "${installed}" = 1 ]; then
        rm -f "${witness_dst}"
        cp "${report_dir}/VoidcraftClientBootstrap.java.before" "${client_bootstrap}"
    fi
}
trap restore EXIT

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
    needle, needle + "\n        dev.voidcraft.adapter.fabric.client.transporter.TransporterSameShipWitness.register();", 1))
PY

mkdir -p "${game_dir}"
rm -rf "${game_dir:?}/screenshots"
: > "${game_dir}/tss-requests.txt"
printf 'onboardAccessibility:false\npauseOnLostFocus:false\nguiScale:2\nrenderDistance:8\nnarrator:0\ntutorialStep:none\n' \
    > "${game_dir}/options.txt"

# Compile once with the witness in, so the Gradle runs below find everything up to date.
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
view-distance=10
simulation-distance=8
max-players=2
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

start_client() {
    local offset
    offset="$(wc -l < "${server_log}")"
    Xvfb "${display}" -screen 0 1280x720x24 -nolisten tcp > "${report_dir}/xvfb.log" 2>&1 &
    sleep 2
    DISPLAY="${display}" setsid ./gradlew runClient --no-daemon --console=plain -Dvoidcraft.space.motes=off \
        --args="--gameDir ${repository_root}/${game_dir} --width 1280 --height 720 --username ${name} --quickPlayMultiplayer 127.0.0.1:${port}" \
        >> "${client_log}" 2>&1 < /dev/null &
    wait_for "${server_log}" "${name} joined the game" 600 "${offset}" || return 1
    wait_for "${client_log}" "TSS harness installed" 60 || true
}

sequence=0
# ask <verb> [arguments]: one request to the witness, waited for until the client picked it up.
ask() {
    local offset
    offset="$(wc -l < "${client_log}")"
    sequence=$((sequence + 1))
    printf '%s %s\n' "${sequence}" "$*" >> "${game_dir}/tss-requests.txt"
    wait_for "${client_log}" "TSS-REQUEST player=${name} ${sequence} " 60 "${offset}" || true
}

mark() { echo "say TSS-$1"; sleep 1; }

drive() {
    wait_for "${server_log}" 'For help, type' 600 || { echo "stop"; return 0; }
    start_client || { echo "stop"; return 0; }
    echo "op ${name}"
    echo "gamerule doDaylightCycle false"
    echo "time set 1000"
    echo "gamemode creative ${name}"
    echo "execute as ${name} run voidcraftdev space go"
    sleep 15
    mark "PHASE spawn"
    local offset bastion
    offset="$(wc -l < "${server_log}")"
    echo "execute as ${name} at @s run voidcraftdev ship spawn bastion"
    wait_for "${server_log}" "USS Bastion spawned as ship#[0-9]+" 900 "${offset}" || { echo "stop"; return 0; }
    bastion="$(tail -n "+$((offset + 1))" "${server_log}" | grep -oE 'USS Bastion spawned as ship#[0-9]+' | head -1 \
        | grep -oE '[0-9]+$')"
    echo "BASTION=${bastion}" >> "${summary_file}"
    sleep 10

    # Her pads, and the Transporter console nearest the first of them, from the server's own lines.
    mark "PHASE inspect"
    offset="$(wc -l < "${server_log}")"
    echo "voidcraftdev inspect transporter ${bastion}"
    sleep 3
    local pad console
    pad="$(tail -n "+$((offset + 1))" "${server_log}" | grep -oE 'pad [0-9]+ at cell\(-?[0-9]+, -?[0-9]+, -?[0-9]+\)' \
        | head -1 | grep -oE '\(.*\)' | tr -d '(),')"
    console="$(python3 -I - "${server_log}" "${bastion}" "${pad}" <<'PY'
import re, sys
log, ship, pad = sys.argv[1], sys.argv[2], [int(v) for v in sys.argv[3].split()]
cells = set(re.findall(r"voidcraft:transporter console at BlockPos\{x=(-?\d+), y=(-?\d+), z=(-?\d+)\} in \S+ is bound:"
                       r" \w+ on ship#" + re.escape(ship) + r" ", open(log, encoding="utf-8", errors="replace").read()))
best = min(cells, key=lambda c: sum((int(a) - b) ** 2 for a, b in zip(c, pad)), default=None)
print(" ".join(best) if best else "")
PY
)"
    echo "PAD1=${pad}" >> "${summary_file}"
    echo "CONSOLE=${console}" >> "${summary_file}"
    [ -n "${console}" ] || { echo "stop"; return 0; }

    mark "PHASE console"
    ask find ${console}
    ask console ${console}
    ask use
    sleep 3
    ask view opened
    mark "PHASE pads"
    ask pads 1 4
    wait_for "${client_log}" "TSS-PADS player=${name} " 60 || true
    ask view chosen
    mark "PHASE lock"
    ask lock
    local tries=0
    while [ "${tries}" -lt 20 ]; do
        sleep 2
        ask view locked
        tail -n 3 "${client_log}" | grep -qE "TSS-VIEW player=${name} when=locked stage=LOCKED " && break
        tries=$((tries + 1))
    done
    echo "voidcraftdev inspect transporter ${bastion}"
    sleep 2
    mark "PHASE energize"
    ask sample 400
    ask energizeself
    sleep 22
    ask view after
    ask shot after
    sleep 4
    echo "voidcraftdev inspect transporter ${bastion}"
    sleep 3
    mark "PHASE end"
    stop_client
    sleep 3
    echo "stop"
}

set +e
drive | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true \
    -Dvoidcraft.bridgeDiagnostics=true 2>&1 | tee -a "${server_log}" > /dev/null
echo "SERVER_STATUS=${PIPESTATUS[1]}" >> "${summary_file}"
set -e
stop_client
cp "${game_dir}/screenshots/"tss-*.png "${report_dir}/screenshots/" 2>/dev/null || true

python3 -I scripts/transporter-same-ship-judge.py "${report_dir}" "${name}" | tee "${report_dir}/judge.txt"
exit "${PIPESTATUS[0]}"
