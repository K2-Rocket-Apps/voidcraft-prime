#!/usr/bin/env bash
#
# Runs the temporary Issue #215 client harness. It needs no package installation: Minecraft writes
# PNGs itself. `ViewscreenPreview.java` and its one temporary bootstrap registration must be present
# exactly as README.md describes; both are reverted after the evidence run.

set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
output="${1:-${root}/build/reports/viewscreen}"
harness="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/viewscreen/ViewscreenPreview.java"

[ -f "${harness}" ] || {
    echo "FAIL: temporary ViewscreenPreview.java is not installed; see README.md" >&2
    exit 1
}
grep -q 'ViewscreenPreview.register()' \
    "${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java" || {
    echo "FAIL: temporary bootstrap registration is absent; see README.md" >&2
    exit 1
}

mkdir -p "${output}"
rm -rf "${root}/run/saves/issue-215-viewscreen-preview" "${root}/run/screenshots"
mkdir -p "${root}/run"
printf '%s\n' 'onboardAccessibility:false' 'pauseOnLostFocus:false' 'renderDistance:16' > "${root}/run/options.txt"

cd "${root}"
./gradlew --system-prop voidcraft.devCommands=true runClient --no-daemon --console=plain

for name in 01-live-1-target 02-live-2-targets 03-fullscreen-live 04-unpowered 05-no-signal; do
    source="${root}/run/screenshots/${name}.png"
    [ -s "${source}" ] || {
        echo "FAIL: missing ${source}" >&2
        exit 1
    }
    cp "${source}" "${output}/${name}.png"
done

echo "ok   copied automated viewscreen captures to ${output}"
