#!/usr/bin/env bash
#
# ADR-0148 (Issue #548): what hull polarization, breach fields, camouflage and the cloak cost a real dedicated server.
# Frame rate is not the question (a client on a laptop draws a Strake at well over 1,000 fps); the server's tick is. It
# follows scripts/solo-skirmish-measure.sh's method, and no client is involved:
#
#   1. A fresh superflat world on a headless dedicated server (JDK 17, the heap below), with a G1 log and a Java Flight
#      Recording.
#   2. The console spawns N USS Strakes (STANDARD, three emitters and two cloaking devices each) and one Endeavour
#      (two emitters and one device) with the developer `ship spawn`, in a row along +X, on the superflat's ground.
#   3. Windows of server ticks, each closed by a `say MARKER-<name>`, which CombatTickProbe (copied in for the run and
#      taken out again, as the other harnesses do) logs as ticks, mean, p50, p95, p99, max and ticks over 1,000 ms:
#      - build:       the spawns;
#      - settle:      the ships standing while their rooms, power and components settle (not compared);
#      - baseline:    every ship standing with her hull fields off (the control);
#      - polarizing:  `defense <ship> polarize on` on every ship: the exterior-shell scans and the spread;
#      - polarized:   every ship standing polarized, regenerating nothing (the steady cost of a polarized fleet);
#      - fire:        `defense <ship> strike` one blast a tick, round-robin over ships and sections, at an energy
#                     the sections absorb (impacts, regeneration pauses, presentation events);
#      - breach:      the same at an energy that breaches her plating: holes, breach fields placed through the Ship
#                     API, field hits and collapses, recoveries;
#      - fields:      every field standing (the steady cost of sealed holes);
#      - camouflage:  `defense <ship> stealth camouflage` on every ship and held;
#      - cloaked:     `defense <ship> stealth off`, then (the modes are exclusive) `stealth cloak`, and held;
#      - cloak-fly:   every cloaked ship burns forward on the dev Helm (the cloak's load and stability every tick),
#                     then an emergency stop;
#      - decloak:     `defense <ship> stealth off`, `polarize off` and `fields clear`;
#      - despawn:     `ship despawn all`.
#      A warmup window (boot and the forced chunks) comes first and is reported apart.
#   4. jstat samples the heap every 5 s. The G1 log's pauses are placed in the window they fell in by wall clock.
#   5. Each ship's `inspect defense` is read after the breach window and at the end, for the field blocks written and
#      orphans removed, and the run's server log is searched for a hull-field exception.
#
# What it compares: the polarized, fire, breach, fields, camouflage and cloaked windows against the baseline window
# of the same run on the same host. The summary prints each window's p95 and mean against the baseline's.
#
# Targets (ADR-0003's budget for a 20 TPS server): every steady window's p95 at most 50 ms; no tick over 1,000 ms after
# warmup. They are printed as MET or NOT MET and decided only on the reference server (the R710): a number from any
# other host is labelled with that host and decides nothing. Per-player bandwidth needs clients:
# scripts/hull-defense-multiplayer-smoke.sh measures it.
#
# Usage: scripts/hull-defense-server-perf.sh [Strake count, 1 to 5]   (default 2; 5 Strakes and the Endeavour are
#   ShipSpawnService.MAX_SPAWNED's six)
# Environment:
#   HDPERF_HEAP            server -Xmx (default 4G; recorded with the numbers)
#   HDPERF_WINDOW_SECONDS  length of each standing window (default 45)
#   HDPERF_FIRE_SECONDS    length of the fire and breach windows (default 30)
#   HDPERF_FLY_SECONDS     how long the cloaked burn is held (default 8)
#   HDPERF_FIRE_ENERGY     energy of a fire-window strike (default 120)
#   HDPERF_BREACH_ENERGY   energy of a breach-window strike (default 2400)
#   HDPERF_OUT             output directory (default build/reports/hull-defense-perf/<count>)
#   HDPERF_GRADLE_OPTS     extra options for both Gradle invocations, e.g. --offline (default none)
#   HDPERF_REPORT_ONLY     1 to write the summary again from a run already in HDPERF_OUT, starting no server
# Exit: 0 when the server exited cleanly, every ship spawned, every window was measured, nothing hull-field threw and
# the despawn finished; 1 otherwise. Targets do not set the exit status: they are data, not this script's decision.

