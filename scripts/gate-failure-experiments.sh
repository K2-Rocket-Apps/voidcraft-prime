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

# Issue #659 can be exercised alone without rerunning the unrelated twenty baseline mutations.
if [ "${1:-}" = "--collision-only" ]; then
    exec "$(dirname "${BASH_SOURCE[0]}")/collision-range-gate-experiment.sh"
fi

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

# Collision judge unit negatives run on every gate experiment; the source mutation needs a live server.
if python3 scripts/test_collision_range_judge.py > "${report_dir}/collision-judge.log" 2>&1; then
    echo 'ok   collision judge: missing, changing, wrong-speed and overflow evidence refused' >> "${summary}"
else
    echo 'FAIL collision judge negatives' >> "${summary}"
    failures=$((failures + 1))
fi
if [ "${VOIDCRAFT_LIVE_GATE_EXPERIMENTS:-0}" = 1 ]; then
    if scripts/collision-range-gate-experiment.sh > "${report_dir}/collision-live-seed.log" 2>&1; then
        echo 'ok   collision live seed: halved launch rejected' >> "${summary}"
    else
        echo 'FAIL collision live seed' >> "${summary}"
        failures=$((failures + 1))
    fi
fi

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
        --exclude=./verification/issue-11-force-backends/.gradle \
        --exclude=./verification/issue-11-force-backends/build \
        --exclude=./verification/issue-11-force-backends/run \
        --exclude=./verification/issue-25-weapon-combat/.gradle \
        --exclude=./verification/issue-25-weapon-combat/build \
        --exclude=./verification/issue-25-weapon-combat/run \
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

echo "==> 1/20 formatting gate"
copy="${workspace}/format"; fresh_copy "${copy}"
printf 'package dev.voidcraft.model;\n\nfinal class SeededDefect {   \n}\n' \
    > "${copy}/modules/voidcraft-model/src/main/java/dev/voidcraft/model/SeededDefect.java"
run_gate "format" fail "${copy}" "TRAILING_WHITESPACE" checkFormat

echo "==> 2/20 compiler lint gate (-Werror on an inward module)"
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

echo "==> 3/20 unit test gate"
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

echo "==> 4/20 architecture gate, source scan"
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
echo "==> 5/20 architecture gate, bytecode-only leak"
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
# Issue #6's dependency-direction feasibility experiments.
#
# The Ship API exists so that a gameplay system can reach a ship without
# reaching Valkyrien Skies. Three independent controls have to hold for that to
# be true rather than merely intended, and each is seeded here against the real
# module tree instead of against a fixture directory:
#
#   6  a domain port that names a Valkyrien Skies package at all;
#   7  an adapter that names one legitimately but hands it to a caller, which is
#      the leak a package-only rule cannot see;
#   8  an inward module reaching an adapter module, which the compiler refuses
#      before any checker runs because the approved edge does not exist.
#
# Experiment 8 is the strongest of the three and the reason ADR-0002 made the
# eight inward modules ordinary Java subprojects: their dependency rule is their
# compile classpath, so the boundary holds even if every checker is deleted.
# ---------------------------------------------------------------------------
echo "==> 6/20 Ship API: a domain port naming a Valkyrien Skies package"
copy="${workspace}/shipapi-vs-in-domain"; fresh_copy "${copy}"
cat > "${copy}/modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/ship/SeededLeakingPort.java" <<'JAVA'
package dev.voidcraft.domain.ship;

import org.valkyrienskies.core.api.ships.ServerShip;

/** A Ship API port handing a caller the engine object the API exists to hide. */
public interface SeededLeakingPort {
    ServerShip rawShip();
}
JAVA
run_gate "shipapi-vs-in-domain" fail "${copy}" "VS_OUTSIDE_ADAPTER" checkArchitectureSources

echo "==> 7/20 Ship API: an adapter returning a raw Valkyrien Skies object"
copy="${workspace}/shipapi-vs-signature"; fresh_copy "${copy}"
mkdir -p "${copy}/modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs"
cat > "${copy}/modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/SeededRawShipAccess.java" <<'JAVA'
package dev.voidcraft.adapter.vs;

