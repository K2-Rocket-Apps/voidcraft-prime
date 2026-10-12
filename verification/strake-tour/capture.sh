#!/usr/bin/env bash
#
# Photographs the USS Strake from a real development client after /voidcraftdev ship spawn strake.
# Copies StrakeTour.java.txt into the client tree for one run and restores afterwards.
#
# Usage: verification/strake-tour/capture.sh [output-dir]
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/strake-tour}"
log="${out}/client.log"
timeout_seconds="${STRAKE_TOUR_TIMEOUT:-1800}"
here="${root}/verification/strake-tour"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/StrakeTour.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"

cd "${root}"
export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
export PATH="${JAVA_HOME}/bin:${PATH}"

java_bin="${JAVA_HOME}/bin/java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: need Java 17 (found: ${java_major:-none})" >&2; exit 1; }
[ -e "${harness}" ] && { echo "FAIL: ${harness} already exists" >&2; exit 1; }

mkdir -p "${out}"
rm -f "${log}" "${out}"/*.png
bootstrap_backup="$(mktemp)"
cp "${bootstrap}" "${bootstrap_backup}"
process_group=""

restore() {
    if [ -n "${process_group}" ]; then
        kill -TERM "-${process_group}" 2>/dev/null
        sleep 5
        kill -KILL "-${process_group}" 2>/dev/null
    fi
    rm -f "${harness}"
    cp "${bootstrap_backup}" "${bootstrap}"
    rm -f "${bootstrap_backup}"
}
trap restore EXIT

cp "${here}/StrakeTour.java.txt" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "bootstrap tick registration moved"
source = source.replace(
    anchor,
    "        dev.voidcraft.adapter.fabric.client.bridge.StrakeTour.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

rm -rf run/saves/strake-tour run/screenshots
mkdir -p run
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:12
narrator:0
OPTIONS

launcher=(./gradlew runClient --no-daemon --console=plain -Dvoidcraft.devCommands=true)
if [ -z "${DISPLAY:-}" ] || [ "${FORCE_XVFB:-0}" = "1" ]; then
    if command -v xvfb-run >/dev/null 2>&1; then
        echo "==> using xvfb-run"
        launcher=(xvfb-run -a --server-args="-screen 0 1280x720x24" "${launcher[@]}")
    fi
fi

set -m
("${launcher[@]}" >"${log}" 2>&1) &
launcher_pid=$!
process_group="${launcher_pid}"
set +m

deadline=$((SECONDS + timeout_seconds))
while [ "${SECONDS}" -lt "${deadline}" ]; do
    if grep -qE 'STRAKETOUR DONE|STRAKETOUR FAILED' "${log}" 2>/dev/null; then
        break
    fi
    if ! kill -0 "${launcher_pid}" 2>/dev/null; then
        break
    fi
    sleep 5
done

kill -TERM "-${process_group}" 2>/dev/null || true
sleep 8
kill -KILL "-${process_group}" 2>/dev/null || true
process_group=""

if ! grep -q 'STRAKETOUR DONE' "${log}"; then
    echo "FAIL: tour did not finish" >&2
    grep -E 'STRAKETOUR|Exception|ERROR|error:|BUILD FAILED|Compilation failed' "${log}" | tail -60 >&2
    exit 1
fi

mkdir -p "${out}"
copied=0
for name in \
    01-strake-bow-quarter \
    02-strake-port-beam \
    03-strake-stern-high \
    04-strake-dorsal \
    05-strake-bridge-entry \
    06-strake-captain-viewscreen \
    07-strake-helm-viewscreen \
    08-strake-engineering
do
    src="run/screenshots/${name}.png"
    if [ -s "${src}" ]; then
        cp "${src}" "${out}/${name}.png"
        copied=$((copied + 1))
    else
        echo "FAIL: missing ${src}" >&2
        exit 1
    fi
done
echo "PASS strake-tour: ${copied} shots in ${out}"
exit 0
