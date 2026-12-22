package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.WarpAudience.Message;
import dev.voidcraft.domain.warp.WarpAudience.Report;
import dev.voidcraft.domain.warp.WarpCrew.Bubble;
import dev.voidcraft.domain.warp.WarpCrew.Hull;
import dev.voidcraft.domain.warp.WarpCrew.Person;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp.CrewReport;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Progress;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * ADR-0171 Amendment 7: who is told a ship's warp progress, and when, for every way a player can stop or start being
 * aboard round a warp. Each scene is ticked as {@code WarpRuntime} ticks: the roster taken as each move is made, the
 * hull's pose unread while the engine moves her, then P10's one round of records. A roster is also taken at ENGAGE, as
 * the runtime did until the amendment: the owner's bug was that roster being counted as crew before she moved.
 */
class WarpAudienceTest {

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final UUID STAYS = new UUID(0, 1);
    private static final UUID LEAVES = new UUID(0, 2);

    /** One ship: a 20 by 10 by 20 hull unless said otherwise, her model origin at {@code at}. */
    private static final class Ship {
        final ShipKey key;
        final long id;
        final BlockRegion extent;
        WorldPoint at;
        State state = State.IDLE;
        long request = 1;
        double speed;
        boolean moving;
        boolean recovering;
        boolean loaded = true;
        Set<UUID> roster = Set.of();
        Set<UUID> placed = Set.of();

        Ship(long key, long id, WorldPoint at, int size) {
            this.key = new ShipKey(key);
            this.id = id;
            this.at = at;
            this.extent = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(size - 1, 9, size - 1));
        }

        Optional<Hull> hull() {
            return moving || !loaded ? Optional.empty() : Optional.of(new Hull(new ShipFrame(SPACE,
                    new ModelPoint(0, 0, 0), at, Rotation.IDENTITY, 1), extent, 0));
        }

        Bubble bubble(WarpHulls hulls, long now) {
            if (moving) {
                hulls.forget(key);
            }
            return new Bubble(key, state, SPACE, WarpCrew.ridersOf(state, moving, recovering, roster, placed),
                    moving ? Optional.empty() : hulls.observe(key, now, hull(), speed));
        }

        Progress progress() {
            return new Progress(request, state, Refusal.NONE, DropCause.NONE, "Sol", "Vael", 0, 0, 0, 0, true, 0.6f,
                    -0.8f, List.of(), false, state == State.IDLE ? 0 : 4, 0, Refusal.NONE, List.of());
        }

