#!/usr/bin/env bash
#
# Takes the Issue #126 repair-asset screenshots from a real development client.
#
# This is evidence tooling, not a gate. README.md says what it proves. The harness is installed
# for the run and removed afterwards, including when the run fails, so the mod source tree is not
# left with a class that is not part of the mod.
#
# It needs a JDK 17 toolchain (the toolchain CI pins; under a newer JDK the build asks for an
# unpinned lwjgl and dependency verification refuses it). RepairAssetPreview asks Minecraft itself
# for each screenshot. A display is still required; on a headless host this falls back to xvfb-run.
#
# Usage: capture.sh [output-dir]
# Exit:  0 only when the harness reported DONE, no voidcraft: missing-texture line was logged,
#        and every PNG it named exists and is non-empty.

set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/repair-assets}"
log="${out}/client.log"
timeout_seconds="${REPAIR_ASSET_PREVIEW_TIMEOUT:-1800}"

if [ -z "${JAVA_HOME:-}" ] || [ ! -x "${JAVA_HOME}/bin/java" ]; then
    if [ -x /usr/lib/jvm/java-17-openjdk-amd64/bin/java ]; then
        export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
    fi
fi
export PATH="${JAVA_HOME:+${JAVA_HOME}/bin:}${PATH}"

java_major="$(java -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || {
    echo "FAIL: run under Java 17, CI's toolchain (found: ${java_major:-no java}). Set JAVA_HOME." >&2
    exit 1
}

cd "${root}"

src="${root}/verification/issue-126-repair-assets/RepairAssetPreview.java.txt"
dest_dir="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/repair"
dest="${dest_dir}/RepairAssetPreview.java"
bootstrap="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
backup="$(mktemp)"

[ -f "${src}" ] || {
    echo "FAIL: ${src} is missing" >&2
    exit 1
}

cp "${bootstrap}" "${backup}"

install_harness() {
    mkdir -p "${dest_dir}"
    cp "${src}" "${dest}"
    python3 - "${bootstrap}" <<'PY'
import pathlib, sys
path = pathlib.Path(sys.argv[1])
text = path.read_text()
import_line = "import dev.voidcraft.adapter.fabric.client.repair.RepairAssetPreview;\n"
if import_line not in text:
    anchor = "import net.fabricmc.api.ClientModInitializer;\n"
    if anchor not in text:
        raise SystemExit("bootstrap import anchor missing")
    text = text.replace(anchor, import_line + anchor, 1)
call = "        RepairAssetPreview.register();\n"
if call not in text:
    anchor = "        ThrusterLoopClient.registerAll();\n"
    if anchor not in text:
        raise SystemExit("bootstrap register anchor missing")
    text = text.replace(
        anchor,
        anchor + "        // Issue #126 capture harness. capture.sh installs this and removes it.\n" + call,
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
    rm -f "${dest}"
    rmdir "${dest_dir}" 2>/dev/null || true
}

install_harness
trap restore_harness EXIT

mkdir -p "${out}"
rm -f "${log}"
rm -rf run/saves/repair-assets run/screenshots

mkdir -p run
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:12
narrator:0
OPTIONS

launcher=(./gradlew runClient --no-daemon --console=plain)
if [ -z "${DISPLAY:-}" ] && command -v xvfb-run >/dev/null 2>&1; then
    echo "==> no DISPLAY: falling back to xvfb-run and software rendering"
    launcher=(xvfb-run -a --server-args="-screen 0 1280x720x24" "${launcher[@]}")
fi

echo "==> launching the development client with the repair-asset harness installed"
setsid "${launcher[@]}" > "${log}" 2>&1 &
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

deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "REPAIRASSET (DONE|FAILED)" "${log}" 2>/dev/null; do
    if ! kill -0 "${launcher_pid}" 2>/dev/null; then
        echo "FAIL: the client exited before the harness finished" >&2
        tail -50 "${log}" >&2
        exit 1
    fi
    if (( SECONDS > deadline )); then
        echo "FAIL: timed out after ${timeout_seconds}s" >&2
        tail -50 "${log}" >&2
        exit 1
    fi
    sleep 5
done

if grep -q "REPAIRASSET FAILED" "${log}"; then
    echo "FAIL: the harness reported a failure" >&2
    grep "REPAIRASSET" "${log}" >&2
    exit 1
fi

if grep -q "Missing textures in model voidcraft:" "${log}"; then
    echo "FAIL: the client logged a missing texture for a voidcraft: model" >&2
    grep "Missing textures in model voidcraft:" "${log}" >&2
    exit 1
fi

# The screenshot write is asynchronous. DONE means every callback has logged, so the files exist,
# but give the filesystem a beat before the process group is torn down on exit.
sleep 2

grep -E "REPAIRASSET" "${log}" | sed 's/^.*REPAIRASSET/REPAIRASSET/' > "${out}/shots.txt"

shots="$(grep -c "REPAIRASSET shot " "${out}/shots.txt" || true)"
[ "${shots}" -gt 0 ] || {
    echo "FAIL: the harness reported DONE without taking a shot" >&2
    exit 1
}

required=(
    world-hull_plating
    world-power_conduit
    world-coolant_conduit
    world-emergency_cable
    world-all-four
    name-hull_plating
    name-power_conduit
    name-coolant_conduit
    name-emergency_cable
    name-component_parts
    name-console_parts
    name-fire_suppressant
    name-hull_sealer
    name-conduit_splicer
    name-component_kit
    name-console_kit
    name-coolant_patch
    name-fire_suppression
    name-cable_spool
    creative-redstone
    creative-tools
)

missing=0
for name in "${required[@]}"; do
    if ! grep -q "REPAIRASSET shot ${name} " "${out}/shots.txt"; then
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

echo "ok   ${shots} screenshots in ${out}"