set -euo pipefail

count="${1:-2}"
[[ "${count}" =~ ^[1-5]$ ]] || { echo "usage: $0 [Strake count, 1 to 5]" >&2; exit 2; }

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

heap="${HDPERF_HEAP:-4G}"
window_seconds="${HDPERF_WINDOW_SECONDS:-45}"
fire_seconds="${HDPERF_FIRE_SECONDS:-30}"
fly_seconds="${HDPERF_FLY_SECONDS:-8}"
fire_energy="${HDPERF_FIRE_ENERGY:-120}"
breach_energy="${HDPERF_BREACH_ENERGY:-2400}"
out="${HDPERF_OUT:-${repository_root}/build/reports/hull-defense-perf/${count}}"
gradle_opts="${HDPERF_GRADLE_OPTS:-}"
[[ "${heap}" =~ ^[0-9]{1,5}[mMgG]$ ]] || { echo "HDPERF_HEAP must look like 4G" >&2; exit 2; }
[[ "${out}" =~ ^[A-Za-z0-9_./-]+$ ]] || { echo "HDPERF_OUT may hold only A-Z a-z 0-9 _ . / - (the JVM flags refuse others)" >&2; exit 2; }
for value in "${window_seconds}" "${fire_seconds}" "${fly_seconds}" "${fire_energy}" "${breach_energy}"; do
    [[ "${value}" =~ ^[0-9]{1,5}$ ]] || { echo "the HDPERF_* numbers must be whole numbers" >&2; exit 2; }
done

run_dir="run"
level_name="voidcraft-hull-defense-perf"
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
spacing=160

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }

if [ "${HDPERF_REPORT_ONLY:-}" = "1" ]; then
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
        [ -n "${failure}" ] && grep -qE -- "${failure}" "${server_log}" && return 1
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

now() { date +%s.%N; }

# Every ship, one command each, one per tick: a second dev command in the same tick could supersede the first.
each_ship() {
    local template="$1" ship
    for ship in ${ships}; do
        echo "${template//SHIP/${ship}}"
        sleep 0.06
    done
}

# One strike a tick, round-robin over ships and sections, for the given seconds; the n-th strike picks the n-th cell
# of the section's face so the holes walk along her plating instead of deepening one crater.
strikes() {
    local energy="$1" seconds="$2" started n=0 ship section
    local -a sections=(starboard port dorsal forward aft ventral)
    started="$(date +%s)"
    while [ "$(($(date +%s) - started))" -lt "${seconds}" ]; do
        for ship in ${ships}; do
            section="${sections[$((n % 6))]}"
            echo "voidcraftdev defense ${ship} strike ${section} ${energy} $((n / 6))"
            n=$((n + 1))
            sleep 0.05
        done
    done
    echo "STRIKES_${energy}=${n}" >> "${state_file}"
}

