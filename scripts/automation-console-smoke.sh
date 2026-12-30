#!/usr/bin/env bash
#
# ADR-0147's live check of the Automation Console's rules and switches on a real dedicated server, over two boots of
# one world.
#
# WHAT THIS RUN ESTABLISHES, in order:
#
#   Boot 1
#   1. `ship spawnfixture` and `fixture cascade` build Issue #31's multi-deck hull as real blocks on a real Valkyrien
#      Skies ship, with a Helm console on Deck 1;
#   2. `automation <ship> switch return_fire off` turns her Return Fire switch off, and `inspect automation` reads it
#      back off;
#   3. `automation <ship> add breach-stop`, `enable 1` and `run 1` add a starter rule, switch it on, and press it: the
#      rule's ALL STOP is sent from a server seat at her own Helm console and applied by the Helm's own handler (the
#      journal line ends "press ALL STOP: done"), and the rule's seat is closed again afterwards;
#   4. her rules and switches are written to `<world>/voidcraft/automation/ship-<key>.dat` on shutdown.
#
#   Boot 2
#   5. they come back from that file: rule 1 is there and Return Fire is still off;
#   6. `run 1` presses it again and it is applied again;
#   7. deleting the rule and switching Return Fire back on leaves a ship nobody has touched, and her file is deleted.
#
# WHAT IT DOES NOT ESTABLISH: anything a player at a console does, and anything that needs another ship to shoot her.
# Waiting for a pilot who holds the Helm, standing down for one, a rule firing on a hit, and a match ship that does not
# return fire are proved in process on production systems by ShipAutomationIntegrationTest.
#
# Usage: scripts/automation-console-smoke.sh
# Exit:  0 only when every assertion below holds.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
log_file="${report_dir}/automation-console-smoke.log"
summary_file="${report_dir}/automation-console-smoke.txt"
run_dir="run"
level="voidcraft-automation-smoke"
plate_x=8
plate_y=-60
plate_z=8

mkdir -p "${report_dir}" "${run_dir}"
rm -rf "${run_dir:?}/${level}" "${run_dir}/crash-reports"
printf 'eula=true\n' > "${run_dir}/eula.txt"

server_port="$(python3 - <<'PY'
import socket
with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    print(probe.getsockname()[1])
PY
)"
echo "==> using loopback port ${server_port}" >&2

cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level}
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

: > "${log_file}"
: > "${summary_file}"
boot_log=""

wait_for_line() {
    local pattern="$1"
    local timeout_seconds="$2"
    local waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if grep -qE -- "${pattern}" "${boot_log}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

drive_first_boot() {
    wait_for_line 'For help, type' 300 || { echo "stop"; return 0; }
    # Forced chunks are saved with the world, so the second boot loads her too (crew-work-smoke.sh's reasoning).
    echo "forceload add $((plate_x - 8)) $((plate_z - 8)) $((plate_x + 8)) $((plate_z + 8))"
    sleep 1
    echo "voidcraftdev ship spawnfixture ${plate_x} ${plate_y} ${plate_z}"
    wait_for_line 'Voidcraft developer test ship assembled|assembled Valkyrien Skies ship' 60 || true
    sleep 20
    echo "voidcraftdev ship list"
    wait_for_line 'active ships: ship#[0-9]+' 60 || { echo "stop"; return 0; }
    local ship
    ship="$(grep -oE 'active ships: ship#[0-9]+' "${boot_log}" | tail -1 | grep -oE '[0-9]+$')"
    printf 'SHIP %s\n' "${ship}" >> "${summary_file}"
    echo "voidcraftdev inspect ship ${ship}"
    wait_for_line 'frame: ShipFrame\[' 30 || { echo "stop"; return 0; }
    local tx tz
    read -r tx tz <<< "$(python3 - "${boot_log}" <<'PY'
import math, re, sys
log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
found = re.findall(r"modelAnchor=ModelPoint\[x=(-?[0-9.eE+]+), y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\]", log)
print(" ".join(str(math.floor(float(v))) for v in (found[-1][0], found[-1][2])) if found else "0 0")
PY
)"
    echo "forceload add $((tx - 24)) $((tz - 24)) $((tx + 24)) $((tz + 24))"
    sleep 2
    echo "voidcraftdev fixture cascade ${ship}"
    wait_for_line 'built the Issue #31 cascade hull|NOT_A_FRESH_PLATE|REGION_NOT_RESIDENT' 30 || true
    sleep 5
    echo "voidcraftdev inspect station ${ship}"
    sleep 1
    echo "voidcraftdev automation ${ship} switch return_fire off"
    sleep 1
    echo "voidcraftdev automation ${ship} add breach-stop"
    sleep 1
    echo "voidcraftdev automation ${ship} enable 1"
    sleep 2
    echo "say MARKER-run"
    echo "voidcraftdev automation ${ship} run 1"
    sleep 4
    echo "voidcraftdev inspect automation ${ship}"
    sleep 1
    echo "voidcraftdev inspect station ${ship}"
    sleep 1
    echo "stop"
}

