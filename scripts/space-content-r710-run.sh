#!/usr/bin/env bash
# Issue #38 slice 4 (ADR-0109 D12, acceptance criterion 7): the space content framework on the reference server, with
# one real client, measured: server tick time, the space runtime's own cost, bytes sent, heap and the collector, at
# 0, 32 and 64 simultaneously active objects, while the area is being built, while it stands, while an observer flies
# through it at 100 m/s, and after they leave.
#
# The server runs on the Proxmox VM ADR-0003 names as the reference machine (8 vCPU Xeon X5690, 32 GiB), in its OWN
# directory and on its OWN port, beside whatever else lives there: it never touches another directory, never reboots
# anything, and stops and removes only what it started. The client runs on this machine in an Xvfb display (software
# rendering: the client's frame time means nothing here; the renderer matrix is scripts/space-renderer-matrix.sh).
#
# What it measures, in order:
#   idle     the server with a player in the space dimension and nothing near: the cost of the framework at rest
#   build32  32 asteroids of radius 24 m placed within activation range, the default active cap: the tick cost while
#            they are built (about 1.5 million blocks at the default budget), the cap deferring the rest, and the
#            tickets held
#   steady32 the same, built and held
#   build64  the cap and the ticket limit raised to their ceilings (64 objects, 2,048 chunks) and the content
#            reloaded: the same two measurements
#   fly      the observer flies through a crowded belt at 100 m/s for 120 s: bytes sent against ADR-0003 (a mean of
#            8 KiB/s, 16 KiB in any tick), the cost of every sky, the tick time
#   leave    the observer goes 5 km away: everything is released and the tickets stop, the heap is read after
#
# Environment:
#   LIVE_SSH      how to reach the host, as an ssh argument list (default: "kihi2024@192.168.0.67")
#   LIVE_ADDRESS  host:port the client connects to; the port must be free on the host (default: 192.168.0.67:25577)
#   LIVE_REMOTE   the server directory on the host, relative to its home (default: voidcraft-live/issue38-s4)
#   LIVE_JAVA_HOME JDK 17 on the host (default: /usr/lib/jvm/java-17-openjdk-amd64)
#   LIVE_HEAP     the server's heap (default 12G, ADR-0003's reference heap; the host's own server holds another 12G of its 32 GiB)
#   LIVE_DISPLAY  an X display for the client (default :96, an Xvfb this script starts and stops)
#   LIVE_OUT      evidence directory (default: build/reports/space-content-r710/<utc>)
#   R710_STAGES   which parts to run, from: framework (idle to leave), vessels (4, then 8 hulls of 23,040 blocks) and sweep
#                 (the cost of 1, 2, 4 and 8 standing skiffs). Default "framework vessels". vessels and sweep need a server
#                 that builds vessels (Issue #414) and cannot be run together (ships stay once built).
#   R710_VESSEL_CAP, R710_SWEEP_COUNTS  the cap the vessel files declare (default 8, the ceiling since slice 4) and the
#                 sweep's counts (default "1 2 4 8"). The committed sweep ran "1 2 4 8 12 16 24 32" with a cap of 32, the ceiling
#                 then; it needs a build with that ceiling, and a count past the cap waits (RESIDENT_CAP) until it times out.
# The server runs with view-distance 10, simulation-distance 8 and a flat level type, sync-chunk-writes=false.
# Exit: 0 only when no wait timed out and ADR-0003's NETWORK limits held in every stage. The tick is reported for every stage
# (and a NOTE line says where ADR-0003's whole-server tick targets, p50 40 ms and p95 50 ms, were not met) but is judged in
# ADR-0109, not here.
set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

: "${JAVA_HOME:?set JAVA_HOME to a JDK 17 installation}"