import org.valkyrienskies.core.api.ships.ServerShip;

/**
 * The adapter may name a Valkyrien Skies type. It may not hand one to a caller:
 * that moves engine operations outside the adapter without any other module
 * ever naming a Valkyrien Skies package.
 */
public final class SeededRawShipAccess {
    public ServerShip rawShip() {
        return null;
    }
}
JAVA
run_gate "shipapi-vs-public-signature" fail "${copy}" "VS_IN_PUBLIC_SIGNATURE" checkArchitectureSources

echo "==> 8/20 Ship API: the compiler refuses an inward module reaching an adapter"
copy="${workspace}/shipapi-module-edge"; fresh_copy "${copy}"
cat > "${copy}/modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/ship/SeededAdapterReach.java" <<'JAVA'
package dev.voidcraft.domain.ship;

import dev.voidcraft.adapter.vs.SeededVsAdapter;

/** voidcraft-domain has no approved edge to any adapter module. */
final class SeededAdapterReach {
    SeededVsAdapter held;
}
JAVA
run_gate "shipapi-inward-module-edge" fail "${copy}" "package dev.voidcraft.adapter.vs does not exist" \
    :voidcraft-domain:compileJava

# ---------------------------------------------------------------------------
# Issue #7's adapters. Acceptance criterion 4 requires the architecture test to
# fail on a deliberate forbidden Valkyrien Skies import outside the allowlist,
# and the two directions that matter are different rules: an inward module
# naming the engine at all, and an approved adapter reaching past the public
# surface into an implementation package.
# ---------------------------------------------------------------------------
echo "==> 9/20 Ship API: the fake adapter importing Valkyrien Skies"
copy="${workspace}/adapter-fake-vs-import"; fresh_copy "${copy}"
cat > "${copy}/modules/voidcraft-adapter-fake/src/main/java/dev/voidcraft/adapter/fake/SeededEngineLeak.java" <<'JAVA'
package dev.voidcraft.adapter.fake;

import org.valkyrienskies.core.api.ships.ServerShip;

/**
 * voidcraft-adapter-fake is an inward module. Its whole value is that a subsystem
 * tested against it cannot have been tested against Valkyrien Skies by accident.
 */
final class SeededEngineLeak {
    ServerShip held;
}
JAVA
run_gate "adapter-fake-vs-import" fail "${copy}" "VS_OUTSIDE_ADAPTER" checkArchitectureSources

echo "==> 10/20 Ship API: the VS adapter reaching a Valkyrien Skies implementation package"
copy="${workspace}/adapter-vs-internal"; fresh_copy "${copy}"
cat > "${copy}/modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/SeededInternalReach.java" <<'JAVA'
package dev.voidcraft.adapter.vs;

/**
 * ADR-0001 prohibits the engine's implementation packages everywhere, including
 * inside the adapters that are allowed to name its public API. The reference is
 * written as a fully qualified name so the experiment also exercises the scan
 * path that has no import to read.
 */
final class SeededInternalReach {
    Object held = org.valkyrienskies.mod.common.ValkyrienSkiesMod.class;
}
JAVA
run_gate "adapter-vs-internal-package" fail "${copy}" "VS_IMPLEMENTATION_PACKAGE" checkArchitectureSources


