package dev.voidcraft.domain.drone;

import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairRequest;
import dev.voidcraft.model.repair.RepairResult;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.repair.RepairTaskId;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The part of {@link RepairSystem} drones use: the same task board, the same start, the same results and the same
 * interruption every other actor has. Drones never mutate blocks or components themselves.
 */
public interface DroneRepairBoard {

    List<RepairTask> tasks(ShipHandle ship);

    long taskVersion(ShipKey ship);

    /** Checks the retained work order by id without rebuilding the ship's sorted task list. */
    boolean retained(ShipHandle ship, RepairTaskId id, RepairTarget target);

    RepairResult start(RepairRequest request, TickStamp tick);

    Optional<RepairResult> resultOf(RepairActionKey key);

    int interruptActor(ActorKey actor, RepairFaultCode fault);

    /**
     * @param repairs the server's repair system
     * @return it, as a board
     */
    static DroneRepairBoard of(RepairSystem repairs) {
        Objects.requireNonNull(repairs, "repairs");
        return late(() -> repairs);
    }

    /**
     * The board of a repair system built after the drone system: its access and inventory chains hold the drone
     * roster, so composition builds the drones first and the repair system second.
     *
     * @param late the repair system, once built
     * @return it, as a board
     */
    static DroneRepairBoard late(Supplier<RepairSystem> late) {
        Objects.requireNonNull(late, "late");
        return new DroneRepairBoard() {
            @Override
            public List<RepairTask> tasks(ShipHandle ship) {
                return late.get().tasks(ship);
            }

            @Override
            public long taskVersion(ShipKey ship) {
                return late.get().taskVersion(ship);
            }

            @Override
            public boolean retained(ShipHandle ship, RepairTaskId id, RepairTarget target) {
                return late.get().retained(ship, id, target);
            }

            @Override
            public RepairResult start(RepairRequest request, TickStamp tick) {
                return late.get().start(request, tick);
            }

            @Override
            public Optional<RepairResult> resultOf(RepairActionKey key) {
                return late.get().resultOf(key);
            }

            @Override
            public int interruptActor(ActorKey actor, RepairFaultCode fault) {
                return late.get().interruptActor(actor, fault);
            }
        };
    }
}
