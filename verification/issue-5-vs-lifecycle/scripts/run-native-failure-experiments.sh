#!/usr/bin/env bash
#
# Issue #5 negative experiments: what a broken physics backend actually looks
# like, and whether the failure is survivable.
#
# ADR-0001 recorded that Valkyrien Skies catches a native-load failure, can
# install dummy physics, and keeps running — so "the process opened a port" is
# not a physics pass. These experiments produce the failure signatures that
# statement is based on, from this exact pinned stack, and check the property
# Issue #5 actually requires of a failure: that it is diagnosable and leaves no
# corrupted world and no hanging native process behind.
#
# Usage: scripts/run-native-failure-experiments.sh [--matrix conservative|candidate]
# Exit:  0 when every experiment ran and the cleanup checks passed. A failing
#        native load is the expected result of most of these; the script fails
#        only when an experiment could not be carried out or left damage.

set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
harness_dir="$(cd -- "${script_dir}/.." && pwd)"

matrix="conservative"
while [ $# -gt 0 ]; do
    case "$1" in
        --matrix) matrix="${2:-}"; shift 2 ;;
        *) echo "unknown option $1" >&2; exit 2 ;;
    esac
done
case "${matrix}" in
    conservative|candidate) ;;
    *) echo "--matrix must be conservative or candidate" >&2; exit 2 ;;
esac

: "${JAVA_HOME:?Set JAVA_HOME to an installed JDK 17 before running this script.}"
if [[ "$("${JAVA_HOME}/bin/javac" -version 2>&1)" != javac\ 17.* ]]; then
    echo "Issue #5 verification requires JDK 17 exactly (ADR-0001)." >&2
    exit 2
fi

matrix_dir="${harness_dir}/${matrix}"
server_run="${matrix_dir}/run/server"
stage="${harness_dir}/build/evidence/native-failures"
summary="${stage}/summary.txt"

rm -rf -- "${stage}" "${server_run}"
mkdir -p -- "${stage}" "${server_run}"

log() {
    printf '[%s] %s\n' "$(date -u +%H:%M:%S)" "$*" | tee -a "${stage}/driver.log"
}

record() {
    printf '%s\n' "$*" >> "${summary}"
}

server_port="$(python3 -c "import socket
with socket.socket() as probe:
    probe.bind(('127.0.0.1', 0))
    print(probe.getsockname()[1])")"

{
    echo "# Issue #5 negative native and backend experiments"
    echo "matrix=${matrix}"
    echo "startedAt=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host=$(uname -srm)"
    echo "serverPort=${server_port}"
    "${JAVA_HOME}/bin/java" -version 2>&1 | sed -n '1,3p'
    echo
} > "${summary}"

write_server_properties() {
    printf 'eula=true\n' > "${server_run}/eula.txt"
    cat > "${server_run}/server.properties" <<PROPERTIES
level-name=issue5-native
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=4
simulation-distance=4
max-players=1
online-mode=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES
}

write_backend_config() {
    mkdir -p "${server_run}/config/valkyrienskies"
    cat > "${server_run}/config/valkyrienskies/vs-core-server.toml" <<TOML
["Krunch Konfig"]
	physicsBackend = "$1"
TOML
}

# One headless server boot with a deliberate defect, stopped from its own
# console. Never fails the script on a bad boot: a bad boot is the observation.
run_server_experiment() {
    local name="$1"
    local backend="$2"
    local extra_vm_args="$3"
    local experiment_dir="${stage}/${name}"
    local log_file="${experiment_dir}/server.log"

    mkdir -p "${experiment_dir}"
    write_server_properties
    write_backend_config "${backend}"

    log "experiment ${name}: backend=${backend} extraVmArgs='${extra_vm_args}'"
    local status=0
    printf 'vcsmoke sample %s\nstop\n' "${name}" \
        | "${harness_dir}/gradlew" ":${matrix}:runServer" --no-daemon --console=plain \
            --project-cache-dir "${stage}/gradle-cache" \
            -PsmokeEvidenceDir="${experiment_dir}" \
            -PsmokeRequestedBackend="${backend}" \
            -PsmokeExtraVmArgs="${extra_vm_args}" \
            > "${log_file}" 2>&1 || status=$?

    record "## ${name}"
    record "requestedBackend=${backend}"
    record "extraVmArgs=${extra_vm_args}"
    record "gradleExitStatus=${status}"
    record "serverFinishedStarting=$(grep -cF 'For help, type "help"' "${log_file}" || true)"
    # Captured first rather than piped straight into the report: `set -o pipefail`
    # turns "grep matched nothing" into a pipeline failure, and a negative
    # experiment finding nothing is a result, not an error.
    local loader_lines
    loader_lines="$(grep -nE \
        "KrunchPhysicsAPISharedLibraryLoader|UnsatisfiedLinkError|Failed to load|dummy|Dummy|physics" \
        "${log_file}" | head -25 || true)"
    record "krunchLoaderLines:"
    if [ -n "${loader_lines}" ]; then
        printf '%s\n' "${loader_lines}" | sed 's/^/  /' >> "${summary}"
    else
        record "  (none)"
    fi
    record ""

    # Keep only the game's own lines. The rest is Gradle.
    grep -E "^\[[0-9]{2}:[0-9]{2}:[0-9]{2}\]" "${log_file}" > "${experiment_dir}/minecraft.log" || true
    rm -f "${log_file}"
}

# ---------------------------------------------------------------------------
# N1 — an architecture with no packaged native
#
# The pinned Krunch payload ships Linux/macOS/Windows x86-64 and aarch64 only
# (ADR-0001). Telling the JVM it is on 32-bit x86 asks the loader for a native
# that does not exist in the artifact.
# ---------------------------------------------------------------------------
run_server_experiment "n1-unsupported-architecture" "KRUNCH_CLASSIC" "-Dos.arch=x86"

