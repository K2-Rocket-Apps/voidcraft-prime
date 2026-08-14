# Independent review A — GPT-5.6 Sol (bounded work / publication / vacuous tests)

Issued against the Issue #14 working tree before the post-review publication,
queue, and race-test fixes. Brief: game-thread bounds, dirty/ownership
publication, multi-ship allocation, async races, and whether tests can pass
without exercising a real split. Performance wall-clock on `ref-server` was
out of scope; instrument-mode honesty was in scope.

## BLOCKER (at review time)

1. Rebuild restart copied every claimed-network member on the game thread, and
   commit rebuilt spanning trees with a second unbudgeted BFS. One charged
   visit could also scan all incident edges.
2. P4 copied the complete graph before checking `maxInput`, so an oversized
   ship hitch-copied every dirty tick.
3. Mutation left the published view ownership-valid and current; `solvable`
   checked only ownership, so P5 could allocate against a stale topology.
4. Ownership-invalid P4 replaced the published assignment with an injected
   worker result and only flipped the flag. The test asserted `solvable ==
   false` and missed the overwrite.
5. Allocation lookup took only `PowerNetworkId`. Every ship mints from 1, so
   two ships returned the first match.
6. A faulted async job left `inFlight` installed, blocking resubmit.
7. `ThreadPoolJobExecutor` used an unbounded queue; the overload test only
   refused a third registered ship.
8. Mutation-during-rebuild cut a ring tree-edge that left the graph connected,
   then added an isolated node. Losing split remnants could still pass.
9. Cancel ran before the worker started; unload had no in-flight job.
10. Evidence lacked worst-case split, async elapsed, and a durable memory
    metric framed as such. Heap/JMH allocation and absolute P4/P5 remain
    blocked on `ref-server`.
11. No isolation/provenance interface for a node omitted from the published
    assignment.

## SHOULD-FIX (at review time)

- Prototype codec lives in `voidcraft-domain`; the ADR told Issue #15 to put
  it in `voidcraft-persistence` without saying the prototype stays in domain.
- Randomized oracle compared only at the end and omitted edge damage, zero
  capacity, and node removal.
- Majority-id test used equal cliques.

## Attacks that did not work

Half-split publication (commit requires `done`). Majority inheritance already
read assignment before unassign. Checksums ignore network ids. Oracle and
incremental engines use separate graphs. Workers rebuild from immutable
snapshots. Long-loop fixture removes the non-tree closer first. No Valkyrien
Skies types or allocation solver in the power packages.

The implementing tree closed (1)–(9) and (11) and the SHOULD-FIX items by
execution: unfinished-work unions a representative rather than the member
set; spanning-tree edges are recorded during the budgeted BFS; live `size()`
is checked before snapshot copy; published views carry `dirty`; ownership-
invalid drains keep the existing assignment; allocation is `(ShipKey,
PowerNetworkId)`; fault drains clear `inFlight`; the worker queue is bounded;
mutation-during-rebuild cuts a bridge under a pending rebuild; cancel waits
for `running()`; unload races an in-flight worker; `PowerIsolationCause` is
on the view; randomized checksums compare every drain; majority uses 8 vs 3.
Instrument-mode persist bytes, visit percentiles, worst-case split visits,
idle cost, and async elapsed are recorded; absolute phase budgets are not
claimed.
