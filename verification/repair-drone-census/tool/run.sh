#!/usr/bin/env bash
# Reproduces the repair drone bay census (Stage 1, epic #777).
# 1. Dumps every preset hull blueprint (Endeavour, E2, E3, Strake, Bastion) to out/<ship>.tsv with Census.java,
#    compiled from the repo's own sources (only the classes the blueprints reference; two scenario-runtime
#    classes are replaced by census-only stubs so no Minecraft/Fabric/slf4j is needed).
# 2. verify_census.py re-checks every cell the spec (section 7) relies on and writes census-results.json.
# Needs: JDK 17+, python3 with numpy + scipy.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"; REPO="$(cd "$HERE/../../.." && pwd)"
WORK="$(mktemp -d)"; trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/src/dev/voidcraft/bootstrap" "$WORK/classes" "$WORK/out"
cp -r "$REPO/modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/." "$WORK/src/dev/voidcraft/bootstrap/"
cp "$HERE"/stubs/*.java "$WORK/src/dev/voidcraft/bootstrap/scenario/"
cp "$HERE/Census.java" "$WORK/src/dev/voidcraft/bootstrap/scenario/"
SP="$WORK/src"; for m in model domain application contract; do SP="$SP:$REPO/modules/voidcraft-$m/src/main/java"; done
javac -nowarn -implicit:class -d "$WORK/classes" -sourcepath "$SP" "$WORK/src/dev/voidcraft/bootstrap/scenario/Census.java"
cp -r "$REPO/modules/voidcraft-bootstrap/src/main/resources/." "$WORK/classes/" 2>/dev/null || true
(cd "$WORK" && java -cp classes dev.voidcraft.bootstrap.scenario.Census)
(cd "$WORK" && python3 "$HERE/verify_census.py" "$HERE/../census-results.json")
