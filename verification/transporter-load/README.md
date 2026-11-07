# Transporter load on a headless server

`scripts/transporter-load-measure.sh` is plan section 20.1 and T14's live measure of what the transporter's own server
work costs a tick. It reads `TransporterTickTimer`, which sums the P3 demand, P6 step, P7 resolve and P8 commit calls
of every ship each tick, through `/voidcraftdev transporter <ship> stats`. No client is involved. The console views, the
command ingest and the work after P8 (recalls, sensing, site walks, saves) are not in that figure.

```
scripts/transporter-load-measure.sh [ships, 1 to 6] [bastion|strake|endeavour]   # needs JDK 17
TLM_IDLE_SECONDS=60 TLM_OUT=<dir>
```

## What it measures, and what it does not

- **Measured: the plan's idle row.** "Server tick, transporter total, 8 idle installations: p95 at most 0.1 ms",
  PROPOSED. The script uses as many installations as ships spawned: one per ship, up to six.
- **Not measured: 16 simultaneous operations** (4 Bastions by 4 pads). An operation needs passengers on its pads, and
  a headless server has no players. That row is `TransporterTickCostTest` in process; measuring it live needs
  clients.
- **Not decided here: the budgets.** Plan 20.1 decides them on the reference server (the R710). A number from any
  other host is labelled with it and decides nothing.

## Run (2026-11-07, this session's VM, 4 Bastions, `vm-bastion-4-summary.txt`)

The host was a cloud VM with 4 vCPUs (Xeon, 2.10 GHz), shared with this session's other work.

| Window | Ticks | Mean | p50 | p95 | p99 | Max | Over 2 ms |
|---|---|---|---|---|---|---|---|
| 60 s idle, 4 installations | 197 | 0.232 ms | 0.229 ms | 0.318 ms | 0.402 ms | 0.491 ms | 0 |

- **The budget: NOT MET on this host.** Four idle installations cost a p95 of 0.318 ms against the PROPOSED 0.1 ms for
  eight.
- **The host was overloaded.** The server managed only 197 ticks in 60 s, about 3.3 a second, and logged "Can't keep
  up" up to 237 ticks behind. Each tick's transporter work ran on a starved CPU, so this figure overstates the cost.
  The run on the reference server, which decides it, has not been made.
- **For the owner.** If the reference server's figure also misses, plan T14's acceptance asks for the miss to be
  recorded in ADR-0152 with its cause. The cause has not been profiled yet.
