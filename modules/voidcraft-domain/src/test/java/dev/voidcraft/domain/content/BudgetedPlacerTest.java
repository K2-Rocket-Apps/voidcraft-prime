package dev.voidcraft.domain.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ActivationPolicy;
import dev.voidcraft.model.content.LootStack;
import dev.voidcraft.model.content.SpaceMaterial;
import dev.voidcraft.model.content.SlabBand;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class BudgetedPlacerTest {

    private static final CelestialKey A = new CelestialKey("voidcraft", "a");
    private static final CelestialKey B = new CelestialKey("voidcraft", "b");
    private static final CelestialKey C = new CelestialKey("voidcraft", "c");

    private static PlacementJob job(CelestialKey key, int x, int y, int z, BoxBlueprint blueprint) {
        return new PlacementJob(key, x, y, z, blueprint, PlacementJob.Mode.BUILD, SlabBand.G1);
    }

    /** Run one tick and keep the fake's per-tick accounting. */
    private static BudgetedPlacer.TickReport tick(BudgetedPlacer placer, FakeRealizationWorld world) {
        world.startTick();
        BudgetedPlacer.TickReport report = placer.run(world, TestPolicy.queueOrder());
        world.endTick();
        return report;
    }

    /** @return how many ticks it took for the placer to finish everything, failing past {@code limit} */
    private static int drain(BudgetedPlacer placer, FakeRealizationWorld world, int limit) {
        for (int ticks = 1; ticks <= limit; ticks++) {
            tick(placer, world);
            if (placer.backlog() == 0) {
                return ticks;
            }
        }
        throw new AssertionError("still " + placer.backlog() + " jobs after " + limit + " ticks");
    }

    /** One player in a box of cells, who can go. */
    private static final class OnePlayer implements BudgetedPlacer.Policy, BudgetedPlacer.Occupancy {

        boolean present = true;
        private final int[] box;

        OnePlayer(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
            this.box = new int[] {minX, minY, minZ, maxX, maxY, maxZ};
        }

        @Override
        public Comparator<CelestialKey> order() {
            return (first, second) -> 0;
        }

        @Override
        public boolean occupied(int x, int y, int z) {
            return present && x >= box[0] && x <= box[3] && y >= box[1] && y <= box[4] && z >= box[2]
                    && z <= box[5];
        }

        @Override
        public boolean anyWithin(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
            return present && minX <= box[3] && maxX >= box[0] && minY <= box[4] && maxY >= box[1]
                    && minZ <= box[5] && maxZ >= box[2];
        }

        @Override
        public BudgetedPlacer.Occupancy occupancyWithin(int minX, int minY, int minZ, int maxX, int maxY,
                int maxZ) {
            return this;
        }
    }

    @Nested
    @DisplayName("the bounds")
    class Bounds {

        @Test
        @DisplayName("a backlog of three 64,000-block jobs never writes more than 2,048 blocks in a tick, or "
                + "examines more than 16,384 cells")
        void writeAndExamineBounds() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(2_048);
            placer.enqueue(job(A, 0, 0, 0, BoxBlueprint.cube(19, SpaceMaterial.ROCK_DEEP)));
            placer.enqueue(job(B, 200, 0, 0, BoxBlueprint.cube(19, SpaceMaterial.ROCK_STONE)));
            placer.enqueue(job(C, 0, 0, 200, BoxBlueprint.cube(19, SpaceMaterial.ROCK_TUFF)));
            long cells = 3L * 39 * 39 * 39;
            int ticks = 0;
            while (placer.backlog() > 0 && ticks < 500) {
                BudgetedPlacer.TickReport report = tick(placer, world);
                ticks++;
                assertTrue(report.placed() <= 2_048, "tick " + ticks + " placed " + report.placed());
                assertTrue(report.examined() <= 16_384, "tick " + ticks + " examined " + report.examined());
                assertEquals(world.writesThisTick, report.placed());
            }
            assertEquals(0, placer.backlog());
            assertEquals(2_048, placer.maxPlacedInOneTick());
            assertEquals(2_048, world.maxWritesInOneTick);
            assertEquals(cells, placer.totalPlaced());
            assertEquals(cells, world.blocks.size());
            assertEquals(List.of(), world.violations);
            assertTrue(ticks >= cells / 2_048 && ticks <= cells / 2_048 + 3, "took " + ticks + " ticks");
        }

        @Test
        @DisplayName("a budget of seven never writes eight, and the box is still finished exactly")
        void smallBudget() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(7);
            placer.enqueue(job(A, 0, 0, 0, BoxBlueprint.cube(2, SpaceMaterial.ROCK_DEEP)));
            while (placer.backlog() > 0) {
                assertTrue(tick(placer, world).placed() <= 7);
            }
            assertEquals(125, world.blocks.size());
            assertEquals(7, world.maxWritesInOneTick);
        }

        @Test
        @DisplayName("a pass over an object that is already there writes nothing and examines at most 8 cells a "
                + "block of budget")
        void verificationPass() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BoxBlueprint blueprint = BoxBlueprint.cube(19, SpaceMaterial.ROCK_DEEP);
            BudgetedPlacer first = new BudgetedPlacer(4_096);
            first.enqueue(job(A, 0, 0, 0, blueprint));
            drain(first, world, 100);
            world.writes.clear();
            BudgetedPlacer second = new BudgetedPlacer(2_048);
            second.enqueue(job(A, 0, 0, 0, blueprint));
            int ticks = 0;
            while (second.backlog() > 0) {
                BudgetedPlacer.TickReport report = tick(second, world);
                ticks++;
                assertTrue(report.examined() <= ActivationPolicy.EXAMINE_FACTOR * 2_048L);
                assertEquals(0, report.placed());
            }
            assertEquals(List.of(), world.writes.stream().map(w -> w[0]).toList());
            assertEquals(4, ticks, "59,319 cells at 16,384 a tick");
        }

        @Test
        @DisplayName("the budget can be changed live, and a value outside 1 to 4,096 is refused")
        void reconfigure() {
            BudgetedPlacer placer = new BudgetedPlacer(2_048);
            placer.setBlocksPerTick(100);
            FakeRealizationWorld world = new FakeRealizationWorld();
            placer.enqueue(job(A, 0, 0, 0, BoxBlueprint.cube(10, SpaceMaterial.ROCK_DEEP)));
            assertEquals(100, tick(placer, world).placed());
            assertThrows(IllegalArgumentException.class, () -> placer.setBlocksPerTick(0));
            assertThrows(IllegalArgumentException.class, () -> placer.setBlocksPerTick(4_097));
            assertThrows(IllegalArgumentException.class, () -> new BudgetedPlacer(0));
        }
    }

    @Nested
    @DisplayName("chunks that are not resident")
    class Residency {

        @Test
        @DisplayName("a job in a chunk that is not loaded is never written to nor read, does not stop another job, "
                + "and resumes when the chunk arrives")
        void blockedThenResumed() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            // Chunk (0,0) is blocked; job A sits wholly in it, job B far away.
            world.nonResident.add(FakeRealizationWorld.chunkKey(0, 0));
            BoxBlueprint blocked = new BoxBlueprint(0, 0, 0, 7, 7, 7, SpaceMaterial.ROCK_DEEP);
            BudgetedPlacer placer = new BudgetedPlacer(2_048);
            placer.enqueue(job(A, 0, 0, 0, blocked));
            placer.enqueue(job(B, 300, 0, 300, BoxBlueprint.cube(5, SpaceMaterial.ROCK_STONE)));
            for (int i = 0; i < 10; i++) {
                BudgetedPlacer.TickReport report = tick(placer, world);
                if (report.statuses().containsKey(A)) {
                    assertEquals(BudgetedPlacer.JobStatus.BLOCKED_CHUNKS, report.statuses().get(A));
                }
            }
            assertEquals(0, blocked.asked.get(), "a blocked job examined a cell");
            assertEquals(List.of(), world.violations);
            assertEquals(1, placer.backlog(), "B finished while A waited");
            assertEquals(11 * 11 * 11, world.blocks.size());
            world.nonResident.clear();
            drain(placer, world, 10);
            assertEquals(11 * 11 * 11 + 8 * 8 * 8, world.blocks.size());
            assertEquals(SpaceMaterial.ROCK_DEEP, world.at(7, 7, 7));
            assertEquals(List.of(), world.violations);
        }

        @Test
        @DisplayName("a job that spans two chunks stops at the one that is missing, keeps its place, and does not "
                + "write past it")
        void midJobBlock() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            world.nonResident.add(FakeRealizationWorld.chunkKey(1, 0));
            BudgetedPlacer placer = new BudgetedPlacer(2_048);
            placer.enqueue(job(A, 8, 0, 8, new BoxBlueprint(-8, 0, -8, 23, 3, 7, SpaceMaterial.ROCK_DEEP)));
            for (int i = 0; i < 5; i++) {
                tick(placer, world);
            }
            assertEquals(List.of(), world.violations);
            assertTrue(world.blocks.size() > 0 && world.blocks.size() < 32 * 4 * 16);
            for (long[] write : world.writes) {
                assertTrue(Math.floorDiv((int) write[0], 16) != 1, "wrote into chunk 1,0");
            }
            world.nonResident.clear();
            drain(placer, world, 10);
            assertEquals(32 * 4 * 16, world.blocks.size());
        }

        @Test
        @DisplayName("jobs get the budget in the order they were queued, and the ones the budget does not reach "
                + "say so")
        void waitingForBudget() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(10);
            placer.enqueue(job(A, 0, 0, 0, BoxBlueprint.cube(5, SpaceMaterial.ROCK_DEEP)));
            placer.enqueue(job(B, 100, 0, 0, BoxBlueprint.cube(5, SpaceMaterial.ROCK_DEEP)));
            BudgetedPlacer.TickReport report = tick(placer, world);
            assertEquals(BudgetedPlacer.JobStatus.RUNNING, report.statuses().get(A));
            assertEquals(BudgetedPlacer.JobStatus.WAITING_BUDGET, report.statuses().get(B));
            assertEquals(List.of(A, B), new ArrayList<>(report.statuses().keySet()));
        }
    }

    @Nested
    @DisplayName("who is served first (review M12)")
    class Priority {

        @Test
        @DisplayName("the policy orders the queue: a small job queued last but ranked first gets the budget and "
                + "finishes while the big one queued first waits, and equal jobs keep the order they were queued in")
        void policyOrdersTheQueue() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(10);
            placer.enqueue(job(A, 0, 0, 0, BoxBlueprint.cube(5, SpaceMaterial.ROCK_DEEP)));
            placer.enqueue(job(C, 200, 0, 0, BoxBlueprint.cube(1, SpaceMaterial.ROCK_DEEP)));
            placer.enqueue(job(B, 100, 0, 0, BoxBlueprint.cube(1, SpaceMaterial.ROCK_STONE)));
            BudgetedPlacer.Policy bFirst = TestPolicy.ordering(Comparator.comparingInt(key -> key.equals(B) ? 0 : 1));
            world.startTick();
            BudgetedPlacer.TickReport first = placer.run(world, bFirst);
            world.endTick();
            assertEquals(List.of(B, A, C), new ArrayList<>(first.statuses().keySet()), "ties keep queue order");
            assertEquals(BudgetedPlacer.JobStatus.RUNNING, first.statuses().get(B));
            assertEquals(BudgetedPlacer.JobStatus.WAITING_BUDGET, first.statuses().get(A));
            List<CelestialKey> finished = new ArrayList<>();
            for (int tick = 0; tick < 200 && finished.size() < 3; tick++) {
                world.startTick();
                BudgetedPlacer.TickReport report = placer.run(world, bFirst);
                world.endTick();
                assertTrue(report.placed() <= 10, "the budget stays exact: " + report.placed());
                finished.addAll(report.completed());
            }
            assertEquals(List.of(B, A, C), finished, "B first, then the queue order");
            assertEquals(List.of(), world.violations);
            assertEquals(10, world.maxWritesInOneTick);
        }
    }

    @Nested
    @DisplayName("repairing a touched object: only a chunk a crash lost is refilled (review I2)")
    class Repair {

        private static final int CX = 24;
        private static final int CY = 10;
        private static final int CZ = 24;

        private final List<LootStack> stacks = List.of(new LootStack("minecraft:iron_ingot", 3));

        private BoxBlueprint blueprint() {
            return BoxBlueprint.cube(20, SpaceMaterial.ROCK_DEEP);
        }

        private FakeRealizationWorld built() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(4_096);
            placer.enqueue(new PlacementJob(A, CX, CY, CZ, blueprint(), PlacementJob.Mode.BUILD, SlabBand.G1));
            drain(placer, world, 100);
            assertEquals(41 * 41 * 41, world.blocks.size());
            return world;
        }

        private int forgetChunk(FakeRealizationWorld world, int chunkX, int chunkZ) {
            int before = world.blocks.size();
            world.blocks.keySet().removeIf(packed -> {
                int x = (int) ((packed >> 38) & 0x3FFFFFF);
                int z = (int) (packed & 0x3FFFFFF);
                x = x >= 0x2000000 ? x - 0x4000000 : x;
                z = z >= 0x2000000 ? z - 0x4000000 : z;
                return Math.floorDiv(x, 16) == chunkX && Math.floorDiv(z, 16) == chunkZ;
            });
            return before - world.blocks.size();
        }

        private BudgetedPlacer repairer(FakeRealizationWorld world, int budget, BoxBlueprint blueprint) {
            BudgetedPlacer placer = new BudgetedPlacer(budget);
            placer.enqueue(new PlacementJob(A, CX, CY, CZ, blueprint, PlacementJob.Mode.REPAIR_LOST_CHUNKS,
                    SlabBand.G1));
            return placer;
        }

        @Test
        @DisplayName("a chunk a crash lost, with every block of it gone, is refilled; the rest is left alone")
        void aLostChunkIsRefilled() {
            FakeRealizationWorld world = built();
            int lost = forgetChunk(world, 1, 1);
            assertTrue(lost > 1_000, "a chunk's worth: " + lost);
            world.writes.clear();
            BudgetedPlacer placer = repairer(world, 4_096, blueprint());
            drain(placer, world, 200);
            assertEquals(41 * 41 * 41, world.blocks.size());
            assertEquals(lost, world.writes.size(), "it wrote exactly what was lost");
            assertEquals(List.of(), world.violations);
        }

        @Test
        @DisplayName("damage a player did, however large, is never refilled while any block of its chunk stands")
        void partialDamageStays() {
            FakeRealizationWorld world = built();
            for (int x = 20; x < 30; x++) {
                for (int y = 0; y < 15; y++) {
                    for (int z = 20; z < 30; z++) {
                        world.mine(x, y, z);
                    }
                }
            }
            world.mine(5, 10, 5);
            // And a hole that takes everything of one chunk but its top layer.
            for (int x = 32; x < 45; x++) {
                for (int z = 4; z < 16; z++) {
                    for (int y = -10; y < 30; y++) {
                        world.mine(x, y, z);
                    }
                }
            }
            int standing = world.blocks.size();
            BudgetedPlacer placer = repairer(world, 4_096, blueprint());
            drain(placer, world, 200);
            assertEquals(standing, world.blocks.size(), "nothing a player mined came back");
            assertEquals(0, placer.totalPlaced());
        }

        @Test
        @DisplayName("an object whose every chunk was lost is rebuilt whole: a crash after a right-click does not "
                + "lose the station")
        void aWholeObjectLost() {
            FakeRealizationWorld world = built();
            world.blocks.clear();
            BudgetedPlacer placer = repairer(world, 4_096, blueprint());
            drain(placer, world, 200);
            assertEquals(41 * 41 * 41, world.blocks.size());
        }

        @Test
        @DisplayName("a repair never places a chest or fills loot: a chest in a lost chunk stays lost")
        void noLootInARepair() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BoxBlueprint withChest = blueprint().withChest(0, 0, 0, stacks);
            BudgetedPlacer builder = new BudgetedPlacer(4_096);
            builder.enqueue(new PlacementJob(A, CX, CY, CZ, withChest, PlacementJob.Mode.BUILD, SlabBand.G1));
            drain(builder, world, 100);
            assertEquals(SpaceMaterial.LOOT_CHEST, world.at(CX, CY, CZ));
            forgetChunk(world, 1, 1);
            world.loot.clear();
            drain(repairer(world, 4_096, withChest), world, 200);
            assertNull(world.at(CX, CY, CZ), "no chest");
            assertTrue(world.loot.isEmpty());
        }

        @Test
        @DisplayName("a sliver of an object in a chunk of its own (fewer than 32 cells) is not judged lost, so "
                + "clearing it is not undone, while a real chunk beside it still is")
        void aSliverIsNotJudgedLost() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BoxBlueprint slab = new BoxBlueprint(0, 0, 0, 16, 2, 2, SpaceMaterial.ROCK_DEEP);
            BudgetedPlacer builder = new BudgetedPlacer(4_096);
            builder.enqueue(new PlacementJob(A, 0, 0, 0, slab, PlacementJob.Mode.BUILD, SlabBand.G1));
            drain(builder, world, 10);
            assertEquals(17 * 3 * 3, world.blocks.size());
            for (int y = 0; y <= 2; y++) {
                for (int z = 0; z <= 2; z++) {
                    world.mine(16, y, z);
                }
            }
            BudgetedPlacer placer = new BudgetedPlacer(4_096);
            placer.enqueue(new PlacementJob(A, 0, 0, 0, slab, PlacementJob.Mode.REPAIR_LOST_CHUNKS, SlabBand.G1));
            drain(placer, world, 10);
            assertNull(world.at(16, 1, 1), "the 9-cell sliver is not refilled");
            assertEquals(0, placer.totalPlaced());
        }

        @Test
        @DisplayName("a repair cancelled half way through a lost chunk remembers which chunk it was, and a new job "
                + "told so finishes it; without being told, the half-filled chunk looks like the player's (review m3)")
        void aCancelledRepairIsRemembered() {
            FakeRealizationWorld world = built();
            int lost = forgetChunk(world, 1, 1);
            int full = world.blocks.size() + lost;
            BudgetedPlacer first = repairer(world, 400, blueprint());
            int guard = 0;
            while (world.blocks.size() <= full - lost + 300 && guard++ < 500) {
                tick(first, world);
            }
            int partial = world.blocks.size();
            assertTrue(partial > full - lost && partial < full, "half way: " + partial + " of " + full);
            long chunk = FakeRealizationWorld.chunkKey(1, 1);
            assertEquals(java.util.Set.of(chunk), first.unfinishedLostChunks(A));
            first.cancel(A);

            BudgetedPlacer forgetful = repairer(world, 4_096, blueprint());
            drain(forgetful, world, 100);
            assertEquals(partial, world.blocks.size(), "told nothing, it takes the half-filled chunk for the player's");

            BudgetedPlacer told = repairer(world, 4_096, blueprint());
            told.seedLostChunks(A, java.util.Set.of(chunk));
            drain(told, world, 100);
            assertEquals(full, world.blocks.size(), "told which chunk, it finishes it");
            assertEquals(0, BudgetedPlacer.class.cast(told).unfinishedLostChunks(A).size());
        }

        @Test
        @DisplayName("only the chunk still being refilled is pending: one that is done is dropped from what a "
                + "cancelled repair hands on (review m3)")
        void onlyTheUnfinishedChunkIsPending() {
            FakeRealizationWorld world = built();
            forgetChunk(world, 0, 0);
            forgetChunk(world, 2, 2);
            BudgetedPlacer placer = repairer(world, 400, blueprint());
            long first = FakeRealizationWorld.chunkKey(0, 0);
            long second = FakeRealizationWorld.chunkKey(2, 2);
            boolean sawSecondAlone = false;
            for (int tick = 0; tick < 600 && placer.backlog() > 0; tick++) {
                tick(placer, world);
                java.util.Set<Long> pending = placer.unfinishedLostChunks(A);
                if (pending.contains(second) && !pending.contains(first)) {
                    sawSecondAlone = pending.equals(java.util.Set.of(second));
                    break;
                }
            }
            assertTrue(sawSecondAlone, "the first chunk was finished and the second was not");
        }

        @Test
        @DisplayName("a chunk whose refill has finished is no longer pending, and a repair that found nothing lost "
                + "has nothing to remember (review m3)")
        void nothingPendingOnceFinished() {
            FakeRealizationWorld world = built();
            forgetChunk(world, 0, 0);
            BudgetedPlacer placer = repairer(world, 4_096, blueprint());
            tick(placer, world);
            assertEquals(java.util.Set.of(FakeRealizationWorld.chunkKey(0, 0)), placer.unfinishedLostChunks(A),
                    "found lost, being refilled");
            drain(placer, world, 100);
            assertEquals(java.util.Set.of(), placer.unfinishedLostChunks(A), "the job is gone");
            FakeRealizationWorld intact = built();
            BudgetedPlacer nothing = repairer(intact, 4_096, blueprint());
            tick(nothing, intact);
            assertEquals(java.util.Set.of(), nothing.unfinishedLostChunks(A));
        }

        @Test
        @DisplayName("a chunk is judged lost at exactly 32 wanted cells and not at 31 (review m5)")
        void theThresholdIsExactly32() {
            for (int cells : new int[] {31, 32, 33}) {
                FakeRealizationWorld world = new FakeRealizationWorld();
                BoxBlueprint slab = new BoxBlueprint(0, 0, 0, 16, cells - 1, 0, SpaceMaterial.ROCK_DEEP);
                BudgetedPlacer builder = new BudgetedPlacer(4_096);
                builder.enqueue(new PlacementJob(A, 0, 0, 0, slab, PlacementJob.Mode.BUILD, SlabBand.G1));
                drain(builder, world, 20);
                assertEquals(17 * cells, world.blocks.size());
                for (int y = 0; y < cells; y++) {
                    world.mine(16, y, 0);
                }
                BudgetedPlacer placer = new BudgetedPlacer(4_096);
                placer.enqueue(new PlacementJob(A, 0, 0, 0, slab, PlacementJob.Mode.REPAIR_LOST_CHUNKS, SlabBand.G1));
                drain(placer, world, 20);
                assertEquals(cells >= BudgetedPlacer.LOST_CHUNK_MINIMUM_CELLS ? cells : 0, (int) placer.totalPlaced(),
                        cells + " cells in the chunk");
            }
            assertEquals(32, BudgetedPlacer.LOST_CHUNK_MINIMUM_CELLS);
        }

        @Test
        @DisplayName("one block standing makes a chunk the player's: however much of it is gone, nothing is refilled "
                + "(review m5)")
        void oneStandingBlockIsEnough() {
            FakeRealizationWorld world = built();
            int lost = forgetChunk(world, 1, 1);
            assertTrue(lost > 1_000);
            world.build(20, 10, 20, SpaceMaterial.ROCK_DEEP);
            BudgetedPlacer placer = repairer(world, 4_096, blueprint());
            drain(placer, world, 200);
            assertEquals(0, placer.totalPlaced(), "a single block of the chunk is standing, so it is the player's");
            assertEquals(41 * 41 * 41 - lost + 1, world.blocks.size());
        }

        @Test
        @DisplayName("scanning is inside the same per-tick bounds: never more than the examine budget, and a small "
                + "budget finishes the repair over many ticks")
        void boundsHold() {
            FakeRealizationWorld world = built();
            int lost = forgetChunk(world, 0, 0);
            world.maxWritesInOneTick = 0;
            BudgetedPlacer placer = repairer(world, 200, blueprint());
            int ticks = 0;
            while (placer.backlog() > 0 && ticks < 5_000) {
                BudgetedPlacer.TickReport report = tick(placer, world);
                ticks++;
                assertTrue(report.placed() <= 200);
                assertTrue(report.examined() <= 1_600, "examined " + report.examined());
            }
            assertEquals(0, placer.backlog());
            assertEquals(41 * 41 * 41, world.blocks.size());
            assertEquals(lost, placer.totalPlaced());
            assertEquals(200, world.maxWritesInOneTick);
        }

        @Test
        @DisplayName("a player standing in a lost chunk's cells is not buried by the repair, and when they leave "
                + "the cells they stood in are filled too, though the chunk no longer looks lost")
        void aPlayerInALostChunk() {
            FakeRealizationWorld world = built();
            int lost = forgetChunk(world, 1, 1);
            boolean[] present = {true};
            BudgetedPlacer.Occupancy standing = new BudgetedPlacer.Occupancy() {
                @Override
                public boolean occupied(int x, int y, int z) {
                    return present[0] && x >= 20 && x <= 21 && y >= 5 && y <= 6 && z >= 20 && z <= 21;
                }

                @Override
                public boolean anyWithin(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
                    boolean overlaps = minX <= 21 && maxX >= 20 && minY <= 6 && maxY >= 5 && minZ <= 21 && maxZ >= 20;
                    return overlaps && present[0];
                }
            };
            BudgetedPlacer.Policy player = new BudgetedPlacer.Policy() {
                @Override
                public Comparator<CelestialKey> order() {
                    return (first, second) -> 0;
                }

                @Override
                public BudgetedPlacer.Occupancy occupancyWithin(int minX, int minY, int minZ, int maxX, int maxY,
                        int maxZ) {
                    return standing;
                }
            };
            BudgetedPlacer placer = repairer(world, 4_096, blueprint());
            boolean waited = false;
            for (int tick = 0; tick < 100 && placer.backlog() > 0; tick++) {
                world.startTick();
                BudgetedPlacer.TickReport report = placer.run(world, player);
                world.endTick();
                if (report.statuses().get(A) == BudgetedPlacer.JobStatus.BLOCKED_OCCUPIED) {
                    waited = true;
                    // They have gone by the next tick.
                    present[0] = false;
                    for (int x = 20; x <= 21; x++) {
                        for (int y = 5; y <= 6; y++) {
                            for (int z = 20; z <= 21; z++) {
                                assertNull(world.at(x, y, z), "the player's cell " + x + "," + y + "," + z
                                        + " was built while they stood in it");
                            }
                        }
                    }
                }
            }
            assertTrue(waited, "the repair waited for the player to move");
            assertEquals(0, placer.backlog());
            assertEquals(41 * 41 * 41, world.blocks.size(), "every lost cell is back, the occupied ones last");
            assertEquals(lost, placer.totalPlaced());
        }

        @Test
        @DisplayName("a repair cancelled while it waits for a player to leave a lost chunk hands the chunk on, so the "
                + "cells the player stood in are filled later and not taken for the player's (review m-d)")
        void aChunkWaitedOnIsHandedOn() {
            FakeRealizationWorld world = built();
            int lost = forgetChunk(world, 1, 1);
            BudgetedPlacerTest.OnePlayer player = new BudgetedPlacerTest.OnePlayer(20, 5, 20, 21, 6, 21);
            BudgetedPlacer waiting = repairer(world, 4_096, blueprint());
            BudgetedPlacer.TickReport report = null;
            for (int tick = 0; tick < 20; tick++) {
                world.startTick();
                report = waiting.run(world, player);
                world.endTick();
            }
            assertEquals(BudgetedPlacer.JobStatus.BLOCKED_OCCUPIED, report.statuses().get(A));
            assertEquals(lost - 8, world.blocks.size() - (41 * 41 * 41 - lost), "all but the player's 8 cells");
            long chunk = FakeRealizationWorld.chunkKey(1, 1);
            java.util.Set<Long> handedOn = waiting.unfinishedLostChunks(A);
            assertEquals(java.util.Set.of(chunk), handedOn, "the chunk is not finished: 8 cells wait for the player");
            waiting.cancel(A);
            player.present = false;

            BudgetedPlacer forgetful = repairer(world, 4_096, blueprint());
            drain(forgetful, world, 100);
            assertEquals(41 * 41 * 41 - 8, world.blocks.size(), "told nothing, it takes the chunk for the player's");

            BudgetedPlacer told = repairer(world, 4_096, blueprint());
            told.seedLostChunks(A, handedOn);
            drain(told, world, 100);
            assertEquals(41 * 41 * 41, world.blocks.size(), "told which chunk, it fills the 8 cells");
        }

        @Test
        @DisplayName("a chunk with cells left for a player stays pending while the repair goes on to other chunks, "
                + "and is dropped once they are filled (review m-d)")
        void aChunkWithCellsLeftStaysPending() {
            FakeRealizationWorld world = built();
            forgetChunk(world, 0, 0);
            forgetChunk(world, 2, 2);
            BudgetedPlacerTest.OnePlayer player = new BudgetedPlacerTest.OnePlayer(6, 5, 6, 7, 6, 7);
            BudgetedPlacer placer = repairer(world, 400, blueprint());
            long first = FakeRealizationWorld.chunkKey(0, 0);
            long second = FakeRealizationWorld.chunkKey(2, 2);
            boolean sawBoth = false;
            for (int tick = 0; tick < 600 && placer.backlog() > 0; tick++) {
                world.startTick();
                placer.run(world, player);
                world.endTick();
                java.util.Set<Long> pending = placer.unfinishedLostChunks(A);
                if (pending.contains(second) && placer.progress(A).orElseThrow().examined() > 0
                        && pending.contains(first)) {
                    sawBoth = true;
                    break;
                }
            }
            assertTrue(sawBoth, "the first chunk still has the player's cells to fill, and the second is under way");
            player.present = false;
            drain(placer, world, 300);
            assertEquals(41 * 41 * 41, world.blocks.size());
        }

        @Test
        @DisplayName("once the cells a player was standing on in one lost chunk are filled, that chunk is dropped from "
                + "what a repair still waiting on another hands on (review m-d)")
        void aChunkFilledAfterTheWaitIsDropped() {
            FakeRealizationWorld world = built();
            forgetChunk(world, 0, 0);
            forgetChunk(world, 2, 2);
            BudgetedPlacerTest.Occupied.Crowd crowd = new BudgetedPlacerTest.Occupied.Crowd();
            crowd.put(6, 5, 6, 7, 6, 7);
            crowd.put(38, 5, 38, 39, 6, 39);
            BudgetedPlacer placer = repairer(world, 4_096, blueprint());
            for (int tick = 0; tick < 10; tick++) {
                world.startTick();
                placer.run(world, crowd);
                world.endTick();
            }
            long first = FakeRealizationWorld.chunkKey(0, 0);
            long second = FakeRealizationWorld.chunkKey(2, 2);
            assertEquals(java.util.Set.of(first, second), placer.unfinishedLostChunks(A));
            // Both go; the job begins its second sweep; the second player steps back in before it gets there.
            crowd.boxes.clear();
            world.startTick();
            placer.run(world, crowd);
            world.endTick();
            crowd.put(38, 5, 38, 39, 6, 39);
            for (int tick = 0; tick < 10; tick++) {
                world.startTick();
                placer.run(world, crowd);
                world.endTick();
            }
            assertEquals(1, placer.backlog(), "waiting for the second player");
            assertEquals(java.util.Set.of(second), placer.unfinishedLostChunks(A));
            assertEquals(41 * 41 * 41 - 8, world.blocks.size());
            crowd.boxes.clear();
            drain(placer, world, 20);
            assertEquals(41 * 41 * 41, world.blocks.size());
        }

        @Test
        @DisplayName("whatever way people move about while a repair refills lost chunks and waits, nothing is written "
                + "into a cell somebody is in, and once they have gone every lost cell is back")
        void aRepairUnderAMovingCrowd() {
            int waits = 0;
            for (long seed = 1; seed <= 8; seed++) {
                java.util.Random random = new java.util.Random(seed);
                FakeRealizationWorld world = built();
                int lost = forgetChunk(world, 1, 1) + forgetChunk(world, 2, 0);
                BudgetedPlacer placer = repairer(world, 1_000 + random.nextInt(3_000), blueprint());
                BudgetedPlacerTest.Occupied.Crowd crowd = new BudgetedPlacerTest.Occupied.Crowd();
                int checked = world.writes.size();
                int holdUntil = 0;
                for (int tick = 0; tick < 300; tick++) {
                    if (tick >= holdUntil) {
                        holdUntil = tick + 4 + random.nextInt(12);
                        crowd.boxes.clear();
                        int people = 1 + random.nextInt(3);
                        for (int person = 0; person < people; person++) {
                            // Somewhere in the two lost chunks (x 16 to 47, z 0 to 31).
                            int x = 16 + random.nextInt(30);
                            int y = random.nextInt(35) - 8;
                            int z = random.nextInt(30);
                            int size = 1 + random.nextInt(5);
                            crowd.put(x, y, z, x + size, y + size, z + size);
                        }
                    }
                    world.startTick();
                    BudgetedPlacer.TickReport report = placer.run(world, crowd);
                    world.endTick();
                    waits += report.statuses().get(A) == BudgetedPlacer.JobStatus.BLOCKED_OCCUPIED ? 1 : 0;
                    for (; checked < world.writes.size(); checked++) {
                        long[] write = world.writes.get(checked);
                        assertFalse(crowd.occupied((int) write[0], (int) write[1], (int) write[2]),
                                "seed " + seed + " tick " + tick + ": a block was written at " + write[0] + ","
                                        + write[1] + "," + write[2] + " where somebody was");
                    }
                }
                crowd.boxes.clear();
                for (int tick = 0; tick < 1_000 && placer.backlog() > 0; tick++) {
                    world.startTick();
                    placer.run(world, crowd);
                    world.endTick();
                }
                assertEquals(0, placer.backlog(), "seed " + seed);
                assertEquals(41 * 41 * 41, world.blocks.size(), "seed " + seed + ": all " + lost + " lost cells back");
            }
            assertTrue(waits > 5, "the crowd did make the repair wait: " + waits + " ticks");
        }

        @Test
        @DisplayName("a chunk that is not resident is waited for, and the repair carries on from where it was")
        void waitsForChunks() {
            FakeRealizationWorld world = built();
            int lost = forgetChunk(world, 2, 2);
            world.nonResident.add(FakeRealizationWorld.chunkKey(1, 1));
            BudgetedPlacer placer = repairer(world, 4_096, blueprint());
            for (int i = 0; i < 20; i++) {
                tick(placer, world);
            }
            assertEquals(1, placer.backlog(), "waiting for chunk 1,1");
            world.nonResident.clear();
            drain(placer, world, 200);
            assertEquals(41 * 41 * 41, world.blocks.size());
            assertEquals(lost, placer.totalPlaced());
            assertEquals(List.of(), world.violations);
        }
    }

    @Nested
    @DisplayName("one job that throws never stops the others (review m7)")
    class Failure {

        @Test
        @DisplayName("a world that throws while one job writes drops that job with a reason, the others carry on in "
                + "the same tick, and the tick's write bound is still exact")
        void oneJobFails() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            world.failAtX = 100;
            BudgetedPlacer placer = new BudgetedPlacer(500);
            placer.enqueue(job(A, 100, 0, 0, BoxBlueprint.cube(4, SpaceMaterial.ROCK_DEEP)));
            placer.enqueue(job(B, 300, 0, 0, BoxBlueprint.cube(4, SpaceMaterial.ROCK_STONE)));
            List<CelestialKey> finished = new ArrayList<>();
            BudgetedPlacer.TickReport failedTick = null;
            for (int tick = 0; tick < 10; tick++) {
                BudgetedPlacer.TickReport report = tick(placer, world);
                assertTrue(report.placed() <= 500, "tick " + tick + " placed " + report.placed());
                assertEquals(world.writesThisTick, report.placed(), "what was counted is what was written");
                finished.addAll(report.completed());
                if (report.failures().containsKey(A)) {
                    failedTick = report;
                }
            }
            assertEquals(List.of(B), finished, "B was built");
            assertEquals(0, placer.backlog(), "A is gone, not retried every tick");
            assertEquals(9 * 9 * 9, builtOfB(world));
            assertEquals(BudgetedPlacer.JobStatus.FAILED, failedTick.statuses().get(A));
            RuntimeException thrown = failedTick.failures().get(A);
            assertTrue(thrown instanceof IllegalStateException, "the exception itself, not its text: " + thrown);
            assertTrue(thrown.getMessage().contains("the world refused a block"), thrown.getMessage());
            assertTrue(thrown.getStackTrace().length > 0, "with the stack it was thrown with (review m-f)");
            assertEquals(List.of(), world.violations, "nothing else went wrong");
        }

        private int builtOfB(FakeRealizationWorld world) {
            int built = 0;
            for (int dx = -4; dx <= 4; dx++) {
                for (int dy = -4; dy <= 4; dy++) {
                    for (int dz = -4; dz <= 4; dz++) {
                        built += world.at(300 + dx, dy, dz) != null ? 1 : 0;
                    }
                }
            }
            return built;
        }
    }

    @Nested
    @DisplayName("a block is never placed where a player or a ship is (review I4)")
    class Occupied {

        /** A policy in which the cells of one box are taken, and a flag says whether they still are. */
        private static final class Occupant implements BudgetedPlacer.Policy, BudgetedPlacer.Occupancy {

            boolean present = true;
            final int minX;
            final int minY;
            final int minZ;
            final int maxX;
            final int maxY;
            final int maxZ;

            Occupant(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
                this.minX = minX;
                this.minY = minY;
                this.minZ = minZ;
                this.maxX = maxX;
                this.maxY = maxY;
                this.maxZ = maxZ;
            }

            @Override
            public Comparator<CelestialKey> order() {
                return (first, second) -> 0;
            }

            @Override
            public boolean occupied(int x, int y, int z) {
                return present && x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
            }

            @Override
            public boolean anyWithin(int bMinX, int bMinY, int bMinZ, int bMaxX, int bMaxY, int bMaxZ) {
                return present && bMinX <= maxX && bMaxX >= minX && bMinY <= maxY && bMaxY >= minY
                        && bMinZ <= maxZ && bMaxZ >= minZ;
            }

            @Override
            public BudgetedPlacer.Occupancy occupancyWithin(int bMinX, int bMinY, int bMinZ, int bMaxX, int bMaxY,
                    int bMaxZ) {
                return anyWithin(bMinX, bMinY, bMinZ, bMaxX, bMaxY, bMaxZ) ? this : BudgetedPlacer.Occupancy.NONE;
            }
        }

        private BudgetedPlacer.TickReport run(BudgetedPlacer placer, FakeRealizationWorld world,
                BudgetedPlacer.Policy policy) {
            world.startTick();
            BudgetedPlacer.TickReport report = placer.run(world, policy);
            world.endTick();
            return report;
        }

        /** Any number of people in boxes of cells, who come and go, and a count of the questions asked of them. */
        static final class Crowd implements BudgetedPlacer.Policy, BudgetedPlacer.Occupancy {

            final List<int[]> boxes = new ArrayList<>();
            int cellQuestions;
            int boxQuestions;

            void put(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
                boxes.add(new int[] {minX, minY, minZ, maxX, maxY, maxZ});
            }

            void startTick() {
                cellQuestions = 0;
                boxQuestions = 0;
            }

            @Override
            public Comparator<CelestialKey> order() {
                return (first, second) -> 0;
            }

            @Override
            public boolean occupied(int x, int y, int z) {
                cellQuestions++;
                for (int[] box : boxes) {
                    if (x >= box[0] && x <= box[3] && y >= box[1] && y <= box[4] && z >= box[2] && z <= box[5]) {
                        return true;
                    }
                }
                return false;
            }

            @Override
            public boolean anyWithin(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
                boxQuestions++;
                for (int[] box : boxes) {
                    if (minX <= box[3] && maxX >= box[0] && minY <= box[4] && maxY >= box[1] && minZ <= box[5]
                            && maxZ >= box[2]) {
                        return true;
                    }
                }
                return false;
            }

            @Override
            public BudgetedPlacer.Occupancy occupancyWithin(int minX, int minY, int minZ, int maxX, int maxY,
                    int maxZ) {
                return this;
            }
        }

        /**
         * A player who stands in the cell the sweep asks about first, then in the one it asks about last, and then
         * floats at a given cell: who moves while a job sweeps. The cells are asked about once each in a sweep, and
         * a cell is asked about only when a block would go in it, so each time the player is "there" is a skip.
         */
        private static final class Walker implements BudgetedPlacer.Policy, BudgetedPlacer.Occupancy {

            private final int[][] route;
            private int at;

            Walker(int[]... route) {
                this.route = route;
            }

            boolean parked() {
                return at >= route.length - 1;
            }

            private int[] now() {
                return route[at];
            }

            @Override
            public Comparator<CelestialKey> order() {
                return (first, second) -> 0;
            }

            @Override
            public boolean occupied(int x, int y, int z) {
                int[] here = now();
                boolean there = here[0] == x && here[1] == y && here[2] == z;
                if (there && !parked()) {
                    at++;
                }
                return there;
            }

            @Override
            public boolean anyWithin(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
                int[] here = now();
                return here[0] >= minX && here[0] <= maxX && here[1] >= minY && here[1] <= maxY && here[2] >= minZ
                        && here[2] <= maxZ;
            }

            @Override
            public BudgetedPlacer.Occupancy occupancyWithin(int minX, int minY, int minZ, int maxX, int maxY,
                    int maxZ) {
                return this;
            }
        }

        @Test
        @DisplayName("somebody floating where the job wants nothing holds nothing up: the job waits for the cells it "
                + "passed over, not for everything between them (review I-1)")
        void aPlayerBetweenTheCellsPassedOver() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(4_096);
            // A hollow shell 25 blocks across: two players on opposite walls, then one of them gone and the other
            // floating at the centre, 12 blocks from every wall.
            placer.enqueue(job(A, 0, 0, 0,
                    BoxBlueprint.cube(12, SpaceMaterial.ROCK_DEEP).withHollow(-11, -11, -11, 11, 11, 11)));
            Crowd crowd = new Crowd();
            crowd.put(-12, -1, -1, -11, 1, 1);
            crowd.put(11, -1, -1, 12, 1, 1);
            BudgetedPlacer.TickReport report = null;
            for (int tick = 0; tick < 5; tick++) {
                report = run(placer, world, crowd);
            }
            assertEquals(BudgetedPlacer.JobStatus.BLOCKED_OCCUPIED, report.statuses().get(A));
            crowd.boxes.clear();
            crowd.put(-1, -1, -1, 1, 1, 1);
            for (int tick = 0; tick < 5 && placer.backlog() > 0; tick++) {
                run(placer, world, crowd);
            }
            assertEquals(0, placer.backlog(), "finished with a player floating in the hollow");
            assertEquals(25 * 25 * 25 - 23 * 23 * 23, world.blocks.size(), "every cell of the shell is there");
        }

        @Test
        @DisplayName("when a ship that covered the whole object leaves, a crew member who stands where the object "
                + "has nothing does not hold it up (review I-1)")
        void theHullLeavesAndTheCrewStays() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(4_096);
            placer.enqueue(job(A, 0, 0, 0,
                    BoxBlueprint.cube(10, SpaceMaterial.ROCK_DEEP).withHollow(-2, -2, -2, 2, 2, 2)));
            Crowd crowd = new Crowd();
            crowd.put(-15, -15, -15, 15, 15, 15);
            for (int tick = 0; tick < 5; tick++) {
                run(placer, world, crowd);
            }
            assertEquals(0, world.blocks.size(), "nothing is built inside a hull");
            assertEquals(1, placer.backlog());
            crowd.boxes.clear();
            crowd.put(-1, -1, -1, 1, 1, 1);
            for (int tick = 0; tick < 10 && placer.backlog() > 0; tick++) {
                run(placer, world, crowd);
            }
            assertEquals(0, placer.backlog(), "the crew in the hollow do not hold it");
            assertEquals(21 * 21 * 21 - 5 * 5 * 5, world.blocks.size());
        }

        @Test
        @DisplayName("a player who walks while the job sweeps leaves a trail of cells to fill, not a box that the "
                + "job waits on for ever (review I-1)")
        void aWalkingPlayer() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(500);
            placer.enqueue(job(A, 0, 0, 0,
                    BoxBlueprint.cube(6, SpaceMaterial.ROCK_DEEP).withHollow(-1, -1, -1, 1, 1, 1)));
            // The sweep asks about (-6,-6,-6) first and (6,6,6) last: the player is in each when it does, and then
            // floats at the centre.
            Walker player = new Walker(new int[] {-6, -6, -6}, new int[] {6, 6, 6}, new int[] {0, 0, 0});
            int ticks = 0;
            while (placer.backlog() > 0 && ticks++ < 60) {
                run(placer, world, player);
            }
            assertTrue(player.parked(), "the player was in both cells while the sweep passed them");
            assertEquals(0, placer.backlog(), "finished with the player floating at the centre");
            assertEquals(13 * 13 * 13 - 27, world.blocks.size());
            assertEquals(List.of(), world.violations);
        }

        @Test
        @DisplayName("sweeping again looks only at the sections that hold a cell it passed over, so a player in one "
                + "cell of a big object costs one section of cells, not the object (review m-c)")
        void aSecondSweepIsOnlyTheSectionsPassedOver() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(4_096);
            placer.enqueue(job(A, 0, 0, 0, BoxBlueprint.cube(24, SpaceMaterial.ROCK_DEEP)));
            OnePlayer player = new OnePlayer(3, 3, 3, 3, 3, 3);
            for (int tick = 0; tick < 60; tick++) {
                run(placer, world, player);
            }
            long total = 49L * 49 * 49;
            assertEquals(total, placer.totalExamined(), "the first sweep looked at every cell, once");
            assertEquals(1, placer.backlog());
            player.present = false;
            long before = placer.totalExamined();
            int ticks = 0;
            while (placer.backlog() > 0 && ticks++ < 10) {
                run(placer, world, player);
            }
            assertEquals(0, placer.backlog());
            assertEquals(4_096, placer.totalExamined() - before, "one section's cells and no others");
            assertEquals(total, world.blocks.size());
        }

        @Test
        @DisplayName("a player who steps back in while the second sweep is under way is passed over again, and "
                + "the cells are filled once they go for good (review I-1)")
        void aPlayerStepsBackIn() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(4_096);
            placer.enqueue(job(A, 0, 0, 0, BoxBlueprint.cube(4, SpaceMaterial.ROCK_DEEP)));
            OnePlayer player = new OnePlayer(0, 0, 0, 1, 1, 1);
            run(placer, world, player);
            run(placer, world, player);
            assertEquals(9 * 9 * 9 - 8, world.blocks.size());
            player.present = false;
            run(placer, world, player);
            player.present = true;
            for (int tick = 0; tick < 3; tick++) {
                BudgetedPlacer.TickReport report = run(placer, world, player);
                assertEquals(BudgetedPlacer.JobStatus.BLOCKED_OCCUPIED, report.statuses().get(A));
            }
            assertEquals(9 * 9 * 9 - 8, world.blocks.size(), "still not built into");
            player.present = false;
            drain(placer, world, 10);
            assertEquals(9 * 9 * 9, world.blocks.size());
            assertEquals(List.of(), world.violations);
        }

        @Test
        @DisplayName("a wait costs one question while the cell that held the job up is still taken, and never more "
                + "than the wait's bound in a tick however many cells were passed over (review I-1, m-c)")
        void aWaitIsBounded() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(4_096);
            // A shell 4 thick round a hollow 41 across, and a ship over all of it: 48,728 cells passed over.
            placer.enqueue(job(A, 0, 0, 0,
                    BoxBlueprint.cube(24, SpaceMaterial.ROCK_DEEP).withHollow(-20, -20, -20, 20, 20, 20)));
            Crowd crowd = new Crowd();
            crowd.put(-30, -30, -30, 30, 30, 30);
            for (int tick = 0; tick < 10; tick++) {
                run(placer, world, crowd);
            }
            for (int tick = 0; tick < 5; tick++) {
                crowd.startTick();
                BudgetedPlacer.TickReport report = run(placer, world, crowd);
                assertEquals(BudgetedPlacer.JobStatus.BLOCKED_OCCUPIED, report.statuses().get(A));
                assertEquals(0, report.examined());
                assertTrue(crowd.cellQuestions + crowd.boxQuestions <= 1,
                        "one question while the same cell is taken: " + crowd.cellQuestions + " + "
                                + crowd.boxQuestions);
            }
            // The ship goes and a crew member floats in the hollow: every section near them is looked at, and the
            // look is spread over ticks.
            crowd.boxes.clear();
            crowd.put(-19, -19, -19, 19, 19, 19);
            int worst = 0;
            int ticks = 0;
            while (placer.backlog() > 0 && ticks++ < 40) {
                crowd.startTick();
                run(placer, world, crowd);
                worst = Math.max(worst, crowd.cellQuestions + crowd.boxQuestions);
            }
            assertEquals(0, placer.backlog());
            assertTrue(worst <= BudgetedPlacer.WAIT_WORK_UNITS + 1, "most questions in a tick: " + worst);
            assertTrue(worst > BudgetedPlacer.WAIT_WORK_UNITS / 2, "the wait did use its bound: " + worst);
            assertEquals(49 * 49 * 49 - 41 * 41 * 41, world.blocks.size());
        }

        @Test
        @DisplayName("whatever way people move about while a job sweeps and waits, nothing is ever written into a "
                + "cell somebody is in, and once they have gone the job finishes with every cell there")
        void anyMovementAtAll() {
            int waits = 0;
            for (long seed = 1; seed <= 12; seed++) {
                java.util.Random random = new java.util.Random(seed);
                FakeRealizationWorld world = new FakeRealizationWorld();
                BudgetedPlacer placer = new BudgetedPlacer(20 + random.nextInt(100));
                placer.enqueue(job(A, 0, 0, 0,
                        BoxBlueprint.cube(9, SpaceMaterial.ROCK_DEEP).withHollow(-6, -6, -6, 6, 6, 6)));
                Crowd crowd = new Crowd();
                int checked = 0;
                int holdUntil = 0;
                for (int tick = 0; tick < 300; tick++) {
                    if (tick >= holdUntil) {
                        // People stand somewhere for a while and then move.
                        holdUntil = tick + 4 + random.nextInt(12);
                        crowd.boxes.clear();
                        int people = 1 + random.nextInt(3);
                        for (int person = 0; person < people; person++) {
                            int x = random.nextInt(19) - 9;
                            int y = random.nextInt(19) - 9;
                            int z = random.nextInt(19) - 9;
                            int size = 1 + random.nextInt(5);
                            crowd.put(x, y, z, x + size, y + size, z + size);
                        }
                    }
                    BudgetedPlacer.TickReport report = run(placer, world, crowd);
                    waits += report.statuses().get(A) == BudgetedPlacer.JobStatus.BLOCKED_OCCUPIED ? 1 : 0;
                    for (; checked < world.writes.size(); checked++) {
                        long[] write = world.writes.get(checked);
                        assertFalse(crowd.occupied((int) write[0], (int) write[1], (int) write[2]),
                                "seed " + seed + " tick " + tick + ": a block was written at " + write[0] + ","
                                        + write[1] + "," + write[2] + " where somebody was");
                    }
                }
                crowd.boxes.clear();
                for (int tick = 0; tick < 40 && placer.backlog() > 0; tick++) {
                    run(placer, world, crowd);
                }
                assertEquals(0, placer.backlog(), "seed " + seed + ": finished once they had gone");
                assertEquals(19 * 19 * 19 - 13 * 13 * 13, world.blocks.size(), "seed " + seed);
                assertEquals(List.of(), world.violations);
            }
            assertTrue(waits > 20, "the crowd did make the job wait: " + waits + " ticks");
        }

        @Test
        @DisplayName("the cells a player stands in are left alone while they stand there, the job reports "
                + "BLOCKED_OCCUPIED and does not finish, and once they leave those cells are filled and it does")
        void aPlayerInTheWay() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(2_048);
            placer.enqueue(job(A, 0, 0, 0, BoxBlueprint.cube(4, SpaceMaterial.ROCK_DEEP)));
            Occupant player = new Occupant(0, 0, 0, 1, 2, 1);
            BudgetedPlacer.TickReport last = null;
            for (int tick = 0; tick < 20; tick++) {
                last = run(placer, world, player);
            }
            assertEquals(1, placer.backlog(), "it is not finished");
            assertEquals(BudgetedPlacer.JobStatus.BLOCKED_OCCUPIED, last.statuses().get(A));
            assertEquals(9 * 9 * 9 - 2 * 3 * 2, world.blocks.size(), "everything but the player's cells");
            assertNull(world.at(0, 0, 0));
            assertNull(world.at(1, 2, 1));
            assertEquals(0, last.examined(), "waiting costs nothing");
            player.present = false;
            drain(placer, world, 10);
            assertEquals(9 * 9 * 9, world.blocks.size(), "the cells are filled when they leave");
            assertEquals(List.of(), world.violations);
        }

        @Test
        @DisplayName("who is in the way is asked once per job per tick, not once per cell, and a job nobody is near "
                + "never asks about a cell (review m8)")
        void occupancyIsAskedOncePerJobPerTick() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(2_048);
            placer.enqueue(job(A, 0, 0, 0, BoxBlueprint.cube(4, SpaceMaterial.ROCK_DEEP)));
            placer.enqueue(job(B, 200, 0, 0, BoxBlueprint.cube(4, SpaceMaterial.ROCK_STONE)));
            int[] asked = {0};
            int[] cellsAskedAbout = {0};
            BudgetedPlacer.Policy policy = new BudgetedPlacer.Policy() {
                @Override
                public Comparator<CelestialKey> order() {
                    return (first, second) -> 0;
                }

                @Override
                public BudgetedPlacer.Occupancy occupancyWithin(int minX, int minY, int minZ, int maxX, int maxY,
                        int maxZ) {
                    asked[0]++;
                    if (minX > 100) {
                        return BudgetedPlacer.Occupancy.NONE;
                    }
                    return new BudgetedPlacer.Occupancy() {
                        @Override
                        public boolean occupied(int x, int y, int z) {
                            cellsAskedAbout[0]++;
                            return false;
                        }

                        @Override
                        public boolean anyWithin(int a, int b, int c, int d, int e, int f) {
                            return false;
                        }
                    };
                }
            };
            run(placer, world, policy);
            assertEquals(2, asked[0], "once for each of the two jobs served");
            assertEquals(9 * 9 * 9, cellsAskedAbout[0], "and a cell is asked about only in the job somebody is near");
            assertEquals(0, placer.backlog());
        }

        @Test
        @DisplayName("an occupant standing on blocks that are already there is no reason to wait: a cell that holds "
                + "a block is never written, so nothing in it can be buried (review N1)")
        void anOccupantOnBuiltCells() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BoxBlueprint blueprint = BoxBlueprint.cube(4, SpaceMaterial.ROCK_DEEP);
            BudgetedPlacer builder = new BudgetedPlacer(2_048);
            builder.enqueue(job(A, 0, 0, 0, blueprint));
            drain(builder, world, 10);
            world.writes.clear();
            BudgetedPlacer verifier = new BudgetedPlacer(2_048);
            verifier.enqueue(job(A, 0, 0, 0, blueprint));
            Occupant player = new Occupant(-1, -1, -1, 1, 1, 1);
            drain(verifier, world, 5);
            assertEquals(0, verifier.backlog());
            BudgetedPlacer again = new BudgetedPlacer(2_048);
            again.enqueue(job(A, 0, 0, 0, blueprint));
            BudgetedPlacer.TickReport report = run(again, world, player);
            assertEquals(0, again.backlog(), "finished at once with a player standing in it");
            assertFalse(report.statuses().containsValue(BudgetedPlacer.JobStatus.BLOCKED_OCCUPIED));
            assertEquals(0, world.writes.size());
        }

        @Test
        @DisplayName("a player in a hollow, where the blueprint wants nothing, never delays the job")
        void aPlayerInAHollow() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(2_048);
            placer.enqueue(job(A, 0, 0, 0,
                    BoxBlueprint.cube(4, SpaceMaterial.ROCK_DEEP).withHollow(-1, -1, -1, 1, 1, 1)));
            Occupant player = new Occupant(-1, -1, -1, 1, 1, 1);
            for (int tick = 0; tick < 10 && placer.backlog() > 0; tick++) {
                run(placer, world, player);
            }
            assertEquals(0, placer.backlog(), "finished with a player standing in its hollow");
            assertEquals(9 * 9 * 9 - 27, world.blocks.size());
        }

        @Test
        @DisplayName("a job waiting for a player to move does not hold up the job behind it, and the budget stays "
                + "exact")
        void otherJobsGoOn() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(100);
            placer.enqueue(job(A, 0, 0, 0, BoxBlueprint.cube(2, SpaceMaterial.ROCK_DEEP)));
            placer.enqueue(job(B, 200, 0, 0, BoxBlueprint.cube(3, SpaceMaterial.ROCK_STONE)));
            Occupant player = new Occupant(0, 0, 0, 0, 0, 0);
            for (int tick = 0; tick < 20; tick++) {
                BudgetedPlacer.TickReport report = run(placer, world, player);
                assertTrue(report.placed() <= 100);
            }
            assertEquals(1, placer.backlog(), "only A is waiting");
            int builtOfB = 0;
            for (int dx = -3; dx <= 3; dx++) {
                for (int dy = -3; dy <= 3; dy++) {
                    for (int dz = -3; dz <= 3; dz++) {
                        builtOfB += world.at(200 + dx, dy, dz) != null ? 1 : 0;
                    }
                }
            }
            assertEquals(7 * 7 * 7, builtOfB, "B is built in full");
        }
    }

    @Nested
    @DisplayName("air only")
    class AirOnly {

        @Test
        @DisplayName("a block a player placed in the footprint is never overwritten, and the job still finishes")
        void playerBuiltBlockSurvives() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            world.build(1, 1, 1, SpaceMaterial.HULL_PLATE);
            BudgetedPlacer placer = new BudgetedPlacer(2_048);
            placer.enqueue(job(A, 0, 0, 0, BoxBlueprint.cube(3, SpaceMaterial.ROCK_DEEP)));
            drain(placer, world, 10);
            assertEquals(SpaceMaterial.HULL_PLATE, world.at(1, 1, 1));
            assertEquals(7 * 7 * 7, world.blocks.size());
            assertEquals(7 * 7 * 7 - 1, placer.totalPlaced());
        }

        @Test
        @DisplayName("running a finished job again writes nothing, so a resume after a restart changes nothing "
                + "that is there")
        void secondRunWritesNothing() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BoxBlueprint blueprint = BoxBlueprint.cube(4, SpaceMaterial.ROCK_DEEP);
            BudgetedPlacer first = new BudgetedPlacer(2_048);
            first.enqueue(job(A, 0, 0, 0, blueprint));
            drain(first, world, 10);
            world.writes.clear();
            BudgetedPlacer second = new BudgetedPlacer(2_048);
            second.enqueue(job(A, 0, 0, 0, blueprint));
            drain(second, world, 10);
            assertEquals(0, world.writes.size());
            assertEquals(0, second.totalPlaced());
        }

        @Test
        @DisplayName("a cell mined out of a finished object is filled again by a second run: air-only protects what "
                + "stands, not what is absent")
        void minedCellIsRefilled() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BoxBlueprint blueprint = BoxBlueprint.cube(4, SpaceMaterial.ROCK_DEEP);
            BudgetedPlacer first = new BudgetedPlacer(2_048);
            first.enqueue(job(A, 0, 0, 0, blueprint));
            drain(first, world, 10);
            world.mine(0, 0, 0);
            BudgetedPlacer second = new BudgetedPlacer(2_048);
            second.enqueue(job(A, 0, 0, 0, blueprint));
            drain(second, world, 10);
            assertEquals(SpaceMaterial.ROCK_DEEP, world.at(0, 0, 0));
            assertEquals(1, second.totalPlaced());
        }

        @Test
        @DisplayName("two runs on identical worlds write the same blocks in the same order")
        void deterministicOrder() {
            List<List<Long>> orders = new ArrayList<>();
            for (int run = 0; run < 2; run++) {
                FakeRealizationWorld world = new FakeRealizationWorld();
                BudgetedPlacer placer = new BudgetedPlacer(300);
                placer.enqueue(job(A, -20, 5, 17, BoxBlueprint.cube(9, SpaceMaterial.ROCK_DEEP)));
                placer.enqueue(job(B, 40, -3, -40, BoxBlueprint.cube(6, SpaceMaterial.ROCK_STONE)));
                drain(placer, world, 100);
                List<Long> order = new ArrayList<>();
                for (long[] write : world.writes) {
                    order.add(FakeRealizationWorld.key((int) write[0], (int) write[1], (int) write[2]));
                }
                orders.add(order);
            }
            assertEquals(orders.get(0), orders.get(1));
            assertFalse(orders.get(0).isEmpty());
        }
    }

    @Nested
    @DisplayName("loot")
    class Loot {

        private final List<LootStack> stacks = List.of(new LootStack("minecraft:iron_ingot", 3));

        @Test
        @DisplayName("a chest the placer writes is filled with what the blueprint says")
        void chestIsFilled() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(2_048);
            placer.enqueue(new PlacementJob(A, 100, 10, 100,
                    BoxBlueprint.cube(2, SpaceMaterial.HULL_PLATE).withChest(0, 0, 0, stacks),
                    PlacementJob.Mode.BUILD, SlabBand.G1));
            drain(placer, world, 10);
            assertEquals(SpaceMaterial.LOOT_CHEST, world.at(100, 10, 100));
            assertEquals(stacks, world.loot.get(FakeRealizationWorld.key(100, 10, 100)));
            assertEquals(List.of(), world.violations);
        }

        @Test
        @DisplayName("in BUILD_WITHOUT_LOOT the chest cell is not written at all: no chest and no loot")
        void noLootAfterATouch() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(2_048);
            placer.enqueue(new PlacementJob(A, 100, 10, 100,
                    BoxBlueprint.cube(2, SpaceMaterial.HULL_PLATE).withChest(0, 0, 0, stacks),
                    PlacementJob.Mode.BUILD_WITHOUT_LOOT, SlabBand.G1));
            drain(placer, world, 10);
            assertNull(world.at(100, 10, 100));
            assertTrue(world.loot.isEmpty());
            assertEquals(124, world.blocks.size());
        }

        @Test
        @DisplayName("a chest cell a player has already filled with something else keeps what the player put there "
                + "and gets no loot")
        void occupiedChestCell() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            world.build(100, 10, 100, SpaceMaterial.WALKWAY);
            BudgetedPlacer placer = new BudgetedPlacer(2_048);
            placer.enqueue(new PlacementJob(A, 100, 10, 100,
                    BoxBlueprint.cube(2, SpaceMaterial.HULL_PLATE).withChest(0, 0, 0, stacks),
                    PlacementJob.Mode.BUILD, SlabBand.G1));
            drain(placer, world, 10);
            assertEquals(SpaceMaterial.WALKWAY, world.at(100, 10, 100));
            assertTrue(world.loot.isEmpty());
            assertEquals(List.of(), world.violations);
        }
    }

    @Nested
    @DisplayName("the slab and the queue")
    class SlabAndQueue {

        @Test
        @DisplayName("a blueprint that reaches past the slab is clipped to it: nothing above 319 or below -64")
        void slab() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(2_048);
            placer.enqueue(job(A, 0, 315, 0, BoxBlueprint.cube(10, SpaceMaterial.ROCK_DEEP)));
            placer.enqueue(job(B, 100, -60, 0, BoxBlueprint.cube(10, SpaceMaterial.ROCK_DEEP)));
            drain(placer, world, 20);
            assertEquals(List.of(), world.violations);
            assertTrue(world.blocks.size() > 0);
            assertEquals(21 * 21 * 15 * 2, world.blocks.size(), "y 305..319 and y -64..-50");
        }

        @Test
        @DisplayName("a blueprint that reaches past generation 2's band is clipped to it: nothing above 639 or "
                + "below -384")
        void slabGenerationTwo() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            world.setRange(-384, 640);
            BudgetedPlacer placer = new BudgetedPlacer(2_048);
            placer.enqueue(new PlacementJob(A, 0, 635, 0, BoxBlueprint.cube(10, SpaceMaterial.ROCK_DEEP),
                    PlacementJob.Mode.BUILD, SlabBand.G2));
            placer.enqueue(new PlacementJob(B, 100, -380, 0, BoxBlueprint.cube(10, SpaceMaterial.ROCK_DEEP),
                    PlacementJob.Mode.BUILD, SlabBand.G2));
            drain(placer, world, 20);
            assertEquals(List.of(), world.violations);
            assertEquals(21 * 21 * 15 * 2, world.blocks.size(), "y 625..639 and y -384..-370");
        }

        @Test
        @DisplayName("a second job for a key that is queued is ignored, and a cancelled job writes no more")
        void duplicatesAndCancel() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(100);
            assertTrue(placer.enqueue(job(A, 0, 0, 0, BoxBlueprint.cube(10, SpaceMaterial.ROCK_DEEP))));
            assertFalse(placer.enqueue(job(A, 50, 0, 0, BoxBlueprint.cube(10, SpaceMaterial.ROCK_DEEP))));
            assertEquals(1, placer.backlog());
            tick(placer, world);
            int written = world.blocks.size();
            assertTrue(placer.cancel(A));
            assertFalse(placer.cancel(A));
            assertEquals(0, placer.backlog());
            tick(placer, world);
            assertEquals(written, world.blocks.size());
        }

        @Test
        @DisplayName("progress is reported for a queued job: how many cells it has examined of how many")
        void progress() {
            FakeRealizationWorld world = new FakeRealizationWorld();
            BudgetedPlacer placer = new BudgetedPlacer(100);
            placer.enqueue(job(A, 0, 0, 0, BoxBlueprint.cube(10, SpaceMaterial.ROCK_DEEP)));
            assertEquals(0, placer.progress(A).orElseThrow().examined());
            tick(placer, world);
            BudgetedPlacer.Progress progress = placer.progress(A).orElseThrow();
            assertEquals(21L * 21 * 21, progress.total());
            assertTrue(progress.examined() > 0 && progress.examined() <= 800);
            assertEquals(100, progress.placed());
            assertTrue(placer.progress(B).isEmpty());
        }
    }
}
