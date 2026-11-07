#!/usr/bin/env bash
#
# Plan section 20.1 and T14: what the transporter's own server work costs a tick, on a headless dedicated server (no
# client). N ships with transporter installations are spawned on a superflat world with the developer `ship spawn`
# (Bastions, four pads each, by default; ShipSpawnService allows six), and once every ship stands the server's own live
# measure (TransporterTickTimer: the P3 demand, P6 step, P7 resolve and P8 commit calls of every ship, summed each tick)
# is reset and read after an idle window, with `/voidcraftdev transporter <ship> stats`.
#
# What it measures, and what it does not:
#   - idle: N installations standing by, the plan's "8 idle installations" row (p95 at most 0.1 ms, PROPOSED);
#   - not the "16 simultaneous operations" row: an operation needs passengers on its pads, and a headless server has
#     no players to stand there. That row is TransporterTickCostTest's in process, and needs clients to measure live.
# Budgets are decided only on the reference server (the R710); a number from any other host is labelled with it.
#
# Usage: scripts/transporter-load-measure.sh [ship count, 1 to 6] [hull: bastion|strake|endeavour]
# Environment:
#   TLM_IDLE_SECONDS   the idle window (default 60, the timer's own window)
#   TLM_OUT            output directory (default build/reports/transporter-load/<hull>-<count>)
# Exit: 0 when every ship spawned and the window was measured; 1 otherwise. The budget does not set the exit status.

set -euo pipefail

count="${1:-4}"
hull="${2:-bastion}"
[[ "${count}" =~ ^[1-6]$ ]] || { echo "usage: $0 [ship count, 1 to 6] [bastion|strake|endeavour]" >&2; exit 2; }
case "${hull}" in bastion|strake|endeavour) ;; *) echo "unknown hull ${hull}" >&2; exit 2 ;; esac

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

idle_seconds="${TLM_IDLE_SECONDS:-60}"
out="${TLM_OUT:-${repository_root}/build/reports/transporter-load/${hull}-${count}}"
run_dir="run"
world="voidcraft-transporter-load"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }

mkdir -p "${out}" "${run_dir}"
printf 'eula=true\n' > "${run_dir}/eula.txt"
server_log="${out}/server.log"
summary="${out}/summary.txt"
: > "${server_log}"; : > "${summary}"

cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${world}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=10
simulation-distance=8
online-mode=false
sync-chunk-writes=false
enable-status=false
spawn-protection=0
max-tick-time=-1
server-ip=127.0.0.1
server-port=0
PROPERTIES
rm -rf "${run_dir:?}/${world}"

wait_for() {
    # wait_for <pattern> <seconds> [offset-lines]
    local pattern="$1" timeout_seconds="$2" offset="${3:-0}" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if tail -n "+$((offset + 1))" "${server_log}" | grep -qE -- "${pattern}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    echo "WAIT-TIMEOUT ${pattern}" >> "${summary}"
    return 1
}

drive() {
    wait_for 'For help, type' 900 || { echo "stop"; return 0; }
    local i offset ship ships=()
    # Headless, the console spawns each ship at a point of its own on the superflat overworld, 600 m apart along +Z
    # (the Bastion is 480 m long), as scripts/solo-skirmish-measure.sh does.
    for i in $(seq 1 "${count}"); do
        offset="$(wc -l < "${server_log}")"
        echo "voidcraftdev ship spawn ${hull} 0 -60 $((i * 600))"
        if wait_for "spawned as ship#[0-9]+" 900 "${offset}"; then
            ship="$(tail -n "+$((offset + 1))" "${server_log}" | grep -oE 'spawned as ship#[0-9]+' | head -1 \
                | grep -oE '[0-9]+$')"
            ships+=("${ship}")
            echo "SHIP=${ship}" >> "${summary}"
        fi
    done
    echo "SHIPS_SPAWNED=${#ships[@]} of ${count}" >> "${summary}"
    if [ "${#ships[@]}" -eq 0 ]; then
        echo "stop"
        return 0
    fi
    sleep 20
    for ship in "${ships[@]}"; do
        echo "voidcraftdev inspect transporter ${ship}"
    done
    sleep 2
    echo "voidcraftdev transporter ${ships[0]} stats reset"
    sleep "${idle_seconds}"
    echo "say TLM-IDLE"
    echo "voidcraftdev transporter ${ships[0]} stats"
    sleep 3
    echo "stop"
}

set +e
drive | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true 2>&1 | tee -a "${server_log}" \
    > /dev/null
echo "SERVER_STATUS=${PIPESTATUS[1]}" >> "${summary}"
set -e

python3 -I - "${server_log}" "${summary}" "${count}" "${hull}" <<'PY'
import re, socket, sys
log, summary, count, hull = sys.argv[1], sys.argv[2], int(sys.argv[3]), sys.argv[4]
text = open(log, encoding="utf-8", errors="replace").read()
facts = open(summary, encoding="utf-8").read()
spawned = int((re.search(r"SHIPS_SPAWNED=(\d+)", facts) or [None, "0"])[1])
installations = len(re.findall(r"^.*\(Minecraft\)\s+core \d+ \w+ at cell", text, re.M))
idle = text[text.find("TLM-IDLE"):] if "TLM-IDLE" in text else ""
line = re.search(r"transporter tick: window=(\d+) ticks mean=([\d.]+) p50=([\d.]+) p95=([\d.]+) p99=([\d.]+)"
                 r" max=([\d.]+) ms over2ms=(\d+) of (\d+)", idle)
out = []
out.append(f"host: {socket.gethostname()} (budgets are decided on the reference server only)")
out.append(f"ships: {spawned} of {count} {hull}(s); installations listed by inspect: {installations}")
if line:
    w, mean, p50, p95, p99, mx, over, of = line.groups()
    out.append(f"idle, transporter share of the tick over {w} ticks: mean {mean} p50 {p50} p95 {p95} p99 {p99} max {mx} ms;"
               f" {over} of {of} ticks over 2 ms")
    budget = float(p95) <= 0.1
    out.append(f"{'MET' if budget else 'NOT MET'}: idle installations p95 at most 0.1 ms (PROPOSED, plan 20.1),"
               f" here with {installations} installation(s)")
else:
    out.append("no stats line after the idle window")
out.append("not measured here: 16 simultaneous operations (needs passengers, so clients); see TransporterTickCostTest")
print("\n".join(out))
with open(summary, "a", encoding="utf-8") as handle:
    handle.write("\n".join(out) + "\n")
ok = spawned == count and line is not None
sys.exit(0 if ok else 1)
PY
