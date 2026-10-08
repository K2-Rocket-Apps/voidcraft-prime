#!/usr/bin/env bash
#
# Issue #44's live check of the shared crew work framework (ADR-0112) on a real dedicated server, over two
# boots of one world.
#
# WHAT THIS RUN ESTABLISHES, in order:
#
#   Boot 1
#   1. `ship spawnfixture` and `fixture cascade` build Issue #31's multi-deck hull as real blocks on a real
#      Valkyrien Skies ship, with a Helm console on Deck 1;
#   2. `crew <ship> enlist helm` enlists a bodyless crew actor, and `crew <ship> order throttle 45` posts one Helm
#      order to her board;
#   3. the actor carried it out through the station pipeline: `inspect crew` lists the task COMPLETED APPLIED,
#      and `inspect helm` reads the lever the Helm's own handler set (45.0%);
#   4. a suspended actor takes nothing: `order throttle 70` stays OPEN and the lever stays at 45.0%;
#   5. the board is written to `<world>/voidcraft/crew/ship-<key>.dat` on shutdown, and the identity marks to
#      `identities.dat` beside it.
#
#   Boot 2
#   6. the board and roster come back from that file: the actor is still SUSPENDED, the 70% order is still OPEN,
#      and the journal records it RECOVERED;
#   7. identities are reserved before any is minted: the next actor enlisted is ...002, not ...001 again;
#   8. resuming the actor carries the recovered order out: COMPLETED APPLIED, and the lever reads 70.0%, after
#      the resume and not before it.
#
# WHAT IT DOES NOT ESTABLISH: anything a player at a console does. A headless server has no player to sit down,
# so the human-first rule (a crew seat never takes a console a player holds, and yields when one claims it) is
# proved in process by StationCrewActionsTest and CrewFrameworkIntegrationTest. Nor a crew repair: on a live
# server the repair gate asks for a player holding the tool within reach, and a crew actor has no body until #45.
#
# Usage: scripts/crew-work-smoke.sh
# Exit:  0 only when every assertion below holds.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
log_file="${report_dir}/crew-work-smoke.log"
summary_file="${report_dir}/crew-work-smoke.txt"
run_dir="run"
level="voidcraft-crew-smoke"
plate_x=8
plate_y=-60
plate_z=8
first_actor=4700000000000000001
second_actor=4700000000000000002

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
    # Forced chunks are saved with the world, so the second boot loads her too: a headless server has no player
    # whose view would. A `ship spawn` hull is no use here, because it is given back when the server stops; the
    # cascade hull on a fixture plate stays, exactly as torpedo-cascade-smoke.sh relies on.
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
    # Issue #31's multi-deck hull, as real blocks, with Helm, Engineering and Damage Control consoles on Deck 1.
    echo "voidcraftdev fixture cascade ${ship}"
    wait_for_line 'built the Issue #31 cascade hull|NOT_A_FRESH_PLATE|REGION_NOT_RESIDENT' 30 || true
    # Her consoles bind from their placed blocks, and the crew tick sees her ACTIVE.
    sleep 5
    echo "voidcraftdev inspect station ${ship}"
    sleep 1
    echo "voidcraftdev crew ${ship} enlist helm"
    sleep 2
    echo "voidcraftdev crew ${ship} order throttle 45"
    sleep 5
    echo "voidcraftdev inspect crew ${ship}"
    sleep 1
    echo "voidcraftdev inspect helm ${ship}"
    sleep 1
    echo "say MARKER-suspend"
    echo "voidcraftdev crew ${ship} suspend ${first_actor}"
    sleep 1
    echo "voidcraftdev crew ${ship} order throttle 70"
    sleep 5
    echo "voidcraftdev inspect crew ${ship}"
    sleep 1
    echo "voidcraftdev inspect helm ${ship}"
    sleep 1
    echo "stop"
}

drive_second_boot() {
    local ship="$1"
    wait_for_line 'For help, type' 300 || { echo "stop"; return 0; }
    # Long enough for Valkyrien Skies to load her and Voidcraft to promote her to ACTIVE.
    sleep 20
    echo "voidcraftdev ship list"
    sleep 2
    echo "voidcraftdev inspect crew ${ship}"
    sleep 1
    echo "voidcraftdev inspect helm ${ship}"
    sleep 1
    echo "voidcraftdev crew ${ship} enlist engineering"
    sleep 1
    echo "say MARKER-resume"
    echo "voidcraftdev crew ${ship} resume ${first_actor}"
    sleep 5
    echo "voidcraftdev inspect crew ${ship}"
    sleep 1
    echo "voidcraftdev inspect helm ${ship}"
    sleep 1
    echo "stop"
}

run_server() {
    ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true \
        -Dvoidcraft.bridgeDiagnostics=true 2>&1
}

echo "==> boot 1: spawn, order, suspend, order again" >&2
boot_log="${report_dir}/crew-work-smoke-boot1.log"
: > "${boot_log}"
set +e
drive_first_boot | run_server | tee "${boot_log}"
first_status="${PIPESTATUS[1]}"
set -e
cat "${boot_log}" >> "${log_file}"
ship="$(sed -n 's/^SHIP \([0-9]*\)$/\1/p' "${summary_file}" | tail -1)"

