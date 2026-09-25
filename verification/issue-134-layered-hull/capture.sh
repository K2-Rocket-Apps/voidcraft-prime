#!/usr/bin/env bash
# Real-client Issue #134 cutaway, creative tab, and frame-time capture.
# The temporary class and bootstrap edit are restored on every exit.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
output="${1:-${root}/build/reports/hull-preview}"
src="${root}/verification/issue-134-layered-hull/HullPreview.java.txt"
dest_dir="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/hull"
dest="${dest_dir}/HullPreview.java"
bootstrap="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
backup="$(mktemp)"
log="${output}/client.log"

if [ -z "${JAVA_HOME:-}" ] && [ -x /usr/lib/jvm/java-17-openjdk-amd64/bin/java ]; then
    export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
fi
export PATH="${JAVA_HOME:+${JAVA_HOME}/bin:}${PATH}"
java -version 2>&1 | grep -q 'version "17' || {
    echo 'FAIL: Issue #134 client evidence requires JDK 17' >&2
    exit 1
}

cp "${bootstrap}" "${backup}"
restore() {
    cp "${backup}" "${bootstrap}"
    rm -f "${backup}" "${dest}"
    rmdir "${dest_dir}" 2>/dev/null || true
}
trap restore EXIT
mkdir -p "${dest_dir}" "${output}"
cp "${src}" "${dest}"
python3 - "${bootstrap}" <<'PY'
import pathlib, sys
path = pathlib.Path(sys.argv[1])
text = path.read_text()
anchor = "import net.fabricmc.api.ClientModInitializer;\n"
call_anchor = "        ThrusterLoopClient.registerAll();\n"
assert anchor in text and call_anchor in text
text = text.replace(anchor,
    "import dev.voidcraft.adapter.fabric.client.hull.HullPreview;\n" + anchor, 1)
text = text.replace(call_anchor, call_anchor + "        HullPreview.register();\n", 1)
path.write_text(text)
PY

cd "${root}"
mkdir -p run
rm -rf run/saves/hull-preview run/screenshots
rm -f run/hull-timings.csv "${log}"
printf '%s\n' 'onboardAccessibility:false' 'pauseOnLostFocus:false' \
    'guiScale:2' 'renderDistance:12' 'narrator:0' > run/options.txt

launcher=(./gradlew runClient --no-daemon --console=plain)
if [ -z "${DISPLAY:-}" ] && command -v xvfb-run >/dev/null 2>&1; then
    launcher=(xvfb-run -a --server-args="-screen 0 1280x720x24" "${launcher[@]}")
fi
setsid "${launcher[@]}" > "${log}" 2>&1 &
launcher_pid=$!
process_group="$(ps -o pgid= -p "${launcher_pid}" | tr -d ' ')"
cleanup_process() {
    if [ -n "${process_group}" ]; then
        kill -TERM "-${process_group}" 2>/dev/null || true
        sleep 2
        kill -KILL "-${process_group}" 2>/dev/null || true
    fi
    # Retain partial captures too, so a later GUI assertion cannot erase evidence already made.
    for name in cutaway-before cutaway-after creative-tab; do
        if [ -s "run/screenshots/${name}.png" ]; then
            cp "run/screenshots/${name}.png" "${output}/${name}.png"
        fi
    done
    if [ -s run/hull-timings.csv ]; then
        cp run/hull-timings.csv "${output}/timings.csv"
    fi
    restore
}
trap cleanup_process EXIT

deadline=$(( SECONDS + 1800 ))
until grep -qE 'HULLPREVIEW (DONE|FAILED)' "${log}" 2>/dev/null; do
    if ! kill -0 "${launcher_pid}" 2>/dev/null; then
        tail -70 "${log}" >&2
        echo 'FAIL: client exited before HullPreview completed' >&2
        exit 1
    fi
    if (( SECONDS > deadline )); then
        tail -70 "${log}" >&2
        echo 'FAIL: HullPreview timed out' >&2
        exit 1
    fi
    sleep 5
done

if grep -q 'HULLPREVIEW FAILED' "${log}"; then
    grep 'HULLPREVIEW' "${log}" >&2
    exit 1
fi
if grep -q 'Missing textures in model voidcraft:' "${log}"; then
    grep 'Missing textures in model voidcraft:' "${log}" >&2
    exit 1
fi
for name in cutaway-before cutaway-after creative-tab; do
    test -s "run/screenshots/${name}.png" || {
        echo "FAIL: screenshot ${name} missing" >&2
        exit 1
    }
    cp "run/screenshots/${name}.png" "${output}/${name}.png"
done
if cmp -s "${output}/cutaway-before.png" "${output}/cutaway-after.png"; then
    echo 'FAIL: damage cutaway screenshots are identical' >&2
    exit 1
fi
test -s run/hull-timings.csv
cp run/hull-timings.csv "${output}/timings.csv"
grep 'HULLPREVIEW' "${log}" | sed 's/^.*HULLPREVIEW/HULLPREVIEW/' > "${output}/shots.txt"
echo "ok   Issue #134 captures and timings in ${output}"
