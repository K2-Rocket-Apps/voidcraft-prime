#!/usr/bin/env bash
#
# Takes the Issue #153 projectile screenshots from a real development client.
#
# This is evidence tooling, not a gate. README.md says what it proves and what it does not: the
# store, the per-family style table, the level-of-detail decision, the geometry and the renderer are
# all real, and the launch/snapshot events alone are synthetic, because this build has no live-fire
# developer command. Unlike Issue #149's capture.sh it needs no Valkyrien Skies fixture ship: a
# projectile is world-space only, so ProjectilePreview poses the camera directly in world
# coordinates. Like that script, it needs no ImageMagick and no ffmpeg — the harness asks Minecraft
# itself for each screenshot. A display is still required; on a headless host this falls back to
# xvfb-run, which means software rendering.
#
# Usage: capture.sh [output-dir]
# Exit:  0 only when the harness reported DONE and every PNG it named exists and is non-empty.

set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
out="${1:-${root}/build/reports/projectile-vfx}"
log="${out}/client.log"
timeout_seconds="${PROJECTILE_PREVIEW_TIMEOUT:-1800}"

cd "${root}"

harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/projectile/ProjectilePreview.java"
[ -f "${harness}" ] || {
    echo "FAIL: ${harness} is not installed; see README.md steps 1 and 2" >&2
    exit 1
}
grep -q "ProjectilePreview.register()" \
    modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java || {
    echo "FAIL: ProjectilePreview.register() is not called from the client bootstrap; see README.md step 2" >&2
    exit 1
}

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
# Not '1s/.../p': a JAVA_TOOL_OPTIONS environment variable makes some JVMs print a "Picked up
# JAVA_TOOL_OPTIONS" line to stderr before the version line, which would otherwise be line 1.
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || {
    echo "FAIL: run under Java 17, CI's toolchain (found: ${java_major:-no java}). Set JAVA_HOME." >&2
    exit 1
}

mkdir -p "${out}"
rm -f "${log}"
# A stale world of the same name would be loaded instead of created, and a stale screenshot would be
# indistinguishable from a fresh one.
rm -rf run/saves/projectile-preview run/screenshots

# A fresh run/ directory has no options.txt, so 1.20.1 opens "Welcome to Minecraft" and waits for a
# click. onboardAccessibility:false skips it, pauseOnLostFocus:false stops a single-player world
# pausing half way through the script if the window loses focus, and renderDistance:16 keeps the
# 210m culling shot's ground and horizon in frame rather than showing nothing for the wrong reason.
mkdir -p run
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:16
narrator:0
OPTIONS

launcher=(./gradlew runClient --no-daemon --console=plain)
if [ -z "${DISPLAY:-}" ] && command -v xvfb-run >/dev/null 2>&1; then
    echo "==> no DISPLAY: falling back to xvfb-run and software rendering"
    launcher=(xvfb-run -a --server-args="-screen 0 1280x720x24" "${launcher[@]}")
fi

echo "==> launching the development client with the preview harness installed"
# Own process group: Minecraft outlives a plain kill of the Gradle process.
setsid "${launcher[@]}" > "${log}" 2>&1 &
launcher_pid=$!
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

cleanup() {
    if [ -n "${process_group}" ]; then
        kill -TERM "-${process_group}" 2>/dev/null
        sleep 5
        kill -KILL "-${process_group}" 2>/dev/null
    fi
}
trap cleanup EXIT

deadline=$(( SECONDS + timeout_seconds ))
until grep -qE "PROJECTILEPREVIEW (DONE|FAILED)" "${log}" 2>/dev/null; do
    if ! kill -0 "${launcher_pid}" 2>/dev/null; then
        echo "FAIL: the client exited before the harness finished" >&2
        tail -40 "${log}" >&2
        exit 1
    fi
    if (( SECONDS > deadline )); then
        echo "FAIL: timed out after ${timeout_seconds}s" >&2
        tail -40 "${log}" >&2
        exit 1
    fi
    sleep 5
done

if grep -q "PROJECTILEPREVIEW FAILED" "${log}"; then
    echo "FAIL: the harness reported a failure" >&2
    grep "PROJECTILEPREVIEW" "${log}" >&2
    exit 1
fi

# Keep the harness's own account of every shot beside the images: which family, the measured range,
# the level of detail that range selected, and — for the terminal-event demos — whether the round's
# track survived the event.
grep -E "PROJECTILEPREVIEW" "${log}" | sed 's/^.*PROJECTILEPREVIEW/PROJECTILEPREVIEW/' > "${out}/shots.txt"

shots="$(grep -c "PROJECTILEPREVIEW shot " "${out}/shots.txt")"
[ "${shots}" -gt 0 ] || {
    echo "FAIL: the harness reported DONE without taking a shot" >&2
    exit 1
}

missing=0
while read -r name; do
    source_png="run/screenshots/${name}.png"
    if [ -s "${source_png}" ]; then
        cp "${source_png}" "${out}/${name}.png"
    else
        echo "FAIL: ${source_png} is missing or empty" >&2
        missing=1
    fi
done < <(sed -n 's/^PROJECTILEPREVIEW shot \([^ ]*\) .*/\1/p' "${out}/shots.txt")

[ "${missing}" -eq 0 ] || exit 1

echo "ok   ${shots} screenshots in ${out}"