crew_file="${run_dir}/${level}/voidcraft/crew/ship-${ship:-none}.dat"
crew_file_present=0
[ -n "${ship}" ] && [ -s "${crew_file}" ] && crew_file_present=1
identities_file="${run_dir}/${level}/voidcraft/crew/identities.dat"
identities_present=0
[ -s "${identities_file}" ] && identities_present=1

second_status=1
if [ -n "${ship}" ]; then
    echo "==> boot 2: the same world" >&2
    boot_log="${report_dir}/crew-work-smoke-boot2.log"
    : > "${boot_log}"
    set +e
    drive_second_boot "${ship}" | run_server | tee "${boot_log}"
    second_status="${PIPESTATUS[1]}"
    set -e
fi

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

# The lines of one boot's log after its marker, or before it.
after() { sed -n "/$2/,\$p" "$1"; }
before() { sed -n "1,/$2/p" "$1"; }

boot1="${report_dir}/crew-work-smoke-boot1.log"
boot2="${report_dir}/crew-work-smoke-boot2.log"
{
    echo "# crew work framework live smoke"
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
require_in "${boot1}" "a bodyless Helm actor was enlisted" "enlisted actor ${first_actor} as \[helm\]"
require_in "${boot1}" "the order was posted to her board" "POSTED task#[0-9]+ \(dev:helm-throttle\)"
before "${boot1}" "MARKER-suspend" > "${report_dir}/crew-work-smoke-boot1-a.log"
after "${boot1}" "MARKER-suspend" > "${report_dir}/crew-work-smoke-boot1-b.log"
require_in "${report_dir}/crew-work-smoke-boot1-a.log" "the order was carried out and applied by the Helm's handler" \
    "ended task#[0-9]+ COMPLETED APPLIED: .*helm.set_throttle"
require_in "${report_dir}/crew-work-smoke-boot1-a.log" "the lever reads what the crew ordered" "helm nav: lever=45.0%"
require_in "${report_dir}/crew-work-smoke-boot1-b.log" "the actor was suspended" "suspended ${first_actor}"
require_in "${report_dir}/crew-work-smoke-boot1-b.log" "a suspended actor took nothing" \
    "task task#[0-9]+ OPEN .*src=dev:helm-throttle"
reject_in "${report_dir}/crew-work-smoke-boot1-b.log" "the lever did not move while the actor was suspended" \
    "helm nav: lever=70.0%"
test "${crew_file_present}" -eq 1 || fail "boot 1 wrote no crew file at ${crew_file}"
echo "ok   boot 1 wrote ${crew_file}" | tee -a "${summary_file}"
test "${identities_present}" -eq 1 || fail "boot 1 wrote no identity marks at ${identities_file}"
echo "ok   boot 1 wrote ${identities_file}" | tee -a "${summary_file}"

before "${boot2}" "MARKER-resume" > "${report_dir}/crew-work-smoke-boot2-a.log"
after "${boot2}" "MARKER-resume" > "${report_dir}/crew-work-smoke-boot2-b.log"
require_in "${report_dir}/crew-work-smoke-boot2-a.log" "she is ACTIVE again on the second boot" \
    "crew ship#${ship} ACTIVE"
require_in "${report_dir}/crew-work-smoke-boot2-a.log" "the actor came back from disk, still suspended" \
    "actor ${first_actor} SUSPENDED roles=helm"
require_in "${report_dir}/crew-work-smoke-boot2-a.log" "the order came back from disk, still open" \
    "task task#[0-9]+ OPEN .*src=dev:helm-throttle"
require_in "${report_dir}/crew-work-smoke-boot2-a.log" "the journal records it recovered" "RECOVERED RECOVERED"
reject_in "${report_dir}/crew-work-smoke-boot2-a.log" "the recovered order was not applied before the resume" \
    "helm nav: lever=70.0%"
require_in "${report_dir}/crew-work-smoke-boot2-a.log" "a restarted server does not reuse an actor key" \
    "enlisted actor ${second_actor} as \[engineering\]"
require_in "${report_dir}/crew-work-smoke-boot2-b.log" "the actor was resumed" "resumed ${first_actor}"
require_in "${report_dir}/crew-work-smoke-boot2-b.log" "the recovered order was carried out and applied" \
    "ended task#[0-9]+ COMPLETED APPLIED: .*helm.set_throttle"
require_in "${report_dir}/crew-work-smoke-boot2-b.log" "the lever reads the recovered order" "helm nav: lever=70.0%"

for boot in "${boot1}" "${boot2}"; do
    reject_in "${boot}" "no unexpected error escaped a dev command executor in $(basename "${boot}")" \
        "(unexpected error:|unexpected failure in a devcommand executor)"
    reject_in "${boot}" "no crew file was unreadable in $(basename "${boot}")" \
        "crew state .* could not be (read|listed)"
    reject_in "${boot}" "no crew persistence failure in $(basename "${boot}")" "crew persistence did not flush"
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

echo "PASS: a crew actor carried out a Helm order through the station pipeline, and its board survived a restart" \
    | tee -a "${summary_file}"
