#!/usr/bin/env bash
#
# Issue #414, Phase A: a throwaway live experiment on a real dedicated server (no client, so no X display).
#
# ADR-0111 D6 finds a content vessel's ship again by a label, the Valkyrien Skies slug the ship was given when it was
# assembled, and it relies on two facts about the engine. This measures both on the qualified build.
#
#   Q1  Does a slug somebody set survive a graceful restart, and survive a hard kill after the world was saved?
#       ADR-0005 O2 measured that the engine's own slug survives a restart; nothing measured a slug that was set. The
#       slug here is set with the engine's own `/vs rename`, which writes the same field as the public
#       ServerShip.setSlug that VsTestShipFixture.name uses. (The developer command `ship spawn` was tried first and
#       cannot answer this: it deletes its ships when the server stops.)
#   Q2  What happens to a ShipKey after a hard kill? ADR-0008 D3 and D4 write the key-to-engine-id file only when a ship
#       leaves ACTIVE (which never happens) and on a graceful stop, so a key minted since the last stop should be
#       re-minted. Boot 2 therefore makes two ships B and C (keys 2 and 3), saves and kills, and boot 3 reads their keys
#       back. (A first version also deleted B before the kill and found C's key unchanged, but the deletion itself wrote the
#       identity file, because a ship leaving ACTIVE is what triggers a write: it measured nothing about a stale file.)
#
# Three boots of one world, all with `ship spawnfixture`, which makes a persistent, unnamed 7x7 plate ship:
#   1. make ship A, name it, save, stop gracefully;
#   2. restart; ask by slug whether A's name survived (a rename by slug fails with "Ship not found" unless some ship has
#      it); make B and C, name C, save, KILL the whole process group;
#   3. restart; list ships; ask by slug for A's and C's names.
#
# What it can and cannot show: slug and key behaviour on these two restarts, on this build. It cannot show that they
# survive every crash: a kill between two saves loses whatever the engine had not saved.
#
# Usage: verification/issue-414-vessel-spawning/slug-persistence-experiment.sh
# Output: the log of each boot under build/reports/runtime/, and the lines it concluded from on stdout.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "${repository_root}"

export JAVA_HOME="${JAVA_HOME:-/home/kihi2024/.local/jdks}"
export PATH="${JAVA_HOME}/bin:${PATH}"

report_dir="build/reports/runtime"
run_dir="run"
level_name="voidcraft-vessel-experiment"
mkdir -p "${report_dir}" "${run_dir}"
rm -rf "${run_dir}/${level_name}" "${run_dir}/crash-reports"
printf 'eula=true\n' > "${run_dir}/eula.txt"

server_port="$(python3 - <<'PY'
import socket
with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    print(probe.getsockname()[1])
PY
)"
cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level_name}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=4
simulation-distance=4
max-players=1
online-mode=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

fifo_dir="$(mktemp -d)"
trap 'rm -rf "${fifo_dir}"' EXIT
group=""

wait_for() {
    local file="$1" pattern="$2" timeout="$3" waited=0
    while [ "${waited}" -lt "${timeout}" ]; do
        if grep -aqE -- "${pattern}" "${file}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    echo "TIMEOUT waiting for '${pattern}' in ${file}" >&2
    return 1
}

boot() {
    local log="$1"
    : > "${log}"
    rm -f "${fifo_dir}/in"
    mkfifo "${fifo_dir}/in"
    setsid ./gradlew runServer --offline --no-daemon --console=plain -Dvoidcraft.devCommands=true \
        < "${fifo_dir}/in" > "${log}" 2>&1 &
    group=$!
    exec 3> "${fifo_dir}/in"
    wait_for "${log}" 'For help, type' 400
}

say() {
    echo "$1" >&3
}

graceful_stop() {
    local log="$1"
    say "stop"
    wait_for "${log}" 'BUILD SUCCESSFUL|BUILD FAILED' 120 || true
    exec 3>&-
    wait "${group}" 2>/dev/null || true
}

hard_kill() {
    kill -KILL "-${group}" 2>/dev/null || true
    exec 3>&-
    wait "${group}" 2>/dev/null || true
}

# The engine id the fixture reported most recently in a log.
last_engine_id() {
    grep -aoE 'Valkyrien Skies ship [0-9]+ from a 7x7' "$1" | tail -1 | sed -E 's/Valkyrien Skies ship ([0-9]+) from.*/\1/'
}

make_ship() {
    local log="$1" x="$2"
    say "voidcraftdev ship spawnfixture ${x} -60 8"
    wait_for "${log}" "assembled Valkyrien Skies ship [0-9]+ from a 7x7 stone plate \(49 blocks\) at ${x} -60 8" 60
    sleep 12
    say "voidcraftdev ship list"
    sleep 3
}

log1="${report_dir}/vessel-experiment-1.log"
log2="${report_dir}/vessel-experiment-2.log"
log3="${report_dir}/vessel-experiment-3.log"

echo "==> boot 1: make ship A, name it, save, stop gracefully"
boot "${log1}"
make_ship "${log1}" 8
id_a="$(last_engine_id "${log1}")"
say "vs rename @v[id=${id_a}] vessel-probe-a"
sleep 3
say "save-all flush"
wait_for "${log1}" 'Saved the game' 60
graceful_stop "${log1}"

echo "==> boot 2: restart, does A's name survive, make B and C, name C, save, KILL"
boot "${log2}"
sleep 30
say "voidcraftdev ship list"
sleep 3
say "vs rename @v[slug=vessel-probe-a] vessel-probe-a2"
sleep 3
make_ship "${log2}" 40
id_b="$(last_engine_id "${log2}")"
make_ship "${log2}" 72
id_c="$(last_engine_id "${log2}")"
say "vs rename @v[id=${id_c}] vessel-probe-c"
sleep 3
say "voidcraftdev ship list"
sleep 3
say "save-all flush"
wait_for "${log2}" 'Saved the game' 60
hard_kill

echo "==> boot 3: restart after the kill"
boot "${log3}"
sleep 30
say "voidcraftdev ship list"
sleep 3
say "vs rename @v[slug=vessel-probe-a2] vessel-probe-a3"
sleep 3
say "vs rename @v[slug=vessel-probe-c] vessel-probe-c2"
sleep 3
say "vs rename @v[slug=vessel-probe-a] vessel-probe-should-not-exist"
sleep 3
graceful_stop "${log3}"

echo
echo "engine ids: A=${id_a} B=${id_b} C=${id_c}"
echo "==== what each boot said ===="
for log in "${log1}" "${log2}" "${log3}"; do
    echo "--- ${log}"
    grep -aE 'Server thread/(INFO|ERROR|WARN)' "${log}" \
        | grep -aE 'active ships|no active ships|assembled Valkyrien|vessel-probe|[Ss]hip|[Rr]ename|Unknown|Incorrect|Expected' \
        | grep -avE 'Voidcraft space|damage protection|voidcraftdev|Mixin' \
        | sed -E 's/^\[[^]]*\] \[[^]]*\] //' | cut -c1-240 || true
done
