package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.WarpCrew.Bubble;
import dev.voidcraft.domain.warp.WarpCrew.Hull;
import dev.voidcraft.domain.warp.WarpCrew.Person;
import dev.voidcraft.domain.warp.WarpOnlookers.Message;
import dev.voidcraft.domain.warp.WarpOnlookers.Stage;
import dev.voidcraft.domain.warp.WarpOnlookers.Waiting;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.EventKind;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.Sighting;
import dev.voidcraft.model.warp.Warp.State;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** ADR-0171 Amendment 9: which player is told what they can see of a ship going to warp or coming out of it. */
class WarpOnlookersTest {

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final UUID WATCHES = new UUID(0, 1);
    private static final UUID ABOARD = new UUID(0, 2);
    private static final ShipKey HERS = new ShipKey(7);

    /** What the server does each tick, as far as who sees what goes. */
    private static final class Scene {
        final Map<UUID, Person> people = new LinkedHashMap<>();
        final Map<ShipKey, Waiting> waiting = new LinkedHashMap<>();
        final Map<ShipKey, WorldPoint> hulls = new LinkedHashMap<>();
        final Set<ShipKey> hidden = new HashSet<>();
        final long[] next = {100};
        final WarpOnlookers onlookers = new WarpOnlookers(SPACE, () -> next[0]++);
        long now = 1;

        Scene() {
            hulls.put(HERS, new WorldPoint(1000, 100, 1000));
            stand(WATCHES, 1300, 100, 1000);
            stand(ABOARD, 1000, 100, 1000);
        }

        void stand(UUID who, double x, double y, double z) {
            people.put(who, new Person(who, SPACE, new WorldPoint(x, y, z), true));
        }

        /** They are dead where they are, and have not respawned. */
        void lies(UUID who) {
            people.computeIfPresent(who, (id, person) -> new Person(id, person.dimension(), person.at(), false));
        }

        void waits(EventKind kind, int moment) {
            waiting.put(HERS, new Waiting(HERS, kind, seen(hulls.get(HERS)), false, moment));
        }

        void shot(EventKind kind) {
            waiting.remove(HERS);
            onlookers.shot(now, HERS, kind, seen(hulls.get(HERS)), false, hidden.contains(HERS));
        }

        List<Message> tick() {
            List<Bubble> bubbles = hulls.entrySet().stream().map(e -> new Bubble(e.getKey(), State.IDLE, SPACE,
                    Set.of(), Optional.of(new Hull(new ShipFrame(SPACE, new ModelPoint(0, 0, 0), e.getValue(),
                            Rotation.IDENTITY, 1), BlockRegion.between(new BlockCell(-10, -5, -20),
                                    new BlockCell(9, 4, 19)), 0)))).toList();
            return onlookers.tick(now++, people.values(), bubbles, waiting.values(), hidden::contains);
        }

