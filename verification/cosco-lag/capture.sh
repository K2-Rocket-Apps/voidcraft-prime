#!/usr/bin/env bash
#
# Where the frames go on the USS Cosco (Issue #279): builds her in a real development client with its
# integrated server, walks the player to a bridge console and back, flies her with the player on the
# bridge and in a corridor, and records every frame's duration (CoscoLagProbe.java.txt, copied in for
# one run and taken out again). A Java Flight Recording of the client JVM covers the measured phases
# and is left in the output directory as lag.jfr; summarise it with verification/cosco-lag/jfr-summary.py.
#
# Usage: verification/cosco-lag/capture.sh [out-dir]   (needs JDK 17, Xvfb)
#   COSCO_LAG_RENDER_DISTANCE (default 12), COSCO_LAG_HEAP (default 7G), COSCO_LAG_TIMEOUT (default 3600 s),
#   COSCO_LAG_EXTRA_ARGS (more -D flags for ./gradlew runClient, e.g. -Dvoidcraft.viewscreen.pass=off)
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/cosco-lag}"
log="${out}/client.log"
timeout_seconds="${COSCO_LAG_TIMEOUT:-3600}"
heap="${COSCO_LAG_HEAP:-7G}"
display_number="${COSCO_LAG_DISPLAY:-:96}"
here="${root}/verification/cosco-lag"
harness_dir="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/cosco"
harness="${harness_dir}/CoscoLagProbe.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
vs_config="run/config/valkyrienskies/vs-core-server.toml"

cd "${root}"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists; a previous run was not cleaned up" >&2; exit 1; }
[[ "${heap}" =~ ^[0-9]{1,5}[mMgG]$ ]] || { echo "FAIL: COSCO_LAG_HEAP must look like 7G" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}/lag.jfr" "${out}/probe.txt"
backup_dir="$(mktemp -d)"
cp "${bootstrap}" "${backup_dir}/bootstrap"
created_dir=0
[ -d "${harness_dir}" ] || created_dir=1
launcher_pid=""
process_group=""
xvfb_pid=""
ffmpeg_pid=""

restore() {
    [ -n "${client_pid:-}" ] && kill -TERM "${client_pid}" 2>/dev/null
    [ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3
    if [ -n "${process_group}" ]; then
        kill -TERM "-${process_group}" 2>/dev/null
        sleep 5
        kill -KILL "-${process_group}" 2>/dev/null
    fi
    [ -n "${xvfb_pid}" ] && kill "${xvfb_pid}" 2>/dev/null
    rm -f "${harness}"
    [ "${created_dir}" -eq 1 ] && rmdir "${harness_dir}" 2>/dev/null
    cp "${backup_dir}/bootstrap" "${bootstrap}"
    if [ -f "${backup_dir}/vs-config" ]; then
        cp "${backup_dir}/vs-config" "${vs_config}"
    elif [ -f "${backup_dir}/vs-config-absent" ]; then
        rm -f "${vs_config}"
    fi
    rm -rf "${backup_dir}"
}
trap restore EXIT

mkdir -p "${harness_dir}"
cp "${here}/CoscoLagProbe.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update capture.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.cosco.CoscoLagProbe.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

# Valkyrien Skies sends a ship to a client, and keeps it loaded, only within these distances of the
# player: the defaults (128 m) are shorter than she is, and the exterior cameras stand 400 m off.
mkdir -p "$(dirname "${vs_config}")"
if [ -f "${vs_config}" ]; then
    cp "${vs_config}" "${backup_dir}/vs-config"
    if grep -q '^shipLoadDistance' "${vs_config}"; then
        sed -i 's/^shipLoadDistance = .*/shipLoadDistance = 640.0/; s/^shipUnloadDistance = .*/shipUnloadDistance = 720.0/' \
            "${vs_config}"
    else
        printf 'shipLoadDistance = 640.0\nshipUnloadDistance = 720.0\n' >> "${vs_config}"
    fi
else
    : > "${backup_dir}/vs-config-absent"
    printf 'shipLoadDistance = 640.0\nshipUnloadDistance = 720.0\n' > "${vs_config}"
fi
grep -q '^shipLoadDistance = 640.0' "${vs_config}" || { echo "FAIL: could not set shipLoadDistance" >&2; exit 2; }

rm -rf run/saves/cosco-lag
cat > run/options.txt <<OPTIONS
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:${COSCO_LAG_RENDER_DISTANCE:-12}
simulationDistance:8
renderClouds:"false"
fov:0.5
narrator:0
tutorialStep:none
OPTIONS

Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out}/xvfb.log" 2>&1 &
xvfb_pid=$!
sleep 2
export DISPLAY="${display_number}"

