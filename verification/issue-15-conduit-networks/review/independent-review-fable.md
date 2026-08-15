# Independent review — Claude Fable 5, separate agent context (lifecycle seams / authority / honest evidence)

Issued against commit `b320f99`, the Issue #15 implementation, before the
post-review fixes. Brief: event-ordering and lifecycle seams, epoch handling,
authority and rate limiting, persistence reconciliation, replication
disclosure, bounded work, and whether the shipped tests actually prove the
claims they are cited for. The reviewer verified findings by reading the code
paths end to end and, for findings 1, 2, 4, and 5, by writing and executing
throwaway JUnit probes that were deleted afterwards.

## MAJOR (at review time)

1. A persisted graph node whose component no longer existed was adopted on
   reload, conducted forever, and could bridge two networks no physical
   conduit backs. `rebuildFromRegistry` only swept live records; nothing
   removed a node without one, and the phantom was re-persisted. Probe: three
   saved conduits restored against a registry missing the middle one reported
   one network of three nodes where physics says two networks of one node
   each. The shipped round-trip test restored into an empty registry, so the
   hole was structurally invisible.
2. Admission capacity was a one-way ratchet: only RETIRED released a
   scheduler slot, bootstrap's tier S capacity is 33, and a refused ship was
   retried only on its own next lifecycle transition. Probe: 33 admitted
   ships, all unloaded, still blocked ship 34 indefinitely; suspended ships
   also kept their full graphs resident.
3. The de-raced cancel test cancelled before `run()` started, so the
   cooperative mid-loop cancellation check of ADR-0012 D5 was exercised by no
   test, and the test name claimed more than it proved.
4. `PowerInspector.bottlenecksOf` used the edge-local `conducting()` only, so
   an edge into a damaged node still contributed its capacity to the
   surviving network's bottleneck — wrong exactly when damage, the primary
   use case, is present. Probe: a 16/16/2 line with the weak endpoint damaged
   reported bottleneck 2 for a network whose only conducting edge carries 16.
5. The per-tick rate limit counted only successful commands; an authorized
   actor could issue unbounded failing commands (unknown breaker, wrong
   epoch, non-breaker) that each performed validation work without ever
   tripping `RATE_LIMITED`. Probe: 1,000 failing commands in one tick, zero
   rate-limited.

## MINOR (at review time)

6. Bootstrap composed the journal-less `PowerNetworkSystem` constructor, so
   switch commands and the CRITICAL admission-overload entry were journaled
   nowhere in production; `PowerCommands` itself is not composed (no ingress
   exists yet).
7. One corrupt power file unstaged every ship's graph, while `install`'s
   javadoc claimed per-ship degradation.
8. A checksum-valid frame whose inner `PowerGraphCodec` schema was newer was
   misreported as corruption rather than an unsupported version.
9. The inspector's "bounded" sweep copied the whole edge list before the cap
   applied — an O(E) allocation on a mega-ship per inspection.

## Probed and cleared

Epoch convergence on multi-step jumps; `setBreaker` handle checks staying
aligned with scheduler epochs; RECONCILING invalidation and recovery;
`addComponent` idempotence including attribute drift; combined
capacity-plus-switch breaker updates; stale-cell protection in the cell
index; replication carrying no member/cell/route data and session-local
tokens only; no per-tick whole-ship work; sequence-on-failure semantics;
module edges under both architecture gates.

## Verdict

The incremental machinery, oracle-equality evidence, and disclosure posture
were judged genuinely solid; the slice failed at its lifecycle seams.
Findings 1 and 2 were named as blockers for the "restart reconciles" and
"authoritative" criteria; findings 3–5 as honest-evidence repairs.
