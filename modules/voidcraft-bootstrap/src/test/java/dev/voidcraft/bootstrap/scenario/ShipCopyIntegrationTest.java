package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.bootstrap.devcommand.DevCommandException;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockProperties;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code /voidcraftdev ship copy}: a Halcyon is spawned, built on and cut about, and the copy is the ship as she
 * stands, every block of it, with her components authored afresh and nothing of her runtime state.
 *
 * <p>The oracle is the Ship API itself, read independently of the code under test: both ships' blocks are read
 * section by section through {@code readSection}, and the copy must equal the source cell for cell under one
 * translation. Components are compared as sets of type and translated cell, which production discovery authored from
 * the blocks on each ship separately.
 */
class ShipCopyIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000c0b1");
    /** Where the player stands: well clear of anything else the stage has built. */
    private static final WorldPoint ASIDE = new WorldPoint(-600.5, FakeScenarioStage.SURFACE_Y + 1, 0.5);

    private static final BlockTypeId STAIRS = new BlockTypeId("minecraft", "oak_stairs");
    private static final BlockTypeId IRON = new BlockTypeId("minecraft", "iron_block");

    /** The in-process server with a spawn service. */
    private static final class Rig {
        final ScenarioHarness harness = new ScenarioHarness();
        final FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        final ShipSpawnService spawns = new ShipSpawnService(harness.systems, stage);

        Rig() {
            harness.spawns = spawns;
            harness.step(null);
        }

        int spawn(String kind) {
            List<String> lines = spawns.spawn(kind, FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.of(PLAYER));
            return number(lines);
        }

        int copy(ShipKey original) {
            return number(spawns.copy(original, 0f, Optional.of(PLAYER)));
        }

        private static int number(List<String> lines) {
            return Integer.parseInt(lines.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
        }

        void runUntilBuilt(int number) {
            harness.runUntil(null, 6_000, () -> spawns.built(number) || spawns.count() == 0);
            assertTrue(spawns.built(number), "spawned ship " + number + " was built: " + spawns.spawned() + "\n"
                    + transcript());
        }

        /** Ticks until the ship's components have stopped changing: discovery has caught up with her blocks. */
        void settle(ShipKey ship) {
            int[] last = {-1};
            int[] quiet = {0};
            harness.runUntil(null, 2_000, () -> {
                int now = harness.systems.registry().recordsOf(ship).size();
                quiet[0] = harness.systems.build().discoveryPendingCells(ship) == 0L && now == last[0]
                        ? quiet[0] + 1 : 0;
                last[0] = now;
                return quiet[0] >= 8;
            });
        }

        ShipKey built(String kind) {
            return builtShip(kind).key();
        }

        ScenarioShip builtShip(String kind) {
            int number = spawn(kind);
            runUntilBuilt(number);
            return spawns.ship(number).orElseThrow();
        }

        ShipHandle handle(ShipKey key) {
            return harness.world.handleOf(key);
        }

        void commit(ShipKey key, BlockMutation... mutations) {
            var committed = harness.systems.blocks().commit(new BlockMutationPlan(handle(key), new PlanId(4_200_001L),
                    List.of(mutations)));
            assertTrue(committed.isAvailable(), "the edit committed: " + committed);
        }

        /** Every block of a ship, read section by section straight from the Ship API. */
        Map<BlockCell, BlockSection.Entry> blocks(ShipKey key) {
            ShipHandle handle = handle(key);
            BlockRegion extent = harness.systems.blocks().extentOf(handle).orElseThrow();
            Map<BlockCell, BlockSection.Entry> blocks = new LinkedHashMap<>();
            for (int sy = Math.floorDiv(extent.min().y(), 16); sy <= Math.floorDiv(extent.max().y(), 16); sy++) {
                for (int sz = Math.floorDiv(extent.min().z(), 16); sz <= Math.floorDiv(extent.max().z(), 16); sz++) {
                    for (int sx = Math.floorDiv(extent.min().x(), 16); sx <= Math.floorDiv(extent.max().x(), 16);
                            sx++) {
                        BlockSection section = harness.systems.blocks().readSection(handle, sx, sy, sz)
                                .orElseThrow();
                        for (int dx = 0; dx < 16; dx++) {
                            for (int dy = 0; dy < 16; dy++) {
                                for (int dz = 0; dz < 16; dz++) {
                                    BlockSection.Entry entry = section.entry(dx, dy, dz);
                                    if (!entry.isAir()) {
                                        blocks.put(new BlockCell(sx * 16 + dx, sy * 16 + dy, sz * 16 + dz), entry);
                                    }
                                }
                            }
                        }
                    }
                }
            }
            return blocks;
        }

        /** The ship's components as type and cell. */
        Set<String> components(ShipKey key, BlockCell shift) {
            Set<String> found = new TreeSet<>();
            for (ComponentRecord record : harness.systems.registry().recordsOf(key)) {
                BlockCell cell = record.placement().cell();
                found.add(record.typeId() + "@" + (cell.x() - shift.x()) + "," + (cell.y() - shift.y()) + ","
                        + (cell.z() - shift.z()));
            }
            return found;
        }

        String transcript() {
            return String.join("\n", stage.announcements());
        }
    }

    private static BlockCell minOf(Map<BlockCell, BlockSection.Entry> blocks) {
        return new BlockCell(blocks.keySet().stream().mapToInt(BlockCell::x).min().orElseThrow(),
                blocks.keySet().stream().mapToInt(BlockCell::y).min().orElseThrow(),
                blocks.keySet().stream().mapToInt(BlockCell::z).min().orElseThrow());
    }

    private static BlockCell shiftBetween(Map<BlockCell, BlockSection.Entry> from,
            Map<BlockCell, BlockSection.Entry> to) {
        BlockCell a = minOf(from);
        BlockCell b = minOf(to);
        return new BlockCell(b.x() - a.x(), b.y() - a.y(), b.z() - a.z());
    }

    // ------------------------------------------------------------------ the whole thing

    @Test
    @DisplayName("a modified Halcyon is copied as she stands: added, removed and changed blocks, facings and state")
    void theCopyIsTheShipAsSheStandsNowAndNotAsShapeWasSpawned() {
        Rig rig = new Rig();
        ScenarioShip halcyon = rig.builtShip("halcyon");
        ShipKey original = halcyon.key();
        Map<BlockCell, BlockSection.Entry> spawned = rig.blocks(original);
        BlockCell top = new BlockCell(minOf(spawned).x() + 3, spawned.keySet().stream().mapToInt(BlockCell::y).max()
                .orElseThrow() + 3, minOf(spawned).z() + 3);

        // Added: a phaser aimed up, armour, and a stair that is upside down and turned.
        BlockCell addedPhaser = top;
        BlockCell addedArmour = top.offset(2, 0, 0);
        BlockCell addedStair = top.offset(4, 0, 0);
        rig.commit(original,
                BlockMutation.SetBlock.oriented(addedPhaser, WeaponTypes.PHASER_ARRAY_BLOCK, BlockFacing.UP),
                new BlockMutation.SetBlock(addedArmour, IRON),
                new BlockMutation.SetBlock(addedStair, STAIRS, Optional.of(BlockFacing.WEST),
                        BlockProperties.of(Map.of("half", "top", "shape", "inner_left", "waterlogged", "true"))));
        // Removed: one of her two phasers, and some plating. Changed: plating becomes armour.
        BlockCell cutPhaser = halcyon.local(HalcyonHull.PHASERS.get(0));
        assertTrue(spawned.containsKey(cutPhaser), "her phaser stands where her blueprint puts it");
        BlockTypeId hullType = spawned.values().stream().collect(java.util.stream.Collectors.groupingBy(
                BlockSection.Entry::type, java.util.stream.Collectors.counting())).entrySet().stream()
                .max(Map.Entry.comparingByValue()).orElseThrow().getKey();
        List<BlockCell> plating = spawned.entrySet().stream()
                .filter(each -> each.getValue().type().equals(hullType))
                .map(Map.Entry::getKey).sorted(cellOrder()).toList();
        List<BlockMutation> cut = new ArrayList<>();
        cut.add(new BlockMutation.RemoveBlock(cutPhaser));
        for (BlockCell cell : plating.subList(0, 5)) {
            cut.add(new BlockMutation.RemoveBlock(cell));
        }
        for (BlockCell cell : plating.subList(5, 8)) {
            cut.add(new BlockMutation.SetBlock(cell, IRON));
        }
        rig.commit(original, cut.toArray(new BlockMutation[0]));
        // Configured: her Conn seat is set to another flight style, and wears the alert the simulation painted on it.
        BlockCell seat = spawned.entrySet().stream()
                .filter(each -> each.getValue().type().equals(HalcyonHull.CONN_SEAT))
                .map(Map.Entry::getKey).findFirst().orElseThrow();
        BlockSection.Entry seatBefore = spawned.get(seat);
        rig.commit(original, new BlockMutation.SetBlock(seat, HalcyonHull.CONN_SEAT, seatBefore.facing(),
                BlockProperties.of(Map.of("flight_style", "4", "flight_comparison", "true", "alert_level", "3"))));
        rig.settle(original);

        // Runtime state the copy must not take: her reactor is scrammed.
        ReactorsOf reactors = new ReactorsOf(rig, original);
        reactors.scramAll();
        assertTrue(reactors.modes().stream().allMatch(mode -> mode == ReactorMode.SCRAMMED), reactors.modes() + "");

        Map<BlockCell, BlockSection.Entry> before = rig.blocks(original);
        assertNotEquals(spawned, before, "the edits changed her");
        Set<Long> originalComponentKeys = new HashSet<>();
        rig.harness.systems.registry().recordsOf(original).forEach(record -> originalComponentKeys.add(
                record.key().value()));

        int number = rig.copy(original);
        rig.runUntilBuilt(number);
        ShipKey copy = rig.spawns.ship(number).orElseThrow().key();
        rig.settle(copy);

        // Her own ship: another key, another physics body, listed and despawnable like any spawn.
        assertNotEquals(original, copy);
        assertEquals(copy, rig.spawns.ship(number).orElseThrow().key());
        assertEquals(ShipLifecycleState.ACTIVE, rig.harness.systems.directory().stateOf(copy).orElseThrow());
        assertEquals(ShipLifecycleState.ACTIVE, rig.harness.systems.directory().stateOf(original).orElseThrow());
        assertTrue(rig.spawns.spawned().get(1).contains("Copy of ship#" + original.value()), rig.spawns.spawned()
                .toString());

        // The source was only read.
        assertEquals(before, rig.blocks(original), "not a block of the original changed");

        // Block for block, under one translation: types, facings, state.
        Map<BlockCell, BlockSection.Entry> copied = rig.blocks(copy);
        BlockCell shift = shiftBetween(before, copied);
        assertEquals(before.size(), copied.size(), "the same number of blocks, so no plate stone was left behind");
        assertEquals(expected(before, shift), copied);
        assertEquals(BlockFacing.UP, copied.get(translate(addedPhaser, shift)).facing().orElseThrow());
        assertEquals(WeaponTypes.PHASER_ARRAY_BLOCK, copied.get(translate(addedPhaser, shift)).type());
        assertEquals(IRON, copied.get(translate(addedArmour, shift)).type());
        BlockSection.Entry stair = copied.get(translate(addedStair, shift));
        assertEquals(Optional.of(BlockFacing.WEST), stair.facing());
        assertEquals(Map.of("half", "top", "shape", "inner_left", "waterlogged", "true"), stair.properties().values());
        assertFalse(copied.containsKey(translate(cutPhaser, shift)), "the phaser that was cut away stays cut");
        for (BlockCell cell : plating.subList(0, 5)) {
            assertFalse(copied.containsKey(translate(cell, shift)), "removed plating stays removed");
        }
        for (BlockCell cell : plating.subList(5, 8)) {
            assertEquals(IRON, copied.get(translate(cell, shift)).type(), "changed plating stays changed");
        }
        // Configuration is built, so it crosses; the alert the simulation painted on the chair is not.
        assertEquals(Map.of("flight_style", "4", "flight_comparison", "true"),
                copied.get(translate(seat, shift)).properties().values());

        // Her components were authored from her blocks by production discovery, none of them the source's.
        assertEquals(rig.components(original, new BlockCell(0, 0, 0)).size(),
                rig.components(copy, new BlockCell(0, 0, 0)).size());
        assertEquals(rig.components(original, new BlockCell(0, 0, 0)), rig.components(copy, shift));
        rig.harness.systems.registry().recordsOf(copy).forEach(record -> assertFalse(
                originalComponentKeys.contains(record.key().value()), "a component key was copied: " + record));
        assertEquals(1, rig.harness.systems.stations().stationsOf(copy, StationRoles.CONN).size(),
                "her Conn seat was bound, as a freshly spawned Halcyon's is");

        // ...and she runs as a new ship does: her reactors run while the source's stay scrammed.
        ReactorsOf fresh = new ReactorsOf(rig, copy);
        assertEquals(reactors.modes().size(), fresh.modes().size(), "as many reactors as the source");
        assertTrue(fresh.modes().stream().allMatch(mode -> mode == ReactorMode.RUNNING), fresh.modes() + "");
        assertTrue(reactors.modes().stream().allMatch(mode -> mode == ReactorMode.SCRAMMED), "the source is as it was");
        Set<String> copyComponents = rig.components(copy, shift);
        BlockCell added = addedPhaser;
        assertTrue(copyComponents.contains(WeaponTypes.PHASER_ARRAY + "@" + added.x() + "," + added.y() + ","
                + added.z()), "the phaser that was bolted on was discovered on the copy: " + copyComponents);
        assertFalse(copyComponents.contains(WeaponTypes.PHASER_ARRAY + "@" + cutPhaser.x() + "," + cutPhaser.y() + ","
                + cutPhaser.z()), "and the one that was cut away was not");
    }

    @Test
    @DisplayName("the copy stands clear of the original, on ground of her own, and despawns with what she held")
    void theCopyStandsBesideTheOriginalAndGivesEverythingBack() {
        Rig rig = new Rig();
        ShipKey original = rig.built("halcyon");
        int pads = rig.stage.padsStanding();
        int forced = rig.stage.forcedChunks();
        int ships = rig.stage.liveShips();

        int number = rig.copy(original);
        rig.runUntilBuilt(number);
        ShipKey copy = rig.spawns.ship(number).orElseThrow().key();

        // Her world box does not touch the original's.
        WorldBox source = WorldBox.of(rig, original);
        WorldBox beside = WorldBox.of(rig, copy);
        assertTrue(source.clearOf(beside), "the copy " + beside + " stands clear of the original " + source);
        assertEquals(ships + 1, rig.stage.liveShips());
        assertEquals(pads + 1, rig.stage.padsStanding(), "one pad of her own");
        assertTrue(rig.transcript().contains("Scanned ship#" + original.value()), rig.transcript());
        assertTrue(rig.transcript().contains("Copy of ship#" + original.value() + " built from ship#"
                + original.value()), rig.transcript());
        assertTrue(rig.transcript().contains("counted:"), "the block count was checked back: " + rig.transcript());

        // The scan held nothing of the source's afterwards: only what the copy's own build holds.
        int heldWhileStanding = rig.stage.forcedChunks();
        assertTrue(heldWhileStanding >= forced, "her shipyard is held while she stands");

        List<String> lines = rig.spawns.despawn(Integer.toString(number));
        assertTrue(lines.get(0).contains("given back"), lines.toString());
        assertEquals(ships, rig.stage.liveShips());
        assertEquals(pads, rig.stage.padsStanding());
        assertEquals(forced, rig.stage.forcedChunks(), "every chunk the copy and its scan forced is released");
        rig.harness.step(null);
        assertTrue(rig.harness.systems.directory().stateOf(original).isAvailable());
        assertEquals(ShipLifecycleState.ACTIVE, rig.harness.systems.directory().stateOf(original).orElseThrow(),
                "the original is untouched by the copy's life and death");
    }

    @Test
    @DisplayName("a copy is copyable: a copy of a copy is the same ship again")
    void copiesCopy() {
        Rig rig = new Rig();
        ShipKey original = rig.built("drone");
        int first = rig.copy(original);
        rig.runUntilBuilt(first);
        ShipKey copy = rig.spawns.ship(first).orElseThrow().key();
        int second = rig.copy(copy);
        rig.runUntilBuilt(second);
        ShipKey again = rig.spawns.ship(second).orElseThrow().key();
        Map<BlockCell, BlockSection.Entry> a = rig.blocks(original);
        Map<BlockCell, BlockSection.Entry> c = rig.blocks(again);
        assertEquals(expected(a, shiftBetween(a, c)), c);
    }

    // ------------------------------------------------------------------ refusals and failures

    @Test
    @DisplayName("an unknown ship, a ship still being built and a second copy while one builds are refused by name")
    void refusals() {
        Rig rig = new Rig();
        DevCommandException unknown = assertThrows(DevCommandException.class,
                () -> rig.spawns.copy(new ShipKey(9_999), 0f, Optional.of(PLAYER)));
        assertTrue(unknown.getMessage().contains("ship#9999 is not usable"), unknown.getMessage());
        assertEquals(0, rig.spawns.count(), "a refused copy leaves nothing behind");

        int number = rig.spawn("halcyon");
        rig.harness.runUntil(null, 6_000, () -> rig.spawns.ship(number).isPresent());
        ShipKey building = rig.spawns.ship(number).orElseThrow().key();
        DevCommandException unfinished = assertThrows(DevCommandException.class,
                () -> rig.spawns.copy(building, 0f, Optional.of(PLAYER)));
        assertTrue(unfinished.getMessage().contains("is still being built"), unfinished.getMessage());
        rig.runUntilBuilt(number);

        int copying = rig.copy(building);
        DevCommandException busy = assertThrows(DevCommandException.class,
                () -> rig.spawns.copy(building, 0f, Optional.of(PLAYER)));
        assertTrue(busy.getMessage().contains("is still being built"), busy.getMessage());
        rig.runUntilBuilt(copying);
    }

    @Test
    @DisplayName("a ship whose chunks are not resident is not guessed at: the command waits for them, never copies air")
    void unloadedChunks() {
        Rig rig = new Rig();
        ShipKey original = rig.built("drone");
        // Not resident when asked: refused at the command, with the way out.
        rig.harness.world.markRegionNotResident(original, true);
        DevCommandException refused = assertThrows(DevCommandException.class,
                () -> rig.spawns.copy(original, 0f, Optional.of(PLAYER)));
        assertTrue(refused.getMessage().contains("REGION_NOT_RESIDENT") && refused.getMessage().contains("try again"),
                refused.getMessage());
        rig.harness.world.markRegionNotResident(original, false);
        assertEquals(1, rig.spawns.count(), "only the drone spawned: a refused copy leaves nothing behind");
    }

    @Test
    @DisplayName("chunks that stop being resident part way through are waited for, then the copy is whole")
    void chunksGoMissingMidScan() {
        Rig rig = new Rig();
        ShipKey big = largeShip(rig, 400, 20, 20);
        int pads = rig.stage.padsStanding();
        int number = rig.copy(big);
        rig.harness.runUntil(null, 200, () -> rig.spawns.scan(number).orElseThrow().sectionsRead() > 0);
        long readBefore = rig.spawns.scan(number).orElseThrow().sectionsRead();
        assertTrue(readBefore > 0 && readBefore < rig.spawns.scan(number).orElseThrow().totalSections(),
                "the scan is under way: " + readBefore);

        rig.harness.world.markRegionNotResident(big, true);
        rig.harness.runUntil(null, 80, () -> false);
        assertEquals(readBefore, rig.spawns.scan(number).orElseThrow().sectionsRead(),
                "nothing is read from chunks that are not there");
        assertTrue(rig.spawns.scan(number).orElseThrow().residencyWaits() > 0);
        assertEquals(1, rig.spawns.count(), "still copying, not given up: " + rig.transcript());
        assertEquals(pads, rig.stage.padsStanding(), "nothing is built before the whole ship is read");
        assertTrue(rig.spawns.spawned().get(0).contains("blocks a few sections a tick"),
                rig.spawns.spawned().toString());

        rig.harness.world.markRegionNotResident(big, false);
        rig.runUntilBuilt(number);
        Map<BlockCell, BlockSection.Entry> source = rig.blocks(big);
        Map<BlockCell, BlockSection.Entry> copied = rig.blocks(rig.spawns.ship(number).orElseThrow().key());
        assertEquals(expected(source, shiftBetween(source, copied)), copied);
    }

    @Test
    @DisplayName("a source that goes away while it is read fails the copy by name and leaves nothing behind")
    void theSourceVanishesMidScan() {
        Rig rig = new Rig();
        ShipKey big = largeShip(rig, 400, 20, 20);
        int number = rig.copy(big);
        rig.harness.runUntil(null, 200, () -> rig.spawns.scan(number).orElseThrow().sectionsRead() > 0);
        assertEquals(1, rig.spawns.count());
        rig.harness.world.retire(big);
        rig.harness.runUntil(null, 200, () -> rig.spawns.count() == 0);
        assertEquals(0, rig.spawns.count(), rig.spawns.spawned().toString());
        assertTrue(rig.transcript().contains("failed") && rig.transcript().contains("ship#" + big.value()
                + " is no longer an active ship"), rig.transcript());
        assertEquals(0, rig.stage.padsStanding());
        assertEquals(0, rig.stage.forcedChunks(), "every chunk the scan forced is released");
        assertEquals(0, rig.stage.liveShips(), "no ship was built from nothing");
        assertFalse(rig.spawns.built(number));
    }

    @Test
    @DisplayName("Issue #473: a copy deleted while she is streamed in fails at once by name, not by her shipyard")
    void theCopyIsDeletedWhileSheIsStreamedIn() {
        Rig rig = new Rig();
        ShipKey big = largeShip(rig, 400, 20, 20);
        int whole = rig.blocks(big).size();
        int number = rig.copy(big);
        int[] stands = {0};
        rig.harness.runUntil(null, 3_000, () -> {
            rig.spawns.ship(number).ifPresent(copy -> stands[0] = rig.harness.systems.blocks()
                    .occupiedBlockCountOf(rig.handle(copy.key())).orElseThrow());
            return stands[0] > whole / 4;
        });
        assertTrue(stands[0] > whole / 4 && stands[0] < whole * 3 / 4, stands[0] + " of " + whole + " blocks are in");
        rig.stage.deletedByAnOperator(rig.spawns.ship(number).orElseThrow().key());
        int ticks = 0;
        while (rig.spawns.count() > 0 && ticks < 2 * ScenarioBuild.STREAMED_STALL_TICKS) {
            rig.harness.step(null);
            ticks++;
        }
        assertTrue(rig.transcript().contains(" was lost while she was being built"), rig.transcript());
        assertTrue(ticks <= 2, "the copy failed after " + ticks + " ticks");
        assertEquals(0, rig.stage.padsStanding());
        assertEquals(0, rig.stage.forcedChunks());
        assertEquals(0, rig.stage.liveShips());
    }

    @Test
    @DisplayName("a failure after the ship is read, with nowhere to build her, cleans up every pad, chunk and ship")
    void noRoomToBuild() {
        Rig rig = new Rig();
        ShipKey big = largeShip(rig, 400, 20, 20);
        // Everything round the source is occupied, so no candidate arena survives the survey.
        rig.stage.occupy(BlockRegion.between(new BlockCell(-4_000, -64, -4_000), new BlockCell(4_000, 300, 4_000)),
                "a crowd");
        rig.copy(big);
        rig.harness.runUntil(null, 3_000, () -> rig.spawns.count() == 0);
        assertEquals(0, rig.spawns.count(), rig.spawns.spawned().toString());
        assertTrue(rig.transcript().contains("no safe arena"), rig.transcript());
        assertEquals(0, rig.stage.padsStanding());
        assertEquals(0, rig.stage.forcedChunks(), "the scan's chunks and every candidate's are released");
        assertEquals(0, rig.stage.liveShips());
        rig.harness.step(null);
        assertEquals(ShipLifecycleState.ACTIVE, rig.harness.systems.directory().stateOf(big).orElseThrow());
        assertTrue(rig.blocks(big).size() > 1_000, "and the source is as it was");
    }

    // ------------------------------------------------------------------ scale

    @Test
    @DisplayName("a large hull is read a bounded number of sections a tick and streamed within the mutation budget")
    void aLargeHullIsReadAndBuiltInBoundedSteps() {
        Rig rig = new Rig();
        ShipKey big = largeShip(rig, 200, 40, 40);
        Map<BlockCell, BlockSection.Entry> source = rig.blocks(big);
        assertTrue(source.size() > 20_000, "a hull of real size: " + source.size());

        int number = rig.copy(big);
        long[] mostPerTick = {0};
        long[] ticks = {0};
        long[] last = {0};
        rig.harness.runUntil(null, 8_000, () -> {
            ShipScan scan = rig.spawns.scan(number).orElse(null);
            if (scan != null) {
                mostPerTick[0] = Math.max(mostPerTick[0], scan.sectionsRead() - last[0]);
                last[0] = scan.sectionsRead();
            }
            ticks[0]++;
            return rig.spawns.built(number) || rig.spawns.count() == 0;
        });
        assertTrue(rig.spawns.built(number), rig.spawns.spawned() + "\n" + rig.transcript());
        assertTrue(mostPerTick[0] > 0 && mostPerTick[0] <= ShipScan.SECTIONS_PER_TICK, "most sections one tick read: "
                + mostPerTick[0]);
        assertTrue(rig.spawns.scan(number).orElseThrow().sectionsRead() > ShipScan.SECTIONS_PER_TICK,
                "the hull took more than one tick to read");
        ShipKey copy = rig.spawns.ship(number).orElseThrow().key();
        Map<BlockCell, BlockSection.Entry> copied = rig.blocks(copy);
        assertEquals(expected(source, shiftBetween(source, copied)), copied);
    }

    @Test
    @DisplayName("the scan never reads more than its budget in one poll, and starts over when the ship is edited")
    void scanBudgetAndEdits() {
        Rig rig = new Rig();
        ShipKey big = largeShip(rig, 400, 20, 20);
        ShipScan scan = new ShipScan(big);
        ScenarioContext ctx = scanContext(rig);
        long previous = 0;
        int polls = 0;
        boolean edited = false;
        ShipScan.Result result;
        do {
            result = scan.advance(ctx);
            polls++;
            assertTrue(scan.sectionsRead() - previous <= ShipScan.SECTIONS_PER_TICK, "poll " + polls + " read "
                    + (scan.sectionsRead() - previous));
            previous = scan.sectionsRead();
            if (!edited && scan.sectionsRead() > 40) {
                // An edit a part-read ship cannot show: a block added in the hollow of the hull, where the scan has
                // already been.
                BlockCell low = minOf(rig.blocks(big));
                rig.harness.world.authorBlockChange(big, new BlockMutation.SetBlock(low.offset(1, 6, 8), IRON));
                edited = true;
            }
            assertTrue(polls < 5_000, "the scan finishes: " + result);
        } while (result.status() != ShipScan.Status.DONE && result.status() != ShipScan.Status.FAILED);
        assertEquals(ShipScan.Status.DONE, result.status(), result.reason());
        assertEquals(1, scan.restarts(), "the edit started the scan over once");
        assertEquals(rig.blocks(big).size(), scan.snapshot().blockCount(), "and the snapshot has the edit in it");
        assertTrue(polls > 4, "the ship took several polls: " + polls);
        scan.release(rig.stage);
    }

    @Test
    @DisplayName("a hull whose footprint passes the stage's pad cap rests on a keel strip, and the stage takes it")
    void aWideHullRestsOnAKeelStrip() {
        Rig rig = new Rig();
        ShipKey wide = largeShip(rig, 400, 60, 20);
        int number = rig.copy(wide);
        rig.runUntilBuilt(number);
        List<ScenarioStage.LaidPad> pads = rig.stage.padsLaid();
        assertEquals(1, pads.size());
        BlockRegion pad = pads.get(0).region();
        assertTrue(pad.cellCount() <= FakeScenarioStage.MAX_PAD_CELLS, "within what a live stage lays: "
                + pad.cellCount());
        assertTrue(pad.cellCount() <= ShipCopy.MAX_STRIP_CELLS + 2L * ShipCopy.STRIP_WIDTH,
                "a strip, not the footprint: " + pad.cellCount());
        long shortSide = Math.min(pad.max().x() - pad.min().x(), pad.max().z() - pad.min().z()) + 1;
        assertEquals(ShipCopy.STRIP_WIDTH, shortSide, "as wide as the Cosco's keel pad");
        Map<BlockCell, BlockSection.Entry> source = rig.blocks(wide);
        Map<BlockCell, BlockSection.Entry> copied = rig.blocks(rig.spawns.ship(number).orElseThrow().key());
        assertEquals(expected(source, shiftBetween(source, copied)), copied);
    }

    @Test
    @DisplayName("a standing copy keeps nothing she was read from; the asker is told but not excused from the survey")
    void theBuiltCopyLetsGoOfTheSnapshotAndTheAskerIsNotExcused() {
        Rig rig = new Rig();
        ShipKey big = largeShip(rig, 200, 40, 40);
        int number = rig.copy(big);
        rig.runUntilBuilt(number);
        assertTrue(rig.spawns.scan(number).orElseThrow().sectionsRead() > 0);
        assertEquals(0, rig.spawns.scan(number).orElseThrow().snapshot().blockCount(),
                "the snapshot is not kept for as long as the copy stands");
        assertFalse(rig.stage.obstructionExceptions().isEmpty(), "the survey looked");
        assertTrue(rig.stage.obstructionExceptions().stream().allMatch(Optional::isEmpty),
                "the player may be standing where she would be built, so the survey must count them");
        assertTrue(rig.stage.announcedTo().stream().allMatch(told -> told.equals(Optional.of(PLAYER))),
                "and everything is still said to the player: " + rig.stage.announcedTo());
        assertFalse(rig.stage.announcedTo().isEmpty());
    }

    @Test
    @DisplayName("a source that moves while she is read is surveyed where she is by the time the copy is placed")
    void theSiteFollowsASourceThatMoved() {
        Rig rig = new Rig();
        ShipKey big = largeShip(rig, 400, 20, 20);
        int number = rig.copy(big);
        rig.harness.runUntil(null, 200, () -> rig.spawns.scan(number).orElseThrow().sectionsRead() > 0);
        ShipFrame was = rig.harness.world.frameOf(big);
        rig.harness.world.reposition(big, new WorldPoint(was.worldAnchor().x() + 3_000, was.worldAnchor().y(),
                was.worldAnchor().z()), dev.voidcraft.model.space.Rotation.IDENTITY);
        rig.runUntilBuilt(number);
        WorldBox source = WorldBox.of(rig, big);
        WorldBox copy = WorldBox.of(rig, rig.spawns.ship(number).orElseThrow().key());
        assertTrue(source.clearOf(copy), "clear of the source where she is now");
        assertTrue(Math.abs(copy.minX() - source.minX()) < 1_200, "beside her new position, not her old one: copy "
                + copy + ", source " + source);
    }

    @Test
    @DisplayName("a block port that reads a cell at a time still copies every block, and says state is lost")
    void theCellByCellFallbackCopiesBlocksAndSaysWhatItLoses() {
        Rig rig = new Rig();
        ShipKey original = rig.built("drone");
        BlockCell stair = minOf(rig.blocks(original)).offset(0, 12, 0);
        rig.commit(original, new BlockMutation.SetBlock(stair, STAIRS, Optional.of(BlockFacing.EAST),
                BlockProperties.of(Map.of("half", "top"))));
        Map<BlockCell, BlockSection.Entry> source = rig.blocks(original);
        rig.harness.world.sectionReads(false);
        int number = rig.copy(original);
        rig.runUntilBuilt(number);
        rig.harness.world.sectionReads(true);
        assertTrue(rig.transcript().contains("reads a cell at a time"), rig.transcript());
        Map<BlockCell, BlockSection.Entry> copied = rig.blocks(rig.spawns.ship(number).orElseThrow().key());
        BlockCell shift = shiftBetween(source, copied);
        Map<BlockCell, BlockSection.Entry> noState = new LinkedHashMap<>();
        source.forEach((cell, entry) -> noState.put(translate(cell, shift),
                new BlockSection.Entry(entry.type(), entry.solid(), entry.facing())));
        assertEquals(noState, copied, "every type and facing, and no state property");
    }

    @Test
    @DisplayName("a source that grows past the extent that was read starts the scan over, and the copy has the growth")
    void growthPastTheExtentRestartsTheScan() {
        Rig rig = new Rig();
        ShipKey big = largeShip(rig, 400, 20, 20);
        ShipScan scan = new ShipScan(big);
        ScenarioContext ctx = scanContext(rig);
        boolean grown = false;
        ShipScan.Result result;
        int polls = 0;
        do {
            result = scan.advance(ctx);
            if (!grown && scan.sectionsRead() > 40) {
                BlockCell beyond = new BlockCell(8_192 + 200 + 40, 130, 8_192);
                rig.harness.world.authorBlockChange(big, new BlockMutation.SetBlock(beyond, IRON));
                grown = true;
            }
            assertTrue(++polls < 5_000);
        } while (result.status() != ShipScan.Status.DONE && result.status() != ShipScan.Status.FAILED);
        assertEquals(ShipScan.Status.DONE, result.status(), result.reason());
        assertEquals(1, scan.restarts());
        assertEquals(rig.blocks(big).size(), scan.snapshot().blockCount());
        assertTrue(scan.snapshot().entryAt(new BlockCell(8_192 + 200 + 40, 130, 8_192)).type().equals(IRON),
                "the block that grew her extent is in the snapshot");
        scan.release(rig.stage);
    }

    @Test
    @DisplayName("a ship edited on every pass is given up on by name after three restarts, never half copied")
    void aShipThatKeepsChangingFailsTheScan() {
        Rig rig = new Rig();
        ShipKey big = largeShip(rig, 400, 20, 20);
        ShipScan scan = new ShipScan(big);
        ScenarioContext ctx = scanContext(rig);
        BlockCell low = minOf(rig.blocks(big));
        int editedPass = -1;
        int added = 0;
        long passStart = 0;
        int seenRestarts = 0;
        ShipScan.Result result;
        int polls = 0;
        do {
            result = scan.advance(ctx);
            if (scan.restarts() != seenRestarts) {
                seenRestarts = scan.restarts();
                passStart = scan.sectionsRead();
            }
            // Once the pass is well under way (its first sections are read), add a block in the hollow of the first
            // layer, which is one of them: at the pass's end the ship holds a block it did not read.
            if (editedPass != scan.restarts() && scan.sectionsRead() - passStart > ShipScan.SECTIONS_PER_TICK
                    && result.status() == ShipScan.Status.READ) {
                rig.harness.world.authorBlockChange(big,
                        new BlockMutation.SetBlock(low.offset(1, 6, 3 + added++), IRON));
                editedPass = scan.restarts();
            }
            assertTrue(++polls < 10_000, "ends: " + result);
        } while (result.status() != ShipScan.Status.DONE && result.status() != ShipScan.Status.FAILED);
        assertEquals(ShipScan.Status.FAILED, result.status());
        assertTrue(result.reason().contains("was edited 4 times"), result.reason());
        assertEquals(ShipScan.MAX_RESTARTS, scan.restarts());
        scan.release(rig.stage);
        assertEquals(0, rig.stage.forcedChunks(), "even a scan that gave up gives its chunks back");
    }

    @Test
    @DisplayName("a source on her side is boxed as she lies, so her ring is sized by what she covers on the ground")
    void aShipOnHerSideIsBoxedAsSheLies() {
        Rig rig = new Rig();
        ShipKey big = largeShip(rig, 400, 20, 20);
        int flat = ShipCopySite.of(rig.harness.systems, big).rings()[0];
        assertTrue(flat >= 200, "lying along the ground she covers 400 blocks: ring " + flat);
        ShipFrame frame = rig.harness.world.frameOf(big);
        rig.harness.world.reposition(big, frame.worldAnchor(), dev.voidcraft.model.space.Rotation.ofAxisAngle(0, 0, 1,
                Math.PI / 2));
        int upright = ShipCopySite.of(rig.harness.systems, big).rings()[0];
        assertTrue(upright < flat / 2, "stood on her tail she covers about 20 by 20: ring " + upright + ", was "
                + flat);
    }

    // ------------------------------------------------------------------ helpers

    /** A context for driving a scan by hand, as a run's step does. */
    private static ScenarioContext scanContext(Rig rig) {
        return new ScenarioContext(1, "scan-test", rig.harness.systems, rig.stage,
                new ScenarioStartRequest(FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.empty(),
                        java.util.OptionalInt.empty()));
    }

    /** The oracle's expected copy: every source cell moved by one shift, nothing else. */
    private static Map<BlockCell, BlockSection.Entry> expected(Map<BlockCell, BlockSection.Entry> source,
            BlockCell shift) {
        Map<BlockCell, BlockSection.Entry> moved = new LinkedHashMap<>();
        source.forEach((cell, entry) -> moved.put(translate(cell, shift), new BlockSection.Entry(entry.type(),
                entry.solid(), entry.facing(), CopiedBlockState.carried(entry.type(), entry.properties()))));
        return moved;
    }

    private static BlockCell translate(BlockCell cell, BlockCell shift) {
        return new BlockCell(cell.x() + shift.x(), cell.y() + shift.y(), cell.z() + shift.z());
    }

    private static Comparator<BlockCell> cellOrder() {
        return Comparator.comparingInt(BlockCell::x).thenComparingInt(BlockCell::y).thenComparingInt(BlockCell::z);
    }

    /**
     * A big hollow hull of plating with a spine of conduit, made as the engine would hand it over: a ship the stage
     * did not build, so it has no spawn run, no pad and no chunks held for it.
     */
    private static ShipKey largeShip(Rig rig, int length, int width, int height) {
        BlockCell centre = new BlockCell(8_192, 128, 8_192);
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                blocks.put(centre.offset(dx, 0, dz), new BlockTypeId("minecraft", "stone"));
            }
        }
        for (int x = 0; x < length; x++) {
            for (int y = 0; y < height; y++) {
                for (int z = 0; z < width; z++) {
                    boolean shell = x == 0 || x == length - 1 || y == 0 || y == height - 1 || z == 0 || z == width - 1;
                    if (shell) {
                        blocks.put(centre.offset(x - length / 2, y + 1, z - width / 2), ScenarioHulls.PLATING);
                    }
                }
            }
            blocks.put(centre.offset(x - length / 2, 2, 0), PowerTypes.CONDUIT_BLOCK);
        }
        blocks.put(centre.offset(0, 3, 0), ThrusterTypes.MAIN_ENGINE_BLOCK);
        ShipFrame frame = new ShipFrame(FakeShipWorld.OVERWORLD, centre.centreInModel(),
                new WorldPoint(-1_200.5, 80.5, 400.5), dev.voidcraft.model.space.Rotation.IDENTITY, 1.0);
        BlockRegion claim = BlockRegion.between(centre.offset(-1_024, -128, -1_024), centre.offset(1_023, 383, 1_023));
        ShipKey ship = rig.harness.world.addShip(frame, new dev.voidcraft.model.ship.MassProperties(
                blocks.size() * 500.0, new ModelPoint(centre.x() + 0.5, centre.y() + 0.5, centre.z() + 0.5)),
                blocks, claim);
        rig.harness.world.suspend(ship);
        rig.harness.world.reload(ship);
        rig.harness.runUntil(null, 50, () -> rig.harness.systems.directory().stateOf(ship).isAvailable()
                && rig.harness.systems.directory().stateOf(ship).orElseThrow() == ShipLifecycleState.ACTIVE);
        rig.settle(ship);
        return ship;
    }

    /** A ship's reactors, and the way to change their runtime state. */
    private record ReactorsOf(Rig rig, ShipKey ship) {

        void scramAll() {
            ShipHandle handle = rig.handle(ship);
            for (ComponentRecord record : rig.harness.systems.registry().recordsOf(ship)) {
                if (record.typeId().equals(PowerTypes.GENERATOR)) {
                    rig.harness.systems.reactors().scram(handle, record.key());
                }
            }
            rig.harness.step(null);
        }

        List<ReactorMode> modes() {
            return new ScenarioReadouts(rig.harness.systems).reactors(ship).values().stream()
                    .map(status -> status.state().mode()).toList();
        }
    }

    /** A ship's world box, from her frame and her extent. */
    private record WorldBox(double minX, double maxX, double minZ, double maxZ) {

        static WorldBox of(Rig rig, ShipKey ship) {
            ShipFrame frame = rig.harness.world.frameOf(ship);
            BlockRegion extent = rig.harness.systems.blocks().extentOf(rig.handle(ship)).orElseThrow();
            WorldPoint a = frame.toWorld(new ModelPoint(extent.min().x(), extent.min().y(), extent.min().z()));
            WorldPoint b = frame.toWorld(new ModelPoint(extent.max().x() + 1.0, extent.max().y() + 1.0,
                    extent.max().z() + 1.0));
            return new WorldBox(Math.min(a.x(), b.x()), Math.max(a.x(), b.x()), Math.min(a.z(), b.z()),
                    Math.max(a.z(), b.z()));
        }

        boolean clearOf(WorldBox other) {
            return maxX < other.minX || other.maxX < minX || maxZ < other.minZ || other.maxZ < minZ;
        }
    }
}
