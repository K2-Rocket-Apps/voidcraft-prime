# ADR-0153: Transport journal, recovery policy, and the at-most-once relocation rule

- **Status:** **Accepted**, 2026-11-05 (the owner approved the plan in the session that built this record; decision
  D-16 takes its recommended default). Numbers are PROPOSED unless stated as fixed.
- **Plan:** sections 19.1–19.6. Phase T0 ([#570](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/570)); implemented in T3
  ([#573](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/573)). Placeholder: ADR-T2.

## Context

A player is one entity whose position, inventory and health are saved together in one player-data file. Minecraft
saves it at logout and at autosave. A transport must never produce two copies of anything, must never move a player
twice for one operation, and must not stall the server thread on disk I/O: the last documented reference-server
measurement (ADR-0003) is 23–35 ms for a synchronous 4 KiB write on its former spinning disk, and the owner reports
the server has since moved to SSDs (re-measured by experiment X-12 in T3).

## Decision

1. **At most once per actor.** In P8 the committer records `(operationId, actor)` in an in-memory marker set
   *before* calling the actor port, skips any move already marked, and never retries a failed move. A group is not
   atomic across actors; each is validated in P7 and moved in P8 independently, in a fixed order.
2. **Journal records.** `INTENT(op, epoch, kind, installation, actors, anchors, tick)`, `COMMITTED(op, actor, tick)`,
   `SETTLED(op, outcome, tick)`. No inventory, NBT, health or any player data, ever.
3. **Files.** `<world>/voidcraft/transporter/journal/<epoch>-<segment>.log`, append-only, length-prefixed records with
   a CRC32 each; a torn tail record is ignored; an unreadable segment is renamed `.unreadable` (the
   `MatchArenaLedger` convention); fully settled segments are deleted.
4. **Durability off the server thread.** One daemon writer thread owns the files and receives immutable records over a
   bounded queue. `INTENT` is written with `FileChannel.force(true)` and acknowledged back to the server, which reads
   the acknowledgement in P6. An operation commits only with the acknowledgement; without it by tick 28 it aborts before
   commit (`JOURNAL_NOT_DURABLE`). `COMMITTED` and `SETTLED` are written without `force`.
5. **Recovery never replays a relocation.** On start, every `INTENT` without `SETTLED` is settled as
   `RECOVERED_UNCERTAIN` or `RECOVERED_COMMITTED` and nothing is done to any player: the authoritative position is
   the player's saved data. A crash after the move and before the next player-data save therefore leaves the
   passenger at the source (an ordinary Minecraft crash rollback), never in two places.
6. **Operation identity.** `TransportOperationId(UUID, serverEpoch)`; the epoch is a boot counter persisted beside the
   journal, so an id from an earlier boot or match is never accepted.

## Proof required (T3)

`TransportRecoveryTest` injects a stop at `BEFORE_INTENT_ACK`, `AFTER_INTENT_ACK`, `BEFORE_RELOCATE`,
`AFTER_RELOCATE_BEFORE_COMMITTED` and `AFTER_COMMITTED`, rebuilds from the journal and asserts no actor moved twice
or is in two places, no reservation leaked, and every operation settled. `scripts/transporter-crash-recovery-smoke.sh`
does the same live with `kill -KILL` at each point. Experiment X-07 (a player saved aboard a ship whose saved pose
differs after a crash) and X-13 (cost of a targeted player-data save after commit) are recorded with their results.

## Alternatives rejected

Rolling forward on restart (it would move a player whose saved position may already be the destination);
synchronous fsync on the server thread; storing passenger state in the pattern buffer.
