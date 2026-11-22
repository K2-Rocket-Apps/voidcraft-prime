package dev.voidcraft.model.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0170 Amendment 1: hover's climb and sink in clear air, and what a whole ascent and descent take on it. */
class ClearAirCorridorTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    /** The Overworld's clear-air floor: build height 320 and the margin. */
    private static final double FLOOR = ClearAirCorridor.floorAbove(320);
    private static final double G = AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED;
    /** ADR-0163 D3's release height over the Overworld's surface datum (y = 64). */
    private static final double RELEASE_Y = 64 + 46_528;
    /** ADR-0170 D2's insertion height. */
    private static final double INSERTED_Y = 64 + 44_000;

    private static final HelmIntent UP = key(1);
    private static final HelmIntent DOWN = key(-1);

    private static HelmIntent key(double vertical) {
        return new HelmIntent(new ModelVector(0, vertical, 0), ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.HOVER, false);
    }

    private static ShipKinematics at(DimensionKey dimension, double y, double vy) {
        ShipFrame frame = new ShipFrame(dimension, new ModelPoint(8, 8, 8), new WorldPoint(0, y, 0),
                Rotation.IDENTITY, 1.0);
        return new ShipKinematics(new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL), frame,
                new MassProperties(2_502_800, new ModelPoint(8, 8, 8)),
                new InertiaTensor(1, 0, 0, 0, 1, 0, 0, 0, 1), new WorldVector(0, vy, 0), WorldVector.ZERO,
                new TickStamp(1), 1L);
    }

    /** An Endeavour's lift, about 2.4 g, as the Helm measures it from her last propulsion solve. */
    private static final double ENDEAVOUR_LIFT = 2.4 * G;

    private static double lift(HelmIntent key, DimensionKey dimension, double y, double vy, double floor) {
        return demand(key, dimension, y, vy, 1.0, ENDEAVOUR_LIFT, floor).supportMetresPerSecondSquared().y();
    }

    private static double liftWith(HelmIntent key, double y, double vy, double liftCapacity) {
        return demand(key, OVERWORLD, y, vy, 1.0, liftCapacity, FLOOR).supportMetresPerSecondSquared().y();
    }

    private static dev.voidcraft.model.propulsion.AccelerationRequest demand(HelmIntent key, DimensionKey dimension,
            double y, double vy, double throttle, double liftCapacity, double floor) {
        return FlightController.demand(key, at(dimension, y, vy), AssistGains.STANDARD, Optional.empty(), throttle,
                HoverVertical.FINE, liftCapacity, floor);
    }

    @Test
    @DisplayName("below the floor, at it, and with no floor, Up and Down fly the terrain layer's ten metres a second")
    void theTerrainLayerIsUnchanged() {
        assertEquals(576.0, FLOOR, "the Overworld's build height 320 and 256 m");
        for (double y : new double[] {-60, 64, 320, FLOOR}) {
            assertEquals(10.0, ClearAirCorridor.verticalLimit(y, FLOOR), 1e-12, "at y=" + y);
            assertEquals(G, lift(UP, OVERWORLD, y, 10, FLOOR), 1e-9, "Up at 10 m/s carries her weight at y=" + y);
        }
        assertEquals(10.0, ClearAirCorridor.verticalLimit(40_000, ClearAirCorridor.NONE), 1e-12);
        assertEquals(G, lift(UP, OVERWORLD, 40_000, 10, ClearAirCorridor.NONE), 1e-9,
                "the five-argument demand is exactly the old one");
        assertEquals(FlightController.demand(UP, at(OVERWORLD, 40_000, 3), AssistGains.STANDARD, Optional.empty(), 1.0),
                demand(UP, OVERWORLD, 40_000, 3, 1.0, Double.POSITIVE_INFINITY, ClearAirCorridor.NONE));
        assertEquals(10.0, ClearAirCorridor.verticalLimit(40_000, FLOOR, ClearAirCorridor.plannedBraking(
                Double.POSITIVE_INFINITY, G)), 1e-12, "a lift not yet measured gives no corridor");
    }

    @Test
    @DisplayName("above the floor the limit rises on the braking curve, continuously, and stops at 200 m/s")
    void theLimitRisesOnTheBrakingCurve() {
        double previous = 10;
        for (double above = 1; above < 60_000; above *= 1.5) {
            double limit = ClearAirCorridor.verticalLimit(FLOOR + above, FLOOR);
            assertTrue(limit >= previous, "monotonic at " + above);
            assertEquals(Math.min(200, Math.sqrt(100 + 2 * above)), limit, 1e-9);
            previous = limit;
        }
        assertEquals(200.0, ClearAirCorridor.verticalLimit(RELEASE_Y, FLOOR), 1e-12);
        assertEquals(10.0, ClearAirCorridor.verticalLimit(FLOOR + 1e-9, FLOOR), 1e-6, "no step at the floor");
    }

    @Test
    @DisplayName("in clear air Up climbs past ten metres a second, and in space the floor changes nothing")
    void clearAirUpClimbsFasterAndSpaceIsUntouched() {
        double y = FLOOR + 10_000;
        double limit = ClearAirCorridor.verticalLimit(y, FLOOR);
        assertTrue(limit > 140, "10 km into clear air: " + limit);
        assertTrue(lift(UP, OVERWORLD, y, 10, FLOOR) > G, "at ten metres a second Up still climbs harder");
        assertEquals(G, lift(UP, OVERWORLD, y, limit, FLOOR), 1e-9, "and carries her weight at the limit");
        assertEquals(FlightController.demand(UP, at(SPACE, y, 4), AssistGains.STANDARD, Optional.empty(), 1.0),
                demand(UP, SPACE, y, 4, 1.0, ENDEAVOUR_LIFT, FLOOR),
                "weightless, hover's hold is the terrain layer's");
        assertEquals(FlightController.demand(UP, at(OVERWORLD, y, 4), AssistGains.STANDARD, Optional.empty(), 1.0,
                        HoverVertical.FULL, ENDEAVOUR_LIFT),
                FlightController.demand(UP, at(OVERWORLD, y, 4), AssistGains.STANDARD, Optional.empty(), 1.0,
                        HoverVertical.FULL, ENDEAVOUR_LIFT, FLOOR), "full power ignores the corridor");
        assertEquals(G, demand(UP, OVERWORLD, y, limit / 2, 0.5, ENDEAVOUR_LIFT, FLOOR)
                .supportMetresPerSecondSquared().y(), 1e-9,
                "the throttle still scales what the stick asks for: half the lever, half the limit");
    }

    /** A hull flown vertically on the support the controller asks for, capped at its lift, under gravity. */
    private record Flight(double seconds, double arrivalSpeed, double fastest) { }

    private static Flight fly(HelmIntent key, double fromY, double fromVy, double toY, double liftG) {
        double dt = 0.05;
        double y = fromY;
        double vy = fromVy;
        double t = 0;
        double fastest = 0;
        // The Helm passes what this hull's own lift can give (HelmSystem.liftCapacity).
        while (key == UP ? y < toY : y > toY) {
            double asked = liftWith(key, y, vy, liftG * G);
            double lift = Math.max(0, Math.min(liftG * G, asked));
            vy += (lift - G) * dt;
            y += vy * dt;
            t += dt;
            fastest = Math.max(fastest, Math.abs(vy));
            if (t > 10_000) { throw new AssertionError("never arrived: y=" + y + " vy=" + vy); }
        }
        return new Flight(t, Math.abs(vy), fastest);
    }

    @Test
    @DisplayName("an Endeavour climbs from the ground to the release height in minutes, not 77")
    void aWholeAscentTakesMinutes() {
        Flight ascent = fly(UP, -59, 0, RELEASE_Y, 2.4);
        assertTrue(ascent.seconds() < 600, "ground to release height: " + ascent.seconds() + " s");
        assertTrue(ascent.fastest() <= ClearAirCorridor.MAX_METRES_PER_SECOND + 1, "fastest " + ascent.fastest());
        double old = (RELEASE_Y + 59) / FlightController.HOVER_CLIMB_METRES_PER_SECOND;
        assertTrue(old > 4_600, "ten metres a second all the way: " + old + " s");
    }

    @Test
    @DisplayName("from the orbital insertion, Down held brings her to the floor at the terrain layer's rate")
    void aWholeDescentArrivesAtTheFloorAtTenMetresASecond() {
        for (double liftG : new double[] {2.4, 1.15, 1.02}) {
            Flight descent = fly(DOWN, INSERTED_Y, 0, FLOOR, liftG);
            if (liftG > 2) {
                assertTrue(descent.seconds() < 600, liftG + " g: insertion to floor " + descent.seconds() + " s");
            }
            // The hold chases the curve proportionally, so it trails it by the curve's braking over the gain.
            double lag = ClearAirCorridor.PLANNED_BRAKING_METRES_PER_SECOND_SQUARED
                    / AssistGains.STANDARD.dampingLinearPerSecond();
            assertTrue(descent.arrivalSpeed() <= 10 + lag + 0.25,
                    liftG + " g arrives at the floor at " + descent.arrivalSpeed() + " m/s");
            Flight landing = fly(DOWN, FLOOR, -descent.arrivalSpeed(), -59, liftG);
            assertTrue(landing.arrivalSpeed() <= 10.5, "and meets the ground at " + landing.arrivalSpeed());
        }
    }

    @Test
    @DisplayName("the curve plans on half her spare lift, at most 1 m/s^2; with none to spare she keeps 10 m/s")
    void theCurveIsPlannedOnHerOwnLift() {
        assertEquals(1.0, ClearAirCorridor.plannedBraking(2.4 * G, G), 1e-12, "an Endeavour gets the whole metre");
        assertEquals(0.75, ClearAirCorridor.plannedBraking(1.15 * G, G), 1e-12);
        assertEquals(0.0, ClearAirCorridor.plannedBraking(0.99 * G, G), 1e-12, "a hull that cannot hover");
        assertEquals(0.0, ClearAirCorridor.plannedBraking(Double.NaN, G), 1e-12);
        double y = FLOOR + 20_000;
        assertEquals(10.0, ClearAirCorridor.verticalLimit(y, FLOOR, 0.0), 1e-12, "no lift to spare, no corridor");
        assertEquals(Math.sqrt(100 + 2 * 0.25 * 20_000), ClearAirCorridor.verticalLimit(y, FLOOR, 0.25), 1e-9);
        assertEquals(G, liftWith(UP, y, 10, 0.95 * G), 1e-9, "without spare lift Up at 10 m/s carries her weight");
        assertTrue(ClearAirCorridor.verticalLimit(y, FLOOR, 5.0) == ClearAirCorridor.verticalLimit(y, FLOOR),
                "never more than the planned metre");
    }
}
