#!/usr/bin/env bash
#
# Plan Phase 11a (ADR-0132, the proposed ADR-0120 Amendment 1): what N Halcyon-class solo craft cost a real dedicated
# server, measured before any Solo Skirmish match code exists. It follows scripts/capital-hull-server-compare.sh's
# method, and no client is involved:
#
#   1. A fresh superflat world on a headless dedicated server (JDK 17, the heap below), with a G1 log and a Java Flight
#      Recording.
#   2. The console spawns N Halcyons with the developer `ship spawn`, one after another, in a column along +Z (each
#      build surveys its own arena, about 60 m apart), bows to +Z, on the ground of the superflat overworld. Each
#      spawn's time from command to "spawned as ship#" is recorded. Setup is the first command to the last ship: the
#      sum of sequential dev spawns, which is not ADR-0120 D6's match staging (MatchRuntime, from arena ready to the
#      first command accepted, in voidcraft:space); the summary says so.
#   3. Windows of server ticks, each closed by a `say MARKER-<name>`, which CombatTickProbe (copied in for the run
#      and taken out again, as the other harnesses do) logs:
#      - build: the spawns, with the staging ticks (#473's class);
#      - idle: every ship standing;
#      - fire: every ship fires both bow phaser arrays through the Tactical pipeline's server seat, one command per
#        tick (a second dev fire in the same tick would supersede the first), round after round. A dev fire of a
#        weapon mount fires along the array's own facing, so ship i fires at ship i+1 and the last ship fires into
#        space; the summary counts how many commands the pipeline APPLIED;
#      - fly: every ship flies forward on the dev Helm, then an emergency stop;
#      - despawn: `ship despawn all`.
#      For each window the probe logs ticks, mean, p50, p95, p99, max and the ticks over 1,000 ms. A warmup window
#      (boot and the forceloaded chunks) comes first and is reported apart from the gates.
#   4. jstat samples the heap every 5 s. The G1 log's pauses are placed in the window they fell in by wall clock, so
#      a tick over a second can be read against the collections of its window.
#
# Gates (ADR-0132 "Gates"): staging tick under 1,000 ms; setup at most 90 s; server tick p95 at most 50 ms; no tick
# over 1,000 ms (ADR-0132 asks it of a 15-minute match; this run is a few minutes). They are printed as MET or NOT MET. They are decided only on the reference server (the R710) and in a
# real-client run: a number from any other host is labelled with that host and decides nothing. Per-observer bandwidth
# needs a client and is not measured here.
#
# Usage: scripts/solo-skirmish-measure.sh <hull count, 2 to 6>
#   (6 is ShipSpawnService.MAX_SPAWNED, the developer spawn's own cap; the plan's 8-hull run needs the cap raised or
#   the match runtime itself, and is not offered here.)
# Environment:
#   SKIRMISH_HEAP          server -Xmx (default 4G; recorded with the numbers)
#   SKIRMISH_IDLE_SECONDS  idle window (default 60)
#   SKIRMISH_FIRE_SECONDS  fire window (default 30)
#   SKIRMISH_FLY_SECONDS   how long the forward burn is held (default 8)
#   SKIRMISH_OUT           output directory (default build/reports/solo-skirmish/<count>)
#   SKIRMISH_GRADLE_OPTS   extra options for both Gradle invocations, e.g. --offline (default none)
#   SKIRMISH_REPORT_ONLY   1 to write the summary again from a run already in SKIRMISH_OUT, starting no server
# Exit: 0 when the server exited cleanly, every ship spawned, every window was measured and the despawn finished; 1
# otherwise. Gates do not set the exit status: they are data for the owner's decision, not this script's.

set -euo pipefail

count="${1:-}"
[[ "${count}" =~ ^[2-6]$ ]] || { echo "usage: $0 <hull count, 2 to 6>" >&2; exit 2; }

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

