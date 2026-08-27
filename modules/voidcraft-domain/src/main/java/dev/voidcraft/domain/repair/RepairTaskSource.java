package dev.voidcraft.domain.repair;

import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;

/** Narrow server-derived repair task surface for reports and role-gated replication. */
public interface RepairTaskSource {

    /** Bounded active repair tasks for one authoritative ship identity. */
    List<DamageControlTask> damageControlTasks(ShipKey ship);

    /** Monotonic task-content version for one ship. */
    long taskVersion(ShipKey ship);
}