# ---------------------------------------------------------------------------
# Client-only packaging. ADR-0002 split the platform so a client-only type cannot
# be classloaded by a dedicated server, and Loom implements that by marking the
# client source set's classes in the jar manifest. Removing the client source
# would leave the check with nothing to assert, so the gate treats an empty
# expectation as the failure — which is what this experiment seeds.
#
# Issue #142: seeding that by deleting every .java file under the client
# modules used to break this experiment for the wrong reason. `verifyClientOnlyPackaging`
# depends on the root project's `remapJar`, and Fabric Loom's `remapJar` always
# recompiles the whole project's `test` source set (it remaps mixin refmaps
# project-wide, not just for the sourceSets registered with the mod) even
# though `verifyClientOnlyPackaging` itself never reads test output.
# `voidcraft-bootstrap`'s tests (added by Issue #31, e.g. CascadeClients.java)
# legitimately import client-only types, so deleting the client sources made
# `voidcraft-bootstrap`'s test compilation fail before `verifyClientOnlyPackaging`
# ever ran — a real compile error, but not the seeded one.
#
# Rather than delete real sources voidcraft-bootstrap's tests legitimately
# compile against, this seeds the defect at the exact point the gate reads it:
# it overrides `clientClassDirs`/`clientResourcesDir` in the disposable copy's
# runtime-checks.gradle to an empty file collection, the same effective input
# the gate would see if the client source set truly produced nothing. Every
# other module (including voidcraft-bootstrap's tests) still compiles for
# real, so this exercises the gate's actual "empty expectation" branch instead
# of an unrelated compile failure.
# ---------------------------------------------------------------------------
echo "==> 11/20 client-only packaging gate"
copy="${workspace}/packaging"; fresh_copy "${copy}"
python3 - "${copy}/gradle/runtime-checks.gradle" <<'PY'
import sys

path = sys.argv[1]
with open(path, encoding="utf-8") as handle:
    text = handle.read()

original = (
    "    def clientClassDirs = sourceSets.client.output.classesDirs\n"
    "    def clientResourcesDir = sourceSets.client.output.resourcesDir\n"
)
if original not in text:
    raise SystemExit("expected clientClassDirs/clientResourcesDir declaration not found")

seeded = (
    "    def clientClassDirs = project.files()\n"
    "    def clientResourcesDir = null\n"
)
text = text.replace(original, seeded)

with open(path, "w", encoding="utf-8") as handle:
    handle.write(text)
PY
run_gate "client-only-packaging" fail "${copy}" \
    "the client source set produced no classes" verifyClientOnlyPackaging

echo "==> 12/20 dependency verification gate"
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
echo "==> 13/20 dependency pin gate"
copy="${workspace}/pins"; fresh_copy "${copy}"
sed -i 's/^vs_version=2\.4\.11$/vs_version=2.4.10/' "${copy}/gradle.properties"
grep -q '^vs_version=2.4.10$' "${copy}/gradle.properties" || {
    echo "failed to seed the pin change" >&2
    exit 1
}
run_gate "dependency-pins" fail "${copy}" "ADR-0001 dependency pins are not satisfied" build

copy="${workspace}/metadata-pins"; fresh_copy "${copy}"
python3 - "${copy}/modules/voidcraft-bootstrap/src/main/resources/fabric.mod.json" <<'PY'
import json
import sys
from pathlib import Path
path = Path(sys.argv[1])
data = json.loads(path.read_text(encoding="utf-8"))
data["depends"]["fabric-api"] = "*"
path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
PY
run_gate "fabric-metadata-pins" fail "${copy}" "Fabric metadata pin drift" verifyFabricMetadataPins

copy="${workspace}/metadata-vs-pins"; fresh_copy "${copy}"
python3 - "${copy}/modules/voidcraft-bootstrap/src/main/resources/fabric.mod.json" <<'PY'
import json
import sys
from pathlib import Path
path = Path(sys.argv[1])
data = json.loads(path.read_text(encoding="utf-8"))
data["depends"]["valkyrienskies"] = ">=2.4.11"
path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
PY
run_gate "vs-metadata-pins" fail "${copy}" "Fabric metadata pin drift" verifyFabricMetadataPins

copy="${workspace}/runtime-metadata-pins"; fresh_copy "${copy}"
python3 - "${copy}/modules/voidcraft-bootstrap/src/main/resources/fabric.mod.json" <<'PY'
import json
import sys
from pathlib import Path
path = Path(sys.argv[1])
data = json.loads(path.read_text(encoding="utf-8"))
data["custom"]["voidcraft:dependency_pins"]["fabric-api"] = "0.92.6+1.20.2"
path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
PY
run_gate "fabric-runtime-pins" fail "${copy}" "Fabric runtime pin drift" verifyFabricMetadataPins