drive_second_boot() {
    local ship="$1"
    wait_for_line 'For help, type' 300 || { echo "stop"; return 0; }
    sleep 20
    echo "voidcraftdev ship list"
    sleep 2
    echo "voidcraftdev inspect automation ${ship}"
    sleep 1
    echo "say MARKER-run"
    echo "voidcraftdev automation ${ship} run 1"
    sleep 4
    echo "voidcraftdev inspect automation ${ship}"
    sleep 1
    echo "say MARKER-clear"
    echo "voidcraftdev automation ${ship} delete 1"
    sleep 1
    echo "voidcraftdev automation ${ship} switch return_fire on"
    sleep 2
    echo "voidcraftdev inspect automation ${ship}"
    sleep 1
    echo "stop"
}

run_server() {
    ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true \
        -Dvoidcraft.bridgeDiagnostics=true 2>&1
}

echo "==> boot 1: switch, add, enable, run" >&2
boot_log="${report_dir}/automation-console-smoke-boot1.log"
: > "${boot_log}"
set +e
drive_first_boot | run_server | tee "${boot_log}"
first_status="${PIPESTATUS[1]}"
set -e
cat "${boot_log}" >> "${log_file}"
ship="$(sed -n 's/^SHIP \([0-9]*\)$/\1/p' "${summary_file}" | tail -1)"

automation_file="${run_dir}/${level}/voidcraft/automation/ship-${ship:-none}.dat"
file_after_first=0
[ -n "${ship}" ] && [ -s "${automation_file}" ] && file_after_first=1

second_status=1
if [ -n "${ship}" ]; then
    echo "==> boot 2: the same world" >&2
    boot_log="${report_dir}/automation-console-smoke-boot2.log"
    : > "${boot_log}"
    set +e
    drive_second_boot "${ship}" | run_server | tee "${boot_log}"
    second_status="${PIPESTATUS[1]}"
    set -e
    cat "${boot_log}" >> "${log_file}"
fi
file_after_second=0
[ -n "${ship}" ] && [ -e "${automation_file}" ] && file_after_second=1

fail() {
    echo "FAIL: $*" >&2
    echo "FAIL: $*" >> "${summary_file}"
    exit 1
}

require_in() {
    local file="$1"
    local description="$2"
    local pattern="$3"
    if grep -qE -- "${pattern}" "${file}"; then
        echo "ok   ${description}"
        echo "ok   ${description}" >> "${summary_file}"
    else
        fail "${description} (expected to match: ${pattern})"
    fi
}

reject_in() {
    local file="$1"
    local description="$2"
    local pattern="$3"
    if grep -qE -- "${pattern}" "${file}"; then
        grep -nE -- "${pattern}" "${file}" | head -10 >&2
        fail "${description}"
    fi
    echo "ok   ${description}"
    echo "ok   ${description}" >> "${summary_file}"
}

after() { sed -n "/$2/,\$p" "$1"; }
before() { sed -n "1,/$2/p" "$1"; }

boot1="${report_dir}/automation-console-smoke-boot1.log"
boot2="${report_dir}/automation-console-smoke-boot2.log"
{
    echo "# automation console live smoke"
    echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host: $(uname -srm)"
    echo "java: $("${JAVA_HOME:-/usr}/bin/java" -version 2>&1 | head -1)"
    echo "gradleExitStatus: ${first_status} ${second_status}"
} >> "${summary_file}"

