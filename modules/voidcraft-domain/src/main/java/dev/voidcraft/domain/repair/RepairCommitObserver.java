package dev.voidcraft.domain.repair;

import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.time.TickStamp;

/** A completed P8 repair, after material consumption. Observers must not mutate repair state. */
@FunctionalInterface
@dev.voidcraft.model.thread.CalledOn(dev.voidcraft.model.thread.ThreadRole.GAME)
@dev.voidcraft.model.thread.CalledIn(dev.voidcraft.model.thread.TickPhase.P8_COMMIT)
public interface RepairCommitObserver {
    void onRepairCommitted(RepairActionKey actor, RepairTask task, TickStamp tick);
}