# ---------------------------------------------------------------------------
# Committed runtime evidence that no longer shows what it claims.
#
# Issue #5's evidence is checked by the build rather than trusted because a
# script printed PASS once. Dropping the shutdown records from one run is the
# cheapest way to make that evidence dishonest: the run still looks complete,
# but nothing in it says the server ever stopped cleanly.
# ---------------------------------------------------------------------------
echo "==> 14/20 lifecycle evidence gate"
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

# ---------------------------------------------------------------------------
# Issue #8's identity persistence evidence gate. Committed evidence claims a
# ShipKey survived a server restart; this seeds a run where the pre-restart and
# post-restart ShipKey disagree and requires checkIdentityPersistenceEvidence
# to catch it. Same shape as the lifecycle-evidence experiment above: the point
# is not that a restart happened, it is that the committed *evidence* of one
# cannot be silently edited into a false claim without the gate noticing.
# ---------------------------------------------------------------------------
echo "==> 15/20 identity persistence evidence gate"
copy="${workspace}/identity-persistence-evidence"; fresh_copy "${copy}"
evidence="${copy}/verification/issue-8-ship-identity/evidence/identity-restart/evidence-server.jsonl"
test -s "${evidence}" || {
    echo "the committed Issue #8 evidence is missing; nothing to seed" >&2
    exit 1
}
# Every identity-status record after the LAST adapter-attached event is the
# post-restart observation window. All of them are edited to the SAME wrong
# ShipKey, not just the final one: the checker compares every observation in
# a phase against the others (SHIP_KEY_CHANGED_WITHIN_PHASE exists precisely
# to catch a phase that disagrees with itself), so editing only the last
# record would produce that finding instead of the one this experiment means
# to demonstrate. Making every post-restart record agree on a value that
# disagrees with the pre-restart one isolates IDENTITY_NOT_STABLE_ACROSS_RESTART
# cleanly.
python3 - "${evidence}" <<'PYTHON'
import json, sys
path = sys.argv[1]
with open(path, encoding="utf-8") as handle:
    lines = [line for line in handle.read().splitlines() if line.strip()]
records = [json.loads(line) for line in lines]
attach_indices = [i for i, r in enumerate(records) if r.get("event") == "adapter-attached"]
last_attach = attach_indices[-1]
for index in range(last_attach, len(records)):
    record = records[index]
    if record.get("event") != "identity-status":
        continue
    record["shipKeys"] = [(record["shipKeys"][0] if record["shipKeys"] else 0) + 999]
    lines[index] = json.dumps(record)
with open(path, "w", encoding="utf-8") as handle:
    handle.write("\n".join(lines) + "\n")
PYTHON
run_gate "identity-persistence-evidence" fail "${copy}" "IDENTITY_NOT_STABLE_ACROSS_RESTART" \
    checkIdentityPersistenceEvidence

# ---------------------------------------------------------------------------
# Issue #11's force/torque/backend evidence gate. Committed evidence claims a
# through-CoM force did not add yaw; this seeds a translate-no-yaw result whose
# angular growth is a mapping failure and requires checkForceEvidence to catch
# it. Same shape as the lifecycle and identity experiments: the point is that
# the committed *evidence* cannot be silently edited into a false claim.
# ---------------------------------------------------------------------------
echo "==> 16/20 force evidence gate"
copy="${workspace}/force-evidence"; fresh_copy "${copy}"
evidence="${copy}/verification/issue-11-force-backends/evidence/conservative-krunch-classic/evidence-server.jsonl"
test -s "${evidence}" || {
    echo "the committed Issue #11 evidence is missing; nothing to seed" >&2
    exit 1
}
python3 - "${evidence}" <<'PYTHON'
import json, sys
path = sys.argv[1]
with open(path, encoding="utf-8") as handle:
    lines = [line for line in handle.read().splitlines() if line.strip()]
records = [json.loads(line) for line in lines]
for index, record in enumerate(records):
    if record.get("event") == "experiment-result" and record.get("name") == "translate-no-yaw":
        record["angularGrowth"] = 1.5
        record["peakAngularSpeed"] = 1.5
        lines[index] = json.dumps(record)
