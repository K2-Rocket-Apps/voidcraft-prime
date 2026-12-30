package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.PrintStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #473: the regions of deleted ships were lost in one tick, and stalled the server for more than a second. This
 * holds {@link ShipBlockResidency} to steps small enough that it cannot, and to never letting go of what a ship needs
 * on the way. Since ADR-0030's fifth amendment a ship's region is her own chunks and two more, held whole on the tick
 * she is seen: there is no wider margin left to take on in steps.
 *
 * <p>{@link Engine} stands in for the game's chunk tickets: every ticket holds a square of chunks, the held chunks are
 * the union of the squares, and a ticket nobody renews lapses.
 */
class ShipBlockResidencyTest {

    @BeforeAll
    static void bootstrapVanilla() {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
    }

    /** The engine drops this many chunks a tick however late it is running, so a tick that loses fewer owes nothing. */
    private static final int ENGINE_DROPS_A_TICK = 200;

    /** The most saves the engine leaves in its queue. It runs any more at once, however long it takes. */
    private static final int ENGINE_LEAVES_WAITING = 2_000;

    /** What an Endeavour measures: her own chunks are within one of the centre as a plate, two once she is built. */
    private static final int ENDEAVOUR = 2;

    private static final int LIFESPAN_TICKS = 100;

    private record Ship(String level, int x, int z, int own) {
        private Ship(int number, int own) {
            this("space", number * 1_000, 0, own);
        }
    }

    private final Engine engine = new Engine();
    private final ShipBlockResidency<String> residency = new ShipBlockResidency<>(engine);

    @Test
    @DisplayName("a new ship's whole region is held on the tick she is seen: 1,089 chunks for an Endeavour,"
            + " and no more")
    void aNewShipsWholeRegionIsHeldAtOnce() {
        Ship ship = new Ship(1, ENDEAVOUR);

        tick(ship);

        assertTrue(engine.holdsWhole(ship, ENDEAVOUR + ShipBlockResidency.MARGIN_CHUNKS),
                "her own chunks and the margin are whole on the tick she is seen");
        // (2 + 2 + 12) chunks each side of her middle: 33 x 33. With the old nine-chunk margin it was 47 x 47, 2,209.
        assertEquals(1_089, engine.held().size());
        assertEquals(1_089, engine.gained);
        for (int i = 0; i < 300; i++) {
            tick(ship);
            assertEquals(0, engine.gained + engine.lost, "a ship at rest changes nothing");
        }
        assertEquals(ENDEAVOUR + ShipBlockResidency.MARGIN_CHUNKS, engine.widest(ship));
    }

    @Test
    @DisplayName("by the engine's own ticket levels every chunk of hers ticks entities, and the margin is whole")
    void herChunksTickEntitiesByTheEnginesOwnRule() {
        // A crew seat is an entity in the shipyard: at her outermost chunk it must tick. A margin of one leaves that
        // chunk block-ticking only (level 32), a margin of none leaves it merely whole.
        Ship ship = new Ship(1, ENDEAVOUR);
        tick(ship);
        int reach = ENDEAVOUR + ShipBlockResidency.MARGIN_CHUNKS;
        for (int x = -reach; x <= reach; x++) {
            for (int z = -reach; z <= reach; z++) {
                FullChunkStatus status = engine.statusAt(ship.level(), ship.x() + x, ship.z() + z);
                if (Math.max(Math.abs(x), Math.abs(z)) <= ENDEAVOUR) {
                    assertEquals(FullChunkStatus.ENTITY_TICKING, status, "her chunk " + x + ", " + z);
                } else {
                    assertTrue(status.isOrAfter(FullChunkStatus.FULL), "margin chunk " + x + ", " + z);
                }
            }
        }
        assertEquals(FullChunkStatus.INACCESSIBLE, engine.statusAt(ship.level(), ship.x() + reach + 1, ship.z()),
                "beyond the margin a chunk is only part made");
    }

    @Test
    @DisplayName("a server that is behind still holds a new ship's whole region on the tick she is seen")
    void aLateServerStillHoldsHerAtOnce() {
        Ship ship = new Ship(1, ENDEAVOUR);
        tickBehind(ship);
        assertTrue(engine.holdsWhole(ship, ENDEAVOUR + ShipBlockResidency.MARGIN_CHUNKS));
        for (int i = 0; i < 20; i++) {
            tickBehind(ship);
            assertEquals(0, engine.gained + engine.lost);
        }
    }