read -r -a ssh_target <<< "${LIVE_SSH:-kihi2024@192.168.0.67}"
address="${LIVE_ADDRESS:-192.168.0.67:25577}"
remote_dir="${LIVE_REMOTE:-voidcraft-live/issue38-s4}"
remote_java="${LIVE_JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
heap="${LIVE_HEAP:-12G}"
display="${LIVE_DISPLAY:-:96}"
out_dir="${LIVE_OUT:-build/reports/space-content-r710/$(date -u +%Y%m%dT%H%M%SZ)}"
level_name="issue38-s4"
session_name="voidcraft-s4"
player="Pilot"
want() { case " ${stages} " in *" $1 "*) return 0 ;; esac; return 1; }

# The directory is removed and refilled below, so it is checked against one shape: voidcraft-live/issue38-<name>, no
# absolute path and no "..".
case "${remote_dir}" in
    voidcraft-live/issue38-*) ;;
    *) echo "refusing to use ${remote_dir}: this script only works in voidcraft-live/issue38-<name>" >&2; exit 2 ;;
esac
case "${remote_dir#voidcraft-live/}" in
    *[!A-Za-z0-9_-]*) echo "refusing to use ${remote_dir}: only letters, digits, - and _ after voidcraft-live/" >&2; exit 2 ;;
esac
stages="${R710_STAGES:-framework vessels}"
for stage_name in ${stages}; do
    case "${stage_name}" in
        framework|vessels|sweep) ;;
        *) echo "unknown stage ${stage_name} in R710_STAGES (framework, vessels, sweep)" >&2; exit 2 ;;
    esac
done
case " ${stages} " in
    *" vessels "*" sweep "*|*" sweep "*" vessels "*)
        echo "vessels and sweep cannot run together: the ships of one stay standing for the other" >&2; exit 2 ;;
esac
vessel_cap="${R710_VESSEL_CAP:-8}"
sweep_counts="${R710_SWEEP_COUNTS:-1 2 4 8}"

mkdir -p "${out_dir}"
out_dir="$(cd "${out_dir}" && pwd)"
summary="${out_dir}/summary.txt"
: > "${summary}"
failures=0
client_group=""
xvfb_pid=""

record() { echo "$*" | tee -a "${summary}"; }
fail() { record "FAIL $*"; failures=$((failures + 1)); }

remote() { ssh -n "${ssh_target[@]}" "$@"; }
remote_in() { ssh "${ssh_target[@]}" "$@"; }

remote_alive() {
    remote "p=\$(cat '${remote_dir}/server.pid' 2>/dev/null) && [ -n \"\$p\" ] \
        && [ \"\$(readlink /proc/\$p/cwd 2>/dev/null)\" = \"\$(cd '${remote_dir}' && pwd -P)\" ] \
        && tr '\\0' ' ' 2>/dev/null < /proc/\$p/cmdline | grep -q fabric-server-launch.jar"
}
remote_stop() {
    remote_alive || { remote "tmux kill-session -t =${session_name} 2>/dev/null; true"; return 0; }
    remote "tmux send-keys -t ${session_name} -l stop && tmux send-keys -t ${session_name} Enter" 2>/dev/null || true
    local waited=0
    while remote_alive && [ "${waited}" -lt 90 ]; do sleep 2; waited=$((waited + 2)); done
    if remote_alive; then
        remote "kill -9 \$(cat '${remote_dir}/server.pid') 2>/dev/null; true"
    fi
    remote "rm -f '${remote_dir}/server.pid'; tmux kill-session -t =${session_name} 2>/dev/null; true"
}

