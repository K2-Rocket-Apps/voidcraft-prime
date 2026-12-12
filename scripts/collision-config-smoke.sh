#!/usr/bin/env bash
#
# Issue #660's dedicated-server boot check for the collision configuration. It boots the real headless server (through
# scripts/dedicated-server-smoke.sh, so every clean-boot assertion there also holds) five times, each with a different
# config/voidcraft-collision.properties, and asserts from the log that the boot line says what collisions do and why:
#
#   missing   no file                                   -> defaults: every implemented gate on, calibration v1 (D-18)
#   corrupt   binary junk                               -> file refused, collisions off, no crash
#   newer     version=2                                 -> file refused as written by a newer build
#   premature gate.shieldOnShield=true                  -> refused by name: its behaviour is not in this build
#   killed    a valid-looking calibration + -Dvoidcraft.collision=off in the JVM options -> kill switch
#
# Usage: scripts/collision-config-smoke.sh [case ...]     (default: all five)
# Exit:  0 only when every case boots cleanly and logs the expected line.
#
# It shares Gradle's build outputs and the run/ directory: run nothing else under Gradle meanwhile.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

run_dir="run"
config_file="${run_dir}/config/voidcraft-collision.properties"
log_file="build/reports/runtime/dedicated-server-smoke.log"
summary="build/reports/runtime/collision-config-smoke.txt"
mkdir -p "${run_dir}/config" "build/reports/runtime"

backup="$(mktemp "build/reports/runtime/collision-config.XXXXXX")"
had_file=false
if [ -e "${config_file}" ]; then
    cp -p -- "${config_file}" "${backup}"
    had_file=true
fi
restore() {
    if "${had_file}"; then mv -f -- "${backup}" "${config_file}"; else rm -f -- "${config_file}" "${backup}"; fi
}
trap restore EXIT

: > "${summary}"
failures=0

check() {
    local name="$1" pattern="$2" extra_option="${3:-}"
    echo "==> case ${name}"
    local status=0
    JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} ${extra_option}" bash scripts/dedicated-server-smoke.sh \
        > "build/reports/runtime/collision-config-${name}.out" 2>&1 || status=$?
    if [ "${status}" -ne 0 ]; then
        echo "FAIL ${name}: the server did not boot and stop cleanly (exit ${status})" | tee -a "${summary}"
        tail -20 "build/reports/runtime/collision-config-${name}.out" >&2
        failures=$((failures + 1))
        return
    fi
    cp "${log_file}" "build/reports/runtime/collision-config-${name}.log"
    if grep -qE -- "Collisions: OFF; gates on: none; .*${pattern}" "${log_file}"; then
        echo "ok   ${name}: $(grep -hE 'Collisions: ' "${log_file}" | head -1 | sed 's/^.*Collisions: /Collisions: /')" \
            | tee -a "${summary}"
    else
        echo "FAIL ${name}: expected a boot line matching ${pattern}" | tee -a "${summary}"
        grep -hE 'Collisions:|voidcraft/collision' "${log_file}" >&2 || true
        failures=$((failures + 1))
    fi
}

selected=("$@")
if [ "${#selected[@]}" -eq 0 ]; then selected=(missing corrupt newer premature killed); fi

for name in "${selected[@]}"; do
    rm -f "${config_file}"
    case "${name}" in
        missing)
            check missing "Collisions: ON; gates on: crewEffects, kineticShields, scrapeDamage, shipShipDamage, shipTerrainDamage, structuralShock; calibration v1; no voidcraft-collision.properties, defaults" ;;
        corrupt)
            printf '\xff\xfe\x00\x01gate.shipTerrainDamage = \\u12\n' > "${config_file}"
            check corrupt "voidcraft-collision.properties (was refused|could not be read), collisions are off" ;;
        newer)
            printf 'version=2\n' > "${config_file}"
            check newer "was refused, collisions are off: collision config version '2' is not 1; it was written by a newer build" ;;
        premature)
            printf 'gate.shieldOnShield=true\n' > "${config_file}"
            check premature "gate shieldOnShield cannot be turned on: its behaviour \\(C6 #673\\) is not in this build" ;;
        killed)
            printf 'calibration.version=1\ncalibration.eu_per_rate=1\ncalibration.joules_per_rate=1000\n' > "${config_file}"
            check killed "-Dvoidcraft.collision=off" "-Dvoidcraft.collision=off" ;;
        *) echo "unknown case ${name}" >&2; exit 2 ;;
    esac
done

if [ "${failures}" -ne 0 ]; then
    echo "FAIL: ${failures} case(s) failed" | tee -a "${summary}" >&2
    exit 1
fi
echo "PASS: every collision-config boot case logged the expected line and shut down cleanly" | tee -a "${summary}"
