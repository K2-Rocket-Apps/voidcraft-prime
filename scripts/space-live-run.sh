#!/usr/bin/env bash
# Issue #37 / ADR-0025 acceptance criterion 6, live: a moving ship plus two real
# clients at representative large coordinates, with precision, render, and
# network behaviour measured, on the reference dedicated server.
#
# What it does, in order:
#   1. packages the dedicated server (scripts/package-dedicated-server.sh),
#      copies it to the remote host, and boots it on a fresh world;
#   2. installs the temporary SpaceWitness harness into the client source tree
#      (restored on exit) and launches two real clients, Pilot and Watcher, on
#      this machine's display, connected to the remote server;
#   3. for each rung — near Sol, across a sector boundary, and at the envelope —
#      spawns a real Valkyrien Skies hull in voidcraft:space, stands both players
#      on it, and flies it under its own thrust with the autopilot, measuring:
#        client:  frame times, the camera's ship-local drift (deck), raw and
#                 per-channel Voidcraft bytes, and the sky each client was sent;
#        server:  /voidcraftdev space stats — the space runtime's cost per tick,
#                 sky bytes, tick time and heap — on the reference hardware;
#   3b. a suited spacewalk at the envelope (ADR-0107): drift, a draining tank, no damage, no rewind;
#   4. sends the Watcher to a far sector and back (two-client near/far interest),
#      kicks and reconnects it (reconnect), and restarts the server with both
#      players and the hull out at the envelope (save/restart).
#
# Environment:
#   LIVE_SSH       how to reach the server host, as an ssh argument list
#                  (default: "kihi2024@192.168.0.67")
#   LIVE_ADDRESS   host:port clients connect to (default: 192.168.0.67:25565)
#   LIVE_REMOTE    server directory on the host (default: voidcraft-live)
#   LIVE_JAVA_HOME JDK 17 on the host (default: /usr/lib/jvm/java-17-openjdk-amd64)
#   LIVE_DISPLAY   X display for the clients (default: $DISPLAY). Use a real GPU
#                  display: render numbers from a software rasteriser mean nothing.
#   LIVE_OUT       evidence directory (default: build/reports/space-live-run/<utc>)
#   LIVE_SCALE_PROBE  optional: Issue #270's scale probe at these sizes, in thousands of blocks ("50 100")
#   LIVE_ENDEAVOURS   Endeavour counts to load-test, one round each (default "1 4 6"; empty skips)
#   LIVE_PREGEN       1 (default) generates and loads each arena before spawning; 0 measures without
set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

: "${JAVA_HOME:?set JAVA_HOME to a JDK 17 installation}"

read -r -a ssh_target <<< "${LIVE_SSH:-kihi2024@192.168.0.67}"
address="${LIVE_ADDRESS:-192.168.0.67:25565}"
remote_dir="${LIVE_REMOTE:-voidcraft-live}"
remote_java="${LIVE_JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
display="${LIVE_DISPLAY:-${DISPLAY:-}}"
out_dir="${LIVE_OUT:-build/reports/space-live-run/$(date -u +%Y%m%dT%H%M%SZ)}"
level_name="issue37-live"
players=(Pilot Watcher)

[ -n "${display}" ] || { echo "set LIVE_DISPLAY to a display with a real GPU" >&2; exit 2; }

harness_src="verification/issue-37-space-architecture/live/SpaceWitness.java.txt"
harness_dst="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/SpaceWitness.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

mkdir -p "${out_dir}"
out_dir="$(cd "${out_dir}" && pwd)"
summary="${out_dir}/summary.txt"
: > "${summary}"
backup_dir="$(mktemp -d)"
declare -A client_group=()
declare -A seq_no=()

record() { echo "$*" | tee -a "${summary}"; }

# -n: a remote command must never read this script's stdin. remote_in is the one that does.
remote() { ssh -n "${ssh_target[@]}" "$@"; }
remote_in() { ssh "${ssh_target[@]}" "$@"; }