        WorldPoint deck(double x, double z) {
            return new WorldPoint(at.x() + x, at.y() + 5, at.z() + z);
        }
    }

    /** What the server does each tick, as far as who is aboard and who is told goes. */
    private static final class Scene {
        final Map<UUID, Person> people = new LinkedHashMap<>();
        final List<Ship> ships = new ArrayList<>();
        final WarpAudience audience = new WarpAudience();
        final WarpHulls hulls = new WarpHulls();
        /** The last report each client holds. */
        final Map<UUID, CrewReport> held = new LinkedHashMap<>();
        long now = 1;

        Ship ship(long key, long id, WorldPoint at) {
            Ship ship = new Ship(key, id, at, 20);
            ships.add(ship);
            return ship;
        }

        void stand(UUID who, WorldPoint at) {
            people.put(who, new Person(who, SPACE, at, true));
        }

        /** Whoever her bubble would carry now, as {@code WarpRuntime.takeRoster} counts them. */
        Set<UUID> bubbleOf(Ship ship) {
            Bubble bubble = new Bubble(ship.key, ship.state, SPACE, Set.of(), ship.hull());
            return people.values().stream().filter(p -> WarpCrew.aboard(p, bubble)).map(Person::id).limit(32)
                    .collect(Collectors.toSet());
        }

        void engage(Ship ship) {
            ship.state = State.ENGAGING;
            ship.roster = bubbleOf(ship);
        }

        /** The engine starts moving her: the roster is retaken where everyone stands now, and her pose goes unread. */
        void enter(Ship ship) {
            ship.roster = bubbleOf(ship);
            ship.moving = true;
        }

        /** The move settles: her riders are placed on her deck where she now is. */
        void settle(Ship ship, WorldPoint at, State state) {
            ship.moving = false;
            ship.at = at;
            ship.state = state;
            // A seat holds its rider wherever its own ship is, so nobody is placed out of one.
            ship.roster.stream().filter(rider -> people.get(rider).seat().isEmpty())
                    .forEach(rider -> stand(rider, ship.deck(10, 10)));
        }

        List<Message> tick() {
            // As WarpRuntime.noticeLost: she is recovered from where she is found, if she is.
            ships.forEach(ship -> ship.recovering |= hulls.lost(ship.key, now, ship.state,
                    ship.moving || ship.loaded));
            List<Bubble> bubbles = ships.stream().map(ship -> ship.bubble(hulls, now)).toList();
            List<Message> told = audience.tick(now++, people.values(), bubbles, key -> ships.stream()
                    .filter(ship -> ship.key.equals(key)).findFirst()
                    .map(ship -> new Report(ship.id, ship.progress(), false)));
            told.forEach(message -> held.put(message.player(), message.report()));
            return told;
        }

        List<Message> ticks(int count) {
            List<Message> told = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                told.addAll(tick());
            }
            return told;
        }

        List<CrewReport> toldNow(UUID who) {
            return of(tick(), who);
        }
    }

    private static List<CrewReport> of(List<Message> told, UUID who) {
        return told.stream().filter(m -> m.player().equals(who)).map(Message::report).toList();
    }

    /** Two players on a ship whose drive is in {@code state}, both told so. */
    private static Scene crewed(State state) {
        Scene scene = new Scene();
        Ship ship = scene.ship(7, 70, new WorldPoint(1000, 100, 1000));
        scene.stand(STAYS, ship.deck(10, 10));
        scene.stand(LEAVES, ship.deck(4, 4));
        ship.state = state;
        if (state == State.ENGAGING) {
            scene.engage(ship);
        }
        scene.ticks(5);
        assertEquals(state, scene.held.get(LEAVES).progress().state(), "told while aboard");
        return scene;
    }

    private static void leavesAndIsTold(Scene scene, WorldPoint to) {
        scene.stand(LEAVES, to);
        assertEquals(List.of(CrewReport.left(70)), scene.toldNow(LEAVES), "told the same tick, and once");
        assertEquals(List.of(), of(scene.ticks(100), LEAVES), "and nothing about her drive after that");
        assertTrue(scene.held.get(STAYS).aboard(), "the one who stayed is still told");
    }

    private static final WorldPoint OUTSIDE = new WorldPoint(1000 - 12, 105, 1000 + 4);

    @Test
    void steppingOffWhileSheChargesEndsItTheSameTick() {
        leavesAndIsTold(crewed(State.CHARGING), OUTSIDE);
    }

    @Test
    void steppingOffWhileSheIsReadyEndsItTheSameTick() {
        leavesAndIsTold(crewed(State.READY), OUTSIDE);
    }

    /** The owner's report: off the ship before she goes to warp, and the animation played on. */
    @Test
    void steppingOffDuringTheSpinUpEndsItTheSameTick() {
        leavesAndIsTold(crewed(State.ENGAGING), OUTSIDE);
    }

    @Test
    void steppingOffInTheTickSheMovesEndsItAndTheBubbleLeavesThemBehind() {
        Scene scene = crewed(State.ENGAGING);
        Ship ship = scene.ships.get(0);
        scene.stand(LEAVES, OUTSIDE);
        scene.enter(ship);
        assertEquals(List.of(CrewReport.left(70)), scene.toldNow(LEAVES));
        scene.settle(ship, new WorldPoint(5_600_000, 128, 5_600_000), State.TRANSIT);
        List<Message> transit = scene.ticks(60);
        assertEquals(List.of(), of(transit, LEAVES), "no word of the corridor to someone she left behind");
        assertFalse(of(transit, STAYS).isEmpty());
    }

    @Test
    void flyingBesideHerInsideHerBubbleIsAboardAndIsCarried() {
        Scene scene = crewed(State.ENGAGING);
        Ship ship = scene.ships.get(0);
        // Three blocks off her side: outside the plating, inside the bubble she takes with her.
        scene.stand(LEAVES, new WorldPoint(1000 - 3, 105, 1000 + 4));
        scene.ticks(5);
        assertTrue(scene.held.get(LEAVES).aboard());
        scene.enter(ship);
        assertTrue(ship.roster.contains(LEAVES), "whoever is told she is going is who she carries");
        scene.ticks(3);
        scene.settle(ship, new WorldPoint(5_600_000, 128, 5_600_000), State.TRANSIT);
        scene.ticks(5);
        assertEquals(State.TRANSIT, scene.held.get(LEAVES).progress().state());
    }

    @Test
    void beingTransportedOffEndsItTheSameTick() {
        leavesAndIsTold(crewed(State.ENGAGING), new WorldPoint(9_000, 100, -4_000));
    }

    @Test
    void dyingAboardEndsItTheSameTickAndRespawningBringsNothingBack() {
        for (State state : List.of(State.CHARGING, State.ENGAGING)) {
            Scene scene = crewed(state);
            Person body = scene.people.get(LEAVES);
            scene.people.put(LEAVES, new Person(LEAVES, SPACE, body.at(), false));
            assertEquals(List.of(CrewReport.left(70)), scene.toldNow(LEAVES), "dead in " + state);
            scene.people.put(LEAVES, new Person(LEAVES, OVERWORLD, new WorldPoint(0, 70, 0), true));
            assertEquals(List.of(), of(scene.ticks(20), LEAVES), "respawned in " + state);
        }
    }

    @Test
    void dyingInTheCorridorEndsTheTunnelTheSameTick() {
        Scene scene = crewed(State.ENGAGING);
        Ship ship = scene.ships.get(0);
        scene.enter(ship);
        scene.settle(ship, new WorldPoint(5_600_000, 128, 5_600_000), State.TRANSIT);
        scene.ticks(5);
        scene.people.put(LEAVES, new Person(LEAVES, SPACE, scene.people.get(LEAVES).at(), false));
        assertEquals(List.of(CrewReport.left(70)), scene.toldNow(LEAVES));
    }

    @Test
    void changingDimensionEndsItTheSameTickEvenAtTheSameCoordinates() {
        Scene scene = crewed(State.ENGAGING);
        scene.people.put(LEAVES, new Person(LEAVES, OVERWORLD, scene.people.get(LEAVES).at(), true));
        assertEquals(List.of(CrewReport.left(70)), scene.toldNow(LEAVES));
        assertEquals(List.of(), of(scene.ticks(20), LEAVES));
    }

    @Test
    void loggingBackInAboardIsToldAtOnceAndLoggingBackInElsewhereIsToldNothing() {
        Scene scene = crewed(State.CHARGING);
        Person aboard = scene.people.remove(LEAVES);
        scene.audience.forget(LEAVES);
        assertEquals(List.of(), of(scene.ticks(7), LEAVES), "nobody to tell");
        scene.people.put(LEAVES, aboard);
        assertEquals(State.CHARGING, scene.toldNow(LEAVES).get(0).progress().state(), "their first tick back");
        scene.people.remove(LEAVES);
        scene.audience.forget(LEAVES);
        scene.ticks(7);
        scene.stand(LEAVES, new WorldPoint(0, 100, 0));
        assertEquals(List.of(), of(scene.ticks(20), LEAVES), "a new client shows nothing, so nothing has to end");
    }

    @Test
    void boardingAShipThatIsAlreadyChargingIsToldTheSameTick() {
        Scene scene = crewed(State.CHARGING);
        UUID boards = new UUID(0, 3);
        scene.stand(boards, new WorldPoint(0, 100, 0));
        assertEquals(List.of(), scene.toldNow(boards));
        while (scene.now % 5 != 1) {
            scene.tick();
        }
        scene.stand(boards, scene.ships.get(0).deck(6, 6));
        List<CrewReport> told = scene.toldNow(boards);
        assertEquals(1, told.size(), "not at the next renewal: now");
        assertEquals(State.CHARGING, told.get(0).progress().state());
    }

    @Test
    void movingStraightOntoAnotherWarpingShipIsToldOfTheNewOneOnlyFromThatTick() {
        Scene scene = crewed(State.ENGAGING);
        Ship other = scene.ship(8, 80, new WorldPoint(3000, 100, 3000));
        other.state = State.ENGAGING;
        scene.tick();
        scene.stand(LEAVES, other.deck(5, 5));
        List<CrewReport> told = scene.toldNow(LEAVES);
        assertEquals(1, told.size(), "one record, about the ship they are on: " + told);
        assertEquals(80, told.get(0).ship());
        assertTrue(of(scene.ticks(60), LEAVES).stream().allMatch(report -> report.ship() == 80 && report.aboard()));
    }

    @Test
    void twoShipsWarpingAtOnceEachTellOnlyTheirOwnCrew() {
        Scene scene = crewed(State.ENGAGING);
        Ship other = scene.ship(8, 80, new WorldPoint(3000, 100, 3000));
        scene.stand(LEAVES, other.deck(5, 5));
        other.state = State.CHARGING;
        List<Message> told = scene.ticks(40);
        assertTrue(of(told, STAYS).stream().allMatch(report -> report.ship() == 70
                && report.progress().state() == State.ENGAGING));
        assertTrue(of(told, LEAVES).stream().allMatch(report -> report.ship() == 80
                && report.progress().state() == State.CHARGING), "never her old ship's: " + of(told, LEAVES));
    }

    @Test
    void twoHullsWhoseBubblesOverlapTellAPlayerOfOneShipTheOneThatIsGoing() {
        Scene scene = crewed(State.CHARGING);
        // A shuttle parked on her deck: a smaller hull round the same player, her own drive charging too.
        Ship shuttle = new Ship(8, 80, scene.ships.get(0).deck(2, 2), 5);
        shuttle.state = State.CHARGING;
        scene.ships.add(shuttle);
        scene.stand(LEAVES, shuttle.deck(2, 2));
        scene.ticks(5);
        assertEquals(80, scene.held.get(LEAVES).ship(), "at rest: the smaller hull round them");
        scene.engage(scene.ships.get(0));
        scene.tick();
        assertEquals(70, scene.held.get(LEAVES).ship(), "the carrier is about to take them with her");
        List<Message> told = scene.ticks(20);
        assertTrue(of(told, LEAVES).stream().allMatch(report -> report.ship() == 70), "and only her");
    }

    /**
     * The pilot sits in a shuttle parked on her deck. Her bubble moves her and whoever stands in it, not another ship
     * and not whoever sits in one, so the pilot is left where she was: outside her warp from first to last.
     */
    @Test
    void thePilotOfAShipParkedOnHerDeckIsLeftBehindAndNeverToldOfHerTunnel() {
        Scene scene = crewed(State.CHARGING);
        Ship ship = scene.ships.get(0);
        Ship shuttle = new Ship(8, 80, ship.deck(2, 2), 5);
        scene.ships.add(shuttle);
        UUID pilot = new UUID(0, 3);
        scene.people.put(pilot, new Person(pilot, SPACE, shuttle.deck(2, 2), true, Optional.of(shuttle.key), 0));
        List<Message> told = new ArrayList<>(scene.ticks(20));
        scene.engage(ship);
        told.addAll(scene.ticks(60));
        scene.enter(ship);
        assertFalse(ship.roster.contains(pilot), "her bubble does not count them");
        told.addAll(scene.ticks(3));
        scene.settle(ship, new WorldPoint(5_600_000, 128, 5_600_000), State.TRANSIT);
        told.addAll(scene.ticks(400));
        assertEquals(List.of(), of(told, pilot), "their own ship's drive is at rest, and this one is not theirs");
        assertEquals(State.TRANSIT, scene.held.get(STAYS).progress().state());
    }

    /** Someone aboard who takes another ship's seat in transit has left her, though her roster still names them. */
    @Test
    void takingAnotherShipsSeatIsLeavingHer() {
        Scene scene = crewed(State.TRANSIT);
        Ship ship = scene.ships.get(0);
        ship.roster = Set.of(STAYS, LEAVES);
        Ship shuttle = scene.ship(8, 80, new WorldPoint(3000, 100, 3000));
        scene.people.put(LEAVES, new Person(LEAVES, SPACE, ship.deck(4, 4), true, Optional.of(shuttle.key), 0));
        assertEquals(List.of(CrewReport.left(70)), scene.toldNow(LEAVES));
    }

    /**
     * Two ships in company at 200 m/s with 30 m of clear space between them, the small one charging. The allowance for
     * how late a player is read is 50 m at that speed, and it reaches into the ship next door.
     */
    @Test
    void aShipFlyingInCompanyDoesNotTakeTheOtherShipsCrew() {
        Scene scene = new Scene();
        Ship big = scene.ship(7, 70, new WorldPoint(0, 100, 0));
        Ship small = new Ship(8, 80, new WorldPoint(50, 100, 0), 9);
        scene.ships.add(small);
        small.state = State.CHARGING;
        big.speed = 200;
        small.speed = 200;
        List<Message> told = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            big.at = new WorldPoint(0, 100, big.at.z() + 10);
            small.at = new WorldPoint(50, 100, small.at.z() + 10);
            scene.stand(STAYS, big.deck(10, 6));
            scene.stand(LEAVES, small.deck(4, 4));
            told.addAll(scene.tick());
        }
        assertEquals(List.of(), of(told, STAYS), "in the middle of the big ship, whose drive is at rest");
        assertFalse(of(told, LEAVES).isEmpty(), "the small ship's own crew are told");
    }

    /** An idle shuttle parked on her deck, and someone boarding it, change nothing for the crew standing by. */
    @Test
    void aShuttleParkedOnHerDeckDoesNotTakeHerCrewFromHer() {
        for (double speed : new double[] {0, 40}) {
            Scene scene = crewed(State.READY);
            Ship ship = scene.ships.get(0);
            ship.speed = speed;
            Ship shuttle = new Ship(8, 80, ship.deck(12, 12), 5);
            shuttle.speed = speed;
            scene.ships.add(shuttle);
            scene.stand(LEAVES, ship.deck(9, 9));
            List<Message> told = scene.ticks(40);
            assertTrue(told.stream().allMatch(message -> message.report().ship() == 70
                    && message.report().aboard()), "nobody left her, at " + speed + " m/s: " + told);
            assertFalse(of(told, LEAVES).isEmpty(), "and they are told of her drive, at " + speed + " m/s");
        }
    }

    @Test
    void fallingOutOfTheBubbleInTransitEndsTheTunnelTheTickTheyFall() {
        Scene scene = crewed(State.ENGAGING);
        Ship ship = scene.ships.get(0);
        scene.enter(ship);
        scene.settle(ship, new WorldPoint(5_600_000, 128, 5_600_000), State.TRANSIT);
        scene.ticks(5);
        // Outside for less than the overboard grace: still hers, still in the tunnel.
        scene.stand(LEAVES, new WorldPoint(5_600_000 - 30, 128, 5_600_000));
        assertTrue(of(scene.ticks(20), LEAVES).stream().allMatch(CrewReport::aboard));
        // The grace ends: WarpRuntime.checkBubbles drops them from her roster and puts them out on the lane.
        ship.roster = Set.of(STAYS);
        scene.stand(LEAVES, new WorldPoint(400_000, 128, 90_000));
        assertEquals(List.of(CrewReport.left(70)), scene.toldNow(LEAVES));
    }

    @Test
    void aShipLostOnHerWayEndsItForEveryoneSheHeld() {
        Scene scene = crewed(State.ENGAGING);
        Ship ship = scene.ships.get(0);
        scene.enter(ship);
        scene.ticks(3);
        // The engine lost her: recovery has yet to observe where she is, and no pose can be read.
        ship.moving = false;
        ship.recovering = true;
        ship.loaded = false;
        List<Message> told = scene.ticks(10);
        assertEquals(List.of(CrewReport.left(70)), of(told, STAYS).stream().filter(r -> !r.aboard()).toList());
        assertEquals(List.of(), of(scene.ticks(40), STAYS), "nothing more until recovery finds her");
        // Recovery resumes her transit with whoever is in her bubble there.
        ship.recovering = false;
        ship.loaded = true;
        ship.at = new WorldPoint(5_600_000, 128, 5_600_000);
        ship.state = State.TRANSIT;
        scene.stand(STAYS, ship.deck(10, 10));
        ship.roster = Set.of(STAYS);
        assertEquals(State.TRANSIT, scene.toldNow(STAYS).get(0).progress().state(), "and the tunnel is back at once");
    }

    /** Deleted by a command on her way: nothing is being moved and nothing is being recovered, and she is not there. */
    @Test
    void aShipThatIsDeletedInTheCorridorEndsItForEveryoneSheHeld() {
        for (State state : List.of(State.TRANSIT, State.DROPPING_OUT, State.ARRIVING)) {
            Scene scene = crewed(State.ENGAGING);
            Ship ship = scene.ships.get(0);
            scene.enter(ship);
            scene.settle(ship, new WorldPoint(5_600_000, 128, 5_600_000), state);
            scene.ticks(60);
            assertEquals(state, scene.held.get(STAYS).progress().state());
            ship.loaded = false;
            scene.ticks(WarpHulls.MEMORY_TICKS + 2);
            assertFalse(scene.held.get(STAYS).aboard(), "still told of " + state + " in a ship that is gone");
            assertFalse(scene.held.get(LEAVES).aboard(), "still told of " + state + " in a ship that is gone");
            assertEquals(List.of(), scene.ticks(200), "and nothing after that, " + state);
        }
    }

    @Test
    void aPoseMissedForAMomentInTransitDoesNotEndTheTunnel() {
        Scene scene = crewed(State.ENGAGING);
        Ship ship = scene.ships.get(0);
        scene.enter(ship);
        scene.settle(ship, new WorldPoint(5_600_000, 128, 5_600_000), State.TRANSIT);
        scene.ticks(60);
        ship.loaded = false;
        List<Message> told = scene.ticks(WarpHulls.MEMORY_TICKS);
        ship.loaded = true;
        told.addAll(scene.ticks(60));
        assertTrue(told.stream().allMatch(message -> message.report().aboard()), "nobody was told they left: " + told);
    }

    @Test
    void aShipThatIsNoLongerLoadedWhileSheChargesEndsItToo() {
        Scene scene = crewed(State.CHARGING);
        scene.ships.get(0).loaded = false;
        assertEquals(List.of(CrewReport.left(70)), of(scene.ticks(WarpHulls.MEMORY_TICKS + 1), LEAVES).stream()
                .filter(report -> !report.aboard()).toList());
    }

    @Test
    void someoneTheBubbleHadNoRoomForIsToldSheLeftWithoutThem() {
        Scene scene = crewed(State.ENGAGING);
        Ship ship = scene.ships.get(0);
        scene.enter(ship);
        // The bubble carries a bounded number of players; the last to board in the spin-up is not one of them.
        ship.roster = Set.of(STAYS);
        assertEquals(List.of(CrewReport.left(70)), scene.toldNow(LEAVES));
    }

    /** Nobody who stays aboard may ever be told they left, and they are told of every step of a whole warp. */
    @Test
    void stayingAboardThroughAWholeWarpIsNeverInterrupted() {
        Scene scene = crewed(State.CHARGING);
        Ship ship = scene.ships.get(0);
        List<Message> told = new ArrayList<>(scene.ticks(40));
        ship.state = State.READY;
        told.addAll(scene.ticks(40));
        scene.engage(ship);
        told.addAll(scene.ticks(60));
        scene.enter(ship);
        told.addAll(scene.ticks(12));
        scene.settle(ship, new WorldPoint(5_600_000, 128, 5_600_000), State.TRANSIT);
        // Her client still reports where they stood before the move for a while.
        scene.stand(STAYS, new WorldPoint(1010, 105, 1010));
        told.addAll(scene.ticks(10));
        scene.stand(STAYS, ship.deck(10, 10));
        told.addAll(scene.ticks(200));
        ship.state = State.ARRIVING;
        told.addAll(scene.ticks(5));
        scene.enter(ship);
        told.addAll(scene.ticks(12));
        Set<UUID> placed = ship.roster;
        scene.settle(ship, new WorldPoint(700_000, 128, -90_000), State.COOLDOWN);
        ship.roster = Set.of();
        ship.placed = placed;
        scene.stand(STAYS, new WorldPoint(5_600_010, 133, 5_600_010));
        told.addAll(scene.ticks(10));
        scene.stand(STAYS, ship.deck(10, 10));
        told.addAll(scene.ticks(40));
        ship.placed = Set.of();
        told.addAll(scene.ticks(40));
        List<CrewReport> hers = of(told, STAYS);
        assertTrue(hers.stream().allMatch(CrewReport::aboard), "never told they left");
        assertEquals(List.of(State.CHARGING, State.READY, State.ENGAGING, State.TRANSIT, State.ARRIVING,
                State.COOLDOWN), hers.stream().map(report -> report.progress().state()).distinct().toList());
        assertTrue(hers.size() >= told(told) / CrewReport.RENEW_TICKS, "renewed four times a second throughout: "
                + hers.size());
    }

    /** The ticks {@link #stayingAboardThroughAWholeWarpIsNeverInterrupted} ran for. */
    private static int told(List<Message> messages) {
        assertFalse(messages.isEmpty());
        return 40 + 40 + 60 + 12 + 10 + 200 + 5 + 12 + 10 + 40 + 40;
    }

    /** ADR-0059: at a tenth of full speed the pipeline runs every tenth server tick; the client's limit does not. */
    @Test
    void aSlowedSimulationStillRenewsEveryTimeItRuns() {
        Scene scene = crewed(State.TRANSIT);
        scene.ships.get(0).roster = Set.of(STAYS, LEAVES);
        for (int i = 0; i < 6; i++) {
            scene.now = scene.now / 10 * 10 + 13;
            assertEquals(1, scene.toldNow(STAYS).size(), "a record each time the pipeline runs, half a second apart");
        }
    }

    @Test
    void anIdleShipWithNothingToReportTellsNobodyAndOneThatHasStoodDownStillSaysSo() {
        Scene scene = new Scene();
        Ship ship = scene.ship(7, 70, new WorldPoint(1000, 100, 1000));
        scene.stand(STAYS, ship.deck(10, 10));
        assertEquals(List.of(), scene.ticks(40));
        ship.state = State.CHARGING;
        assertEquals(1, scene.toldNow(STAYS).size());
        ship.state = State.IDLE;
        assertEquals(State.IDLE, scene.toldNow(STAYS).get(0).progress().state(), "her crew see it end");
        assertEquals(List.of(), scene.ticks(40), "an idle drive is not renewed");
        scene.stand(STAYS, OUTSIDE);
        assertEquals(List.of(CrewReport.left(70)), scene.toldNow(STAYS), "and the panel's facts go with them");
    }

    @Test
    void theWarpPanelsFactsReachSomeoneWhoBoardsAnIdleShipAfterHerCrewWereTold() {
        WarpAudience audience = new WarpAudience();
        Ship ship = new Ship(7, 70, new WorldPoint(1000, 100, 1000), 20);
        Progress fitted = new Progress(0, State.IDLE, Refusal.NONE, DropCause.NONE, "", "", 0, 0, 0, 0, false, 0, 0,
                List.of(), false, 4, 4, Refusal.NO_ROUTE, List.of());
        Person first = new Person(STAYS, SPACE, ship.deck(10, 10), true);
        Person second = new Person(LEAVES, SPACE, ship.deck(4, 4), true);
        List<Bubble> bubbles = List.of(new Bubble(ship.key, State.IDLE, SPACE, Set.of(), ship.hull()));
        assertEquals(1, audience.tick(20, List.of(first), bubbles, key -> Optional.of(new Report(70, fitted, true)))
                .size());
        assertEquals(List.of(new Message(LEAVES, CrewReport.aboard(70, fitted))), audience.tick(40,
                List.of(first, second), bubbles, key -> Optional.of(new Report(70, fitted, true))));
    }

    /** A client still joining cannot be sent a record yet. The runtime then takes back that it was told. */
    @Test
    void someoneWhoseClientCouldNotBeSentTheirFirstRecordIsToldAgain() {
        WarpAudience audience = new WarpAudience();
        Ship ship = new Ship(7, 70, new WorldPoint(1000, 100, 1000), 20);
        ship.state = State.CHARGING;
        List<Person> people = List.of(new Person(STAYS, SPACE, ship.deck(10, 10), true));
        List<Bubble> bubbles = List.of(new Bubble(ship.key, State.CHARGING, SPACE, Set.of(), ship.hull()));
        Message first = new Message(STAYS, CrewReport.aboard(70, ship.progress()));
        assertEquals(List.of(first), audience.tick(1, people, bubbles,
                key -> Optional.of(new Report(70, ship.progress(), false))));
        audience.forget(STAYS);
        assertEquals(List.of(first), audience.tick(2, people, bubbles,
                key -> Optional.of(new Report(70, ship.progress(), false))));
        assertEquals(List.of(), audience.tick(3, people, bubbles,
                key -> Optional.of(new Report(70, ship.progress(), false))), "and once it was sent, only as it renews");
    }
}