# ---------------------------------------------------------------------------
# N2 — nowhere writable to extract the native to
#
# The loader tries temporary storage, then the user home, then a relative
# `.temp`, then java.library.path. Removing the first two shows which fallback a
# deployment actually depends on — which matters, because a container with a
# read-only home and a read-only /tmp is an ordinary way to ship a server.
# ---------------------------------------------------------------------------
readonly_dir="${stage}/readonly"
mkdir -p "${readonly_dir}"
chmod 555 "${readonly_dir}"
run_server_experiment "n2-unwritable-extraction-paths" "KRUNCH_CLASSIC" \
    "-Djava.io.tmpdir=${readonly_dir} -Duser.home=${readonly_dir}"
chmod 755 "${readonly_dir}"

# ---------------------------------------------------------------------------
# N4 — a physics backend name that is not in the enum
#
# Numbered after N3 in the report but run here because it is another server
# boot. The question is whether an unknown backend is rejected with a
# diagnosable message or silently becomes something else.
# ---------------------------------------------------------------------------
run_server_experiment "n4-invalid-backend-name" "KRUNCH_NONSENSE" ""

# ---------------------------------------------------------------------------
# N3 — a corrupted native payload
#
# Standalone rather than staged inside a server run: corrupting the shared Loom
# mod cache would poison every other cell on this machine. The untouched library
# is loaded first as a positive control, so "the corrupted one failed" means
# something.
# ---------------------------------------------------------------------------
n3_dir="${stage}/n3-corrupted-native"
mkdir -p "${n3_dir}"
vs_jar="$(find "${HOME}/.gradle/caches/modules-2/files-2.1/org.valkyrienskies/valkyrienskies-120-fabric" \
    -name "valkyrienskies-120-fabric-*.jar" ! -name "*-sources.jar" | sort | head -1)"
if [ -z "${vs_jar}" ]; then
    log "FAIL: the pinned Valkyrien Skies jar is not in the Gradle cache; run a build first"
    exit 1
fi

log "experiment n3-corrupted-native: extracting the Linux x86-64 Krunch library"
( cd "${n3_dir}" && unzip -o -q "${vs_jar}" "libKrunchJni64.so" )
cp "${n3_dir}/libKrunchJni64.so" "${n3_dir}/libKrunchJni64-corrupt.so"
# Overwrite the ELF header. A truncated file and a file whose header is wrong
# fail in different places; this is the one a partially written extraction or a
# tampered artifact would look like.
printf 'VOIDCRAFTCORRUPT' | dd of="${n3_dir}/libKrunchJni64-corrupt.so" bs=1 seek=0 conv=notrunc status=none

"${JAVA_HOME}/bin/javac" -d "${n3_dir}" "${script_dir}/KrunchNativeLoadProbe.java"

record "## n3-corrupted-native"
record "valkyrienSkiesJar=$(basename "${vs_jar}")"
record "intactSha256=$(sha256sum "${n3_dir}/libKrunchJni64.so" | cut -d' ' -f1)"
record "corruptSha256=$(sha256sum "${n3_dir}/libKrunchJni64-corrupt.so" | cut -d' ' -f1)"

for variant in libKrunchJni64.so libKrunchJni64-corrupt.so; do
    status=0
    "${JAVA_HOME}/bin/java" -cp "${n3_dir}" KrunchNativeLoadProbe "${n3_dir}/${variant}" \
        > "${n3_dir}/${variant}.txt" 2>&1 || status=$?
    record "${variant}: exit ${status}"
    sed 's/^/  /' "${n3_dir}/${variant}.txt" >> "${summary}"
done
record ""

# ---------------------------------------------------------------------------
# Cleanup and rollback
#
# "Failures are actionable and do not leave corrupted test worlds or hanging
# native processes" is an acceptance criterion, so it is checked rather than
# assumed. The world these experiments ran against is booted one more time with
# no defect at all: if the broken runs damaged it, this is where that shows.
# ---------------------------------------------------------------------------
strays="$(pgrep -f "voidcraft-issue-5-vs-lifecycle" 2>/dev/null | tr '\n' ' ' || true)"
record "## cleanup"
record "strayProcessesAfterExperiments=${strays:-none}"

log "rollback check: booting the same world with no injected defect"
run_server_experiment "cleanup-recovery-boot" "KRUNCH_CLASSIC" ""

recovered="$(grep -cF 'For help, type "help"' "${stage}/cleanup-recovery-boot/minecraft.log" || true)"
record "worldRecovered=${recovered}"
record "finishedAt=$(date -u +%Y-%m-%dT%H:%M:%SZ)"

# CI's `git diff --check` rejects trailing whitespace, a tab after a space, and a
# blank line at end of file. Minecraft's own output carries all three.
find "${stage}" -type f \( -name "*.txt" -o -name "*.log" \) \
    -exec sed -i 's/\t/    /g; s/[[:space:]]*$//' {} +
find "${stage}" -type f \( -name "*.txt" -o -name "*.log" \) \
    -exec sed -i -e ':a' -e '/^$/{$d;N;ba' -e '}' {} +

if [ -n "${strays}" ]; then
    log "FAIL: processes survived the experiments: ${strays}"
    exit 1
fi
if [ "${recovered}" -lt 1 ]; then
    log "FAIL: the world did not boot cleanly after the negative experiments"
    exit 1
fi

log "PASS: negative experiments completed; evidence in ${stage}"
