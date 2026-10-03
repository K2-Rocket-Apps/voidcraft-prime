#!/usr/bin/env bash
#
# Issue #340: where a capital hull rests on her drydock, how long she takes to get there, and whether she stays, over
# N dedicated-server runs. Each run is a fresh boot of a headless dedicated server on a fresh superflat world:
#
#   1. the console types the one build command (`scenario sandbox ship <id> 0 -60 0`); the scenario raises her
#      pylons and builds her held still. The Cosco is then let go and waits for her to rest (RestWatch); the Tempest
#      is not let go: her drydock clamps hold her level, where her build left her, until the first push (ADR-0102
#      D9), and her pylons stop CoscoSandbox.CLAMP_CLEARANCE_BLOCKS short of her plating so the thrust that frees her
#      lifts her clear of them. With CAPITAL_REST_CLAMP=off the Tempest is let go on pylons that touch her and waits for
#      her to rest as the Cosco is, which is how the free rest on those pylons is measured (and why `up` raises her
#      0.2 m in 24 s there, so a free Tempest fails the lift check by design);
#   2. the console reads the server's own `inspect flight` every few seconds for a window, from the moment the ship is
#      the player's (pose from line 9, whether the engine has the body pinned static from line 7);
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
# not lift her. The defaults are
# ADR-0102 D9's amendment (Issue #340); the output prints the tolerance it used, so a run made with others says so.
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
# Needs: JDK 17, python3. Exit: 0 when every run was inside the tolerance, 1 when any was not or any run did not
# produce its numbers, 2 on a usage or environment problem.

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
python3 - "${out}" "${ship}" "${runs}" "${heap}" "${window}" "${sample_every}" "${load}" "${fly}" "${clamp}" \
    "${maneuver}" "${max_tilt}" "${max_drift}" "${max_speed}" "${max_rest}" <<'PY'
import math, os, re, sys

out, ship, runs, heap, window, every, load, fly, clamp, maneuver = sys.argv[1:11]
runs = int(runs)
max_tilt, max_drift, max_speed, max_rest = (float(v) for v in sys.argv[11:15])
# The hull the clamps hold: the Tempest, with them on. She is never released, so there is no rest time to measure.
clamped = ship == "tempest" and clamp == "on"
lines = []
failures = []


def say(text):
    lines.append(text)
    print(text)


say(f"# capital hull rest pose on a dedicated server: {ship}, {runs} runs, -Xmx{heap}, window {window} s every {every} s,"
    f" fly after the window: {'yes' if fly == '1' else 'no'}, clamps {clamp}, {load} busy processes beside the server")
say(f"# host: {os.cpu_count()} CPUs, {os.popen('free -g').read().split()[7]} GB RAM, {os.popen('uname -r').read().strip()}, JDK 17")
say(f"# tolerance: |pitch| and |roll| <= {max_tilt} deg; anchor within {max_drift} m of the first sample; speed <= {max_speed} m/s;"
    f" at rest within {max_rest} s of the release; held (static) in every sample if the clamps hold her, free in every one"
    f" if not; `up` lifts her")
say("")
say(f"{'run':>3s} {'setup':>7s} {'rest':>7s} {'pitch0':>7s} {'roll0':>7s} {'maxTilt':>7s} {'drift':>7s} {'dHead':>6s} "
    f"{'vmax':>7s} {'held':>5s} {'rose':>7s} {'heap':>6s} {'lag':>4s}  verdict")

pose_re = re.compile(r"\[(\d\d):(\d\d):(\d\d)\][^\n]*?\b9 pose: at \(([-\d.]+), ([-\d.]+), ([-\d.]+)\) heading ([-\d.]+) "
                     r"pitch ([-+\d.]+) roll ([-+\d.]+) deg \(up\.y ([-\d.]+)\) \| v \(([-+\d.]+), ([-+\d.]+), ([-+\d.]+)\) m/s"
                     r" \| omega ship \(pitch ([-+\d.]+), yaw ([-+\d.]+), roll ([-+\d.]+)\) rad/s")
