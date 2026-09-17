# Issue #36 — Target locks, guidance quality, EWAR degradation, and bounded spoofing

Evidence for [Issue #36](https://github.com/CrazyMan28/voidcraft-prime/issues/36), accepted as
[ADR-0040](../../docs/decisions/0040-target-locks-guidance-quality-ewar-and-bounded-spoofing.md).

## What was built

ADR-0036 built guided weapons around a `LockQualityProvider` port and said what fed it was out of
scope. ADR-0039 fed it with real knowledge. Both named this issue as what comes next, and between
them they left three things undone that this issue closes.

| Piece | Where |
|---|---|
| Lock state machine, causes, tuning, pure progression math | `voidcraft-model/.../lock` |
| Lock records, registry, system, causal events | `voidcraft-domain/.../lock` |
| Electronic-warfare vocabulary, emitter maths, interference bands, spoof bounds | `voidcraft-model/.../ewar` |
| Emitter component types, codec, runtime heat, field, spoof projections | `voidcraft-domain/.../ewar` |
| Guidance by belief, and proportional turn degradation | `ProjectileMotionMath`, `ProjectileSystem` |
| Point defense reading a real track quality | `PointDefenseSystem` |
| Guidance quality from a lock, with a capped unlocked fallback | `KnowledgeLockQualityProvider` |
| Science's emitter control and Tactical's release | `EwarModeHandler`, `TargetReleaseHandler` |
| Lock and interference projection, codec, projector, console | `voidcraft-contract`, `voidcraft-replication`, `voidcraft-client` |
| Permissioned lock inspection | `voidcraft-diagnostics/.../lock` |

## Commands run, and what they reported

*Filled in at merge, from the final verification pass. Every row states the exact command and what
it printed; nothing is recorded here that was not actually run.*

## One environmental caveat, stated plainly

Every Gradle command in this record was run with `--dependency-verification=off`, because forty
`net.fabricmc.fabric-api` artifacts no longer match the sha256 pinned in
`gradle/verification-metadata.xml`. **An unmodified `origin/main` checkout fails identically in this
container**, which was confirmed before any change was made on this branch, so the drift is
pre-existing and is not something this branch introduced.

The pins were *not* rewritten. `AGENTS.md` forbids `--write-verification-metadata` outside the
deliberate update flow, and doing it inside an electronic-warfare issue would be exactly the
unrelated change the working agreement prohibits. The consequence is that **the artifact-checksum
half of dependency verification is unverified locally and has to pass on CI or the real runner**.

Issue #35's own evidence recorded this same drift and said it needs its own issue; it still has no
issue, which is noted here rather than quietly fixed.

## The acceptance criteria, and what proves each

*Filled in at merge, one row per criterion, naming the tests that prove it.*

## What this issue deliberately did not do

Stated here rather than left to be discovered, because each is something an incautious reading
would call a silently reduced criterion.

- **No Minecraft block is registered for either emitter type.** No gameplay component type in this
  repository has one: weapons, launchers, point defense, shields, thrusters and sensor arrays are
  all installed through the `/voidcraftdev` fixture rig, and blocks are the open #127–#133 epic.
  Registering them here would be that epic's scope arriving inside a sensor-warfare issue, and
  `ClientAssetCompletenessTest` only governs blocks and items that are actually registered.
- **The proximity fuse still reads truth.** A fuse senses the hull it is passing, not the crew's
  opinion of where that hull is. Routing it through belief would let a decoy detonate a warhead in
  empty space, which is a way of making spoofing damage a real ship — exactly what the issue's own
  non-goals rule out.
- **A decoy is never distinguishable on the wire.** There is no "this contact is spoofed" flag at
  any tier or role, because that is the answer the whole subsystem exists to withhold.
  Counter-detection is a policy on who stops being fooled, not a disclosure to whoever is.
- **Balance is not final.** Every threshold, clock and multiplier is a tuning record with an
  explicit invariant, so retuning is a table edit; none of the shipped numbers is claimed to be
  correct, only to be internally consistent and to satisfy the invariants asserted about them.
