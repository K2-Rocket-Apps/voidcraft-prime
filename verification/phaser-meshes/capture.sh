#!/usr/bin/env bash
#
# Photographs ADR-0149's Blender phaser meshes from a real development client (PhaserMeshTour). Evidence tooling,
# not a gate: the harness is installed for the run and removed afterwards, including when the run fails.
#
# Usage: capture.sh [output-dir]       (needs Java 17; on a headless host it falls back to xvfb-run)
# Exit:  0 only when the harness reported DONE, the client logged no phaser-mesh warning, and every shot exists.

set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/phaser-meshes}"
log="${out}/client.log"
timeout_seconds="${PHASER_MESH_TIMEOUT:-1800}"

if [ -z "${JAVA_HOME:-}" ] && [ -x /usr/lib/jvm/java-17-openjdk-amd64/bin/java ]; then
    export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
fi
export PATH="${JAVA_HOME:+${JAVA_HOME}/bin:}${PATH}"
cd "${root}"

src="${root}/verification/phaser-meshes/PhaserMeshTour.java.txt"
dest="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/personal/PhaserMeshTour.java"
bootstrap="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
backup="$(mktemp)"
cp "${bootstrap}" "${backup}"

restore() {
    [ -f "${backup}" ] && cp "${backup}" "${bootstrap}" && rm -f "${backup}"
    rm -f "${dest}"
}

cp "${src}" "${dest}"
python3 - "${bootstrap}" <<'PY'
import pathlib, sys
path = pathlib.Path(sys.argv[1])
text = path.read_text()
anchor = "        ThrusterLoopClient.registerAll();\n"
if anchor not in text:
    raise SystemExit("bootstrap register anchor missing")
text = text.replace(anchor, anchor + "        dev.voidcraft.adapter.fabric.client.personal.PhaserMeshTour.register();\n", 1)
path.write_text(text)
PY

mkdir -p "${out}" run
rm -f "${log}"
rm -rf run/saves/phaser-meshes run/screenshots
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:3
renderDistance:8
narrator:0
tutorialStep:none
OPTIONS

launcher=(./gradlew runClient --no-daemon --console=plain)
if [ -z "${DISPLAY:-}" ]; then
    launcher=(xvfb-run -a --server-args="-screen 0 1600x900x24" "${launcher[@]}")
fi
setsid "${launcher[@]}" > "${log}" 2>&1 &
launcher_pid=$!
group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"
cleanup() {
    if [ -n "${group}" ]; then
        kill -TERM "-${group}" 2>/dev/null || true
        sleep 3
        kill -KILL "-${group}" 2>/dev/null || true
    fi
    restore
}
trap cleanup EXIT

deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "PHASERMESH DONE" "${log}" 2>/dev/null; do
    if ! kill -0 "${launcher_pid}" 2>/dev/null; then
        echo "FAIL: the client exited before the harness finished" >&2
        tail -60 "${log}" >&2
        exit 1
    fi
    if (( SECONDS > deadline )); then
        echo "FAIL: timed out after ${timeout_seconds}s" >&2
        tail -60 "${log}" >&2
        exit 1
    fi
    sleep 5
done
sleep 2

if grep -q "Phaser mesh .* will not be drawn" "${log}"; then
    echo "FAIL: the client could not load a phaser mesh" >&2
    grep "Phaser mesh" "${log}" >&2
    exit 1
fi

missing=0
for name in fp-pistol fp-rifle fp-rifle-aim fp-rifle-night fp-pistol-night \
        tp-rifle tp-pistol ground; do
    if [ -s "run/screenshots/${name}.png" ]; then
        cp "run/screenshots/${name}.png" "${out}/${name}.png"
    else
        echo "FAIL: shot ${name} is missing" >&2
        missing=1
    fi
done
grep "PHASERMESH" "${log}" | sed 's/^.*PHASERMESH/PHASERMESH/' > "${out}/shots.txt"
[ "${missing}" -eq 0 ] || exit 1
echo "ok   phaser mesh screenshots in ${out}"
