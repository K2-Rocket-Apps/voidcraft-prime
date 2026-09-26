package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #107's {@code fixture cascade} rig, against the fake Ship API. */
class DevCascadeRigTest {

    private static final BlockTypeId STONE = new BlockTypeId("minecraft", "stone");
    private static final BlockCell PLATE_CENTRE = new BlockCell(100, 64, 200);

    @Test
    @DisplayName("the canonical hull lands on the plate, block for block, with three consoles on Deck 1")
    void buildsTheCanonicalHullOnAFreshPlate() {
        FakeShipWorld world = new FakeShipWorld();
        ShipHandle plate = plate(world);

        String reply = DevCascadeRig.build(world.blocks(), world.state(), plate);

        // Written out rather than re-derived: the plate centre is (100, 64, 200), and the hull sits on
        // it with Deck 6's approach bearing over the plate's centre row.
        BlockCell origin = new BlockCell(94, 65, 196);
        for (Map.Entry<BlockCell, BlockTypeId> block : DevCascadeHull.blocks().entrySet()) {
            BlockCell cell = offset(origin, block.getKey());
            assertEquals(block.getValue(), world.blocks().sample(plate, cell).orElseThrow().type(),
                    "hull cell " + block.getKey());
        }
        assertEquals(new BlockTypeId("voidcraft", "helm_console"), typeAt(world, plate,
                offset(origin, DevCascadeRig.HELM_CONSOLE_CELL)));
        assertEquals(new BlockTypeId("voidcraft", "engineering_console"), typeAt(world, plate,
                offset(origin, DevCascadeRig.ENGINEERING_CONSOLE_CELL)));
        assertEquals(new BlockTypeId("voidcraft", "damage_control_console"), typeAt(world, plate,
                offset(origin, DevCascadeRig.DAMAGE_CONTROL_CONSOLE_CELL)));
        assertTrue(reply.contains("(" + (DevCascadeHull.blocks().size() + 3) + " blocks)"), reply);
        BlockCell aim = offset(origin, DevCascadeHull.IMPACT_ARMOUR_CELL);
        assertTrue(reply.contains("aim=(" + aim.x() + "," + aim.y() + "," + aim.z() + ")"), reply);
        BlockCell critical = offset(origin, DevCascadeHull.CRITICAL_CONDUIT_CELL);
        assertTrue(reply.contains("criticalConduit=(" + critical.x() + "," + critical.y() + "," + critical.z() + ")"),
                reply);
        // The aim cell (94, 76, 200) has its centre 6 m west, 12 m up, and on the bearing of the plate
        // centre, whose world centre is (8.5, -59.5, 8.5).
        assertTrue(reply.contains("aimWorld=(2.5,-47.5,8.5)"), "the world point a shooter aims at: " + reply);
    }

    @Test
    @DisplayName("anything but the untouched plate is refused, including a plate the rig already built on")
    void refusesAnythingButAFreshPlate() {
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        ShipHandle sixteen = world.directory().activeShips().iterator().next();
        DevCommandException refused = assertThrows(DevCommandException.class,
                () -> DevCascadeRig.build(world.blocks(), world.state(), sixteen));
        assertTrue(refused.getMessage().startsWith("refused, NOT_A_FRESH_PLATE"), refused.getMessage());

        FakeShipWorld fresh = new FakeShipWorld();
        ShipHandle plate = plate(fresh);
        DevCascadeRig.build(fresh.blocks(), fresh.state(), plate);
        DevCommandException again = assertThrows(DevCommandException.class,
                () -> DevCascadeRig.build(fresh.blocks(), fresh.state(), plate));
        assertTrue(again.getMessage().startsWith("refused, NOT_A_FRESH_PLATE"), again.getMessage());
    }

    private static ShipHandle plate(FakeShipWorld world) {
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                blocks.put(offset(PLATE_CENTRE, new BlockCell(x, 0, z)), STONE);
            }
        }
        ShipKey key = world.addShip(
                new ShipFrame(FakeShipWorld.OVERWORLD,
                        new ModelPoint(PLATE_CENTRE.x() + 0.5, PLATE_CENTRE.y() + 0.5, PLATE_CENTRE.z() + 0.5),
                        new WorldPoint(8.5, -59.5, 8.5), Rotation.IDENTITY, 1.0),
                new MassProperties(49_000.0,
                        new ModelPoint(PLATE_CENTRE.x() + 0.5, PLATE_CENTRE.y() + 0.5, PLATE_CENTRE.z() + 0.5)),
                blocks);
        return world.handleOf(key);
    }

    private static BlockTypeId typeAt(FakeShipWorld world, ShipHandle ship, BlockCell cell) {
        return world.blocks().sample(ship, cell).orElseThrow().type();
    }

    private static BlockCell offset(BlockCell origin, BlockCell local) {
        return new BlockCell(origin.x() + local.x(), origin.y() + local.y(), origin.z() + local.z());
    }
}
