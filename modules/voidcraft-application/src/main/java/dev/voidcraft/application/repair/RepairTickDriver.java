package dev.voidcraft.application.repair;

import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/** Phase-owned driver for bounded repair progress and physical commits. */
@CalledOn(ThreadRole.GAME)
public final class RepairTickDriver {

    private final RepairSystem repairs;

    public RepairTickDriver(RepairSystem repairs) {
        this.repairs = Objects.requireNonNull(repairs, "repairs");
    }

    /** Revalidates and advances active repair work in the command phase. */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void advance(TickStamp tick) {
        repairs.advance(Objects.requireNonNull(tick, "tick"));
    }

    /** Commits only work freshly validated by this tick's P3 pass. */
    @CalledIn(TickPhase.P8_COMMIT)
    public int commit(TickStamp tick) {
        return repairs.commit(Objects.requireNonNull(tick, "tick"));
    }

    /** Removes due temporary cable blocks through the ordinary structure path. */
    @CalledIn(TickPhase.P8_COMMIT)
    public int expireEmergencyCables(TickStamp tick) {
        return repairs.expireEmergencyCables(Objects.requireNonNull(tick, "tick"));
    }
}
