# Independent review J — GPT-5.6-Terra (Codex), maximum reasoning effort

- **Issue:** [CrazyMan28/voidcraft-prime#2](https://github.com/CrazyMan28/voidcraft-prime/issues/2)
- **Reviewed artifact:** ADR-0002 **revision 6**
- **Model family:** OpenAI GPT-5.6 (cross-model with respect to the revision 6 author)
- **Mode:** read-only; the reviewer modified no repository file
- **Date:** 2026-08-11
- **Brief:** verify review H's findings, adversarially probe the changed paths, mutation-test the
  suite, and audit documentation honesty

Baseline reproduced independently: **17 scenarios, 335 checks, `RESULT: PASS`**, both boundary
fixtures matching.

> **Transport note (added by the maintainer, not the reviewer):** the reviewer's mutation table was
> truncated in transit after row M15. The rows preserved below are reproduced verbatim; the
> surviving-mutation set is the one the reviewer enumerated in finding J-03. No row has been
> invented to fill the gap.

---

# VERDICT: BLOCKERS

Revision 6 fixes important prior faults, but two changed paths still reproduce permanent starvation
or unbounded live allocation.

## Fix verification

| Finding | Result | Evidence |
|---|---|---|
| H-01 physics replay reset | CONFIRMED FIXED | Alternating `1,2` stale frames caused zero resets; a strict `100..107` run reset safely, stale `1` remained refused, and `108` recovered. |
| H-02 command admission starvation | PARTIALLY FIXED | Static queues and fixed low-id pressure are fair. A changing ready-session set can still starve a persistent target forever. |
| H-03 shared-actor lease revocation | CONFIRMED FIXED | Closing sibling session 100 preserved session 200's lease; stale incarnation claim failed and fresh reconnect claim succeeded. |
| H-04 collapsed supersession acknowledgement claim | CONFIRMED FIXED | ADR C1 and README now call collapsed entries diagnostic accounting, not acknowledgements or payloads. |
| H-05 observer cap | PARTIALLY FIXED | `subscribe` enforces the cap before six queue allocations, but `beginSnapshot` bypasses subscription and cardinality admission entirely. |
| H-06 documentation status | CONFIRMED FIXED | ADR, architecture, networking, technology, and VISION consistently say Proposed / not accepted. |
| H-07 exceeded-bound positive control | CONFIRMED FIXED | Replacing live sweep sizing with zero-sizing was caught by the controlled 65-entry loaded-ships check. |
| G-02a through G-02e, five prior blocker reversions | CONFIRMED FIXED | Mutations for plausibility ceiling, causal drop/resync, global journal cap, global region version, and uncommitted-plan journalling were all caught. |
| G-03, G-05 through G-14 spot checks | CONFIRMED FIXED | Retryable queue refusal, per-command versions, P7 mutation gate, plan guards, malformed payloads, read barrier, stream policies, topology obligations, and residual folding were all caught. |

## New findings

| ID | Severity | Area | File:line | Finding |
|---|---|---|---|---|
| J-01 | **BLOCKER** | Command fairness | `CommandPipeline.java:529` | The cursor is an ordinal into a changing ready-session set. Legal low/high queue churn can select sessions 1 and 100 indefinitely while session 50 remains queued forever. |
| J-02 | **BLOCKER** | Observer boundedness | `ReplicationBuilder.java:133` | `beginSnapshot` accepts arbitrary unsubscribed IDs and allocates a resync queue without checking `maxObservers`. This recreates H-05's post-allocation bound failure. |
| J-03 | MINOR | Verification discrimination | `Scenarios.java:1738` | Four model mutations survived: stale lease claim, stale lease release, open-session replacement cleanup, and collapsed-supersession clearing are not fully exercised. Stock code is correct in these paths. |

## Concrete failures

### J-01 — fair cursor starvation under changing ready sets

The probe directly exercised the private `pollInSequenceOrder` method. Session 50 stayed queued.
Each cycle legally queued one low session command, admitted it, then one high session command,
admitted it.

```text
sequence-order=SET_THROTTLE:1,REQUEST_TARGET_LOCK:2
fair-churn cycle=1 winners=1,100 target-still-queued=true
fair-churn cycle=2 winners=1,100 target-still-queued=true
fair-churn cycle=3 winners=1,100 target-still-queued=true
fair-churn cycle=4 winners=1,100 target-still-queued=true
fair-churn cycle=5 winners=1,100 target-still-queued=true
fair-churn cycle=6 winners=1,100 target-still-queued=true
fair-churn cycle=7 winners=1,100 target-still-queued=true
fair-churn cycle=8 winners=1,100 target-still-queued=true
fair-churn cycle=12 winners=1,100 target-still-queued=true
fair-churn target-backlog=1 next-without-churn=50
```

The first eight cycles are one standard validation budget of 16 admissions, with eight submissions
per decoy session, below the normal per-session limit. Repeating that shape next tick starves
session 50 indefinitely.

Static cases hold:

```text
static-many unique-selected=20 backlog=0 has20=true
desired-only=SET_THROTTLE:1 next=null
```

### J-02 — `maxObservers` bypass through snapshots

Normal admission is correct, including re-subscription and churn:

```text
observer-cap first=true second=false resubscribe=true observers=1 queueSets=1 queues=6
observer-churn attempts=100 max-observers=1 max-queueSets=1 final-observers=0
```

But a `maxObservers=1` simulation accepted 65 baseline snapshots for unknown IDs:

```text
unknown-snapshots complete1000=false buffers-and-scopes=[Finding[field=ReplicationBuilder.resyncBuffer, detail=65 exceeds evaluated maximum 1 (one bounded queue per resyncing observer)], Finding[field=ReplicationBuilder.snapshotInProgress, detail=65 exceeds evaluated maximum 1 (subset of observers)]]
```

`subscribe` is also callable during P9 and affects that same P9 derivation:

```text
subscribe-in-P9 accepted=true observers=1 payloads-same-P9=1
```

That does not itself evade cardinality, so I did not count it as a separate finding. It confirms
there is no phase gate protecting observer registration.

## Other priority probes that held

```text
lease ownerClaim=true siblingClosePreserves=true holder=42 staleClaim=false freshClaim=true oldInc=2 newInc=3
physics alternating-resets=0 post-alternation-accepted=0 strict-resets=1 stale-after-reset-accepted=0 recovery-108-accepted=1
physics-shapes first=1 gap100=1 equal100=0 interleaved-current=1 epochMismatch=2 outOfOrder=1
validation-scope accepted=1 scope-delta=1 throttle=1
version-provenance accepted=2 command-transitions={ship:1=4}->{ship:1=5} | {ship:1=5}->{ship:1=6}
```

This confirms strict previous-index behavior, non-consecutive monotonic physics acceptance,
equal-index refusal, epoch isolation, real validation entry into `withStateReadsClosed`, and
distinct command version transitions.

## Mutation testing

All mutations changed model code only in fresh `/tmp` copies. Assertions were unchanged. Each copy
was compiled with `-Xlint:all -Werror` and run through `Main`.

| ID | Model mutation | Result |
|---|---|---|
| M01 | Remove strict previous-index reset condition | CAUGHT: repeated delivery reset check |
| M02 | Reset watermark to `-1` | CAUGHT: clamp-to-99 check |
| M03 | Change plausibility ceiling from `>=` to `>` | CAUGHT: first-frame ceiling check |
| M04 | Fixed session cursor at zero | CAUGHT: higher-id session fairness check |
| M05 | Stop advancing session cursor | CAUGHT: higher-id session fairness check |
| M07 | Revoke leases by actor instead of session/incarnation | CAUGHT: same-actor sibling close check |
| M08 | Observer cap off by one | CAUGHT: admission-before-allocation check |
| M09 | Blind outer bounded sweep | CAUGHT: controlled 65 loaded-ships check |
| M10 | Advance replay watermark after refused enqueue | CAUGHT: retry sequence check |
| M11 | Disable payload shape validation | CAUGHT: five-billion throttle check |
| M12 | Disable validation read barrier | CAUGHT: early state-read check |
| M13 | Fabricate command version-before value | CAUGHT: exact command version check |
| M14 | Permit P7 system mutation | CAUGHT: P7 throttle-mutation check |
| M15 | *(row truncated in transport — see transport note above)* | — |

**Survivors, as enumerated by the reviewer in J-03:** stale lease claim, stale lease release,
open-session replacement cleanup, and collapsed-supersession clearing — four in total, all in paths
where the reviewer states the stock code is correct but under-exercised. Rated MINOR for that
reason.

## What I checked and found sound

The mutation campaign is materially stronger than revision 5's evidence: the repaired physics, cap,
journal, topology, and plan-commit regressions are all caught by named checks. Documentation status
is consistent across the ADR, architecture, networking, technology, and VISION documents. Both
boundary fixtures match.

## Claims I could not verify

Live GitHub issue state; git history (`.git` permission-denied); real Fabric/Minecraft/VS
threading, Java memory-model correctness, persistence durability, production networking; and
performance at scale.
