# Thruster-only develop integration

Owner-approved extraction from the October 14 laptop preview, related to #426 and #157.
Only flames, deposited wakes and their supporting origin/codec/audio lifecycle integration
are included. There are no model, texture, blockstate, physics, registry or bridge changes.
The machinery PR #459 remains separate; this slice closes none of the broader visual issues.

The jet uses 36 quads per burning nozzle, with a stepped colored body, short hot core,
drifting bright fragments and frayed tips. Alpha bodies sort back to front before additive
cores. Visible nozzle families choose cyan, purple, mint or orange. Genuine server-published
burns deposit fixed world-space history; eight tracks of at most 64 points expire after
120 ticks. Two Hermite pieces and two layers per span produce thin fading sky streaks.
The geometry ceiling is 5,472 quads per world render, not a measured GPU/frame budget.
See [ADR-0119](../../docs/decisions/0119-layered-nozzle-jets-and-deposited-exhaust-wakes.md).

Develop's legacy plume projector rejects large raw shipyard coordinates. The required
supporting fix keeps a bounded quarter-grid publication origin with each ship's samples,
through projection, interest, codec, client fades, geometry and audio. It does not move an
actuator, change allocation or alter force. The dedicated `voidcraft:thruster_v2` channel
prevents old-layout peers from misreading the new header. Both sides need this revision for
exhaust presentation; saves require no migration. See
[ADR-0114](../../docs/decisions/0114-explicit-thruster-plume-publication-origin.md).

## Verification

The extraction was locally qualified on develop `bfc6de34018c9cbb3399a230ba645c5be9d14f1b`.
It was then rebased without conflicts onto `adbb45fe5a2b1b9803c7f68fb05f622f03b2dede`;
[#497](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/497) checks that combined revision.
Independent GPT-6.1 Sol review found the missing origin, producer/codec and audio prerequisites
in the first extraction; its client compilation failed on those missing APIs. Earlier
independent reviews of the effect itself found OFF continuity, alpha ordering, aggregate
palette loss and collapsed reversal tangents; each was fixed and executed with regression
tests. The integration adds explicit legacy-channel/version refusal regressions.

Commands on the isolated candidate (JDK 17, Windows):

```text
.\gradlew.bat build --offline --console=plain
.\gradlew.bat :test --tests '*ThrusterPlumePacketTest.legacyAndExplicitOriginPeersUseDisjointNegotiatedChannels' --tests '*ThrusterPlumePacketTest.unversionedTrafficAndTheEarlierOriginVersionAreRefusedAndDrained' --offline --console=plain
```

The full build passed in 12m 15s: 2,878 tests, zero failures, errors or skips. Its local log
is `build/thruster-only-approved-build.log`. The PR records separate CI results.
The full build includes unit tests, client/common
compilation, format, source/bytecode architecture, selected dependency pins, lifecycle/force
evidence and asset gates. The repository's existing CI also checks dedicated-server and
real-client startup and shield-boundary regression behavior.

## Historical source-preview evidence

`source-preview/` preserves two native 2560x1440 RTX 4070 Laptop photographs and original
log/host provenance from `capture-issue426-20261014T223331Z-40051729`, world
`thruster-vfx-review-20261014T223331Z-fb30a633`. These show the owner-reviewed effect in the
larger source sandbox, which also contained unmerged machinery models. They are historical
source-preview evidence, not an isolated-candidate runtime or performance qualification.
The prototype used the earlier origin wire format; this candidate separates its channel.

The main engine burned at real production magnitude 1.0 and moved 83.687827 metres. A real
turn produced non-collinear continuous deposited points; reload cleared old history; an
actual idle command expired all wake points in 136 ticks. The wide flight photo shows thin
fading sky trails. The final owner photo shows the normal HUD and large mint lift jets.
The source harness then became inert and left the owner in fullscreen Creative control.
No synthetic burn packet, velocity or transform was injected. Existing owner Minecraft and
uncommitted source work are preserved during this extraction.