heap="${SKIRMISH_HEAP:-4G}"
idle_seconds="${SKIRMISH_IDLE_SECONDS:-60}"
fire_seconds="${SKIRMISH_FIRE_SECONDS:-30}"
fly_seconds="${SKIRMISH_FLY_SECONDS:-8}"
out="${SKIRMISH_OUT:-${repository_root}/build/reports/solo-skirmish/${count}}"
gradle_opts="${SKIRMISH_GRADLE_OPTS:-}"
[[ "${heap}" =~ ^[0-9]{1,5}[mMgG]$ ]] || { echo "SKIRMISH_HEAP must look like 4G" >&2; exit 2; }
[[ "${out}" =~ ^[A-Za-z0-9_./-]+$ ]] || { echo "SKIRMISH_OUT may hold only A-Z a-z 0-9 _ . / - (the JVM flags refuse others)" >&2; exit 2; }
for value in "${idle_seconds}" "${fire_seconds}" "${fly_seconds}"; do
    [[ "${value}" =~ ^[0-9]{1,4}$ ]] || { echo "the SKIRMISH_*_SECONDS must be whole seconds" >&2; exit 2; }
done

run_dir="run"
level_name="voidcraft-solo-skirmish"
server_log="${out}/server.log"
state_file="${out}/state.txt"
jstat_file="${out}/jstat.txt"
gc_log="${out}/gc.log"
jfr_file="${out}/server.jfr"
summary="${out}/summary.txt"
probe_src="verification/issue-171-combat-scenario/CombatTickProbe.java.txt"
probe_dst="modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/CombatTickProbe.java"
server_bootstrap="modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java"
server_pattern="-Dfabric.dli.config=${repository_root}/.gradle/loom-cache/launch.cfg -Dfabric.dli.env=server"
spacing=60

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }

if [ "${SKIRMISH_REPORT_ONLY:-}" = "1" ]; then
    [ -f "${state_file}" ] && [ -f "${server_log}" ] || { echo "no run in ${out} to report" >&2; exit 2; }
    gradle_status="$(sed -n 's/^GRADLE_STATUS=//p' "${state_file}" | tail -1)"
    gradle_status="${gradle_status:-0}"
else
mkdir -p "${out}" "${run_dir}"
backup_dir="$(mktemp -d)"
sampler_pid=""

