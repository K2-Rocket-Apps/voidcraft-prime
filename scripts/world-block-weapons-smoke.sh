#!/usr/bin/env bash
#
# Live world-block collision gate. A placed beam mount on a real Valkyrien Skies ship fires through
# the Tactical station command path at two ordinary world-space walls on a dedicated server. The
# first shot must remove exactly one glass cell. After that wall is cleared, the second must stop at
# bedrock without changing it. A real client receives both authoritative tracers and reports their
# world-space endpoints, proving neither shot was presented as a max-range miss or a hull hit.
#
# Usage: scripts/world-block-weapons-smoke.sh
# Needs: JDK 17 and Xvfb. The temporary client probe is removed on exit.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
server_log="${report_dir}/world-block-weapons-server.log"
client_log="${report_dir}/world-block-weapons-client.log"
summary_file="${report_dir}/world-block-weapons-smoke.txt"
run_dir="run"
level_name="voidcraft-world-block-weapons"
client_dir="${run_dir}/world-block-weapons-client"
player="TerrainWitness"
display_number="${WORLD_BLOCK_WEAPONS_DISPLAY:-:97}"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
probe_source="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/WorldBlockSmokeProbe.java"

plate_x=8
plate_y=-60
plate_z=8

mkdir -p "${report_dir}" "${run_dir}" "${client_dir}"
command -v Xvfb >/dev/null 2>&1 || { echo "FAIL: Xvfb is required" >&2; exit 2; }
if [ -e "${probe_source}" ] || grep -q 'WorldBlockSmokeProbe.register()' "${client_bootstrap}"; then
    echo "FAIL: a previous world-block client probe is still installed; restore it before running" >&2
    exit 2
fi

backup_dir="$(mktemp -d)"
cp "${client_bootstrap}" "${backup_dir}/client-bootstrap"
restore() {
    set +e
    [ -n "${client_group:-}" ] && kill -TERM "-${client_group}" 2>/dev/null
    [ -n "${xvfb_pid:-}" ] && kill "${xvfb_pid}" 2>/dev/null
    rm -f "${probe_source}"
    cp "${backup_dir}/client-bootstrap" "${client_bootstrap}"
    rm -rf "${backup_dir}"
}
trap restore EXIT
trap 'exit 143' TERM
trap 'exit 130' INT

# The probe reads the same bounded client tracer store the renderer uses. It logs each shot once,
# including the server-supplied world span; no production receiver or packet format is patched.
cat > "${probe_source}" <<'JAVA'
package dev.voidcraft.adapter.fabric.client;

import dev.voidcraft.adapter.fabric.client.weapon.WeaponFireClientState;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class WorldBlockSmokeProbe {
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/world-block-smoke");
    private static long lastTracerTick = -1;
    private static boolean ready;

    private WorldBlockSmokeProbe() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.level == null) {
                return;
            }
            if (!ready) {
                ready = true;
                LOGGER.info("WORLD-BLOCK-SMOKE CLIENT-READY");
            }
            for (var tracer : WeaponFireClientState.effects().tracers(WeaponFireClientState.tick())) {
                if (tracer.startTick() <= lastTracerTick) {
                    continue;
                }
                lastTracerTick = tracer.startTick();
                tracer.worldSpan().ifPresentOrElse(
                        span -> LOGGER.info("WORLD-BLOCK-SMOKE TRACER hit={} endpoint={}",
                                tracer.hit(), span.endpoint()),
                        () -> LOGGER.info("WORLD-BLOCK-SMOKE TRACER missing-world-span"));
            }
        });
    }
}
JAVA
python3 - "${client_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
text = open(path, encoding="utf-8").read()
needle = "public void onInitializeClient() {"
if text.count(needle) != 1:
    raise SystemExit("client bootstrap initializer signature changed")
open(path, "w", encoding="utf-8").write(
    text.replace(needle, needle + "\n        WorldBlockSmokeProbe.register();", 1))
PY

rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${server_log}"
: > "${client_log}"
: > "${summary_file}"
server_port="$(python3 -c 'import socket;s=socket.socket();s.bind(("127.0.0.1",0));print(s.getsockname()[1])')"
cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level_name}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
spawn-protection=0
view-distance=6
simulation-distance=6
max-players=2
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

wait_server() {
    local pattern="$1" seconds="$2" waited=0
    while [ "${waited}" -lt "${seconds}" ]; do
        grep -qE -- "${pattern}" "${server_log}" && return 0
        sleep 1; waited=$((waited + 1))
    done
    return 1
}

wait_client() {
    local pattern="$1" seconds="$2" waited=0
    while [ "${waited}" -lt "${seconds}" ]; do
        grep -qE -- "${pattern}" "${client_log}" && return 0
        sleep 1; waited=$((waited + 1))
    done
    return 1
}

