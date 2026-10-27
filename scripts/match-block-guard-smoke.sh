#!/usr/bin/env bash
#
# Issue #314's live check of the match block guard (ADR-0123 D5) on a real dedicated server.
#
# `/voidcraftdev match guardprobe` has a server-side Fabric FakePlayer, in Survival, try four changes through the
# engine's own entry points, so the real callbacks and mixins decide:
#
#   break  ServerPlayerGameMode.destroyBlock   (PlayerBlockBreakEvents.BEFORE)
#   place  ServerPlayerGameMode.useItemOn       (UseBlockCallback, then BlockItemPlaceMixin)
#   pour   BucketItem.emptyContents             (BucketItemEmptyMixin; a player's bucket and a dispenser both end here)
#   fire   ServerPlayerGameMode.useItemOn       (UseBlockCallback, flint and steel)
#
# at three kinds of place: a cell inside the fixed arena, a control cell 16 blocks beyond its edge, and the top block
# of every match ship.
#
# WHAT THIS RUN ESTABLISHES, with a PASS or FAIL line for each:
#
#   1. with no match, the arena cell and the control cell take all four changes (the guard costs nothing idle);
#   2. while a match is LIVE, all four are REFUSED in the arena and on both match ships, whoever the player is;
#   3. the control cell outside the arena still takes all four, so the refusals are the guard's and not the probe's;
#   4. after the match is aborted, its reset is verified clean and the arena cell takes all four again;
#   5. the server stops cleanly.
#
# WHAT IT DOES NOT ESTABLISH: a real client's dig or click packet (the M1 multi-client harness, #320, plays those),
# the action-bar line, or the explosion filter.
#
# Usage: scripts/match-block-guard-smoke.sh
# Exit:  0 only when every assertion holds.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
log_file="${report_dir}/match-block-guard-smoke.log"
summary_file="${report_dir}/match-block-guard-smoke.txt"
run_dir="run"
level="voidcraft-match-guard-smoke"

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
gamemode=survival
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

: > "${log_file}"
: > "${summary_file}"

wait_for_line() {
    local pattern="$1"
    local timeout_seconds="$2"
    local waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if grep -qE -- "${pattern}" "${log_file}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

probe() {
    local marker="$1"
    echo "say MARKER-${marker}"
    echo "voidcraftdev match guardprobe"
    sleep 3
    echo "say MARKER-${marker}-end"
    sleep 1
}

drive() {
    wait_for_line 'For help, type' 300 || { echo "stop"; return 0; }
    sleep 5
    probe idle-before
    echo "vcmatch start 1 120"
    if wait_for_line "match 1: COUNTDOWN -> LIVE" 360; then
        sleep 2
        probe live
    else
        echo "vcmatch status"
    fi
    echo "vcmatch abort"
    wait_for_line "match 1: RESETTING -> IDLE" 180 || true
    sleep 2
    probe idle-after
    echo "say MARKER-done"
    sleep 1
    echo "stop"
}

echo "==> one server, probes before, during and after a match" >&2
set +e
drive | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true 2>&1 | tee "${log_file}"
status="${PIPESTATUS[1]}"
set -e

set +e
python3 - "${log_file}" "${status}" > "${summary_file}" <<'PY'
import re
import sys

log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
server_status = int(sys.argv[2])
results = []
ATTEMPTS = ("break", "place", "pour", "fire")


def check(name, ok, detail=""):
    results.append(ok)
    print(("PASS " if ok else "FAIL ") + name + (": " + detail if detail else ""))


def section(marker):
    i = log.find(f"MARKER-{marker}")
    j = log.find(f"MARKER-{marker}-end", i + 1)
    return "" if i < 0 else log[i:] if j < 0 else log[i:j]


def outcomes(text):
    found = {}
    for label, attempt, verdict in re.findall(r"GUARDPROBE (\S+) (break|place|pour|fire|all) (REFUSED|CHANGED|SKIPPED)",
                                              text):
        found.setdefault(label, {})[attempt] = verdict
    return found


def expect(phase, found, label, verdict):
    got = found.get(label, {})
    check(f"{phase}: {label} answers {verdict} to break, place, pour and fire",
          all(got.get(a) == verdict for a in ATTEMPTS), ", ".join(f"{a}={got.get(a, 'none')}" for a in ATTEMPTS))


before = outcomes(section("idle-before"))
expect("no match", before, "arena", "CHANGED")
expect("no match", before, "control", "CHANGED")

check("match 1 went LIVE", "match 1: COUNTDOWN -> LIVE" in log)
live = outcomes(section("live"))
expect("live match", live, "arena", "REFUSED")
expect("live match", live, "control", "CHANGED")
ships = sorted(label for label in live if label.startswith("ship-"))
check("live match: both match ships were probed", len(ships) >= 2, ", ".join(ships) or "none")
for ship in ships:
    expect("live match", live, ship, "REFUSED")

check("match 1 reset to IDLE after the abort", "match 1: RESETTING -> IDLE" in log)
check("the reset verified the arena clean, the probe's own blocks included", "match 1: reset verified clean" in log)
after = outcomes(section("idle-after"))
expect("after the reset", after, "arena", "CHANGED")

check("no fault was caught", re.search(r"match \d+: [A-Z]+ threw", log) is None
      and "Exception in server tick loop" not in log)
check("the server stopped cleanly", server_status == 0, f"exit {server_status}")
print(f"{sum(results)}/{len(results)} passed")
sys.exit(0 if all(results) else 1)
PY
judged=$?
cat "${summary_file}"
exit "${judged}"
