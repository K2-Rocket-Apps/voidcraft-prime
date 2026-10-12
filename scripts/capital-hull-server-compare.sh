#!/usr/bin/env bash
#
# Issue #337: what a capital hull costs a real dedicated server, run the same way for the USS Cosco and the
# USS Tempest so the two can be set side by side. No client: the console builds the ship, a server-side
# probe counts every server tick, and the console flies her with the dev Helm.
#
#   1. A fresh superflat world on a headless dedicated server (JDK 17, the heap below).
#   2. The console types ONE build command: `scenario sandbox ship <id> 0 -60 0` (mode sandbox) or
#      `ship spawn <id> 0 -60 0` (mode spawn; only the Tempest can be spawned). The time from the command to
#      the ship being the player's is the setup time.
#   3. Windows of server ticks, each closed by a `say MARKER-<name>`: the build, then the ship idle (the clean
#      steady-state comparison), then a dev-Helm UP, FORWARD and YAW LEFT, each held a few seconds and then
#      brought to rest with an Emergency Stop, then the stop. A ship in flight leaves her arena, so the flight
#      windows include whatever chunk loading that costs; the idle window does not. The probe
#      (CombatTickProbe, the same one scripts/combat-scenario-smoke.sh uses) logs ticks, mean, p50, p95, p99 and
#      the longest tick of each window - the whole server tick, vanilla, Valkyrien Skies and Voidcraft together.
#   4. jstat samples the heap every 5 s; /proc gives the process' peak resident set; Java Flight Recorder
#      records the run, and the threads' CPU is summed by thread name, which is where Valkyrien Skies' physics
#      thread shows apart from the server thread.
#   5. `scenario stop`, timed, then the server stops.
#
# Issue #338, an optional soak between the idle window and the flight (CAPITAL_SOAK_CYCLES, off by default): the
# console places and breaks a cube of `voidcraft:capital_hull_plate` with `/fill`, in the empty corner of the
# hull's voxel bound, CAPITAL_SOAK_CYCLES times. Every block the cube changes is one block change on the ship,
# which is what damage and repair are to Valkyrien Skies. The server is sampled at the start and after every
# CAPITAL_SOAK_SEGMENT cycles: `jcmd GC.class_histogram` counts the block-change events the disabled drag
# controller still holds (the live `Ef` objects), and the heap that survives the collection it forces is the live
# set. Each segment is its own tick window. CAPITAL_DRAG_QUEUE=off runs the same build with the drain of ADR-0082
# Amendment 2 switched off, which is the behaviour before it. The samples fail closed: a histogram that came back
# short, one with no queue nodes or no Vector3i, or Ef objects that do not account for the queue's nodes (a
# renamed class) fails the run, and so does an `off` arm whose queue did not grow by the blocks changed or an `on`
# arm whose queue ever held more than one pass's budget.
#
# A run without CAPITAL_SOAK_CYCLES is the run described above and prints what it printed before Issue #338
# (CAPITAL_GRADLE_OPTS and the drag-queue property are the only other inputs the script gained, and the property
# is forwarded as `on` by default, which is what the adapter does with it unset).
#
# The numbers are in ${out}/summary.txt. Run it for each hull on the same machine, one after the other.
#
# Usage: scripts/capital-hull-server-compare.sh <cosco|tempest> [sandbox|spawn]
# Environment:
#   CAPITAL_HEAP          server -Xmx (default 6G for the Cosco, 4G for the Tempest; recorded with the numbers)
#   CAPITAL_IDLE_SECONDS  how long the built ship idles in its window (default 90)
#   CAPITAL_FLY_SECONDS   how long each dev-Helm maneuver is held before its Emergency Stop (default 4)
#   CAPITAL_BUILD_LIMIT   seconds to wait for the build (default 1800)
#   CAPITAL_CLAMP         on (default), or off to start the server with -Dvoidcraft.scenario.drydockClamp=off, so the
#                         Tempest is let go as before Issue #340 (the held-against-free comparison of her tick cost)
#   CAPITAL_OUT           output directory (default build/reports/capital-compare/<id>-<mode>)
#   CAPITAL_GRADLE_OPTS   extra options for both Gradle invocations, e.g. --offline (default none)
#   CAPITAL_SOAK_CYCLES   place-and-break cycles of the soak (default 0: no soak)
#   CAPITAL_SOAK_SEGMENT  cycles between two samples, each its own tick window (default 40)
#   CAPITAL_SOAK_PAUSE    seconds the console waits after each fill (default 1)
#   CAPITAL_DRAG_QUEUE    on (default) or off: the drain of the disabled drag controller's queue
# Needs: JDK 17, python3. Exit: 0 when the server exited cleanly, the ship was built within the limit, the idle and
# three maneuver windows were measured, the scenario stopped within five minutes and the log holds none of the four
# error patterns; 1 otherwise. It does not check that the hull moved: the flight windows are tick costs, and the
# flight itself is verification/uss-tempest/capture.sh.

set -euo pipefail

ship="${1:-}"
mode="${2:-sandbox}"
case "${ship}" in
    cosco) default_heap=6G ;;
    tempest) default_heap=4G ;;
    *) echo "usage: $0 <cosco|tempest> [sandbox|spawn]" >&2; exit 2 ;;
