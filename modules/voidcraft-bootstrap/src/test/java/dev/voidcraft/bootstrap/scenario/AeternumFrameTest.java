package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.model.space.BlockCell;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AeternumFrameTest {

    @Test
    void frameHasOpenWingChannelsAndSeparateConnections() {
        assertTrue(AeternumFrame.SHAPE.inside(0, 30, -40));
        assertTrue(AeternumFrame.SHAPE.inside(64, 30, -40));
        assertTrue(AeternumFrame.SHAPE.inside(-64, 30, -40));
        assertFalse(AeternumFrame.SHAPE.inside(40, 30, -40));
        assertFalse(AeternumFrame.SHAPE.inside(-40, 30, -40));
        assertTrue(AeternumFrame.SHAPE.inside(40, 30, -78));
        assertTrue(AeternumFrame.SHAPE.inside(-40, 30, -78));
        assertEquals(10, AeternumFrame.FLOORS.length);
    }

    @Test
    void structuralPassFitsEngineeringInventoryWithinTheShipBudget() {
        ShipworksBuild b = AeternumFrame.build();
        assertTrue(b.ship.size() >= AeternumFrame.MIN_BLOCKS, "frame blocks: " + b.ship.size());
        assertTrue(b.ship.size() < AeternumFrame.MAX_BLOCKS, "frame blocks: " + b.ship.size());
        assertEquals(12, b.plants.size());
        Set<BlockCell> reactors = new HashSet<>();
        b.plants.values().forEach(cells -> {
            assertEquals(2, cells.size());
            reactors.addAll(cells);
        });
        assertEquals(24, reactors.size());
        assertEquals(24, b.count(ShipworksFit.v(PowerTypes.REACTOR_CORE_BLOCK, AeternumFrame.GRADE)));
        assertEquals(48, b.count(ShipworksFit.v(PowerTypes.STORAGE_BLOCK, AeternumFrame.GRADE)));
        assertEquals(4, b.count(ComputerCoreTypes.CORE_BLOCK));
        assertEquals(6, b.count(ShipworksFit.v(TransporterTypes.CORE_BLOCK, AeternumFrame.GRADE)));
        assertEquals(3, b.count(ScenarioHulls.HELM_CONSOLE));
        for (AeternumFrame.Bus bus : AeternumFrame.Bus.values()) {
            assertEquals(3, AeternumFrame.PLANTS.stream().filter(plant -> plant.bus() == bus).count());
        }
    }
}