test "${first_status}" -eq 0 || fail "boot 1's runServer exited with status ${first_status}"
test -n "${ship}" || fail "boot 1 never reported an active ship"
test "${second_status}" -eq 0 || fail "boot 2's runServer exited with status ${second_status}"

require_in "${boot1}" "the developer command flag reached the game JVM" "Voidcraft developer commands are ENABLED"
require_in "${boot1}" "the cascade hull was built" "built the Issue #31 cascade hull"
require_in "${boot1}" "Return Fire was switched off" "automation switch applied to ship#${ship}: revision 1"
require_in "${boot1}" "the starter rule was added and switched on" "automation enable applied to ship#${ship}"
after "${boot1}" "MARKER-run" > "${report_dir}/automation-console-smoke-boot1-b.log"
require_in "${report_dir}/automation-console-smoke-boot1-b.log" "inspect automation reads Return Fire off" \
    "switches: return_fire=off course_keeper=on custom_rules=on"
require_in "${report_dir}/automation-console-smoke-boot1-b.log" "the rule fired on RUN" \
    "journal t[0-9]+ Hull breach: all stop: RUN pressed"
require_in "${report_dir}/automation-console-smoke-boot1-b.log" \
    "its ALL STOP was pressed at her Helm and applied by the Helm's handler" \
    "journal t[0-9]+ Hull breach: all stop: press ALL STOP: done"
require_in "${report_dir}/automation-console-smoke-boot1-b.log" "the Return Fire card says switched off" \
    "system RETURN FIRE \[OFF\] switched off"
reject_in "${report_dir}/automation-console-smoke-boot1-b.log" "the rule was not refused" \
    "Hull breach: all stop: .*(refused|not sent)"
test "${file_after_first}" -eq 1 || fail "boot 1 wrote no automation file at ${automation_file}"
echo "ok   boot 1 wrote ${automation_file}" | tee -a "${summary_file}"

before "${boot2}" "MARKER-run" > "${report_dir}/automation-console-smoke-boot2-a.log"
after "${boot2}" "MARKER-run" > "${report_dir}/automation-console-smoke-boot2-b.log"
require_in "${report_dir}/automation-console-smoke-boot2-a.log" "the rules and switches came back from disk" \
    "automation ship#${ship}: revision 3, 1 rule\(s\)"
require_in "${report_dir}/automation-console-smoke-boot2-a.log" "Return Fire is still off after the restart" \
    "switches: return_fire=off"
require_in "${report_dir}/automation-console-smoke-boot2-b.log" "the restored rule is pressed and applied again" \
    "journal t[0-9]+ Hull breach: all stop: press ALL STOP: done"
require_in "${report_dir}/automation-console-smoke-boot2-b.log" "deleting it and switching Return Fire on applied" \
    "automation switch applied to ship#${ship}: revision 5, 0 rule\(s\), switches changed \[\]"
test "${file_after_second}" -eq 0 || fail "a ship nobody has touched still has a file at ${automation_file}"
echo "ok   a ship back to every switch on and no rules has no file" | tee -a "${summary_file}"

for boot in "${boot1}" "${boot2}"; do
    reject_in "${boot}" "no unexpected error escaped a dev command executor in $(basename "${boot}")" \
        "(unexpected error:|unexpected failure in a devcommand executor)"
    reject_in "${boot}" "no automation file was unreadable in $(basename "${boot}")" \
        "automation (file|state) .* could not be"
    reject_in "${boot}" "no automation persistence failure in $(basename "${boot}")" \
        "automation persistence did not flush|automation state could not be saved"
    reject_in "${boot}" "no Voidcraft class failed to load in $(basename "${boot}")" \
        "dev[./]voidcraft.*(NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError)"
    reject_in "${boot}" "no server tick failure in $(basename "${boot}")" \
        "(Failed to initialize server|Exception in server tick loop|A fatal error)"
    require_in "${boot}" "the server saved and stopped in $(basename "${boot}")" "Saving worlds"
done

if compgen -G "${run_dir}/crash-reports/*.txt" > /dev/null; then
    cp "${run_dir}"/crash-reports/*.txt "${report_dir}/"
    fail "the server wrote a crash report"
fi

echo "PASS: a ship's rule pressed her Helm through the station pipeline, and her rules and switches survived a restart" \
    | tee -a "${summary_file}"
