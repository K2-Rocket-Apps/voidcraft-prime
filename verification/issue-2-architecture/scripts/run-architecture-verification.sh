#!/usr/bin/env bash
set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
project_dir="$(cd -- "${script_dir}/.." && pwd)"
label="${1:-linux-x86_64-jdk17}"
synthetic_files="${2:-5000}"

if [[ ! "${label}" =~ ^[A-Za-z0-9._-]+$ ]]; then
    echo "Evidence label must contain only letters, digits, dot, underscore, or dash." >&2
    exit 2
fi
if [[ ! "${synthetic_files}" =~ ^[0-9]+$ ]]; then
    echo "Synthetic file count must be a non-negative integer." >&2
    exit 2
fi

: "${JAVA_HOME:?Set JAVA_HOME to an installed JDK 17 before running this script.}"
if [[ ! -x "${JAVA_HOME}/bin/java" || ! -x "${JAVA_HOME}/bin/javac" ]]; then
    echo "JAVA_HOME does not contain executable java and javac binaries: ${JAVA_HOME}" >&2
    exit 2
fi
if [[ "$("${JAVA_HOME}/bin/javac" -version 2>&1)" != javac\ 17.* ]]; then
    echo "Issue #2 verification requires JDK 17 exactly, matching the ADR-0001 baseline." >&2
    exit 2
fi

scratch="$(mktemp -d -t voidcraft-issue2.XXXXXXXX)"
cleanup() {
    if [[ -d "${scratch}" && "$(basename -- "${scratch}")" == voidcraft-issue2.* ]]; then
        rm -rf -- "${scratch}"
    else
        echo "Refusing to remove unexpected scratch path: ${scratch}" >&2
    fi
}
trap cleanup EXIT

classes="${scratch}/classes"
synthetic="${scratch}/synthetic"
stage="${scratch}/evidence"
evidence_dir="${project_dir}/evidence/${label}"
mkdir -p -- "${classes}" "${stage}" "${evidence_dir}"

{
    echo "issue=CrazyMan28/voidcraft-prime#2"
    echo "evidence_label=${label}"
    echo "java_home=${JAVA_HOME}"
    "${JAVA_HOME}/bin/java" -version 2>&1
    "${JAVA_HOME}/bin/javac" -version 2>&1
    uname -a
    if [[ -r /etc/os-release ]]; then
        sed -n '1,24p' /etc/os-release
    fi
    lscpu | sed -n '1,22p'
    free -h
} > "${stage}/environment.txt"

# ---------------------------------------------------------------------------
# 1. Compile the harness. The JDK is the only dependency, so there is no
#    resolution step, no lockfile, and nothing to download.
# ---------------------------------------------------------------------------
mapfile -t sources < <(find "${project_dir}/tools/src" -name '*.java' | sort)
"${JAVA_HOME}/bin/javac" -Xlint:all -Werror -d "${classes}" "${sources[@]}" \
    2>&1 | tee "${stage}/compile.txt"

# ---------------------------------------------------------------------------
# 2. Dependency-rule prototype: the approved layout must be clean, and every
#    seeded violation in the negative tree must be detected exactly.
# ---------------------------------------------------------------------------
"${JAVA_HOME}/bin/java" -cp "${classes}" \
    dev.voidcraft.verification.issue2.boundary.BoundaryRuleCheck \
    --rules "${project_dir}/rules/module-rules.txt" \
    --root "${project_dir}/fixtures/compliant" \
    --label compliant \
    --report "${stage}/boundary-compliant.txt" \
    2>&1 | tee "${stage}/boundary-compliant-console.txt"

"${JAVA_HOME}/bin/java" -cp "${classes}" \
    dev.voidcraft.verification.issue2.boundary.BoundaryRuleCheck \
    --rules "${project_dir}/rules/module-rules.txt" \
    --root "${project_dir}/fixtures/violating" \
    --label violating \
    --expect "${project_dir}/fixtures/violating/expected-violations.txt" \
    --report "${stage}/boundary-violating.txt" \
    2>&1 | tee "${stage}/boundary-violating-console.txt"

# ---------------------------------------------------------------------------
# 3. Build-tool feasibility: measure the scan on a source tree larger than the
#    gameplay mod is expected to reach, so the rule can run on every build.
# ---------------------------------------------------------------------------
if [[ "${synthetic_files}" -gt 0 ]]; then
    "${JAVA_HOME}/bin/java" -cp "${classes}" \
        dev.voidcraft.verification.issue2.boundary.BoundaryRuleCheck \
        --generate "${synthetic}" --count "${synthetic_files}" > /dev/null
    {
        echo "# boundary-rule-check scan cost on ${synthetic_files} synthetic files"
        for run in 1 2 3; do
            "${JAVA_HOME}/bin/java" -cp "${classes}" \
                dev.voidcraft.verification.issue2.boundary.BoundaryRuleCheck \
                --rules "${project_dir}/rules/module-rules.txt" \
                --root "${synthetic}" \
                --label "synthetic-${synthetic_files}-run${run}" \
                | grep -E '^(label|sourceFiles|sourceLines|references|violations|elapsedMillis):'
        done
    } 2>&1 | tee "${stage}/boundary-scale.txt"
fi

# ---------------------------------------------------------------------------
# 4. Executable tick specification: scenario walkthroughs, race analyses, and
#    the adversarial pass.
# ---------------------------------------------------------------------------
"${JAVA_HOME}/bin/java" -cp "${classes}" \
    dev.voidcraft.verification.issue2.tick.Main \
    --traces "${stage}/traces" \
    2>&1 | tee "${stage}/tick-specification-console.txt"

# ---------------------------------------------------------------------------
# 5. Hash every verification input so the evidence names the sources it came
#    from rather than an unpinned working tree.
# ---------------------------------------------------------------------------
(
    cd -- "${project_dir}"
    # The independent review reports and their disposition are inputs to the
    # decision, not outputs of this run, so they are hashed alongside the
    # harness sources.
    find README.md rules fixtures scripts tools -type f | sort | xargs sha256sum
    find evidence -maxdepth 1 -type f -name '*.md' | sort | xargs sha256sum
) > "${stage}/verification-inputs.sha256"

rm -rf -- "${evidence_dir}/traces"
mkdir -p -- "${evidence_dir}/traces"
for report in "${stage}"/*; do
    [[ -f "${report}" ]] || continue
    install -m 0644 -- "${report}" "${evidence_dir}/$(basename -- "${report}")"
done
for trace in "${stage}/traces"/*; do
    [[ -f "${trace}" ]] || continue
    install -m 0644 -- "${trace}" "${evidence_dir}/traces/$(basename -- "${trace}")"
done

echo "Archived Issue #2 architecture verification under ${evidence_dir}"
