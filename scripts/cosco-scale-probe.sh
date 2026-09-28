#!/usr/bin/env bash
#
# Issue #270 / ADR-0069: measure what a USS Cosco-sized hull costs a real server, before the real
# Cosco is designed around the numbers. One dedicated server and one development client per size.
#
# For each size (thousands of blocks, default "250 500 1000"):
#
#   1. A fresh superflat world. The client ("Watcher") joins; the console makes it an operator.
#   2. The client types ONE command: /voidcraftdev scenario scaleprobe <size>. The server builds the
#      probe hull (ScaleProbeHull) through ScenarioBuild.streamedShip, waits for discovery, the
#      atmosphere mirror and both topologies, measures idle tick time and heap, and logs one
#      `SCALEPROBE result ...` line and one `SCALEPROBE points ...` line.
#   3. The console teleports the player to the bow, the stern, a nacelle tail and the bridge in turn.
#      At each, the client reports every ship it has loaded and whether it is standing inside one
#      (`WITNESS SHIPS`): the answer to "does a hull this long stay loaded at its ends".
#   4. With PROBE_VS_LOAD_DISTANCE set, the console also puts the player at two exterior vantage
#      points and the client saves a screenshot at each.
#   5. `scenario stop`, timed, then the server stops.
#
# Environment:
#   PROBE_VS_LOAD_DISTANCE   e.g. 1024 — Valkyrien Skies' shipLoadDistance for the run (the unload
#                            distance is set 20% above it). Unset: Valkyrien Skies' own default (128).
#   PROBE_SERVER_HEAP        server -Xmx, default 6G (recorded with the numbers)
#   PROBE_CLIENT_HEAP        client -Xmx, default 3G
#   PROBE_BUILD_BUDGET       -Dvoidcraft.scenario.buildMutationsPerTick for the run (default: the code's)
#   PROBE_RENDER_DISTANCE    client and server view distance in chunks, default 16
#   PROBE_OUT                output directory, default build/reports/cosco-scale-probe
#   PROBE_JFR                non-empty: record a Java Flight Recorder profile of the server (server.jfr)
#
# Usage: scripts/cosco-scale-probe.sh [size ...]
# Needs: JDK 17, Xvfb, ffmpeg (for nothing but Xvfb here), python3.
# Exit:  0 when every size reported a SCALEPROBE result; 1 otherwise. The numbers are in
#        ${PROBE_OUT}/summary.txt and each size's server and client logs.

set -euo pipefail

sizes=("$@")
[ "${#sizes[@]}" -eq 0 ] && sizes=(250 500 1000)
repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

out_root="${PROBE_OUT:-build/reports/cosco-scale-probe}"
run_dir="run"
client_dir="${repository_root}/run/probe-client"
control_file="${client_dir}/witness-control.txt"
level_name="voidcraft-scale-probe"
display_number="${PROBE_DISPLAY:-:97}"
player="Watcher"
server_heap="${PROBE_SERVER_HEAP:-6G}"
client_heap="${PROBE_CLIENT_HEAP:-3G}"
render_distance="${PROBE_RENDER_DISTANCE:-16}"
load_distance="${PROBE_VS_LOAD_DISTANCE:-}"
build_budget="${PROBE_BUILD_BUDGET:-}"
vs_config="${run_dir}/config/valkyrienskies/vs-core-server.toml"

harness_src="verification/cosco-scale-probe/ProbeWitness.java.txt"
harness_dst="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/ProbeWitness.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

mkdir -p "${out_root}" "${run_dir}" "${client_dir}"
backup_dir="$(mktemp -d)"
server_pattern="-Dfabric.dli.config=${repository_root}/.gradle/loom-cache/launch.cfg -Dfabric.dli.env=server"
started_server=""