esac
case "${mode}" in
    sandbox|spawn) ;;
    *) echo "mode must be sandbox or spawn" >&2; exit 2 ;;
esac
[ "${mode}" = "spawn" ] && [ "${ship}" != "tempest" ] && { echo "only the Tempest can be spawned" >&2; exit 2; }

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

heap="${CAPITAL_HEAP:-${default_heap}}"
idle_seconds="${CAPITAL_IDLE_SECONDS:-90}"
fly_seconds="${CAPITAL_FLY_SECONDS:-4}"
build_limit="${CAPITAL_BUILD_LIMIT:-1800}"
clamp="${CAPITAL_CLAMP:-on}"
[[ "${clamp}" =~ ^(on|off)$ ]] || { echo "CAPITAL_CLAMP must be on or off" >&2; exit 2; }
clamp_arg=""
[ "${clamp}" = "off" ] && clamp_arg="-Dvoidcraft.scenario.drydockClamp=off"
out="${CAPITAL_OUT:-${repository_root}/build/reports/capital-compare/${ship}-${mode}}"
gradle_opts="${CAPITAL_GRADLE_OPTS:-}"
soak_cycles="${CAPITAL_SOAK_CYCLES:-0}"
soak_segment="${CAPITAL_SOAK_SEGMENT:-40}"
soak_pause="${CAPITAL_SOAK_PAUSE:-1}"
drag_queue="${CAPITAL_DRAG_QUEUE:-on}"
[[ "${soak_cycles}" =~ ^[0-9]{1,5}$ && "${soak_segment}" =~ ^[0-9]{1,5}$ && "${soak_segment}" -ge 1 ]] \
    || { echo "CAPITAL_SOAK_CYCLES and CAPITAL_SOAK_SEGMENT must be whole numbers (segment at least 1)" >&2; exit 2; }
[[ "${soak_pause}" =~ ^[0-9]{1,3}$ ]] || { echo "CAPITAL_SOAK_PAUSE must be whole seconds" >&2; exit 2; }
case "${drag_queue}" in
    on|off) ;;
    *) echo "CAPITAL_DRAG_QUEUE must be on or off" >&2; exit 2 ;;
esac
# The empty corner of the hull's voxel bound the soak builds in, in hull-relative (plan) coordinates: a 12-cell
# cube three cells inside the bound's low x, low y and low z corner, which the generator leaves empty (checked
# against the plan: zero blocks). com is the plan's centre of mass, which the engine's frame reports as the
# model anchor, so (anchor - com) is where the plan's origin sits in the shipyard.
case "${ship}" in
    tempest) soak_com="-0.10231938727650694 51.232871558223195 58.83361883180688"; soak_box="-64 4 -81 -53 15 -70" ;;
    cosco) soak_com="-0.053408956863960785 101.4325892057734 120.808294980942"; soak_box="-128 5 -167 -117 16 -156" ;;
esac
run_dir="run"
level_name="voidcraft-capital-compare"
server_log="${out}/server.log"
state_file="${out}/state.txt"
jfr_file="${out}/server.jfr"
jstat_file="${out}/jstat.txt"
summary="${out}/summary.txt"

probe_src="verification/issue-171-combat-scenario/CombatTickProbe.java.txt"
probe_dst="modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/CombatTickProbe.java"
server_bootstrap="modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java"
server_pattern="-Dfabric.dli.config=${repository_root}/.gradle/loom-cache/launch.cfg -Dfabric.dli.env=server"

[[ "${heap}" =~ ^[0-9]{1,5}[mMgG]$ ]] || { echo "CAPITAL_HEAP must look like 4G" >&2; exit 2; }
java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }

mkdir -p "${out}" "${run_dir}"
backup_dir="$(mktemp -d)"
sampler_pid=""

restore() {
    set +e
    [ -n "${sampler_pid}" ] && kill "${sampler_pid}" 2>/dev/null
    pkill -f -- "${server_pattern}" 2>/dev/null
    rm -f "${probe_dst}"
    [ -f "${backup_dir}/server-bootstrap" ] && cp "${backup_dir}/server-bootstrap" "${server_bootstrap}"
    if [ -f "${backup_dir}/server.properties" ]; then
        cp "${backup_dir}/server.properties" "${run_dir}/server.properties"
    elif [ -n "${wrote_properties:-}" ]; then
        rm -f "${run_dir}/server.properties"
    fi
    rm -rf "${backup_dir}"
}
trap restore EXIT
trap 'exit 143' TERM
trap 'exit 130' INT

if [ -e "${probe_dst}" ] || grep -q "CombatTickProbe.register()" "${server_bootstrap}"; then
    echo "a previous run's temporary probe is still installed; restore it first:" >&2
    echo "  rm -f ${probe_dst}; git checkout -- ${server_bootstrap}" >&2
    trap - EXIT
    exit 2
fi
for pid in $(pgrep -f 'org.gradle.wrapper.GradleWrapperMain|GradleDaemon' || true); do
    if [ "$(readlink "/proc/${pid}/cwd" 2>/dev/null)" = "${repository_root}" ]; then
        echo "a Gradle build or daemon of this checkout is running (pid ${pid}); it could recompile classes under the live server. Wait for it, then ./gradlew --stop." >&2
        trap - EXIT
        exit 2
    fi
done
if pgrep -f -- "${server_pattern}" > /dev/null; then
    echo "a development server from this checkout is already running; stop it first" >&2
    trap - EXIT
    exit 2
