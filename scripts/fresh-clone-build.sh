#!/usr/bin/env bash
#
# Builds this repository the way a new contributor or a cold CI runner would: a
# real `git clone` into a scratch directory, with an empty Gradle home, using
# only the committed wrapper.
#
# This is the acceptance criterion "a fresh checkout builds with the documented
# JDK and exact wrapper command", executed rather than asserted. It also catches
# the class of defect that only appears on a cold cache: a missing lock entry, a
# checksum that was never recorded, a file mode that did not survive checkout, or
# a dependency that silently resolved from a developer's warm cache.
#
# Usage: scripts/fresh-clone-build.sh [git-ref]
# Exit:  0 only when the clone builds green from nothing.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

: "${JAVA_HOME:?set JAVA_HOME to a JDK 17 installation}"

git_ref="${1:-HEAD}"
report_dir="${repository_root}/build/reports/runtime"
summary_file="${report_dir}/fresh-clone-build.txt"
log_file="${report_dir}/fresh-clone-build.log"
mkdir -p "${report_dir}"

workspace="$(mktemp -d "${TMPDIR:-/tmp}/voidcraft-fresh-XXXXXX")"
cleanup() {
    case "${workspace}" in
        /tmp/voidcraft-fresh-*|"${TMPDIR:-/tmp}"/voidcraft-fresh-*)
            # Gradle leaves read-only files in its cache; make them removable.
            chmod -R u+w "${workspace}" 2>/dev/null || true
            rm -rf "${workspace}"
            ;;
        *) echo "refusing to remove unexpected path ${workspace}" >&2 ;;
    esac
}
trap cleanup EXIT

clone_dir="${workspace}/clone"
gradle_home="${workspace}/gradle-home"
mkdir -p "${gradle_home}"

echo "==> cloning ${git_ref} into a scratch directory"
git clone --quiet --no-hardlinks --shared "${repository_root}" "${clone_dir}"
git -C "${clone_dir}" checkout --quiet --detach "${git_ref}"
commit="$(git -C "${clone_dir}" rev-parse HEAD)"

# The wrapper must be executable straight out of the checkout. A repository whose
# documented first command needs a chmod is a repository that does not build from
# a fresh clone.
test -x "${clone_dir}/gradlew" || {
    echo "FAIL: gradlew is not executable in a fresh checkout" >&2
    exit 1
}
if head -c 2048 "${clone_dir}/gradlew" | grep -q $'\r'; then
    echo "FAIL: gradlew has CRLF line endings in a fresh checkout" >&2
    exit 1
fi

echo "==> building with an empty Gradle home (this downloads everything)"
started="$(date -u +%s)"
set +e
( cd "${clone_dir}" \
    && GRADLE_USER_HOME="${gradle_home}" JAVA_HOME="${JAVA_HOME}" \
       ./gradlew build --no-daemon --console=plain ) > "${log_file}" 2>&1
status=$?
set -e
finished="$(date -u +%s)"
elapsed=$(( finished - started ))

{
    echo "# fresh-clone build"
    echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host: $(uname -srm), $(nproc) cpus"
    echo "java: $("${JAVA_HOME}/bin/java" -version 2>&1 | head -1)"
    echo "commit: ${commit}"
    echo "command: ./gradlew build --no-daemon --console=plain"
    echo "gradleUserHome: empty at start"
    echo "exitStatus: ${status}"
    echo "elapsedSeconds: ${elapsed}"
} > "${summary_file}"

if [ "${status}" -ne 0 ]; then
    echo "FAIL: fresh-clone build exited ${status}" | tee -a "${summary_file}" >&2
    tail -40 "${log_file}" >&2
    exit 1
fi

{
    echo
    echo "## Downloaded Gradle home"
    echo "size: $(du -sh "${gradle_home}" | cut -f1)"
    echo
    echo "## Produced artifacts"
    find "${clone_dir}/build/libs" -name '*.jar' -printf '%f\t%s bytes\n' | sort
} >> "${summary_file}"

cat "${summary_file}"
echo "PASS: a fresh clone builds green with an empty Gradle cache" | tee -a "${summary_file}"