        /** What one player is told in the next {@code count} ticks. */
        List<Warp.Event> told(UUID who, int count) {
            List<Warp.Event> told = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                tick().stream().filter(m -> m.player().equals(who)).map(Message::event).forEach(told::add);
            }
            return told;
        }
    }

    private static Sighting seen(WorldPoint at) {
        return new Sighting(at.x(), at.y(), at.z(), 10, 5, 20, Rotation.IDENTITY, 0, 0, 0);
    }

    private static Warp.Event only(List<Warp.Event> events) {
        assertEquals(1, events.size(), "one event");
        return events.get(0);
    }

    private static List<EventKind> kinds(List<Warp.Event> events) {
        return events.stream().map(Warp.Event::kind).toList();
    }

    @Test
    void someoneNearSeesTheWholeOfItAsOnePicture() {
        Scene scene = new Scene();
        scene.waits(EventKind.FORMING, 0);
        List<Warp.Event> first = scene.told(WATCHES, 1);
        assertEquals(List.of(EventKind.FORMING), kinds(first), "told at once");
        assertEquals(seen(new WorldPoint(1000, 100, 1000)), first.get(0).ship());
        scene.waits(EventKind.FORMING, 400);
        List<Warp.Event> later = scene.told(WATCHES, WarpOnlookers.RENEW_TICKS);
        assertEquals(1, later.size(), "and then as her field fills, not every tick");
        assertEquals(400, later.get(0).moment());
        scene.waits(EventKind.SPINNING_UP, 0);
        List<Warp.Event> spin = scene.told(WATCHES, 1);
        assertEquals(List.of(EventKind.SPINNING_UP), kinds(spin), "a change is told at once");
        scene.shot(EventKind.DEPART);
        List<Warp.Event> gone = scene.told(WATCHES, 200);
        assertEquals(List.of(EventKind.DEPART), kinds(gone), "the shot is told once, and nothing ends it");
        assertEquals(0, gone.get(0).moment());
        assertEquals(1, new HashSet<>(List.of(first.get(0).show(), later.get(0).show(), spin.get(0).show(),
                gone.get(0).show())).size(), "all of one picture");
        scene.waits(EventKind.FORMING, 0);
        assertNotEquals(gone.get(0).show(), only(scene.told(WATCHES, 1)).show(), "the next time is another");
    }

    /** Whoever could match a departure with an arrival far away would know where she went. */
    @Test
    void herArrivalIsAnotherPictureThanHerDeparture() {
        Scene scene = new Scene();
        scene.waits(EventKind.SPINNING_UP, 10);
        long leaving = only(scene.told(WATCHES, 1)).show();
        scene.shot(EventKind.DEPART);
        scene.told(WATCHES, 1);
        scene.waits(EventKind.OPENING, 0);
        long coming = only(scene.told(WATCHES, 1)).show();
        assertNotEquals(leaving, coming);
        scene.shot(EventKind.ARRIVE);
        List<Warp.Event> arrived = scene.told(WATCHES, 3);
        assertEquals(List.of(EventKind.ARRIVE), kinds(arrived));
        assertEquals(coming, arrived.get(0).show(), "she comes through the door that opened");
    }

    @Test
    void someoneWhoJoinsHalfwaySeesItFromWhereItIs() {
        Scene scene = new Scene();
        Person late = scene.people.remove(WATCHES);
        scene.waits(EventKind.SPINNING_UP, 0);
        scene.told(WATCHES, 30);
        scene.waits(EventKind.SPINNING_UP, 30);
        scene.people.put(WATCHES, late);
        assertEquals(30, only(scene.told(WATCHES, 1)).moment(), "the spin-up is half done");
        scene.people.remove(WATCHES);
        scene.shot(EventKind.DEPART);
        scene.told(WATCHES, 41);
        scene.people.put(WATCHES, late);
        Warp.Event told = only(scene.told(WATCHES, 1));
        assertEquals(EventKind.DEPART, told.kind());
        assertEquals(41, told.moment(), "she went two seconds ago");
        scene.people.remove(WATCHES);
        scene.told(WATCHES, WarpOnlookers.DEPART_TICKS);
        scene.people.put(WATCHES, late);
        assertEquals(List.of(), scene.told(WATCHES, 20), "and by now there is nothing left to see");
    }

    @Test
    void herOwnCrewAreToldNothingAndWhoeverStepsOffIsTold() {
        Scene scene = new Scene();
        scene.waits(EventKind.FORMING, 900);
        assertEquals(List.of(), scene.told(ABOARD, 10), "they have the inside of it");
        scene.stand(ABOARD, 1200, 100, 1000);
        assertEquals(List.of(EventKind.FORMING), kinds(scene.told(ABOARD, 1)));
        scene.stand(ABOARD, 1000, 100, 1000);
        List<Warp.Event> back = scene.told(ABOARD, 10);
        assertEquals(List.of(EventKind.OVER), kinds(back), "back aboard, the cage is gone");
        assertEquals(List.of(), scene.told(ABOARD, 10));
    }

    /** On the death screen the camera still stands on her deck: the cage and the door would be drawn round it. */
    @Test
    void whoeverDiesOnHerDeckIsNoOnlooker() {
        Scene scene = new Scene();
        scene.waits(EventKind.SPINNING_UP, 0);
        assertEquals(List.of(), scene.told(ABOARD, 5));
        scene.lies(ABOARD);
        assertEquals(List.of(), scene.told(ABOARD, 20), "dead on her deck");
        scene.lies(WATCHES);
        assertEquals(EventKind.SPINNING_UP, scene.told(WATCHES, 1).get(0).kind(), "one who died beside her still sees");
        scene.stand(ABOARD, 1200, 100, 1000);
        scene.lies(ABOARD);
        assertEquals(List.of(EventKind.SPINNING_UP), kinds(scene.told(ABOARD, 1)), "and one who drifts out of her");
    }

    @Test
    void nobodyFarOffOrInAnotherDimensionIsTold() {
        Scene scene = new Scene();
        scene.stand(WATCHES, 1000 + WarpOnlookers.RANGE + 1, 100, 1000);
        scene.waits(EventKind.FORMING, 900);
        scene.shot(EventKind.DEPART);
        assertEquals(List.of(), scene.told(WATCHES, 10));
        scene.stand(WATCHES, 1300, 100, 1000);
        Person there = scene.people.get(WATCHES);
        scene.people.put(WATCHES, new Person(WATCHES, new DimensionKey("minecraft", "overworld"), there.at(), true));
        assertEquals(List.of(), scene.told(WATCHES, 10));
        scene.people.put(WATCHES, there);
        assertEquals(EventKind.DEPART, only(scene.told(WATCHES, 1)).kind(), "back in time, they are");
    }

    @Test
    void whenSheIsCalledOffThePictureEnds() {
        Scene scene = new Scene();
        scene.waits(EventKind.SPINNING_UP, 20);
        long show = only(scene.told(WATCHES, 1)).show();
        scene.waiting.clear();
        List<Warp.Event> over = scene.told(WATCHES, 20);
        assertEquals(List.of(EventKind.OVER), kinds(over));
        assertEquals(show, over.get(0).show());
        scene.waits(EventKind.FORMING, 0);
        assertNotEquals(show, only(scene.told(WATCHES, 1)).show());
    }

    /** The task's hard rule: a cloaked ship's place is never told to someone who may not know it. */
    @Test
    void aHiddenShipIsToldToNobody() {
        Scene scene = new Scene();
        scene.waits(EventKind.FORMING, 400);
        only(scene.told(WATCHES, 1));
        scene.waiting.clear();
        scene.told(WATCHES, 1);
        scene.hidden.add(HERS);
        scene.waits(EventKind.FORMING, 500);
        assertEquals(List.of(), scene.told(WATCHES, 10));
        scene.waits(EventKind.SPINNING_UP, 0);
        assertEquals(List.of(), scene.told(WATCHES, 10));
        for (EventKind kind : List.of(EventKind.DEPART, EventKind.ARRIVE, EventKind.DROP_OUT)) {
            scene.hidden.add(HERS);
            scene.shot(kind);
            assertEquals(List.of(), scene.told(WATCHES, 10), "hidden as she goes or comes");
            scene.hidden.clear();
            assertEquals(List.of(), scene.told(WATCHES, 10), "and not told afterwards where that was");
        }
    }

    @Test
    void aShipThatHidesTakesHerPictureWithHer() {
        Scene scene = new Scene();
        scene.waits(EventKind.FORMING, 500);
        assertEquals(1, scene.told(WATCHES, 1).size());
        scene.hidden.add(HERS);
        List<Warp.Event> told = scene.told(WATCHES, 20);
        assertEquals(List.of(EventKind.OVER), kinds(told), "in the same tick, and nothing more");
        scene.hidden.clear();
        scene.waiting.clear();
        scene.shot(EventKind.ARRIVE);
        assertEquals(1, scene.told(WATCHES, 1).size());
        scene.hidden.add(HERS);
        assertEquals(List.of(EventKind.OVER), kinds(scene.told(WATCHES, 20)), "she is where she came out");
        UUID late = new UUID(0, 9);
        scene.stand(late, 1400, 100, 1000);
        assertEquals(List.of(), scene.told(late, 5), "nor does someone new learn it");
    }

    /** What is told to end a picture says where it was seen last, which its player already knows. */
    @Test
    void theEndOfAPictureSaysNothingNew() {
        Scene scene = new Scene();
        scene.waits(EventKind.FORMING, 500);
        Warp.Event last = only(scene.told(WATCHES, 1));
        scene.hidden.add(HERS);
        scene.hulls.put(HERS, new WorldPoint(5000, 200, 1000));
        scene.waits(EventKind.FORMING, 700);
        Warp.Event over = only(scene.told(WATCHES, 1));
        assertEquals(new Warp.Event(EventKind.OVER, last.show(), last.ship(), false, 0), over);
    }

    @Test
    void twoShipsAtOnceAreTwoPictures() {
        Scene scene = new Scene();
        ShipKey other = new ShipKey(8);
        scene.hulls.put(other, new WorldPoint(1100, 100, 1000));
        scene.waits(EventKind.SPINNING_UP, 0);
        scene.waiting.put(other, new Waiting(other, EventKind.SPINNING_UP, seen(new WorldPoint(1100, 100, 1000)),
                true, 0));
        List<Warp.Event> told = scene.told(WATCHES, 1);
        assertEquals(2, told.size());
        assertNotEquals(told.get(0).show(), told.get(1).show());
        assertEquals(List.of(false, true), told.stream().map(Warp.Event::emergency).toList());
        scene.shot(EventKind.DEPART);
        assertEquals(List.of(EventKind.DEPART), kinds(scene.told(WATCHES, 1)), "the other goes on");
    }

    /** A client keeps so many pictures: more would push each other out in turn. */
    @Test
    void aFleetIsToldAsTheNearestFewAndTheyStay() {
        Scene scene = new Scene();
        scene.hulls.clear();
        List<Integer> order = IntStream.range(0, 20).boxed().toList();
        for (int i : order) {
            ShipKey ship = new ShipKey(100 + i);
            scene.waiting.put(ship, new Waiting(ship, EventKind.FORMING, seen(new WorldPoint(1300, 100,
                    1000 + 100 * (20 - i))), false, 10));
        }
        Set<Long> shown = new HashSet<>();
        List<Warp.Event> first = scene.told(WATCHES, 1);
        first.forEach(e -> shown.add(e.show()));
        assertEquals(WarpOnlookers.MAX_SHOWS, first.size());
        assertTrue(first.stream().allMatch(e -> e.ship().z() <= 1000 + 100 * WarpOnlookers.MAX_SHOWS), "the nearest");
        scene.stand(WATCHES, 1300, 100, 3000);
        scene.told(WATCHES, 20).forEach(e -> {
            assertEquals(EventKind.FORMING, e.kind());
            assertTrue(shown.contains(e.show()), "the ones already seen stay, though others are nearer now");
        });
    }

    @Test
    void whatCouldNotBeSentIsToldAgain() {
        Scene scene = new Scene();
        scene.shot(EventKind.DEPART);
        List<Message> told = scene.tick();
        assertEquals(1, told.size());
        Message lost = told.get(0);
        scene.onlookers.unsent(lost);
        List<Warp.Event> again = scene.told(WATCHES, 1);
        assertEquals(List.of(EventKind.DEPART), kinds(again));
        assertEquals(1, again.get(0).moment());
        assertEquals(List.of(), scene.told(WATCHES, 5));
    }

    /** With nobody near and nothing going on, nothing is kept. */
    @Test
    void aPictureNobodyMaySeeAnyMoreIsDropped() {
        Scene scene = new Scene();
        scene.waits(EventKind.SPINNING_UP, 59);
        scene.told(WATCHES, 1);
        scene.stand(WATCHES, 1300 + 2 * WarpOnlookers.RANGE, 100, 1000);
        assertEquals(List.of(EventKind.OVER), kinds(scene.told(WATCHES, 10)), "out of sight");
        scene.stand(WATCHES, 1300, 100, 1000);
        scene.shot(EventKind.DEPART);
        assertEquals(List.of(EventKind.DEPART), kinds(scene.told(WATCHES, 3)));
        scene.stand(WATCHES, 1300 + 2 * WarpOnlookers.RANGE, 100, 1000);
        assertEquals(List.of(), scene.told(WATCHES, 3), "a shot ends by itself");
    }

    private static final WarpLeg LEG = new WarpLeg(new CelestialKey("voidcraft", "lane/a"), new CelestialKey(
            "voidcraft", "sol"), new CelestialKey("voidcraft", "vael"), 42, 4e16, 0, "Sol", "Vael");

    /** Her drive in {@code state} since tick 1,000, on a run of 400 ticks if she is on one. */
    private static Optional<Stage> stage(State state, long clock, int charge, boolean leaving) {
        return WarpOnlookers.stage(new WarpRecord(HERS, state, 1, 1000, Optional.of(LEG), 0, 100, 100, 0, true, 1000,
                400, 0, DropCause.NONE, Refusal.NONE, 0, Optional.empty()), clock, charge, leaving);
    }

    @Test
    void herDrivesStateIsWhatCanBeSeenOfIt() {
        assertEquals(Optional.of(new Stage(EventKind.FORMING, 350)), stage(State.CHARGING, 1200, 350, false));
        assertEquals(Optional.of(new Stage(EventKind.FORMING, 1000)), stage(State.READY, 9000, 1000, false),
                "she may wait there as long as she likes");
        assertEquals(Optional.of(new Stage(EventKind.SPINNING_UP, 25)), stage(State.ENGAGING, 1025, 1000, false));
        assertEquals(Optional.empty(), stage(State.ENGAGING, 1062, 1000, true), "she has gone");
        assertEquals(Optional.empty(), stage(State.TRANSIT, 1300, 0, false), "there is nobody there yet");
        long opens = 1400 - WarpOnlookers.OPENING_TICKS;
        assertEquals(Optional.empty(), stage(State.TRANSIT, opens - 1, 0, false));
        assertEquals(Optional.of(new Stage(EventKind.OPENING, 0)), stage(State.TRANSIT, opens, 0, false));
        assertEquals(Optional.of(new Stage(EventKind.OPENING, 45)), stage(State.TRANSIT, opens + 45, 0, false));
        assertEquals(Optional.of(new Stage(EventKind.OPENING, WarpOnlookers.OPENING_TICKS + 7)),
                stage(State.ARRIVING, 1007, 0, false), "the door is held until she is through it");
        for (State state : List.of(State.VALIDATING, State.DROPPING_OUT, State.COOLDOWN, State.RECOVERING)) {
            assertEquals(Optional.empty(), stage(state, 1010, 500, false), state.name());
        }
        assertEquals(Optional.of(new Stage(EventKind.FORMING, 1000)), stage(State.CHARGING, 1200, 4000, false));
        assertEquals(Optional.of(new Stage(EventKind.SPINNING_UP, 1000)), stage(State.ENGAGING, 90_000, 0, false));
    }

    /** The engine anchors a hull at her centre of mass, which is seldom the middle of her box. */
    @Test
    void sheIsSeenRoundTheMiddleOfHerBox() {
        BlockRegion extent = BlockRegion.between(new BlockCell(96, 60, 200), new BlockCell(103, 65, 239));
        ShipFrame frame = new ShipFrame(SPACE, new ModelPoint(98, 61, 230), new WorldPoint(5_000_000, 128, -40),
                Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2), 1);
        Sighting seen = WarpOnlookers.seen(frame, extent, new WorldVector(3, 0, -4));
        assertEquals(List.of(4f, 3f, 20f), List.of(seen.halfBeam(), seen.halfHeight(), seen.halfLength()));
        // Her middle is 2 to port, 2 up and 10 astern of the anchor; her bow points along world x.
        assertEquals(5_000_000 - 10, seen.x(), 1e-6);
        assertEquals(130, seen.y(), 1e-6);
        assertEquals(-42, seen.z(), 1e-6);
        assertEquals(frame.rotation(), seen.attitude());
        assertEquals(List.of(3f, 0f, -4f), List.of(seen.velocityX(), seen.velocityY(), seen.velocityZ()));
    }

    /** An event refuses a larger box, and that would be an exception in the server's tick. */
    @Test
    void aHullLongerThanAnEventCanSayIsToldAsTheLongestItCan() {
        ShipFrame frame = new ShipFrame(SPACE, new ModelPoint(0, 0, 0), new WorldPoint(0, 100, 0), Rotation.IDENTITY,
                1);
        for (int blocks : new int[] {2_047, 2_048, 2_049, 30_000}) {
            BlockRegion extent = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(blocks - 1, 19, 39));
            Sighting seen = WarpOnlookers.seen(frame, extent, WorldVector.ZERO);
            assertEquals(Math.min(blocks / 2f, Sighting.MAX_HALF), seen.halfBeam(), blocks + " blocks across");
            assertEquals(List.of(10f, 20f), List.of(seen.halfHeight(), seen.halfLength()));
            assertEquals(blocks / 2.0, seen.x(), 1e-6, "still round her middle");
        }
    }
}