    @Test
    @DisplayName("ships that arrive together are each held whole on the tick they are seen")
    void shipsThatArriveTogetherAreEachWhole() {
        Ship[] ships = IntStream.range(0, 4).mapToObj(i -> new Ship(i, ENDEAVOUR)).toArray(Ship[]::new);
        tick(ships);
        for (Ship ship : ships) {
            assertTrue(engine.holdsWhole(ship, ENDEAVOUR + ShipBlockResidency.MARGIN_CHUNKS));
        }
        assertEquals(4 * 1_089, engine.held().size());
    }

    @Test
    @DisplayName("ships whose middles move together keep the margin they had: 24 of them each lose a chunk of hull")
    void shipsWhoseMiddlesMoveTogetherKeepTheirMargin() {
        Ship[] ships = IntStream.range(0, 24).mapToObj(i -> new Ship(i, ENDEAVOUR)).toArray(Ship[]::new);
        ticks(400, ships);
        Ship[] moved = IntStream.range(0, 24).mapToObj(i -> new Ship("space", i * 1_000 + 1, 0, ENDEAVOUR))
                .toArray(Ship[]::new);
        int reach = ENDEAVOUR + ShipBlockResidency.MARGIN_CHUNKS;
        for (int i = 0; i < 400; i++) {
            tick(moved);
            for (Ship ship : moved) {
                // All of her margin but the column that is new to it.
                for (int x = ship.x() - reach; x < ship.x() + reach; x++) {
                    assertTrue(engine.wholeAt(ship.level(), x, reach), "tick " + i + ", chunk " + x);
                }
            }
        }
        for (Ship ship : moved) {
            assertEquals(reach, engine.widest(ship));
        }
    }

    @Test
    @DisplayName("the release budget is what it says on average: 40 chunks a tick let go of")
    void theReleaseBudgetIsSpentInFull() {
        Ship[] ships = IntStream.range(0, 10).mapToObj(i -> new Ship(i, ENDEAVOUR)).toArray(Ship[]::new);
        tick(ships);
        int wide = engine.held().size();
        ticks(ShipBlockResidency.GRACE_TICKS);
        int releasing = 0;
        while (!engine.held().isEmpty()) {
            tick();
            releasing++;
        }
        assertTrue(releasing <= wide / ShipBlockResidency.RELEASE_CHUNKS_PER_TICK + 3,
                wide + " chunks let go of in " + releasing + " ticks");
    }

    @Test
    @DisplayName("ships deleted together leave in steps the engine can always keep up with")
    void shipsDeletedTogetherLeaveInSteps() {
        Ship[] ships = IntStream.range(0, 8).mapToObj(i -> new Ship(i, ENDEAVOUR)).toArray(Ship[]::new);
        ticks(200, ships);
        int before = engine.held().size();
        int worst = 0;
        int ticks = 0;
        while (!engine.held().isEmpty()) {
            tick();
            ticks++;
            worst = Math.max(worst, engine.lost);
            assertTrue(ticks < 5_000, "every region is let go of in the end");
        }

        assertTrue(worst <= ENGINE_DROPS_A_TICK, "chunks let go of in one tick: " + worst);
        int releasing = ticks - ShipBlockResidency.GRACE_TICKS;
        assertTrue(before <= (releasing + 5) * ShipBlockResidency.RELEASE_CHUNKS_PER_TICK,
                before + " chunks in " + releasing + " ticks is no faster than the budget all ships share");
    }

    @Test
    @DisplayName("while the server is behind, what is let go of never fills the engine's queue, and no tick saves many")
    void aServerThatIsBehindIsGivenNoMoreToSave() {
        Ship[] ships = IntStream.range(0, 8).mapToObj(i -> new Ship(i, ENDEAVOUR)).toArray(Ship[]::new);
        ticks(200, ships);
        ticks(ShipBlockResidency.GRACE_TICKS + 5);
        for (int i = 0; i < 200; i++) {
            tickBehind();
            assertTrue(engine.waiting <= ENGINE_LEAVES_WAITING, "waiting to be saved: " + engine.waiting);
            assertTrue(engine.saved <= ChunkUnloadPaceTest.MOST_SAVED_IN_A_LATE_TICK,
                    "saved in a tick without time for it: " + engine.saved);
        }
        int ticks = 0;
        while (!engine.held().isEmpty()) {
            tick();
            assertTrue(engine.waiting <= ENGINE_LEAVES_WAITING, "waiting to be saved: " + engine.waiting);
            assertTrue(++ticks < 1_000, "it goes on at its usual pace once the server has caught up");
        }
    }

