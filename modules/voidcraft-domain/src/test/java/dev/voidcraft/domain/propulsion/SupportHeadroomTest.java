package dev.voidcraft.domain.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorDescriptor;
import dev.voidcraft.model.propulsion.ActuatorFeasibility;
import dev.voidcraft.model.propulsion.FeasibleActuator;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0064 Amendment 1: a support asked of one-way lift engines keeps a share of them in reserve for a couple, so a
 * full-power climb cannot pin every lift engine at 100 % and leave her nothing to hold her level with (live: 22
 * degrees nose-up). Her weight is never cut for it.
 */
class SupportHeadroomTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final double MASS = 1_000_000.0;

    /** Two lift engines fore and aft, 12 MN each: 24 m/s^2 on this hull. */
    private static ActuatorFeasibility lift(double each) {
        return new ActuatorFeasibility(List.of(engine(1, -10, each), engine(2, 10, each)), Map.of());
    }

    private static FeasibleActuator engine(long key, double z, double newtons) {
        return FeasibleActuator.of(ActuatorDescriptor.of(new ComponentKey(key), ActuatorClass.MAIN_ENGINE,
                new ModelPoint(0, 0, z), UP, newtons, Optional.empty()), 1.0, 1.0);
    }

    private static ShipKinematics overworld() {
        ShipFrame frame = new ShipFrame(new DimensionKey("minecraft", "overworld"), new ModelPoint(0, 0, 0),
                new WorldPoint(0, 100, 0), Rotation.IDENTITY, 1.0);
        return new ShipKinematics(new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL), frame,
                new MassProperties(MASS, new ModelPoint(0, 0, 0)), new InertiaTensor(1e8, 0, 0, 0, 1e8, 0, 0, 0, 1e8),
                WorldVector.ZERO, WorldVector.ZERO, new TickStamp(1), 1L);
    }

    private static AccelerationRequest support(double metresPerSecondSquared) {
        return new AccelerationRequest(ModelVector.ZERO, new ModelVector(0.3, 0, 0), UP.scaled(metresPerSecondSquared));
    }

    @Test
    @DisplayName("a full-power climb asks for 85 % of her lift, and keeps her torque and maneuver")
    void aFullClimbIsCappedBelowSaturation() {
        AccelerationRequest capped = PropulsionSystem.withAttitudeHeadroom(support(60.0), lift(12e6), overworld());
        assertEquals(PropulsionSystem.SUPPORT_HEADROOM_SHARE * 24.0, capped.supportMetresPerSecondSquared().y(), 1e-9);
        assertEquals(new ModelVector(0.3, 0, 0), capped.angularRadiansPerSecondSquared());
    }

    @Test
    @DisplayName("a hover well inside her lift is untouched")
    void aHoverIsUntouched() {
        AccelerationRequest hover = support(10.0);
        assertSame(hover, PropulsionSystem.withAttitudeHeadroom(hover, lift(12e6), overworld()));
    }

    @Test
    @DisplayName("a hull that can only just carry her weight is still asked for all of it")
    void herWeightIsNeverCut() {
        // 2 x 5.5 MN on a million kilograms: 11 m/s^2 of lift against 10 of gravity.
        AccelerationRequest capped = PropulsionSystem.withAttitudeHeadroom(support(30.0), lift(5.5e6), overworld());
        assertEquals(10.0, capped.supportMetresPerSecondSquared().y(), 1e-9);
    }
}