cleanup() {
    set +e
    # Never the process group this script itself runs in (a lost or zero group would take the shell with it).
    local own
    own="$(ps -o pgid= -p $$ | tr -d ' ')"
    if [ -n "${client_group}" ] && [ "${client_group}" != "0" ] && [ "${client_group}" != "${own}" ]; then
        kill -TERM "-${client_group}" 2>/dev/null
        sleep 3
        kill -KILL "-${client_group}" 2>/dev/null
    fi
    [ -n "${xvfb_pid}" ] && kill "${xvfb_pid}" 2>/dev/null
    remote_stop
    remote "cat '${remote_dir}'/console.log" > "${out_dir}/server-console.log" 2>/dev/null
    remote "cat '${remote_dir}'/gc.log" > "${out_dir}/gc.log" 2>/dev/null
    # Evidence is committed and a file with trailing blanks fails `git diff --check`: stripped last, when nothing writes.
    for file in "${out_dir}"/*.txt "${out_dir}"/*.log; do
        [ -f "${file}" ] && sed -i -E 's/[[:space:]]+$//' "${file}"
    done
}
trap cleanup EXIT
trap 'exit 143' TERM
trap 'exit 130' INT

# ---------------------------------------------------------------------------
# The server.
# ---------------------------------------------------------------------------
echo "==> packaging and deploying the dedicated server to ${remote_dir}"
scripts/package-dedicated-server.sh "${repository_root}/build/server-dist-s4" > "${out_dir}/package.log" 2>&1
cp build/server-dist-s4/MANIFEST.txt "${out_dir}/server-manifest.txt"
remote "mkdir -p '${remote_dir}'"
remote_stop
remote "rm -rf '${remote_dir}'/mods '${remote_dir}'/${level_name} '${remote_dir}'/gc.log"
tar -C build/server-dist-s4 -cf - . | remote_in "tar -C '${remote_dir}' -xf -"

# sync-chunk-writes=false is the reference server's required tuning (ADR-0003): an O_DSYNC write takes 23 ms on that
# VM's disk and every region write would wait for one.
remote_in "cd '${remote_dir}' && printf 'eula=true\n' > eula.txt && cat > server.properties" <<PROPERTIES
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
motd=Voidcraft issue 38 slice 4 measurement
PROPERTIES

# The curated content file: 64 asteroids of radius 24 m on a lattice round the origin, so that the nearest 32 are within the
# activation range of a player in a gap at the middle and the rest are not admitted at the default cap; and any number of
# further 24-rock lattices of the same rocks far away (one per budget set, so that each is built fresh), with the limits the
# stage runs under. $4 is a list of "label:x". The default pack's own belt is the flight's.
content_file() {
    local active="$1" tickets="$2" blocks="$3" sets="${4:-}"
    python3 -I - "${active}" "${tickets}" "${blocks}" "${sets}" <<'PY'
import json, sys
active, tickets, blocks = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3])
extra = [item.split(":") for item in sys.argv[4].split() if item]
curated = []
# A 9 x 9 lattice 52 m apart, nearest to the middle first, 64 of them: y alternates so the layers interleave.
cells = sorted(((x, z) for x in range(-4, 5) for z in range(-4, 5)), key=lambda c: (c[0] ** 2 + c[1] ** 2, c))
for index, (x, z) in enumerate(cells[:64]):
    curated.append({"id": "voidcraft:s4_rock_%d" % index, "type": "voidcraft:rock",
                    "at": [x * 52, 128 + (index % 3 - 1) * 20, z * 52], "radius_m": 24})
# A 5 x 5 lattice without its middle: 24 rocks, the player stands in the gap at (26, 26) of the middle.
small = sorted(((x, z) for x in range(-2, 3) for z in range(-2, 3) if (x, z) != (0, 0)),
               key=lambda c: (c[0] ** 2 + c[1] ** 2, c))
for label, offset in extra:
    for index, (x, z) in enumerate(small):
        curated.append({"id": "voidcraft:s4%s_rock_%d" % (label, index), "type": "voidcraft:rock",
                        "at": [int(offset) + x * 52, 128 + (index % 3 - 1) * 20, z * 52], "radius_m": 24})
print(json.dumps({
    "schema": 1,
    "curated": curated,
    "limits": {"max_active_objects": active, "realization_blocks_per_tick": blocks, "ticketed_chunks": tickets}}))
PY
}
remote "mkdir -p '${remote_dir}/${level_name}/voidcraft'"
content_file 32 512 2048 | remote_in "cat > '${remote_dir}/${level_name}/voidcraft/space-content.json'"

remote "{ echo \"host: \$(hostname)\"; lscpu | grep -E 'Model name|^CPU\\(s\\)'; free -m | sed -n 2p; \
    ${remote_java}/bin/java -version 2>&1 | head -1; . /etc/os-release; echo \"os: \$PRETTY_NAME\"; uptime; \
    ps -eo pcpu,rss,args --sort=-pcpu | head -4 | cut -c1-150; }" > "${out_dir}/server-host.txt"
record "host before: $(remote 'uptime' | sed 's/.*load average/load average/')"

remote "cd '${remote_dir}' && : > console.log && tmux new-session -d -s ${session_name} \
    -e JAVA_HOME=${remote_java} -e VOIDCRAFT_DEV_COMMANDS=true -e VOIDCRAFT_HEAP=${heap} \
    -e 'VOIDCRAFT_JVM_ARGS=-Xlog:gc*:file=gc.log:time,uptime -XX:+UseG1GC' \
    './start.sh 2>&1 | tee -a console.log'"

console() {
    remote "tmux send-keys -t ${session_name} -l $(printf '%q' "$1") && tmux send-keys -t ${session_name} Enter"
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
server_grep() { remote "tail -n +$(( $2 + 1 )) '${remote_dir}'/console.log | grep -E -- $(printf '%q' "$1")" || true; }

# Runs a command on the server and saves what it printed, between two markers, as <label>.txt.
ask() {
    local label="$1" command="$2" from
    from="$(server_lines)"
    console "say S4-BEGIN-${label}"
    console "${command}"
    console "say S4-END-${label}"
    # A failure is counted and the run goes on (set -e would otherwise end it before the evidence is read).
    wait_server "S4-END-${label}" 120 "${from}" || { fail "no answer to ${command}"; return 0; }
    remote "tail -n +$(( from + 1 )) '${remote_dir}'/console.log | sed -n '/S4-BEGIN-${label}/,/S4-END-${label}/p'" \
        | sed -E 's/^\[[0-9:]+\] \[[^]]*\](:| \([^)]*\)) ?//' > "${out_dir}/${label}.txt"
}

echo "==> waiting for the dedicated server"
wait_server 'Done \(' 600 || { fail "the server did not start"; exit 1; }
record "$(server_grep 'Voidcraft space content: ' 1 | tail -1 | sed -E 's/^\[[0-9:]+\] \[[^]]*\](:| \([^)]*\)) ?//')"

# ---------------------------------------------------------------------------
# The client: one real client, an observer in the space dimension.
# ---------------------------------------------------------------------------
Xvfb "${display}" -screen 0 1280x720x24 -nolisten tcp > "${out_dir}/xvfb.log" 2>&1 &
xvfb_pid=$!
sleep 2
client_dir="${repository_root}/run/s4-r710"
mkdir -p "${client_dir}"
cat > "${client_dir}/options.txt" <<OPTIONS
pauseOnLostFocus:false
renderDistance:4
simulationDistance:4
maxFps:30
enableVsync:false
fullscreen:false
onboardAccessibility:false
skipMultiplayerWarning:true
joinedFirstServer:true
narrator:0
tutorialStep:none
OPTIONS
from="$(server_lines)"
DISPLAY="${display}" setsid ./gradlew runClient --no-daemon --console=plain -Dvoidcraft.runHeap=3G \
    --args="--gameDir ${client_dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer ${address}" \
    > "${out_dir}/client.log" 2>&1 < /dev/null &
client_pid=$!
sleep 1
client_group="$(ps -o pgid= -p "${client_pid}" | tr -d ' ')"
wait_server "${player} joined the game" 600 "${from}" || { fail "${player} did not join"; exit 1; }
record "joined ${player}"
console "op ${player}"
console "gamemode spectator ${player}"
sleep 5

to_space() { console "execute in voidcraft:space run tp ${player} $1 $2 $3"; }
stats() {
    ask "$1-stats" "voidcraftdev space stats"
    ask "$1-activity" "voidcraftdev space activity"
}
# A fine-grained look at a step, one saved answer a second: the stats are reset, a second passes (20 ticks), and the
# answer is read, so the `space cost` and `server whole tick` lines of a sample are of that second alone. (The `server:` line
# is vanilla's own ring of the last 100 ticks, which a reset does not clear: it spans up to five seconds.) The loop runs on the
# host (one ssh call), so the seconds are the host's. The answers are cut out of the console log afterwards.
fine_sample() {
    local step="$1" seconds="$2" from
    from="$(server_lines)"
    remote "i=1; while [ \$i -le ${seconds} ]; do \
        tmux send-keys -t ${session_name} -l 'voidcraftdev space stats reset' && tmux send-keys -t ${session_name} Enter; \
        sleep 1; \
        tmux send-keys -t ${session_name} -l 'say S4-BEGIN-${step}-fine-'\$i && tmux send-keys -t ${session_name} Enter; \
        tmux send-keys -t ${session_name} -l 'voidcraftdev space stats' && tmux send-keys -t ${session_name} Enter; \
        tmux send-keys -t ${session_name} -l 'voidcraftdev space activity' && tmux send-keys -t ${session_name} Enter; \
        tmux send-keys -t ${session_name} -l 'say S4-END-${step}-fine-'\$i && tmux send-keys -t ${session_name} Enter; \
        i=\$((i + 1)); done"
    wait_server "S4-END-${step}-fine-${seconds}" 120 "${from}" \
        || { fail "no answer to the fine sampling of ${step}"; return 0; }
    remote "tail -n +$(( from + 1 )) '${remote_dir}'/console.log | sed -n '/S4-BEGIN-${step}-fine-1\$/,/S4-END-${step}-fine-${seconds}\$/p'" \
        | sed -E 's/^\[[0-9:]+\] \[[^]]*\](:| \([^)]*\)) ?//' > "${out_dir}/${step}-fine.txt"
}
# One number out of a saved answer: the first value after a name, as in `held=32/32` (the number before the slash) or
# `backlog=0`.
number() { grep -oE -- "$2=[0-9]+" "${out_dir}/$1.txt" | head -1 | grep -oE '[0-9]+$'; }
# Whether the placer has nothing left to do, from the stage's last `space activity`.
placer_idle() { [ "$(number "$1-activity" backlog)" = "0" ]; }

if want framework; then
# ---------------------------------------------------------------------------
# idle: in the space dimension, 2 km from anything.
# ---------------------------------------------------------------------------
to_space 2000.5 128.5 2000.5
sleep 20
console "voidcraftdev space stats reset"
sleep 30
stats idle

# ---------------------------------------------------------------------------
# build32: in a gap of the lattice (26 m from the four nearest rocks' centres, 37 m from each: clear of every rock, because a
# player inside an object that is being built stalls it, nobody being built into), the default cap of 32.
# ---------------------------------------------------------------------------
console "voidcraftdev space stats reset"
to_space 26.5 128.5 26.5
fine_sample build32 60
# Wait until the placer has nothing left, then measure the standing area.
waited=0
until placer_idle build32-wait || [ "${waited}" -ge 900 ]; do
    sleep 15; waited=$((waited + 15)); stats "build32-wait"
done
sleep 20
console "voidcraftdev space stats reset"
sleep 60
stats steady32
held32="$(number steady32-activity held || echo '?')"
record "held at the default cap: ${held32} (cap 32)"
if [ "${held32}" != "?" ] && [ "${held32}" -gt 32 ]; then fail "more than 32 objects held at the default cap"; fi

# ---------------------------------------------------------------------------
# build64: the ceilings, and a reload.
# ---------------------------------------------------------------------------
content_file 64 2048 2048 | remote_in "cat > '${remote_dir}/${level_name}/voidcraft/space-content.json'"
ask reload "voidcraftdev space content reload"
console "voidcraftdev space stats reset"
fine_sample build64 60
waited=0
until placer_idle build64-wait || [ "${waited}" -ge 1200 ]; do
    sleep 15; waited=$((waited + 15)); stats "build64-wait"
done
sleep 20
console "voidcraftdev space stats reset"
sleep 60
stats steady64
held64="$(number steady64-activity held || echo '?')"
record "held at the ceiling: ${held64} (cap 64)"
if [ "${held64}" != "?" ] && [ "${held64}" -gt 64 ]; then fail "more than 64 objects held at the ceiling"; fi

# ---------------------------------------------------------------------------
# budgets: 24 rocks of the same kind built fresh, each set far from the others, at four values of `realization_blocks_per_tick`, on
# the warm server, at the default 32 objects and 512 chunks. Each set is sampled a second at a time: the cost of the
# space step and of the whole tick while it builds.
# ---------------------------------------------------------------------------
sets=""
for budget in "b512 512 20000" "b1024 1024 40000" "b2048 2048 60000" "b4096 4096 80000"; do
    read -r label blocks offset <<< "${budget}"
    sets="${sets} ${label}:${offset}"
    content_file 32 512 "${blocks}" "${sets}" | remote_in "cat > '${remote_dir}/${level_name}/voidcraft/space-content.json'"
    ask "reload-${label}" "voidcraftdev space content reload"
    console "voidcraftdev space stats reset"
    to_space "$(( offset + 26 )).5" 128.5 26.5
    fine_sample "${label}" 40
    stats "${label}-wait"
    waited=0
    until placer_idle "${label}-wait" || [ "${waited}" -ge 300 ]; do
        sleep 10; waited=$((waited + 10)); stats "${label}-wait"
    done
done
content_file 32 512 2048 | remote_in "cat > '${remote_dir}/${level_name}/voidcraft/space-content.json'"
ask reload-fly "voidcraftdev space content reload"

# ---------------------------------------------------------------------------
# fly: 100 m/s through the belt for about 120 s, as 100 m jumps a second (a teleport a second: the server sees the position).
# Each batch of 30 jumps runs on the host in one ssh call, so a jump is a second and not a second plus a round trip (the
# committed run jumped from here, one ssh call each, and averaged 69 m/s); the stats between batches add about 2 s each.
# ---------------------------------------------------------------------------
fly_jumps() {
    # $1 the first x, $2 how many jumps
    remote "x=$1; i=0; while [ \$i -lt $2 ]; do \
        tmux send-keys -t ${session_name} -l \"execute in voidcraft:space run tp ${player} \${x}.5 128.5 0.5\" \
            && tmux send-keys -t ${session_name} Enter; \
        x=\$((x + 100)); i=\$((i + 1)); sleep 1; done"
}
console "voidcraftdev space stats reset"
x=147000
for batch in 1 2 3 4; do
    fly_jumps "${x}" 30
    x=$((x + 3000))
    if [ "${batch}" -lt 4 ]; then stats "fly-$((batch * 30))s"; fi
done
stats fly

# ---------------------------------------------------------------------------
# leave: 5 km away from everything, past the grace and the ticket lifespan.
# ---------------------------------------------------------------------------
to_space 2000.5 128.5 2000.5
sleep 45
stats leave
remote "tail -3 '${remote_dir}/gc.log'" > "${out_dir}/gc-tail.txt" 2>/dev/null || true
fi

# ---------------------------------------------------------------------------
# Vessels (Issue #414, ADR-0111 D10): what a standing ship costs. Both parts need a server that builds them. The player stays
# 2 km away: a vessel needs nobody near it.
# ---------------------------------------------------------------------------
if want vessels || want sweep; then
    templates_dir="${remote_dir}/${level_name}/voidcraft/vessels/voidcraft"
    remote "mkdir -p '${templates_dir}'"
    printf '%s' '{"schema":1,"id":"voidcraft:big_hull","palette":{"h":{"block":"minecraft:stone_bricks"}},"ops":[{"op":"fill","from":[-12,1,-12],"to":[11,40,11],"with":"h"}]}' \
        | remote_in "cat > '${templates_dir}/big_hull.json'"
    vessel_file() {
        # $1 how many big hulls, $2 how many survey skiffs, $3 the cap, $4 the id prefix (the first x is the index of the
        # vessel, 400 m apart along x from 300,000 at z 5,000, y 128: outside every region of the default pack)
        python3 -I - "$1" "$2" "$3" "${4:-r710_vessel}" <<'PY'
import json, sys
big, small, cap, prefix = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
vessels = []
for index in range(big + small):
    template = "voidcraft:big_hull" if index < big else "voidcraft:survey_skiff"
    vessels.append({"id": "voidcraft:%s_%d" % (prefix, index),
                    "spawn": {"template": template, "at": [300000 + index * 400, 128, 5000], "facing": "north",
                              "revision": 1}})
print(json.dumps({"schema": 1, "vessels": vessels, "limits": {"max_spawned_vessels": cap}}))
PY
    }
    standing_count() { grep -c ' STANDING ship#' "${out_dir}/$1.txt" 2>/dev/null || true; }
    # Declares the file, reloads, waits until every vessel of it stands (900 s at most) and says how long that took.
    vessels_stand() {
        local label="$1" total="$2" waited=0
        console "voidcraftdev space stats reset"
        ask "reload-${label}" "voidcraftdev space content reload"
        while :; do
            sleep 5; waited=$((waited + 5))
            ask "${label}-status" "voidcraftdev space vessels status"
            [ "$(standing_count "${label}-status")" -ge "${total}" ] && break
            [ "${waited}" -ge 900 ] && { fail "${label}: ${total} vessels were not all standing after 900 s"; break; }
        done
        record "${label}: $(standing_count "${label}-status") of ${total} standing after about ${waited} s"
    }
    to_space 2000.5 128.5 2000.5
    sleep 5
fi

if want vessels; then
    # 4 hulls of 23,040 blocks (the default cap and the largest hull a cap allows), then 4 more (the ceiling): what they cost
    # to build, in a tick, and in chunks. The committed run built 8, then 8 and 24 skiffs under the old ceiling of 32.
    stats vessels0
    for vessel_step in "vessels4 4 0 4" "vessels8 8 0 ${vessel_cap}"; do
        read -r label big small cap <<< "${vessel_step}"
        vessel_file "${big}" "${small}" "${cap}" | remote_in "cat > '${remote_dir}/${level_name}/voidcraft/space-content.json'"
        console "voidcraftdev space stats reset"
        ask "reload-${label}" "voidcraftdev space content reload"
        fine_sample "${label}" 60
        waited=0
        while :; do
            ask "${label}-status" "voidcraftdev space vessels status"
            [ "$(standing_count "${label}-status")" -ge $((big + small)) ] && break
            [ "${waited}" -ge 900 ] && { fail "${label}: ${big}+${small} vessels were not all standing after 900 s"; break; }
            sleep 15; waited=$((waited + 15))
        done
        record "${label}: $(standing_count "${label}-status") of $((big + small)) standing after about $((60 + waited)) s"
        sleep 20
        console "voidcraftdev space stats reset"
        sleep 60
        stats "${label}-steady"
        ask "${label}-ships" "voidcraftdev ship list"
    done
fi

# ---------------------------------------------------------------------------
# sweep: the steady cost of 1, 2, 4 and 8 survey skiffs (299 blocks each) standing (R710_SWEEP_COUNTS): per step, the whole tick
# over 30 s once everything stands and has settled, and the chunks the dimension holds; the log has what the world save before
# each ship cost. The committed sweep ran 1, 2, 4, 8, 12, 16, 24 and 32 with the cap at 32, the ceiling then (slice 4 lowered it
# to 8 because of this sweep); a count past R710_VESSEL_CAP waits on RESIDENT_CAP until it times out. A hull of 23,040 blocks costs
# what a skiff does (eight of each: 32.4 and 31.1 ms at p50, in the `vessels` stage and the sweep), so the sweep does not repeat
# for big hulls.
# R710_DESPAWN_ALL=1 then despawns every ship at once, a second apart, which is what ended the committed run at 32: about 91,000
# chunks lost their tickets in one tick, and the watchdog killed the server after 60 s in it. Off by default: it is a way to
# crash the server.
# ---------------------------------------------------------------------------
if want sweep; then
    last=0
    for count in ${sweep_counts}; do
        vessel_file 0 "${count}" "${vessel_cap}" skiff | remote_in "cat > '${remote_dir}/${level_name}/voidcraft/space-content.json'"
        vessels_stand "sweep-skiff-${count}" "${count}"
        sleep 30
        console "voidcraftdev space stats reset"
        sleep 30
        stats "sweep-skiff-${count}"
        last="${count}"
    done
    if [ "${R710_DESPAWN_ALL:-0}" = 1 ]; then
        for index in $(seq 0 $((last - 1))); do
            console "voidcraftdev space vessels despawn voidcraft:skiff_${index}"
            sleep 1
        done
        sleep 60
        ask sweep-after-despawn "voidcraftdev space vessels status"
        stats sweep-after-despawn
    fi
fi

if want vessels || want sweep; then
    remote "grep 'the world was saved in' '${remote_dir}'/console.log | sed -E 's/^\\[[0-9:]+\\] \\[[^]]*\\](:| \\([^)]*\\)) ?//'" \
        > "${out_dir}/vessel-saves.txt" || true
    record "vessel saves: $(wc -l < "${out_dir}/vessel-saves.txt") world saves, $(awk '{for (i=1;i<=NF;i++) if ($i=="in") {gsub("ms","",$(i+1)); s+=$(i+1); if ($(i+1)>m) m=$(i+1)}} END {printf "%d ms in all, the longest %d ms", s, m}' "${out_dir}/vessel-saves.txt")"
fi

# ---------------------------------------------------------------------------
# ADR-0003, read from the stats the stages saved: a mean of 8 KiB/s and 16 KiB in any one tick, for the one client.
# ---------------------------------------------------------------------------
for file in "${out_dir}"/*-stats.txt; do
    [ -f "${file}" ] || continue
    stage="$(basename "${file}" -stats.txt)"
    window="$(number "${stage}-stats" windowTicks || echo 0)"
    total="$(number "${stage}-stats" bytes || echo 0)"
    largest="$(number "${stage}-stats" maxSkyBytes || echo 0)"
    per_second="$(python3 -I -c "w=int('${window:-0}'); print(round(int('${total:-0}') / (w / 20.0), 1) if w else 0)")"
    record "${stage}: ${total} sky bytes in ${window} ticks = ${per_second} B/s (limit 8192), largest single sky ${largest} bytes (limit 16384)"
    record "${stage}: $(grep -E 'space cost|server: last100|server whole tick' "${file}" | tr '\n' ' ')"
    # ADR-0003's whole-server tick targets (p50 40 ms, p95 50 ms) are reported here and judged in ADR-0109.
    tick_note="$(python3 -I - "${file}" <<'PY'
import re, sys
text = open(sys.argv[1], encoding="utf-8", errors="replace").read()
match = re.search(r"server whole tick: samples=(\d+) p50Ms=([\d.]+) p95Ms=([\d.]+)", text)
if match and (float(match.group(2)) > 40.0 or float(match.group(3)) > 50.0):
    print("NOTE whole tick p50 %s ms, p95 %s ms: ADR-0003's targets (40 and 50) are not met" % (match.group(2), match.group(3)))
PY
)"
    [ -n "${tick_note}" ] && record "${stage}: ${tick_note}"
    if python3 -I -c "import sys; sys.exit(0 if float('${per_second}') > 8192 else 1)" || [ "${largest:-0}" -gt 16384 ]; then
        fail "${stage}: ADR-0003's limit is exceeded, which is a defect to fix, not a budget to raise"
    fi
done
record "host after: $(remote 'uptime' | sed 's/.*load average/load average/')"
record "failures: ${failures}"
[ "${failures}" -eq 0 ]