fi

cp "${server_bootstrap}" "${backup_dir}/server-bootstrap"
cp "${probe_src}" "${probe_dst}"
python3 - "${server_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
text = open(path).read()
text = text.replace("public void onInitialize() {", "public void onInitialize() {\n        CombatTickProbe.register();", 1)
open(path, "w").write(text)
PY
grep -q "CombatTickProbe.register()" "${server_bootstrap}" || { echo "could not register the probe" >&2; exit 2; }

echo "==> compiling once, so the launch below does not race the compiler"
# shellcheck disable=SC2086
./gradlew ${gradle_opts} classes --no-daemon --console=plain -q

[ -f "${run_dir}/server.properties" ] && cp "${run_dir}/server.properties" "${backup_dir}/server.properties"
wrote_properties=1
printf 'eula=true\n' > "${run_dir}/eula.txt"
rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports"
: > "${server_log}"; : > "${state_file}"; : > "${jstat_file}"; rm -f "${jfr_file}" "${summary}" "${out}/live-set.txt" "${out}/gc-request"
# The soak's own files too: the default CAPITAL_OUT is shared between runs, and a second soak would otherwise
# append to the first one's rows and print them.
rm -f "${out}/queue-samples.txt" "${out}/sample-request" "${out}/vmhwm.txt"
server_port="$(python3 -c 'import socket;s=socket.socket();s.bind(("127.0.0.1",0));print(s.getsockname()[1])')"
cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level_name}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
spawn-protection=0
allow-flight=true
view-distance=8
simulation-distance=8
max-players=1
online-mode=false
sync-chunk-writes=false
enable-status=false
max-tick-time=-1
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

wait_for_line() {
    local pattern="$1" timeout_seconds="$2" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        grep -qF -- "${pattern}" "${server_log}" && return 0
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

now() { date +%s.%N; }

# Issue #338. The soak's two helpers write console commands to stdout, like drive_console itself, and everything
# else to files: whatever they print is typed into the server.
#
# Asks the sampler for the drag controller's queue and the live set, and waits for it. The `say` puts the sample's
# place in the server log, so the summary can say how many blocks had been changed when it was taken.
request_sample() {
    local label="$1" waited=0
    echo "say SOAKSAMPLE-${label}"
    printf '%s\n' "${label}" > "${out}/sample-request"
    while [ -e "${out}/sample-request" ] && [ "${waited}" -lt 180 ]; do
        sleep 1
        waited=$((waited + 1))
    done
}

# Places and breaks a cube of hull plating in the empty corner of the hull's voxel bound, soak_cycles times.
# Where the corner is in the shipyard comes from the frame the engine reports: the plan's origin sits at the
# model anchor minus the plan's centre of mass, rounded to the block (the unrounded figure is recorded).
soak() {
    local key="$1" cycle=0 segment=1 placed box_cells
    echo "voidcraftdev inspect ship ${key}"
    if ! wait_for_line 'frame: ShipFrame[' 60; then
        echo "SOAK_NO_FRAME=1" >> "${state_file}"
        return 0
    fi
    placed="$(python3 - "${server_log}" "${soak_com}" "${soak_box}" <<'PY'
import re
import sys

log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
frames = re.findall(r"frame: ShipFrame\[.*?modelAnchor=ModelPoint\[x=(-?[0-9.eE+]+), "
                    r"y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\]", log)
if not frames:
    print("NONE")
    raise SystemExit(0)
anchor = [float(v) for v in frames[-1]]
com = [float(v) for v in sys.argv[2].split()]
box = [int(v) for v in sys.argv[3].split()]
exact = [a - c for a, c in zip(anchor, com)]
origin = [round(v) for v in exact]
cells = [box[i] + origin[i % 3] for i in range(6)]
print(*cells, "|", *("%.3f" % v for v in exact))
PY
)"
    if [ "${placed}" = "NONE" ]; then
        echo "SOAK_NO_ANCHOR=1" >> "${state_file}"
        return 0
    fi
    box_cells="${placed%% |*}"
    echo "SOAK_BOX=${box_cells}" >> "${state_file}"
    echo "SOAK_ORIGIN_EXACT=${placed##*| }" >> "${state_file}"
    while [ "${cycle}" -lt "${soak_cycles}" ]; do
        cycle=$((cycle + 1))
        echo "fill ${box_cells} voidcraft:capital_hull_plate"
        sleep "${soak_pause}"
        echo "fill ${box_cells} minecraft:air"
        sleep "${soak_pause}"
        if [ $((cycle % soak_segment)) -eq 0 ] || [ "${cycle}" -eq "${soak_cycles}" ]; then
            # The sample's collection falls in the window it ends, so every window carries one.
            request_sample "soak-${segment}"
            echo "say MARKER-soak-${segment}"
            echo "SOAK_SEGMENT_${segment}=${cycle}" >> "${state_file}"
            segment=$((segment + 1))
        fi
    done
}

