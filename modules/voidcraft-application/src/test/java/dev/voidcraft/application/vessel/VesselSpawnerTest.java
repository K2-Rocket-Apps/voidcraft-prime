package dev.voidcraft.application.vessel;

import static dev.voidcraft.application.vessel.VesselRig.AT_X;
import static dev.voidcraft.application.vessel.VesselRig.AT_Y;
import static dev.voidcraft.application.vessel.VesselRig.AT_Z;
import static dev.voidcraft.application.vessel.VesselRig.KEY;
import static dev.voidcraft.application.vessel.VesselRig.SPACE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.vessel.VesselCause;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.VesselLabel;
import dev.voidcraft.model.content.VesselRecordState;
import dev.voidcraft.model.content.VesselTemplate;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class VesselSpawnerTest {

    private static final String LABEL = VesselLabel.of(KEY, 1);
    private static final CelestialKey SECOND = new CelestialKey("voidcraft", "cradle_skiff_b");
    private static final CelestialKey THIRD = new CelestialKey("voidcraft", "cradle_skiff_c");

    /** Every block the built ship should hold: the plate minus its removals, with the turned template on top. */
    private static Map<BlockCell, BlockTypeId> expectedBlocks(VesselRig rig, ShipKey ship, VesselTemplate template,
            BlockFacing bow, int x, int z) {
        VesselTemplate turned = template.turnedBowToward(bow);
        BlockCell centre = rig.plateCell(ship, x, AT_Y, z);
        Map<BlockCell, BlockTypeId> expected = new HashMap<>();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                expected.put(new BlockCell(centre.x() + dx, centre.y(), centre.z() + dz),
                        dev.voidcraft.adapter.fake.FakeShipWorld.STONE);
            }
        }
        for (BlockCell removal : turned.plateRemovals()) {
            expected.remove(new BlockCell(centre.x() + removal.x(), centre.y() + removal.y(),
                    centre.z() + removal.z()));
        }
        for (VesselTemplate.Block block : turned.blocks()) {
            expected.put(new BlockCell(centre.x() + block.cell().x(), centre.y() + block.cell().y(),
                    centre.z() + block.cell().z()), block.type());
        }
        return expected;
    }

    private static ShipKey onlyShip(VesselRig rig, String label) {
        List<ShipKey> ships = rig.shipsLabelled(label);
        assertEquals(1, ships.size(), "ships carrying " + label);
        return ships.get(0);
    }

    private static int commits(VesselRig rig) {
        return (int) rig.log.stream().filter(line -> line.startsWith("commit ")).count();
    }

    private static void edit(VesselRig rig, ShipKey ship, BlockMutation... mutations) {
        ShipHandle handle = rig.world.directory().resolve(ship).orElseThrow();
        rig.world.blocks().commit(new BlockMutationPlan(handle, new PlanId(7), List.of(mutations)));
    }

    @Nested
    @DisplayName("a declared vessel is built")
    class Build {

        @Test
        @DisplayName("once, at its place, with the template's blocks and the plate minus its removals; ledger STANDING "
                + "and bound")
        void builtOnceAtItsPlace() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            ShipKey ship = onlyShip(rig, LABEL);
            BlockCell plate = rig.plateCell(ship, AT_X, AT_Y, AT_Z);
            ShipFrame frame = rig.world.frameOf(ship);
            WorldPoint centre = frame.toWorld(new ModelPoint(plate.x() + 0.5, plate.y() + 0.5, plate.z() + 0.5));
            assertEquals(AT_X + 0.5, centre.x(), 1.0);
            assertEquals(AT_Y + 0.5, centre.y(), 1.0);
            assertEquals(AT_Z + 0.5, centre.z(), 1.0);
            assertEquals(expectedBlocks(rig, ship, VesselRig.tug(), BlockFacing.WEST, AT_X, AT_Z),
                    rig.world.placedBlocks(ship));
            assertEquals(VesselRecordState.STANDING, rig.recordOf(KEY, 1).state());
            assertEquals(ship, rig.bound.get(KEY));
            assertEquals(1, rig.yard.assembleCalls());
            assertTrue(rig.infos.stream()
                    .anyMatch(line -> line.startsWith("vessel voidcraft:cradle_skiff r1 STANDING")),
                    rig.infos.toString());
        }

        @Test
        @DisplayName("in the order the design says: intent durable, assemble, hold, plans, arrived, world saved, "
                + "standing durable, bind")
        void effectOrder() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            List<String> markers = List.of("ledger SPAWNING r1", "durable SPAWNING r1", "assemble", "arrival hold",
                    "commit ", "arrival arrived", "save", "ledger STANDING r1", "durable STANDING r1",
                    "bind " + KEY);
            int at = -1;
            for (String marker : markers) {
                int found = -1;
                for (int i = at + 1; i < rig.log.size(); i++) {
                    if (rig.log.get(i).startsWith(marker)) {
                        found = i;
                        break;
                    }
                }
                assertTrue(found > at, marker + " must come after index " + at + " in " + rig.log);
                at = found;
            }
        }

        @Test
        @DisplayName("not during the startup grace, and then without waiting for a player")
        void notDuringTheGrace() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.run(VesselSpawner.STARTUP_GRACE_TICKS - 5);
            assertEquals(0, rig.yard.assembleCalls());
            assertEquals(0, rig.ledger.puts);
            assertEquals(Optional.of(VesselCause.STARTUP_GRACE), rig.spawner.view(KEY).orElseThrow().cause());
            rig.runUntilStanding(KEY, 800);
        }

        @Test
        @DisplayName("one vessel at a time, and attempts at least 20 ticks apart")
        void oneAtATimeAndPaced() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.declared(KEY, VesselRig.tug(), 1, AT_X, AT_Z, BlockFacing.WEST),
                    VesselRig.declared(SECOND, VesselRig.tug(), 1, AT_X + 300, AT_Z, BlockFacing.NORTH),
                    VesselRig.declared(THIRD, VesselRig.tug(), 1, AT_X + 600, AT_Z, BlockFacing.EAST));
            int guard = 0;
            while (rig.spawner.built() < 3 && guard++ < 3_000) {
                rig.tick();
                long begun = rig.ledger.memory.records().stream()
                        .filter(r -> r.state() == VesselRecordState.SPAWNING).count();
                assertTrue(begun <= 1, "two vessels begun at once at tick " + rig.now);
            }
            assertEquals(3, rig.spawner.built());
            for (int i = 1; i < rig.assembleTicks.size(); i++) {
                assertTrue(rig.assembleTicks.get(i) - rig.assembleTicks.get(i - 1) >= VesselSpawner.ATTEMPT_GAP_TICKS,
                        rig.assembleTicks.toString());
            }
            assertEquals(3, rig.yard.shipCount());
        }

        @Test
        @DisplayName("within the per-tick budget, with commits only from commit(), and a backlog that says so")
        void budget() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.declared(KEY, VesselRig.solid(20, 20, 23), 1, AT_X, AT_Z, BlockFacing.SOUTH));
            int mostInOneCommit = 0;
            boolean sawBacklog = false;
            int guard = 0;
            while (!rig.standing(KEY, 1) && guard++ < 2_000) {
                rig.yard.reconcile();
                List<ShipKey> ships = rig.shipsLabelled(LABEL);
                int before = ships.isEmpty() ? 0 : rig.blockCount(ships.get(0));
                rig.spawner.tick(rig.now);
                int afterTick = ships.isEmpty() ? 0 : rig.blockCount(ships.get(0));
                assertEquals(before, afterTick, "tick() commits nothing");
                rig.spawner.commit(rig.now);
                int afterCommit = ships.isEmpty() ? 0 : rig.blockCount(ships.get(0));
                mostInOneCommit = Math.max(mostInOneCommit, afterCommit - afterTick);
                sawBacklog |= rig.spawner.view(KEY).flatMap(VesselView::cause)
                        .map(c -> c == VesselCause.BUDGET_BACKLOG).orElse(false);
                rig.now++;
            }
            assertTrue(rig.standing(KEY, 1));
            assertTrue(mostInOneCommit <= 2_048 + 4_095, "at most the budget plus one whole plan: " + mostInOneCommit);
            assertTrue(mostInOneCommit > 0);
            assertTrue(sawBacklog, "a build that needs several ticks says it is waiting on the budget");
            assertEquals(49 + 9_200, rig.blockCount(onlyShip(rig, LABEL)));
        }

        @Test
        @DisplayName("a keel reaching 64 blocks from her plate, beyond the two chunks a live ship keeps resident, is "
                + "held first and stands whole")
        void aLongKeelIsHeldResidentAndStands() {
            VesselRig rig = new VesselRig();
            VesselTemplate keel = VesselRig.solid(3, 1, 129);
            // ADR-0030's fifth amendment: two chunks round her own, so 32 cells at the least.
            rig.world.everyShipResidentWithinHullPlus(32);
            rig.declare(VesselRig.declared(KEY, keel, 1, AT_X, AT_Z, BlockFacing.SOUTH));
            for (int i = 0; i < 3_000 && !rig.standing(KEY, 1); i++) {
                rig.tick();
            }
            assertTrue(rig.standing(KEY, 1), rig.spawner.status() + " " + rig.warns);
            ShipKey ship = onlyShip(rig, LABEL);
            assertEquals(49 + 3 * 129, rig.blockCount(ship));
            BlockCell centre = rig.plateCell(ship, AT_X, AT_Y, AT_Z);
            VesselTemplate turned = keel.turnedBowToward(BlockFacing.SOUTH);
            int minX = turned.blocks().stream().mapToInt(b -> b.cell().x()).min().orElseThrow();
            int maxX = turned.blocks().stream().mapToInt(b -> b.cell().x()).max().orElseThrow();
            int minZ = turned.blocks().stream().mapToInt(b -> b.cell().z()).min().orElseThrow();
            int maxZ = turned.blocks().stream().mapToInt(b -> b.cell().z()).max().orElseThrow();
            assertEquals(Optional.of(dev.voidcraft.model.space.BlockRegion.between(
                            new BlockCell(centre.x() + minX, centre.y() + 1, centre.z() + minZ),
                            new BlockCell(centre.x() + maxX, centre.y() + 1, centre.z() + maxZ))),
                    rig.world.heldResident(ship), "the spawner holds the template's own footprint");
        }

        @Test
        @DisplayName("then nothing: 1,000 idle ticks make no yard call and no ledger write")
        void idleCostsNothing() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            rig.run(10);
            Map<String, Integer> calls = new HashMap<>(rig.yardCalls);
            int puts = rig.ledger.puts;
            int effects = rig.log.size();
            rig.run(1_000);
            assertEquals(calls, rig.yardCalls, "no call to the engine");
            assertEquals(puts, rig.ledger.puts);
            assertEquals(effects, rig.log.size());
        }
    }

    @Nested
    @DisplayName("a site that is not fit")
    class Sites {

        @Test
        @DisplayName("a player in the hull's volume defers it, names why, builds nothing, and it proceeds when the "
                + "player leaves")
        void aPlayerInTheWay() {
            VesselRig rig = new VesselRig();
            rig.yard.placePlayer(SPACE, new BlockCell(AT_X, AT_Y + 2, AT_Z));
            rig.declare(VesselRig.skiff());
            rig.run(600);
            assertEquals(0, rig.yard.assembleCalls());
            assertEquals(Optional.of(VesselCause.SITE_OCCUPIED), rig.spawner.view(KEY).orElseThrow().cause());
            assertTrue(rig.warns.stream().anyMatch(w -> w.contains("SITE_OCCUPIED")), rig.warns.toString());
            rig.yard.removePlayers();
            rig.runUntilStanding(KEY, 1_000);
        }

        @Test
        @DisplayName("a parked ship is never adopted and never deleted, and the vessel waits")
        void aParkedShip() {
            VesselRig rig = new VesselRig();
            ShipKey parked = rig.yard.parkShip(SPACE,
                    rig.box(AT_X - 5, AT_Y - 1, AT_Z - 5, AT_X + 5, AT_Y + 5, AT_Z + 5));
            rig.declare(VesselRig.skiff());
            rig.run(1_000);
            assertEquals(0, rig.yard.assembleCalls());
            assertEquals(0, rig.yard.deleteCalls());
            assertTrue(rig.world.directory().resolve(parked).isAvailable(), "the parked ship stands");
            assertEquals(Optional.of(VesselCause.SITE_OCCUPIED), rig.spawner.view(KEY).orElseThrow().cause());
        }

        @Test
        @DisplayName("a block in the way defers it")
        void aBlock() {
            VesselRig rig = new VesselRig();
            rig.yard.placeWorldBlock(SPACE, new BlockCell(AT_X + 1, AT_Y + 4, AT_Z));
            rig.declare(VesselRig.skiff());
            rig.run(600);
            assertEquals(0, rig.yard.assembleCalls());
            assertEquals(Optional.of(VesselCause.SITE_OCCUPIED), rig.spawner.view(KEY).orElseThrow().cause());
        }

        @Test
        @DisplayName("chunks that are not loaded are kept resident while it waits, and it builds once they are")
        void chunksNotResident() {
            VesselRig rig = new VesselRig();
            rig.yard.markUnloaded(SPACE, rig.box(AT_X + 2, AT_Y, AT_Z, AT_X + 40, AT_Y + 5, AT_Z + 5));
            rig.declare(VesselRig.skiff());
            rig.run(400);
            assertEquals(0, rig.yard.assembleCalls());
            assertEquals(Optional.of(VesselCause.CHUNKS_NOT_RESIDENT), rig.spawner.view(KEY).orElseThrow().cause());
            assertFalse(rig.tickets.isEmpty(), "the site's chunks are asked to stay while it waits");
            rig.yard.markLoaded();
            rig.runUntilStanding(KEY, 1_000);
        }

        @Test
        @DisplayName("a procedural object that reaches the hull stops a new build, names it, and a reload that clears "
                + "it lets the build go on")
        void aPlannedObject() {
            VesselRig rig = new VesselRig();
            VesselSpawner.Declared skiff = VesselRig.skiff();
            rig.spawner.catalogChanged(List.of(new VesselSpawner.Declared(skiff.key(), skiff.spawn(), skiff.template(),
                    Optional.of("voidcraft:belt_rocks/g2/3.4.1 (ASTEROID, radius 30 m)"))), 2_048);
            rig.run(600);
            assertEquals(0, rig.yard.assembleCalls());
            assertEquals(Optional.of(VesselCause.SITE_OVERLAPS_PLANNED), rig.spawner.view(KEY).orElseThrow().cause());
            assertTrue(rig.warns.stream().anyMatch(w -> w.contains("belt_rocks/g2/3.4.1")), rig.warns.toString());
            rig.declare(skiff);
            rig.runUntilStanding(KEY, 1_000);
        }

        @Test
        @DisplayName("a vessel that stands is bound as usual when a procedural object now reaches its site")
        void aPlannedObjectDoesNotUnsettleAStandingVessel() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            rig.yard.save();
            ShipKey ship = onlyShip(rig, LABEL);
            rig.boot();
            VesselSpawner.Declared skiff = VesselRig.skiff();
            rig.spawner.catalogChanged(List.of(new VesselSpawner.Declared(skiff.key(), skiff.spawn(), skiff.template(),
                    Optional.of("voidcraft:belt_rocks/g2/3.4.1 (ASTEROID, radius 30 m)"))), 2_048);
            rig.run(800);
            assertEquals("STANDING", rig.spawner.view(KEY).orElseThrow().state());
            assertEquals(ship, rig.bound.get(KEY));
            assertEquals(1, rig.yard.assembleCalls());
        }

        @Test
        @DisplayName("a ship carrying another vessel's label is never adopted, nor deleted")
        void anotherLabel() {
            VesselRig rig = new VesselRig();
            ShipKey other = rig.yard.impostor(SPACE, new BlockCell(AT_X + 900, AT_Y, AT_Z),
                    VesselLabel.of(SECOND, 1));
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            assertEquals(0, rig.yard.deleteCalls());
            assertTrue(rig.world.directory().resolve(other).isAvailable());
            assertNotEquals(other, onlyShip(rig, LABEL));
        }
    }

    @Nested
    @DisplayName("a restart")
    class Restart {

        @Test
        @DisplayName("never builds or commits again, and leaves a world a player changed exactly as it is")
        void leavesTheWorldAlone() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            ShipKey ship = onlyShip(rig, LABEL);
            BlockCell plate = rig.plateCell(ship, AT_X, AT_Y, AT_Z);
            BlockCell removed = new BlockCell(plate.x() - 2, plate.y() + 1, plate.z());
            BlockCell added = new BlockCell(plate.x(), plate.y() + 30, plate.z());
            edit(rig, ship, new BlockMutation.RemoveBlock(removed),
                    new BlockMutation.SetBlock(added, new BlockTypeId("minecraft", "glass")));
            Map<BlockCell, BlockTypeId> changed = new HashMap<>(rig.world.placedBlocks(ship));
            assertFalse(changed.containsKey(removed));
            int commits = commits(rig);
            int puts = rig.ledger.puts;
            rig.boot();
            rig.declare(VesselRig.skiff());
            rig.run(1_500);
            assertEquals(changed, rig.world.placedBlocks(ship));
            assertEquals(commits, commits(rig));
            assertEquals(1, rig.yard.assembleCalls());
            assertEquals(puts, rig.ledger.puts);
            assertEquals(ship, rig.bound.get(KEY));
        }

        @Test
        @DisplayName("after a hard stop that mints every key again, finds the ship by its label and binds the new key")
        void followsAReMintedKey() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            rig.yard.save();
            ShipKey before = onlyShip(rig, LABEL);
            rig.crash(true, true);
            rig.declare(VesselRig.skiff());
            rig.run(800);
            ShipKey after = onlyShip(rig, LABEL);
            assertNotEquals(before, after);
            assertEquals(after, rig.bound.get(KEY), "the binding follows the label, not the stored key");
            assertEquals(1, rig.yard.assembleCalls());
            assertEquals("STANDING", rig.spawner.view(KEY).orElseThrow().state());
        }
    }

    @Nested
    @DisplayName("a vessel the ledger says stands and the world cannot find")
    class Lost {

        @Test
        @DisplayName("a destroyed vessel is unresolved, named, and 3,000 ticks later nothing was built")
        void destroyed() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            rig.yard.destroyShip(onlyShip(rig, LABEL));
            rig.boot();
            rig.declare(VesselRig.skiff());
            rig.run(3_000);
            assertEquals(1, rig.yard.assembleCalls());
            VesselView view = rig.spawner.view(KEY).orElseThrow();
            assertEquals("UNRESOLVED", view.state());
            assertEquals(Optional.of(VesselCause.NO_SHIP_WITH_LABEL), view.cause());
        }

        @Test
        @DisplayName("a renamed ship is the same: the ship is the player's, and nothing is built")
        void renamed() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            rig.yard.relabel(onlyShip(rig, LABEL), "my-own-ship");
            rig.boot();
            rig.declare(VesselRig.skiff());
            rig.run(3_000);
            assertEquals(1, rig.yard.assembleCalls());
            assertEquals(Optional.of(VesselCause.NO_SHIP_WITH_LABEL), rig.spawner.view(KEY).orElseThrow().cause());
        }

        @Test
        @DisplayName("two ships with the label are ambiguous, and nothing is deleted or built")
        void ambiguous() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            rig.yard.impostor(SPACE, new BlockCell(AT_X + 900, AT_Y, AT_Z), LABEL);
            rig.boot();
            rig.declare(VesselRig.skiff());
            rig.run(1_000);
            assertEquals(Optional.of(VesselCause.LABEL_AMBIGUOUS), rig.spawner.view(KEY).orElseThrow().cause());
            assertEquals(0, rig.yard.deleteCalls());
            assertEquals(1, rig.yard.assembleCalls());
        }
    }

    @Nested
    @DisplayName("generations")
    class Generations {

        @Test
        @DisplayName("an edited place is DRIFTED, commits nothing, and the ship stays")
        void editedPlace() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            int commits = commits(rig);
            rig.boot();
            rig.declare(VesselRig.declared(KEY, VesselRig.tug(), 1, AT_X + 50, AT_Z, BlockFacing.WEST));
            rig.run(1_000);
            VesselView view = rig.spawner.view(KEY).orElseThrow();
            assertEquals("STANDING", view.state());
            assertTrue(view.drifted());
            assertEquals(commits, commits(rig));
            assertEquals(1, rig.yard.assembleCalls());
            assertTrue(rig.warns.stream().anyMatch(w -> w.contains("DRIFTED")), rig.warns.toString());
        }

        @Test
        @DisplayName("an edited bow and an edited template are DRIFTED too")
        void editedBowAndTemplate() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            rig.boot();
            rig.declare(VesselRig.declared(KEY, VesselRig.tug(), 1, AT_X, AT_Z, BlockFacing.NORTH));
            rig.run(600);
            assertTrue(rig.spawner.view(KEY).orElseThrow().drifted());
            rig.boot();
            VesselTemplate bigger = VesselRig.solid(5, 5, 5);
            rig.declare(VesselRig.declared(KEY, bigger, 1, AT_X, AT_Z, BlockFacing.WEST));
            rig.run(600);
            assertTrue(rig.spawner.view(KEY).orElseThrow().drifted());
            assertEquals(1, rig.yard.assembleCalls());
        }

        @Test
        @DisplayName("a removed declaration is UNDECLARED and the ship stays; putting it back binds the ship again")
        void removedAndRestored() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            ShipKey ship = onlyShip(rig, LABEL);
            rig.boot();
            rig.declare();
            rig.run(500);
            assertEquals(1, rig.spawner.undeclared().size(), rig.spawner.undeclared().toString());
            assertTrue(rig.spawner.undeclared().get(0).contains("UNDECLARED"));
            assertEquals(0, rig.yard.deleteCalls());
            assertTrue(rig.world.directory().resolve(ship).isAvailable());
            rig.bound.clear();
            rig.declare(VesselRig.skiff());
            rig.run(500);
            assertEquals(ship, rig.bound.get(KEY));
            assertEquals(1, rig.yard.assembleCalls());
        }

        @Test
        @DisplayName("a raised revision builds a second ship and leaves the first untouched")
        void raisedRevision() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            ShipKey first = onlyShip(rig, LABEL);
            Map<BlockCell, BlockTypeId> firstBlocks = new HashMap<>(rig.world.placedBlocks(first));
            rig.declare(VesselRig.declared(KEY, VesselRig.tug(), 2, AT_X + 300, AT_Z, BlockFacing.WEST));
            rig.runUntilStanding(KEY, 1_500);
            ShipKey second = onlyShip(rig, VesselLabel.of(KEY, 2));
            assertNotEquals(first, second);
            assertEquals(firstBlocks, rig.world.placedBlocks(first));
            assertEquals(2, rig.ledger.records().size());
            assertEquals(0, rig.yard.deleteCalls());
            assertEquals(second, rig.bound.get(KEY));
        }
    }

    /**
     * Stalls a build: the moment the engine's new ship becomes visible to Voidcraft, and before the spawner has seen
     * it, its region is made not resident, so every read and commit is refused and nothing can be built.
     */
    private static ShipKey stallTheBuild(VesselRig rig) {
        for (int i = 0; i < 1_000; i++) {
            rig.yard.reconcile();
            List<ShipKey> ships = rig.shipsLabelled(LABEL);
            if (!ships.isEmpty()) {
                rig.world.markRegionNotResident(ships.get(0), true);
                return ships.get(0);
            }
            rig.spawner.tick(rig.now);
            rig.spawner.commit(rig.now);
            rig.now++;
        }
        throw new AssertionError("no ship was ever assembled");
    }

    @Nested
    @DisplayName("a build that cannot finish")
    class Aborts {

        @Test
        @DisplayName("after the stall deletes its own ship, tries again, and then stands")
        void stalledThenDeleted() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            ShipKey stalled = stallTheBuild(rig);
            rig.run(VesselSpawner.STALL_TICKS + 50);
            assertEquals(1, rig.yard.deleteCalls());
            assertTrue(rig.shipsLabelled(LABEL).isEmpty() || !rig.shipsLabelled(LABEL).contains(stalled));
            assertTrue(rig.warns.stream().anyMatch(w -> w.contains("BUILD_STALLED")), rig.warns.toString());
            rig.runUntilStanding(KEY, 2_000);
            assertEquals(2, rig.yard.assembleCalls());
            assertEquals(1, rig.shipsLabelled(LABEL).size());
        }

        @Test
        @DisplayName("with crew aboard it deletes nothing, says STUCK, and deletes once they are gone")
        void crewAboard() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            ShipKey stalled = stallTheBuild(rig);
            rig.world.placeActor(stalled, new ActorKey(9), new BlockCell(0, 0, 0));
            rig.run(VesselSpawner.STALL_TICKS + 300);
            assertEquals(0, rig.yard.deleteCalls(), "a ship with someone aboard is never deleted");
            assertEquals(Optional.of(VesselCause.STUCK), rig.spawner.view(KEY).orElseThrow().cause());
            assertTrue(rig.world.directory().resolve(stalled).isAvailable());
            rig.world.removeActor(stalled, new ActorKey(9));
            rig.run(2 * VesselSpawner.ATTEMPT_GAP_TICKS + 5);
            assertEquals(1, rig.yard.deleteCalls());
        }

        @Test
        @DisplayName("three refusals in a run is GAVE_UP, with its cause, and a catalog change starts a fresh count")
        void gaveUp() {
            VesselRig rig = new VesselRig();
            for (int i = 0; i < 3; i++) {
                rig.yard.refuseNext("the engine said no " + i);
            }
            rig.declare(VesselRig.skiff());
            rig.run(2_000);
            assertEquals(3, rig.yard.assembleCalls());
            VesselView view = rig.spawner.view(KEY).orElseThrow();
            assertEquals("UNRESOLVED", view.state());
            assertEquals(Optional.of(VesselCause.GAVE_UP), view.cause());
            rig.run(2_000);
            assertEquals(3, rig.yard.assembleCalls(), "given up means given up");
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 1_000);
            assertEquals(4, rig.yard.assembleCalls());
        }

        @Test
        @DisplayName("an engine refusal is named, and costs one attempt")
        void engineRefused() {
            VesselRig rig = new VesselRig();
            rig.yard.refuseNext("no plate for you");
            rig.declare(VesselRig.skiff());
            for (int i = 0; i < 400 && rig.yard.assembleCalls() == 0; i++) {
                rig.tick();
            }
            rig.run(2);
            assertEquals(Optional.of(VesselCause.ENGINE_REFUSED), rig.spawner.view(KEY).orElseThrow().cause());
            assertTrue(rig.warns.stream().anyMatch(w -> w.contains("no plate for you")), rig.warns.toString());
        }

        @Test
        @DisplayName("a ship that refuses to be tracked is reported BIND_REFUSED and left standing")
        void bindRefused() {
            VesselRig rig = new VesselRig();
            rig.refuseBind = true;
            rig.declare(VesselRig.skiff());
            rig.run(1_000);
            assertEquals(Optional.of(VesselCause.BIND_REFUSED), rig.spawner.view(KEY).orElseThrow().cause());
            assertEquals(VesselRecordState.STANDING, rig.recordOf(KEY, 1).state());
            assertEquals(1, rig.shipsLabelled(LABEL).size());
        }

        @Test
        @DisplayName("while one vessel builds, another says it is waiting for it")
        void otherVesselBuilding() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.declared(KEY, VesselRig.tug(), 1, AT_X, AT_Z, BlockFacing.WEST),
                    VesselRig.declared(SECOND, VesselRig.tug(), 1, AT_X + 300, AT_Z, BlockFacing.WEST));
            for (int i = 0; i < 400 && rig.spawner.building().isEmpty(); i++) {
                rig.tick();
            }
            assertEquals(Optional.of(KEY), rig.spawner.building());
            assertEquals(Optional.of(VesselCause.OTHER_VESSEL_BUILDING),
                    rig.spawner.view(SECOND).orElseThrow().cause());
        }
    }

    @Nested
    @DisplayName("an operator's despawn")
    class Despawn {

        @Test
        @DisplayName("is refused with a player aboard, and for a key with no record")
        void refusals() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            ShipKey ship = onlyShip(rig, LABEL);
            rig.world.placeActor(ship, new ActorKey(3), new BlockCell(0, 0, 0));
            VesselRefusal occupied = assertThrows(VesselRefusal.class, () -> rig.spawner.despawn(KEY));
            assertTrue(occupied.getMessage().startsWith("VESSEL_OCCUPIED"), occupied.getMessage());
            assertEquals(0, rig.yard.deleteCalls());
            VesselRefusal unknown = assertThrows(VesselRefusal.class,
                    () -> rig.spawner.despawn(new CelestialKey("voidcraft", "never_heard_of_it")));
            assertTrue(unknown.getMessage().startsWith("VESSEL_UNKNOWN"), unknown.getMessage());
        }

        @Test
        @DisplayName("is refused when the label finds two ships, and deletes nothing")
        void notResolved() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            rig.yard.impostor(SPACE, new BlockCell(AT_X + 900, AT_Y, AT_Z), LABEL);
            VesselRefusal two = assertThrows(VesselRefusal.class, () -> rig.spawner.despawn(KEY));
            assertTrue(two.getMessage().startsWith("VESSEL_NOT_RESOLVED"), two.getMessage());
            assertEquals(0, rig.yard.deleteCalls());
        }

        @Test
        @DisplayName("deletes only the ship that carries the label, then writes REMOVED, unbinds, and a restart "
                + "builds nothing")
        void deletesTheLabelledShipOnly() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            ShipKey neighbour = rig.yard.parkShip(SPACE,
                    rig.box(AT_X + 800, AT_Y, AT_Z, AT_X + 810, AT_Y + 5, AT_Z + 10));
            ShipKey ship = onlyShip(rig, LABEL);
            List<String> lines = rig.spawner.despawn(KEY);
            assertEquals(1, lines.size());
            assertTrue(lines.get(0).contains("REMOVED"));
            rig.run(5);
            assertEquals(1, rig.yard.deleteCalls());
            assertTrue(rig.shipsLabelled(LABEL).isEmpty());
            assertTrue(rig.world.directory().resolve(neighbour).isAvailable(), "the ship beside it stands");
            assertFalse(rig.world.directory().resolve(ship).isAvailable());
            assertEquals(VesselRecordState.REMOVED, rig.recordOf(KEY, 1).state());
            assertFalse(rig.bound.containsKey(KEY));
            assertTrue(rig.log.indexOf("delete") < rig.log.indexOf("ledger REMOVED r1"), "delete first: " + rig.log);
            rig.boot();
            rig.declare(VesselRig.skiff());
            rig.run(1_500);
            assertEquals(1, rig.yard.assembleCalls());
            assertEquals("REMOVED", rig.spawner.view(KEY).orElseThrow().state());
        }

        @Test
        @DisplayName("is harmless to a key that was minted again: the key the binding holds names the neighbour now, "
                + "and only the ship the label finds is deleted")
        void aReMintedKeyIsHarmless() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            rig.yard.save();
            ShipKey vessel = onlyShip(rig, LABEL);
            ShipKey neighbour = rig.yard.parkShip(SPACE,
                    rig.box(AT_X + 800, AT_Y, AT_Z, AT_X + 810, AT_Y + 5, AT_Z + 10));
            // ADR-0111 fact 5: after a hard stop the identity store mints the keys again, and the key the binding
            // holds can name another ship. Before the vessel is bound again the operator asks for it to go.
            rig.yard.swapKeys(vessel, neighbour);
            assertEquals(vessel, rig.bound.get(KEY), "the stale binding still holds the old key");
            rig.spawner.despawn(KEY);
            assertTrue(rig.shipsLabelled(LABEL).isEmpty(), "the vessel's own ship is gone");
            assertFalse(rig.world.directory().resolve(neighbour).isAvailable(),
                    "that ship now carries the other key, and is the one that was deleted");
            assertTrue(rig.world.directory().resolve(vessel).isAvailable(),
                    "the neighbour the stale key names is untouched");
            assertEquals(1, rig.yard.deleteCalls());
            assertFalse(rig.bound.containsKey(KEY),
                    "and the stale binding is dropped, so it does not track the neighbour");
        }

        @Test
        @DisplayName("is refused, deleting nothing recorded, when the engine does not delete the ship, and the record "
                + "stays STANDING")
        void theEngineDeclines() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            rig.yard.failDeletes(true);
            VesselRefusal declined = assertThrows(VesselRefusal.class, () -> rig.spawner.despawn(KEY));
            assertTrue(declined.getMessage().startsWith("VESSEL_NOT_RESOLVED"), declined.getMessage());
            assertTrue(declined.getMessage().contains("did not delete"), declined.getMessage());
            assertEquals(VesselRecordState.STANDING, rig.recordOf(KEY, 1).state());
            assertEquals(1, rig.shipsLabelled(LABEL).size());
        }

        @Test
        @DisplayName("is refused while the vessel is being built")
        void notWhileBuilding() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            for (int i = 0; i < 400 && rig.spawner.building().isEmpty(); i++) {
                rig.tick();
            }
            VesselRefusal building = assertThrows(VesselRefusal.class, () -> rig.spawner.despawn(KEY));
            assertTrue(building.getMessage().startsWith("VESSEL_BUILDING"), building.getMessage());
        }
    }

    @Nested
    @DisplayName("the ledger")
    class Ledger {

        @Test
        @DisplayName("an unreadable one stops spawning, says why once, and is never written to")
        void unusable() {
            VesselRig rig = new VesselRig();
            rig.ledger.unusable = "checksum mismatch";
            rig.declare(VesselRig.skiff());
            rig.run(1_500);
            assertEquals(0, rig.yard.assembleCalls());
            assertEquals(0, rig.ledger.puts);
            assertEquals(Optional.of(VesselCause.LEDGER_UNAVAILABLE), rig.spawner.view(KEY).orElseThrow().cause());
            assertEquals(1, rig.warns.stream().filter(w -> w.contains("checksum mismatch")).count(),
                    rig.warns.toString());
            assertTrue(rig.spawner.status().get(0).contains("UNUSABLE"));
        }

        @Test
        @DisplayName("a failed write of the intent builds nothing, and it is written again before anything is built")
        void failedIntent() {
            VesselRig rig = new VesselRig();
            rig.ledger.failNext = 1;
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 1_500);
            int firstAssemble = rig.log.indexOf("assemble");
            int secondDurable = rig.log.lastIndexOf("durable SPAWNING r1");
            assertTrue(rig.log.indexOf("durable SPAWNING r1") == secondDurable, "only the retry became durable");
            assertTrue(firstAssemble > secondDurable, rig.log.toString());
            assertEquals(1, rig.yard.assembleCalls());
        }
    }

    @Nested
    @DisplayName("the world save before STANDING")
    class Saving {

        @Test
        @DisplayName("a save that fails is tried again, and STANDING is written only after one succeeds")
        void aFailedSaveIsRetried() {
            VesselRig rig = new VesselRig();
            rig.saveFails = 2;
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 1_500);
            assertEquals(3, rig.log.stream().filter(line -> line.equals("save")).count(), "two failures and a success");
            assertEquals(1, rig.warns.stream().filter(w -> w.contains("could not be saved")).count(),
                    "said once for the streak: " + rig.warns);
            assertTrue(rig.log.indexOf("ledger STANDING r1") > rig.log.lastIndexOf("save"), rig.log.toString());
            assertTrue(rig.warns.stream().anyMatch(w -> w.contains("could not be saved")), rig.warns.toString());
            assertEquals(1, rig.log.stream().filter(line -> line.equals("arrival arrived")).count(),
                    "the arrival hold is released once, not once per attempt");
        }

        @Test
        @DisplayName("a world that cannot be saved is asked once a second, says why, and the ledger keeps saying "
                + "SPAWNING")
        void aWorldThatCannotBeSaved() {
            VesselRig rig = new VesselRig();
            rig.saveFails = 1_000_000;
            rig.declare(VesselRig.skiff());
            rig.run(400);
            long saves = rig.log.stream().filter(line -> line.equals("save")).count();
            assertTrue(saves >= 5 && saves <= 25, "about one attempt a second, not one a tick: " + saves);
            assertEquals(Optional.of(VesselCause.WORLD_NOT_SAVED), rig.spawner.view(KEY).orElseThrow().cause());
            assertEquals(VesselRecordState.SPAWNING, rig.recordOf(KEY, 1).state());
            rig.saveFails = 0;
            rig.runUntilStanding(KEY, 400);
            assertEquals(VesselRecordState.STANDING, rig.recordOf(KEY, 1).state());
        }
    }

    @Nested
    @DisplayName("a content reload")
    class Reload {

        @Test
        @DisplayName("does not interrupt a build, even one that removes the declaration")
        void doesNotInterrupt() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.declared(KEY, VesselRig.solid(20, 20, 23), 1, AT_X, AT_Z, BlockFacing.SOUTH));
            for (int i = 0; i < 600 && rig.spawner.building().isEmpty(); i++) {
                rig.tick();
            }
            rig.run(3);
            rig.declare();
            for (int i = 0; i < 1_000 && !rig.standing(KEY, 1); i++) {
                rig.tick();
            }
            assertTrue(rig.standing(KEY, 1));
            assertEquals(49 + 9_200, rig.blockCount(onlyShip(rig, LABEL)));
            assertEquals(1, rig.yard.assembleCalls());
        }
    }

    private static VesselSpawner.Declared big() {
        return VesselRig.declared(KEY, VesselRig.solid(20, 20, 23), 1, AT_X, AT_Z, BlockFacing.SOUTH);
    }

    /** A build that was interrupted after its ship was made and some of its blocks were committed, and saved. */
    private static VesselRig interruptedBuild() {
        VesselRig rig = new VesselRig();
        rig.declare(big());
        for (int i = 0; i < 2_000 && (rig.yard.assembleCalls() == 0 || commits(rig) == 0); i++) {
            rig.tick();
        }
        assertTrue(rig.yard.assembleCalls() == 1 && commits(rig) > 0, "the build is under way");
        rig.yard.save();
        rig.crash(true, false);
        return rig;
    }

    @Nested
    @DisplayName("adopting the ship of an interrupted build is never done blindly (review of Issue #414)")
    class Adoption {

        @Test
        @DisplayName("with crew aboard nothing is committed or deleted and the cause is ADOPT_REFUSED; once they have "
                + "left the build is finished")
        void crewAboard() {
            VesselRig rig = interruptedBuild();
            ShipKey ship = onlyShip(rig, LABEL);
            ActorKey crew = new ActorKey(7);
            rig.world.placeActor(ship, crew, new BlockCell(0, 0, 0));
            int commits = commits(rig);
            rig.declare(big());
            rig.run(1_200);
            assertEquals(commits, commits(rig), "nothing was committed to a ship people are aboard");
            assertEquals(0, rig.yard.deleteCalls());
            assertEquals(Optional.of(VesselCause.ADOPT_REFUSED), rig.spawner.view(KEY).orElseThrow().cause());
            assertTrue(rig.warns.stream().anyMatch(w -> w.contains("crew aboard")), rig.warns.toString());
            rig.world.removeActor(ship, crew);
            rig.runUntilStanding(KEY, 3_000);
            assertEquals(1, rig.yard.assembleCalls());
        }

        @Test
        @DisplayName("a declaration edited since the intent was written is not adopted, whatever was edited: the "
                + "facing, the template or the place, and the plate is where it says in the first two")
        void editedSinceTheIntent() {
            VesselRig rig = interruptedBuild();
            ShipKey ship = onlyShip(rig, LABEL);
            Map<BlockCell, BlockTypeId> before = new HashMap<>(rig.world.placedBlocks(ship));
            // Only the facing: the same place, so the plate is exactly where the declaration says. What refuses is the
            // fingerprint the intent recorded, and nothing else.
            rig.declare(VesselRig.declared(KEY, VesselRig.solid(20, 20, 23), 1, AT_X, AT_Z, BlockFacing.NORTH));
            rig.run(1_200);
            assertEquals(Optional.of(VesselCause.ADOPT_REFUSED), rig.spawner.view(KEY).orElseThrow().cause());
            assertEquals(before, rig.world.placedBlocks(ship), "not one block was committed");
            assertEquals(0, rig.yard.deleteCalls());
            assertEquals(1, rig.yard.assembleCalls());
            assertTrue(rig.warns.stream().anyMatch(w -> w.contains("changed")), rig.warns.toString());
            // The template edited, the place and the facing kept: the same.
            VesselRig again = interruptedBuild();
            ShipKey other = onlyShip(again, LABEL);
            Map<BlockCell, BlockTypeId> kept = new HashMap<>(again.world.placedBlocks(other));
            again.declare(VesselRig.declared(KEY, VesselRig.solid(20, 20, 22), 1, AT_X, AT_Z, BlockFacing.SOUTH));
            again.run(1_200);
            assertEquals(Optional.of(VesselCause.ADOPT_REFUSED), again.spawner.view(KEY).orElseThrow().cause());
            assertEquals(kept, again.world.placedBlocks(other));
            assertEquals(0, again.yard.deleteCalls());
        }

        @Test
        @DisplayName("a ship carrying the label whose plate is not where the declaration says is left exactly as it "
                + "is: nothing committed, nothing deleted")
        void plateElsewhere() {
            VesselRig rig = new VesselRig();
            VesselSpawner.Declared declared = big();
            long spec = dev.voidcraft.model.content.VesselSpec.fingerprint(declared.template(), declared.spawn());
            rig.ledger.memory = rig.ledger.memory.with(new dev.voidcraft.model.content.VesselLedgerRecord(KEY, 1,
                    VesselRecordState.SPAWNING, spec, 0L));
            rig.ledger.durable = rig.ledger.memory;
            ShipKey stray = rig.yard.impostor(SPACE, new BlockCell(AT_X + 300, AT_Y, AT_Z), LABEL);
            Map<BlockCell, BlockTypeId> before = new HashMap<>(rig.world.placedBlocks(stray));
            rig.declare(declared);
            rig.run(1_200);
            assertEquals(Optional.of(VesselCause.ADOPT_REFUSED), rig.spawner.view(KEY).orElseThrow().cause());
            assertEquals(before, rig.world.placedBlocks(stray));
            assertEquals(0, rig.yard.deleteCalls());
            assertTrue(rig.world.directory().resolve(stray).isAvailable());
        }
    }

    @Nested
    @DisplayName("what the ledger and the world say when they disagree (review of Issue #414)")
    class Disagreement {

        @Test
        @DisplayName("a lost ledger does not make a second ship: the label finds the first, and the cause says so")
        void lostLedger() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            rig.yard.save();
            rig.boot();
            rig.ledger.memory = dev.voidcraft.model.content.VesselLedgerSnapshot.empty();
            rig.ledger.durable = rig.ledger.memory;
            rig.declare(VesselRig.skiff());
            rig.run(1_500);
            assertEquals(1, rig.yard.assembleCalls(), "no second build");
            assertEquals(1, rig.yard.shipCount());
            assertEquals(Optional.of(VesselCause.LABEL_WITHOUT_RECORD), rig.spawner.view(KEY).orElseThrow().cause());
        }

        @Test
        @DisplayName("a ship Voidcraft never discovers is named LABEL_UNDISCOVERED, not hidden behind the grace")
        void undiscovered() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            rig.yard.save();
            rig.boot();
            rig.declare(VesselRig.skiff());
            rig.yard.hideFromDiscovery(onlyShip(rig, LABEL));
            rig.run(1_000);
            assertEquals(Optional.of(VesselCause.LABEL_UNDISCOVERED), rig.spawner.view(KEY).orElseThrow().cause());
            assertTrue(rig.warns.stream().anyMatch(w -> w.contains("LABEL_UNDISCOVERED")), rig.warns.toString());
        }
    }

    @Nested
    @DisplayName("the budget, the ledger and the bindings hold (review of Issue #414)")
    class Limits {

        @Test
        @DisplayName("with a budget of 300, no tick commits more than 300 mutations, and the ship is still finished")
        void budgetIsTheBudget() {
            VesselRig rig = new VesselRig();
            rig.spawner.catalogChanged(List.of(big()), 300);
            int most = 0;
            int total = 0;
            for (int i = 0; i < 3_000; i++) {
                int from = rig.log.size();
                rig.tick();
                int thisTick = 0;
                for (String line : rig.log.subList(from, rig.log.size())) {
                    if (line.startsWith("commit ")) {
                        thisTick += Integer.parseInt(line.substring("commit ".length()));
                    }
                }
                most = Math.max(most, thisTick);
                total += thisTick;
                if (rig.spawner.view(KEY).orElseThrow().state().equals("STANDING")) {
                    break;
                }
            }
            assertEquals("STANDING", rig.spawner.view(KEY).orElseThrow().state());
            assertTrue(most > 0 && most <= 300, "the most one tick committed: " + most);
            assertEquals(9_200, total, "every block of the template was committed once");
        }

        @Test
        @DisplayName("lowering the budget while a build is under way takes effect at once for what is committed each "
                + "tick: no more than one already-cut plan a tick, and the ship is still finished")
        void loweringTheBudgetMidBuild() {
            VesselRig rig = new VesselRig();
            rig.declare(big());
            for (int i = 0; i < 2_000 && commits(rig) == 0; i++) {
                rig.tick();
            }
            int committedAtTheChange = commits(rig);
            rig.spawner.catalogChanged(List.of(big()), 300);
            int most = 0;
            for (int i = 0; i < 3_000; i++) {
                int from = rig.log.size();
                rig.tick();
                int plans = (int) rig.log.subList(from, rig.log.size()).stream()
                        .filter(line -> line.startsWith("commit ")).count();
                most = Math.max(most, plans);
                if (rig.spawner.view(KEY).orElseThrow().state().equals("STANDING")) {
                    break;
                }
            }
            assertEquals("STANDING", rig.spawner.view(KEY).orElseThrow().state());
            assertTrue(committedAtTheChange > 0);
            assertTrue(most <= 1, "at most one plan a tick once the budget is lower than the plans: " + most);
        }

        @Test
        @DisplayName("a STANDING write that keeps failing is retried once a second and said once, not every tick")
        void standingWriteBacksOff() {
            VesselRig rig = new VesselRig();
            rig.failStanding = true;
            rig.declare(VesselRig.skiff());
            rig.run(1_000);
            assertTrue(rig.ledger.puts <= 60, "puts in 1,000 ticks: " + rig.ledger.puts);
            assertEquals(1, rig.warns.stream().filter(w -> w.contains("STANDING could not be written")).count(),
                    rig.warns.toString());
            assertEquals(Optional.of(VesselCause.LEDGER_UNAVAILABLE), rig.spawner.view(KEY).orElseThrow().cause());
            rig.failStanding = false;
            rig.runUntilStanding(KEY, 400);
            assertTrue(rig.standing(KEY, 1));
        }

        @Test
        @DisplayName("a refused binding is tried again, and a refusal never costs a vessel the binding it had")
        void bindingIsRetried() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            ShipKey ship = onlyShip(rig, LABEL);
            rig.yard.save();
            rig.boot();
            rig.refuseBind = true;
            rig.declare(VesselRig.skiff());
            rig.run(800);
            assertEquals(Optional.of(VesselCause.BIND_REFUSED), rig.spawner.view(KEY).orElseThrow().cause());
            rig.refuseBind = false;
            rig.run(800);
            assertEquals("STANDING", rig.spawner.view(KEY).orElseThrow().state());
            assertEquals(ship, rig.bound.get(KEY));
        }

        @Test
        @DisplayName("the standing cap counts every revision the ledger holds: a new ship waits until one is removed")
        void residentCap() {
            VesselRig rig = new VesselRig();
            rig.spawner.catalogChanged(List.of(VesselRig.skiff(),
                    VesselRig.declared(SECOND, VesselRig.tug(), 1, AT_X + 300, AT_Z, BlockFacing.WEST)), 2_048, 1);
            rig.run(1_500);
            assertEquals("STANDING", rig.spawner.view(KEY).orElseThrow().state());
            assertEquals(Optional.of(VesselCause.RESIDENT_CAP), rig.spawner.view(SECOND).orElseThrow().cause());
            assertEquals(1, rig.yard.assembleCalls());
            rig.spawner.despawn(KEY);
            rig.run(1_500);
            assertEquals("STANDING", rig.spawner.view(SECOND).orElseThrow().state());
        }

        @Test
        @DisplayName("the cap counts a replaced declaration's old ship: raising a revision does not make room, and "
                + "removing the old revision does")
        void residentCapCountsOldRevisions() {
            VesselRig rig = new VesselRig();
            rig.spawner.catalogChanged(List.of(VesselRig.skiff()), 2_048, 1);
            rig.runUntilStanding(KEY, 800);
            rig.yard.save();
            rig.boot();
            // The same vessel at revision 2: r1 is no longer declared and its ship stays, standing.
            rig.spawner.catalogChanged(List.of(
                    VesselRig.declared(KEY, VesselRig.tug(), 2, AT_X + 300, AT_Z, BlockFacing.WEST)), 2_048, 1);
            rig.run(1_500);
            assertEquals(Optional.of(VesselCause.RESIDENT_CAP), rig.spawner.view(KEY).orElseThrow().cause(),
                    "r1's ship still stands, and counts");
            assertEquals(1, rig.yard.assembleCalls(), "nothing new was built");
            rig.spawner.despawn(KEY, java.util.OptionalInt.of(1));
            rig.run(1_500);
            assertEquals("STANDING", rig.spawner.view(KEY).orElseThrow().state());
            assertEquals(1, rig.shipsLabelled(VesselLabel.of(KEY, 2)).size());
        }
    }

    @Nested
    @DisplayName("removing an old revision, and a record whose ship is gone (review of Issue #414)")
    class Removing {

        @Test
        @DisplayName("despawn can name the revision: the ship of a replaced declaration is removed, the new one stays")
        void oldRevision() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            ShipKey old = onlyShip(rig, LABEL);
            rig.yard.save();
            rig.boot();
            rig.declare(VesselRig.declared(KEY, VesselRig.tug(), 2, AT_X + 300, AT_Z, BlockFacing.WEST));
            rig.runUntilStanding(KEY, 2_000);
            VesselRefusal refused = assertThrows(VesselRefusal.class,
                    () -> rig.spawner.despawn(KEY, java.util.OptionalInt.of(3)));
            assertTrue(refused.getMessage().startsWith(VesselRefusal.UNKNOWN), refused.getMessage());
            rig.spawner.despawn(KEY, java.util.OptionalInt.of(1));
            assertEquals(VesselRecordState.REMOVED, rig.recordOf(KEY, 1).state());
            assertEquals(VesselRecordState.STANDING, rig.recordOf(KEY, 2).state());
            assertTrue(rig.shipsLabelled(LABEL).isEmpty(), "the old ship is gone");
            assertEquals(1, rig.shipsLabelled(VesselLabel.of(KEY, 2)).size());
            assertEquals(1, rig.yard.deleteCalls());
            assertTrue(old.value() > 0);
            assertEquals("STANDING", rig.spawner.view(KEY).orElseThrow().state(), "the declared revision is untouched");
            assertEquals(onlyShip(rig, VesselLabel.of(KEY, 2)), rig.bound.get(KEY), "and still bound to its own ship");
        }

        @Test
        @DisplayName("a record whose ship is gone is closed by despawn, so it no longer counts, and says so")
        void closingARecord() {
            VesselRig rig = new VesselRig();
            rig.declare(VesselRig.skiff());
            rig.runUntilStanding(KEY, 800);
            rig.yard.destroyShip(onlyShip(rig, LABEL));
            List<String> lines = rig.spawner.despawn(KEY);
            assertTrue(lines.get(0).contains("no ship carries its label"), lines.toString());
            assertEquals(VesselRecordState.REMOVED, rig.recordOf(KEY, 1).state());
            assertEquals(0, rig.yard.deleteCalls());
        }
    }
}