restore() {
    set +e
    [ -n "${client_group:-}" ] && kill -TERM "-${client_group}" 2>/dev/null && sleep 5 \
        && kill -KILL "-${client_group}" 2>/dev/null
    [ -n "${xvfb_pid:-}" ] && kill "${xvfb_pid}" 2>/dev/null
    [ -n "${started_server}" ] && pkill -f -- "${server_pattern}" 2>/dev/null
    rm -f "${harness_dst}"
    [ -f "${backup_dir}/client-bootstrap" ] && cp "${backup_dir}/client-bootstrap" "${client_bootstrap}"
    if [ -f "${backup_dir}/server.properties" ]; then
        cp "${backup_dir}/server.properties" "${run_dir}/server.properties"
    elif [ -n "${wrote_properties:-}" ]; then
        rm -f "${run_dir}/server.properties"
    fi
    if [ -f "${backup_dir}/vs-config" ]; then
        cp "${backup_dir}/vs-config" "${vs_config}"
    elif [ -f "${backup_dir}/vs-config-absent" ]; then
        rm -f "${vs_config}"
    fi
    rm -rf "${backup_dir}"
}
trap restore EXIT
trap 'exit 143' TERM
trap 'exit 130' INT

if [ -e "${harness_dst}" ] || grep -q "ProbeWitness.register()" "${client_bootstrap}"; then
    echo "a previous run's temporary harness is still installed; restore it first:" >&2
    echo "  rm -f ${harness_dst}; git checkout -- ${client_bootstrap}" >&2
    trap - EXIT
    exit 2
fi
# Only a Gradle build of THIS checkout can recompile the classes the live server loads; builds in
# other worktrees are someone else's and are left alone.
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

cp "${client_bootstrap}" "${backup_dir}/client-bootstrap"
cp "${harness_src}" "${harness_dst}"
python3 - "${client_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
text = open(path).read()
text = text.replace("public void onInitializeClient() {",
                    "public void onInitializeClient() {\n        ProbeWitness.register();", 1)
open(path, "w").write(text)
PY
grep -q "ProbeWitness.register()" "${client_bootstrap}" || { echo "could not register the witness" >&2; exit 2; }

mkdir -p "$(dirname "${vs_config}")"
if [ -f "${vs_config}" ]; then
    cp "${vs_config}" "${backup_dir}/vs-config"
else
    : > "${backup_dir}/vs-config-absent"
fi
if [ -n "${load_distance}" ]; then
    unload_distance="$(python3 -c "print(float(${load_distance}) * 1.2)")"
    if [ -f "${vs_config}" ] && grep -q '^shipLoadDistance' "${vs_config}"; then
        sed -i "s/^shipLoadDistance = .*/shipLoadDistance = ${load_distance}.0/; s/^shipUnloadDistance = .*/shipUnloadDistance = ${unload_distance}/" "${vs_config}"
    else
        printf 'shipLoadDistance = %s.0\nshipUnloadDistance = %s\n' "${load_distance}" "${unload_distance}" >> "${vs_config}"
    fi
else
    # Valkyrien Skies' own default: leave no override in place.
    [ -f "${vs_config}" ] && sed -i '/^shipLoadDistance/d; /^shipUnloadDistance/d' "${vs_config}"
fi

echo "==> compiling once, so the server and client launches below do not race to"
./gradlew classes --no-daemon --console=plain -q

[ -f "${run_dir}/server.properties" ] && cp "${run_dir}/server.properties" "${backup_dir}/server.properties"
wrote_properties=1
printf 'eula=true\n' > "${run_dir}/eula.txt"
cat > "${client_dir}/options.txt" <<OPTIONS
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:${render_distance}
simulationDistance:10
fov:0.25
narrator:0
tutorialStep:none
joinedFirstServer:true
chatScale:0.8
OPTIONS

summary="${out_root}/summary.txt"
{
    echo "# scale probe $(date -u +%FT%TZ)"
    echo "# host: $(nproc) CPUs, $(free -g | awk '/Mem:/ {print $2}') GB RAM, $(uname -r)"
    echo "# java: $(java -version 2>&1 | head -1)"
    echo "# server heap ${server_heap}, client heap ${client_heap}, render distance ${render_distance},"\
        "VS shipLoadDistance ${load_distance:-default(128)}, build budget ${build_budget:-default}"
} >> "${summary}"