    @Test
    @DisplayName("a server that is always behind still lets a gone ship go in the end")
    void anOverloadedServerStillLetsGo() {
        ticks(60, new Ship(1, ENDEAVOUR));
        int ticks = 0;
        while (!engine.held().isEmpty()) {
            tickBehind();
            assertTrue(++ticks < 1_000, "it is let go of in the end");
        }
    }

    @Test
    @DisplayName("a server that is always behind lets go faster the more is held, and still only a ring at a time")
    void anOverloadedServerLetsGoFasterTheMoreIsHeld() {
        Ship[] ships = IntStream.range(0, 8).mapToObj(i -> new Ship(i, ENDEAVOUR)).toArray(Ship[]::new);
        ticks(200, ships);
        ticks(ShipBlockResidency.GRACE_TICKS);
        int before = engine.held().size();
        int ticks = 0;
        while (!engine.held().isEmpty()) {
            tickBehind();
            ticks++;
            assertTrue(engine.lost <= ENGINE_DROPS_A_TICK, "chunks let go of in one tick: " + engine.lost);
            int gone = before - engine.held().size();
            assertTrue(gone <= ticks * ShipBlockResidency.RELEASE_CHUNKS_PER_TICK,
                    gone + " chunks in " + ticks + " late ticks is no faster than a server with time to spare");
            assertTrue(ticks <= 1_000, before + " chunks within 1,000 late ticks, left: " + engine.held().size());
        }
    }

    @Test
    @DisplayName("a gone ship's region stays whole for a grace, so a ship that is soon back loses nothing")
    void aShipThatIsSoonBackLosesNothing() {
        Ship ship = new Ship(1, ENDEAVOUR);
        ticks(60, ship);
        for (int i = 0; i < ShipBlockResidency.GRACE_TICKS; i++) {
            tick();
            assertEquals(0, engine.lost, "tick " + i + " of the grace");
        }
        tick(ship);

        assertEquals(0, engine.gained + engine.lost, "nothing had to be loaded again");
    }

    @Test
    @DisplayName("a ship that comes back while her region is being let go of has her own blocks at once")
    void aShipThatComesBackHalfWayIsWholeAgain() {
        Ship ship = new Ship(1, ENDEAVOUR);
        ticks(60, ship);
        for (int gone : new int[] {ShipBlockResidency.GRACE_TICKS + 10, ShipBlockResidency.GRACE_TICKS + 45}) {
            ticks(gone);
            assertTrue(engine.widest(ship) < ENDEAVOUR + ShipBlockResidency.MARGIN_CHUNKS, "it was being let go of");
            tick(ship);
            assertEquals(ENDEAVOUR + ShipBlockResidency.MARGIN_CHUNKS, engine.widest(ship));
            for (int i = 0; i < 20; i++) {
                tick(ship);
                assertEquals(0, engine.lost, "nothing more is let go of once she is back");
                assertTrue(engine.gained <= ENGINE_DROPS_A_TICK, "chunks taken on in one tick: " + engine.gained);
            }
            assertEquals(ENDEAVOUR + ShipBlockResidency.MARGIN_CHUNKS, engine.widest(ship));
        }
    }

    @Test
    @DisplayName("a hull that grows while she is built has her own blocks held on the tick they are hers")
    void aHullBeingBuiltIsAlwaysHeld() {
        Ship hull = new Ship(1, 0);
        tick(hull);
        // Built from one end to the other as a streamed capital hull is: a chunk longer every other tick, so the middle
        // of her moves too.
        for (int length = 1; length <= 34; length++) {
            hull = new Ship("space", 1_000 + length / 2, 0, (length + 1) / 2);
            for (int i = 0; i < 2; i++) {
                tick(hull);
                assertTrue(engine.holdsWhole(hull, hull.own() + ShipBlockResidency.MARGIN_CHUNKS),
                        "chunk " + length + " of her");
            }
        }
        ticks(60, hull);

        assertTrue(engine.holdsWhole(hull, hull.own() + ShipBlockResidency.MARGIN_CHUNKS));
        assertEquals(1, engine.created.size(), "what an earlier middle of her held is hers now, and is not held twice");
    }

