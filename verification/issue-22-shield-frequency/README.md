# Issue #22 — Shield frequency warfare and actual-state impact/bridge feedback

Owner: [Issue #22](https://github.com/CrazyMan28/voidcraft-prime/issues/22).
Decision record: [ADR-0022](../../docs/decisions/0022-shield-frequency-warfare-and-impact-feedback.md).

Deterministic oscillation, the four-zone match-distance-to-bypass curve, reinforcement
reduction, impact resolution against a region's actual charge (including the shared
ADR-0021 collapse path on overflow), Tactical's two new station commands, role-scoped
replication of a ship's own frequency detail and a bounded impact projection, bridge
alerts derived from committed shield state, and engine-agnostic accessibility-gated
presentation parameters are unit-, persistence-, station-, replication-, and
benchmark-tested on every `./gradlew build`. Independent review disposition is in
[`review/review-disposition.md`](review/review-disposition.md).

## Honest absences

Matching every prior shield issue's posture: weapon integration (Issues #24/#25) does
not yet call `ShieldFrequencyMath.resolveImpact` — `ShieldPowerSystem.applyTestImpact`
is the privileged SERVER-origin stand-in, the same shape `injectHeat` has held for
Issue #21 since it shipped. Sensor-discovered attacker frequency (Issue #35) does not
exist; the attacker frequency is a caller-supplied test/server value. No rendered
Valkyrien Skies exterior ripple/collapse mesh and no wired Fabric console screen consume
`ShieldImpactPresentation`'s output yet — `voidcraft-adapter-vs-client` remains
unpopulated, the same posture ADR-0019 D7 held for the external view's rendered camera.
Live two-client dedicated-server frequency/reinforcement command contention is a
documented absence, the same posture Issues #15–#21 recorded.

## Commands

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests dev.voidcraft.model.shield.* \
  :voidcraft-domain:test --tests dev.voidcraft.domain.shield.* \
  :voidcraft-domain:test --tests dev.voidcraft.domain.station.ShieldStationHandlersTest \
  :voidcraft-domain:test --tests dev.voidcraft.domain.bridge.BridgeAlertSystemTest \
  :voidcraft-persistence:test --tests dev.voidcraft.persistence.shield.* \
  :voidcraft-replication:test --tests dev.voidcraft.replication.shield.* \
  :test --tests dev.voidcraft.client.bridge.ShieldImpactPresentationTest \
  checkFormat
./gradlew checkArchitectureSources checkArchitectureBytecode
./gradlew build
```
