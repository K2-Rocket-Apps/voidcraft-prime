#!/usr/bin/env bash
# Assemble a runnable dedicated-server directory for a real host (Issue #37).
#
# Every other script here runs the server through Loom's `runServer`, which only
# works inside this checkout. A real host — the R710 reference server ADR-0003
# registers — needs what a player's server would have: Fabric's server launcher,
# the remapped Voidcraft jar, and the exact pinned Fabric API, Valkyrien Skies and
# GeckoLib (ADR-0173) jars beside it in mods/. This builds that directory and nothing else; it never
# writes eula.txt, because accepting the EULA is the operator's act.
#
# Usage: scripts/package-dedicated-server.sh [output-dir]
#   default output: build/server-dist (build/server-dist-own for VOIDCRAFT_ENGINE=own)
# Then on the host:  cd server-dist && ./start.sh
# VOIDCRAFT_JAR=<jar> packages that Voidcraft jar instead of building the remapped one: Issue #702's
# protected jar is packaged this way, so what is tested is that exact file.
#   VOIDCRAFT_HEAP (default 12G, ADR-0003's reference heap), VOIDCRAFT_DEV_COMMANDS=true
#   (registers /voidcraftdev) and VOIDCRAFT_JVM_ARGS are read by start.sh, which writes the
#   JVM's pid to server.pid.
set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

: "${JAVA_HOME:?set JAVA_HOME to a JDK 17 installation}"

engine="${VOIDCRAFT_ENGINE:-old}"
case "${engine}" in
    old) suffix="" ;;
    own) suffix="-own" ;;
    *) echo "VOIDCRAFT_ENGINE must be old or own" >&2; exit 2 ;;
esac
output="$(realpath -m "${1:-${repository_root}/build/server-dist${suffix}}")"
# The directory is deleted and rebuilt, so it must be one this script owns: anywhere under the
# repository's build/ directory, or a directory that does not exist yet, or one a previous run of
# this script made (it holds MANIFEST.txt). Anything else — the repository, a server directory with
# a world in it, a home directory — is refused rather than wiped.
case "${output}/" in
    "${repository_root}"/build/?*) ;;
    *)
        if [ -e "${output}" ] && [ ! -f "${output}/MANIFEST.txt" ]; then
            echo "refusing to package into ${output}: it exists and was not made by this script" >&2
            exit 2
        fi
        ;;
esac

property() {
    grep -E "^$1=" gradle.properties | head -1 | cut -d= -f2- || true
}
minecraft_version="$(property minecraft_version)"
loader_version="$(property loader_version)"
fabric_api_version="$(property fabric_api_version)"
vs_version="$(property vs_version)"
geckolib_version="$(property geckolib_version)"
mod_version="$(property mod_version)"
archives_base_name="$(property archives_base_name)"
# Fabric's server launcher only bootstraps the loader; its version does not reach the game. It is
# downloaded rather than resolved by Gradle, so it is pinned by hash here instead of by
# verification-metadata.xml.
installer_version="1.1.2"
launcher_sha256="b98ca33a4b6ced602c141ac01e8c0e05ba9eacaad4b2a75b2f90bf943c67a3f1"

for value in minecraft_version loader_version fabric_api_version vs_version geckolib_version mod_version archives_base_name; do
    if [ -z "${!value}" ]; then
        echo "gradle.properties has no ${value}" >&2
        exit 1
    fi
done

if [ -n "${VOIDCRAFT_JAR:-}" ]; then
    voidcraft_jar="$(realpath "${VOIDCRAFT_JAR}")"
    echo "==> packaging the given Voidcraft jar ${voidcraft_jar}"
else
    echo "==> building the remapped Voidcraft jar"
    ./gradlew remapJar "-Pvoidcraft.engine=${engine}" --no-daemon --console=plain -q
    voidcraft_jar="build/libs/${archives_base_name}${suffix}-${mod_version}.jar"
fi
[ -f "${voidcraft_jar}" ] || { echo "missing ${voidcraft_jar}" >&2; exit 1; }

# Check an externally supplied jar before replacing any prior distribution.
python3 - "${voidcraft_jar}" "${engine}" <<'PY'
import json
import sys
import zipfile

