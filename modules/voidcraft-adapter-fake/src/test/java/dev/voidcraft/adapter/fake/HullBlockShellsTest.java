package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.farhull.HullBlockShells;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.farhull.HullBlockShell;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0182 Amendment 2: a hull's outside blocks are read from her resident sections, on demand, within budget, and
 * never by loading anything; a new incarnation is read again; a hull over the caps is refused and says why.
 */
class HullBlockShellsTest {

    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final BlockTypeId GLASS = new BlockTypeId("minecraft", "glass");
    private static final BlockTypeId CHEST = new BlockTypeId("minecraft", "chest");
    private static final BlockTypeId REACTOR = new BlockTypeId("voidcraft", "reactor_core");

    /** A 12 x 6 x 40 box: 1 x 1 x 3 sections, a window aft with a chest behind it, a reactor deep inside. */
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
        blocks.put(new BlockCell(6, 3, 38), CHEST);
        blocks.put(new BlockCell(6, 3, 20), REACTOR);
        return blocks;
    }

    private static ShipKey ship(FakeShipWorld world) {
        return world.addShip(new ShipFrame(FakeShipWorld.DEEP_SPACE, ModelPoint.ORIGIN, new WorldPoint(0, 64, 9_000),
                Rotation.IDENTITY, 1.0), new MassProperties(50_000.0, new ModelPoint(6, 3, 20)), hull());
    }

    private static HullBlockShells<HullBlockShell> shells(FakeShipWorld world, List<String> told) {
        HullBlockShells<HullBlockShell> shells = new HullBlockShells<>(world.directory(), world.blocks(),
                type -> type.equals(GLASS), Runnable::run, shell -> shell);
        shells.onOutcome(o -> told.add(o.ready() != null ? "ready " + o.ready().revision()
                : "too large " + o.tooLarge()));
        return shells;
    }

    @Test
    @DisplayName("demanded, her outside blocks are read within the budget; the reactor inside is never in them")
    void builtOnDemandOutsideOnly() {
        FakeShipWorld world = new FakeShipWorld();
        world.sectionReads(true);
        ShipKey ship = ship(world);
        List<String> told = new ArrayList<>();
        HullBlockShells<HullBlockShell> shells = shells(world, told);
        shells.tick(1);
        assertEquals(Optional.empty(), shells.ready(ship, world.handleOf(ship).epoch()), "nobody demanded her");
        long tick = 2;
        while (tick < 40 && shells.ready(ship, world.handleOf(ship).epoch()).isEmpty()) {
            shells.demand(ship, world.handleOf(ship).epoch(), tick);
            shells.tick(tick++);
        }
        HullBlockShells.Ready<HullBlockShell> ready = shells.ready(ship, world.handleOf(ship).epoch()).orElseThrow();
        assertEquals(1, ready.revision());
        assertTrue(tick - 2 <= 2, "three sections at sixteen a tick: one tick and the worker; took " + (tick - 2));
        HullBlockShell shell = ready.encoded();
        assertEquals(Optional.empty(), shell.at(6, 3, 20), "the reactor is inside her");
        assertTrue(shell.palette().stream().noneMatch(e -> e.type().equals(REACTOR)), "and is not even named");
        assertEquals(CHEST, shell.at(6, 3, 38).orElseThrow().type(), "the chest one block behind her window");
        assertEquals(GLASS, shell.at(6, 3, 39).orElseThrow().type());
        assertEquals(List.of("ready 1"), told);
        shells.tick(tick + HullBlockShells.FORGET_TICKS + 1);
        assertEquals(0, shells.held(), "a hull nobody is shown is let go");
    }

    @Test
    @DisplayName("a hull whose sections are not resident is abandoned, not loaded, and has no shell")
    void aNonResidentHullIsNotLoaded() {
        FakeShipWorld world = new FakeShipWorld();
        world.sectionReads(true);
        ShipKey ship = ship(world);
        world.markRegionNotResident(ship, true);
        HullBlockShells<HullBlockShell> shells = shells(world, new ArrayList<>());
        for (long tick = 1; tick < 400; tick++) {
            shells.demand(ship, world.handleOf(ship).epoch(), tick);
            shells.tick(tick);
        }
        assertEquals(Optional.empty(), shells.ready(ship, world.handleOf(ship).epoch()));
        assertTrue(!shells.describe().contains("abandoned=0"), shells.describe());
    }

    @Test
    @DisplayName("a new incarnation is read again at once, with the next revision; the old one's shell is not hers")
    void aNewIncarnationIsReadAgain() {
        FakeShipWorld world = new FakeShipWorld();
        world.sectionReads(true);
        ShipKey ship = ship(world);
        HullBlockShells<HullBlockShell> shells = shells(world, new ArrayList<>());
        long tick = 1;
        while (tick < 40 && shells.ready(ship, world.handleOf(ship).epoch()).isEmpty()) {
            shells.demand(ship, world.handleOf(ship).epoch(), tick);
            shells.tick(tick++);
        }
        var old = world.handleOf(ship).epoch();
        world.moveToDimension(ship, FakeShipWorld.DEEP_SPACE, new WorldPoint(5_600_000, 128, 5_600_000));
        assertTrue(!old.equals(world.handleOf(ship).epoch()));
        assertEquals(Optional.empty(), shells.ready(ship, world.handleOf(ship).epoch()), "not under her new one");
        long moved = tick;
        while (tick < moved + 10 && shells.ready(ship, world.handleOf(ship).epoch()).isEmpty()) {
            shells.demand(ship, world.handleOf(ship).epoch(), tick);
            shells.tick(tick++);
        }
        assertEquals(2, shells.ready(ship, world.handleOf(ship).epoch()).orElseThrow().revision());
        assertTrue(tick - moved <= 3, "at once, not after the refresh: " + (tick - moved));
    }

    @Test
    @DisplayName("a structure change reads her again after the refresh, under the next revision")
    void aChangeIsReadAgain() {
        FakeShipWorld world = new FakeShipWorld();
        world.sectionReads(true);
        ShipKey ship = ship(world);
        HullBlockShells<HullBlockShell> shells = shells(world, new ArrayList<>());
        world.blocks().addStructureListener(shells);
        long tick = 1;
        while (tick < 40 && shells.ready(ship, world.handleOf(ship).epoch()).isEmpty()) {
            shells.demand(ship, world.handleOf(ship).epoch(), tick);
            shells.tick(tick++);
        }
        world.placeOriented(ship, new BlockCell(5, 6, 5), PLATE, dev.voidcraft.model.space.BlockFacing.UP);
        long changed = tick;
        while (tick < changed + 300 && shells.ready(ship, world.handleOf(ship).epoch()).orElseThrow()
                .revision() == 1) {
            shells.demand(ship, world.handleOf(ship).epoch(), tick);
            shells.tick(tick++);
        }
        HullBlockShells.Ready<HullBlockShell> now = shells.ready(ship, world.handleOf(ship).epoch()).orElseThrow();
        assertEquals(2, now.revision());
        assertTrue(tick - changed >= HullBlockShells.REFRESH_TICKS - 40, "no sooner than the refresh");
    }

    @Test
    @DisplayName("a hull larger than the cap is refused before a section is read, and says so once")
    void aHullOverTheCapIsRefused() {
        FakeShipWorld world = new FakeShipWorld();
        world.sectionReads(true);
        Map<BlockCell, BlockTypeId> spars = new HashMap<>();
        // Two blocks 600 blocks apart on two axes: her extent is 601 x 41 x 601 cells, far over 2^22.
        spars.put(new BlockCell(0, 0, 0), PLATE);
        spars.put(new BlockCell(600, 40, 600), PLATE);
        ShipKey ship = world.addShip(new ShipFrame(FakeShipWorld.DEEP_SPACE, ModelPoint.ORIGIN,
                new WorldPoint(0, 64, 9_000), Rotation.IDENTITY, 1.0), new MassProperties(50_000.0,
                        new ModelPoint(300, 20, 300)), spars);
        List<String> told = new ArrayList<>();
        HullBlockShells<HullBlockShell> shells = shells(world, told);
        for (long tick = 1; tick < 300; tick++) {
            shells.demand(ship, world.handleOf(ship).epoch(), tick);
            shells.tick(tick);
        }
        assertEquals(Optional.empty(), shells.ready(ship, world.handleOf(ship).epoch()));
        assertTrue(shells.tooLarge(ship, world.handleOf(ship).epoch()).orElseThrow().contains("cells"));
        assertEquals(1, told.size(), "told once: " + told);
        assertTrue(shells.describe().contains("sectionsRead=0"), shells.describe());
    }

    @Test
    @DisplayName("an encoding over its cap is refused as too large, and she has no shell")
    void anEncodingOverItsCapIsRefused() {
        FakeShipWorld world = new FakeShipWorld();
        world.sectionReads(true);
        ShipKey ship = ship(world);
        AtomicInteger asked = new AtomicInteger();
        HullBlockShells<byte[]> shells = new HullBlockShells<>(world.directory(), world.blocks(), type -> false,
                Runnable::run, shell -> {
                    asked.incrementAndGet();
                    throw new IllegalArgumentException("her shell is 2,000,000 bytes, over 1,048,576");
                });
        for (long tick = 1; tick < 30; tick++) {
            shells.demand(ship, world.handleOf(ship).epoch(), tick);
            shells.tick(tick);
        }
        assertEquals(1, asked.get(), "read once: she is not read again while she is as she is");
        assertTrue(shells.tooLarge(ship, world.handleOf(ship).epoch()).orElseThrow().contains("bytes"));
    }
}
