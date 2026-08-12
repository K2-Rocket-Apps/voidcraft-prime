#!/usr/bin/env bash
#
# Proves that every quality gate this issue installs actually fails when it
# should. A gate that has never been observed failing is an assumption, not a
# gate, so each experiment below seeds one specific defect and requires the
# corresponding command to exit non-zero for the right reason.
#
# Every experiment runs against a disposable copy of the working tree. The
# repository is never left dirty, which is why this is safe to run at any time.
#
# Usage: scripts/gate-failure-experiments.sh
# Exit:  0 only when every gate failed as expected (and the control case passed).

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

: "${JAVA_HOME:?set JAVA_HOME to a JDK 17 installation}"

report_dir="${repository_root}/build/reports/gates"
mkdir -p "${report_dir}"
summary="${report_dir}/gate-failure-experiments.txt"

{
    echo "# gate failure experiments"
    echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host: $(uname -srm)"
    echo "java: $("${JAVA_HOME}/bin/java" -version 2>&1 | head -1)"
    echo
} > "${summary}"

workspace="$(mktemp -d "${TMPDIR:-/tmp}/voidcraft-gate-XXXXXX")"
cleanup() {
    # Only ever removes the mktemp directory this script created.
    case "${workspace}" in
        /tmp/voidcraft-gate-*|"${TMPDIR:-/tmp}"/voidcraft-gate-*) rm -rf "${workspace}" ;;
        *) echo "refusing to remove unexpected path ${workspace}" >&2 ;;
    esac
}
trap cleanup EXIT

failures=0

record() {
    echo "$1" | tee -a "${summary}"
}

# Copies the current working tree (including uncommitted work) without build
# output, so each experiment starts from the same known state.
fresh_copy() {
    local destination="$1"
    rm -rf "${destination}"
    mkdir -p "${destination}"
    tar -C "${repository_root}" \
        --exclude=./.git \
        --exclude=./build \
        --exclude=./.gradle \
        --exclude=./run \
        --exclude=./verification/issue-2-architecture/build \
        --exclude=./verification/issue-5-vs-lifecycle/.gradle \
        --exclude=./verification/issue-5-vs-lifecycle/build \
        --exclude=./verification/issue-5-vs-lifecycle/conservative/build \
        --exclude=./verification/issue-5-vs-lifecycle/conservative/run \
        --exclude=./verification/issue-5-vs-lifecycle/candidate/build \
        --exclude=./verification/issue-5-vs-lifecycle/candidate/run \
        -cf - . | tar -C "${destination}" -xf -
}

# run_gate <name> <expectation: fail|pass> <copy-dir> <expected-text> <gradle args...>
run_gate() {
    local name="$1"; shift
    local expectation="$1"; shift
    local copy="$1"; shift
    local expected_text="$1"; shift

    local log="${report_dir}/${name}.log"
    set +e
    ( cd "${copy}" && JAVA_HOME="${JAVA_HOME}" ./gradlew "$@" --no-daemon --console=plain ) > "${log}" 2>&1
    local status=$?
    set -e

    if [ "${expectation}" = "fail" ]; then
        if [ "${status}" -eq 0 ]; then
            record "FAIL ${name}: gate exited 0 but the seeded defect should have failed it"
            failures=$((failures + 1))
            return
        fi
        if [ -n "${expected_text}" ] && ! grep -qF -- "${expected_text}" "${log}"; then
            record "FAIL ${name}: gate failed, but not for the seeded reason (${expected_text})"
            failures=$((failures + 1))
            return
        fi
        record "ok   ${name}: exited ${status} citing '${expected_text}'"
    else
        if [ "${status}" -ne 0 ]; then
            record "FAIL ${name}: expected the gate to pass but it exited ${status}"
            tail -25 "${log}" >&2
            failures=$((failures + 1))
            return
        fi
        record "ok   ${name}: passed as expected"
    fi
}

echo "==> 1/9 formatting gate"
copy="${workspace}/format"; fresh_copy "${copy}"
printf 'package dev.voidcraft.model;\n\nfinal class SeededDefect {   \n}\n' \
    > "${copy}/modules/voidcraft-model/src/main/java/dev/voidcraft/model/SeededDefect.java"
run_gate "format" fail "${copy}" "TRAILING_WHITESPACE" checkFormat

