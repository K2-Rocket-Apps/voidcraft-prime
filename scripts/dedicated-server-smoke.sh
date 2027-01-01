#!/usr/bin/env bash
#
# Boots a headless Fabric dedicated server with the Voidcraft Prime baseline
# installed, waits for it to finish starting, stops it with a real console
# command, and asserts the run was clean.
#
# This is the executable form of two Issue #4 acceptance criteria: that the
# headless dedicated server loads the minimal mod, and that it does so without a
# renderer, a display, or a client-only class on its classpath. It deliberately
# asserts on the shutdown as well as the startup, because a server that starts
# and then fails to save is not a server that works.
#
# Usage: scripts/dedicated-server-smoke.sh
#        VOIDCRAFT_SERVER_JAR=<jar> scripts/dedicated-server-smoke.sh
#        VOIDCRAFT_ENGINE=own VOIDCRAFT_SERVER_JAR=<own-jar> scripts/dedicated-server-smoke.sh
# Exit:  0 only when every assertion below holds.
#
# With VOIDCRAFT_SERVER_JAR the server is not `./gradlew runServer` (the development classes) but
# a packaged production server (scripts/package-dedicated-server.sh: Fabric's server launcher, the
# pinned dependencies for the selected engine, and exactly that jar in mods/) started with `java -jar`,
# in its own build directory. Both packages must pass the shared checks. Issue #702 runs its protected jar
# this way; the summary records the jar's SHA-256 and asserts it is the one in mods/.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

# Read the pin from the single place that defines it, so this assertion cannot
# drift away from the version the build actually resolves.
vs_version="$(awk -F= '/^vs_version=/ { print $2 }' gradle.properties)"
test -n "${vs_version}" || {
    echo "could not read vs_version from gradle.properties" >&2
    exit 1
}

engine="${VOIDCRAFT_ENGINE:-old}"
case "${engine}" in
    old) suffix="" ;;
    own) suffix="-own"
         test -n "${VOIDCRAFT_SERVER_JAR:-}" || {
             echo "The own engine smoke test requires VOIDCRAFT_SERVER_JAR" >&2
             exit 2
         } ;;
    *) echo "VOIDCRAFT_ENGINE must be old or own" >&2; exit 2 ;;
esac
report_dir="build/reports/runtime${suffix}"
packaged_jar="${VOIDCRAFT_SERVER_JAR:-}"
if [ -n "${packaged_jar}" ]; then
    packaged_jar="$(realpath "${packaged_jar}")"
    test -f "${packaged_jar}" || { echo "VOIDCRAFT_SERVER_JAR=${packaged_jar} does not exist" >&2; exit 1; }
    log_file="${report_dir}/dedicated-server-smoke-packaged.log"
    summary_file="${report_dir}/dedicated-server-smoke-packaged.txt"
    run_dir="build/packaged-server-smoke${suffix}"
    VOIDCRAFT_ENGINE="${engine}" VOIDCRAFT_JAR="${packaged_jar}" bash scripts/package-dedicated-server.sh "${run_dir}"
    if [ "${engine}" = own ]; then
        # Inspect Fabric identities, since a dependency can be renamed on disk.
        python3 - "${run_dir}/mods" <<'PY'
import json
import pathlib
import sys
import zipfile

for jar in pathlib.Path(sys.argv[1]).glob("*.jar"):
    with zipfile.ZipFile(jar) as archive:
        mod = json.loads(archive.read("fabric.mod.json"))
        if mod["id"] == "valkyrienskies" or "valkyrienskies" in mod.get("provides", []):
            raise SystemExit(f"unexpected engine provider in {jar}")
PY
    fi
else
    log_file="${report_dir}/dedicated-server-smoke.log"
    summary_file="${report_dir}/dedicated-server-smoke.txt"
    run_dir="run"
fi

mkdir -p "${report_dir}" "${run_dir}/config"

