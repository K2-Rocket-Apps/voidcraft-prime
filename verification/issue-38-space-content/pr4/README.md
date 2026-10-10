# Issue #38 slice 4: measurements

The evidence behind ADR-0109's "Slice 4: measured budgets". Nothing here is part of the mod. Each part says what it measured, on
which machine, by which command, and what it does not show.

| Path | What it is | Command |
|---|---|---|
| `bench/` | The benchmark harness (`*.java.txt`, compiled into a scratch directory against the classes `./gradlew classes` built) and its raw output: `bench-state.txt` (the durable object-state table at 0, 1k, 10k, 65,536 and 262,144 records: snapshot, encode, write, load, decode, heap), `bench-activation.txt` (1, 8, 32 and 64 active objects at both block budgets: the pass, the ticket renewals, the placer, the heap), `bench-interest.txt` (1, 10 and 50 observers at 100 m/s through the default pack and a belt at the densest the format allows: the cost of `observe`, the bytes a second and in the worst tick against ADR-0003) and `bench-churn.txt` (200 approaches and departures: residual tickets, records, heap) | `verification/issue-38-space-content/pr4/bench/run-bench.sh state\|activation\|interest\|churn\|all` |
| `r710/` | The framework on the reference server (the Proxmox VM ADR-0003 names, in its own directory and port), one real client, at 0, 32 and 64 active objects, while building, while standing, while an observer flies at 100 m/s, and after they leave: `summary.txt`, the saved answer of every `space stats` and `space activity`, the GC log and the host's load before and after | `scripts/space-content-r710-run.sh` |
| `matrix/` | The renderer matrix on this machine's real GPU: vanilla, vanilla with Sodium, vanilla with Sodium and Iris (shaders off): screenshots, framebuffer hashes, frame times, the loader's mod list, the GL renderer string, graphics settings, render distances 2 and 32, a resource reload, window resizes, and positions at x = 2,000,000, z = 2,000,000 and x = 29,999,000 | `scripts/space-renderer-matrix.sh` |

**How the benchmark numbers are taken.** Each timing is a warm-up of 20 calls and then 51 calls each timed alone with
`System.nanoTime`, reported as the best, the median and the 95th percentile; the JVM is the machine's JDK 17 with a fixed 2 GiB heap
and the throughput collector. The harness drives the real `SpaceSkyService` (the object the server runs) over a fake world whose
block writes are hash-map inserts, so the numbers are the framework's own cost and not the engine's: the engine's cost of a block
write and of a chunk ticket is what `r710/` measures.

**What none of this shows.** A software-rendered run (Xvfb) proves correctness and never frame time. The reference server is a VM
shared with other users, so its numbers carry the host's load, which `r710/summary.txt` records before and after. The frame times
in `matrix/` are one machine's and are observations, not a budget. ADR-0060's rule holds: no shader pack is claimed, and none is
loaded.