# Without DebugNonSafepoints a sample is attributed to the nearest safepoint's debug info, which can
# name the wrong branch of code the JIT inlined (it named ServerChunkCache under a ClientLevel call).
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} -XX:+UnlockDiagnosticVMOptions -XX:+DebugNonSafepoints"
echo "==> launching the development client (-Xmx${heap}) with the Cosco lag probe installed on ${DISPLAY}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    -Dvoidcraft.bridgeDiagnostics=true "-Dvoidcraft.runHeap=${heap}" ${COSCO_LAG_EXTRA_ARGS:-} > "${log}" 2>&1 &
launcher_pid=$!
sleep 1
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

finished=1
jfr=0
client_pid=""
deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "LAGPROBE (DONE|FAILED) " "${log}" 2>/dev/null; do
    if ! kill -0 "${launcher_pid}" 2>/dev/null; then
        echo "FAIL: the client exited before the harness finished" >&2
        tail -40 "${log}" >&2
        finished=0
        break
    fi
    if (( SECONDS > deadline )); then
        echo "FAIL: timed out after ${timeout_seconds}s" >&2
        tail -40 "${log}" >&2
        finished=0
        break
    fi
    if [ "${jfr}" -eq 0 ] && grep -q "LAGPROBE PHASE-BEGIN still-turbolift" "${log}" 2>/dev/null; then
        # The client JVM is the development client launched from this checkout. Gradle's single-use
        # daemon starts it in its own process group, so it is found by its launch arguments.
        client_pid="$(ps -eo pid=,args= | awk -v r="${root}" 'index($0, "-Dfabric.dli.env=client") && index($0, r "/.gradle/loom-cache") {print $1; exit}')"
        if [ -n "${client_pid}" ]; then
            "${JAVA_HOME:+${JAVA_HOME}/bin/}jcmd" "${client_pid}" JFR.start name=lag settings=profile \
                "filename=${out}/lag.jfr" > "${out}/jfr-start.txt" 2>&1
            echo "==> Java Flight Recording started on client pid ${client_pid}"
        else
            echo "WARN: no development client JVM found for ${root}; no recording" >&2
        fi
        jfr=1
    fi
    sleep 2
done
if [ -n "${client_pid}" ]; then
    "${JAVA_HOME:+${JAVA_HOME}/bin/}jcmd" "${client_pid}" JFR.stop name=lag "filename=${out}/lag.jfr" \
        > "${out}/jfr-stop.txt" 2>&1
fi

sleep 3
grep -a -E "LAGPROBE" "${log}" | sed 's/^.*LAGPROBE/LAGPROBE/' > "${out}/probe.txt"
echo "==> frame phases"
grep -E "^LAGPROBE (FRAMES|BUILD|WALK .* ended)" "${out}/probe.txt"
echo "==> hitches: $(grep -c '^LAGPROBE HITCH' "${out}/probe.txt")"
[ "${finished}" -eq 1 ] && grep -q "^LAGPROBE DONE" "${out}/probe.txt"
status=$?
echo "==> evidence in ${out}"
exit "${status}"