echo "==> 2/9 compiler lint gate (-Werror on an inward module)"
copy="${workspace}/lint"; fresh_copy "${copy}"
cat > "${copy}/modules/voidcraft-model/src/main/java/dev/voidcraft/model/SeededDefect.java" <<'JAVA'
package dev.voidcraft.model;

import java.util.ArrayList;
import java.util.List;

final class SeededDefect {
    @SuppressWarnings("unused")
    List<String> raw() {
        List rawType = new ArrayList();
        rawType.add("unchecked call warns under -Xlint:all");
        return rawType;
    }
}
JAVA
run_gate "lint" fail "${copy}" "warnings found and -Werror specified" :voidcraft-model:compileJava

echo "==> 3/9 unit test gate"
copy="${workspace}/unit"; fresh_copy "${copy}"
mkdir -p "${copy}/build-tools/src/test/java/dev/voidcraft/buildtools/seeded"
cat > "${copy}/build-tools/src/test/java/dev/voidcraft/buildtools/seeded/SeededFailureTest.java" <<'JAVA'
package dev.voidcraft.buildtools.seeded;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

final class SeededFailureTest {
    @Test
    void seededFailure() {
        assertEquals(1, 2, "seeded so the unit test gate can be observed failing");
    }
}
JAVA
run_gate "unit-test" fail "${copy}" "SeededFailureTest" :voidcraft-build-tools:test

echo "==> 4/9 architecture gate, source scan"
copy="${workspace}/arch-source"; fresh_copy "${copy}"
cat > "${copy}/modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/SeededDefect.java" <<'JAVA'
package dev.voidcraft.domain;

import net.minecraft.server.MinecraftServer;

final class SeededDefect {
    MinecraftServer held;
}
JAVA
run_gate "architecture-source" fail "${copy}" "MINECRAFT_OUTSIDE_PLATFORM" checkArchitectureSources

# ---------------------------------------------------------------------------
# The experiment that justifies the bytecode gate existing at all.
#
# ADR-0002 accepted the source scan while stating that it cannot see a type
# inferred through `var`, and made closing that gap an Issue #4 obligation. Here
# the composition root acquires a `net.minecraft.network` type — which ADR-0002
# forbids it by name — without any Voidcraft source file spelling that package.
# The source scan is therefore expected to PASS and the bytecode gate to FAIL.
# If the source scan ever starts failing this case, the pair below stops being
# evidence and this script says so.
# ---------------------------------------------------------------------------
echo "==> 5/9 architecture gate, bytecode-only leak"
copy="${workspace}/arch-bytecode"; fresh_copy "${copy}"

# Run the gate clean first, so it is genuinely UP-TO-DATE when the defect is
# seeded below. An earlier revision of the gate declared only the rules file as
# an input, so it reported UP-TO-DATE and passed after code changed underneath
# it. Establishing that state before seeding is what makes the failure below
# evidence that the gate re-runs on a code change rather than only on a clean
# build.
run_gate "architecture-bytecode-clean-baseline" pass "${copy}" "" checkArchitectureBytecode

mkdir -p "${copy}/modules/voidcraft-adapter-fabric/src/main/java/dev/voidcraft/adapter/fabric"
cat > "${copy}/modules/voidcraft-adapter-fabric/src/main/java/dev/voidcraft/adapter/fabric/SeededConnectionSource.java" <<'JAVA'
package dev.voidcraft.adapter.fabric;

/** The transport module may legitimately name a connection type. */
public final class SeededConnectionSource {
    private SeededConnectionSource() {
    }

    public static net.minecraft.network.Connection current() {
        return null;
    }
}
JAVA
cat > "${copy}/modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/SeededInferredTransport.java" <<'JAVA'
package dev.voidcraft.bootstrap;

import dev.voidcraft.adapter.fabric.SeededConnectionSource;

/**
 * No line here names net.minecraft.network, yet after compilation this class
 * holds one. This is the leak a source-level rule cannot see.
 */
public final class SeededInferredTransport {
    public boolean connected() {
        var connection = SeededConnectionSource.current();
        return connection != null;
    }
}
JAVA
run_gate "architecture-bytecode-source-scan-control" pass "${copy}" "" checkArchitectureSources
run_gate "architecture-bytecode-incremental" fail "${copy}" "TRANSPORT_IN_COMPOSITION_ROOT" \
    checkArchitectureBytecode