operator_config="${run_dir}/config/voidcraft-server.json"
config_backup="$(mktemp "${report_dir}/server-config.XXXXXX")"
had_config=false
if [ -e "${operator_config}" ]; then
    cp -p -- "${operator_config}" "${config_backup}"
    had_config=true
fi
restore_operator_config() {
    if "${had_config}"; then
        mv -f -- "${config_backup}" "${operator_config}"
    else
        rm -f -- "${operator_config}" "${config_backup}"
    fi
}
trap restore_operator_config EXIT
cat > "${operator_config}" <<'JSON'
{
  "schema": 1,
  "profile": "production",
  "devCommands": false,
  "match": {"shipsPerSide": 2, "timeLimitSeconds": 20},
  "protection": {"unclaimed": "protected"}
}
JSON

# Start from a clean world so the run is about loading the mod, not about
# whatever a previous run left on disk.
rm -rf "${run_dir}/voidcraft-smoke" "${run_dir}/crash-reports"

# Minecraft refuses to start without an accepted EULA. Accepting it here is a
# statement about this automated smoke run on infrastructure the project owns.
printf 'eula=true\n' > "${run_dir}/eula.txt"

# The runner VM is shared with other repositories and this developer VM already
# had something on 25565, which made a first run die with "FAILED TO BIND TO
# PORT". A smoke test that depends on one fixed port being free on a shared host
# is a flake waiting to happen, so take a free one and bind only loopback.
server_port="$(python3 - <<'PY'
import socket
with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    print(probe.getsockname()[1])
PY
)"
echo "==> using loopback port ${server_port}"

# A superflat world with no structures keeps the run bounded: the assertion is
# about mod loading and clean shutdown, not about worldgen throughput.
cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=voidcraft-smoke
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

echo "==> booting dedicated server (stop is queued on stdin)"
set +e
if [ -n "${packaged_jar}" ]; then
    (cd "${run_dir}" && printf 'stop\n' | "${JAVA_HOME:-/usr}/bin/java" -Xmx4G -Djava.awt.headless=true \
        -jar fabric-server-launch.jar nogui) 2>&1 | tee "${log_file}"
else
    printf 'stop\n' | ./gradlew runServer --no-daemon --console=plain 2>&1 | tee "${log_file}"
fi
# pipefail covers the launcher and the logger for either launch path.
gradle_status="$?"
set -e

fail() {
    echo "FAIL: $*" >&2
    echo "FAIL: $*" >> "${summary_file}"
    exit 1
}

require_line() {
    local description="$1"
    local pattern="$2"
    if grep -qF -- "${pattern}" "${log_file}"; then
        echo "ok   ${description}"
        echo "ok   ${description}" >> "${summary_file}"
    else
        fail "${description} (expected to find: ${pattern})"
    fi
}

require_pattern() {
    local description="$1"
    local pattern="$2"
    if grep -qE -- "${pattern}" "${log_file}"; then
        echo "ok   ${description}"
        echo "ok   ${description}" >> "${summary_file}"
    else
        fail "${description} (expected a line matching: ${pattern})"
    fi
}

reject_line() {
    local description="$1"
    local pattern="$2"
    if grep -qE -- "${pattern}" "${log_file}"; then
        echo "FAIL ${description}" >&2
        grep -nE -- "${pattern}" "${log_file}" | head -20 >&2
        fail "${description}"
    fi
    echo "ok   ${description}"
    echo "ok   ${description}" >> "${summary_file}"
}

