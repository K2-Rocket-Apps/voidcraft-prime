# Collision range implementation plan

> **For agentic workers:** Use superpowers:executing-plans for inline implementation, followed by independent review.

**Goal:** Complete issue #659 with a reusable dedicated-server collision range and falsifiable evidence.

**Architecture:** The existing developer gateway admits commands; pure parsing and fixture layouts live behind the
Ship API boundary. A developer-only VS adapter uses the existing assembler and teleport command, and taps immutable
physics observations into a bounded queue. The composition root records game-tick block digests and drains telemetry
to bounded reports. No damage or contact-witness algorithm is introduced.

**Tech stack:** Java 17, Minecraft 1.20.1, Fabric, VS 2.4.11, Gradle 8.12, Python standard library, Bash.

**Spec:** Issue #659 and `docs/design/collision-destruction-master-plan.md` sections 16.2 and 16.4.

## Global constraints

- Developer flag and permission level 4; a client is only a camera or physics activation participant.
- Never mutate supplied ships' blocks. Own fixtures, ships and newly acquired chunk tickets are reset explicitly.
- Record measured outcomes, including instability and missing data. Never smooth or manufacture physics.
- No capital-ready claim while #599 is open. No A1/A2 witness invented here.
- Scripts share Gradle outputs and must run exclusively.
- Owner authorizes implementation, PR into develop, merge after green CI, and closure only on full acceptance.

## Review focus

- Malformed/non-finite commands and ambiguous numeric ship targets must fail before mutation.
- Recorder overflow, stale incarnations, absent physics and truncated files must fail the judge.
- Reset must not delete someone else's ship, terrain or previously forced chunks.
- Contact-speed assertions must use observed pre-impact samples, not launch values.
- Three repetitions must each pass independently; report their measured spread.

## Tasks

- [x] 1. Add failing parser/layout tests, execute them, implement pure commands and deterministic terrain layouts.
  Files: domain `collision/CollisionCommand.java`, `CollisionFixtures.java`, corresponding domain tests.
- [x] 2. Add motion/fixture port and bounded telemetry tests. Implement VS adapter using the existing teleport seam;
  tap every selected body's physics observations without consuming the production bridge. Add recorder and command
  integration, including cleanup, bounds, refusal reporting and cost measurements. Verify targeted JVM tests.
- [x] 3. Write judge tests with missing, corrupt, wrong-speed and changing-digest evidence; execute red, implement the
  judge and smoke driver. Exercise drop/rest(10,000 ticks)/miss/speeds(5,10,30,100) three times, command/fixture
  coverage, optional Xvfb camera, and seeded half-speed defect. Add gate-failure entry.
- [x] 4. Document commands, report schema, tolerance, measured variance/cost and environment. Update AGENTS/README
  where this work changes their claims. Independently review the branch; fix findings and rerun relevant checks.
- [ ] 5. Push and open a PR to develop before the final local checks (owner's AGENTS rule), attach it, then run
  `./gradlew build checkFormat checkArchitectureSources checkArchitectureBytecode`, dedicated-server smoke and live
  range. Inspect CI for the current head; merge only green, verify merge and close #659 only if fully done.

## Execution ledger

- Initial checkout clean at develop `3a50d976`; working branch `feat/659-collision-range`.
- Ruling: use the existing issue/design as the scope, implement inline, and reserve one independent reviewer as
  required by AGENTS.md. No additional owner tuning decision is needed for this measurement-only tooling.
- Ruling: a non-rendering connected participant is required for motion even when framebuffer capture is off;
  documented pinned-engine behavior in `helm-flight-smoke.sh`. Optional real-client camera remains separate.
- Targeted verification: 11 new JVM tests (parser/layout/launch/queue/writer) and seven Python judge tests pass.
  Scoped command: `./gradlew :voidcraft-domain:test --tests '*Collision*Test' :test --tests '*Collision*Test'`.
- Initial baseline command overlapped a second Gradle invocation and invalidated model outputs; the sequential
  scoped run compiled successfully. All subsequent Gradle verification is exclusive. A first broad `test` selector
  applied the collision filter to unrelated subprojects and failed with "No tests found"; corrected to `:test`.
- Live exploratory runs exercised all original commands/fixtures. Drop and miss physical assertions passed; the
  initial speed10 run measured 10.000000 m/s. Final runs use a larger game-tick window because physics/game clocks
  are independent. No missing per-body steps were found in the live traces.
- Independent review found and drove fixes for disappearing physics coverage, unsupported landings, intra-game-tick
  missed overlaps, axial-versus-total speed, stale fixture cleanup, direction-selected digests, angled launch
  geometry, moving-target transverse proximity and source-copy provenance. Regression tests retain these cases.
- Final full verification and three-repetition runtime evidence remain pending; do not close #659 before these pass.
- Final-driver CI passed every job. A complete live sequence passed physical/command assertions but rejected one
  miss capture: game ticks caught up 116 to 161 between adjacent physics steps. The evidence lacks a wall-clock
  timestamp, so its strict failure is preserved. Schema 2 adds monotonic publication/end timestamps, retaining
  equivalent one/two-second coverage limits and strict legacy judging. Fresh CI/live verification is required.