drive_console() {
    wait_for_count 'For help, type' 1 600 || { echo "stop"; return 0; }
    sleep 5
    echo "LOADAVG_START=$(cut -d' ' -f1-3 /proc/loadavg)" >> "${state_file}"
    echo "forceload add -96 -96 $(((count + 1) * spacing + 96)) 96"
    sleep 15
    echo "say MARKER-warmup"
    echo "T_COMMAND=$(now)" >> "${state_file}"
    local i=0
    while [ "${i}" -lt "${count}" ]; do
        echo "voidcraftdev ship spawn strake $((i * spacing)) -60 0"
        if ! wait_for_count 'Strake spawned as ship#[0-9]+' "$((i + 1))" 900 \
                '\(Strake\) failed:|is still being built|spawned ships already stand'; then
            echo "SPAWN_TIMEOUT=strake-${i}" >> "${state_file}"
            echo "stop"
            return 0
        fi
        i=$((i + 1))
    done
    echo "voidcraftdev ship spawn endeavour $((count * spacing)) -60 0"
    if ! wait_for_count 'Endeavour spawned as ship#[0-9]+' 1 900 \
            '\(Endeavour\) failed:|is still being built|spawned ships already stand'; then
        echo "SPAWN_TIMEOUT=endeavour" >> "${state_file}"
        echo "stop"
        return 0
    fi
    echo "T_BUILT=$(now)" >> "${state_file}"
    echo "say MARKER-build"
    # Their rooms, power and components settle before anything is measured against them.
    sleep "${window_seconds}"
    echo "say MARKER-settle"
    ships="$(grep -oE '(Strake|Endeavour) spawned as ship#[0-9]+' "${server_log}" | grep -oE '[0-9]+$' | tr '\n' ' ' \
        | sed 's/ *$//')"
    echo "SHIP_KEYS=${ships}" >> "${state_file}"
    sleep "${window_seconds}"
    echo "say MARKER-baseline"
    each_ship "voidcraftdev defense SHIP polarize on"
    # The exterior-shell scans and the spread from the emitters, until every ship reports a scanned shell.
    local waited=0
    while [ "${waited}" -lt 120 ]; do
        local before
        before="$(wc -l < "${server_log}")"
        each_ship "voidcraftdev inspect defense SHIP"
        sleep 3
        waited=$((waited + 3))
        tail -n "+$((before + 1))" "${server_log}" | grep -q '(scanning)' || break
    done
    echo "POLARIZE_SCAN_SECONDS=${waited}" >> "${state_file}"
    sleep 10
    echo "say MARKER-polarizing"
    sleep "${window_seconds}"
    echo "say MARKER-polarized"
    strikes "${fire_energy}" "${fire_seconds}"
    echo "say MARKER-fire"
    strikes "${breach_energy}" "${fire_seconds}"
    echo "say MARKER-breach"
    echo "INSPECT_AFTER_BREACH_LINE=$(wc -l < "${server_log}")" >> "${state_file}"
    each_ship "voidcraftdev inspect defense SHIP"
    sleep "${window_seconds}"
    echo "say MARKER-fields"
    each_ship "voidcraftdev defense SHIP stealth camouflage"
    sleep "${window_seconds}"
    echo "say MARKER-camouflage"
    # Camouflage and the cloak are exclusive: the field is dropped (disengaging 40 ticks, recovery 100) first.
    each_ship "voidcraftdev defense SHIP stealth off"
    sleep 9
    each_ship "voidcraftdev defense SHIP stealth cloak"
    sleep "${window_seconds}"
    echo "INSPECT_CLOAKED_LINE=$(wc -l < "${server_log}")" >> "${state_file}"
    each_ship "voidcraftdev inspect defense SHIP"
    sleep 2
    echo "say MARKER-cloaked"
    each_ship "voidcraftdev helm SHIP forward"
    sleep "${fly_seconds}"
    each_ship "voidcraftdev helm SHIP estop"
    sleep 8
    echo "say MARKER-cloak-fly"
    each_ship "voidcraftdev defense SHIP stealth off"
    sleep 8
    each_ship "voidcraftdev defense SHIP polarize off"
    each_ship "voidcraftdev defense SHIP fields clear"
    sleep 8
    echo "INSPECT_END_LINE=$(wc -l < "${server_log}")" >> "${state_file}"
    each_ship "voidcraftdev inspect defense SHIP"
    sleep 2
    echo "say MARKER-decloak"
    echo "T_DESPAWN=$(now)" >> "${state_file}"
    echo "voidcraftdev ship despawn all"
    if wait_for_count 'SPAWN spawned ship [0-9]+ \([A-Za-z ]+\) despawned' "$((count + 1))" 300; then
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

echo "==> ${count} Strake(s) and an Endeavour on a dedicated server, -Xmx${heap}, G1 log to ${gc_log}"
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

python3 scripts/hull-defense-server-perf-report.py "${out}" "${count}" "${heap}" "${gradle_status}" \
    "${window_seconds}" "${fire_seconds}" "${fly_seconds}" "${fire_energy}" "${breach_energy}" "${java_bin}"
