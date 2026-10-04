# ADR-0104: Survival and Battle realms, and distributed player handoff

- **Status:** **Proposed**. The distributed handoff is a target contract; no live cross-backend state transfer has been verified.
- **Decision date:** 2026-10-03
- **Owning issue:** [#349](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/349)
- **Related work:** [mod handoff adapter #350](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/350), [Laravel journal #5](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/5), [gateway adapter #4](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/4), [player vertical slice #5](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/5), [Survival integration #355](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/355), [Battle topology #333](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/333)
- **Companion:** [cluster architecture proposal](../architecture/VOIDCRAFT_ARCHITECTURE_PROPOSAL.md)
- **Verification:** The state-machine, crash, reconnect, and realm-isolation fixtures below are required before acceptance; none is claimed here.

## Context

A Velocity backend switch moves a connection, not necessarily the player's durable inventory, location, or game authority. Survival and Battle intentionally share a web identity but have different game state. A handoff must give one backend authority for realm-scoped player state at a time and leave a recoverable result when the gateway, source, destination, or database stops mid-flow. The existing single-server Battle alpha (#335) can proceed independently; #333's measured topology comparison is unchanged.

## Proposed realm boundary

The Laravel account module owns web identity and verified Minecraft UUID links. **Survival** owns shard location, player inventory, cargo, credits, faction reputation, and persistent ship relationships under the approved economy/identity ADRs. **Battle** owns match participation, loadout, rating, and results under Battle rules. A realm switch does not copy inventory or credits into Battle or back into Survival. An explicit future conversion rule would need a separate issue, ledger, anti-abuse policy and tests. The authoritative game backend decides gameplay outcomes; Laravel persists authenticated coordination and accepted result events; Velocity cannot invent a reward or win.

## Proposed player-transfer transaction

`TransferId` is a stable idempotency key scoped to the player UUID, realm, source shard/epoch, destination shard/epoch and schema/content versions. The durable journal has `REQUESTED -> DESTINATION_RESERVED -> SOURCE_FROZEN -> SNAPSHOT_DURABLE -> DESTINATION_READY -> COMMITTED -> DESTINATION_ACTIVE -> FINALIZED`, with `ABORTED` allowed only before `COMMITTED`. A journal row stores each transition, correlation ID, source/destination identities and epochs, snapshot length/digest, route revision and outcome. Duplicate requests return the prior state rather than allocating a second destination.

For v1, the source snapshots **only the selected realm's** player state into a versioned bounded payload. The provisional cap is 8 MiB; oversized, corrupt or unknown-major-version data refuses transfer and leaves the source authoritative. The control plane stages bytes durably with length and SHA-256; the destination validates exactly those bytes, UUID, realm and compatibility before READY. Only then may the control plane compare-and-swap the route and player authority. Prior to `COMMITTED`, the valid source remains authoritative and reconnect goes there. After `COMMITTED`, the destination is authoritative even if Velocity has not switched or acknowledged; reconnect goes to it or waits for its fenced recovery. No path returns to the source merely because the gateway died. Terminal staging bytes remain for a bounded recovery period and are deleted by a documented retention job; the audit row lasts according to policy.

Source station/control leases are revoked at freeze; destination gameplay resumes only after activation under its current epoch. A crash before commit may abort and unfreeze only if the source lease is still valid. A crash after commit cannot recreate a second active player on the source. Repeated route messages, connect attempts and ACKs are idempotent. An unavailable destination after commit is a visible recovery state, not a reason to silently roll back the decision.

## Alternatives considered

- **Gateway-only switch:** rejected as a state and inventory authority handoff.
- **Copy a complete Survival profile into Battle:** rejected because realms have separate progression and anti-abuse rules.
- **Hold player state only in Velocity memory:** rejected because gateway restart would erase the decision.
- **Always roll back on destination failure:** rejected after commit because it would create two possible authorities.

## Acceptance evidence required

The owning issues must deliver a field-by-field realm snapshot matrix; versioned DTO and error fixtures; tests for duplicate `TransferId`, wrong UUID/realm, stale epoch, unknown schema, oversized payload and digest mismatch; and fault injection before and after the route CAS at every journal transition. A two-JVM live slice must show inventory invariants, reconnect target, operator lookup by `TransferId`, route latency, snapshot bytes and voice interruption. Independent review must verify one authoritative player in every reachable state. No ship transfer is implied by a successful player handoff.
