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
kernel=$modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/contact
javac --release 17 -sourcepath "$modules/voidcraft-model/src/main/java:$modules/voidcraft-domain/src/main/java" -cp "$jar" -d build "$kernel"/*.java *.java
if [[ "${1:-}" == "compression-turn" ]]; then
    exec java -Xmx256m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.CompressionTurn
fi
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.MaterialTransfer
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.SoilChange
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.ScalarBody
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.RebuiltInertia
java -Xmx192m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.Issued
java -Xmx192m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.PairBridge
java -Xmx192m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.ShipBuildTest
java -Xmx192m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.FastPass
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.WrenchTest
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.ForceWindowTest
java -Xmx192m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.Paused
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.FlightSectionsTest
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.RidgeEntry
java -Xmx192m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.RidgeTurn
java -Xmx128m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.OverlapScan
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.ForecastCheck
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.Reentry
java -Xmx160m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.DoorImpact
if [[ "${COAST:-false}" == true ]]; then
    java -Xmx320m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.Severity
    java -Xmx320m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.Erosion
fi
java -Dcoast="${COAST:-false}" -Xmx320m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.Replay
java -Dburst="${BURST:-1}" -Xmx320m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.Burst
java -Xmx384m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.Ridge
java -Xmx320m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.Underside
java -Xmx160m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.TerrainIndex
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.TerrainBuildTest
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.TerrainCaptureTest
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.ReceiptReplay
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.PairIndex
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.Compliance
java -Xmx96m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.Survey
java -Xmx144m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.Fall
java -Xmx144m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.Rest
java -Xmx256m -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.CompressionTurn
