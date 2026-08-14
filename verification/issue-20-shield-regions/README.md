# Issue #20 — Six ship-local shield regions

Owner: [Issue #20](https://github.com/CrazyMan28/voidcraft-prime/issues/20).
Decision record: [ADR-0013](../../docs/decisions/0013-six-region-shield-classification.md).

Classification, independent per-region state, emitter associations, persistence,
two-observer spoof refusal, and debug visualisation are unit-tested on every
`./gradlew build`. There is no dedicated-server projectile: this issue has no
weapon. Live-adapter coverage is `VsConversions.frameOf` against a
`BodyTransform` proxy, plus fake-adapter `ShipStatePort.frameOf` through
`ShieldSystem.bindActiveFrames`. Independent review disposition is in
[`review/review-disposition.md`](review/review-disposition.md).

## Commands

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests dev.voidcraft.model.shield.* \
  :voidcraft-domain:test --tests dev.voidcraft.domain.shield.* \
  :voidcraft-persistence:test --tests dev.voidcraft.persistence.shield.* \
  :voidcraft-replication:test --tests dev.voidcraft.replication.shield.* \
  :voidcraft-diagnostics:test --tests dev.voidcraft.diagnostics.shield.* \
  :voidcraft-adapter-fake:test --tests dev.voidcraft.adapter.fake.ShieldAdapterClassificationTest \
  :test --tests dev.voidcraft.adapter.vs.VsShieldFrameClassificationTest \
  checkFormat
./gradlew checkArchitectureSources checkArchitectureBytecode
./gradlew build
```