drive_console() {
    wait_for_line 'For help, type' 600 || { echo "stop"; return 0; }
    sleep 5
    # How busy the machine was when the run began and ended (the 1, 5 and 15 minute load averages): the runs
    # share a VM, and a number is hard to read without knowing what else was running.
    echo "LOADAVG_START=$(cut -d' ' -f1-3 /proc/loadavg)" >> "${state_file}"
    echo "T_COMMAND=$(now)" >> "${state_file}"
    if [ "${mode}" = "spawn" ]; then
        echo "voidcraftdev ship spawn ${ship} 0 -60 0"
        built_pattern="spawned as ship#"
    else
        echo "voidcraftdev scenario sandbox ship ${ship} 0 -60 0"
        built_pattern="is yours"
    fi
    if wait_for_line "${built_pattern}" "${build_limit}"; then
        echo "T_BUILT=$(now)" >> "${state_file}"
    else
        echo "BUILD_TIMEOUT=1" >> "${state_file}"
        echo "stop"
        return 0
    fi
    local key
    if [ "${mode}" = "spawn" ]; then
        key="$(sed -n 's/.*spawned as ship#\([0-9]*\).*/\1/p' "${server_log}" | tail -1)"
    else
        key="$(sed -n 's/.*ship \([0-9]*\) to \/voidcraftdev.*/\1/p' "${server_log}" | tail -1)"
    fi
    echo "SHIP_KEY=${key}" >> "${state_file}"
    echo "say MARKER-build"
    # Her pose at rest on her drydock, when she is let go and again after the idle window: a hull that
    # settles or creeps on her pylons shows as a heading, pitch or roll that is not zero and not constant.
    # Every five seconds for the first minute, so a hull that creeps shows how fast it settles.
    local sampled=0
    while [ "${sampled}" -lt "$((idle_seconds > 60 ? 60 : idle_seconds))" ]; do
        echo "voidcraftdev inspect flight ${key}"
        sleep 5
        sampled=$((sampled + 5))
    done
    [ "${idle_seconds}" -gt "${sampled}" ] && sleep "$((idle_seconds - sampled))"
    touch "${out}/gc-request"
    [ "${soak_cycles}" -gt 0 ] && request_sample "idle"
    echo "say MARKER-idle"
    echo "voidcraftdev inspect power ${key}"
    echo "voidcraftdev inspect flight ${key}"
    sleep 6
    [ "${soak_cycles}" -gt 0 ] && soak "${key}"
    for maneuver in up forward yawleft; do
        echo "T_FLY_${maneuver}=$(now)" >> "${state_file}"
        echo "voidcraftdev helm ${key} ${maneuver}"
        sleep "${fly_seconds}"
        echo "voidcraftdev inspect flight ${key}"
        echo "voidcraftdev helm ${key} estop"
        sleep 8
        echo "voidcraftdev inspect flight ${key}"
        sleep 1
        echo "say MARKER-fly-${maneuver}"
    done
    if [ "${mode}" = "spawn" ]; then
        echo "voidcraftdev ship despawn all"
        stopped_pattern="given back"
    else
        echo "voidcraftdev scenario stop"
        stopped_pattern="Cleanup complete"
    fi
    echo "T_STOP=$(now)" >> "${state_file}"
    wait_for_line "${stopped_pattern}" 300 || echo "STOP_TIMEOUT=1" >> "${state_file}"
    echo "T_STOPPED=$(now)" >> "${state_file}"
    echo "LOADAVG_END=$(cut -d' ' -f1-3 /proc/loadavg)" >> "${state_file}"
    echo "say MARKER-stop"
    sleep 3
    echo "stop"
}

# Samples the server JVM: jstat's heap every 5 s, and the process' peak resident set at the end.
sample_server() {
    local pid=""
    local waited=0
    while [ -z "${pid}" ] && [ "${waited}" -lt 900 ]; do
        pid="$(pgrep -f -- "${server_pattern}" | head -1 || true)"
        [ -z "${pid}" ] && { sleep 2; waited=$((waited + 2)); }
    done
    [ -z "${pid}" ] && return 0
    echo "SERVER_PID=${pid}" >> "${state_file}"
    jstat -gc "${pid}" 5000 >> "${jstat_file}" 2>/dev/null &
    local jstat_pid=$!
    while kill -0 "${pid}" 2>/dev/null; do
        awk '/VmHWM/ {print "VMHWM_KB=" $2}' "/proc/${pid}/status" > "${out}/vmhwm.txt" 2>/dev/null || true
        if [ -e "${out}/gc-request" ]; then
            # The live set: what is still reachable after a full collection, once the ship has idled.
            rm -f "${out}/gc-request"
            jcmd "${pid}" GC.run > /dev/null 2>&1 || true
            jstat -gc "${pid}" | tail -1 >> "${out}/live-set.txt" 2>/dev/null || true
        fi
        if [ -e "${out}/sample-request" ]; then
            # Issue #338: how many block-change events the drag controller holds. The class histogram counts
            # only reachable objects, so it runs a full collection first; `Ef` is the one object the engine
            # allocates per queued event (one position, one shared block state, one flag). The collector
            # counters are read before it, so the time the soak spent collecting is not the sampler's own.
            label="$(cat "${out}/sample-request")"
            before="$(jstat -gc "${pid}" | tail -1 | awk '{print $13, $14, $15, $16, $17, $18, $19}')"
            histogram="$(jcmd "${pid}" GC.class_histogram 2>/dev/null || true)"
            after="$(jstat -gc "${pid}" | tail -1 | awk '{printf "%.0f %s", $3 + $4 + $6 + $8, $19}')"
            events="$(printf '%s\n' "${histogram}" | awk '$4 ~ /\.shadow\.Ef$/ {print $2, $3}' | head -1)"
            nodes="$(printf '%s\n' "${histogram}" | awk '$4 == "java.util.concurrent.ConcurrentLinkedQueue$Node" {print $2}' | head -1)"
            vectors="$(printf '%s\n' "${histogram}" | awk '$4 == "org.joml.Vector3i" {print $2}' | head -1)"
            # Fail closed. The `Ef` row is absent when nothing is queued, so an empty queue is a sample; but a
            # histogram that did not come back whole (no `Total` row), or has no queue nodes or no Vector3i in it
            # (a running server always has both), is not a sample of an empty queue, it is no sample at all.
            if printf '%s\n' "${histogram}" | grep -q '^Total' && [ "${nodes:-0}" -gt 0 ] \
                    && [ "${vectors:-0}" -gt 0 ] && [ -n "${before}" ] && [ -n "${after}" ]; then
                echo "${label} ${events:-0 0} ${nodes} ${vectors} ${after} ${before}" >> "${out}/queue-samples.txt"
            else
                echo "${label} FAILED" >> "${out}/queue-samples.txt"
            fi
            rm -f "${out}/sample-request"
        fi
        sleep 2
    done
    kill "${jstat_pid}" 2>/dev/null || true
}

