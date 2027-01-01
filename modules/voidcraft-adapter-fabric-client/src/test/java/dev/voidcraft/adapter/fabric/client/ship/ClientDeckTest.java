package dev.voidcraft.adapter.fabric.client.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.hull.CellBox;
import dev.voidcraft.model.hull.HullPose;
import dev.voidcraft.model.hull.RegionId;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import net.minecraft.world.phys.AABB;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

final class ClientDeckTest {
    private static final int P = ShipBand.ORIGIN_XZ;
    private static final CellBox DECK = new CellBox(P - 3, 1280, P, P + 3, 1280, P + 10);
    private static final double C = Math.sqrt(0.5);

    private static HullPose pose(double x) {
        return new HullPose(RegionId.local(new DimensionKey("voidcraft", "space")),
                x, 5, 6, 0, 0, C, C, 10, 20, 30, 0, 0, 2);
    }

    @Test
    void ownRendererCanBeSelectedWithoutAWorldOrTheOtherEngine() {
        var engine = ClientShips.choose(true);
        assertSame(engine, ClientShips.choose(true));
        assertTrue(engine instanceof OwnClientShipEngine);
        assertTrue(engine.tickShipToWorld(null, 7).isEmpty());
        assertTrue(engine.renderShipToWorld(null, 7).isEmpty());
        assertTrue(engine.activeColumns(null, 7).isEmpty());
        assertTrue(engine.shipAt(null, P, 1280, P).isEmpty());
    }

    @Test
    void aDrawingDelayDoesNotChangeVelocityAtTheTickPosition() {
        var deck = new ClientDeck(pose(10), pose(9), DECK);
        var at = new ModelPoint(P + 2, 1280, P);
        var drawn = ClientDeck.matrix(deck.drawn()).transformPosition(new Vector3d(at.x(), at.y(), at.z()));
        var model = deck.drawn().toWorld(at);
        assertEquals(model.x(), drawn.x, 1e-7);
        assertEquals(model.y(), drawn.y, 1e-7);
        assertEquals(model.z(), drawn.z, 1e-7);
        assertEquals(9, drawn.x, 1e-7);
        var velocity = deck.velocity(10, 7, 6);
        assertEquals(new Vector3d(6, 20, 30), velocity);
        assertEquals(0, deck.distanceSquared(8.5, 7, 6), 1e-9);
        assertEquals(4, deck.distanceSquared(11, 7, 6), 1e-9);
    }

    @Test
    void leavingBeforeTheFirstViewCannotCarryARiderOverToTheNextAppearance() {
        var engine = new OwnClientShipEngine();
        var id = new dev.voidcraft.model.hull.ShipId(1, 2);
        engine.supports(7, java.util.Optional.of(id));
        assertTrue(engine.hasSupport(7));
        engine.remove(id);
        assertFalse(engine.hasSupport(7));
    }

    @Test
    void loadedCoverageFollowsTheResidentColumnsAtHandover() {
        var columns = it.unimi.dsi.fastutil.longs.LongSet.of(15L, 16L);
        assertEquals(0.5, OwnClientShipEngine.coverage(columns, column -> column == 15));
        assertEquals(0.0, OwnClientShipEngine.coverage(columns, column -> false));
        assertEquals(1.0, OwnClientShipEngine.coverage(columns, column -> true));
    }

    @Test
    void velocitySampleMustLieOnBothTheRotatedProbeAndTheBlock() {
        var cell = new AABB(0, 0, 0, 1, 1, 1);
        Vector3d[] axes = {new Vector3d(C, C, 0), new Vector3d(-C, C, 0), new Vector3d(0, 0, 1)};
        var half = new Vector3d(1, 0.05, 0.1);
        var centre = new Vector3d(1.5, 1.2, 0.5);
        assertTrue(ClientDeck.overlap(cell, centre, half, axes));
        var spot = ClientDeck.witness(cell, centre, half, axes).orElseThrow();
        var relative = new Vector3d(spot.x(), spot.y(), spot.z()).sub(centre);
        for (int i = 0; i < axes.length; i++) {
            double coordinate = relative.get(i) + centre.get(i);
            assertTrue(coordinate >= -1e-9 && coordinate <= 1 + 1e-9);
            assertTrue(Math.abs(relative.dot(axes[i])) <= half.get(i) + 1e-9);
        }
    }

    @Test
    void cornerOfTheBroadBoxDoesNotCountAsRotatedContact() {
        var cell = new AABB(0, 0, 0, 1, 1, 1);
        Vector3d[] axes = {new Vector3d(C, C, 0), new Vector3d(-C, C, 0), new Vector3d(0, 0, 1)};
        var half = new Vector3d(1, 0.1, 0.25);
        assertFalse(ClientDeck.overlap(cell, new Vector3d(1.6, -0.6, 0.5), half, axes));
        assertTrue(ClientDeck.overlap(cell, new Vector3d(1.6, 1.6, 0.5), half, axes));
        assertFalse(ClientDeck.overlap(cell, new Vector3d(1.6, 1.6, 1.26), half, axes));
    }
}