# Same as reject_line, but tolerates a named class of expected matches. Used only
# where the noise is genuinely someone else's and genuinely benign; the count of
# ignored lines is recorded so the exemption cannot quietly grow.
reject_line_excluding() {
    local description="$1"
    local pattern="$2"
    local exclusion="$3"
    local ignored_label="$4"

    local matches ignored remaining
    matches="$(grep -nE -- "${pattern}" "${log_file}" || true)"
    remaining="$(printf '%s\n' "${matches}" | grep -vE -- "${exclusion}" | grep -v '^$' || true)"
    ignored="$(printf '%s\n' "${matches}" | grep -cE -- "${exclusion}" || true)"

    if [ -n "${remaining}" ]; then
        echo "FAIL ${description}" >&2
        printf '%s\n' "${remaining}" | head -20 >&2
        fail "${description}"
    fi
    echo "ok   ${description} (${ignored} ${ignored_label} ignored)"
    echo "ok   ${description} (${ignored} ${ignored_label} ignored)" >> "${summary_file}"
}

: > "${summary_file}"
{
    echo "# dedicated-server smoke"
    echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host: $(uname -srm)"
    echo "java: $("${JAVA_HOME:-/usr}/bin/java" -version 2>&1 | head -1)"
    echo "serverPort: ${server_port}"
    echo "gradleExitStatus: ${gradle_status}"
    if [ -n "${packaged_jar}" ]; then
        echo "packagedJar: ${packaged_jar}"
        echo "packagedJarSha256: $(sha256sum "${packaged_jar}" | cut -d' ' -f1)"
    fi
    echo
} >> "${summary_file}"

if [ -n "${packaged_jar}" ]; then
    installed="${run_dir}/mods/$(basename "${packaged_jar}")"
    [ "$(sha256sum "${installed}" | cut -d' ' -f1)" = "$(sha256sum "${packaged_jar}" | cut -d' ' -f1)" ] \
        || fail "the jar in ${run_dir}/mods is not ${packaged_jar}"
    echo "ok   the packaged server ran exactly ${packaged_jar}" >> "${summary_file}"
fi

# Necessary but nowhere near sufficient: an observed run had Minecraft crash in
# its tick loop while Gradle still exited 0, because the game reports startup
# failure through its own log and crash report rather than through the launcher's
# exit code. Every assertion below exists because of that.
test "${gradle_status}" -eq 0 || fail "the server exited with status ${gradle_status}"

require_line "server finished starting" "For help, type \"help\""
require_line "Voidcraft common entry point ran" "Voidcraft Prime baseline initialised on the common entry point"
if [ "${engine}" = own ]; then
    reject_line "no other ship engine was loaded" '(^|[[:space:]])valkyrienskies[[:space:]]+[0-9]'
    require_line "integrated deck movement and collision path" "Ship engine owns deck movement and collisions."
    marker="${run_dir}/voidcraft-smoke/voidcraft/engine.properties"
    grep -Fxq 'engine=own' "${marker}" || fail "world has no own engine marker"
    grep -Eq '^world=[0-9a-f]{32}$' "${marker}" || fail "world has no permanent identity"
    grep -Fxq 'version=1' "${marker}" || fail "unknown world marker format"
    awk -F= '$1 == "block" && $2 ~ /^[1-9][0-9]*$/ && $2 < 16384 { count++ } END { exit count != 1 }' \
        "${marker}" || fail "fresh world did not claim a valid number block"
    if grep -q '^initializing=' "${marker}"; then fail "world initialization did not finish"; fi
    test -s "${run_dir}/voidcraft-smoke/voidcraft/planets/journal.dat" || fail "missing transfer journal"
else
    require_line "the pinned Valkyrien Skies version loaded" "valkyrienskies ${vs_version}"
fi
require_pattern "operator config loaded with developer commands disabled" \
    'Voidcraft server config: config=.*voidcraft-server\.json schema=1 profile=production devCommands=false'
require_pattern "boot logged a unique build version" \
    'Voidcraft build identity: [0-9]+\.[0-9]+\.[0-9]+\+build\.[0-9]+\.[a-f0-9]{40,64}'
if [ "${engine}" = own ]; then
    require_line "own load distances were checked against the roster" "Voidcraft boot check: Ship engine check"
else
    require_line "VS load distance was checked against the configured roster" "Voidcraft boot check: VS check"
