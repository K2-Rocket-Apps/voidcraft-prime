# Issue #16 review disposition

One independent reviewer in a separate agent context, adversarial brief,
**GPT-5.6 Sol**. The issue is labelled `review:cross-model` in the project
plan; this review is a different model family from the implementer and is
recorded honestly as such. The owner's standing bar is independent review by
a separate context; this pass found real blockers that were fixed and
re-verified by execution.

| Review | Brief | Agent |
|---|---|---|
| A | Authority, conservation, dirty/ownership degrade, P5-before-P6, persistence identity, attached-load adjacency, VS/module boundaries, disclosure | GPT-5.6 Sol (independent context, `gpt-5.6-sol-xhigh`) |

The review found three claimed blockers plus one non-blocking near-term note.
Two blockers were defects and were fixed. One matched Issue #15's documented
sequence policy and was pinned rather than inverted.

Re-verification:

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.power.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.power.*'
./gradlew checkFormat checkArchitectureSources
./gradlew build checkArchitectureBytecode verifySelectedPins
```

## Dispositions

| ID | Severity | Finding | Disposition |
|---|---|---|---|
| 1 | BLOCKER | A node listed in two published networks double-counted generation while `conserves()` stayed true; a conducting flow could carry isolated watts | **Fixed.** `PowerPublishedView` refuses duplicate membership, `networkOf`/members mismatch, and isolated/conducting overlap. `PowerNetworkFlow` refuses a non-zero isolated term. `publishedViewRefusesDuplicateMembership` and `conductingFlowRefusesIsolatedWatts` pin the probes. |
| 2 | BLOCKER | Sequence advanced only on successful priority commands, so a failed sequence 5 left sequence 4 admissible | **Not a defect.** This is Issue #15's documented policy: sequence advances only on success so a refused command may be corrected and resubmitted; the budget still counts every admitted attempt. Copied the Issue #15 comment onto `PowerAllocationCommands` and pinned `refusedPriorityMayRetrySameSequence`. |
| 3 | BLOCKER | `solve()` returned empty when no published view existed, leaving a pre-powered actuator at fraction 1.0 | **Fixed.** A missing published view is allocated as `PowerPublishedView.empty`, which isolates attached loads and writes fraction 0. `missingPublishedViewStarvesActuators` pins it. |
| 4 | NON-BLOCKING | Transient reservations have no tick identity, so a post-P5 SERVER reserve survives until the next solve | **Accepted as a follow-up** for Issues #21/#25. No current consumer calls `reserveTransient` after P5; inventing a tick-stamp on the reservation now would be speculative machinery. |

## What was not claimed

Heat, overload, in-game block/item content, and engineering packet ingress
were out of scope and remain Issues #17, content, and #18/#49. Absolute P5
budgets remain blocked on `ref-server`. Live VS two-client power is a
documented absence.
