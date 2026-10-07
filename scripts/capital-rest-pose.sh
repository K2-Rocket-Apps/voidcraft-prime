#!/usr/bin/env bash
#
# Issue #340: where a capital hull rests on her drydock, how long she takes to get there, and whether she stays, over
# N dedicated-server runs. Each run is a fresh boot of a headless dedicated server on a fresh superflat world:
#
#   1. the console types the one build command (`scenario sandbox ship <id> 0 -60 0`); the scenario raises her
#      pylons and builds her held still. The Cosco is then let go and waits for her to rest (RestWatch); the Tempest
#      is not let go: her drydock clamps hold her level, where her build left her, until the first push (ADR-0110
#      D9), and her pylons stop CoscoSandbox.CLAMP_CLEARANCE_BLOCKS short of her plating so the thrust that frees her
#      lifts her clear of them. With CAPITAL_REST_CLAMP=off the Tempest is let go on pylons that touch her and waits for
#      her to rest as the Cosco is, which is how the free rest on those pylons is measured (and why `up` raises her
#      0.2 m in 24 s there, so a free Tempest fails the lift check by design);
#   2. for a held Tempest, the console first probes until two consecutive physics frames have consumed their published
#      frames and report the same static pose (within 0.1 m). Those spawn catch-up probes stay in the log outside the
#      measured window. The console then reads the server's own `inspect flight` every few seconds for a full window
#      (pose from line 9, whether the engine has the body pinned static from line 7);
#   3. it then flies her: `helm <key> up` for a few seconds and an Emergency Stop, and reads the same lines again, to
#      show that a hull the clamps hold lets go of the first command and rises.
#
# Nothing in the source tree is changed (no probe is installed).
#
#   rest      the scenario's own "at rest on her drydock after X s" beat: seconds of server ticks after the release
#             ("held" for a hull the clamps hold, which is never released)
#   pose      pitch and roll in degrees and her anchor in the world, the first sample and the worst in the window
#   creep     how far the anchor and the heading moved from the first sample, and the fastest she moved
#   held      whether the engine had her pinned static in every sample of the window (the Tempest's clamps) or in none
#   rose      how far her anchor rose between the window's last sample and the one taken while `up` was held
#
# A run is outside the tolerance when she did not come to rest within the scenario's bound, when she rests with |pitch|
# or |roll| over the tilt limit, when the window moves her anchor over the drift limit or faster than the speed limit,
# when the Tempest is not held with the clamps on (or the Cosco is, or the Tempest is with them off), or when `up` does
# not lift her. A marked run also fails if its full window or server task does not finish. The defaults are
# ADR-0110 D9's amendment (Issue #340); the output prints the tolerance it used, so a run made with others says so.
#
# Usage: scripts/capital-rest-pose.sh <cosco|tempest> [runs]       (6 runs by default)
# Environment:
#   CAPITAL_HEAP           server -Xmx (default 6G for the Cosco, 4G for the Tempest; the peak used is reported)
#   CAPITAL_REST_WINDOW    seconds the pose is sampled once the ship is the player's (default 120)
#   CAPITAL_REST_SAMPLE    seconds between samples (default 4)
#   CAPITAL_REST_FLY       1 (default) to fly her with `up` after the window; 0 to stop after the window
#   CAPITAL_REST_MANEUVER  the dev Helm maneuver held after the window (default up; the lift check applies to up only)
#   CAPITAL_REST_FLY_SECONDS  how long it is held, sampled every 2 s, before the Emergency Stop (default 12)
#   CAPITAL_REST_CLAMP     on (default), or off to start the server with -Dvoidcraft.scenario.drydockClamp=off
#   CAPITAL_REST_LOAD      busy processes to run beside the server for the whole run, standing in for a software
#                          renderer's threads (default 0; the client harnesses run the server on four shared CPUs)
#   CAPITAL_BUILD_LIMIT    seconds to wait for the build (default 1800)
#   CAPITAL_GRADLE_OPTS    extra Gradle arguments, for example --offline
#   CAPITAL_OUT            ABSOLUTE output directory (default build/reports/capital-rest-pose/<id>)
#   CAPITAL_REST_MAX_TILT_DEG, CAPITAL_REST_MAX_DRIFT_M, CAPITAL_REST_MAX_SPEED_MPS, CAPITAL_REST_MAX_REST_S:
#                          the tolerance
# Needs: JDK 17, python3. Exit: 0 when every run was inside the tolerance, 1 when any was outside it or did not
# produce its numbers, 3 when none was outside but a held Tempest's pose reader was behind the server (Valkyrien Skies'
# "Too many game frames" warning) and her first samples were older frames that caught up: a pose comparison cannot be read
# then, and the run says so ("INCONCLUSIVE", with the strict reading), 2 on a usage or environment problem.
# scripts/capital-rest-pose-summary.py reads the logs and writes summary.txt; run it again by hand on an existing output
# directory (its arguments are in its header) to read the logs again.

set -euo pipefail

