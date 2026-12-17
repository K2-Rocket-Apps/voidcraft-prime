# Committed pylon cuts (#678 and #680)

## Regression and retest

The initial run on the shared development tree used JDK 17 on Linux.

```sh
./gradlew --offline --max-workers=2 --no-daemon :voidcraft-adapter-fake:test --tests '*SupportLossTest'
```

One of two tests failed. The collision removed the pylon but
`nacelle has no support ==> expected: <true> but was: <false>`. The braced
and refused cases stayed operational. The new persistence and visit counter tests
also failed to compile against the absent APIs before implementation.

After the first fix, 3 tests passed. Two further red tests caught a generic “offline”
caption instead of “support disconnected” and a lost one-cell remnant after mining
both cells nearest the cut. Another failed when repairing a previously inoperative
component put it back online while the pylon was still missing. All three now pass.
Existing tests pinned the two old enum lengths. The tests now also pin the appended
ordinals without changing any earlier ordinal.

The shared Gradle retry caught the new visit test before its API was built. The
following isolated JUnit Platform run compiled changed model, domain, replication,
damage codec and presentation sources against local development classes and the
existing development JAR. It did not compile the Fabric client or bootstrap.

```sh
bash /tmp/check-support-full dev.voidcraft.client.schematic.SystemsDisplayPresentationTest \
  dev.voidcraft.adapter.fake.SupportLossTest dev.voidcraft.persistence.damage.SupportPersistenceTest \
  dev.voidcraft.model.component.ComponentOperatingStateTest dev.voidcraft.model.component.ComponentCauseTest \
  dev.voidcraft.persistence.damage.DamagePersistenceTest dev.voidcraft.persistence.damage.AsyncDamagePersistenceTest \
  dev.voidcraft.model.propulsion.ActuatorFeasibilityTest dev.voidcraft.contract.systems.ShipSystemsCodecTest \
  dev.voidcraft.adapter.fake.ContactDamageIntegrationTest
```

81 tests ran, 81 passed in 3.631 seconds. The helper was local to the test machine.
For a clean checkout run the same suites through the normal Gradle build.
The long cut test separates 300 cells from 1,000. It checks each of 600 ticks
against the eight-visit maximum and requires zero visits when settled.

## Emergency seals

The VS adapter reports occupied positions for emergency seals. Counting them
as load-bearing reconnected a cut nacelle during the repair walk. A field
already in a brace could also hide the original cut. Both cases failed before
the change. SupportLossTest checks that the machine stays disconnected in
each case until a real plate reconnects it. The immediate and resumable walks
now share the same structural predicate. The Ship API remains unchanged.

An isolated run of the damage lifecycle, contact integration, support and
persistence suites passed 85 tests. In instrumented Survival helm flight 14
the server identified a disconnected three-block nose before landing.
See the [saved-hull audit](../helm-impacts/README.md#ground-contact-on-the-main-hull-versus-an-island-1007)
for the main-body ground hits and the separate nose-first failures.

## Remaining qualification

This is a synthetic pylon on the fake Ship API with the real planner, damage
transaction and component registry. It does not qualify a full capital ship, live
reload, replication, the cascade matrix, a mission outcome or a real repair tool
round trip. No independent fragment body is created.
