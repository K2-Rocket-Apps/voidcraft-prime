#!/usr/bin/env bash
# Capture Issue #156 real-client evidence; install the temporary harness first (README.md).
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/point-defense-vfx}"
cd "${root}"
major="$(java -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${major}" = 17 ] || { echo "FAIL: Java 17 required" >&2; exit 1; }
test -f modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/pointdefense/PointDefensePreview.java
grep -q 'PointDefensePreview.register()' modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java
mkdir -p "${out}"
rm -f "${out}/client.log"
names=(02-intercept-kill-flash 03-salvo-1 04-salvo-2 05-salvo-3 06-tactical-mode-readout)
for name in "${names[@]}"; do rm -f "run/screenshots/${name}.png"; done
setsid ./gradlew runClient --no-daemon --console=plain -Dvoidcraft.devCommands=true >"${out}/client.log" 2>&1 & pid=$!
trap 'kill -- -$(ps -o pgid= -p "${pid}" | tr -d " ") 2>/dev/null || true' EXIT
until grep -qE 'POINTDEFENSEPREVIEW (DONE|FAILED)' "${out}/client.log"; do kill -0 "${pid}"; sleep 5; done
! grep -q 'POINTDEFENSEPREVIEW FAILED' "${out}/client.log"
grep 'POINTDEFENSEPREVIEW' "${out}/client.log" >"${out}/shots.txt"
for name in "${names[@]}"; do
  grep -q "POINTDEFENSEPREVIEW shot ${name} " "${out}/client.log"
  test -s "run/screenshots/${name}.png"
  cp "run/screenshots/${name}.png" "${out}/${name}.png"
done