# The JVM outlives the tmux session it runs in, so stopping is by server.pid: `stop` on the
# console, then wait for that process, then kill it. A second server started beside a live one
# halves the heap each has and loses the port; the first live run here froze for 40 s that way.
# Alive means: the pid in server.pid exists AND is our launcher. A pid reused by an unrelated
# process after the JVM exited must never be signalled.
remote_alive() {
    remote "p=\$(cat '${remote_dir}/server.pid' 2>/dev/null) && [ -n \"\$p\" ] \
        && [ \"\$(readlink /proc/\$p/cwd 2>/dev/null)\" = \"\$(cd '${remote_dir}' && pwd -P)\" ] \
        && tr '\\0' ' ' 2>/dev/null < /proc/\$p/cmdline | grep -q fabric-server-launch.jar"
}
remote_stop() {
    remote_alive || { remote "tmux kill-session -t voidcraft-live 2>/dev/null; true"; return 0; }
    remote "tmux send-keys -t voidcraft-live -l stop && tmux send-keys -t voidcraft-live Enter" 2>/dev/null || true
    local waited=0
    while remote_alive && [ "${waited}" -lt 90 ]; do sleep 2; waited=$((waited + 2)); done
    if remote_alive; then
        remote "kill -9 \$(cat '${remote_dir}/server.pid') 2>/dev/null; true"
    fi
    remote "rm -f '${remote_dir}/server.pid'; tmux kill-session -t voidcraft-live 2>/dev/null; true"
}


restore() {
    set +e
    for player in "${!client_group[@]}"; do
        kill -TERM "-${client_group[${player}]}" 2>/dev/null
    done
    sleep 3
    for player in "${!client_group[@]}"; do
        kill -KILL "-${client_group[${player}]}" 2>/dev/null
    done
    rm -f "${harness_dst}"
    [ -f "${backup_dir}/client-bootstrap" ] && cp "${backup_dir}/client-bootstrap" "${client_bootstrap}"
    rm -rf "${backup_dir}"
    remote_stop
    remote "cat '${remote_dir}'/console.log" > "${out_dir}/server-console.log" 2>/dev/null
}
trap restore EXIT
trap 'exit 143' TERM
trap 'exit 130' INT

if [ -e "${harness_dst}" ] || grep -q "SpaceWitness.register()" "${client_bootstrap}"; then
    echo "a previous run's temporary harness is still installed; restore it first:" >&2
    echo "  rm -f ${harness_dst}; git checkout -- ${client_bootstrap}" >&2
    trap - EXIT
    exit 2
fi

# ---------------------------------------------------------------------------
# 1. The server.
# ---------------------------------------------------------------------------
echo "==> packaging and deploying the dedicated server"
scripts/package-dedicated-server.sh "${repository_root}/build/server-dist" > "${out_dir}/package.log" 2>&1
cp build/server-dist/MANIFEST.txt "${out_dir}/server-manifest.txt"
remote "mkdir -p '${remote_dir}'"
remote_stop
remote "rm -rf '${remote_dir}'/mods"
tar -C build/server-dist -cf - . | remote_in "tar -C '${remote_dir}' -xf -"

remote_start() {
    if remote_alive; then
        echo "a server from ${remote_dir}/server.pid is still running; refusing to start a second" >&2
        return 1
    fi
    # -e, not a prefix assignment: a tmux server that is already running gives a new session its
    # own global environment, and the assignments would never reach start.sh.
    remote "cd '${remote_dir}' && : > console.log && tmux new-session -d -s voidcraft-live \
        -e JAVA_HOME=${remote_java} -e VOIDCRAFT_DEV_COMMANDS=true './start.sh 2>&1 | tee -a console.log'"
}

