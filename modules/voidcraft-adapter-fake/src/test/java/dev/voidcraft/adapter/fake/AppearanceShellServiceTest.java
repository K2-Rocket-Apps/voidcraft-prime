package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.sensor.silhouette.AppearanceShellService;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.transporter.AppearanceMaterial;
import dev.voidcraft.model.transporter.HullAppearanceShell;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0154 D3: the appearance shells are built from a real hull's sections, on demand and within budget. */
class AppearanceShellServiceTest {

    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final BlockTypeId GLASS = new BlockTypeId("minecraft", "glass");
    private static final BlockTypeId REACTOR = new BlockTypeId("voidcraft", "reactor_core");

    private static Map<BlockCell, BlockTypeId> hull() {
        Map<BlockCell, BlockTypeId> blocks = new HashMap<>();
        for (int x = 0; x < 12; x++) {
            for (int y = 0; y < 6; y++) {
                for (int z = 0; z < 40; z++) {
                    if (x == 0 || x == 11 || y == 0 || y == 5 || z == 0 || z == 39) {
                        blocks.put(new BlockCell(x, y, z), PLATE);
                    }
                }
            }
        }
        blocks.put(new BlockCell(6, 3, 39), GLASS);
        blocks.put(new BlockCell(6, 3, 20), REACTOR);
        return blocks;
    }

    @Test
    @DisplayName("demanded, a hull's shells are built a few sections a tick, its exterior only; undemanded, forgotten")
    void builtOnDemand() {
        FakeShipWorld world = new FakeShipWorld();
        world.sectionReads(true);
        ShipKey ship = world.addShip(new ShipFrame(FakeShipWorld.DEEP_SPACE, ModelPoint.ORIGIN,
                new WorldPoint(0, 64, 200), Rotation.IDENTITY, 1.0),
                new MassProperties(50_000.0, new ModelPoint(6, 3, 20)), hull());
        AppearanceShellService service = new AppearanceShellService(world.directory(), world.blocks());
        world.blocks().addStructureListener(service);
        long tick = 10;
        service.tick(new TickStamp(tick));
        assertEquals(Optional.empty(), service.shells(ship), "nobody asked: nothing scanned");
        assertEquals(0, service.sectionsRead());
        for (int i = 0; i < 20 && service.shells(ship).isEmpty(); i++) {
            service.demand(ship, new TickStamp(tick));
            service.tick(new TickStamp(tick++));
            assertTrue(service.sectionsRead() <= (long) AppearanceShellService.SECTIONS_PER_TICK * (i + 1),
                    "within the tick budget");
        }
        AppearanceShellService.Shells shells = service.shells(ship).orElseThrow();
        assertEquals(1, shells.revision());
        HullAppearanceShell deep = shells.deep();
        assertEquals(ship.value(), deep.target());
        assertEquals(AppearanceMaterial.GLASS, deep.at(6, 3, 39).orElseThrow().material());
        assertEquals(Optional.empty(), deep.at(6, 3, 20), "the reactor inside is not in the shell");
        assertTrue(shells.better().palette().stream().allMatch(material -> material.block().isEmpty()));
        service.tick(new TickStamp(tick + AppearanceShellService.FORGET_TICKS + 1));
        assertEquals(0, service.held(), "a hull nobody asks about is let go");
    }
}
