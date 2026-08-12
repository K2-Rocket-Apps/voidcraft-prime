#!/usr/bin/env bash
set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
project_dir="$(cd -- "${script_dir}/.." && pwd)"
label="${1:-linux-x86_64-jdk17}"

if [[ ! "${label}" =~ ^[A-Za-z0-9._-]+$ ]]; then
    echo "Evidence label must contain only letters, digits, dot, underscore, or dash." >&2
    exit 2
fi

: "${JAVA_HOME:?Set JAVA_HOME to an installed JDK 17 before running this script.}"
if [[ ! -x "${JAVA_HOME}/bin/java" || ! -x "${JAVA_HOME}/bin/javac" ]]; then
    echo "JAVA_HOME does not contain executable java and javac binaries: ${JAVA_HOME}" >&2
    exit 2
fi
if [[ "$("${JAVA_HOME}/bin/javac" -version 2>&1)" != javac\ 17.* ]]; then
    echo "Issue #3 verification requires JDK 17 exactly, matching the ADR-0001 baseline." >&2
    exit 2
fi

scratch="$(mktemp -d -t voidcraft-issue3.XXXXXXXX)"
cleanup() {
    if [[ -d "${scratch}" && "$(basename -- "${scratch}")" == voidcraft-issue3.* ]]; then
        rm -rf -- "${scratch}"
    else
        echo "Refusing to remove unexpected scratch path: ${scratch}" >&2
    fi
}
trap cleanup EXIT

classes="${scratch}/classes"
stage="${scratch}/evidence"
evidence_dir="${project_dir}/evidence/${label}"
mkdir -p -- "${classes}" "${stage}" "${evidence_dir}"

{
    echo "issue=CrazyMan28/voidcraft-prime#3"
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
    echo "# This host is harness-host-a in spec/voidcraft-budgets.txt. It declares"
    echo "# absolute-budgets=no: it may not be used to assert that a tier budget"
    echo "# was met. Only ref-server may, and no run on it exists yet."
} > "${stage}/environment.txt"

# ---------------------------------------------------------------------------
# 1. Compile. The JDK is the only dependency: nothing is downloaded, nothing is
#    resolved, and ADR-0001's locked dependency graph is untouched.
# ---------------------------------------------------------------------------
mapfile -t sources < <(find "${project_dir}/tools/src" -name '*.java' | sort)
"${JAVA_HOME}/bin/javac" -Xlint:all -Werror -d "${classes}" "${sources[@]}" \
    2>&1 | tee "${stage}/compile.txt"

# ---------------------------------------------------------------------------
# 2. The budget specification must report zero findings, every negative fixture
#    must produce exactly the rule codes it declares, and every declared rule
#    code must be fired by at least one fixture.
# ---------------------------------------------------------------------------
"${JAVA_HOME}/bin/java" -cp "${classes}" \
    dev.voidcraft.verification.issue3.spec.SpecCheck \
    --spec "${project_dir}/spec/voidcraft-budgets.txt" \
    --mutations "${project_dir}/spec/negative/mutations.txt" \
    --report "${stage}/spec-check.txt" \
    2>&1 | tee "${stage}/spec-check-console.txt"

# ---------------------------------------------------------------------------
# 3. Fixtures, the measurement instrument, backpressure models, the report
#    schema, and the regression gate.
# ---------------------------------------------------------------------------
"${JAVA_HOME}/bin/java" -cp "${classes}" \
    dev.voidcraft.verification.issue3.Main \
    --spec "${project_dir}/spec/voidcraft-budgets.txt" \
    --mutations "${project_dir}/spec/negative/mutations.txt" \
    --traces "${stage}/traces" \
    --fixtures "${stage}/fixtures" \
    --document "${project_dir}/../../docs/decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md" \
    --document "${project_dir}/../../docs/PERFORMANCE_TARGETS.md" \
    2>&1 | tee "${stage}/scenario-console.txt"

# ---------------------------------------------------------------------------
# 4. Hash every verification input so the evidence names the sources it came
#    from rather than an unpinned working tree.
# ---------------------------------------------------------------------------
(
    cd -- "${project_dir}"
    find README.md spec scripts tools -type f | sort | xargs sha256sum
    if compgen -G 'evidence/*.md' > /dev/null; then
        find evidence -maxdepth 1 -type f -name '*.md' | sort | xargs sha256sum
    fi
    # The two documents are inputs to this run, not commentary on it: the
    # doc-consistency scenario reads their tables and fails on a mismatch, so a
    # manifest that omitted them would not name everything the result depends on.
    (
        cd -- "${project_dir}/../.."
        sha256sum docs/decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md \
            docs/PERFORMANCE_TARGETS.md
    )
) > "${stage}/verification-inputs.sha256"

rm -rf -- "${evidence_dir}/traces" "${evidence_dir}/fixtures"
mkdir -p -- "${evidence_dir}/traces" "${evidence_dir}/fixtures"
for report in "${stage}"/*; do
    [[ -f "${report}" ]] || continue
    install -m 0644 -- "${report}" "${evidence_dir}/$(basename -- "${report}")"
done
for trace in "${stage}/traces"/*; do
    [[ -f "${trace}" ]] || continue
    install -m 0644 -- "${trace}" "${evidence_dir}/traces/$(basename -- "${trace}")"
done
for fixture in "${stage}/fixtures"/*; do
    [[ -f "${fixture}" ]] || continue
    install -m 0644 -- "${fixture}" "${evidence_dir}/fixtures/$(basename -- "${fixture}")"
done

echo "Archived Issue #3 scale and budget verification under ${evidence_dir}"