verdict=0

probe_size() {
    local size="$1"
    local out_dir="${out_root}/${size}k${load_distance:+-vs${load_distance}}"
    local server_log="${out_dir}/server.log"
    local client_log="${out_dir}/client.log"
    local state_file="${out_dir}/state.txt"
    mkdir -p "${out_dir}"
    : > "${server_log}"; : > "${client_log}"; : > "${state_file}"; : > "${control_file}"
    rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports" "${client_dir:?}/screenshots"
    local server_port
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
view-distance=${render_distance}
simulation-distance=10
max-players=2
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
max-tick-time=-1
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

    remember() { printf '%s=%s\n' "$1" "$2" >> "${state_file}"; }
    wait_server() {
        local waited=0
        while [ "${waited}" -lt "$2" ]; do
            grep -qE -- "$1" "${server_log}" && return 0
            sleep 1; waited=$((waited + 1))
        done
        return 1
    }
    local seq_no=0
    witness() {
        seq_no=$((seq_no + 1))
        printf '%s %s\n' "${seq_no}" "$*" >> "${control_file}"
        local waited=0
        while [ "${waited}" -lt 90 ]; do
            grep -qE "WITNESS ${seq_no} " "${client_log}" && return 0
            sleep 1; waited=$((waited + 1))
        done
        remember WITNESS_LOST "${seq_no} $*"
        return 1
    }
    start_client() {
        Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out_dir}/xvfb.log" 2>&1 &
        xvfb_pid=$!
        sleep 2
        DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain \
            "-Dvoidcraft.runHeap=${client_heap}" \
            --args="--gameDir ${client_dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
            > "${client_log}" 2>&1 < /dev/null &
        local client_pid=$!
        sleep 1
        client_group="$(ps -o pgid= -p "${client_pid}" 2>/dev/null | tr -d ' ' || true)"
    }
    drive() {
        wait_server 'For help, type' 600 || { echo stop; return 0; }
        start_client
        wait_server "${player} joined the game" 900 || { echo stop; return 0; }
        local waited=0
        until grep -q "WITNESS JOINED" "${client_log}" || [ "${waited}" -ge 120 ]; do sleep 1; waited=$((waited + 1)); done
        echo "op ${player}"
        echo "time set noon"
        echo "gamerule doDaylightCycle false"
        echo "gamerule doWeatherCycle false"
        sleep 8
        witness mark START || { echo stop; return 0; }
        local began
        began="$(date +%s)"
        witness command "voidcraftdev scenario scaleprobe ${size}" || { echo stop; return 0; }
        waited=0
        until grep -qE "SCALEPROBE result|\[SCALE PROBE\] FAILED" "${server_log}" || [ "${waited}" -ge 5400 ]; do
            sleep 5; waited=$((waited + 5))
        done
        remember PROBE_SECONDS "$(( $(date +%s) - began ))"
        if ! grep -q "SCALEPROBE result" "${server_log}"; then
            remember OUTCOME FAILED
            echo "voidcraftdev scenario status"
            sleep 3
            echo "voidcraftdev scenario stop"
            sleep 10
            echo stop
            return 0
        fi
        remember OUTCOME RESULT
        witness mark BUILT
        # The walk: the ends of the hull, then the bridge.
        local points
        points="$(grep -oE 'SCALEPROBE points .*' "${server_log}" | tail -1 | sed 's/^SCALEPROBE points //')"
        for entry in ${points}; do
            local name="${entry%%=*}"
            local xyz="${entry#*=}"
            echo "tp ${player} ${xyz//,/ }"
            sleep 15
            witness ships "${name}"
            witness mark "${name}"
            witness report "${name}"
        done
        if [ -n "${load_distance}" ]; then
            # Two exterior views, computed from the bow and stern the probe reported.
            local views
            views="$(python3 - "${points}" <<'PY'
import math, sys
pts = dict(p.split("=") for p in sys.argv[1].split())
bow = [float(v) for v in pts["bow"].split(",")]
stern = [float(v) for v in pts["stern"].split(",")]
cx, cy, cz = [(b + s) / 2 for b, s in zip(bow, stern)]
length = math.dist(bow, stern)
ax, az = (bow[0] - stern[0]) / length, (bow[2] - stern[2]) / length
px, pz = -az, ax
def view(name, fwd, side, up):
    x = cx + ax * fwd * length + px * side * length
    z = cz + az * fwd * length + pz * side * length
    y = cy + up * length
    dx, dy, dz = cx - x, cy - y, cz - z
    yaw = math.degrees(math.atan2(-dx, dz))
    pitch = -math.degrees(math.atan2(dy, math.hypot(dx, dz)))
    print(f"{name} {x:.1f} {y:.1f} {z:.1f} {yaw:.1f} {pitch:.1f}")
view("front-three-quarter", 0.55, 0.55, 0.22)
view("side", 0.0, 0.85, 0.05)
PY
)"
            while read -r name x y z yaw pitch; do
                [ -z "${name}" ] && continue
                echo "tp ${player} ${x} ${y} ${z} ${yaw} ${pitch}"
                sleep 45
                witness ships "${name}"
                witness shot "probe-${size}k-${name}"
                witness mark "${name}"
            done <<< "${views}"
        fi
        local stop_began
        stop_began="$(date +%s)"
        echo "voidcraftdev scenario stop"
        wait_server "Cleanup complete|Cleanup finished with" 600 || true
        remember STOP_SECONDS "$(( $(date +%s) - stop_began ))"
        witness mark END
        sleep 3
        echo stop
    }

    echo "==> ${size}k blocks: dedicated server (${server_heap}) + client"
    started_server=1
    local server_args=("-Dvoidcraft.devCommands=true" "-Dvoidcraft.runHeap=${server_heap}")
    [ -n "${build_budget}" ] && server_args+=("-Dvoidcraft.scenario.buildMutationsPerTick=${build_budget}")
    [ -n "${PROBE_JFR:-}" ] && server_args+=("-Dvoidcraft.runJfr=${repository_root}/${out_dir}/server.jfr")
    set +e
    drive | ./gradlew runServer --no-daemon --console=plain "${server_args[@]}" 2>&1 | tee -a "${server_log}" > /dev/null
    set -e
    [ -n "${client_group:-}" ] && kill -TERM "-${client_group}" 2>/dev/null && sleep 5 \
        && kill -KILL "-${client_group}" 2>/dev/null
    client_group=""
    [ -n "${xvfb_pid:-}" ] && kill "${xvfb_pid}" 2>/dev/null
    xvfb_pid=""
    started_server=""
    if [ -d "${client_dir}/screenshots" ]; then
        cp "${client_dir}"/screenshots/*.png "${out_dir}/" 2>/dev/null || true
    fi
    {
        echo "## ${size}k"
        grep -E "^(OUTCOME|PROBE_SECONDS|STOP_SECONDS|WITNESS_LOST)=" "${state_file}" || true
        grep -oE "SCALEPROBE .*|Scale Probe built: .*|\[SCALE PROBE\] FAILED.*" "${server_log}" || true
        grep -oE "WITNESS (SHIPS|MARK) .*" "${client_log}" || true
        grep -cE "Can't keep up!" "${server_log}" | sed 's/^/cant_keep_up_warnings=/' || true
    } >> "${summary}"
    grep -q '^OUTCOME=RESULT' "${state_file}" || verdict=1
}

for size in "${sizes[@]}"; do
    probe_size "${size}"
done
echo "==> summary: ${summary}"
tail -n 60 "${summary}"
exit "${verdict}"
