# Recovery inventory

The archive contains 152 changed paths relative to historical develop commit `b0984ccfa`.
The patch replay kept edits that matched retained source and recovered selected recorded file copies.
It could not compare the output with the final checkout.

The following operations could not be replayed automatically. Some are redundant retries or historical
merge conflict resolutions. Treat this list as an audit trail. It is not a complete list of differences
from the deleted working tree. The historical filenames below describe the attempted operation.

- `.gitattributes`: update at session line 5121 (Missing or different context).
- `docs/decisions/0128-planet-transfer-lifecycle-and-recovery.md`: update at session line 3795 (Missing or different context).
- `docs/superpowers/plans/2026-10-15-planet-transitions.md`: update at session line 922 (Missing or different context), update at session line 7284 (Missing or different context).
- `modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/VsShipAdapter.java`: update at session line 4611 (Missing or different context).
- `modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/VsTransferConstraints.java`: add at session line 3808 (Target already exists).
- `modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/VsTransferReload.java`: update at session line 4676 (Missing or different context).
- `modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/mixin/VsTransferReload.java`: update at session line 4611 (Target unavailable).
- `modules/voidcraft-adapter-vs/src/test/java/dev/voidcraft/adapter/vs/VsIdentityCheckpointReadOnlyTest.java`: update at session line 8895 (Missing or different context).
- `modules/voidcraft-adapter-vs/src/test/java/dev/voidcraft/adapter/vs/VsTransferReloadTest.java`: update at session line 4633 (Missing or different context), update at session line 4676 (Missing or different context).
- `modules/voidcraft-adapter-vs/src/test/java/dev/voidcraft/adapter/vs/mixin/VsTransferReloadTest.java`: update at session line 4611 (Target unavailable).
- `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/planet/PlanetCombatCheckpoint.java`: update at session line 7990 (Missing or different context), update at session line 9144 (Missing or different context).
- `modules/voidcraft-bootstrap/src/main/resources/fabric.mod.json`: update at session line 6377 (Missing or different context).
- `modules/voidcraft-bootstrap/src/main/resources/voidcraft.mixins.json`: update at session line 4538 (Missing or different context), update at session line 7274 (Missing or different context).
- `modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/planet/PlanetCheckpointBundleTest.java`: update at session line 8895 (Missing or different context).
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/component/ComponentTypeCatalog.java`: update at session line 8966 (Missing or different context).
- `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/ship/ShipApiSurfaceTest.java`: update at session line 5918 (Missing or different context).
- `modules/voidcraft-persistence/src/main/java/dev/voidcraft/persistence/component/ComponentCodec.java`: update at session line 8882 (Missing or different context), update at session line 8889 (Missing or different context).
- `verification/issue-2-architecture/rules/module-rules.txt`: update at session line 7274 (Missing or different context), update at session line 8629 (Missing or different context).

Excluded from the archive are unrelated Lumen test edits, README snapshot counts, generated files,
scratch data, and binary/live evidence unavailable in the recorded patches.