echo "==> ${ship} (${mode}) on a dedicated server, -Xmx${heap}, JFR to ${jfr_file}"
sample_server &
sampler_pid=$!
set +e
# shellcheck disable=SC2086
drive_console | ./gradlew ${gradle_opts} runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true \
    "-Dvoidcraft.runHeap=${heap}" "-Dvoidcraft.runJfr=${jfr_file}" "-Dvoidcraft.capitalDragQueue=${drag_queue}" \
    ${clamp_arg} 2>&1 | tee -a "${server_log}" > /dev/null
gradle_status="${PIPESTATUS[1]}"
set -e
wait "${sampler_pid}" 2>/dev/null || true
sampler_pid=""

python3 - "${out}" "${ship}" "${mode}" "${heap}" "${gradle_status}" "${idle_seconds}" "${fly_seconds}" \
    "${soak_cycles}" "${soak_segment}" "${soak_pause}" "${drag_queue}" <<'PY'
import os, re, subprocess, sys

out, ship, mode, heap, gradle_status, idle, fly = sys.argv[1:8]
soak_cycles, soak_segment, soak_pause, drag_queue = int(sys.argv[8]), int(sys.argv[9]), sys.argv[10], sys.argv[11]
log = open(os.path.join(out, "server.log"), errors="replace").read()
state = dict(line.strip().split("=", 1) for line in open(os.path.join(out, "state.txt")) if "=" in line)
lines = []
failures = []


def say(text):
    lines.append(text)
    print(text)


def check(ok, what):
    say(("ok   " if ok else "FAIL ") + what)
    if not ok:
        failures.append(what)


say(f"# capital hull on a dedicated server: {ship} ({mode})")
say(f"# host: {os.cpu_count()} CPUs, {os.popen('free -g').read().split()[7]} GB RAM, {os.popen('uname -r').read().strip()}")
say(f"# java: {os.popen('java -version 2>&1').read().splitlines()[0]}")
say(f"# server heap -Xmx{heap}; idle window {idle} s; each maneuver held {fly} s")
if soak_cycles > 0:
    say(f"# machine load average (1, 5, 15 min) at the start of the run: {state.get('LOADAVG_START', '?')}; "
        f"at its end: {state.get('LOADAVG_END', '?')}")

check(gradle_status == "0", f"the server exited cleanly (gradle status {gradle_status})")
check("BUILD_TIMEOUT" not in state, "the ship was built within the limit")
check("STOP_TIMEOUT" not in state, "the scenario stopped within five minutes")
if "T_COMMAND" in state and "T_BUILT" in state:
    say(f"setup: {float(state['T_BUILT']) - float(state['T_COMMAND']):.1f} s from the build command to the ship being the player's")
planned = re.search(r"(USS \w+) planned in ([\d.]+) s: (\d+) blocks, (\d+) x (\d+) x (\d+), (\d+) decks, (\d+) components", log)
if planned:
    say(f"plan: {planned.group(1)} planned in {planned.group(2)} s (off the server thread): {int(planned.group(3)):,} blocks, "
        f"{planned.group(4)} x {planned.group(5)} x {planned.group(6)} bounds = "
        f"{int(planned.group(4)) * int(planned.group(5)) * int(planned.group(6)):,} cells, {planned.group(7)} decks, "
        f"{int(planned.group(8)):,} components")
spawned = re.search(r"(USS \w+) spawned as ship#(\d+) at [^:]*: (\d+) components discovered", log)
if spawned:
    say(f"spawn: {spawned.group(1)} ship#{spawned.group(2)}: {int(spawned.group(3)):,} components discovered")
for needle in ("settled:", "interior doors automatic", "bus A and bus B run apart"):
    hit = next((l for l in log.splitlines() if needle in l), None)
    if hit:
        say("beat: " + re.sub(r"^.*?\] ", "", hit)[:200])

