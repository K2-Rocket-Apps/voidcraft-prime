#!/usr/bin/env bash
#
# Counts what the client level's block-entity ticker list holds, and which level each ticker's chunk
# belongs to (TickerAudit.java.txt, copied in for one run and taken out again), in a real development
# client with its integrated server, after one scenario reaches RUNNING.
#
# Usage: verification/ticker-audit/capture.sh [out-dir]   (JDK 17, Xvfb)
#   TICKER_AUDIT_SCENARIO (default "voidcraftdev scenario sandbox ship endeavour"), TICKER_AUDIT_HEAP (4G)
set -uo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/ticker-audit}"
log="${out}/client.log"
heap="${TICKER_AUDIT_HEAP:-4G}"
scenario="${TICKER_AUDIT_SCENARIO:-voidcraftdev scenario sandbox ship endeavour}"
display_number="${TICKER_AUDIT_DISPLAY:-:97}"
harness_dir="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/cosco"
harness="${harness_dir}/TickerAudit.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
cd "${root}"
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists" >&2; exit 1; }
mkdir -p "${out}"; rm -f "${log}"
backup="$(mktemp)"; cp "${bootstrap}" "${backup}"
created_dir=0; [ -d "${harness_dir}" ] || created_dir=1
launcher_pid=""; xvfb_pid=""; client_pid=""
restore() {
    [ -n "${client_pid}" ] && kill -TERM "${client_pid}" 2>/dev/null
    [ -n "${launcher_pid}" ] && kill -TERM "${launcher_pid}" 2>/dev/null
    sleep 5
    [ -n "${client_pid}" ] && kill -KILL "${client_pid}" 2>/dev/null
    [ -n "${xvfb_pid}" ] && kill "${xvfb_pid}" 2>/dev/null
    rm -f "${harness}"; [ "${created_dir}" -eq 1 ] && rmdir "${harness_dir}" 2>/dev/null
    cp "${backup}" "${bootstrap}"; rm -f "${backup}"
}
trap restore EXIT
mkdir -p "${harness_dir}"
cp verification/ticker-audit/TickerAudit.java.txt "${harness}"
# The game JVM gets only the properties runtime-checks.gradle forwards by name, so the scenario is written in.
sed -i "s|\"voidcraftdev scenario sandbox ship endeavour\")|\"${scenario}\")|" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source
source = source.replace(anchor, "        dev.voidcraft.adapter.fabric.client.cosco.TickerAudit.register();\n" + anchor, 1)
open(path, "w").write(source)
PY
rm -rf run/saves/ticker-audit
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:8
narrator:0
tutorialStep:none
OPTIONS
Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out}/xvfb.log" 2>&1 &
xvfb_pid=$!; sleep 2; export DISPLAY="${display_number}"
setsid ./gradlew runClient --no-daemon --console=plain -Dorg.gradle.workers.max=2 -Dvoidcraft.devCommands=true \
    "-Dvoidcraft.runHeap=${heap}" > "${log}" 2>&1 &
launcher_pid=$!
deadline=$(( SECONDS + ${TICKER_AUDIT_TIMEOUT:-2400} ))
until grep -a -qE "TICKERAUDIT (DONE|FAILED)" "${log}" 2>/dev/null; do
    [ -z "${client_pid}" ] && client_pid="$(ps -eo pid=,args= | awk -v r="${root}" 'index($0, "-Dfabric.dli.env=client") && index($0, r "/.gradle/loom-cache") {print $1; exit}')"
    if ! kill -0 "${launcher_pid}" 2>/dev/null || (( SECONDS > deadline )); then
        echo "FAIL: client exited or timed out" >&2; tail -30 "${log}" >&2; exit 1
    fi
    sleep 3
done
grep -a "TICKERAUDIT" "${log}" | sed 's/^.*TICKERAUDIT/TICKERAUDIT/' | grep -v " chat: " > "${out}/audit.txt"
cat "${out}/audit.txt"