with open(path, "w", encoding="utf-8") as handle:
    handle.write("\n".join(lines) + "\n")
PYTHON
run_gate "force-evidence" fail "${copy}" "TRANSLATE_YAWED" checkForceEvidence

# ---------------------------------------------------------------------------
# Issue #25's weapon combat evidence gate. Committed evidence claims an
# unauthenticated client's fire attempt was refused by the real
# StationCommandBus; this seeds a run where that REJECTED record is edited to
# ACCEPTED instead, and requires checkWeaponCombatEvidence to catch it. Same
# shape as the identity and lifecycle experiments: the point is not that an
# unauthorized fire was attempted, it is that the committed *evidence* of it
# being refused cannot be silently edited into a false claim without the gate
# noticing.
# ---------------------------------------------------------------------------
echo "==> 17/20 weapon combat evidence gate"
copy="${workspace}/weapon-combat-evidence"; fresh_copy "${copy}"
evidence="${copy}/verification/issue-25-weapon-combat/evidence/weapon-combat/evidence-server.jsonl"
test -s "${evidence}" || {
    echo "the committed Issue #25 evidence is missing; nothing to seed" >&2
    exit 1
}
python3 - "${evidence}" <<'PYTHON'
import json, sys
path = sys.argv[1]
with open(path, encoding="utf-8") as handle:
    lines = [line for line in handle.read().splitlines() if line.strip()]
records = [json.loads(line) for line in lines]
for index, record in enumerate(records):
    if record.get("event") == "fire-submitted" and record.get("status") == "REJECTED":
        record["status"] = "ACCEPTED"
        record["fault"] = None
        lines[index] = json.dumps(record)
with open(path, "w", encoding="utf-8") as handle:
    handle.write("\n".join(lines) + "\n")
PYTHON
run_gate "weapon-combat-evidence" fail "${copy}" "UNAUTHORIZED_FIRE_NOT_REFUSED" checkWeaponCombatEvidence

# ---------------------------------------------------------------------------
# Issue #126's client asset-completeness gate. ClientAssetCompletenessTest
# enumerates every `voidcraft:` id declared in BridgeIds/RepairIds (paired
# with their *Registrations class by field name, via reflection metadata only
# so it never constructs a real Block/Item outside Fabric Loader's launch) and
# asserts each has a resolvable blockstate/model/lang entry, rather than
# trusting a hand-written id list that could drift from what is actually
# registered. Deleting one committed blockstate here is the same shape of
# experiment as the lifecycle and identity evidence gates above: the point is
# not that a file went missing, it is that the gate actually notices when one
# does.
# ---------------------------------------------------------------------------
echo "==> 18/20 client asset-completeness gate"
copy="${workspace}/asset-completeness"; fresh_copy "${copy}"
asset="${copy}/modules/voidcraft-client/src/main/resources/assets/voidcraft/blockstates/hull_plating.json"
test -f "${asset}" || {
    echo "the committed hull_plating blockstate is missing; nothing to seed" >&2
    exit 1
}
rm -f "${asset}"
run_gate "asset-completeness" fail "${copy}" "Missing blockstate for voidcraft:hull_plating" \
    test --tests "dev.voidcraft.bootstrap.assets.ClientAssetCompletenessTest"

# The same gate now also reads textures named by item models. A deleted blockstate
# does not exercise that path: a standalone repair item has no blockstate, and
# deleting its PNG used to leave the gate green.
copy="${workspace}/item-texture-completeness"; fresh_copy "${copy}"
texture="${copy}/modules/voidcraft-client/src/main/resources/assets/voidcraft/textures/item/component_parts.png"
test -f "${texture}" || {
    echo "the committed component_parts texture is missing; nothing to seed" >&2
    exit 1
}
rm -f "${texture}"
run_gate "item-texture-completeness" fail "${copy}" \
    "texture voidcraft:item/component_parts named by models/item/component_parts.json" \
    test --tests "dev.voidcraft.bootstrap.assets.ClientAssetCompletenessTest"