# sync-chunk-writes=false is required R710 tuning (ADR-0003's reference-server entry): an O_DSYNC 4 KiB
# write takes 23 ms on that VM's disk, every region write waits for one, and Valkyrien Skies' assembler
# waits on the server thread for a fresh shipyard chunk whose neighbour reads queue behind those writes.
# Measured on the R710 with one player online: 3-27 s server freezes per Endeavour built with it
# true, none after the first with it false. Every other performance script here sets it too.
remote_in "cd '${remote_dir}' && rm -rf '${level_name}' && printf 'eula=true\n' > eula.txt && cat > server.properties" <<PROPERTIES
level-name=${level_name}
sync-chunk-writes=false
level-type=minecraft\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
online-mode=false
enforce-secure-profile=false
view-distance=10
simulation-distance=8
max-players=4
server-port=${address##*:}
motd=Voidcraft issue 37 live run
PROPERTIES

remote "{ echo \"host: \$(hostname)\"; lscpu | grep -E 'Model name|^CPU\\(s\\)'; free -g | sed -n 2p; \
    ${remote_java}/bin/java -version 2>&1 | head -1; . /etc/os-release; echo \"os: \$PRETTY_NAME\"; }" \
    > "${out_dir}/server-host.txt"
remote_start

# Console input goes through tmux; output is read back from console.log.
console() {
    remote "tmux send-keys -t voidcraft-live -l $(printf '%q' "$1") && tmux send-keys -t voidcraft-live Enter"
}
server_lines() { remote "wc -l < '${remote_dir}'/console.log"; }
wait_server() {
    local pattern="$1" timeout="$2" from="${3:-1}" waited=0
    while [ "${waited}" -lt "${timeout}" ]; do
        if remote "tail -n +$(( from + 1 )) '${remote_dir}'/console.log | grep -qE -- $(printf '%q' "${pattern}")"; then
            return 0
        fi
        sleep 2; waited=$((waited + 2))
    done
    return 1
}
# $2 is a line count taken before the command: only lines written after it are searched.
server_grep() { remote "tail -n +$(( $2 + 1 )) '${remote_dir}'/console.log | grep -E -- $(printf '%q' "$1")" || true; }

echo "==> waiting for the dedicated server"
wait_server 'Done \(' 600 || { record "FAIL server did not start"; exit 1; }
record "$(server_grep 'space booted' 1 | tail -1)"

# ---------------------------------------------------------------------------
# 2. The clients.
# ---------------------------------------------------------------------------
cp "${client_bootstrap}" "${backup_dir}/client-bootstrap"
cp "${harness_src}" "${harness_dst}"
python3 - "${client_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
text = open(path).read()
text = text.replace("public void onInitializeClient() {",
                    "public void onInitializeClient() {\n        SpaceWitness.register();", 1)
open(path, "w").write(text)
PY
grep -q "SpaceWitness.register()" "${client_bootstrap}" || { echo "could not register the witness" >&2; exit 2; }

echo "==> compiling once, so the two client launches do not race to"
./gradlew classes clientClasses --no-daemon --console=plain -q > "${out_dir}/compile.log" 2>&1

client_dir() { echo "${repository_root}/run/live-$(echo "$1" | tr '[:upper:]' '[:lower:]')"; }
# One log per client session: a reconnected client starts its witness sequence at 1 again, and
# grepping a log that still held the last session's lines would match them at once.
declare -A session=()
client_log() { echo "${out_dir}/client-$(echo "$1" | tr '[:upper:]' '[:lower:]')-${session[$1]:-1}.log"; }

start_client() {
    local player="$1" dir
    dir="$(client_dir "${player}")"
    mkdir -p "${dir}"
    session[${player}]=$(( ${session[${player}]:-0} + 1 ))
    : > "${dir}/witness-control.txt"
    seq_no[${player}]=0
    cat > "${dir}/options.txt" <<OPTIONS
pauseOnLostFocus:false
renderDistance:10
simulationDistance:8
maxFps:260
enableVsync:false
fullscreen:false
onboardAccessibility:false
skipMultiplayerWarning:true
joinedFirstServer:true
narrator:0
tutorialStep:none
OPTIONS
    DISPLAY="${display}" setsid ./gradlew runClient --no-daemon --console=plain -Dvoidcraft.runHeap=4G \
        --args="--gameDir ${dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer ${address}" \
        > "$(client_log "${player}")" 2>&1 < /dev/null &
    local pid=$!
    sleep 1
    client_group[${player}]="$(ps -o pgid= -p "${pid}" | tr -d ' ')"
}

stop_client() {
    local player="$1"
    [ -n "${client_group[${player}]:-}" ] || return 0
    kill -TERM "-${client_group[${player}]}" 2>/dev/null || true
    sleep 5
    kill -KILL "-${client_group[${player}]}" 2>/dev/null || true
    unset "client_group[${player}]"
}

witness() {
    local player="$1"; shift
    local n=$(( ${seq_no[${player}]} + 1 ))
    seq_no[${player}]=${n}
    printf '%s %s\n' "${n}" "$*" >> "$(client_dir "${player}")/witness-control.txt"
    local waited=0
    while [ "${waited}" -lt 60 ]; do
        grep -qE "WITNESS ${n} " "$(client_log "${player}")" && return 0
        sleep 1; waited=$((waited + 1))
    done
    record "WITNESS_LOST ${player} ${n} $*"
    return 1
}
both() { for player in "${players[@]}"; do witness "${player}" "$@" || true; done; }

join() {
    local player="$1" from
    from="$(server_lines)"
    start_client "${player}"
    wait_server "${player} joined the game" 600 "${from}" || { record "FAIL ${player} did not join"; exit 1; }
    local waited=0
    until grep -q "WITNESS JOINED" "$(client_log "${player}")" || [ "${waited}" -ge 120 ]; do
        sleep 1; waited=$((waited + 1))
    done
    record "joined ${player}"
}

echo "==> launching Pilot and Watcher on ${display}"
for player in "${players[@]}"; do
    join "${player}"
    console "op ${player}"
    console "gamemode creative ${player}"
done
sleep 5

# ---------------------------------------------------------------------------
# 3. Rungs.
# ---------------------------------------------------------------------------
stats() {
    local tag="$1" from
    from="$(server_lines)"
    console "voidcraftdev space stats"
    wait_server 'server: last100Ticks' 30 "${from}" || true
    server_grep '(space: |space cost|space sky|server: last100Ticks|observer )' "${from}" \
        | sed "s/^/SERVER ${tag} /" >> "${summary}"
}

# Generate and load an area before anything is spawned or anyone arrives in it, and wait until the
# server says every probe point is loaded (VC-33's purpose, by hand), so arena generation is not
# paid for mid-run. (The 20-38 s stalls the first R710 runs saw while an Endeavour was built were not
# arena generation but synchronous chunk writes; see sync-chunk-writes above.) LIVE_PREGEN=0 skips it.
pregen() {
    local dimension="$1" x0="$2" z0="$3" x1="$4" z1="$5" from waited=0 tx tz
    [ "${LIVE_PREGEN:-1}" = 1 ] || return 0
    # /forceload takes at most 256 chunks a command (the first R710 run of this step asked for 756
    # and got nothing), so the area goes in 240-block tiles, which touch at most 16 x 16 chunks however they are aligned.
    for (( tx = x0; tx <= x1; tx += 240 )); do
        for (( tz = z0; tz <= z1; tz += 240 )); do
            console "execute in ${dimension} run forceload add ${tx} ${tz} $(( tx + 239 < x1 ? tx + 239 : x1 )) $(( tz + 239 < z1 ? tz + 239 : z1 ))"
        done
    done
    while [ "${waited}" -lt 240 ]; do
        from="$(server_lines)"
        console "execute in ${dimension} if loaded ${x0} 0 ${z0} if loaded ${x1} 0 ${z1} if loaded ${x0} 0 ${z1} if loaded ${x1} 0 ${z0} if loaded $(( (x0 + x1) / 2 )) 0 $(( (z0 + z1) / 2 )) run say PREGEN-READY"
        sleep 2; waited=$((waited + 2))
        if server_grep 'PREGEN-READY' "${from}" | grep -q .; then
            record "pregen ${dimension} ${x0},${z0}..${x1},${z1} loaded after ${waited}s"
            return 0
        fi
    done
    record "pregen ${dimension} ${x0},${z0}..${x1},${z1} not confirmed after ${waited}s"
}

pregen_release() {
    local dimension="$1" x0="$2" z0="$3" x1="$4" z1="$5" tx tz
    [ "${LIVE_PREGEN:-1}" = 1 ] || return 0
    for (( tx = x0; tx <= x1; tx += 240 )); do
        for (( tz = z0; tz <= z1; tz += 240 )); do
            console "execute in ${dimension} run forceload remove ${tx} ${tz} $(( tx + 239 < x1 ? tx + 239 : x1 )) $(( tz + 239 < z1 ? tz + 239 : z1 ))"
        done
    done
}

ship_id=""
known_ships=""
spawn_and_board() {
    local x="$1" y="$2" z="$3" from
    console "execute in voidcraft:space run forceload add $(( x - 16 )) $(( z - 16 )) $(( x + 16 )) $(( z + 16 ))"
    pregen voidcraft:space $(( x - 160 )) $(( z - 160 )) $(( x + 400 )) $(( z + 160 ))
    sleep 3
    from="$(server_lines)"
    console "execute in voidcraft:space run voidcraftdev ship spawnfixture ${x} ${y} ${z}"
    wait_server 'test ship assembled' 90 "${from}" || { record "FAIL no ship at ${x} ${y} ${z}"; return 1; }
    console "execute in voidcraft:space run tp Pilot ${x}.5 $(( y + 1 )) ${z}.5"
    console "execute in voidcraft:space run tp Watcher $(( x + 2 )).5 $(( y + 1 )) $(( z + 2 )).5"
    sleep 8
    console "execute in voidcraft:space run forceload remove $(( x - 16 )) $(( z - 16 )) $(( x + 16 )) $(( z + 16 ))"
    # Generated now, and the players aboard keep their own view loaded: forcing the area on would
    # leave each rung's arena ticking under every later one.
    pregen_release voidcraft:space $(( x - 160 )) $(( z - 160 )) $(( x + 400 )) $(( z + 160 ))
    # Long enough for the hull to be discovered and for the physics thread to report its mass,
    # which `fixture install` sizes its thrust from (scripts/helm-flight-smoke.sh records why).
    sleep 25
    # The spawn line names the engine's ship id; the Voidcraft id the helm takes is minted on
    # discovery, so it is read from `ship list` as the one id this run has not seen before.
    from="$(server_lines)"
    console "voidcraftdev ship list"
    wait_server 'active ships:' 30 "${from}" || { record "FAIL ship list"; return 1; }
    ship_id=""
    for candidate in $(server_grep 'active ships:' "${from}" | tail -1 | grep -oE 'ship#[0-9]+' | grep -oE '[0-9]+'); do
        if [[ " ${known_ships} " != *" ${candidate} "* ]]; then
            ship_id="${candidate}"
        fi
    done
    [ -n "${ship_id}" ] || { record "FAIL no new ship in ship list"; return 1; }
    known_ships="${known_ships} ${ship_id}"
    from="$(server_lines)"
    console "voidcraftdev fixture install ${ship_id}"
    wait_server 'installed fixture on ' 60 "${from}" || { record "FAIL fixture install ${ship_id}"; return 1; }
    sleep 5
}

rung() {
    local name="$1" x="$2" y="$3" z="$4" gx="$5" gz="$6" from
    record "== rung ${name} at ${x} ${y} ${z} -> ${gx} ${y} ${gz}"
    spawn_and_board "${x}" "${y}" "${z}" || return 0
    record "ship ${ship_id}"
    both report "${name}-boarded"
    both ships "${name}-boarded"
    # Weightless in space (ADR-0107): both hold on to the deck with sneak, so they ride the hull.
    both sneak on
    both deck on
    console "voidcraftdev space stats reset"
    both mark "${name}-start"
    sleep 15
    both mark "${name}-static"
    both sky "${name}-static"
    both fps "${name}-static"
    stats "${name}-static"
    console "voidcraftdev space stats reset"
    from="$(server_lines)"
    console "voidcraftdev helm ${ship_id} autopilot goto ${gx} ${y} ${gz}"
    sleep 20
    both mark "${name}-flight-a"
    both fps "${name}-flight-a"
    witness Pilot shot "${name}-pilot"
    witness Watcher shot "${name}-watcher"
    sleep 20
    both mark "${name}-flight-b"
    both report "${name}-flight"
    both sky "${name}-flight"
    console "voidcraftdev inspect flight ${ship_id}"
    sleep 3
    stats "${name}-flight"
    server_grep "(ok, |autopilot|nav:|pose|velocity)" "${from}" | sed "s/^/SERVER ${name}-flight /" >> "${summary}"
    console "voidcraftdev helm ${ship_id} stop"
    sleep 3
    both deck off
    both sneak off
}

# Near Sol: sector (0,0,0), the Sun and Earth in view. 100 km out, because the Sun's world
# radius is 6,960 m (696,000 km at 100,000:1) and a rung at the origin would sit inside it.
rung origin 100000 100 1000 100300 1000
# Across a sector boundary: start 150 m short of x = 500,000 and fly through it. The
# sky changes the tick the observer's sector does, not at the next refresh.
rung boundary 499850 100 1000 500150 1000
# The envelope: sector (6,0,6), six sectors from Sol and outside its interest.
rung envelope 6499000 100 6499000 6499300 6499000
envelope_ship="${ship_id}"

# ---------------------------------------------------------------------------
# 3b. ADR-0107 at the envelope: a suited spacewalk. Pilot, in survival in a full suit with a full
#     tank, pushes off the hull and drifts. Expected: a straight line, a draining tank, no damage,
#     and no rewind by the drift check.
# ---------------------------------------------------------------------------
record "== suited spacewalk at the envelope"
eva_from="$(server_lines)"
console "item replace entity Pilot armor.head with voidcraft:space_helmet"
console "item replace entity Pilot armor.chest with voidcraft:space_suit{\"voidcraft:air_ticks\":6000}"
console "item replace entity Pilot armor.legs with voidcraft:space_leggings"
console "item replace entity Pilot armor.feet with voidcraft:space_boots"
# On the envelope hull where she now is: the rung flew her from where she was built, so the deck is
# found from her pose rather than assumed (the first run teleported Pilot into empty space).
pose_from="$(server_lines)"
console "voidcraftdev inspect flight ${envelope_ship}"
wait_server '9 pose: at' 20 "${pose_from}" || true
# A missing pose line is EOF to read, and under set -e that would end the run here; anything that is
# not three numbers falls back to where the envelope rung was flown to.
deck_x="" deck_y="" deck_z=""
read -r deck_x deck_y deck_z < <(server_grep '9 pose: at' "${pose_from}" | tail -1 \
    | sed -nE 's/.*9 pose: at \(([-0-9.]+), ([-0-9.]+), ([-0-9.]+)\).*/\1 \2 \3/p') || true
number='^-?[0-9]+([.][0-9]+)?$'
[[ "${deck_x}" =~ ${number} && "${deck_y}" =~ ${number} && "${deck_z}" =~ ${number} ]] \
    || { record "spacewalk: no deck pose read; using the rung's target"; deck_x=6499300 deck_y=100 deck_z=6499000; }
deck_y="$(python3 -c "print(${deck_y} + 0.6)")"
console "execute in voidcraft:space run tp Pilot ${deck_x} ${deck_y} ${deck_z}"
witness Pilot sneak on
sleep 3
console "gamemode survival Pilot"
sleep 3
witness Pilot vitals "eva-before"
witness Pilot sneak off
witness Pilot push 0.0 0.15 0.0
sleep 3
witness Pilot vitals "eva-3s"
sleep 6
witness Pilot vitals "eva-9s"
sleep 6
witness Pilot vitals "eva-15s"
witness Pilot shot "eva-pilot"
witness Watcher shot "eva-watcher"
server_grep '(rewound|suffocated|death.attack|Pilot (died|was))' "${eva_from}" | sed 's/^/SERVER eva /' >> "${summary}"
console "gamemode creative Pilot"
console "execute in voidcraft:space run tp Pilot 6499000.5 101 6499000.5"
sleep 5

# ---------------------------------------------------------------------------
# 4. Interest, reconnect, restart — at the envelope, where it is hardest.
# ---------------------------------------------------------------------------
record "== near/far interest"
console "execute in voidcraft:space run tp Watcher 100000 140 1000"
sleep 6
both sky "split"
stats "split"
console "execute in voidcraft:space run tp Watcher 6499002.5 101 6499000.5"
sleep 6
both sky "rejoined"

record "== reconnect"
console "kick Watcher reconnect test"
sleep 5
stop_client Watcher
join Watcher
sleep 8
witness Watcher sky "reconnected"
witness Watcher report "reconnected"
stats "reconnected"

record "== save and restart with the hull and both players at the envelope"
console "save-all flush"
sleep 8
both mark "pre-restart"
remote_stop
for player in "${players[@]}"; do stop_client "${player}"; done
remote_start
wait_server 'Done \(' 600 || { record "FAIL server did not restart"; exit 1; }
record "$(server_grep 'space booted' 1 | tail -1)"
for player in "${players[@]}"; do join "${player}"; done
sleep 10
both report "restarted"
both ships "restarted"
both sky "restarted"
console "voidcraftdev inspect flight ${envelope_ship}"
sleep 3
stats "restarted"
from="$(server_lines)"
console "voidcraftdev ship list"
sleep 3
server_grep 'active ships' "${from}" | sed 's/^/SERVER restarted /' >> "${summary}"

# ---------------------------------------------------------------------------
# 5. Optional: Issue #270's scale probe on this host, one hull per size in LIVE_SCALE_PROBE (thousands
#    of blocks, space-separated: "50 100" for the alpha's 50k-100k ships, 250 for a Tempest-sized
#    capital). Each reports its build, discovery, topology, standing tick-time and memory cost on one
#    SCALEPROBE line — the single-instance numbers voidcraft-infrastructure#30 needs for the R710.
# ---------------------------------------------------------------------------
for probe_size in ${LIVE_SCALE_PROBE:-}; do
    record "== scale probe ${probe_size}k blocks"
    probe_from="$(server_lines)"
    console "execute in minecraft:overworld run tp Pilot 0 -59 0"
    sleep 5
    witness Pilot command "voidcraftdev scenario scaleprobe ${probe_size}" || true
    probe_waited=0
    until server_grep 'SCALEPROBE result|\[SCALE PROBE\] FAILED' "${probe_from}" | grep -q . \
            || [ "${probe_waited}" -ge 5400 ]; do
        sleep 15; probe_waited=$((probe_waited + 15))
    done
    record "scale probe ${probe_size}k waited ${probe_waited}s"
    server_grep 'SCALEPROBE|SCALE PROBE' "${probe_from}" | sed "s/^/SERVER probe-${probe_size}k /" >> "${summary}"
    stats "probe-${probe_size}k"
    console "voidcraftdev scenario stop"
    sleep 15
done

# ---------------------------------------------------------------------------
# 6. Endeavour load: the alpha's ship (#335, #323) on this host. For each count in LIVE_ENDEAVOURS
#    (default "1 4 6"; six is ShipSpawnService.MAX_SPAWNED), Endeavours are built in a ring about 90 m apart in the overworld's flat world,
#    inside every weapon's reach. One is flown on its autopilot; more are put weapons-free on each
#    other with ENGAGE ALL (ADR-0106) and left to fight. Server tick time and heap, both clients'
#    frames and bytes are measured, then every ship is despawned before the next count.
# ---------------------------------------------------------------------------
endeavour_ids=()
spawn_endeavour() {
    local x="$1" z="$2" from
    from="$(server_lines)"
    console "voidcraftdev ship spawn endeavour ${x} -60 ${z}"
    # "already stand" is the spawned-ship cap's refusal; without it a refused spawn waits out the timeout.
    if ! wait_server 'Endeavour spawned as ship#[0-9]+|still being built|already stand|refus|FAILED' 240 "${from}"; then
        record "FAIL endeavour at ${x} ${z} did not finish building"
        return 1
    fi
    local id
    id="$(server_grep 'spawned as ship#[0-9]+' "${from}" | grep -oE 'ship#[0-9]+' | tail -1 | grep -oE '[0-9]+')"
    [ -n "${id}" ] || { record "FAIL endeavour at ${x} ${z}: $(server_grep 'already stand|refus|FAILED|still being' "${from}" | tail -1)"; return 1; }
    endeavour_ids+=("${id}")
}

for count in ${LIVE_ENDEAVOURS-1 4 6}; do
    record "== endeavour x${count}"
    endeavour_ids=()
    centre_x=20000
    centre_z=20000
    pregen minecraft:overworld $(( centre_x - 192 )) $(( centre_z - 192 )) $(( centre_x + 192 )) $(( centre_z + 192 ))
    console "execute in minecraft:overworld run tp Pilot ${centre_x}.5 -20 ${centre_z}.5"
    console "execute in minecraft:overworld run tp Watcher $(( centre_x + 4 )).5 -20 ${centre_z}.5"
    sleep 8
    build_started="$(date +%s)"
    for i in $(seq 0 $(( count - 1 ))); do
        angle_x="$(python3 -c "import math; print(int(round(${centre_x} + 90*math.cos(2*math.pi*${i}/${count}))))")"
        angle_z="$(python3 -c "import math; print(int(round(${centre_z} + 90*math.sin(2*math.pi*${i}/${count}))))")"
        spawn_endeavour "${angle_x}" "${angle_z}" || true
    done
    record "endeavour x${count}: built ${#endeavour_ids[@]} in $(( $(date +%s) - build_started ))s: ships ${endeavour_ids[*]}"
    stats "endeavour-x${count}-built"
    console "voidcraftdev space stats reset"
    both mark "endeavour-x${count}-start"
    if [ "${count}" -eq 1 ] && [ "${#endeavour_ids[@]}" -eq 1 ]; then
        console "voidcraftdev helm ${endeavour_ids[0]} autopilot goto $(( centre_x + 300 )) -40 ${centre_z}"
    else
        for id in "${endeavour_ids[@]}"; do
            console "voidcraftdev engage ${id} on all"
        done
    fi
    for phase in 30 60 90; do
        sleep 30
        both mark "endeavour-x${count}-${phase}s"
        both fps "endeavour-x${count}-${phase}s"
        stats "endeavour-x${count}-${phase}s"
    done
    witness Watcher shot "endeavour-x${count}"
    if [ "${#endeavour_ids[@]}" -gt 0 ]; then
        from="$(server_lines)"
        console "voidcraftdev inspect combat ${endeavour_ids[0]}"
        sleep 3
        server_grep '(phase|target|salvo|decisions|ended)' "${from}" | head -12 | sed "s/^/SERVER endeavour-x${count} /" >> "${summary}"
        for id in "${endeavour_ids[@]}"; do
            console "voidcraftdev engage ${id} off"
        done
    fi
    console "voidcraftdev ship despawn all"
    pregen_release minecraft:overworld $(( centre_x - 192 )) $(( centre_z - 192 )) $(( centre_x + 192 )) $(( centre_z + 192 ))
    sleep 20
done

both mark END
sleep 3

# ---------------------------------------------------------------------------
# Evidence.
# ---------------------------------------------------------------------------
for player in "${players[@]}"; do
    cat "${out_dir}"/client-"$(echo "${player}" | tr '[:upper:]' '[:lower:]')"-*.log \
        | grep -E 'WITNESS (MARK|DECK|SKY|SHIPS|REPORT|FPS|SUMMARY|COUNTERS|JOINED|VITALS)' \
        | sed -E "s/^.*WITNESS/${player}/" >> "${summary}" || true
    mkdir -p "${out_dir}/screenshots"
    cp "$(client_dir "${player}")"/screenshots/*.png "${out_dir}/screenshots/" 2>/dev/null || true
done
echo "==> evidence in ${out_dir}"
