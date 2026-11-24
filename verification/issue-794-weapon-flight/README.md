# Weapon flight, launch correlation, and first-snapshot correction

Issues: [#794](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/794),
[#795](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/795),
[#796](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/796).

Base: `develop` at `8abee793f4ba6ae6e8fddee826981ef6d3473738`.
Its production code is identical to the investigated/logged build
`4bec8b778bf46c7a5bda6e89fae1a26f1437b324`; the intervening merge added the two original logs and their evidence index.

## Evidence boundary

The owner describes an actual projectile body appearing just beyond a weapon block, then disappearing with no
visible impact after sustained fire from a heavily modified Strake at an ascending Bastion. This is not classified
as a muzzle-animation-only report.

The [original LAN logs](../2026-11-23-lan-playtest/README.md) predate that newer incident. They do not provide
its muzzle coordinates, dimension, projectile identity, or terminal event. The code defects below are reproduced;
attributing that specific live incident to a height boundary remains conditional. Raising the target alone does
not establish that the firing ship or the projectile crossed that boundary.

## Confirmed defect and correction: ordinary terrain height

Minecraft 1.20.1 `Level.isLoaded` returns false outside the level's build-height interval, as well as when an
in-height chunk is unavailable. The old ordinary-terrain traversal treated every false result as an unreadable
blocking cell. An otherwise valid flight above the ceiling could therefore end as WorldDud without hitting a ship.
The same port also limited energy/spinal rays. Ordinary terrain is absent outside that interval; ship hulls and
shield fields have independent world-space queries.

The adapter now checks the actual level's height interval before chunk availability, skipping ordinary terrain
outside it. It still stops at unreadable terrain within the interval, uses Minecraft collision shapes for readable
blocks, and requests no chunks. The tested intervals include Overworld [-64, 320), space [-384, 640), and orbital
altitude 46,528. The shared adapter is wired into ship weapons, personal weapons, and physical projectiles.

A second defect used `AABB.clip(...).orElse(start)` for unreadable cells. Exact endpoint contact could be reported
at the muzzle, and a cell touched only while departing its face could block the shot behind itself. Inclusive slab
entry now distinguishes endpoint entry 1, starting inside entry 0, and a face being left without entering it.

## Confirmed diagnostic defect: Nullstar admission and results

The Nullstar fire branch discarded the launch registry's result and did not register its admitted round with
`FireResultLedger`. A valid seat command could time out as UNRESOLVED while its projectile flew, and a terminal
event could find no matching flight.

The firing system now reports the real admitted `ProjectileState` synchronously through a default shot-observer
callback. The existing bounded ledger registers its actual session incarnation, command sequence, mount, and
projectile identity before projectile advancement in the same server tick. Registry refusal uses the existing
honest UNRESOLVED policy; resource charging is unchanged. Observer failures remain isolated.

Manual Nullstar fire is covered. The existing generic-bank exclusion is preserved and tested through SPINAL,
FIRE ALL, and the generic mount selector. Ordinary launcher/flak behavior is covered by existing regressions.
Delayed Nullstar wave-damage attribution is not added: its wave cause reference differs from an ordinary
projectile damage reference. Contact can still settle as UNRESOLVED without matching committed damage. No launch,
contact, or scheduled wave is presented as a committed damage amount.

## Confirmed presentation defect: first snapshot before the known launch

The first periodic snapshot previously inferred its prior point by subtracting current velocity over a whole
cadence. Accelerating projectiles could therefore draw behind their known launch point. The real LAUNCH packet
already carries an authoritative position.

The client now retains a bounded, expiring first-launch anchor and uses it only for the first interpolation
segment. It creates no body before a periodic snapshot. Mid-flight entries without a usable launch retain the
existing bounded fallback. Later movement is not clamped to the launch point, so guidance remains free to turn.
Terminal events and reset clear state. Retained first-arrival markers prevent duplicate events from renewing
consumed/expired anchors, and late launches preserve the established track-eviction order.

## Verification completed before PR publication

These counts describe overlapping suites; they must not be added as unique test counts.

| Check | Result | Evidence |
| --- | --- | --- |
| Unchanged pinned source baseline | 283/283 passed | [baseline](results/baseline.txt) |
| Combined production overlay: 673 actual source/test files | 384/384 passed, no skips | [combined](results/combined.txt) |
| Actual dedicated-server Minecraft geometry: 7 regressions and 8 independent probes | 15/15 passed | [terrain](results/terrain-server.txt) |
| Revised client: 51 existing, 45 added, 4 independent lifecycle tests | 100/100 passed | [client](results/client-lifecycle.txt) |
| Real packet encoding/decoding and client ingress | 18/18 passed | [ingress](results/client-ingress.txt) |
| Real Nullstar handler/registry/ledger plus existing bank suites | 73/73 passed | [Nullstar](results/nullstar.txt) |
| Additional ordinary launcher/flak/guided/lifecycle regressions | 35/35 passed | [projectile regressions](results/projectile-regressions.txt) |

Terrain probes include all six faces, negative chunk boundaries, both world-limit signs, endpoint-only contact,
DDA epsilon overshoot, diagonal corners, and 10,000 seeded cases against an independent plane-crossing oracle.
The actual dedicated-server jar and bundled dependency hashes were verified. The domain altitude cases use the
known-empty terrain port to verify nine projectile tunings plus independent hull/shield contact; the separate
Minecraft helper tests establish the real height classification.

The Nullstar integration starts at the actual admitted-command handler and does not manually seed the ledger's
in-flight map. It covers successful admission, real capacity refusal, same-tick WorldDud, natural range expiry,
terminal callback settlement, distinct seats/session incarnations, observer exceptions, and seatless automation.
The interception case drives the committed callback seam, not a live point-defense targeting session.

### Tests that detect the prior defects

- Removing the height guard fails 3 of 7 submitted terrain cases.
- Restoring the old unreadable-entry fallback fails 2 of 7; both old behaviors fail 5 of 7.
- Ignoring usable launch anchors fails 36 of 96 existing/new client tests; all 51 older track tests still pass.
- Restoring the exact old WeaponSystem, with the new interface/ledger retained for compilation, fails 9 of
  11 new Nullstar integration cases. Bank exclusion and seatless automation remain passing controls.

These are controlled old-path substitutions, not claims that the full old game was replayed.

### Independent reviews and fixes made during review

Three independent review contexts covered terrain/client lifecycle, Nullstar correlation, and production wiring.
The implementer authored all production changes. A reviewer authored the Nullstar integration tests.

The client review found a duplicate launch renewing a stale anchor and a late launch changing eviction order.
Both were corrected, preserved as regressions, and independently rerun. Integration review caught the extraction
removing BlockGetter's import while unchanged explosion overrides still used it; the import was restored and the
full adapter diff re-reviewed. No remaining blocking defect was found within those review scopes.

### Scope of the local runtime

The sparse-source runs compile actual pinned production dependencies, real DamageEngine, repository fake ship
adapters, official Minecraft bytecode, and actual packet codecs. They add no replacement production implementations.
They execute on Java 21.0.13 targeting Java 17 bytecode; this image lacks the Java 17 API fence. The combined
384-test compile excludes the full Fabric adapter and client ingress; separate actual ingress and server-only
geometry runs cover the latter paths partially. None is a complete Gradle/module/Fabric/gameplay build.

The full build and CI status are recorded on the PR. These results do not qualify a rendered live session,
a two-client LAN replay, sustained firing on the owner's customized ships, or a performance improvement.

## Repository reproduction

The new tests live in ordinary repository test source sets. On the pinned project toolchain:

```sh
./gradlew :voidcraft-domain:test \
  --tests dev.voidcraft.domain.station.NullstarFireResultIntegrationTest \
  --tests dev.voidcraft.domain.projectile.ProjectileWorldBlockCollisionTest \
  --tests dev.voidcraft.domain.firecontrol.FireResultLedgerTest \
  --tests dev.voidcraft.domain.weapon.NullstarFireTest

./gradlew :test \
  --tests dev.voidcraft.adapter.fabric.weapon.WorldTerrainRaycastTest \
  --tests dev.voidcraft.client.projectile.ProjectileLaunchInterpolationTest \
  --tests dev.voidcraft.client.projectile.ProjectileTracksTest \
  --tests dev.voidcraft.adapter.fabric.client.projectile.ProjectileClientStateTest

./gradlew build
```

The commands above are repository reproduction commands, not a claim that Gradle ran in the sparse local workspace.
Full build, architecture/format/dependency gates, and relevant runtime smokes remain visible in the PR checks.

## Preserving the original logs

The evidence merge's whitespace check rejected native trailing whitespace in the host log. Two exact-path
`.gitattributes` entries now preserve native bytes and allow blank-at-end-of-line only for those original logs.
No workflow or source-format rule is weakened. A disposable Git repository confirms that both staged blobs still
match the uploaded originals and that ordinary Java trailing whitespace still fails `git diff --check`.

- latest.log: Git blob `0b0a6b79a7398585d461b542dbea878a71f4bd54`, 870,708 bytes.
- launcher_log.txt: Git blob `4095417786b75e08740cd473616001b24cda1568`, 144,467 bytes.