# ---------------------------------------------------------------------------
# Issue #168 extends the same gate to sounds: ClientAssetCompletenessTest walks
# CombatCue, the one enum the SoundEvent registration, sounds.json, and the
# .ogg files all key off. Four seeded defects, one per way a cue goes silent or bloats in
# a live engagement — a sample that was never committed, an event that was
# registered but never given a sounds.json entry, a sample that outruns the duration its
# rate-limit budget was sized for, and a stray sample nothing plays.
# ---------------------------------------------------------------------------
echo "==> 19/20 client sound-completeness gate"
copy="${workspace}/sound-file-completeness"; fresh_copy "${copy}"
sound="${copy}/modules/voidcraft-client/src/main/resources/assets/voidcraft/sounds/combat/shield_collapse.ogg"
test -f "${sound}" || {
    echo "the committed shield_collapse sample is missing; nothing to seed" >&2
    exit 1
}
rm -f "${sound}"
run_gate "sound-file-completeness" fail "${copy}" \
    "Missing sound file assets/voidcraft/sounds/combat/shield_collapse.ogg" \
    test --tests "dev.voidcraft.bootstrap.assets.ClientAssetCompletenessTest"

copy="${workspace}/sound-event-completeness"; fresh_copy "${copy}"
python3 - "${copy}/modules/voidcraft-client/src/main/resources/assets/voidcraft/sounds.json" <<'PYTHON'
import json
import sys

path = sys.argv[1]
with open(path, encoding="utf-8") as handle:
    events = json.load(handle)
del events["combat.explosion"]
with open(path, "w", encoding="utf-8") as handle:
    json.dump(events, handle, indent=2)
PYTHON
run_gate "sound-event-completeness" fail "${copy}" "Missing sounds.json entry for voidcraft:combat.explosion" \
    test --tests "dev.voidcraft.bootstrap.assets.ClientAssetCompletenessTest"

# A 2.3 s explosion sample dropped in as the 0.5 s projectile impact outruns the duration its
# rate-limit budget was sized for.
copy="${workspace}/sound-over-budget"; fresh_copy "${copy}"
sounds="${copy}/modules/voidcraft-client/src/main/resources/assets/voidcraft/sounds/combat"
cp "${sounds}/explosion.ogg" "${sounds}/projectile_impact.ogg"
run_gate "sound-over-budget" fail "${copy}" "over the 12 its rate-limit budget was sized for" \
    test --tests "dev.voidcraft.bootstrap.assets.ClientAssetCompletenessTest"

# A sample no sounds.json entry plays is dead weight in the jar.
copy="${workspace}/sound-orphan-file"; fresh_copy "${copy}"
sounds="${copy}/modules/voidcraft-client/src/main/resources/assets/voidcraft/sounds/combat"
cp "${sounds}/explosion.ogg" "${sounds}/stray_unreferenced.ogg"
run_gate "sound-orphan-file" fail "${copy}" "Unreferenced sound file assets/voidcraft/sounds/combat/stray_unreferenced.ogg" \
    test --tests "dev.voidcraft.bootstrap.assets.ClientAssetCompletenessTest"

# ---------------------------------------------------------------------------
# Issue #278 (ADR-0072): the tractor beam's two load-bearing invariants each have a unit gate, and
# each gate must fail when the invariant is broken. A reaction applied with the wrong sign makes a
# beam a perpetual-motion machine — both ships pushed the same way — and must fail the spring's
# momentum test; a publisher that ignores the external-wrench ledger drops every beam's force
# silently — the frame looks healthy and nothing is towed — and must fail the published-wrench test.
# ---------------------------------------------------------------------------
echo "==> 20/20 tractor beam gates"
copy="${workspace}/tractor-reaction-sign"; fresh_copy "${copy}"
python3 - "${copy}/modules/voidcraft-model/src/main/java/dev/voidcraft/model/tractor/TractorSpringMath.java" <<'PYTHON'
import sys

