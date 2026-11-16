#!/usr/bin/env bash
# Issue #716 Stage 5: photograph every flak class's burst, muzzle flash and tracer in a real client.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/flak-burst-preview}"
log="${out}/client.log"
client_src="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
bootstrap="${client_src}/VoidcraftClientBootstrap.java"
dest_dir="${client_src}/assetpreview"
dest="${dest_dir}/FlakBurstPreview.java"
source="${root}/verification/issue-716-flak-cannon/FlakBurstPreview.java.txt"
backup="$(mktemp)"
launcher_pid=""
process_group=""

cleanup() {
    if [ -n "${process_group}" ]; then
        kill -TERM "-${process_group}" 2>/dev/null || true
        sleep 2
        kill -KILL "-${process_group}" 2>/dev/null || true
    fi
    cp "${backup}" "${bootstrap}"
    rm -f "${backup}" "${dest}"
    rmdir "${dest_dir}" 2>/dev/null || true
}
cp "${bootstrap}" "${backup}"
trap cleanup EXIT

java_major="$(java -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || {
    echo "FAIL: capture requires Java 17 (found ${java_major:-unknown})" >&2
    exit 1
}

mkdir -p "${dest_dir}" "${out}"
cp "${source}" "${dest}"
python3 - "${bootstrap}" <<'PY'
import pathlib
import sys

path = pathlib.Path(sys.argv[1])
body = path.read_text()
anchor = "import net.fabricmc.api.ClientModInitializer;\n"
call_anchor = "        ThrusterLoopClient.registerAll();\n"
if anchor not in body or call_anchor not in body:
    raise SystemExit("client bootstrap injection anchor missing")
body = body.replace(anchor, "import dev.voidcraft.adapter.fabric.client.assetpreview.FlakBurstPreview;\n" + anchor, 1)
body = body.replace(call_anchor, call_anchor + "        FlakBurstPreview.register();\n", 1)
path.write_text(body)
PY

cd "${root}"
rm -rf run/saves/flak-burst-preview run/screenshots/flak-*.png
mkdir -p run
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:16
narrator:0
OPTIONS

launcher=(./gradlew runClient --no-daemon --console=plain)
if [ -z "${DISPLAY:-}" ]; then
    command -v xvfb-run >/dev/null || { echo "FAIL: xvfb-run required" >&2; exit 1; }
    launcher=(xvfb-run -a --server-args="-screen 0 1280x720x24" "${launcher[@]}")
fi
setsid "${launcher[@]}" > "${log}" 2>&1 &
launcher_pid=$!
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || true)"

deadline=$(( SECONDS + ${ASSET_PREVIEW_TIMEOUT:-1800} ))
until grep -qE 'ASSETPREVIEW (DONE|FAILED)' "${log}" 2>/dev/null; do
    if ! kill -0 "${launcher_pid}" 2>/dev/null; then
        echo "FAIL: client exited before capture" >&2
        tail -50 "${log}" >&2
        exit 1
    fi
    if (( SECONDS > deadline )); then
        echo "FAIL: timed out waiting for capture" >&2
        tail -50 "${log}" >&2
        exit 1
    fi
    sleep 5
done

if grep -q 'ASSETPREVIEW FAILED' "${log}" || grep -q 'Missing textures in model voidcraft:' "${log}"; then
    echo "FAIL: asset preview failed" >&2
    grep -E 'ASSETPREVIEW|Missing textures in model voidcraft:' "${log}" >&2
    exit 1
fi

count=0
for shot in run/screenshots/flak-burst-*.png run/screenshots/flak-muzzle-*.png run/screenshots/flak-tracer-*.png; do
    [ -s "${shot}" ] || { echo "FAIL: ${shot} missing" >&2; exit 1; }
    cp "${shot}" "${out}/"
    count=$((count + 1))
done
[ "${count}" -eq 28 ] || { echo "FAIL: expected 28 screenshots, got ${count}" >&2; exit 1; }
grep 'ASSETPREVIEW' "${log}" | sed 's/^.*ASSETPREVIEW/ASSETPREVIEW/' > "${out}/shots.txt"
echo "PASS: ${count} flak effect screenshots in ${out}"
