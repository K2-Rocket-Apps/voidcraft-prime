package dev.voidcraft.bootstrap.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.sensor.silhouette.HullSilhouetteService;
import dev.voidcraft.domain.sensor.silhouette.SilhouetteOutlines;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.helm.HullBox;
import dev.voidcraft.model.helm.HullOutline;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * ADR-0095 Amendment 1: a Helm seat's outline of a hull is the silhouette its own scan earned (ADR-0134), coarse at
 * {@code BETTER} and fine at {@code DEEP}, laid about her hull box; below {@code BETTER} it has none.
 */
class SilhouetteOutlinesTest {

    private static final dev.voidcraft.model.sensor.ObserverId SEAT = new dev.voidcraft.model.sensor.ObserverId(1L);
    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plating");

    private final FakeShipWorld world = new FakeShipWorld();
    private final ShipKey target;
    private final HullSilhouetteService service;
    private final SilhouetteOutlines outlines;
    private final HullBox box;
    private long tick = 100L;

    SilhouetteOutlinesTest() {
        world.sectionReads(true);
        // A solid 12 x 6 x 32 block, so the shell is every cell on its surface.
        Map<BlockCell, BlockTypeId> blocks = new HashMap<>();
        for (int x = 0; x < 12; x++) {
            for (int y = 0; y < 6; y++) {
                for (int z = 0; z < 32; z++) {
                    blocks.put(new BlockCell(x, y, z), PLATE);
                }
            }
        }
        ShipFrame frame = new ShipFrame(FakeShipWorld.DEEP_SPACE, ModelPoint.ORIGIN, new WorldPoint(0, 64, 200),
                Rotation.IDENTITY, 1.0);
        target = world.addShip(frame, new MassProperties(50_000.0, new ModelPoint(6, 3, 16)), blocks);
        service = new HullSilhouetteService(world.directory(), world.blocks());
        world.blocks().addStructureListener(service);
        outlines = new SilhouetteOutlines(service, (observer, ship) -> Optional.of(ship));
        box = HullBox.of(frame, new ModelPoint(6, 3, 16), new ModelVector(6, 3, 16));
    }

    private Optional<HullOutline> outline(ScanTier tier) {
        return outlines.outlineOf(SEAT, target, box, tier, tick, new TickStamp(tick));
    }

    private void settle() {
        for (int i = 0; i < 200; i++) {
            tick++;
            outline(ScanTier.BETTER);
            service.tick(new TickStamp(tick));
        }
    }

    @Test
    void aClassifiedContactsOutlineIsItsCoarseShellAboutItsBox() {
        assertTrue(outline(ScanTier.BETTER).isEmpty(), "nothing is scanned yet; asking demands the scan");
        settle();

        HullOutline coarse = outline(ScanTier.BETTER).orElseThrow();
        assertEquals(2.0, coarse.cellMetres(), 1e-9, "32 blocks over 16 cells");
        assertEquals(service.shells(target).orElseThrow().coarse().cells(), coarse.cells());
        // The corner cell covers blocks 0 to 2 on every axis: its centre is (1, 1, 1), 5, 2 and 15 m from the box's.
        assertTrue(java.util.stream.IntStream.range(0, coarse.cells())
                .anyMatch(cell -> coarse.offset(cell).equals(new ModelVector(-5, -2, -15))));
    }

    @Test
    void anAnalysisIsTheFineShellAndADetectionHasNone() {
        settle();

        assertEquals(1.0, outline(ScanTier.DEEP).orElseThrow().cellMetres(), 1e-9);
        assertTrue(outline(ScanTier.BASIC).isEmpty(), "a detection carries no silhouette (ADR-0134)");
    }

    @Test
    void anOutlineIsBuiltOnceAShellWhereverSheIs() {
        settle();
        // The same hull 300 m on and turned: the box's centre in her model space comes back through a different
        // transform, which is not exact in floating point.
        ShipFrame moved = new ShipFrame(FakeShipWorld.DEEP_SPACE, ModelPoint.ORIGIN,
                new WorldPoint(217.31, 41.07, -93.9), Rotation.ofAxisAngle(0, 1, 0, 0.73), 1.0);
        HullBox there = HullBox.of(moved, new ModelPoint(6, 3, 16), new ModelVector(6, 3, 16));

        HullOutline here = outline(ScanTier.BETTER).orElseThrow();
        assertSame(here, outlines.outlineOf(SEAT, target, there, ScanTier.BETTER, tick, new TickStamp(tick))
                .orElseThrow(), "one outline a shell: it is about her box, wherever her box is");
    }

    @Test
    void aShellScannedAfterTheSeatLastSawHerIsNotItsOwn() {
        settle();

        assertTrue(outlines.outlineOf(SEAT, target, box, ScanTier.BETTER, 100L, new TickStamp(tick)).isEmpty(),
                "every shell kept finished after the seat's last return");
    }
}