path = sys.argv[1]
source = open(path, encoding="utf-8").read()
seed = "ModelVector forceOnSourceModel = source.frame().toModel(force.scaled(-1.0));"
if seed not in source:
    raise SystemExit("seed site not found in TractorSpringMath")
open(path, "w", encoding="utf-8").write(
    source.replace(seed, "ModelVector forceOnSourceModel = source.frame().toModel(force);", 1))
PYTHON
run_gate "tractor-reaction-sign" fail "${copy}" "linear momentum is conserved exactly FAILED" \
    :voidcraft-model:test --tests "dev.voidcraft.model.tractor.TractorSpringMathTest"

copy="${workspace}/tractor-external-dropped"; fresh_copy "${copy}"
python3 - "${copy}/modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/propulsion/PropulsionSystem.java" <<'PYTHON'
import sys

path = sys.argv[1]
source = open(path, encoding="utf-8").read()
seed = "            Wrench wrench = achieved.plus(externalWrench);\n"
if seed not in source:
    raise SystemExit("seed site not found in PropulsionSystem")
open(path, "w", encoding="utf-8").write(source.replace(seed, "            Wrench wrench = achieved;\n", 1))
PYTHON
run_gate "tractor-external-dropped" fail "${copy}" "published = achieved + external when both are fresh FAILED" \
    :voidcraft-adapter-fake:test --tests "dev.voidcraft.adapter.fake.TractorPublishedWrenchTest"

# Plan section 19.6: a transporter that moves a passenger more than once. The seed takes out both of the commit's
# at-most-once guards (the plan's committed flag and the per-actor commit marker), so P8 carries the same plan out on
# every tick it is still held. The same-ship integration test's "exactly once" must fail on it in process.
seed_relocate_twice() {
    python3 - "$1/modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/transporter/TransportOperations.java" <<'PYTHON'
import sys

path = sys.argv[1]
source = open(path, encoding="utf-8").read()
guard = "            if (plan == null || control.committed) {\n"
marker = "                if (!commitMarkers.add(marker)) {\n                    continue;\n                }\n"
if guard not in source or marker not in source:
    raise SystemExit("seed site not found in TransportOperations")
source = source.replace(guard, "            if (plan == null) {\n", 1)
source = source.replace(marker, "                commitMarkers.add(marker);\n", 1)
open(path, "w", encoding="utf-8").write(source)
PYTHON
}
copy="${workspace}/transporter-relocate-twice"; fresh_copy "${copy}"
seed_relocate_twice "${copy}"
run_gate "transporter-relocate-twice" fail "${copy}" "exactly once" \
    :voidcraft-adapter-fake:test --tests "dev.voidcraft.adapter.fake.TransporterSameShipIntegrationTest"

# Issue #107: the live torpedo cascade smoke fails when the cascade is broken, rather than passing
# on any output. The seeded defect makes LauncherFireHandler report every launch as applied
# without asking the launcher for one: the station pipeline then says APPLIED, the developer
# command says ACCEPTED, and nothing is fired. A smoke that trusted those lines would pass; this one
# reads the magazine, the hull, the power graph, and the compartments, and must fail. Opt-in,
# because each experiment boots four dedicated servers and takes about ten minutes.
if [ "${VOIDCRAFT_LIVE_GATE_EXPERIMENTS:-0}" = "1" ]; then
    echo "==> live: torpedo cascade smoke against a launcher handler that never launches"
    copy="${workspace}/live-torpedo-cascade"; fresh_copy "${copy}"
    python3 - "${copy}/modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/station/LauncherFireHandler.java" <<'PYTHON'
import sys

path = sys.argv[1]
source = open(path, encoding="utf-8").read()
signature = "    public Optional<StationFault> apply(AdmittedCommand command) {\n"
if signature not in source:
    raise SystemExit("seed site not found in LauncherFireHandler")
source = source.replace(
    signature,
    signature + "        if (command != null) {\n            return Optional.empty();\n        }\n",
    1)