    @Test
    @DisplayName("a hull that loses her far end is let go of in steps out there, and keeps the margin she is due")
    void aHullThatShrinks() {
        ticks(100, new Ship(1, 12));
        Ship less = new Ship(1, 4);
        for (int i = 0; i < 300; i++) {
            tick(less);
            assertTrue(engine.lost <= 2 * ENGINE_DROPS_A_TICK, "chunks let go of in one tick: " + engine.lost);
            assertTrue(engine.holdsWhole(less, 4 + ShipBlockResidency.MARGIN_CHUNKS));
        }
        assertEquals(4 + ShipBlockResidency.MARGIN_CHUNKS, engine.widest(less));
    }

    @Test
    @DisplayName("a ship moved to another world is held there at once, and left behind in steps")
    void aShipMovedToAnotherWorld() {
        Ship space = new Ship("space", 5, 7, ENDEAVOUR);
        Ship surface = new Ship("overworld", 5, 7, ENDEAVOUR);
        ticks(60, space);
        int ticks = 0;
        do {
            tick(surface);
            assertTrue(engine.holdsWhole(surface, ENDEAVOUR + ShipBlockResidency.MARGIN_CHUNKS));
            assertTrue(engine.lost <= ENGINE_DROPS_A_TICK, "chunks let go of in one tick: " + engine.lost);
            assertTrue(++ticks < 1_000, "what she left is let go of in the end");
        } while (engine.widest(space) > -ShipBlockResidency.RIM_CHUNKS - 1);

        assertEquals(ENDEAVOUR + ShipBlockResidency.MARGIN_CHUNKS, engine.widest(surface));
    }

    @Test
    @DisplayName("letting a gone ship go takes nothing from the ship beside her")
    void aNeighbourKeepsHerOwn() {
        Ship stays = new Ship("space", 0, 0, ENDEAVOUR);
        Ship goes = new Ship("space", 12, 3, ENDEAVOUR);
        ticks(60, stays, goes);
        for (int i = 0; i < 400; i++) {
            tick(stays);
            assertTrue(engine.holdsWhole(stays, ENDEAVOUR + ShipBlockResidency.MARGIN_CHUNKS), "tick " + i);
        }
        assertEquals(1, engine.created.size());
    }

    @Test
    @DisplayName("if the plan is no longer run, its tickets lapse on their own")
    void withNobodyToRenewThemTheTicketsLapse() {
        ticks(60, new Ship(1, ENDEAVOUR));
        for (int i = 0; i <= LIFESPAN_TICKS; i++) {
            engine.endTick(true);
        }
        assertTrue(engine.held().isEmpty());
    }

    @Test
    @DisplayName("the rim round a ticket is the engine's own")
    void theRimIsTheEngines() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();

