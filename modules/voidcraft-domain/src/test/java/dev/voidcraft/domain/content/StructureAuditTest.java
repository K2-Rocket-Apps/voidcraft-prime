package dev.voidcraft.domain.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.SpaceMaterial;
import dev.voidcraft.model.content.SlabBand;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StructureAuditTest {

    private static FakeRealizationWorld realized(BoxBlueprint blueprint, int x, int y, int z) {
        return realized(blueprint, x, y, z, SlabBand.G1);
    }

    private static FakeRealizationWorld realized(BoxBlueprint blueprint, int x, int y, int z, SlabBand band) {
        FakeRealizationWorld world = new FakeRealizationWorld();
        world.setRange(band.minY(), band.maxYExclusive());
        BudgetedPlacer placer = new BudgetedPlacer(4_096);
        placer.enqueue(new PlacementJob(new CelestialKey("voidcraft", "a"), x, y, z, blueprint,
                PlacementJob.Mode.BUILD, band));
        while (placer.backlog() > 0) {
            placer.run(world, TestPolicy.queueOrder());
        }
        return world;
    }

    @Test
    @DisplayName("an intact object has every cell, and the count is the blueprint's own")
    void intact() {
        BoxBlueprint blueprint = BoxBlueprint.cube(5, SpaceMaterial.ROCK_DEEP);
        FakeRealizationWorld world = realized(blueprint, 40, 10, 40);
        StructureAudit.Audit audit = StructureAudit.audit(blueprint, 40, 10, 40, world, 1_000_000, SlabBand.G1);
        assertEquals(new StructureAudit.Audit(1_331, 1_331, 0, 0, false), audit);
    }

    @Test
    @DisplayName("ten cells mined out, and a cell changed to another material, are missing")
    void missingCells() {
        BoxBlueprint blueprint = BoxBlueprint.cube(5, SpaceMaterial.ROCK_DEEP);
        FakeRealizationWorld world = realized(blueprint, 40, 10, 40);
        for (int i = 0; i < 10; i++) {
            world.mine(40 + i - 5, 10, 40);
        }
        world.build(40, 15, 40, SpaceMaterial.HULL_PLATE);
        StructureAudit.Audit audit = StructureAudit.audit(blueprint, 40, 10, 40, world, 1_000_000, SlabBand.G1);
        assertEquals(1_331, audit.expected());
        assertEquals(1_331 - 11, audit.present());
        assertEquals(11, audit.missing());
    }

    @Test
    @DisplayName("a cell in a chunk that is not loaded is counted unloaded, not missing")
    void unloadedChunks() {
        BoxBlueprint blueprint = BoxBlueprint.cube(5, SpaceMaterial.ROCK_DEEP);
        FakeRealizationWorld world = realized(blueprint, 40, 10, 40);
        world.nonResident.add(FakeRealizationWorld.chunkKey(2, 2));
        StructureAudit.Audit audit = StructureAudit.audit(blueprint, 40, 10, 40, world, 1_000_000, SlabBand.G1);
        assertTrue(audit.unloaded() > 0);
        assertEquals(0, audit.missing());
        assertEquals(audit.expected(), audit.present() + audit.unloaded());
    }

    @Test
    @DisplayName("a blueprint whose box is over the limit is refused without a single read")
    void refused() {
        BoxBlueprint blueprint = BoxBlueprint.cube(50, SpaceMaterial.ROCK_DEEP);
        StructureAudit.Audit audit =
                StructureAudit.audit(blueprint, 0, 0, 0, new FakeRealizationWorld(), 1_000, SlabBand.G1);
        assertTrue(audit.refused());
        assertEquals(0, blueprint.asked.get());
        assertFalse(StructureAudit.audit(BoxBlueprint.cube(2, SpaceMaterial.ROCK_DEEP), 0, 0, 0,
                new FakeRealizationWorld(), 1_000, SlabBand.G1).refused());
    }

    @Test
    @DisplayName("cells above the slab are not expected")
    void slab() {
        BoxBlueprint blueprint = BoxBlueprint.cube(5, SpaceMaterial.ROCK_DEEP);
        FakeRealizationWorld world = realized(blueprint, 0, 317, 0);
        StructureAudit.Audit audit = StructureAudit.audit(blueprint, 0, 317, 0, world, 1_000_000, SlabBand.G1);
        assertEquals(11L * 11 * 8, audit.expected(), "y 312..319");
        assertEquals(0, audit.missing());
    }

    @Test
    @DisplayName("generation 2's band holds cells up to y 639, and the audit expects them")
    void slabGenerationTwo() {
        BoxBlueprint blueprint = BoxBlueprint.cube(5, SpaceMaterial.ROCK_DEEP);
        FakeRealizationWorld world = realized(blueprint, 0, 637, 0, SlabBand.G2);
        StructureAudit.Audit audit =
                StructureAudit.audit(blueprint, 0, 637, 0, world, 1_000_000, SlabBand.G2);
        assertEquals(11L * 11 * 8, audit.expected(), "y 632..639");
        assertEquals(0, audit.missing());
    }
}