# ---------------------------------------------------------------------------
# Client-only packaging. ADR-0002 split the platform so a client-only type cannot
# be classloaded by a dedicated server, and Loom implements that by marking the
# client source set's classes in the jar manifest. Removing the client source
# would leave the check with nothing to assert, so the gate treats an empty
# expectation as the failure — which is what this experiment seeds.
# ---------------------------------------------------------------------------
echo "==> 6/9 client-only packaging gate"
copy="${workspace}/packaging"; fresh_copy "${copy}"
find "${copy}/modules/voidcraft-adapter-fabric-client" "${copy}/modules/voidcraft-client" \
    -name '*.java' -delete 2>/dev/null || true
run_gate "client-only-packaging" fail "${copy}" \
    "the client source set produced no classes" verifyClientOnlyPackaging

echo "==> 7/9 dependency verification gate"
copy="${workspace}/verification"; fresh_copy "${copy}"
python3 - "${copy}/gradle/verification-metadata.xml" <<'PY'
import re, sys

path = sys.argv[1]
with open(path, encoding="utf-8") as handle:
    text = handle.read()

# Corrupt exactly one recorded checksum, the way a substituted artifact would.
match = re.search(r'(<sha256 value=")([0-9a-f]{64})(")', text)
if not match:
    raise SystemExit("no sha256 entry found to corrupt")
corrupted = ("0" * 64) if match.group(2) != "0" * 64 else ("1" * 64)
text = text[:match.start(2)] + corrupted + text[match.end(2):]

with open(path, "w", encoding="utf-8") as handle:
    handle.write(text)
print(f"corrupted checksum for the first recorded artifact")
PY
run_gate "dependency-verification" fail "${copy}" "Dependency verification failed" build

# ---------------------------------------------------------------------------
# An unapproved version change, made the way a careless edit would make it.
#
# Two controls catch this and they catch it in that order: the strict lockfile
# refuses to let the resolved graph move, so the build still resolves 2.4.11, and
# `verifySelectedPins` then reports that the declared pin and the resolved
# version disagree. The second message is the one a reviewer can act on, which is
# why the gate asserts on it rather than on a lock-state error.
# ---------------------------------------------------------------------------
echo "==> 8/9 dependency pin gate"
copy="${workspace}/pins"; fresh_copy "${copy}"
sed -i 's/^vs_version=2\.4\.11$/vs_version=2.4.10/' "${copy}/gradle.properties"
grep -q '^vs_version=2.4.10$' "${copy}/gradle.properties" || {
    echo "failed to seed the pin change" >&2
    exit 1
}
run_gate "dependency-pins" fail "${copy}" "ADR-0001 dependency pins are not satisfied" build

# ---------------------------------------------------------------------------
# Committed runtime evidence that no longer shows what it claims.
#
# Issue #5's evidence is checked by the build rather than trusted because a
# script printed PASS once. Dropping the shutdown records from one run is the
# cheapest way to make that evidence dishonest: the run still looks complete,
# but nothing in it says the server ever stopped cleanly.
# ---------------------------------------------------------------------------
echo "==> 9/9 lifecycle evidence gate"
copy="${workspace}/lifecycle-evidence"; fresh_copy "${copy}"
evidence="${copy}/verification/issue-5-vs-lifecycle/evidence/conservative-krunch-classic-full/evidence-server.jsonl"
test -s "${evidence}" || {
    echo "the committed Issue #5 evidence is missing; nothing to seed" >&2
    exit 1
}
grep -v '"event":"server-stopped"' "${evidence}" > "${evidence}.seeded"
mv "${evidence}.seeded" "${evidence}"
if grep -q '"event":"server-stopped"' "${evidence}"; then
    echo "failed to seed the evidence defect" >&2
    exit 1
fi
run_gate "lifecycle-evidence" fail "${copy}" "NO_CLEAN_SHUTDOWN" checkLifecycleEvidence

echo
if [ "${failures}" -eq 0 ]; then
    record "PASS: every gate failed on its seeded defect, and the source-scan control passed."
    exit 0
fi
record "FAILED: ${failures} gate experiment(s) did not behave as required."
exit 1