say("")
say("server ticks by window (whole server tick: vanilla + Valkyrien Skies' server-thread work + Voidcraft):")
say(f"{'window':16s} {'ticks':>7s} {'mean':>8s} {'p50':>8s} {'p95':>8s} {'p99':>8s} {'max':>9s}  (ms)")
windows = {}
for m in re.finditer(r"COMBATTICK window=(\S+) ticks=(\d+) meanms=([\d.]+) p50ms=([\d.]+) p95ms=([\d.]+) p99ms=([\d.]+) maxms=([\d.]+)", log):
    windows[m.group(1)] = m.groups()[1:]
    say(f"{m.group(1):16s} {m.group(2):>7s} {m.group(3):>8s} {m.group(4):>8s} {m.group(5):>8s} {m.group(6):>8s} {m.group(7):>9s}")
check("idle" in windows, "the idle window was measured")
check(all(f"fly-{m}" in windows for m in ("up", "forward", "yawleft")), "the three maneuver windows were measured")

poses = re.findall(r"\[(\d\d:\d\d:\d\d)\][^\n]*\b9 pose: at \(([-\d.]+), ([-\d.]+), ([-\d.]+)\) heading ([-\d.]+) pitch ([-+\d.]+) roll ([-+\d.]+) deg", log)
say("")
say("pose at rest on her drydock (inspect flight line 9, every 5 s from the moment she is let go, before any helm command):")
for when, x, y, z, heading, pitch, roll in poses[:16]:
    say(f"  {when} at ({x}, {y}, {z}) heading {heading} pitch {pitch} roll {roll} deg")
say("")
heap_used = heap_cap = 0.0
gc_count = 0
gc_time = 0.0
rows = [l.split() for l in open(os.path.join(out, "jstat.txt")) if l.strip() and not l.startswith("S0C")]
for r in rows:
    try:
        s0c, s1c, s0u, s1u, ec, eu, oc, ou = (float(x) for x in r[:8])
        heap_used = max(heap_used, s0u + s1u + eu + ou)
        heap_cap = max(heap_cap, s0c + s1c + ec + oc)
        gc_count = int(float(r[14])) + int(float(r[16])) if len(r) > 16 else gc_count
        gc_time = float(r[-1])
    except (ValueError, IndexError):
        continue
vmhwm = 0
try:
    vmhwm = int(open(os.path.join(out, "vmhwm.txt")).read().split("=")[1])
except (OSError, ValueError, IndexError):
    pass
say(f"heap: peak used {heap_used / 1024:.0f} MB, peak committed {heap_cap / 1024:.0f} MB of -Xmx{heap}; "
    f"{gc_count} collections, {gc_time:.1f} s total GC time (jstat, 5 s samples)")
say(f"process: peak resident set {vmhwm / 1024:.0f} MB")
try:
    live = open(os.path.join(out, "live-set.txt")).read().split()
    live_used = sum(float(live[i]) for i in (2, 3, 5, 7)) / 1024
    say(f"live set: {live_used:.0f} MB reachable after a full collection, with the ship idle")
except (OSError, ValueError, IndexError):
    say("(no live-set sample)")

def seconds_of(window):
    # The probe logs "[HH:MM:SS] ... COMBATTICK window=<name>" when a window closes.
    m = re.search(r"\[(\d\d):(\d\d):(\d\d)\][^\n]*COMBATTICK window=" + window + r" ", log)
    return int(m.group(1)) * 3600 + int(m.group(2)) * 60 + int(m.group(3)) if m else None


def in_window(seconds, window_from, window_to):
    """Whether a time of day falls in a window, for a run that crosses midnight too (the stamps are times of day)."""
    if window_to < window_from:
        window_to += 86400
    middle = (window_from + window_to) / 2
    seconds += 86400 * round((middle - seconds) / 86400)
    return window_from <= seconds <= window_to


jfr = os.path.join(out, "server.jfr")
jfr_text = None


