# ADR-0089: Server tick cost of a capital hull's setup

- **Status:** **Accepted**
- **Decision date:** 2026-09-29
- **Owning issue:** #279 (the USS Cosco), under #269
- **Related:**
  - ADR-0003 D7: persistence is never performed inline on the server thread.
  - ADR-0012 D7: the durable power graph.
  - ADR-0069: the Cosco's size.
  - ADR-0085: client frame cost aboard her.
- **Verification:**
  - `PowerPersistenceStoreTest`, with two new off-thread cases.
  - The domain `*Power*` tests.
  - The live runs in `verification/cosco-lag/` recorded below, with a flight recording of the whole
    integrated server.

## Context

The owner pulled the branch at bd813e7, built the Cosco and walked aboard. The physics thread then
logged Valkyrien Skies' `Too many physics frames in the physics frame queue. Is the game stage
broken?` once a second for at least 17 s. The world vanished around them, and the player dropped. The
build before had worked.

That warning means the server thread has stopped consuming what the physics thread produces: the
server tick has fallen seconds behind.

`verification/cosco-lag/capture.sh` reproduced it at bd813e7 on the VM. The probe's watcher started a
flight recording of the client JVM, which runs the integrated server, as soon as the JVM existed. The
recording was then sliced by the setup step the scenario log names.

**Setup took 288 s.** The two earlier runs, before 3c81158 split her grid into two buses, took 193 s and
200 s. The server fell 107 s behind during component discovery alone; runs 6 and 7 fell 67 s and 71 s
behind there.

Where the server thread went, per step (JFR samples of `Server thread`):

| Step | Wall time | What dominated |
|---|---|---|
| Discovery (39,561 components) | 93 s | 90.0%: `PowerTopologyScheduler.withDirty` constructing a `PowerPublishedView` |
| Settle | 84 s | 34%: vanilla chunk ticking. 8.2%: 143 breaker block entities each asking the registry every tick |
| Doors | 16 s | chunk ticking, breakers |
| Bus split | 26 s | 30%: end of tick, including `PowerPersister.saveDirty` encoding her 34k-node graph on every tick it changed |
| Aboard, after setup | — | 22–31 ms a tick; 7.7% of it the breakers |

Three costs, all of them scaling with her conduit count. 3c81158 raised her from 28,375 to 39,561
components, 34,251 of them conduit.

1. **A quadratic in discovery.** Every power graph mutation marked the published view dirty by
   constructing a new `PowerPublishedView` from the old one's maps. That constructor copies and checks
   every node the view names, so each component added cost the whole grid, even when the view was
   already dirty.
2. **A synchronous save of her whole grid.** `PowerPersister.saveDirty` runs on the server thread at
   P10 every tick the graph changed. It snapshots the graph, rebuilds a `PowerGraph` from that snapshot
   to encode it, and writes the file. During discovery and the bus split that was every tick.
3. **Breakers polling every tick.** `PowerBreakerBlockEntity` re-derives its lever from the registry
   every tick: a Valkyrien Skies site lookup and a spatial query. The Endeavour carries one breaker; the
   Cosco carries 143.

A player who walks aboard during those minutes meets a server that is not ticking, which is what the
owner saw.

## Decision

**D1. Marking a published power view dirty, or its ownership valid or invalid, is free when the flag
already reads so.** `PowerTopologyScheduler.withDirty` and `withOwnership` return the same view in that
case. The view is immutable, so the same instance is exactly what a copy would have been. The first
mutation after a publish still builds one view, so the cost is linear in the grid per publish, not per
mutation.

**D2. Power graphs are persisted off the server thread** (`PowerPersister.offThread`, ADR-0003 D7).
- On the game thread, at P10: acknowledge what the writer finished since the last call, then capture
  each dirty ship that has no write in flight and was not captured in the last 20 calls. A capture is
  an immutable `PowerGraphPersistState`.
- The writer, one thread, encodes and writes each capture, and deletes each retired ship's file. It
  works in order, so a retired ship's delete always follows its last write.
- A ship is acknowledged only when its write has finished, and only if its graph has not moved on
  since. A graph that changed meanwhile stays dirty and is captured again.
- A failed write surfaces on the game thread at the next call, as a synchronous save's failure would
  have, and leaves the ship dirty.
- `flush` at server stop waits for the writer, then saves everything still dirty on the calling
  thread. The synchronous constructor remains for tests and tools.

**D3. A breaker's lever is re-derived every 8 ticks, each on its own phase, once it has shown a
state.** The first check, and the one after the block entity loads, are immediate. The lever is
presentation only: the breaker's authority is the power component, which `setBreaker` changes on the
tick it is thrown.

## Consequences

- A capital hull's discovery no longer costs the square of her grid, and her grid is not re-encoded on
  the server thread every tick it changes.
- **Durability.** A crash can lose up to about one second of power topology changes (20 calls, plus the
  write in flight). This is the same window the component registry's writer already has. On reload, the
  graph is reconciled against the component registry as before (ADR-0012 D7).
- **Levers.** A breaker's lever can lag its committed state by up to 8 ticks.
- **Vanilla chunk ticking.** Ticking the chunks her shipyard and footprint keep loaded remains about a
  third of the server thread aboard. That is Minecraft's and Valkyrien Skies' own per-chunk work, and
  this record does not change it.

**Measured.** `verification/cosco-lag/capture.sh` on the VM: 4 CPU cores, no GPU, integrated server,
both build slots held. Before is bd813e7; after is 1ca1c5d (this record's commit plus `ship spawn`,
which is idle unless typed).

| | Before | After |
|---|---|---|
| Setup, command to handed over | 288.5 s | 189.8 s |
| Discovery step | 93 s, 107 s behind | 10 s, 24 s behind |
| Settle step | 84 s | 83 s |
| Doors, then the bus split | 16 s, then 26 s | 17 s, then 24 s |
| Server tick aboard (the probe's `serverMspt` per phase) | 22.2–31.0 ms | 13.4–21.3 ms |
| Client fps aboard (llvmpipe) | 3.95–6.29 | 4.96–8.45 |
| `Too many physics frames` lines | 0 | 0 |

- **Setup is back to its pre-3c81158 length.** The earlier runs took 193 s and 200 s, and she now has
  11,000 more components.
- **The physics-frame warning never appeared on the VM, before or after.** Its physics thread is starved
  of CPU along with everything else. The owner's laptop, whose physics thread keeps producing frames, is
  where the warning shows.
- **Settle is now the longest step.** Her compartment topology and atmosphere mirror catch up while the
  server ticks the chunks she keeps loaded. It is unchanged by this record, and it is the next thing to
  measure.
