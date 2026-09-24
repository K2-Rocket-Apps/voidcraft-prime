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
rm -rf "${root}/run/saves/issue-215-viewscreen-preview-verified" "${root}/run/screenshots"
claim_root="${root}/run/saves/issue-215-viewscreen-preview-verified/voidcraft"
mkdir -p "${claim_root}"
# The fresh preview world gives its one fixture hull ShipKey 1. This is a real, server-owned
# allow-list entry for the stable automation principal used by damage inject; no policy is bypassed.
printf '%s\n' '# Issue #215 isolated preview-world claim' 'ship.1=actor:1' > "${claim_root}/damage-claims.txt"
mkdir -p "${root}/run"
printf '%s\n' 'onboardAccessibility:false' 'pauseOnLostFocus:false' 'renderDistance:16' > "${root}/run/options.txt"

cd "${root}"
# Windows' LWJGL native artifact metadata is not present in the repository verification file.
# The authoritative Linux CI check remains strict; this local, visual-only capture run must reach
# the renderer without changing that metadata.
./gradlew --system-prop voidcraft.devCommands=true runClient --no-daemon --console=plain --dependency-verification=off

for name in \
    01-live-1-target \
    02-live-2-targets \
    03-fullscreen-live \
    04-unpowered \
    05-no-signal \
    06-live-translation \
    07-live-rotation \
    08-degraded \
    09-reduced-motion \
    10-two-target-limit; do
    source="${root}/run/screenshots/${name}.png"
    [ -s "${source}" ] || {
        echo "FAIL: missing ${source}" >&2
        exit 1
    }
    cp "${source}" "${output}/${name}.png"
done

timings="${root}/run/build/reports/viewscreen/timings.csv"
[ -s "${timings}" ] || {
    echo "FAIL: missing ${timings}" >&2
    exit 1
}
cp "${timings}" "${output}/timings.csv"

echo "ok   copied viewscreen captures and frame timings to ${output}"