body_re = re.compile(r"\b7 body: static=(true|false) sleeping=(true|false)")
rest_re = re.compile(r"(at rest on her drydock after|still moving on her drydock after|never seen to move after being let go, after) ([\d.]+) s")
held_re = re.compile(r"held (level )?on her drydock clamps")
for n in range(1, runs + 1):
    log_path = os.path.join(out, f"run-{n}.log")
    state_path = os.path.join(out, f"run-{n}.state")
    log = open(log_path, errors="replace").read() if os.path.exists(log_path) else ""
    state = dict(l.strip().split("=", 1) for l in open(state_path) if "=" in l) if os.path.exists(state_path) else {}
    problems = []
    if "BUILD_TIMEOUT" in state or "T_BUILT" not in state:
        problems.append("the ship was not built within the limit")
    setup = float(state["T_BUILT"]) - float(state["T_COMMAND"]) if "T_BUILT" in state and "T_COMMAND" in state else float("nan")
    rest_match = rest_re.search(log)
    rest_seconds = float("nan")
    if clamped:
        if not held_re.search(log):
            problems.append("the scenario never said her drydock clamps held her")
        if rest_match:
            problems.append("she was let go although her clamps were on: " + rest_match.group(0))
    elif rest_match:
        rest_seconds = float(rest_match.group(2))
        if not rest_match.group(1).startswith("at rest"):
            problems.append("she did not come to rest: " + rest_match.group(1) + f" {rest_seconds} s")
        elif rest_seconds > max_rest:
            problems.append(f"rest took {rest_seconds} s")
    else:
        problems.append("the scenario never said whether she came to rest")
    window_samples, command_samples, stopped_samples = [], [], []
    phase = window_samples
    static = None
    for line in log.splitlines():
        if "MARKER-window-end" in line:
            phase = command_samples
            continue
        if "MARKER-estop" in line:
            phase = stopped_samples
            continue
        b = body_re.search(line)
        if b:
            static = b.group(1) == "true"
            continue
        m = pose_re.search(line)
        if m:
            h, mi, s = int(m.group(1)), int(m.group(2)), int(m.group(3))
            x, y, z, heading, pitch, roll, upy, vx, vy, vz, wp, wy, wr = (float(m.group(i)) for i in range(4, 17))
            phase.append(dict(t=h * 3600 + mi * 60 + s, x=x, y=y, z=z, heading=heading, pitch=pitch, roll=roll,
                              speed=math.sqrt(vx * vx + vy * vy + vz * vz), omega=math.sqrt(wp * wp + wy * wy + wr * wr),
                              static=static))
            static = None
    with open(os.path.join(out, f"run-{n}.poses.txt"), "w") as series:
        for label, group in (("window", window_samples), ("up", command_samples), ("stopped", stopped_samples)):
            for s in group:
                series.write(f"{label} {s['t']} x={s['x']:.2f} y={s['y']:.2f} z={s['z']:.2f} heading={s['heading']:.1f} "
                             f"pitch={s['pitch']:+.2f} roll={s['roll']:+.2f} speed={s['speed']:.4f} omega={s['omega']:.5f} "
                             f"static={s['static']}\n")
    if len(window_samples) < 3:
        problems.append(f"only {len(window_samples)} pose samples in the window")
        say(f"{n:>3d} " + "; ".join(problems))
        failures.append(f"run {n}: " + "; ".join(problems))
        continue
    first = window_samples[0]
    worst_tilt = max(max(abs(s["pitch"]), abs(s["roll"])) for s in window_samples)
    drift = max(math.hypot(s["x"] - first["x"], s["z"] - first["z"]) for s in window_samples)
    dhead = max(abs(((s["heading"] - first["heading"] + 180) % 360) - 180) for s in window_samples)
    vmax = max(s["speed"] for s in window_samples[1:])
    statics = {s["static"] for s in window_samples}
    held = "yes" if statics == {True} else "no" if statics == {False} else "mixed" if None not in statics else "?"
    heap_samples = []
    heap_path = os.path.join(out, f"run-{n}.heap-samples")
    if os.path.exists(heap_path):
        heap_samples = [float(l) for l in open(heap_path) if l.strip()]
    heap_mb = max(heap_samples) / 1024 if heap_samples else float("nan")
    if worst_tilt > max_tilt:
        problems.append(f"tilted {worst_tilt:.2f} deg")
    if drift > max_drift:
        problems.append(f"drifted {drift:.2f} m")
    if vmax > max_speed:
        problems.append(f"moved at {vmax:.3f} m/s")
    wanted = "yes" if clamped else "no"
    if held != wanted:
        problems.append(f"held={held} where the {ship} with her clamps {clamp} should be held={wanted}")
    rose = float("nan")
    if fly == "1":
        if not command_samples:
            problems.append("no pose sample was taken while `up` was held")
        else:
            rose = max(sample["y"] for sample in command_samples) - window_samples[-1]["y"]
            if command_samples[0]["static"] is not False:
                problems.append(f"the engine still has her pinned static (static={command_samples[0]['static']}) while"
                                " `up` is held")
            if maneuver == "up" and rose < 5.0:
                problems.append(f"`up` raised her {rose:.1f} m in {2 * len(command_samples)} s, under 5 m")
    stuck = f"{rose:6.1f}m" if rose == rose else "      -"
    # Valkyrien Skies warns "Too many game frames in the game frame queue" when its physics thread is behind the server:
    # the poses it reports, and the static flag, then lag the server by the length of the queue, which on this VM has been
    # tens of seconds. A run that has any is named, so its verdict is read knowing it.
    lag = log.count("Too many game frames in the game frame queue")
    verdict = "ok" if not problems else "OUTSIDE: " + "; ".join(problems)
    if lag and problems:
        verdict += f" (the engine's physics thread was behind the server in this run, {lag} warnings; its poses lag)"
    rest_text = "   held" if clamped else f"{rest_seconds:6.1f}s"
    say(f"{n:>3d} {setup:6.1f}s {rest_text:>7s} {first['pitch']:+7.2f} {first['roll']:+7.2f} {worst_tilt:7.2f} {drift:6.2f}m "
        f"{dhead:5.1f} {vmax:7.4f} {held:>5s} {stuck} {heap_mb:5.0f}M {lag:4d}  {verdict}")
    if problems:
        failures.append(f"run {n}: " + "; ".join(problems))
    if state.get("GRADLE_STATUS", "0") != "0":
        say(f"note run {n}: the server's Gradle task exited {state.get('GRADLE_STATUS')}")
    for pat in (r"unexpected error:", r"Exception in server tick loop", r"NoClassDefFoundError", r"Failed to start the minecraft server"):
        if re.search(pat, log):
            failures.append(f"run {n}: '{pat}' in the server log")
            say(f"FAIL run {n}: '{pat}' in the server log")

say("")
say("columns: setup = build command to the ship being the player's; rest = the scenario's own beat, seconds of server ticks"
    " after the release; pitch0/roll0 = first sample (deg); maxTilt = largest |pitch| or |roll| in the window;")
say("drift = largest horizontal displacement of her anchor from the first sample; dHead = largest heading change (deg);"
    " vmax = fastest speed (m/s) the engine reports after the first sample; held = static in every sample;")
say("rose = how far her anchor rose by the sample taken while `up` was held; heap = peak used (jstat, 5 s samples);")
say("lag = Valkyrien Skies' \"Too many game frames in the game frame queue\" warnings in the run (its physics thread behind the server).")
say("")
if failures:
    say(f"RESULT: {len(failures)} problem(s) in {runs} runs")
    for f in failures:
        say("  " + f)
else:
    say(f"RESULT: all {runs} runs inside the tolerance")
open(os.path.join(out, "summary.txt"), "w").write("\n".join(lines) + "\n")
sys.exit(1 if failures else 0)
PY
status=$?
echo "==> summary in ${out}/summary.txt"
exit "${status}"