with zipfile.ZipFile(sys.argv[1]) as jar:
    mod = json.loads(jar.read("fabric.mod.json"))
    if mod.get("id") != "voidcraft" or mod.get("custom", {}).get("voidcraft:engine", "old") != sys.argv[2]:
        raise SystemExit("the supplied jar does not match VOIDCRAFT_ENGINE")
PY

# The pinned jars Gradle already verified against gradle/verification-metadata.xml.
# Taking them from the cache rather than re-downloading is what keeps the server on
# exactly the artifacts the build checked.
cache="${GRADLE_USER_HOME:-${HOME}/.gradle}/caches/modules-2/files-2.1"
find_jar() {
    find "${cache}/$1/$2/$3" -name "$2-$3.jar" 2>/dev/null | head -1 || true
}
fabric_api_jar="$(find_jar net.fabricmc.fabric-api fabric-api "${fabric_api_version}")"
if [ "${engine}" = old ]; then
    vs_jar="$(find_jar org.valkyrienskies valkyrienskies-120-fabric "${vs_version}")"
    [ -n "${vs_jar}" ] || { echo "valkyrienskies ${vs_version} is not in the Gradle cache; run ./gradlew build first" >&2; exit 1; }
fi
geckolib_jar="$(find_jar software.bernie.geckolib geckolib-fabric-1.20.1 "${geckolib_version}")"
[ -n "${fabric_api_jar}" ] || { echo "fabric-api ${fabric_api_version} is not in the Gradle cache; run ./gradlew build first" >&2; exit 1; }
[ -n "${geckolib_jar}" ] || { echo "geckolib ${geckolib_version} is not in the Gradle cache; run ./gradlew build first" >&2; exit 1; }

echo "==> assembling ${output}"
rm -rf "${output}"
mkdir -p "${output}/mods"
cp "${voidcraft_jar}" "${output}/mods/"
cp "${fabric_api_jar}" "${output}/mods/"
if [ "${engine}" = old ]; then
    cp "${vs_jar}" "${output}/mods/"
fi
cp "${geckolib_jar}" "${output}/mods/"

launcher_url="https://meta.fabricmc.net/v2/versions/loader/${minecraft_version}/${loader_version}/${installer_version}/server/jar"
curl -fsSL -o "${output}/fabric-server-launch.jar" "${launcher_url}"
if [ "$(sha256sum "${output}/fabric-server-launch.jar" | cut -d' ' -f1)" != "${launcher_sha256}" ]; then
    echo "fabric-server-launch.jar does not match its pinned sha256 (loader ${loader_version}," \
        "installer ${installer_version}); refusing to package it" >&2
    exit 1
fi

cat > "${output}/start.sh" <<'START'
#!/usr/bin/env bash
# Starts the packaged Voidcraft dedicated server from this directory.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
flags=("-Xms${VOIDCRAFT_HEAP:-12G}" "-Xmx${VOIDCRAFT_HEAP:-12G}" "-Djava.awt.headless=true")
if [ "${VOIDCRAFT_DEV_COMMANDS:-false}" = "true" ]; then
    flags+=("-Dvoidcraft.devCommands=true")
fi
# Extra JVM flags, e.g. a JFR recording: VOIDCRAFT_JVM_ARGS="-XX:StartFlightRecording=..."
if [ -n "${VOIDCRAFT_JVM_ARGS:-}" ]; then
    read -r -a extra <<< "${VOIDCRAFT_JVM_ARGS}"
    flags+=("${extra[@]}")
fi
# exec keeps this pid, so server.pid names the JVM itself: a supervisor that only kills the
# terminal it ran in (tmux, ssh) leaves the JVM running, and a second one then fights it for
# memory and the port.
echo $$ > server.pid
exec "${java_bin}" "${flags[@]}" -jar fabric-server-launch.jar nogui
START
chmod +x "${output}/start.sh"

{
    echo "engine=${engine}"
    echo "minecraft=${minecraft_version}"
    echo "fabric-loader=${loader_version}"
    echo "fabric-installer=${installer_version}"
    for jar in "${output}"/mods/*.jar "${output}/fabric-server-launch.jar"; do
        echo "$(sha256sum "${jar}" | cut -d' ' -f1)  ${jar#"${output}/"}"
    done
} > "${output}/MANIFEST.txt"

echo "==> done"
cat "${output}/MANIFEST.txt"
