package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.WarpCrew.Hull;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** ADR-0171 Amendment 7: the hull a player is judged against allows for what the server reads late, and no more. */
class WarpHullsTest {

    private static final ShipKey SHIP = new ShipKey(7);

    private static Optional<Hull> at(double x) {
        return Optional.of(new Hull(new ShipFrame(new DimensionKey("voidcraft", "space"), new ModelPoint(0, 0, 0),
                new WorldPoint(x, 0, 0), Rotation.IDENTITY, 1), BlockRegion.of(new BlockCell(0, 0, 0)), 0));
    }

    /** ADR-0079 Amendment 1: a client places its player through a view of her about four ticks old. */
    @Test
    void aHullAtSpeedAllowsForHowLateHerCrewsPositionsAreRead() {
        WarpHulls hulls = new WarpHulls();
        assertEquals(0, hulls.observe(SHIP, 1, at(0), 0).orElseThrow().slack(), "at rest: exactly her bubble");
        double slack = hulls.observe(SHIP, 2, at(2), 40).orElseThrow().slack();
        assertTrue(slack >= 40 * 4 / 20.0 && slack <= 40 * 6 / 20.0, "four to six ticks of 40 m/s: " + slack);
    }

    /** Engaging holds a hull still that may have been doing 40 m/s the tick before. */
    @Test
    void aHullThatStopsDeadStillAllowsForTheSpeedSheHadForAMomentOnly() {
        WarpHulls hulls = new WarpHulls();
        hulls.observe(SHIP, 1, at(0), 40);
        assertTrue(hulls.observe(SHIP, 2, at(0), 0).orElseThrow().slack() > 0, "her crew are read late");
        assertEquals(0, hulls.observe(SHIP, 2 + WarpHulls.LAG_TICKS, at(0), 0).orElseThrow().slack(),
                "and then exactly her bubble again, long before the spin-up ends");
    }

    @Test
    void aPoseMissingForAMomentIsNotEveryoneLeavingHer() {
        WarpHulls hulls = new WarpHulls();
        hulls.observe(SHIP, 1, at(0), 0);
        assertTrue(hulls.observe(SHIP, 2, Optional.empty(), 0).isPresent());
        assertTrue(hulls.observe(SHIP, 1 + WarpHulls.MEMORY_TICKS, Optional.empty(), 0).isPresent());
        assertTrue(hulls.observe(SHIP, 2 + WarpHulls.MEMORY_TICKS, Optional.empty(), 0).isEmpty(), "she is gone");
        hulls.observe(SHIP, 10, at(0), 0);
        hulls.forget(SHIP);
        assertTrue(hulls.observe(SHIP, 11, Optional.empty(), 0).isEmpty(), "a move leaves the old pose behind");
    }
}
