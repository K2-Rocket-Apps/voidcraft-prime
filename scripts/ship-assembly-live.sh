#!/usr/bin/env bash
# Issue 815: real Survival client crafts, places, opens, rescans, breaks and recovers the core.
# Uses the player-usability driver on a dedicated server. Run nothing else under Gradle.
set -uo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"
phases="assembly"
out_dir="${ASSEMBLY_OUT:-build/reports/issue-815-assembly}"
server_log="${out_dir}/server.log"
client_log="${out_dir}/client.log"
video="${out_dir}/player-usability.mp4"
state_file=""
session_dir="$(mktemp -d "${TMPDIR:-/tmp}/voidcraft-assembly-815.XXXXXXXX")" || {
    echo "could not create the isolated assembly test directory" >&2
    exit 2
}
case "${session_dir}" in
    /*/voidcraft-assembly-815.*) [ -d "${session_dir}" ] || exit 2 ;;
    *) echo "invalid assembly test directory" >&2; exit 2 ;;
esac
run_dir="${session_dir}/server"
client_dir="${session_dir}/client"
control_file="${client_dir}/driver-control.txt"
level_name="voidcraft-assembly-815"
display_number="${ASSEMBLY_DISPLAY:-:82}"
player="Pilot"

harness_src="verification/issue-815-ship-assembly/AssemblyDriver.java.txt"
harness_dst="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/PlayerDriver.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
server_pattern="-Dfabric.dli.config=${repository_root}/.gradle/loom-cache/launch.cfg -Dfabric.dli.env=server"

# Never overwrite a pre-existing harness, world, or client profile.
if [ -e "${harness_dst}" ]; then
    echo "assembly harness target already exists; refusing to overwrite it" >&2
    exit 2
fi
mkdir -p "${out_dir}" "${run_dir}" "${client_dir}"
backup_dir="${session_dir}/backup"
mkdir -p "${backup_dir}"
server_pid_file="${session_dir}/server.pid"
init_script="${session_dir}/assembly-run.gradle"
export ASSEMBLY_SERVER_DIR="$(realpath --relative-to="${repository_root}" "${run_dir}")"
cat > "${init_script}" <<'GRADLE'
gradle.projectsEvaluated {
    rootProject.loom.runs.named("server") { runDir = System.getenv("ASSEMBLY_SERVER_DIR") }
}
GRADLE
state_file="${backup_dir}/state.txt"
: > "${state_file}"
server_properties_touched=0
eula_created=0
if [ -f "${run_dir}/server.properties" ]; then
    cp "${run_dir}/server.properties" "${backup_dir}/server.properties"
fi
if [ -f "${run_dir}/eula.txt" ]; then
    cp "${run_dir}/eula.txt" "${backup_dir}/eula.txt"
fi
started_server=""
server_finished=0
installed_harness=0
bootstrap_patched=0
pipeline_pid=""

restore() {
    set +e
    if [ "${server_finished}" -eq 0 ] && [ -s "${server_pid_file}" ]; then
        server_pid="$(cat "${server_pid_file}")"
        kill -TERM -- "-${server_pid}" 2>/dev/null || true
        for attempt in $(seq 1 10); do
            kill -0 -- "-${server_pid}" 2>/dev/null || break
            sleep 1
        done
        kill -KILL -- "-${server_pid}" 2>/dev/null || true
        [ -n "${pipeline_pid}" ] && wait "${pipeline_pid}" 2>/dev/null || true
    fi
    ffmpeg_pid="$(grep -E '^FFMPEG_PID=' "${state_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
    client_group="$(grep -E '^CLIENT_GROUP=' "${state_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
    xvfb_pid="$(grep -E '^XVFB_PID=' "${state_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
    [ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3
    [ -n "${client_group}" ] && kill -TERM "-${client_group}" 2>/dev/null && sleep 5 && kill -KILL "-${client_group}" 2>/dev/null
    [ -n "${xvfb_pid}" ] && kill "${xvfb_pid}" 2>/dev/null
    bootstrap_conflict=0
    if [ "${bootstrap_patched}" -eq 1 ]; then
        if cmp -s "${backup_dir}/client-bootstrap-patched" "${client_bootstrap}"; then
            cp "${backup_dir}/client-bootstrap" "${client_bootstrap}"
        else
            bootstrap_conflict=1
            echo "bootstrap changed; preserving it and ${harness_dst}" >&2
        fi
    fi
    if [ "${bootstrap_conflict}" -eq 0 ] && [ "${installed_harness}" -eq 1 ] \
            && cmp -s "${harness_src}" "${harness_dst}"; then
        rm -f "${harness_dst}"
    fi
    if [ "${server_properties_touched}" -eq 1 ]; then
        if [ -f "${backup_dir}/server.properties" ]; then
            cp "${backup_dir}/server.properties" "${run_dir}/server.properties"
        else
            rm -f "${run_dir}/server.properties"
        fi
    fi
    if [ "${eula_created}" -eq 1 ]; then rm -f "${run_dir}/eula.txt"; fi
    rm -rf "${session_dir}"
}
trap restore EXIT
trap 'exit 143' TERM
trap 'exit 130' INT

if [ -e "${harness_dst}" ] || grep -q "PlayerDriver.register()" "${client_bootstrap}"; then
    echo "a previous run's harness is still installed; rm ${harness_dst}; git checkout -- ${client_bootstrap}" >&2
    exit 2
fi
if pgrep -f -- "${server_pattern}" > /dev/null; then
    echo "a development server from this checkout is already running" >&2
    exit 2
fi

cp "${client_bootstrap}" "${backup_dir}/client-bootstrap"
set -C
if cat "${harness_src}" > "${harness_dst}"; then
    installed_harness=1
else
    echo "could not exclusively install assembly driver" >&2
    exit 2
fi
set +C
python3 - "${client_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
text = open(path).read()
text = text.replace("public void onInitializeClient() {",
                    "public void onInitializeClient() {\n        PlayerDriver.register();", 1)
open(path, "w").write(text)
PY
cp "${client_bootstrap}" "${backup_dir}/client-bootstrap-patched"
bootstrap_patched=1

echo "==> compiling once"
./gradlew classes --no-daemon --console=plain -q --offline || exit 1

if [ ! -e "${run_dir}/eula.txt" ]; then
    printf 'eula=true\n' > "${run_dir}/eula.txt"
    eula_created=1
elif ! grep -q '^eula=true' "${run_dir}/eula.txt"; then
    echo "run/eula.txt does not accept the Minecraft EULA" >&2
    exit 2
fi
: > "${state_file}"; : > "${control_file}"; : > "${server_log}"; : > "${client_log}"
server_properties_touched=1
server_port="$(python3 -c 'import socket;s=socket.socket();s.bind(("127.0.0.1",0));print(s.getsockname()[1])')"
cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level_name}
level-type=minecraft\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
spawn-protection=0
allow-flight=true
view-distance=12
simulation-distance=10
max-players=2
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
difficulty=peaceful
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES
cat > "${client_dir}/options.txt" <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:12
simulationDistance:10
narrator:0
tutorialStep:none
joinedFirstServer:true
autoJump:true
OPTIONS

remember() { printf '%s=%s\n' "$1" "$2" >> "${state_file}"; }
wait_server() {
    local waited=0
    while [ "${waited}" -lt "$2" ]; do
        grep -qE -- "$1" "${server_log}" && return 0
        sleep 1; waited=$((waited + 1))
    done
    return 1
}
count_server() { grep -cE -- "$1" "${server_log}" || true; }
# wait_new <pattern> <seconds>: waits for one more occurrence than there is now.
wait_new() {
    local before waited=0
    before="$(count_server "$1")"
    while [ "${waited}" -lt "$2" ]; do
        [ "$(count_server "$1")" -gt "${before}" ] && return 0
        sleep 1; waited=$((waited + 1))
    done
    return 1
}
seq_no=0
# d <verb> [args]: hands one line to the driver and waits for its acknowledgement.
d() {
    seq_no=$((seq_no + 1))
    printf '%s %s\n' "${seq_no}" "$*" >> "${control_file}"
    local waited=0
    while [ "${waited}" -lt "${D_TIMEOUT:-120}" ]; do
        if grep -qE "DRIVER ${seq_no} (OK|FAIL) " "${client_log}"; then
            grep -E "DRIVER ${seq_no} (OK|FAIL) " "${client_log}" | tail -1 | sed -E 's/^.*DRIVER /DRIVER /' >> "${out_dir}/steps.txt"
            grep -qE "DRIVER ${seq_no} OK " "${client_log}" && return 0
            return 1
        fi
        sleep 1; waited=$((waited + 1))
    done
    echo "DRIVER ${seq_no} LOST $*" >> "${out_dir}/steps.txt"
    return 1
}
note() { echo "say MARK $*"; echo "MARK $*" >> "${out_dir}/steps.txt"; sleep 1; }
ship_id() {
    grep -oE "Endeavour=ship#[0-9]+" "${server_log}" | tail -1 | sed 's/.*#//'
}
ensure_sandbox() {
    if ! grep -q "Endeavour=ship#" "${server_log}" || [ -n "${1:-}" ]; then
        echo "voidcraftdev scenario stop"
        sleep 8
        : > "${out_dir}/.sandbox-mark"
        local before
        before="$(count_server '\[SANDBOX\] .*Bridge, forward')"
        d cmd voidcraftdev scenario sandbox ship endeavour
        local waited=0
        until [ "$(count_server '\[SANDBOX\] .*Bridge, forward')" -gt "${before}" ] || [ "${waited}" -ge 600 ]; do
            sleep 1; waited=$((waited + 1))
        done
        sleep 3
    fi
    d find
}
# The lines one server command printed after a `say` marker, as the server log has them.
after_marker() {
    python3 - "${server_log}" "$1" <<'PY'
import sys
lines = open(sys.argv[1], errors="replace").read().splitlines()
marker = sys.argv[2]
last = max((i for i, line in enumerate(lines) if line.endswith("[Server] " + marker)), default=None)
if last is not None:
    for line in lines[last + 1:]:
        print(line.split("(Minecraft) ", 1)[-1])
PY
}
flight() {
    # $1 label: records the server's own reading of the flight chain.
    echo "say FLIGHT $1"
    echo "voidcraftdev inspect flight $(ship_id)"
    sleep 1
}

start_client() {
    Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out_dir}/xvfb.log" 2>&1 &
    local xvfb_pid=$!
    sleep 2
    kill -0 "${xvfb_pid}" 2>/dev/null || return 1
    remember XVFB_PID "${xvfb_pid}"
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${client_dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${client_log}" 2>&1 < /dev/null &
    local client_pid=$!
    sleep 1
    remember CLIENT_GROUP "$(ps -o pgid= -p "${client_pid}" 2>/dev/null | tr -d ' ')"
}
start_recording() {
    ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 12 -i "${display_number}" \
        -c:v libx264 -preset veryfast -crf 28 -pix_fmt yuv420p "${video}" < /dev/null > "${out_dir}/ffmpeg.log" 2>&1 &
    remember FFMPEG_PID $!
}

drive() {
    wait_server 'For help, type' 600 || { echo stop; return 1; }
    start_client || { echo stop; return 1; }
    wait_server "${player} joined the game" 900 || { echo stop; return 1; }
    local waited=0
    until grep -q "DRIVER JOINED" "${client_log}" || [ "${waited}" -ge 120 ]; do
        sleep 1; waited=$((waited + 1))
    done
    echo "op ${player}"
    echo "gamemode survival ${player}"
    echo "fill -2 63 -2 6 63 4 minecraft:stone"
    echo "tp ${player} 3 64 2"
    echo "setblock 0 64 0 minecraft:crafting_table"
    echo "setblock 1 64 0 minecraft:stone"
    echo "give ${player} minecraft:iron_ingot 7"
    echo "give ${player} minecraft:copper_ingot 1"
    echo "give ${player} minecraft:redstone 1"
    echo "recipe give ${player} voidcraft:ship_assembly_core"
    sleep 8
    d useabs 0 64 0 up || return 1
    d wait 20 || return 1
    d craftcore || return 1
    d wait 20 || return 1
    d takecore || return 1
    d wait 20 || return 1
    d close || return 1
    d corecount 1 || return 1
    d selectcore || return 1
    d useabs 1 64 0 east || return 1
    d wait 30 || return 1
    d corecount 0 || return 1
    d useabs 2 64 0 north || return 1
    d wait 20 || return 1
    d checkcore || return 1
    d button Rescan || return 1
    d wait 40 || return 1
    d checkcore rescanned || return 1
    d shot assembly-screen || return 1
    d close || return 1
    echo "tp ${player} 3.25 64 0.5"
    sleep 3
    d breakcore 2 64 0 || return 1
    d wait 40 || return 1
    d corecount 1 || return 1
    d selectcore || return 1
    echo stop
}

echo "==> dedicated server and Survival client"
started_server=1
: > "${out_dir}/steps.txt"
set -o pipefail
{ drive; result=$?; [ "${result}" -eq 0 ] || echo stop; exit "${result}"; } |
    timeout --signal=TERM --kill-after=30 2400 setsid bash -c \
        'echo $$ > "$1"; shift; exec ./gradlew -I "$1" runServer --no-daemon --offline --console=plain' \
        _ "${server_pid_file}" "${init_script}" 2>&1 | tee -a "${server_log}" > /dev/null &
pipeline_pid=$!
wait "${pipeline_pid}"
pipeline_status=$?
[ "${pipeline_status}" -eq 0 ] && server_finished=1
cat "${out_dir}/steps.txt"
[ -s "${client_dir}/screenshots/assembly-screen.png" ] || exit 1
cp "${client_dir}/screenshots/assembly-screen.png" "${out_dir}/assembly-screen.png"
[ "${pipeline_status}" -eq 0 ] &&
    ! grep -qE 'DRIVER [0-9]+ (FAIL|LOST)' "${out_dir}/steps.txt"