ship="${1:-}"
runs="${2:-${CAPITAL_REST_RUNS:-6}}"
case "${ship}" in
    cosco) default_heap=6G ;;
    tempest) default_heap=4G ;;
    *) echo "usage: $0 <cosco|tempest> [runs]" >&2; exit 2 ;;
esac
[[ "${runs}" =~ ^[0-9]{1,3}$ ]] && [ "${runs}" -ge 1 ] || { echo "runs must be a positive number" >&2; exit 2; }

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

heap="${CAPITAL_HEAP:-${default_heap}}"
window="${CAPITAL_REST_WINDOW:-120}"
sample_every="${CAPITAL_REST_SAMPLE:-4}"
fly="${CAPITAL_REST_FLY:-1}"
fly_seconds="${CAPITAL_REST_FLY_SECONDS:-12}"
maneuver="${CAPITAL_REST_MANEUVER:-up}"
clamp="${CAPITAL_REST_CLAMP:-on}"
load="${CAPITAL_REST_LOAD:-0}"
build_limit="${CAPITAL_BUILD_LIMIT:-1800}"
gradle_opts="${CAPITAL_GRADLE_OPTS:-}"
out="${CAPITAL_OUT:-${repository_root}/build/reports/capital-rest-pose/${ship}}"
max_tilt="${CAPITAL_REST_MAX_TILT_DEG:-1.0}"
max_drift="${CAPITAL_REST_MAX_DRIFT_M:-0.1}"
max_speed="${CAPITAL_REST_MAX_SPEED_MPS:-0.05}"
max_rest="${CAPITAL_REST_MAX_REST_S:-60}"
run_dir="run"
level_name="voidcraft-capital-rest-pose"
server_pattern="-Dfabric.dli.config=${repository_root}/.gradle/loom-cache/launch.cfg -Dfabric.dli.env=server"