frame_cells() {
    python3 - "${server_log}" <<'PY'
import math, re, sys
log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
matches = re.findall(
    r"modelAnchor=ModelPoint\[x=(-?[0-9.eE+]+), y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\], "
    r"worldAnchor=WorldPoint\[x=(-?[0-9.eE+]+), y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\]",
    log)
if not matches:
    print("NONE")
else:
    print(" ".join(str(math.floor(float(v))) for v in matches[-1]))
PY
}

start_client() {
    Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp \
        > "${report_dir}/world-block-weapons-xvfb.log" 2>&1 &
    xvfb_pid=$!
    sleep 2
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${repository_root}/${client_dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${client_log}" 2>&1 < /dev/null &
    client_pid=$!
    sleep 1
    client_group="$(ps -o pgid= -p "${client_pid}" 2>/dev/null | tr -d ' ' || true)"
}

count_wall() { # marker, block, wall-x, min-y, max-y, min-z, max-z
    echo "say WORLD-BLOCK-SMOKE-COUNT-$1"
    echo "clone $3 $4 $6 $3 $5 $7 200 -60 200 filtered minecraft:$2"
    sleep 2
}

drive_console() {
    wait_server 'For help, type' 300 || { echo "stop"; return 0; }
    echo "forceload add $((plate_x - 8)) $((plate_z - 8)) $((plate_x + 32)) $((plate_z + 8))"
    echo "forceload add 195 195 220 220"
    echo "voidcraftdev ship spawnfixture ${plate_x} ${plate_y} ${plate_z}"
    wait_server 'Voidcraft developer test ship assembled' 90 || { echo "stop"; return 0; }
    sleep 25
    echo "voidcraftdev ship list"
    wait_server 'active ships: ship#[0-9]+' 60 || { echo "stop"; return 0; }
    local ship
    ship="$(grep -oE 'active ships: ship#[0-9]+' "${server_log}" | tail -1 | grep -oE '[0-9]+$')"
    printf 'SHIP=%s\n' "${ship}" >> "${summary_file}"
    echo "voidcraftdev inspect ship ${ship}"
    wait_server 'frame: ShipFrame\[' 60 || { echo "stop"; return 0; }
    local mx my mz wx wy wz
    read -r mx my mz wx wy wz <<< "$(frame_cells)"
    if [ "${mx}" = "NONE" ] || [ -z "${wz:-}" ]; then
        echo "stop"; return 0
    fi
    local mount_y=$((my + 1))
    # Reactor is behind the east-facing muzzle. A reactor placed in front would make this an
    # own-hull strike, so the mount's firing path leaves the plate clear.
    echo "setblock $((mx + 3)) ${mount_y} ${mz} voidcraft:beam_mount[facing=east]"
    echo "setblock $((mx + 2)) ${mount_y} ${mz} voidcraft:reactor_core"
    echo "setblock ${mx} ${mount_y} $((mz + 1)) voidcraft:tactical_console"
    sleep 12
    echo "voidcraftdev inspect component ${ship}"
    wait_server 'component#[0-9]+ voidcraft:weapon/beam_mount' 60 || { echo "stop"; return 0; }
    local mount
    mount="$(grep -oE 'component#[0-9]+ voidcraft:weapon/beam_mount' "${server_log}" \
        | tail -1 | grep -oE '[0-9]+')"

    # These are Minecraft world cells, well beyond the assembled plate's seven-cell footprint.
    # Broad Y/Z faces make the gate insensitive to the plate settling a fraction of a block.
    local glass_x=$((wx + 18)) bedrock_x=$((wx + 24))
    local low_y=$((wy - 3)) high_y=$((wy + 8))
    local low_z=$((wz - 6)) high_z=$((wz + 6))
    printf 'GLASS_X=%s\nBEDROCK_X=%s\n' "${glass_x}" "${bedrock_x}" >> "${summary_file}"
    echo "fill ${glass_x} ${low_y} ${low_z} ${glass_x} ${high_y} ${high_z} minecraft:glass"
    echo "fill ${bedrock_x} ${low_y} ${low_z} ${bedrock_x} ${high_y} ${high_z} minecraft:bedrock"
    sleep 3
    count_wall GLASS-BEFORE glass "${glass_x}" "${low_y}" "${high_y}" "${low_z}" "${high_z}"
    count_wall BEDROCK-BEFORE bedrock "${bedrock_x}" "${low_y}" "${high_y}" "${low_z}" "${high_z}"

    start_client
    wait_server "${player} joined the game" 180 || { echo "stop"; return 0; }
    wait_client 'WORLD-BLOCK-SMOKE CLIENT-READY' 120 || { echo "stop"; return 0; }
    echo "gamemode spectator ${player}"
    echo "tp ${player} ${wx} $((wy + 5)) ${wz}"
    sleep 3

    echo "say WORLD-BLOCK-SMOKE-FIRE-GLASS"
    echo "voidcraftdev fire ${ship} ${mount}"
    sleep 3
    count_wall GLASS-AFTER glass "${glass_x}" "${low_y}" "${high_y}" "${low_z}" "${high_z}"

    # Clear the first face so the next paid shot must reach the unbreakable face behind it.
    echo "fill ${glass_x} ${low_y} ${low_z} ${glass_x} ${high_y} ${high_z} minecraft:air"
    sleep 6
    echo "say WORLD-BLOCK-SMOKE-FIRE-BEDROCK"
    echo "voidcraftdev fire ${ship} ${mount}"
    sleep 3
    count_wall BEDROCK-AFTER bedrock "${bedrock_x}" "${low_y}" "${high_y}" "${low_z}" "${high_z}"
    echo "stop"
}

echo "==> compiling the temporary client tracer probe" >&2
./gradlew classes --no-daemon --console=plain -q
echo "==> running world-block collision on dedicated server ${server_port} with real client" >&2
set +e
drive_console | ./gradlew runServer --no-daemon --console=plain \
    -Dvoidcraft.devCommands=true 2>&1 | tee -a "${server_log}"
gradle_status="${PIPESTATUS[1]}"
set -e

python3 - "${server_log}" "${client_log}" "${summary_file}" "${gradle_status}" <<'PY'
import re, sys
server = open(sys.argv[1], encoding="utf-8", errors="replace").read()
client = open(sys.argv[2], encoding="utf-8", errors="replace").read()
summary = open(sys.argv[3], "a", encoding="utf-8")
failures = []
if int(sys.argv[4]) != 0:
    failures.append(f"dedicated server exited with status {sys.argv[4]}")

def count(label):
    marker = "WORLD-BLOCK-SMOKE-COUNT-" + label
    start = server.find(marker)
    if start < 0:
        failures.append("missing " + marker)
        return None
    end = server.find("WORLD-BLOCK-SMOKE-COUNT-", start + len(marker))
    segment = server[start:end if end >= 0 else None]
    found = re.search(r"Successfully cloned (\d+) block|No blocks were cloned", segment)
    if not found:
        failures.append("no clone result after " + marker)
        return None
    return int(found.group(1) or 0)

glass_before = count("GLASS-BEFORE")
glass_after = count("GLASS-AFTER")
bedrock_before = count("BEDROCK-BEFORE")
bedrock_after = count("BEDROCK-AFTER")
if glass_before is not None and glass_after is not None and glass_after != glass_before - 1:
    failures.append(f"glass wall lost {glass_before - glass_after} cells, expected one beam-struck cell")
if bedrock_before is not None and bedrock_after is not None and bedrock_after != bedrock_before:
    failures.append(f"unbreakable bedrock wall changed from {bedrock_before} to {bedrock_after} cells")
if server.count("was APPLIED") < 2:
    failures.append("two Tactical fire requests were not applied")

summary.flush()
with open(sys.argv[3], encoding="utf-8") as existing:
    locations = {key: int(value) for key, value in
                 re.findall(r"^(GLASS_X|BEDROCK_X)=(\d+)$", existing.read(), re.M)}
tracers = re.findall(
    r"WORLD-BLOCK-SMOKE TRACER hit=(true|false) endpoint=WorldPoint\[x=([^,]+), y=([^,]+), z=([^\]]+)\]",
    client)
if len(tracers) != 2:
    failures.append(f"client received {len(tracers)} tracer(s), expected both wall impacts")
elif len(locations) == 2:
    for label, tracer in zip(("GLASS_X", "BEDROCK_X"), tracers):
        hit, x, y, z = tracer
        if hit != "true" or abs(float(x) - locations[label]) > 1.0:
            failures.append(f"{label} tracer did not stop at its world-block plane: {tracer}")
if "WORLD-BLOCK-SMOKE TRACER missing-world-span" in client:
    failures.append("client tracer had no authoritative world-space endpoint")

if failures:
    for failure in failures:
        print("FAIL: " + failure, file=sys.stderr)
        summary.write("FAIL: " + failure + "\n")
    raise SystemExit(1)
summary.write("ok   beam removed exactly one ordinary glass world block\n")
summary.write("ok   bedrock stopped the next beam without changing\n")
summary.write("ok   real client received both hit tracers at the terrain impact planes\n")
print("ok   glass break, bedrock stop, and two client tracer endpoints")
PY

echo "server log: ${server_log}"
echo "client log: ${client_log}"
echo "summary: ${summary_file}"
