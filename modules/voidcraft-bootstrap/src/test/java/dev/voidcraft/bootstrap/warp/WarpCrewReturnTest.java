package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.bootstrap.shipmove.ShipCrewCarrier;
import dev.voidcraft.domain.warp.WarpJournal;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WarpCrewReturnTest {

    private static final ModelPoint FEET = new ModelPoint(7, 10, -2);

    private static ShipFrame rolled(DimensionKey world) {
        return new ShipFrame(world, FEET, new WorldPoint(40, 70, 9),
                Rotation.ofAxisAngle(0, 0, 1, Math.PI / 2), 1.0);
    }

    @Test
    void aWarpWhileOfflineCannotOverwriteAPlanetArrival() {
        var saved = new WarpJournal.CrewRecord(new UUID(0, 3), new ShipKey(8), FEET.x(), FEET.y(), FEET.z(), 1);
        assertEquals(Optional.of(FEET), WarpRuntime.rejoinFeet(rolled(SpaceDimension.KEY), saved));
        assertEquals(Optional.empty(),
                WarpRuntime.rejoinFeet(rolled(new DimensionKey("minecraft", "overworld")), saved));
    }

    @Test
    void aWarpKeepsTheSameFeetOnARolledDeck() {
        ShipFrame ship = rolled(SpaceDimension.KEY);
        WorldPoint standing = ShipCrewCarrier.standingAt(ship, FEET, 1.62);
        ModelPoint local = WarpRuntime.logoutFeet(ship, standing, 1.62);
        assertEquals(FEET.x(), local.x(), 1e-8);
        assertEquals(FEET.y(), local.y(), 1e-8);
        assertEquals(FEET.z(), local.z(), 1e-8);
    }
}
