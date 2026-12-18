#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
jar=${JOML_JAR:-}
if [[ -z "$jar" ]]; then
    jar=$(find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1/org.joml/joml/1.10.5" -name 'joml-1.10.5.jar' -print -quit)
fi
test -f "$jar" || { echo "Set JOML_JAR to the 1.10.5 jar"; exit 1; }
mkdir -p build
modules=../../../modules
javac --release 17 -sourcepath "$modules/voidcraft-model/src/main/java:$modules/voidcraft-domain/src/main/java" -cp "$jar" -d build *.java
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.verification.contact.MaterialTransfer
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.verification.contact.FlightSectionsTest
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.verification.contact.RidgeEntry
java -Xmx192m -ea -cp "build:$jar" dev.voidcraft.verification.contact.RidgeTurn
java -Xmx128m -ea -cp "build:$jar" dev.voidcraft.verification.contact.OverlapScan
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.verification.contact.ForecastCheck
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.verification.contact.Reentry
java -Xmx160m -ea -cp "build:$jar" dev.voidcraft.verification.contact.DoorImpact
if [[ "${COAST:-false}" == true ]]; then
    java -Xmx320m -ea -cp "build:$jar" dev.voidcraft.verification.contact.Severity
    java -Xmx320m -ea -cp "build:$jar" dev.voidcraft.verification.contact.Erosion
fi
java -Dcoast="${COAST:-false}" -Xmx320m -ea -cp "build:$jar" dev.voidcraft.verification.contact.Replay
java -Dburst="${BURST:-1}" -Xmx320m -ea -cp "build:$jar" dev.voidcraft.verification.contact.Burst
java -Xmx384m -ea -cp "build:$jar" dev.voidcraft.verification.contact.Ridge
java -Xmx320m -ea -cp "build:$jar" dev.voidcraft.verification.contact.Underside
java -Xmx160m -ea -cp "build:$jar" dev.voidcraft.verification.contact.TerrainIndex
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.verification.contact.ReceiptReplay
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.verification.contact.PairIndex
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.verification.contact.Compliance
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.verification.contact.Survey
java -Xmx144m -ea -cp "build:$jar" dev.voidcraft.verification.contact.Fall
java -Xmx144m -ea -cp "build:$jar" dev.voidcraft.verification.contact.Rest
