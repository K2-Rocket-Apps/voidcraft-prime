#!/usr/bin/env bash
#
# Captures Issue #133's two shipped sensor-array blocks and their selected-item names from a real
# Fabric development client. This is evidence tooling, not a production source file or CI gate.
# The harness source remains a .java.txt file until this script temporarily installs it, then both
# it and the bootstrap edit are restored on every exit path.
#
# Usage: verification/issue-133-sensor-arrays/capture.sh [output-dir]

set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/issue-133-sensor-arrays}"
log="${out}/client.log"
timeout_seconds="${SENSOR_ARRAY_PREVIEW_TIMEOUT:-1800}"
skip_dependency_verification="${SENSOR_ARRAY_PREVIEW_SKIP_DEPENDENCY_VERIFICATION:-0}"
source="${root}/verification/issue-133-sensor-arrays/SensorArrayAssetPreview.java.txt"
destination_dir="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/sensor"
destination="${destination_dir}/SensorArrayAssetPreview.java"
bootstrap="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
backup="$(mktemp)"

cd "${root}"

[ -f "${source}" ] || {
    echo "FAIL: ${source} is missing" >&2
    exit 1
}

cp "${bootstrap}" "${backup}"

install_harness() {
    mkdir -p "${destination_dir}"
    cp "${source}" "${destination}"
    python3 - "${bootstrap}" <<'PY'
import pathlib
import sys

path = pathlib.Path(sys.argv[1])
text = path.read_text()
import_line = "import dev.voidcraft.adapter.fabric.client.sensor.SensorArrayAssetPreview;\n"
if import_line not in text:
    anchor = "import net.fabricmc.api.ClientModInitializer;\n"
    if anchor not in text:
        raise SystemExit("bootstrap import anchor missing")
    text = text.replace(anchor, import_line + anchor, 1)
call = "        SensorArrayAssetPreview.register();\n"
if call not in text:
    anchor = "        ThrusterLoopClient.registerAll();\n"
    if anchor not in text:
        raise SystemExit("bootstrap register anchor missing")
    text = text.replace(
        anchor,
        anchor + "        // Issue #133 capture harness. capture.sh installs this and removes it.\n" + call,
        1,
    )
path.write_text(text)
PY
}

restore_harness() {
    if [ -f "${backup}" ]; then
        cp "${backup}" "${bootstrap}"
        rm -f "${backup}"
    fi
    rm -f "${destination}"
}

install_harness
trap restore_harness EXIT

mkdir -p "${out}"
rm -f "${log}"
rm -rf run/saves/issue-133-sensor-arrays run/screenshots
mkdir -p run
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:12
narrator:0
OPTIONS

launcher=(./gradlew runClient --no-daemon --console=plain)
if [ "${skip_dependency_verification}" = "1" ]; then
    # The committed dependency-verification metadata currently lacks the Windows LWJGL natives
    # that Loom resolves for a client launch. This is an explicit local evidence escape hatch; it
    # never writes or refreshes the repository's protected verification state.
    launcher=(./gradlew runClient --dependency-verification=off --no-daemon --console=plain)
elif [ "${skip_dependency_verification}" != "0" ]; then
    echo "FAIL: SENSOR_ARRAY_PREVIEW_SKIP_DEPENDENCY_VERIFICATION must be 0 or 1" >&2
    exit 1
fi
if [ -z "${DISPLAY:-}" ] && command -v xvfb-run >/dev/null 2>&1; then
    launcher=(xvfb-run -a --server-args="-screen 0 1280x720x24" "${launcher[@]}")
fi

echo "==> launching the development client with the Issue #133 sensor-array capture harness"
if command -v setsid >/dev/null 2>&1; then
    setsid "${launcher[@]}" > "${log}" 2>&1 &
else
    "${launcher[@]}" > "${log}" 2>&1 &
fi
launcher_pid=$!
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

cleanup_process() {
    if [ -n "${process_group}" ]; then
        kill -TERM "-${process_group}" 2>/dev/null || true
        sleep 3
        kill -KILL "-${process_group}" 2>/dev/null || true
    fi
    restore_harness
}
trap cleanup_process EXIT

deadline=$((SECONDS + timeout_seconds))
until grep -qE "SENSORARRAYASSET (DONE|FAILED)" "${log}" 2>/dev/null; do
    if ! kill -0 "${launcher_pid}" 2>/dev/null; then
        echo "FAIL: the client exited before the harness finished" >&2
        tail -50 "${log}" >&2
        exit 1
    fi
    if ((SECONDS > deadline)); then
        echo "FAIL: timed out after ${timeout_seconds}s" >&2
        tail -50 "${log}" >&2
        exit 1
    fi
    sleep 5
done

if grep -q "SENSORARRAYASSET FAILED" "${log}"; then
    echo "FAIL: the harness reported a failure" >&2
    grep "SENSORARRAYASSET" "${log}" >&2
    exit 1
fi
if grep -q "Missing textures in model voidcraft:" "${log}"; then
    echo "FAIL: the client logged a missing texture for a voidcraft model" >&2
    grep "Missing textures in model voidcraft:" "${log}" >&2
    exit 1
fi

sleep 2
grep -E "SENSORARRAYASSET" "${log}" | sed 's/^.*SENSORARRAYASSET/SENSORARRAYASSET/' > "${out}/shots.txt"
printf 'dependencyVerification: %s\n' \
    "$([ "${skip_dependency_verification}" = "1" ] && echo off || echo on)" \
    >> "${out}/shots.txt"

required=(
    world-search_array
    world-survey_array
    world-both-arrays
    name-search_array
    name-survey_array
)
missing=0
for name in "${required[@]}"; do
    if ! grep -q "SENSORARRAYASSET shot ${name} " "${out}/shots.txt"; then
        echo "FAIL: the harness never logged shot ${name}" >&2
        missing=1
        continue
    fi
    source_png="run/screenshots/${name}.png"
    if [ -s "${source_png}" ]; then
        cp "${source_png}" "${out}/${name}.png"
    else
        echo "FAIL: ${source_png} is missing or empty" >&2
        missing=1
    fi
done

[ "${missing}" -eq 0 ] || exit 1
echo "ok   ${#required[@]} screenshots in ${out}"
