#!/usr/bin/env bash
#
# Issue #139's real-client evidence: every voidcraft: block photographed in-world, one hull section
# close, medium and far, reactor heat and conduit load at night, and client frame times in a dense
# interior, a dense exterior and a worst case of open models.
#
# This is evidence tooling, not a gate. README.md says what it proves and what it does not. The
# harness is installed for the run and removed afterwards, including when the run fails, so the mod
# source tree is never left with a class that is not part of the mod.
#
# Run it against two trees to get a like-for-like comparison: the placeholder assets before Issue
# #139 (TREE=<worktree at 46d95788>) and the production pass. The harness file always comes from this
# directory, so both runs execute the same code.
#
# It needs a JDK 17 toolchain (under a newer JDK the build asks for an unpinned lwjgl and dependency
# verification refuses it). By default it runs under xvfb-run with software rendering, which is the
# environment docs/visual-language.md states its budget for; VISUALLANG_DISPLAY=host uses $DISPLAY.
#
# Usage: [TREE=<repo>] capture.sh [output-dir]
# Exit:  0 only when the harness reported DONE, no voidcraft: model logged a missing texture, every
#        block shot exists, and all three frame-time scenes reported.

set -uo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="${TREE:-$(cd "${here}/../.." && pwd)}"
root="$(cd "${root}" && pwd)"
out="${1:-${root}/build/reports/visual-language}"
mkdir -p "${out}"
out="$(cd "${out}" && pwd)"
log="${out}/client.log"
timeout_seconds="${VISUALLANG_TIMEOUT:-3600}"

if [ -z "${JAVA_HOME:-}" ] || [ ! -x "${JAVA_HOME}/bin/java" ]; then
    for candidate in /usr/lib/jvm/java-17-openjdk-amd64 /usr/lib/jvm/java-17-openjdk \
        "${HOME}"/.gradle/jdks/eclipse_adoptium-17-amd64-linux/jdk-17*; do
        if [ -x "${candidate}/bin/java" ]; then
            export JAVA_HOME="${candidate}"
            break
        fi
    done
fi
export PATH="${JAVA_HOME:+${JAVA_HOME}/bin:}${PATH}"

java_major="$(java -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || {
    echo "FAIL: run under Java 17, CI's toolchain (found: ${java_major:-no java}). Set JAVA_HOME." >&2
    exit 1
}

cd "${root}"

src="${here}/VisualLanguagePreview.java.txt"
client_root="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
dest_dir="${client_root}/visual"
dest="${dest_dir}/VisualLanguagePreview.java"
bootstrap="${client_root}/VoidcraftClientBootstrap.java"
backup="$(mktemp)"
options_backup="$(mktemp)"
had_options=0

[ -f "${src}" ] || {
    echo "FAIL: ${src} is missing" >&2
    exit 1
}

cp "${bootstrap}" "${backup}"
if [ -f run/options.txt ]; then
    cp run/options.txt "${options_backup}"
    had_options=1
fi

install_harness() {
    mkdir -p "${dest_dir}"
    cp "${src}" "${dest}"
    python3 - "${bootstrap}" <<'PY'
import pathlib, sys
path = pathlib.Path(sys.argv[1])
text = path.read_text()
import_line = "import dev.voidcraft.adapter.fabric.client.visual.VisualLanguagePreview;\n"
if import_line not in text:
    anchor = "import net.fabricmc.api.ClientModInitializer;\n"
    if anchor not in text:
        raise SystemExit("bootstrap import anchor missing")
    text = text.replace(anchor, import_line + anchor, 1)
call = "        VisualLanguagePreview.register();\n"
if call not in text:
    anchor = "        ThrusterLoopClient.registerAll();\n"
    if anchor not in text:
        raise SystemExit("bootstrap register anchor missing")
    text = text.replace(
        anchor,
        anchor + "        // Issue #139 capture harness. capture.sh installs this and removes it.\n" + call,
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
    if [ -f "${options_backup}" ]; then
        if [ "${had_options}" -eq 1 ]; then
            cp "${options_backup}" run/options.txt
        else
            rm -f run/options.txt
        fi
        rm -f "${options_backup}"
    fi
    rm -f "${dest}"
    rmdir "${dest_dir}" 2>/dev/null || true
}

trap restore_harness EXIT
trap 'exit 130' INT TERM HUP
install_harness || exit 1

rm -f "${log}"
rm -rf run/saves/visual-language run/screenshots

mkdir -p run
cat > run/options.txt <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:12
simulationDistance:12
enableVsync:false
maxFps:260
graphicsMode:1
ao:true
mipmapLevels:4
narrator:0
OPTIONS

{
    echo "tree: ${root}"
    echo "commit: $(git -C "${root}" rev-parse HEAD)"
    echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "kernel: $(uname -srm)"
    lscpu | grep -E '^(Model name|CPU\(s\)|Thread|Core|Socket)'
    grep -E '^(MemTotal)' /proc/meminfo
    command -v lspci >/dev/null && lspci | grep -Ei 'vga|3d|display'
    java -version 2>&1 | head -1
} > "${out}/host.txt"

launcher=(./gradlew runClient --no-daemon --console=plain)
if [ "${VISUALLANG_DISPLAY:-xvfb}" != "host" ] || [ -z "${DISPLAY:-}" ]; then
    echo "==> running under xvfb-run with software rendering"
    unset DISPLAY WAYLAND_DISPLAY
    launcher=(xvfb-run -a --server-args="-screen 0 1280x720x24" "${launcher[@]}")
fi

echo "==> launching the development client in ${root} with the Issue #139 harness installed"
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
until grep -qE "VISUALLANG (DONE|FAILED)" "${log}" 2>/dev/null; do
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

sleep 2
grep -E "VISUALLANG" "${log}" | sed 's/^.*VISUALLANG/VISUALLANG/' > "${out}/shots.txt"
grep -E "VISUALLANG FRAMES" "${out}/shots.txt" > "${out}/frames.txt" || true

if grep -q "VISUALLANG FAILED" "${log}"; then
    echo "FAIL: the harness reported a failure" >&2
    grep "VISUALLANG FAILED" "${log}" >&2
    exit 1
fi

if grep -q "Missing textures in model voidcraft:" "${log}"; then
    echo "FAIL: the client logged a missing texture for a voidcraft: model" >&2
    grep "Missing textures in model voidcraft:" "${log}" >&2
    exit 1
fi

missing=0
blocks="$(sed -n 's/^VISUALLANG blocks [0-9]* //p' "${out}/shots.txt" | tr ',' ' ')"
[ -n "${blocks}" ] || {
    echo "FAIL: the harness never listed the registered blocks" >&2
    exit 1
}
names=(gallery-overview emissive-night section-close section-medium section-far
    scene-interior scene-exterior scene-worst)
for block in ${blocks}; do
    names+=("block-${block}")
done
for name in "${names[@]}"; do
    source_png="run/screenshots/${name}.png"
    if [ -s "${source_png}" ]; then
        cp "${source_png}" "${out}/${name}.png"
    else
        echo "FAIL: ${source_png} is missing or empty" >&2
        missing=1
    fi
done

for scene in interior exterior worst; do
    grep -q "FRAMES scene=${scene} .* settled=true " "${out}/frames.txt" || {
        echo "FAIL: no settled frame times for ${scene}" >&2
        missing=1
    }
done

[ "${missing}" -eq 0 ] || exit 1

echo "ok   ${#names[@]} screenshots in ${out}"
cat "${out}/frames.txt"
