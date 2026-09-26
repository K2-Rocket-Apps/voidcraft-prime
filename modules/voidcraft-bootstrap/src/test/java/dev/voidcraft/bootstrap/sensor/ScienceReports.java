package dev.voidcraft.bootstrap.sensor;

import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.model.pointdefense.PointDefenseModeCounts;
import dev.voidcraft.model.sensor.SensorCapability;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.lock.LockProjector;
import dev.voidcraft.replication.sensor.ContactProjector;
import dev.voidcraft.replication.sensor.ScienceProjector;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/**
 * Test-side access to {@link ScienceReplicationHook#reportOf}, for a harness in another package.
 *
 * <p>The per-observer Science report is built by a package-visible static so it can be exercised
 * without a server; Issue #171's engagement measures what that report costs each seat on the wire,
 * and has to build exactly the report production builds to do it. This delegates and adds nothing.
 */
public final class ScienceReports {

    private ScienceReports() {
    }

    /** {@link ScienceReplicationHook#reportOf}, unchanged. */
    public static ScienceProjection reportOf(
            ContactProjector contactProjector,
            ScienceProjector scienceProjector,
            LockProjector lockProjector,
            TargetSolutionService solutions,
            TargetDesignationRegistry designations,
            Optional<LockRegistry> locks,
            Function<ShipKey, Optional<SensorCapability>> suites,
            ToIntFunction<ShipKey> interference,
            Function<ShipKey, PointDefenseModeCounts> pointDefense,
            ObserverKnowledge observerKnowledge,
            TickStamp now,
            int analysisFreshTicks) {
        return ScienceReplicationHook.reportOf(
                contactProjector, scienceProjector, lockProjector, solutions, designations, locks,
                suites, interference, pointDefense, observerKnowledge, now, analysisFreshTicks);
    }
}