[[ "${out}" = /* ]] || { echo "CAPITAL_OUT must be an absolute path" >&2; exit 2; }
[[ "${heap}" =~ ^[0-9]{1,5}[mMgG]$ ]] || { echo "CAPITAL_HEAP must look like 4G" >&2; exit 2; }
[[ "${load}" =~ ^[0-9]{1,2}$ ]] || { echo "CAPITAL_REST_LOAD must be a small number" >&2; exit 2; }
[[ "${fly}" =~ ^[01]$ ]] || { echo "CAPITAL_REST_FLY must be 0 or 1" >&2; exit 2; }
[[ "${maneuver}" =~ ^[a-z]{2,12}$ ]] || { echo "CAPITAL_REST_MANEUVER must be a dev Helm maneuver such as up" >&2; exit 2; }
[[ "${fly_seconds}" =~ ^[0-9]{1,3}$ ]] || { echo "CAPITAL_REST_FLY_SECONDS must be a number of seconds" >&2; exit 2; }
[[ "${clamp}" =~ ^(on|off)$ ]] || { echo "CAPITAL_REST_CLAMP must be on or off" >&2; exit 2; }
clamp_arg=""
[ "${clamp}" = "off" ] && clamp_arg="-Dvoidcraft.scenario.drydockClamp=off"
java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }

mkdir -p "${out}" "${run_dir}"
backup_dir="$(mktemp -d)"
load_pids=()

restore() {
    set +e
    for pid in "${load_pids[@]:-}"; do [ -n "${pid}" ] && kill "${pid}" 2>/dev/null; done
    # Only a server of this checkout: the pattern names its own launch.cfg.
    for pid in $(pgrep -f -- "${server_pattern}" || true); do kill "${pid}" 2>/dev/null; done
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

for pid in $(pgrep -f 'org.gradle.wrapper.GradleWrapperMain|GradleDaemon' || true); do
    if [ "$(readlink "/proc/${pid}/cwd" 2>/dev/null)" = "${repository_root}" ]; then
        echo "a Gradle build or daemon of this checkout is running (pid ${pid}); it could recompile classes under the live server. Wait for it." >&2
        trap - EXIT
        exit 2
    fi
done
if pgrep -f -- "${server_pattern}" > /dev/null; then
    echo "a development server from this checkout is already running; stop it first" >&2
    trap - EXIT
    exit 2
fi

echo "==> compiling once, so the launches below do not race the compiler"
# shellcheck disable=SC2086
./gradlew ${gradle_opts} classes --no-daemon --console=plain -q

[ -f "${run_dir}/server.properties" ] && cp "${run_dir}/server.properties" "${backup_dir}/server.properties"
wrote_properties=1
printf 'eula=true\n' > "${run_dir}/eula.txt"

now() { date +%s.%N; }

for ((n = 1; n <= runs; n++)); do
    log="${out}/run-${n}.log"
    state="${out}/run-${n}.state"
    : > "${log}"; : > "${state}"; rm -f "${out}/run-${n}.heap-samples" "${out}/run-${n}.vmhwm"
    rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports"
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
            grep -qF -- "${pattern}" "${log}" && return 0
            sleep 1
            waited=$((waited + 1))
        done
        return 1
    }

    drive_console() {
        wait_for_line 'For help, type' 600 || { echo "stop"; return 0; }
        sleep 5
        echo "T_COMMAND=$(now)" >> "${state}"
        echo "voidcraftdev scenario sandbox ship ${ship} 0 -60 0"
        if wait_for_line "is yours" "${build_limit}"; then
            echo "T_BUILT=$(now)" >> "${state}"
        else
            echo "BUILD_TIMEOUT=1" >> "${state}"
            echo "stop"
            return 0
        fi
        local key
        key="$(sed -n 's/.*ship \([0-9]*\) to \/voidcraftdev.*/\1/p' "${log}" | tail -1)"
        echo "SHIP_KEY=${key}" >> "${state}"
        if [ "${ship}" = "tempest" ] && [ "${clamp}" = "on" ]; then
            echo "say MARKER-preflight-start"
            local probe=0 ready=0 ready_deadline
            ready_deadline=$(( $(date +%s) + 90 ))
            while [ "$(date +%s)" -lt "${ready_deadline}" ]; do
                probe=$((probe + 1))
                echo "voidcraftdev inspect flight ${key}"
                echo "say MARKER-physics-probe-${probe}"
                if ! wait_for_line "MARKER-physics-probe-${probe}" 15; then
                    break
                fi
                if python3 "${repository_root}/scripts/capital-rest-pose-ready.py" "${log}" "${probe}"; then
                    ready=1
                    break
                fi
                sleep 1
            done
            echo "READY_PROBES=${probe}" >> "${state}"
            if [ "${ready}" -ne 1 ]; then
                echo "PHYSICS_NOT_READY=1" >> "${state}"
                echo "stop"
                return 0
            fi
            echo "T_READY=$(now)" >> "${state}"
        fi
        echo "WINDOW_MARKER_EXPECTED=1" >> "${state}"
        echo "say MARKER-window-start"
        local sampled=0
        while [ "${sampled}" -le "${window}" ]; do
            echo "voidcraftdev inspect flight ${key}"
            sleep "${sample_every}"
            sampled=$((sampled + sample_every))
        done
        echo "say MARKER-window-end"
        if [ "${fly}" = "1" ]; then
            echo "voidcraftdev helm ${key} ${maneuver}"
            local held=0
            while [ "${held}" -lt "${fly_seconds}" ]; do
                sleep 2
                held=$((held + 2))
                echo "voidcraftdev inspect flight ${key}"
            done
            echo "say MARKER-estop"
            echo "voidcraftdev helm ${key} estop"
            sleep 6
            echo "voidcraftdev inspect flight ${key}"
        fi
        sleep 2
        echo "T_SAMPLED=$(now)" >> "${state}"
        echo "stop"
    }

    load_pids=()
    for ((l = 0; l < load; l++)); do
        python3 -c 'while True: pass' &
        load_pids+=("$!")
    done

    echo "==> run ${n} of ${runs}: ${ship} on a dedicated server, -Xmx${heap}, clamps ${clamp}, ${load} busy processes beside it"
    (
        waited=0
        while [ "${waited}" -lt 900 ]; do
            pid="$(pgrep -f -- "${server_pattern}" | head -1 || true)"
            if [ -n "${pid}" ]; then
                echo "SERVER_PID=${pid}" >> "${state}"
                while kill -0 "${pid}" 2>/dev/null; do
                    awk '/VmHWM/ {print "VMHWM_KB=" $2}' "/proc/${pid}/status" > "${out}/run-${n}.vmhwm" 2>/dev/null || true
                    jstat -gc "${pid}" 2>/dev/null | tail -1 | awk '{print $3 + $4 + $6 + $8}' >> "${out}/run-${n}.heap-samples" || true
                    sleep 5
                done
                break
            fi
            sleep 2
            waited=$((waited + 2))
        done
    ) &
    sampler_pid=$!

    set +e
    # shellcheck disable=SC2086
    drive_console | ./gradlew ${gradle_opts} runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true \
        "-Dvoidcraft.runHeap=${heap}" ${clamp_arg} 2>&1 | tee -a "${log}" > /dev/null
    echo "GRADLE_STATUS=${PIPESTATUS[1]}" >> "${state}"
    set -e
    wait "${sampler_pid}" 2>/dev/null || true
    for pid in "${load_pids[@]:-}"; do [ -n "${pid}" ] && kill "${pid}" 2>/dev/null || true; done
    load_pids=()
done

set +e
python3 "${repository_root}/scripts/capital-rest-pose-summary.py" "${out}" "${ship}" "${runs}" "${heap}" "${window}" \
    "${sample_every}" "${load}" "${fly}" "${clamp}" "${maneuver}" "${max_tilt}" "${max_drift}" "${max_speed}" "${max_rest}"
status=$?
echo "==> summary in ${out}/summary.txt"
exit "${status}"
