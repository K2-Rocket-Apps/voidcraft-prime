#!/usr/bin/env bash
#
# Issues #313 and #324: the production match runtime on a dedicated server booted from the operator config.
#
# WHAT THIS RUN ESTABLISHES, with a PASS or FAIL line for each:
#
#   1. the developer suite is not there (`voidcraftdev` is an unknown command), and `vcadmin match status` answers IDLE;
#   2. `vcadmin match start`, typed at the server console, takes match 1 through STAGING -> COUNTDOWN -> LIVE on its
#      own: two Endeavours are built on a surveyed arena with nothing but the match runtime driving them;
#   3. the match ends by itself: nobody fights, so the 20 s time limit falls and it is a DRAW;
#   4. after its results period it resets by itself and returns to IDLE with nothing left: no reset problem, no
#      ship active in Voidcraft's directory, and `forceload query` lists exactly the chunks it listed before;
#   4a. every server tick while it stages is under 1,000 ms, except the tick each hull's plate is assembled by
#       Valkyrien Skies' own assembler, one engine call Voidcraft cannot split, which is reported as a NOTE line
#       (#473 owns it). The time is the composition root's whole-tick wall time, from the start of the tick to the
#       end of Voidcraft's end-of-tick work;
#   4b. every server tick from the start of its reset to the start of the next match, or for thirty seconds after
#       the second one, is under 1,000 ms too: that is when the deleted ships' chunks unload (#473);
#   5. a second match in the same server process does all of 2 to 4 again;
#   6. each structured health summary agrees with its persisted record; its worst LIVE tick is a NOTE line;
#   7. the server stops cleanly.
#
# WHAT IT DOES NOT ESTABLISH: a VICTORY or DEFEAT live (nobody fights on a headless server; both are proved in
# process by MatchRuntimeIntegrationTest), a participant's game mode or announcements (no client connects; also
# MatchRuntimeIntegrationTest), or abandonment (no participant is connected, so rule 6's 60 s would end it, which is
# why the time limit here is 20 s).
#
# Usage: scripts/match-loop-smoke.sh
# Exit:  0 only when every assertion holds.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
log_file="${report_dir}/match-loop-smoke.log"
summary_file="${report_dir}/match-loop-smoke.txt"
run_dir="run"
level="voidcraft-match-smoke"

mkdir -p "${report_dir}" "${run_dir}/config"
operator_config="${run_dir}/config/voidcraft-server.json"
config_backup="$(mktemp "${report_dir}/match-config.XXXXXX")"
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
  "match": {"shipsPerSide": 1, "timeLimitSeconds": 20, "countdownSeconds": 3, "resultsSeconds": 2}
}
JSON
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

run_match() {
    local number="$1"
    echo "say MARKER-match-${number}-start"
    echo "vcadmin match start"
    wait_for_line "match ${number}: STAGING -> COUNTDOWN" 300 || { echo "vcadmin match status"; return 1; }
    wait_for_line "match ${number}: COUNTDOWN -> LIVE" 60 || return 1
    echo "vcadmin match status"
    wait_for_line "match ${number}: LIVE -> ENDED" 120 || return 1
    wait_for_line "match ${number}: ENDED -> RESETTING" 120 || return 1
    wait_for_line "match ${number}: RESETTING -> IDLE" 60 || return 1
    sleep 2
    echo "say MARKER-match-${number}-idle"
    echo "vcadmin match status"
    sleep 1
    echo "forceload query"
    sleep 1
}

drive() {
    wait_for_line 'For help, type' 300 || { echo "stop"; return 0; }
    sleep 5
    echo "say MARKER-baseline"
    echo "voidcraftdev scenario list"
    sleep 1
    echo "vcadmin match status"
    sleep 1
    echo "forceload query"
    sleep 1
    run_match 1 || true
    run_match 2 || true
    # No match follows, so the ticks after this reset are measured for a set time, and the line comes at the end of it.
    wait_for_line "match 2 after its reset whole server tick" 120 || true
    echo "say MARKER-done"
    sleep 1
    echo "stop"
}

run_server() {
    # No -Dvoidcraft.devCommands: the match runtime must not need it.
    ./gradlew runServer --no-daemon --console=plain 2>&1
}

echo "==> one server, two matches, no developer flag" >&2
set +e
drive | run_server | tee "${log_file}"
status="${PIPESTATUS[1]}"
set -e

set +e
python3 - "${log_file}" "${status}" "${run_dir}/${level}/voidcraft/matches" > "${summary_file}" <<'PY'
import json
from pathlib import Path
import re
import sys

log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
server_status = int(sys.argv[2])
results = []


def check(name, ok, detail=""):
    results.append(ok)
    print(("PASS " if ok else "FAIL ") + name + (": " + detail if detail else ""))


def between(start, end):
    i = log.find(start)
    if i < 0:
        return ""
    j = log.find(end, i + len(start))
    return log[i:] if j < 0 else log[i:j]


baseline = between("MARKER-baseline", "MARKER-match-1-start")
check("the developer suite is not registered",
      re.search(r"Unknown or incomplete command|Incorrect argument for command", baseline) is not None
      and "scenarios (start one with" not in baseline)
