#!/usr/bin/env bash
#
# Runs the whole Issue #5 approved matrix and collects the committed evidence.
#
# Cells:
#   conservative + KRUNCH_CLASSIC, full profile (two clients, every phase)
#   candidate    + KRUNCH_CLASSIC, full profile
#   {conservative, candidate} x {KRUNCH_PHYSX, KRUNCH_JOLT}, backend profile
#   the negative native and backend experiments
#
# KRUNCH_CLASSIC has no separate backend-profile cell because the full-profile
# run on that backend is a superset of it. Running it twice would add an hour
# and no evidence.
#
# A cell that fails is not an error in this script: "this backend does not work
# on this target" is one of the answers Issue #5 exists to produce. Failed cells
# are collected under `evidence/unsupported/` — deliberately outside the
# directory the root build's checker judges, because a run that did not finish
# must not be presented as a run that passed — and named in `evidence/matrix.txt`.
#
# Usage: scripts/run-issue5-matrix.sh
# Exit:  0 when every cell ran and the collected evidence passes the checker.

set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
harness_dir="$(cd -- "${script_dir}/.." && pwd)"
repository_root="$(cd -- "${harness_dir}/../.." && pwd)"

: "${JAVA_HOME:?Set JAVA_HOME to an installed JDK 17 before running this script.}"

stage_root="${harness_dir}/build/evidence"
evidence_root="${harness_dir}/evidence"
matrix_report="${evidence_root}/matrix.txt"

rm -rf -- "${stage_root}"
mkdir -p -- "${stage_root}" "${evidence_root}"
# Clear previous runs without touching the two files here that are not matrix
# output: the hand-written README, and the gate-failure transcript, which comes
# from `scripts/gate-failure-experiments.sh` and would otherwise be deleted by a
# re-run that has nothing to do with it.
find "${evidence_root}" -mindepth 1 -maxdepth 1 \
    ! -name "README.md" ! -name "gate-failure-experiments.txt" -exec rm -rf {} +
mkdir -p -- "${evidence_root}/unsupported"

log() {
    printf '[%s] %s\n' "$(date -u +%H:%M:%S)" "$*"
}

{
    echo "# Issue #5 runtime matrix"
    echo "startedAt=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host=$(uname -srm)"
    echo
    echo "| matrix | backend | profile | outcome |"
    echo "|---|---|---|---|"
} > "${matrix_report}"

# Copies the artefacts worth keeping and leaves behind the per-run Gradle
# project caches, which are large and say nothing.
collect() {
    local label="$1"
    local destination="$2"
    mkdir -p "${destination}"
    # `-size +0` drops the placeholder logs a one-client profile leaves for the
    # client it never started; an empty file in the evidence would look like a
    # client that produced nothing rather than one that never ran.
    find "${stage_root}/${label}" -maxdepth 1 -type f -size +0 \
        \( -name "*.jsonl" -o -name "*.txt" -o -name "*.log" -o -name "*.gz" \) \
        -exec cp {} "${destination}/" \;
    if [ -d "${stage_root}/${label}/crash-reports" ]; then
        cp -r "${stage_root}/${label}/crash-reports" "${destination}/"
    fi
}

run_cell() {
    local matrix="$1"
    local backend="$2"
    local profile="$3"
    local label="${matrix}-$(echo "${backend}" | tr 'A-Z_' 'a-z-')-${profile}"

    log "cell ${label}"
    local status=0
    bash "${script_dir}/run-vs-lifecycle-smoke.sh" \
        --matrix "${matrix}" --backend "${backend}" --profile "${profile}" --label "${label}" \
        || status=$?

    if [ "${status}" -eq 0 ]; then
        collect "${label}" "${evidence_root}/${label}"
        echo "| ${matrix} | ${backend} | ${profile} | completed |" >> "${matrix_report}"
    else
        collect "${label}" "${evidence_root}/unsupported/${label}"
        echo "| ${matrix} | ${backend} | ${profile} | FAILED (exit ${status}) |" >> "${matrix_report}"
        log "cell ${label} did not complete; its evidence is under evidence/unsupported/"
    fi
}

run_cell conservative KRUNCH_CLASSIC full
run_cell candidate KRUNCH_CLASSIC full
for matrix in conservative candidate; do
    for backend in KRUNCH_PHYSX KRUNCH_JOLT; do
        run_cell "${matrix}" "${backend}" backend
    done
done

log "negative native and backend experiments"
native_status=0
bash "${script_dir}/run-native-failure-experiments.sh" --matrix conservative || native_status=$?
mkdir -p "${evidence_root}/unsupported/native-failures"
if [ -d "${stage_root}/native-failures" ]; then
    cp -r "${stage_root}/native-failures/." "${evidence_root}/unsupported/native-failures/"
    rm -rf "${evidence_root}/unsupported/native-failures/gradle-cache" \
           "${evidence_root}/unsupported/native-failures/readonly"
    # The extracted Krunch libraries are 14 MiB each and are reproducible from
    # the pinned Valkyrien Skies jar. Their SHA-256 values are in summary.txt,
    # which is the part that is actually evidence.
    find "${evidence_root}/unsupported/native-failures" \
        \( -name "*.so" -o -name "*.class" \) -type f -delete
else
    log "the negative experiments produced no evidence directory at all"
fi
echo "| conservative | negative experiments | n/a | exit ${native_status} |" >> "${matrix_report}"

{
    echo
    echo "finishedAt=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
} >> "${matrix_report}"

# CI's `git diff --check` rejects trailing whitespace, a tab after a space, and a
# blank line at end of file, and third-party output carries all three. Normalised
# here as well as in the scenario driver, because the negative experiments write
# through a different path.
find "${evidence_root}" -type f \( -name "*.txt" -o -name "*.log" \) \
    -exec sed -i 's/\t/    /g; s/[[:space:]]*$//' {} +
find "${evidence_root}" -type f \( -name "*.txt" -o -name "*.log" \) \
    -exec sed -i -e ':a' -e '/^$/{$d;N;ba' -e '}' {} +

log "re-judging the collected evidence with the root build's checker"
( cd "${repository_root}" && ./gradlew checkLifecycleEvidence --console=plain )

log "PASS: matrix complete; evidence in ${evidence_root}"
