#!/usr/bin/env bash
# Run Issue #138 lint on a real dedicated-server ship, then remove its fixture
# and prove the broken hull reports a specific failure. Captures JSON samples.
set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"
report_dir="build/reports/runtime"
log_file="${report_dir}/shipyard-lint-smoke.log"
summary_file="${report_dir}/shipyard-lint-smoke.txt"
samples_file="${report_dir}/shipyard-lint-samples.jsonl"
run_dir="run"
mkdir -p "${report_dir}" "${run_dir}"
rm -rf "${run_dir}/voidcraft-lint-smoke" "${run_dir}/crash-reports"
printf 'eula=true\n' > "${run_dir}/eula.txt"
server_port="$(python3 - <<'PY'
import socket
with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    print(probe.getsockname()[1])
PY
)"
cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=voidcraft-lint-smoke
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

wait_for_line() {
    local pattern="$1" timeout_seconds="$2" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if grep -qE -- "${pattern}" "${log_file}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

drive_console() {
    wait_for_line 'For help, type' 300 || { echo stop; return 0; }
    echo 'voidcraftdev ship list'
    sleep 2
    echo 'voidcraftdev ship spawnfixture 8 -60 8'
    wait_for_line 'Voidcraft developer test ship assembled' 60 || true
    sleep 25
    echo 'voidcraftdev ship list'
    wait_for_line 'active ships: ship#[0-9]+' 60 || { echo stop; return 0; }
    local ship_id
    ship_id="$(grep -oE 'active ships: ship#[0-9]+' "${log_file}" | tail -1 | grep -oE '[0-9]+$')"
    echo "voidcraftdev fixture install ${ship_id}"
    sleep 12
    echo 'say LINT-CLEAN-BEGIN'
    echo "voidcraftdev lint ${ship_id}"
    sleep 4
    echo 'say LINT-CLEAN-END'
    echo 'say LINT-CLASS-BEGIN'
    echo "voidcraftdev lint ${ship_id} ship-patrol"
    sleep 4
    echo 'say LINT-CLASS-END'
    echo "voidcraftdev fixture remove ${ship_id}"
    sleep 4
    echo 'say LINT-BROKEN-BEGIN'
    echo "voidcraftdev lint ${ship_id}"
    sleep 4
    echo 'say LINT-BROKEN-END'
    echo stop
}

set +e
drive_console | ./gradlew runServer --no-daemon --console=plain \
    -Dvoidcraft.devCommands=true 2>&1 | tee "${log_file}"
gradle_status="${PIPESTATUS[1]}"
set -e
python3 - "${log_file}" "${summary_file}" "${samples_file}" "${gradle_status}" <<'PY'
import json
import re
import sys

log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
summary_path, samples_path, gradle_status = sys.argv[2], sys.argv[3], int(sys.argv[4])
assert gradle_status == 0, f"runServer exited {gradle_status}"
assert "Voidcraft developer commands are ENABLED" in log
assert "LINT-CLEAN-BEGIN" in log and "LINT-CLEAN-END" in log
assert "LINT-CLASS-BEGIN" in log and "LINT-CLASS-END" in log
assert "LINT-BROKEN-BEGIN" in log and "LINT-BROKEN-END" in log
reports = []
for line in log.splitlines():
    marker = "LINT_JSON "
    if marker in line:
        reports.append(json.loads(line.split(marker, 1)[1]))
assert len(reports) == 3, f"expected clean, class, broken JSON reports, got {len(reports)}"
clean, ship_class, broken = reports
assert all(report["schemaVersion"] == 1 for report in reports)
assert len({report["ship"] for report in reports}) == 1
assert not any(f["severity"] == "FAIL" for f in clean["findings"]), clean
assert clean["complete"] is False, "developer rig omits pitch and crew interior"
assert any(f["code"] == "class.blocks" and f["severity"] == "FAIL"
           for f in ship_class["findings"]), ship_class
assert any(f["code"] == "propulsion.absent" and f["severity"] == "FAIL"
           for f in broken["findings"]), broken
assert broken["complete"] is False, "removed fixture skips multiple subsystem checks"
# Clean lint is typically ~20–35 ms; CI runners have hit 51–59 ms under load.
# Keep a hard ceiling that still fails on order-of-magnitude regressions.
assert clean["elapsedNanos"] < 100_000_000, clean["elapsedNanos"]
with open(samples_path, "w", encoding="utf-8") as out:
    for report in reports:
        out.write(json.dumps(report, separators=(",", ":")) + "\n")
with open(summary_path, "w", encoding="utf-8") as out:
    out.write(f"PASS real dedicated server lint: ship={clean['ship']} "
              f"cleanFindings={len(clean['findings'])} "
              f"classFindings={len(ship_class['findings'])} "
              f"brokenFindings={len(broken['findings'])} "
              f"cleanElapsedNanos={clean['elapsedNanos']}\n")
print(open(summary_path, encoding="utf-8").read(), end="")
PY
