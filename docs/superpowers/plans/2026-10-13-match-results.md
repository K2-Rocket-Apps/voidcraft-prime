# Match results implementation plan

> **For agentic workers:** Use superpowers:executing-plans or subagent-driven-development.

**Goal:** Complete #319 through a reviewed PR into develop, verification and issue closure.
**Architecture:** A bounded observational ledger feeds one immutable result. A public projection
owns the wire and client screen; an atomic JSON store owns durable records. MatchRuntime owns
publication, timings and cleanup, preserving the existing outcome rule.
**Tech stack:** Java 17, existing Fabric transport, JDK-only inward modules, existing Gradle pins.
**Spec:** ../specs/2026-10-13-match-results-design.md

## Global constraints

- One official kill per ship; assist window 1,200 Voidcraft ticks; subsequent disables separate.
- Four ships, 64 actor histories, 32 participant UUIDs; public packet at most 12,288 bytes.
- No extra simulation, client authority, enemy internals, dependency or lock changes.
- One GPT-6.1 Sol branch reviewer after implementation, before merge; lighter implementers use Luna.

## Review focus

- A reset or fault must not lose the record or resend/mutate frozen combat totals.
- Unrelated power starvation must not reward the last person who merely hit the shield.
- Human/NPC handover must preserve both occupants' time and identity.
- Maximum rosters and long UTF-8 names must still fit the wire and screen.
- A corrupt record, full writer queue or restart must remain diagnosable and preserve files.

## Tasks

1. Shared immutable model, public codec, Fabric send/receive and scrollable screen.
   Files: new model/match/MatchResults, contract/match/MatchResultsProjection and MatchResultsCodec;
   Fabric match networking and client screen. Tests: schema bounds, immutability, maximum encoded
   size, malformed bytes, public projection excluding identities. Establish the red test before code.
2. JDK-only JSON record codec and bounded serialized atomic store in persistence/match.
   Tests: exact round-trip, malformed/newer schema refusal, retention, replacement and restart.
3. Production MatchLedger in domain/match; observation hooks for shots/launches, station leases and
   repair commits. Tests: exact conservation, refused/friendly/unrelated exclusion, 60 s assists,
   repeated disables, repaired capability, destruction, immutable snapshots and reset bounds.
4. MatchRuntime end/reset hooks and production composition; history command on MatchControl.
   Tests: normal, failed, aborted, abandoned and shutdown records, both recipients, fresh UUID per
   run, final reset duration and no state carried to the next match.
5. Client capture/two-client harness and Endeavour-versus-eight event-cost fixture. Update
   docs/fleet-battle.md and record measured verification with exact commands and runtime context.
6. Full gradlew build, appropriate live gates and independent GPT-6.1 Sol branch review; fix every
   material finding and re-execute checks. Push, create/attach PR with base develop, wait for all CI
   checks, merge and close #319 only after every acceptance criterion is verified.
