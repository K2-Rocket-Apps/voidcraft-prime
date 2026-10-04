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
./gradlew classes --no-daemon --console=plain -q

[ -f "${run_dir}/server.properties" ] && cp "${run_dir}/server.properties" "${backup_dir}/server.properties"
wrote_properties=1
printf 'eula=true\n' > "${run_dir}/eula.txt"
rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports"
: > "${server_log}"; : > "${state_file}"; : > "${jstat_file}"; rm -f "${jfr_file}" "${summary}" "${out}/live-set.txt" "${out}/gc-request"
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

drive_console() {
    wait_for_line 'For help, type' 600 || { echo "stop"; return 0; }
    sleep 5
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
    echo "say MARKER-idle"
    echo "voidcraftdev inspect power ${key}"
    echo "voidcraftdev inspect flight ${key}"
    sleep 6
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
        sleep 2
    done
    kill "${jstat_pid}" 2>/dev/null || true
}

echo "==> ${ship} (${mode}) on a dedicated server, -Xmx${heap}, JFR to ${jfr_file}"
sample_server &
sampler_pid=$!
set +e
drive_console | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true \
    "-Dvoidcraft.runHeap=${heap}" "-Dvoidcraft.runJfr=${jfr_file}" ${clamp_arg} 2>&1 | tee -a "${server_log}" > /dev/null
gradle_status="${PIPESTATUS[1]}"
set -e
wait "${sampler_pid}" 2>/dev/null || true
sampler_pid=""

python3 - "${out}" "${ship}" "${mode}" "${heap}" "${gradle_status}" "${idle_seconds}" "${fly_seconds}" <<'PY'
import os, re, subprocess, sys

out, ship, mode, heap, gradle_status, idle, fly = sys.argv[1:8]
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


idle_from, idle_to = seconds_of("build"), seconds_of("idle")
jfr = os.path.join(out, "server.jfr")
if os.path.exists(jfr) and idle_from is not None and idle_to is not None:
    try:
        text = subprocess.run(["jfr", "print", "--events", "jdk.ThreadCPULoad", jfr], capture_output=True, text=True,
                              errors="replace").stdout
        loads = {}
        for block in text.split("jdk.ThreadCPULoad")[1:]:
            thread = re.search(r'eventThread = "([^"]*)"', block)
            user = re.search(r"user = ([\d.]+)\s*%", block)
            system = re.search(r"system = ([\d.]+)\s*%", block)
            when = re.search(r"startTime = (\d\d):(\d\d):(\d\d)", block)
            if thread and user and system and when:
                seconds = int(when.group(1)) * 3600 + int(when.group(2)) * 60 + int(when.group(3))
                if idle_from <= seconds <= idle_to:
                    loads.setdefault(thread.group(1), []).append(float(user.group(1)) + float(system.group(1)))
        say("")
        say("thread CPU in the idle window (JFR jdk.ThreadCPULoad, percent of one core, mean of the samples; top 10):")
        top = sorted(loads.items(), key=lambda kv: -sum(kv[1]) / len(kv[1]))[:10]
        for name, values in top:
            say(f"  {name:48s} mean {sum(values) / len(values):6.1f} %  max {max(values):6.1f} %  ({len(values)} samples)")
    except OSError as error:
        say(f"(JFR summary unavailable: {error})")
else:
    say("(no JFR recording was written, or the idle window was not closed)")

for reject in (r"unexpected error:", r"Exception in server tick loop", r"NoClassDefFoundError", r"Failed to start the minecraft server"):
    check(re.search(reject, log) is None, f"no '{reject}' in the server log")
open(os.path.join(out, "summary.txt"), "w").write("\n".join(lines) + "\n")
sys.exit(1 if failures else 0)
PY
status=$?
echo "==> summary in ${summary}"
exit "${status}"