def thread_cpu(window_from, window_to, title):
    """Per-thread CPU of the samples that fall in a window, from the recording's jdk.ThreadCPULoad events."""
    global jfr_text
    if not os.path.exists(jfr) or window_from is None or window_to is None:
        say(f"(no JFR recording was written, or {title} was not closed)")
        return
    try:
        if jfr_text is None:
            jfr_text = subprocess.run(["jfr", "print", "--events", "jdk.ThreadCPULoad", jfr], capture_output=True,
                                      text=True, errors="replace").stdout
        loads = {}
        for block in jfr_text.split("jdk.ThreadCPULoad")[1:]:
            thread = re.search(r'eventThread = "([^"]*)"', block)
            user = re.search(r"user = ([\d.]+)\s*%", block)
            system = re.search(r"system = ([\d.]+)\s*%", block)
            when = re.search(r"startTime = (\d\d):(\d\d):(\d\d)", block)
            if thread and user and system and when:
                seconds = int(when.group(1)) * 3600 + int(when.group(2)) * 60 + int(when.group(3))
                if in_window(seconds, window_from, window_to):
                    loads.setdefault(thread.group(1), []).append(float(user.group(1)) + float(system.group(1)))
        say("")
        say(f"thread CPU in {title} (JFR jdk.ThreadCPULoad, percent of one core, mean of the samples; top 10):")
        top = sorted(loads.items(), key=lambda kv: -sum(kv[1]) / len(kv[1]))[:10]
        for name, values in top:
            if soak_cycles == 0:
                # What a run without the soak has always printed.
                say(f"  {name:48s} mean {sum(values) / len(values):6.1f} %  max {max(values):6.1f} %  "
                    f"({len(values)} samples)")
                continue
            ordered = sorted(values)
            p50 = ordered[len(ordered) // 2]
            p95 = ordered[min(len(ordered) - 1, int(len(ordered) * 0.95))]
            say(f"  {name:48s} mean {sum(values) / len(values):6.1f} %  p50 {p50:6.1f} %  p95 {p95:6.1f} %  "
                f"max {max(values):6.1f} %  ({len(values)} samples)")
    except OSError as error:
        say(f"(JFR summary unavailable: {error})")


thread_cpu(seconds_of("build"), seconds_of("idle"), "the idle window")

exec_text = None


def controller_samples(window_from, window_to, title):
    """Java execution samples in a window: how many sit inside the drag controller's physTick, by thread."""
    global exec_text
    if not os.path.exists(jfr) or window_from is None or window_to is None:
        return
    try:
        if exec_text is None:
            exec_text = subprocess.run(["jfr", "print", "--events", "jdk.ExecutionSample", "--stack-depth", "24", jfr],
                                       capture_output=True, text=True, errors="replace").stdout
        per_thread = {}
        inside = {}
        for block in exec_text.split("jdk.ExecutionSample")[1:]:
            when = re.search(r"startTime = (\d\d):(\d\d):(\d\d)", block)
            thread = re.search(r'sampledThread = "([^"]*)"', block)
            if not (when and thread):
                continue
            seconds = int(when.group(1)) * 3600 + int(when.group(2)) * 60 + int(when.group(3))
            if not in_window(seconds, window_from, window_to):
                continue
            name = thread.group(1)
            per_thread[name] = per_thread.get(name, 0) + 1
            if "shadow.Eh.physTick" in block:
                inside[name] = inside.get(name, 0) + 1
        total_inside = sum(inside.values())
        say("")
        say(f"execution samples in {title} (JFR profile settings, one every 10 ms of running Java; top 6 threads):")
        for name, count in sorted(per_thread.items(), key=lambda kv: -kv[1])[:6]:
            say(f"  {name:48s} {count:7d} samples ({count * 10 / 1000:7.1f} s), {inside.get(name, 0)} inside the"
                f" drag controller's physTick")
        say(f"  samples inside the drag controller's physTick, all threads: {total_inside}")
    except OSError as error:
        say(f"(JFR execution samples unavailable: {error})")


if soak_cycles > 0:
    controller_samples(seconds_of("build"), seconds_of("idle"), "the idle window")

if soak_cycles > 0:
    say("")
    say(f"# soak (Issue #338): {soak_cycles} place-and-break cycles of a 12-cell cube of voidcraft:capital_hull_plate, "
        f"a sample every {soak_segment} cycles, {soak_pause} s after each fill; the drag queue drain is {drag_queue}")
    if "SOAK_NO_FRAME" in state or "SOAK_NO_ANCHOR" in state:
        check(False, "the soak found the ship's frame and anchor")
    else:
        say(f"soak box (shipyard cells): {state.get('SOAK_BOX', '?')}; plan origin before rounding: "
            f"{state.get('SOAK_ORIGIN_EXACT', '?')}")
    # Blocks changed so far at each sample: the sum of every "Successfully filled N block(s)" reply above the
    # sample's `say SOAKSAMPLE-<label>` line. A fill that changed nothing says so and adds nothing.
    changed_at = {}
    changed = 0
    for line in log.splitlines():
        filled = re.search(r"Successfully filled (\d+) block", line)
        if filled:
            changed += int(filled.group(1))
        sample = re.search(r"SOAKSAMPLE-(\S+)", line)
        if sample and sample.group(1) not in changed_at:
            changed_at[sample.group(1)] = changed
    fills = re.findall(r"Successfully filled (\d+) block", log)
    refused = len(re.findall(r"No blocks were filled|That position is not loaded|out of the world", log))
    check(len(fills) > 0 and refused == 0,
          f"every fill reached the ship ({len(fills)} replies with blocks changed, {refused} refused or empty)")
    rows = []
    sample_failures = 0
    for line in open(os.path.join(out, "queue-samples.txt"), errors="replace") if os.path.exists(
            os.path.join(out, "queue-samples.txt")) else []:
        fields = line.split()
        if len(fields) == 14:
            rows.append(fields)
        else:
            sample_failures += 1
    say(f"{'sample':10s} {'blocks changed':>15s} {'queued events':>14s} {'queue MB':>9s} {'added/change':>13s} "
        f"{'live set MB':>12s} {'young GCs':>10s} {'young s':>8s} {'GC s':>6s}")
    say("  (queued events: live `Ef` objects after a forced full collection; queue MB: 72 bytes an event, the `Ef`, its"
        " queue node and its position at 24 bytes each; added/change: events added since the first sample per block"
        " changed since it; young GCs, young s (jstat YGCT) and GC s (all collectors, GCT): since the previous"
        " sample, not counting the forced collection)")
    previous = None
    first = None
    for label, events, event_bytes, nodes, vectors, used_kb, gct_after, ygc, ygct, fgc, fgct, cgc, cgct, gct in rows[:40]:
        total = changed_at.get(label, 0)
        first = (int(events), total) if first is None else first
        per = "" if total <= first[1] else f"{(int(events) - first[0]) / (total - first[1]):.3f}"
        young = "" if previous is None else f"{int(ygc) - previous[0]}"
        young_s = "" if previous is None else f"{float(ygct) - previous[2]:.2f}"
        gc_s = "" if previous is None else f"{float(gct) - previous[1]:.2f}"
        say(f"{label:10s} {total:>15,d} {int(events):>14,d} {int(events) * 72 / 1048576:>9.1f} {per:>13s} "
            f"{int(used_kb) / 1024:>12.0f} {young:>10s} {young_s:>8s} {gc_s:>6s}")
        previous = (int(ygc), float(gct_after), float(ygct))
    if len(rows) >= 2:
        # jstat's counters at the first and last sample: the full collections are the ones the sampler forces (one
        # per histogram, and one GC.run for the live set); the young collections and the concurrent cycles (G1's
        # remark and cleanup pauses, counted apart) are the run's own.
        f0, f1 = rows[0], rows[-1]
        say(f"collectors over the soak (jstat, first to last sample): young {int(f1[7]) - int(f0[7])} collections, "
            f"{float(f1[8]) - float(f0[8]):.2f} s; concurrent {int(f1[11]) - int(f0[11])} cycles, "
            f"{float(f1[12]) - float(f0[12]):.2f} s; full {int(f1[9]) - int(f0[9])} (the sampler forces one per "
            f"sample), {float(f1[10]) - float(f0[10]):.2f} s")
    if rows:
        last = rows[-1]
        say(f"queue at the end: {int(last[1]):,} events ({int(last[1]) * 72 / 1048576:.1f} MB; "
            f"{int(last[3]):,} queue nodes, {int(last[4]):,} Vector3i in the heap)")
    check(len(rows) == 1 + (soak_cycles + soak_segment - 1) // soak_segment and sample_failures == 0,
          f"a sample was taken at the start and after each of the {(soak_cycles + soak_segment - 1) // soak_segment}"
          f" segments, and each came back whole (got {len(rows)}, {sample_failures} failed)")
    # Fail closed, so an undrained arm cannot look drained because the sampler saw nothing: the `Ef` objects must
    # account for the queue's own nodes (a renamed event class shows as nodes with no events), the `off` arm's
    # queue must have grown by the blocks changed, and the `on` arm's must never have held more than one pass.
    unaccounted = [r[0] for r in rows if int(r[3]) - int(r[1]) > 10_000]
    check(not unaccounted, "the live `Ef` objects account for the queue's nodes in every sample"
          + (f" (not at {', '.join(unaccounted)}: a renamed event class?)" if unaccounted else ""))
    if drag_queue == "off" and len(rows) >= 2:
        grown = int(rows[-1][1]) - int(rows[0][1])
        blocks = changed_at.get(rows[-1][0], 0) - changed_at.get(rows[0][0], 0)
        check(blocks > 0 and grown >= 0.99 * blocks,
              f"with the drain off the queue grew by the blocks changed ({grown:,} events for {blocks:,} blocks)")
    if drag_queue == "on":
        over = [r[0] for r in rows if int(r[1]) > 32768]
        check(not over, "with the drain on no sample held more than one pass's budget (32,768 events)"
              + (f" (over at {', '.join(over)})" if over else ""))
    check(re.search(r"VS PHYSICS THREAD CRASHED", log) is None, "the engine's physics thread did not crash")
    # The soak means something only if the controller was switched off: with it on, the engine empties the queue
    # itself, and an `on` arm that "drained" would be the engine's drain, not the adapter's.
    switched_off = len(re.findall(r"ADR-0082: Valkyrien Skies aerodynamics off for", log))
    check(switched_off >= 1, f"the adapter switched a capital hull's aerodynamics off ({switched_off} time(s))")
    if drag_queue == "on":
        check("draining the disabled drag controller's block-change queue" in log,
              "the adapter attached to the disabled controller's queue")
    last_segment = (soak_cycles + soak_segment - 1) // soak_segment
    thread_cpu(seconds_of("idle"), seconds_of(f"soak-{last_segment}"), "the whole soak")
    controller_samples(seconds_of("idle"), seconds_of(f"soak-{last_segment}"), "the whole soak")
    drains = re.findall(r"ADR-0082 Amendment 2: \S+ drained (\d+) block-change events in the last (\d+) ticks "
                        r"\(most in one tick (\d+), limit reached (\d+) times, (\d+) drained in all\); the (\d+) "
                        r"ticks that removed any took (\d+) us on average and (\d+) us at most", log)
    if drains:
        say("")
        say("the drain's own lines (one a minute while it removes anything): events / ticks / most in one tick / "
            "budget hit / total / ticks with events / mean us / max us")
        for d in drains[:12]:
            say("  " + " / ".join(d))
    elif drag_queue == "on":
        say("(no drain summary line in the log: it logs one a minute while the queue has events to remove)")

for reject in (r"unexpected error:", r"Exception in server tick loop", r"NoClassDefFoundError", r"Failed to start the minecraft server"):
    check(re.search(reject, log) is None, f"no '{reject}' in the server log")
open(os.path.join(out, "summary.txt"), "w").write("\n".join(lines) + "\n")
sys.exit(1 if failures else 0)
PY
status=$?
echo "==> summary in ${summary}"
exit "${status}"