        assertEquals(ChunkLevel.MAX_LEVEL - ChunkLevel.byStatus(FullChunkStatus.FULL), ShipBlockResidency.RIM_CHUNKS);
    }

    private void tick(Ship... seen) {
        for (Ship ship : seen) {
            residency.keep(ship.level(), new ChunkPos(ship.x(), ship.z()), ship.own());
        }
        residency.settle(true);
        engine.endTick(true);
    }

    /** A tick that the server started late, so the engine has no time to save chunks in it. */
    private void tickBehind(Ship... seen) {
        for (Ship ship : seen) {
            residency.keep(ship.level(), new ChunkPos(ship.x(), ship.z()), ship.own());
        }
        residency.settle(false);
        engine.endTick(false);
    }

    private void ticks(int count, Ship... seen) {
        for (int i = 0; i < count; i++) {
            tick(seen);
        }
    }

    /** Package-private for {@link ChunkUnloadPaceTest}, which gives what is let go of here to the engine to save. */
    static final class Engine implements ShipBlockResidency.Tickets<String> {
        private record Ticket(String level, ChunkPos centre, int radius) { }

        record Chunk(String level, int x, int z) { }

        private static final int SAVES_A_TICK = 45;

        private final Map<Ticket, Long> created = new HashMap<>();
        private Set<Ticket> counted = Set.of();
        private Set<Chunk> held = Set.of();
        private long now;
        private int gained;
        int lost;
        private final ChunkUnloadPaceTest.Unloads unloads = new ChunkUnloadPaceTest.Unloads();
        private int waiting;
        private int saved;

        @Override
        public void hold(String level, ChunkPos centre, int radius) {
            created.put(new Ticket(level, centre, radius), now);
        }

        @Override
        public void drop(String level, ChunkPos centre, int radius) {
            assertTrue(created.remove(new Ticket(level, centre, radius)) != null, "only a held ticket is dropped");
        }

        /**
         * What the game does with the tickets once a tick: lapse the old, then load and unload to match the rest. A
         * tick with time to spare saves chunks, at a pace measured on a busy four-core machine. One without saves only
         * what {@link ChunkUnloadPace} has every tick save.
         */
        void endTick(boolean timeToSpare) {
            count();
            int before = unloads.saved();
            unloads.tick(lost, timeToSpare ? SAVES_A_TICK : 0);
            waiting = unloads.queued();
            saved = unloads.saved() - before;
        }

        private void count() {
            now++;
            created.values().removeIf(at -> now - at > LIFESPAN_TICKS);
            gained = 0;
            lost = 0;
            if (counted.equals(created.keySet())) {
                return;
            }
            counted = Set.copyOf(created.keySet());
            Set<Chunk> before = held;
            held = new HashSet<>();
            for (Ticket ticket : counted) {
                int reach = ticket.radius() + ShipBlockResidency.RIM_CHUNKS;
                for (int x = -reach; x <= reach; x++) {
                    for (int z = -reach; z <= reach; z++) {
                        held.add(new Chunk(ticket.level(), ticket.centre().x + x, ticket.centre().z + z));
                    }
                }
            }
            gained = (int) held.stream().filter(chunk -> !before.contains(chunk)).count();
            lost = (int) before.stream().filter(chunk -> !held.contains(chunk)).count();
        }

        Set<Chunk> held() {
            return held;
        }

        /** Whether some ticket makes this chunk whole. */
        private boolean wholeAt(String level, int x, int z) {
            return created.keySet().stream().anyMatch(ticket -> ticket.level().equals(level)
                    && Math.max(Math.abs(ticket.centre().x - x), Math.abs(ticket.centre().z - z)) <= ticket.radius());
        }

        /**
         * What the engine makes of a chunk from the region tickets held: a ticket of radius {@code r} has level
         * {@code ChunkLevel.byStatus(FULL) - r} ({@code DistanceManager.addRegionTicket}), one more a chunk away, and
         * the lowest level wins.
         */
        FullChunkStatus statusAt(String level, int x, int z) {
            int full = ChunkLevel.byStatus(FullChunkStatus.FULL);
            int lowest = created.keySet().stream().filter(ticket -> ticket.level().equals(level))
                    .mapToInt(ticket -> full - ticket.radius()
                            + Math.max(Math.abs(ticket.centre().x - x), Math.abs(ticket.centre().z - z)))
                    .min().orElse(ChunkLevel.MAX_LEVEL + 1);
            return ChunkLevel.fullStatus(lowest);
        }

        /** Whether one ticket makes every chunk within a radius of a ship's centre whole. */
        private boolean holdsWhole(Ship ship, int radius) {
            return created.keySet().stream().anyMatch(ticket -> ticket.level().equals(ship.level())
                    && Math.max(Math.abs(ticket.centre().x - ship.x()), Math.abs(ticket.centre().z - ship.z()))
                    + radius <= ticket.radius());
        }

        /** The radius of the widest ticket at a ship's centre, or one too narrow to hold a chunk when there is none. */
        private int widest(Ship ship) {
            return created.keySet().stream().filter(ticket -> ticket.level().equals(ship.level())
                            && ticket.centre().equals(new ChunkPos(ship.x(), ship.z())))
                    .mapToInt(Ticket::radius).max().orElse(-ShipBlockResidency.RIM_CHUNKS - 1);
        }
    }
}