open(path, "w", encoding="utf-8").write(source)
PYTHON
    live_log="${report_dir}/live-torpedo-cascade.log"
    set +e
    ( cd "${copy}" && JAVA_HOME="${JAVA_HOME}" scripts/torpedo-cascade-smoke.sh ) > "${live_log}" 2>&1
    live_status=$?
    set -e
    if [ "${live_status}" -eq 0 ]; then
        record "FAIL live-torpedo-cascade: the smoke passed against a launcher that never launches"
        failures=$((failures + 1))
    elif ! grep -qF "FAIL a real round left the magazine" "${live_log}" \
            || ! grep -qF "FAIL the critical conduit's block was destroyed" "${live_log}"; then
        record "FAIL live-torpedo-cascade: the smoke failed, but not on the missing round and hull damage"
        failures=$((failures + 1))
    else
        record "ok   live-torpedo-cascade: exited ${live_status} citing the unspent round and the intact hull"
    fi

    # The restart half: a server that does not reinstall its persisted atmosphere on load. Every
    # log line of the first boot is unchanged; what the restart checks must notice is that the
    # breach and the gas the save held are gone afterwards.
    echo "==> live: torpedo cascade smoke against a server that forgets its atmosphere on reload"
    copy="${workspace}/live-torpedo-cascade-reload"; fresh_copy "${copy}"
    python3 - "${copy}/modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java" <<'PYTHON'
import sys

path = sys.argv[1]
source = open(path, encoding="utf-8").read()
seed = "        active.atmospherePersister().installPending(active.atmosphere(), active.atmosphereGas());\n"
if seed not in source:
    raise SystemExit("seed site not found in VoidcraftBootstrap")
open(path, "w", encoding="utf-8").write(source.replace(seed, "", 1))
PYTHON
    live_log="${report_dir}/live-torpedo-cascade-reload.log"
    set +e
    ( cd "${copy}" && JAVA_HOME="${JAVA_HOME}" scripts/torpedo-cascade-smoke.sh ) > "${live_log}" 2>&1
    live_status=$?
    set -e
    if [ "${live_status}" -eq 0 ]; then
        record "FAIL live-torpedo-cascade-reload: the smoke passed against a server that drops its atmosphere"
        failures=$((failures + 1))
    elif ! grep -qF "FAIL the breach was neither lost nor re-applied" "${live_log}"; then
        record "FAIL live-torpedo-cascade-reload: the smoke failed, but not on the lost breach"
        failures=$((failures + 1))
    else
        record "ok   live-torpedo-cascade-reload: exited ${live_status} citing the breach the reload lost"
    fi

    # Plan section 19.6, live: the same seeded double relocation against the dedicated-server ship-to-ship run with
    # two real clients. Its judge must catch the passenger moved more than once from the server's own count.
    echo "==> live: transporter ship-to-ship smoke against a commit that relocates twice"
    copy="${workspace}/live-transporter-relocate-twice"; fresh_copy "${copy}"
    seed_relocate_twice "${copy}"
    live_log="${report_dir}/live-transporter-relocate-twice.log"
    set +e
    ( cd "${copy}" && JAVA_HOME="${JAVA_HOME}" TSTS_TAG=seeded scripts/transporter-ship-to-ship-smoke.sh ) \
        > "${live_log}" 2>&1
    live_status=$?
    set -e
    if [ "${live_status}" -eq 0 ]; then
        record "FAIL live-transporter-relocate-twice: the smoke passed against a commit that relocates twice"
        failures=$((failures + 1))
    elif ! grep -qF "FAIL the server counted exactly one transport" "${live_log}"; then
        record "FAIL live-transporter-relocate-twice: the smoke failed, but not on the count of transports"
        failures=$((failures + 1))
    else
        record "ok   live-transporter-relocate-twice: exited ${live_status} citing the server's count of transports"
    fi
else
    record "skip live-torpedo-cascade: set VOIDCRAFT_LIVE_GATE_EXPERIMENTS=1 to boot the dedicated servers"
fi

echo
if [ "${failures}" -eq 0 ]; then
    record "PASS: every gate failed on its seeded defect, and the source-scan control passed."
    exit 0
fi
record "FAILED: ${failures} gate experiment(s) did not behave as required."
exit 1
