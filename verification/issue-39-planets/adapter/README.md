# Issue #39: native transfer adapter qualification

This disposable dedicated-server test exercises the production `ShipTransferPort` at its actual
P0 lifecycle and P8 world-mutation hooks. It qualifies the small native transfer and lifecycle fence;
it does not qualify the durable coordinator, passengers, recovery isolation or client presentation.
Those remain separate Issue #39 gates. See [ADR-0128](../../../docs/decisions/0128-planet-transfer-lifecycle-and-recovery.md).

## Run

Use Java 17 and Python 3. Do not run Gradle concurrently: the harness temporarily installs its
witness classes and generated mixin metadata, restores their original bytes on exit, and writes a
restoration marker. It creates a fresh disposable world on a loopback-only ephemeral port; no
existing Minecraft world is opened.

```text
python scripts/planet-transfer-adapter-probe.py --prepare
python scripts/planet-transfer-adapter-probe.py
python scripts/planet-transfer-adapter-probe.py --seed-reload-loss
```

The normal run must exit zero with nine PASS lines. The seeded run must exit nonzero, specifically
failing `motion_after_reload`: its temporary witness disarms the compatibility hook after the one
native call. It otherwise runs the same production adapter. A timeout or loader failure also fails
the harness and is not a successful seeded-defect result.

## Assertions

Three independently assembled hulls prevent a prior fixture's native chunk bookkeeping from hiding
the size boundaries. Actual census results refuse five occupied columns and then 513 blocks across
four columns, before any engine transfer. A 512-block, four-column hull is admitted. Its inspection
reads at most 128 cells per tick. Native active-column counts include empty resident columns and are
recorded separately; they cannot substitute for occupied-column counts.

The admitted hull moves once to `voidcraft:space`, with a nonzero position, arbitrary-axis rotation,
linear velocity `(3, -4, 12)` m/s and angular velocity `(0.1, 0.2, 0.3)` rad/s. Immediately after the
call, the witness checks its stable native identity, model anchor, destination anchor and rotation,
both velocities, zero source blocks, all 512 destination blocks and the chest's thirteen diamonds.
Another invocation of the same operation is refused. The destination census must match its source
fingerprint. Over sixty ticks after native reload, both velocities must integrate into actual
translation and rotation, without a force attachment or a second teleport.

Finally, the unset rebuilt-index predicate must keep the ship RECONCILING at its original fence.
This is deliberately not evidence that the later runtime has rebuilt indexes and may reactivate it.
The independent Python judge reads the witness records and counts the production adapter's native
invocation log, instead of trusting only the witness's final `passed` field.

## What the test found

It exposed three native-boundary mistakes: empty resident columns were counted as occupied; native
reload temporarily removes the ship from the loaded set; and VS 2.4.11 starts its new physics body
with zero velocities even though its game-side transfer data has the requested values. The first two
have adapter regression tests. ADR-0128 documents the narrow one-use momentum repair and its
thread/identity/destination scope, along with the native implementation classes it needs. The seeded
run proves the live motion assertion rejects the original loss. Command duration is recorded as an
opaque blocking cost, not called incremental or presented as a performance improvement.

Recorded runs and exact measurements are listed below once qualification finishes.
