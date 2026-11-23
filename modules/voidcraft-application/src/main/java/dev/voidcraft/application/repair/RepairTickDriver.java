package dev.voidcraft.application.repair;

import dev.voidcraft.domain.drone.RepairDroneSystem;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/** Phase-owned driver for bounded repair progress and physical commits. */
@CalledOn(ThreadRole.GAME)
public final class RepairTickDriver {

    private final RepairSystem repairs;
    private final Optional<RepairDroneSystem> drones;

    public RepairTickDriver(RepairSystem repairs) {
        this(repairs, Optional.empty());
    }

    /**
     * @param repairs the server's repair system
     * @param drones the repair drones, ticked just before repairs advance so a drone's start or stop this tick is
     *     judged by the same advance as a player's
     */
    public RepairTickDriver(RepairSystem repairs, Optional<RepairDroneSystem> drones) {
        this.repairs = Objects.requireNonNull(repairs, "repairs");
        this.drones = Objects.requireNonNull(drones, "drones");
    }

    /** Revalidates and advances active repair work in the command phase. */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void advance(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        drones.ifPresent(fleet -> fleet.tick(tick));
        repairs.advance(tick);
    }

    /** Commits only work freshly validated by this tick's P3 pass. */
    @CalledIn(TickPhase.P8_COMMIT)
    public int commit(TickStamp tick) {
        return repairs.commit(Objects.requireNonNull(tick, "tick"));
    }

    /**
     * Counts one ship's allocated emergency-cable overload from the committed P5 result.
     *
     * @param allocation the allocation P5 just produced
     * @return cables newly marked as burned out
     */
    @CalledIn(TickPhase.P5_SOLVE_POWER)
    public int observePowerOverload(PowerAllocationView allocation) {
        return repairs.observePowerOverload(Objects.requireNonNull(allocation, "allocation"));
    }

    /** Removes due temporary cable blocks through the ordinary structure path. */
    @CalledIn(TickPhase.P8_COMMIT)
    public int expireEmergencyCables(TickStamp tick) {
        return repairs.expireEmergencyCables(Objects.requireNonNull(tick, "tick"));
    }
}