restore() {
    set +e
    [ -n "${sampler_pid}" ] && kill "${sampler_pid}" 2>/dev/null
    pkill -f -- "${server_pattern}" 2>/dev/null
    rm -f "${probe_dst}"
    [ -f "${backup_dir}/server-bootstrap" ] && cp "${backup_dir}/server-bootstrap" "${server_bootstrap}"
    [ -f "${backup_dir}/eula.txt" ] && cp "${backup_dir}/eula.txt" "${run_dir}/eula.txt"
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
[ -f "${run_dir}/eula.txt" ] && cp "${run_dir}/eula.txt" "${backup_dir}/eula.txt"
printf 'eula=true\n' > "${run_dir}/eula.txt"
rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports"
: > "${server_log}"; : > "${state_file}"; : > "${jstat_file}"; rm -f "${gc_log}" "${jfr_file}" "${summary}"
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

wait_for_count() {
    local pattern="$1" wanted="$2" timeout_seconds="$3" failure="${4:-}" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        [ "$(grep -cE -- "${pattern}" "${server_log}" || true)" -ge "${wanted}" ] && return 0
        # A spawn that failed or was refused says so at once; waiting out the limit would only cost the run.
        [ -n "${failure}" ] && grep -qE -- "${failure}" "${server_log}" && return 1
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

now() { date +%s.%N; }

# The component keys of a ship's phaser arrays, from its `inspect component` reply: only lines after the given line
# of the log, once the reply's own header has arrived, so a late reply is never read as the previous ship's.
phasers_of() {
    local after="$1" waited=0
    while [ "${waited}" -lt 30 ]; do
        tail -n "+$((after + 1))" "${server_log}" | grep -q 'components of voidcraft:weapon/phaser_array' && break
        sleep 1
        waited=$((waited + 1))
    done
    tail -n "+$((after + 1))" "${server_log}" | python3 -c '
import re, sys
keys = [m.group(1) for m in (re.search(r"component#(\d+) voidcraft:weapon/phaser_array ", l) for l in sys.stdin) if m]
print(" ".join(keys))
'
}

drive_console() {
    wait_for_count 'For help, type' 1 600 || { echo "stop"; return 0; }
    sleep 5
    echo "LOADAVG_START=$(cut -d' ' -f1-3 /proc/loadavg)" >> "${state_file}"
    echo "forceload add -64 -64 64 $((count * spacing + 96))"
    # The forced chunks are generated in the warmup window, not the build window.
    sleep 15
    echo "say MARKER-warmup"
    echo "T_COMMAND=$(now)" >> "${state_file}"
    local i=0
    while [ "${i}" -lt "${count}" ]; do
        echo "T_SPAWN_${i}=$(now)" >> "${state_file}"
        echo "voidcraftdev ship spawn halcyon 0 -60 $((i * spacing))"
        if wait_for_count 'Halcyon spawned as ship#[0-9]+' "$((i + 1))" 600 \
                '\(Halcyon\) failed:|is still being built|spawned ships already stand'; then
            echo "T_SPAWNED_${i}=$(now)" >> "${state_file}"
        else
            echo "SPAWN_TIMEOUT=${i}" >> "${state_file}"
            echo "stop"
            return 0
        fi
        i=$((i + 1))
    done
    echo "T_BUILT=$(now)" >> "${state_file}"
    echo "say MARKER-build"
    local keys
    keys="$(grep -oE 'Halcyon spawned as ship#[0-9]+' "${server_log}" | grep -oE '[0-9]+$' | tr '\n' ' ')"
    echo "SHIP_KEYS=${keys}" >> "${state_file}"
    sleep "${idle_seconds}"
    echo "say MARKER-idle"
    # The bow arrays of each ship, read from the server's own registry, one ship at a time.
    local -a ships
    read -r -a ships <<< "${keys}"
    local index
    local before
    for index in "${!ships[@]}"; do
        before="$(wc -l < "${server_log}")"
        echo "voidcraftdev inspect component ${ships[$index]} voidcraft:weapon/phaser_array"
        echo "PHASERS_${index}=$(phasers_of "${before}")" >> "${state_file}"
    done
    echo "say MARKER-inspect"
    echo "T_FIRE=$(now)" >> "${state_file}"
    local started
    started="$(date +%s)"
    while [ "$(($(date +%s) - started))" -lt "${fire_seconds}" ]; do
        for index in "${!ships[@]}"; do
            local mount
            for mount in $(sed -n "s/^PHASERS_${index}=//p" "${state_file}"); do
                echo "voidcraftdev fire ${ships[$index]} ${mount}"
                # One dev fire per tick: a second in the same tick reopens the developer seat and supersedes it.
                sleep 0.1
            done
        done
    done
    echo "say MARKER-fire"
    for index in "${!ships[@]}"; do
        echo "voidcraftdev helm ${ships[$index]} forward"
    done
    sleep "${fly_seconds}"
    for index in "${!ships[@]}"; do
        echo "voidcraftdev helm ${ships[$index]} estop"
    done
    sleep 8
    echo "say MARKER-fly"
    echo "T_DESPAWN=$(now)" >> "${state_file}"
    echo "voidcraftdev ship despawn all"
    if wait_for_count 'SPAWN spawned ship [0-9]+ \(Halcyon\) despawned' "${count}" 300; then
        echo "T_DESPAWNED=$(now)" >> "${state_file}"
    else
        echo "DESPAWN_TIMEOUT=1" >> "${state_file}"
    fi
    echo "say MARKER-despawn"
    echo "LOADAVG_END=$(cut -d' ' -f1-3 /proc/loadavg)" >> "${state_file}"
    sleep 3
    echo "stop"
}

sample_server() {
    local pid="" waited=0
    while [ -z "${pid}" ] && [ "${waited}" -lt 900 ]; do
        pid="$(pgrep -f -- "${server_pattern}" | head -1 || true)"
        [ -z "${pid}" ] && { sleep 2; waited=$((waited + 2)); }
    done
    [ -z "${pid}" ] && return 0
    jstat -gc "${pid}" 5000 >> "${jstat_file}" 2>/dev/null &
    local jstat_pid=$!
    while kill -0 "${pid}" 2>/dev/null; do
        sleep 2
    done
    kill "${jstat_pid}" 2>/dev/null || true
}

echo "==> ${count} Halcyons on a dedicated server, -Xmx${heap}, G1 log to ${gc_log}"
sample_server &
sampler_pid=$!
set +e
# shellcheck disable=SC2086
drive_console | ./gradlew ${gradle_opts} runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true \
    "-Dvoidcraft.runHeap=${heap}" "-Dvoidcraft.runJfr=${jfr_file}" "-Dvoidcraft.runGcLog=${gc_log}" 2>&1 \
    | tee -a "${server_log}" > /dev/null
gradle_status="${PIPESTATUS[1]}"
echo "GRADLE_STATUS=${gradle_status}" >> "${state_file}"
set -e
wait "${sampler_pid}" 2>/dev/null || true
sampler_pid=""

fi

python3 - "${out}" "${count}" "${heap}" "${gradle_status}" "${idle_seconds}" "${fire_seconds}" "${fly_seconds}" \
    "${java_bin}" <<'PY'
import datetime, os, re, sys

out, count, heap, gradle_status, idle, fire, fly, java_bin = sys.argv[1:9]
count = int(count)
log = open(os.path.join(out, "server.log"), errors="replace").read()
state = dict(l.strip().split("=", 1) for l in open(os.path.join(out, "state.txt")) if "=" in l)
lines, failures = [], []

def say(text):
    lines.append(text)
    print(text)

def check(ok, what):
    say(("ok   " if ok else "FAIL ") + what)
    if not ok:
        failures.append(what)

def gate(ok, what):
    say(("MET     " if ok else "NOT MET ") + what)

say(f"# {count} Halcyon-class solo craft on a dedicated server (plan Phase 11a, ADR-0132)")
say(f"# host: {os.cpu_count()} CPUs, {os.popen('free -g').read().split()[7]} GB RAM, {os.popen('uname -r').read().strip()}")
say(f"# java: {next((l for l in os.popen(java_bin + ' -version 2>&1').read().splitlines() if 'version' in l), '?')}")
say(f"# server heap -Xmx{heap}; idle {idle} s; fire {fire} s; forward burn {fly} s")
say(f"# load average (1, 5, 15 min) at the start: {state.get('LOADAVG_START', '?')}; at the end: "
    f"{state.get('LOADAVG_END', '?')}")
check(gradle_status == "0", f"the server exited cleanly (gradle status {gradle_status})")
check("SPAWN_TIMEOUT" not in state, f"all {count} ships spawned")
check("DESPAWN_TIMEOUT" not in state, "every ship was despawned")

setup = None
if "T_COMMAND" in state and "T_BUILT" in state:
    setup = float(state["T_BUILT"]) - float(state["T_COMMAND"])
    each = [float(state[f"T_SPAWNED_{i}"]) - float(state[f"T_SPAWN_{i}"]) for i in range(count)
            if f"T_SPAWNED_{i}" in state]
    say(f"setup: {setup:.1f} s for {count} ships; each spawn " + ", ".join(f"{v:.1f}" for v in each) + " s "
        "(sequential developer spawns on the overworld's ground, up to 1 s of polling each; not ADR-0120 D6's "
        "match staging in voidcraft:space)")
if "T_DESPAWN" in state and "T_DESPAWNED" in state:
    say(f"despawn: {float(state['T_DESPAWNED']) - float(state['T_DESPAWN']):.1f} s")
arrays = sum(len(state.get(f'PHASERS_{i}', '').split()) for i in range(count))
outcomes = re.findall(r"voidcraftdev station command: \S*weapon\.\S+ for component#\d+ on ship#\d+ was (\w+)(?:, (\w+))?",
                      log)
applied = sum(1 for status, _ in outcomes if status == "APPLIED")
others = {}
for status, reason in outcomes:
    if status != "APPLIED":
        others[f"{status} {reason}".strip()] = others.get(f"{status} {reason}".strip(), 0) + 1
say(f"fire: {arrays} arrays found; {len(outcomes)} fire commands answered by the pipeline, {applied} APPLIED"
    + ("; " + ", ".join(f"{k} {v}" for k, v in sorted(others.items())) if others else "")
    + f"; {len(re.findall('Unknown or incomplete command|Incorrect argument', log))} console commands not parsed. "
    "Each array fires along its own facing: ship i at ship i+1, the last ship into space.")
check(arrays == 2 * count, f"both phaser arrays of every ship were found ({arrays} of {2 * count})")
check(applied > 0, "the pipeline applied fire commands in the fire window")

say("")
say("server ticks by window (the whole server tick):")
say(f"{'window':10s} {'ticks':>7s} {'mean':>8s} {'p50':>8s} {'p95':>8s} {'p99':>8s} {'max':>9s} {'>1s':>4s}  (ms)")
windows = {}
pattern = (r"\[(\d\d):(\d\d):(\d\d)\][^\n]*COMBATTICK window=(\S+) ticks=(\d+) meanms=([\d.]+) p50ms=([\d.]+) "
           r"p95ms=([\d.]+) p99ms=([\d.]+) maxms=([\d.]+) over1000ms=(\d+)")
for m in re.finditer(pattern, log):
    name = m.group(4)
    windows[name] = {"end": int(m.group(1)) * 3600 + int(m.group(2)) * 60 + int(m.group(3)),
                     "p95": float(m.group(8)), "max": float(m.group(10)), "over": int(m.group(11))}
    say(f"{name:10s} {m.group(5):>7s} {m.group(6):>8s} {m.group(7):>8s} {m.group(8):>8s} {m.group(9):>8s} "
        f"{m.group(10):>9s} {m.group(11):>4s}")
for name in ("warmup", "build", "idle", "inspect", "fire", "fly", "despawn"):
    check(name in windows, f"the {name} window was measured")

# The G1 log's pauses, placed in the window they fell in by wall clock: a window runs from the previous marker's
# second to its own. A tick over a second is read against its window's collections.
pauses = []
gc_path = os.path.join(out, "gc.log")
if os.path.exists(gc_path):
    for l in open(gc_path, errors="replace"):
        m = re.match(r"\[(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d)[^\]]*\].*Pause [^\n]*?([\d.]+)ms$", l.strip())
        if m:
            t = datetime.datetime.strptime(m.group(1), "%Y-%m-%dT%H:%M:%S")
            pauses.append((t.hour * 3600 + t.minute * 60 + t.second, float(m.group(2))))
    say("")
    say("G1 pauses by window (count, total ms, longest ms):")
    previous = None
    for name, w in windows.items():
        inside = [ms for at, ms in pauses if (previous is None or at > previous) and at <= w["end"]]
        say(f"  {name:10s} {len(inside):4d} {sum(inside):9.1f} {max(inside, default=0.0):8.1f}"
            + (f"   <- {w['over']} tick(s) over 1 s" if w["over"] else ""))
        previous = w["end"]
else:
    say("")
    say("G1 log: NOT MEASURED (no gc.log was written)")

rows = [l.split() for l in open(os.path.join(out, "jstat.txt")) if l.strip() and not l.startswith("S0C")]
heap_used = 0.0
for r in rows:
    try:
        heap_used = max(heap_used, sum(float(x) for x in (r[2], r[3], r[5], r[7])))
    except (ValueError, IndexError):
        continue
say(f"heap: peak used {heap_used / 1024:.0f} MB of -Xmx{heap} (jstat, 5 s samples)")

say("")
say("ADR-0132 gates (decided only on the reference server and in a real-client run; this host decides nothing):")
build = windows.get("build")
gate(build is not None and build["max"] < 1000.0,
     f"staging tick under 1,000 ms (build window max {build['max'] if build else '?'} ms)")
gate(setup is not None and setup <= 90.0, f"setup at most 90 s ({setup:.1f} s)" if setup is not None else "setup")
steady = [w for w in ("idle", "fire", "fly") if w in windows]
worst = max((windows[w]["p95"] for w in steady), default=None)
gate(worst is not None and worst <= 50.0, f"server tick p95 at most 50 ms (worst of idle, fire, fly: {worst} ms)")
over = sum(windows[w]["over"] for w in windows if w != "warmup")
gate(over == 0, f"no tick over 1,000 ms ({over} from the build window on; ADR-0132 asks it of a 15-minute match, "
     "and this run is a few minutes)")
if "warmup" in windows:
    say(f"(warmup, boot and forced chunks, not gated: {windows['warmup']['over']} tick(s) over 1 s, longest "
        f"{windows['warmup']['max']} ms)")
say("NOT MEASURED  per-observer bandwidth: needs a client")
say("NOTE          every window ran on the superflat overworld's ground, not in voidcraft:space where matches are fought")

with open(os.path.join(out, "summary.txt"), "w") as f:
    f.write("\n".join(lines) + "\n")
sys.exit(1 if failures else 0)
PY
