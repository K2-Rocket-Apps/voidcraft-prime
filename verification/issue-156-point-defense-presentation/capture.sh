#!/usr/bin/env bash
# Capture Issue #156 real-client evidence; install the temporary harness first (README.md).
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/point-defense-vfx}"
cd "${root}"
test -f modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/pointdefense/PointDefensePreview.java
grep -q 'PointDefensePreview.register()' modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java
mkdir -p "${out}"
setsid ./gradlew runClient --no-daemon --console=plain -Dvoidcraft.devCommands=true >"${out}/client.log" 2>&1 & pid=$!
trap 'kill -- -$(ps -o pgid= -p "${pid}" | tr -d " ") 2>/dev/null || true' EXIT
until grep -qE 'POINTDEFENSEPREVIEW (DONE|FAILED)' "${out}/client.log"; do kill -0 "${pid}"; sleep 5; done
! grep -q 'POINTDEFENSEPREVIEW FAILED' "${out}/client.log"
grep 'POINTDEFENSEPREVIEW' "${out}/client.log" >"${out}/shots.txt"
for name in 01-beam-versus-point-defense 02-intercept-kill-flash 03-salvo-1 04-salvo-2 05-salvo-3 06-tactical-mode-readout; do cp "run/screenshots/${name}.png" "${out}/${name}.png"; done
