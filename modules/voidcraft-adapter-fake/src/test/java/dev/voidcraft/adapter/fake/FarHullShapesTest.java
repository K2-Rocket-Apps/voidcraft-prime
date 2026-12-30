package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.farhull.FarHullPalette;
import dev.voidcraft.domain.farhull.FarHullShapes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.farhull.FarHullLevel;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #999: far hull shapes are built from a real hull's resident sections, on demand, within budget, outside only,
 * and never by loading anything.
 *
 * <p>Red without the code: nothing compiles without {@link FarHullShapes}; a service that read past a refused section
 * would finish {@link #aNonResidentHullIsNotLoaded}; one that restarted revisions at 1 would hand a client a stale
 * shape under a revision it already holds in {@link #aSavedShapeContinuesTheRevision}.
 */
class FarHullShapesTest {

    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final BlockTypeId LAMP = new BlockTypeId("minecraft", "sea_lantern");
    private static final BlockTypeId REACTOR = new BlockTypeId("voidcraft", "reactor_core");
    private static final FarHullPalette TINTS = type -> type.equals(LAMP) ? 0xddeeff | FarHullLevel.LIT
            : type.equals(REACTOR) ? 0xff0000 : 0x777777;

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
        blocks.put(new BlockCell(6, 3, 39), LAMP);
        blocks.put(new BlockCell(6, 3, 20), REACTOR);
        return blocks;
    }

    private static ShipKey ship(FakeShipWorld world) {
        return world.addShip(new ShipFrame(FakeShipWorld.DEEP_SPACE, ModelPoint.ORIGIN, new WorldPoint(0, 64, 9_000),
                Rotation.IDENTITY, 1.0), new MassProperties(50_000.0, new ModelPoint(6, 3, 20)), hull());
    }

    @Test
    @DisplayName("demanded, a hull's shape is built within the section budget; the reactor inside is never in it")
    void builtOnDemandOutsideOnly() {
        FakeShipWorld world = new FakeShipWorld();
        world.sectionReads(true);
        ShipKey ship = ship(world);
        FarHullShapes shapes = new FarHullShapes(world.directory(), world.blocks(), TINTS, Runnable::run);
        AtomicInteger finished = new AtomicInteger();
        shapes.onFinished(shape -> finished.incrementAndGet());
        shapes.tick(1);
        assertEquals(Optional.empty(), shapes.shape(ship), "nobody can see her: nothing scanned");
        long tick = 2;
        for (int i = 0; i < 40 && shapes.shape(ship).isEmpty(); i++) {
            shapes.demand(ship, false, tick);
            shapes.tick(tick++);
        }
        FarHullShapes.Shape shape = shapes.shape(ship).orElseThrow();
        assertEquals(1, shape.revision());
        assertEquals(1, finished.get(), "told once, to be saved for when she is dormant");
        FarHullLevel l0 = shape.level(0);
        assertEquals(0, l0.level());
        for (int i = 0; i < l0.quadCount(); i++) {
            assertTrue((l0.paletteColour(l0.colour(i)) & 0xffffff) != 0xff0000, "no reactor face is outside");
        }
        boolean lit = false;
        for (int i = 0; i < l0.quadCount(); i++) {
            lit |= (l0.paletteColour(l0.colour(i)) & FarHullLevel.LIT) != 0;
        }
        assertTrue(lit, "the lamp in her stern plate is on the surface, lit");
        shapes.tick(tick + FarHullShapes.FORGET_TICKS + 1);
        assertEquals(0, shapes.held(), "a hull nobody can see is let go");
    }

    @Test
    @DisplayName("a hull whose sections are not resident is abandoned, not loaded, and has no shape")
    void aNonResidentHullIsNotLoaded() {
        FakeShipWorld world = new FakeShipWorld();
        world.sectionReads(true);
        ShipKey ship = ship(world);
        world.markRegionNotResident(ship, true);
        FarHullShapes shapes = new FarHullShapes(world.directory(), world.blocks(), TINTS, Runnable::run);
        for (long tick = 1; tick < 400; tick++) {
            shapes.demand(ship, false, tick);
            shapes.tick(tick);
        }
        assertEquals(Optional.empty(), shapes.shape(ship));
        assertTrue(shapes.describe().contains("abandoned="), shapes.describe());
        assertTrue(!shapes.describe().contains("abandoned=0"), "the refused reads were counted");
    }

    @Test
    @DisplayName("a saved shape of a dormant hull is served, and the next scan takes the next revision")
    void aSavedShapeContinuesTheRevision() {
        FakeShipWorld world = new FakeShipWorld();
        world.sectionReads(true);
        ShipKey ship = ship(world);
        FarHullShapes shapes = new FarHullShapes(world.directory(), world.blocks(), TINTS, Runnable::run);
        FarHullLevel saved = new FarHullLevel(2, ModelPoint.ORIGIN, 4f, 3, 2, 10, new int[] {0x777777},
                new int[] {FarHullLevel.packA(3, 2, 0, 0), FarHullLevel.packB(10, 3, 0)});
        shapes.offer(new FarHullShapes.Shape(ship, world.handleOf(ship).epoch(), 7, List.of(saved), false), 1);
        assertEquals(7, shapes.shape(ship).orElseThrow().revision());
        long tick = 2;
        for (int i = 0; i < 40 && shapes.shape(ship).orElseThrow().revision() == 7; i++) {
            shapes.demand(ship, false, tick);
            shapes.tick(tick++);
        }
        assertEquals(8, shapes.shape(ship).orElseThrow().revision());
    }

    @Test
    @DisplayName("demanded as a new incarnation, a hull scanned before is scanned again at once")
    void aNewIncarnationIsScannedAgainAtOnce() {
        // The 30 Dec 2026 live test: both ships of a break-in were scanned in ordinary sight, the warp's move gave
        // each a new incarnation, and a shape of the old one was held, not stale, so she was never scanned again.
        FakeShipWorld world = new FakeShipWorld();
        world.sectionReads(true);
        ShipKey ship = ship(world);
        FarHullShapes shapes = new FarHullShapes(world.directory(), world.blocks(), TINTS, Runnable::run);
        long tick = 1;
        for (int i = 0; i < 40 && shapes.shape(ship).isEmpty(); i++) {
            shapes.demand(ship, world.handleOf(ship).epoch(), false, tick);
            shapes.tick(tick++);
        }
        int first = shapes.shape(ship).orElseThrow().revision();
        world.moveToDimension(ship, FakeShipWorld.DEEP_SPACE, new WorldPoint(5_600_000, 128, 5_600_000));
        long moved = tick;
        while (tick < moved + 10
                && shapes.shape(ship).filter(s -> s.epoch().equals(world.handleOf(ship).epoch())).isEmpty()) {
            shapes.demand(ship, world.handleOf(ship).epoch(), false, tick);
            shapes.tick(tick++);
        }
        FarHullShapes.Shape now = shapes.shape(ship).orElseThrow();
        assertEquals(world.handleOf(ship).epoch(), now.epoch(), "red if her old incarnation's shape were kept");
        assertTrue(now.revision() > first, "a new revision: a client holding the old one takes it");
        assertTrue(tick - moved <= 4, "at once, not after the refresh: " + (tick - moved) + " ticks");
    }

    @Test
    @DisplayName("an incarnation's saved shape is not taken for another incarnation")
    void anotherIncarnationIsFenced() {
        FakeShipWorld world = new FakeShipWorld();
        world.sectionReads(true);
        ShipKey ship = ship(world);
        FarHullShapes shapes = new FarHullShapes(world.directory(), world.blocks(), TINTS, Runnable::run);
        long tick = 1;
        for (int i = 0; i < 40 && shapes.shape(ship).isEmpty(); i++) {
            shapes.demand(ship, false, tick);
            shapes.tick(tick++);
        }
        FarHullLevel saved = new FarHullLevel(2, ModelPoint.ORIGIN, 4f, 1, 1, 1, new int[] {0x777777},
                new int[] {FarHullLevel.packA(3, 1, 0, 0), FarHullLevel.packB(1, 1, 0)});
        shapes.offer(new FarHullShapes.Shape(ship, world.handleOf(ship).epoch().next(), 99, List.of(saved), false),
                tick);
        assertEquals(1, shapes.shape(ship).orElseThrow().revision(), "a later epoch's file does not describe her");
    }

    @Test
    @DisplayName("cloaking after her last scan restamps her shape, so the copy saved for dormancy says she was hidden")
    void aStealthChangeRestampsTheHeldShape() {
        // The stamp was taken only when a scan finished. A hull scanned in plain sight, cloaked and then left to go
        // dormant kept a saved shape saying "not stealthed", and after a restart she was served to every player.
        FakeShipWorld world = new FakeShipWorld();
        world.sectionReads(true);
        ShipKey ship = ship(world);
        FarHullShapes shapes = new FarHullShapes(world.directory(), world.blocks(), TINTS, Runnable::run);
        List<FarHullShapes.Shape> saved = new java.util.ArrayList<>();
        shapes.onFinished(saved::add);
        long tick = 1;
        for (int i = 0; i < 40 && shapes.shape(ship).isEmpty(); i++) {
            shapes.demand(ship, false, tick);
            shapes.tick(tick++);
        }
        assertEquals(1, saved.size());
        assertTrue(!saved.get(0).stealthed());
        assertTrue(shapes.stealth(ship, true).isPresent(), "her shape is held");
        assertTrue(shapes.shape(ship).orElseThrow().stealthed(), "held: stamped hidden");
        assertEquals(2, saved.size(), "and handed on to be saved");
        assertTrue(saved.get(1).stealthed());
        assertEquals(saved.get(0).revision(), saved.get(1).revision(), "the surface is unchanged: same revision");
        shapes.stealth(ship, true);
        assertEquals(2, saved.size(), "an unchanged stealth saves nothing");
        shapes.stealth(ship, false);
        assertEquals(3, saved.size());
        assertTrue(!saved.get(2).stealthed());
        assertTrue(shapes.stealth(new ShipKey(987_654L), true).isEmpty(), "nothing held of a hull never scanned");
    }
}
