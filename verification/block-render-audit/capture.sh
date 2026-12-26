#!/usr/bin/env bash
#
# Block render audit: every voidcraft: block photographed in-world with its baked quad count, one
# sample section close, medium and far by day and at night, and client frame times in a dense
# interior, a dense exterior and a solid mass of open models.
#
# This is evidence tooling, not a gate. README.md says what it proves and what it does not. The
# harness is installed for the run and removed afterwards, including when the run fails, so the mod
# source tree is never left with a class that is not part of the mod.
#
# Run it against two trees to compare a model or texture change with what it replaces
# (TREE=<worktree at the old commit>). The harness file always comes from this directory, so both
# runs execute the same code.
#
# It needs a JDK 17 toolchain (under a newer JDK the build asks for an unpinned lwjgl and dependency
# verification refuses it). By default it runs under xvfb-run with software rendering;
# BLOCKAUDIT_DISPLAY=host uses $DISPLAY and the real GPU.
#
# BLOCKAUDIT_BLOCKS='flak_cannon.*' audits only the blocks whose whole id matches the pattern, and leaves out the
# section and the timed scenes, so one family's quads and photographs take a few minutes.
#
# Usage: [TREE=<repo>] [BLOCKAUDIT_BLOCKS=<pattern>] capture.sh [output-dir]
# Exit:  0 only when the harness reported DONE, no voidcraft: model logged a missing texture, every
#        block resolved, every shot exists, and all three frame-time scenes (when run) reported after settling.

set -uo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="${TREE:-$(cd "${here}/../.." && pwd)}"
root="$(cd "${root}" && pwd)"
out="${1:-${root}/build/reports/block-render-audit}"
mkdir -p "${out}"
out="$(cd "${out}" && pwd)"
log="${out}/client.log"
timeout_seconds="${BLOCKAUDIT_TIMEOUT:-3600}"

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

src="${here}/BlockRenderAudit.java.txt"
client_root="${root}/modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
dest_dir="${client_root}/audit"
dest="${dest_dir}/BlockRenderAudit.java"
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
import_line = "import dev.voidcraft.adapter.fabric.client.audit.BlockRenderAudit;\n"
if import_line not in text:
    anchor = "import net.fabricmc.api.ClientModInitializer;\n"
    if anchor not in text:
        raise SystemExit("bootstrap import anchor missing")
    text = text.replace(anchor, import_line + anchor, 1)
call = "        BlockRenderAudit.register();\n"
if call not in text:
    anchor = "        ThrusterLoopClient.registerAll();\n"
    if anchor not in text:
        raise SystemExit("bootstrap register anchor missing")
    text = text.replace(
        anchor,
        anchor + "        // Block render audit. capture.sh installs this and removes it.\n" + call,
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

uncommitted="$(git -C "${root}" status --porcelain -- . ':!run' | wc -l)"
trap restore_harness EXIT
trap 'exit 130' INT TERM HUP
install_harness || exit 1

rm -f "${log}"
rm -rf run/saves/block-render-audit run/screenshots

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
    echo "uncommitted: ${uncommitted} paths before install"
    echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "kernel: $(uname -srm)"
    lscpu | grep -E '^(Model name|CPU\(s\)|Thread|Core|Socket)'
    grep -E '^(MemTotal)' /proc/meminfo
    command -v lspci >/dev/null && lspci | grep -Ei 'vga|3d|display'
    java -version 2>&1 | head -1
} > "${out}/host.txt"

launcher=(./gradlew runClient --no-daemon --console=plain)
if [ "${BLOCKAUDIT_DISPLAY:-xvfb}" != "host" ] || [ -z "${DISPLAY:-}" ]; then
    echo "==> running under xvfb-run with software rendering"
    unset DISPLAY WAYLAND_DISPLAY
    launcher=(xvfb-run -a --server-args="-screen 0 1280x720x24" "${launcher[@]}")
fi

echo "==> launching the development client in ${root} with the block render audit installed"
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
until grep -qE "BLOCKAUDIT (DONE|FAILED)" "${log}" 2>/dev/null; do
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
grep -E "BLOCKAUDIT" "${log}" | sed 's/^.*BLOCKAUDIT/BLOCKAUDIT/' > "${out}/shots.txt"
grep -E "BLOCKAUDIT FRAMES" "${out}/shots.txt" > "${out}/frames.txt" || true

if grep -q "BLOCKAUDIT FAILED" "${log}"; then
    echo "FAIL: the harness reported a failure" >&2
    grep "BLOCKAUDIT FAILED" "${log}" >&2
    exit 1
fi

if grep -q "Missing textures in model voidcraft:" "${log}"; then
    echo "FAIL: the client logged a missing texture for a voidcraft: model" >&2
    grep "Missing textures in model voidcraft:" "${log}" >&2
    exit 1
fi

missing=0
blocks="$(sed -n 's/^BLOCKAUDIT blocks [0-9]* //p' "${out}/shots.txt" | tr ',' ' ')"
[ -n "${blocks}" ] || {
    echo "FAIL: the harness never listed the registered blocks" >&2
    exit 1
}
names=(gallery-overview)
scenes=()
if [ -z "${BLOCKAUDIT_BLOCKS:-}" ]; then
    names+=(section-close section-medium section-far section-night scene-interior scene-exterior scene-worst)
    scenes=(interior exterior worst)
fi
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

for scene in "${scenes[@]}"; do
    grep -q "FRAMES scene=${scene} .* settled=true " "${out}/frames.txt" || {
        echo "FAIL: no settled frame times for ${scene}" >&2
        missing=1
    }
done

[ "${missing}" -eq 0 ] || exit 1

echo "ok   ${#names[@]} screenshots in ${out}"
cat "${out}/frames.txt"