check("vcadmin answers IDLE with developer commands disabled", "Match: IDLE" in baseline)
check("server used the operator config",
      re.search(r"Voidcraft server config: config=.*voidcraft-server\.json schema=1 .*devCommands=false", log)
      is not None)


def forceload_lines(section):
    return sorted(set(re.findall(r"(No force loaded chunks were found in [^\n]*|\d+ force loaded chunks? (?:was|were) "
                                 r"found in [^\n]*|A force loaded chunk was found in [^\n]*)", section)))


base_forced = forceload_lines(baseline)
check("forceload query answered at baseline", bool(base_forced), "; ".join(base_forced))

for number in (1, 2):
    for transition in ("IDLE -> STAGING", "STAGING -> COUNTDOWN", "COUNTDOWN -> LIVE", "LIVE -> ENDED",
                       "ENDED -> RESETTING", "RESETTING -> IDLE"):
        check(f"match {number}: {transition}", f"match {number}: {transition}" in log)
    check(f"match {number} ended by itself in a time-limit DRAW",
          re.search(rf"match {number} result: DRAW: the 20 s time limit fell with both sides in", log) is not None)
    section = between(f"MARKER-match-{number}-start", f"MARKER-match-{number}-idle")
    built = re.findall(r"\[FLEET BATTLE\] (Endeavour [AB]1) built: (\d+) blocks", section)
    check(f"match {number}: both Endeavours were built", len(set(b[0] for b in built)) == 2,
          ", ".join(f"{n} {c}" for n, c in built[-2:]))
    cost = re.search(rf"match {number} staging whole server tick: n=(\d+) max=[0-9.]+ms; without a plate"
                     rf" assembly max=([0-9.]+)ms ([^;\n]*); with one ([^\n]*)", log)
    check(f"match {number}: every staging tick Voidcraft schedules is under 1,000 ms", cost is not None
          and float(cost.group(2)) < 1000.0,
          f"{cost.group(1)} ticks, worst {cost.group(2)} ms {cost.group(3)}" if cost else "no staging cost line")
    if cost:
        # Reported, not asserted until #473: the Valkyrien Skies assembler is one engine call per hull (ADR-0122).
        print(f"NOTE match {number}: worst tick that entered a Valkyrien Skies plate assembly: {cost.group(4)}")
    # The second match has none after it, so its ticks are measured for long enough to hold the whole unload.
    fewest = 1 if number == 1 else 600
    unload = re.search(rf"match {number} after its reset whole server tick: n=(\d+) max=([0-9.]+)ms ([^\n]*)", log)
    check(f"match {number}: every tick after its reset is under 1,000 ms", unload is not None
          and int(unload.group(1)) >= fewest and float(unload.group(2)) < 1000.0,
          f"{unload.group(1)} ticks, worst {unload.group(2)} ms {unload.group(3)}" if unload
          else "no line for the ticks after the reset")
    idle = between(f"MARKER-match-{number}-idle", f"MARKER-match-{number + 1}-start" if number == 1 else "MARKER-done")
    check(f"match {number}: status is IDLE after the reset", f"Match: IDLE ({number} match(es)" in idle,
          idle.strip().splitlines()[1] if len(idle.strip().splitlines()) > 1 else "")
    check(f"match {number}: no ship is active after the reset", "Active ships: 0" in idle)
    check(f"match {number}: the reset reported no problem",
          f"match {number}: reset left" not in log and "Last reset left" not in idle)
    after = forceload_lines(idle)
    check(f"match {number}: forceload query lists what it listed before", after == base_forced,
          "; ".join(after))

summaries = [json.loads(line) for line in re.findall(r"match_health (\{[^\n]+\})", log)]
records = [json.loads(path.read_text(encoding="utf-8")) for path in Path(sys.argv[3]).glob("*.json")]
by_id = {record["matchId"]: record for record in records}
check("two unique matches produced one health summary and one record each",
      len(summaries) == len(records) == len(by_id) == 2 and len({row["matchId"] for row in summaries}) == 2)
for number, row in enumerate(summaries, 1):
    match_id = row["matchId"]
    ticks = row["ticks"]
    # Reported, not asserted: a match that starts while the last one's ships are still let go of shows it here (#473).
    print(f"NOTE match {number}: worst LIVE tick of {ticks['samples']}: {ticks['maxNanos'] / 1e6:.3f} ms,"
          f" p99 {ticks['p99Nanos'] / 1e6:.3f} ms")
    check(f"{match_id}: health and timing values match the archive",
          match_id in by_id and all(by_id[match_id][field] == row[field] for field in row))
    check(f"{match_id}: LIVE ticks were measured and the reset was clean",
          row["ticks"]["samples"] > 0 and row["health"]["leftoversFound"] == 0)
    check(f"{match_id}: all six transitions were structured",
          len(re.findall(r"event=match_state matchId=" + re.escape(match_id) + r" ", log)) == 6)

check("no step failed and no fault was caught",
      "FAILED in" not in log and re.search(r"match \d+: [A-Z]+ threw", log) is None)
check("the server stopped cleanly", server_status == 0 and "Exception in server tick loop" not in log,
      f"exit {server_status}")
print(f"{sum(results)}/{len(results)} passed")
sys.exit(0 if all(results) else 1)
PY
judged=$?
cat "${summary_file}"
exit "${judged}"
