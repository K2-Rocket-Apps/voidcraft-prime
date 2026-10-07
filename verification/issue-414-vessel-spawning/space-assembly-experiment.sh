#!/usr/bin/env bash
#
# Issue #414, Phase A: a throwaway live experiment on a real dedicated server (no client, so no X display).
#
# ADR-0111 D5 builds a vessel by assembling a 7x7 plate in the middle of the void of `voidcraft:space` and relies on three
# things nothing has shown together:
#   Q3  the assembler item assembles a plate in the void, where there is no ground under it;
#   Q4  the ship is discovered, becomes ACTIVE, and stays where it was made (the dimension has no gravity, ADR-0025 D9);
#   Q5  it keeps its place and its blocks for a while, and the space runtime tracks it.
# The developer command `ship spawnfixture` builds the same plate through the same route, and `execute in` puts it in the
# space dimension. Nothing else is asked.
#
# Usage: verification/issue-414-vessel-spawning/space-assembly-experiment.sh
# Output: the log under build/reports/runtime/, and the lines it concluded from on stdout.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "${repository_root}"

export JAVA_HOME="${JAVA_HOME:-/home/kihi2024/.local/jdks}"
export PATH="${JAVA_HOME}/bin:${PATH}"

report_dir="build/reports/runtime"
run_dir="run"
level_name="voidcraft-space-assembly-experiment"
log="${report_dir}/space-assembly-experiment.log"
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

: > "${log}"
mkfifo "${fifo_dir}/in"
setsid ./gradlew runServer --offline --no-daemon --console=plain -Dvoidcraft.devCommands=true \
    < "${fifo_dir}/in" > "${log}" 2>&1 &
group=$!
exec 3> "${fifo_dir}/in"
say() {
    echo "$1" >&3
}
wait_for "${log}" 'For help, type' 400

echo "==> assemble a plate in the middle of the void of voidcraft:space"
say "execute in voidcraft:space run voidcraftdev ship spawnfixture 150000 128 400"
wait_for "${log}" "assembled Valkyrien Skies ship [0-9]+ from a 7x7 stone plate \(49 blocks\) at 150000 128 400 in voidcraft:space" 90
sleep 12
say "voidcraftdev ship list"
sleep 3
say "voidcraftdev inspect ship 1"
sleep 3
say "voidcraftdev space stats"
sleep 3
echo "==> wait 20 s with nobody near, and look again"
sleep 20
say "voidcraftdev inspect ship 1"
sleep 3
say "voidcraftdev space stats"
sleep 3
say "stop"
wait_for "${log}" 'BUILD SUCCESSFUL|BUILD FAILED' 120 || true
exec 3>&-
wait "${group}" 2>/dev/null || true

echo
echo "==== what the server said ===="
grep -aE 'Server thread/(INFO|ERROR|WARN)' "${log}" \
    | grep -aE 'assembled|active ships|ship#|transform|kinematics|worldAnchor|position|velocity|tracked|space (stats|sky|cost)|[Ss]hip [0-9]|ERROR|WARN' \
    | grep -avE 'Mixin|data fixer|MassDatapack|Forge Config' \
    | sed -E 's/^\[[^]]*\] \[[^]]*\] //' | cut -c1-300 || true