fi
require_line "JVM maximum heap was checked" "Voidcraft boot check: heap check"
require_line "arena bounds were checked" "Voidcraft boot check: arena bounds check ready"
require_line "lobby bounds were checked" "Voidcraft boot check: lobby bounds check ready"
require_line "file-selected protection was applied" "Voidcraft damage protection: unclaimed ships are protected"
# Issue #38, ADR-0109: the space runtime boots content on a real dedicated server. The default pack
# declares four types, nine regions, ten distributions and four curated objects, and the catalog must admit
# every one of them; a pack edit that changes those numbers changes this line on purpose.
require_pattern "space content booted from the default pack with nothing refused" \
    "Voidcraft space content: types=4 regions=9 distributions=10 curated=4 addressable=[0-9]+ generation=2 fingerprint=[0-9a-f]{16} refused=0"
require_pattern "a fresh world is pinned to generation 2 and its band fits the dimension" \
    "Voidcraft space band: generation=2 y=-384\\.\\.639 \\(1024 m\\) dimension y=-384\\.\\.639 fits=true"
reject_line "no space content refusal was logged" "Voidcraft space content refused"
reject_line "space content did not fail to start" "Voidcraft space content did not start"
reject_line "space objects were not left unpinned" "space-objects.dat could not be used"

# Issue #660: the collision configuration is read at boot and one line says whether collisions can act. With no
# file, every gate is off.
require_pattern "the collision configuration was read at boot" 'Collisions: (ON|OFF); gates on: '

require_line "server stopped on the console command" "Stopping server"
require_line "world saved during shutdown" "Saving worlds"

# The client entry point lives in the client source set. If the split-environment
# packaging ever regressed, the dedicated server would run client code here.
reject_line "client entry point did not run on the server" \
    "Voidcraft Prime baseline initialised on the client entry point"

# Valkyrien Skies ships optional mod-compatibility mixins for Create, Hexal,
# Moonlight, and others. On a server without those mods, Fabric's mixin service
# logs a ClassNotFoundException at WARN for each absent target. That is upstream's
# expected behaviour on a minimal install, not a defect in this build, so it is
# excluded by its exact source rather than by loosening the rule. A packaged server logs the same
# message without the logger name ("[main/WARN]: Error loading class: X (java.lang.ClassNotFoundException:
# X)"): production Fabric's log layout differs from Loom's development one, and the unprotected jar and the
# protected one log the identical set (Issue #702).
if [ "${engine}" = own ]; then
    reject_line "no class-loading failure" "(NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError)"
else
    reject_line_excluding "no class-loading failure" \
        "(NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError)" \
        "\[main/WARN\] \(FabricLoader/Mixin\)|\[main/WARN\]: Error loading class: [^ ]+ \(java\.lang\.ClassNotFoundException: " \
        "Valkyrien Skies optional-compat mixin warnings"
fi

# Whatever is excluded above, nothing Voidcraft owns may fail to load.
reject_line "no Voidcraft class failed to load" \
    "dev[./]voidcraft.*(NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError)"
reject_line "no mod resolution failure" \
    "(Could not (execute|find) entrypoint|Mod resolution (failed|encountered an incompatible))"
reject_line "no crash report" \
    "(Failed to start the minecraft server|A fatal error|Minecraft ran into a problem)"
reject_line "server bound its port" "FAILED TO BIND TO PORT"
reject_line "no server initialisation failure" \
    "(Failed to initialize server|Exception in server tick loop)"

if compgen -G "${run_dir}/crash-reports/*.txt" > /dev/null; then
    for crash in "${run_dir}"/crash-reports/*.txt; do
        cp "${crash}" "${report_dir}/"
    done
    fail "the server wrote a crash report"
fi
echo "ok   no crash report file was written" >> "${summary_file}"

echo "PASS: dedicated server booted and shut down cleanly" | tee -a "${summary_file}"
