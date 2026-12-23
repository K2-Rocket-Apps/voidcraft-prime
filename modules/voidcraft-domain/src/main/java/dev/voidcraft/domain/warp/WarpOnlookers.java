package dev.voidcraft.domain.warp;

import dev.voidcraft.domain.warp.WarpCrew.Bubble;
import dev.voidcraft.domain.warp.WarpCrew.Person;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.EventKind;
import dev.voidcraft.model.warp.Warp.Sighting;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * Who sees a ship go to warp or come out of it, and what they are told of it (ADR-0171 Amendment 9). The runtime says
 * each tick which ships are about to go or come, and at once when one does; this answers which player is sent which
 * {@link Warp.Event}: everyone in the dimension within {@link #RANGE} metres who is not aboard her, dead or alive, from
 * the moment they can see it, however far on the picture is by then. A ship whose hull is hidden (cloaked or
 * camouflaged) is told to nobody, and one that hides herself while her picture is on takes it away with her.
 *
 * <p>Pure: it decides, and the runtime sends. Not thread safe; the server thread owns it.
 */
public final class WarpOnlookers {

    /** How far off it is told, metres. */
    public static final double RANGE = 16_000;
    /** How often the wait for a shot is told again, ticks: her field fills, and she moves. */
    public static final int RENEW_TICKS = 5;
    /** The most pictures one player is told of at once, the nearest: as many as a client keeps. */
    public static final int MAX_SHOWS = 8;
    /** How long before she comes out her door opens, ticks. */
    public static final int OPENING_TICKS = 60;
    /** How long after a shot someone who comes to see it is still told: as long as a client shows it. */
    public static final int DEPART_TICKS = 130;
    public static final int ARRIVE_TICKS = 160;

    /**
     * A ship that is about to go or to come.
     *
     * @param ship the ship
     * @param kind {@link EventKind#FORMING}, {@link EventKind#SPINNING_UP} or {@link EventKind#OPENING}
     * @param seen her hull: where she is, or where she will be
     * @param emergency whether she goes by the emergency override
     * @param moment how far on it is, as {@link Warp.Event} says
     */
    public record Waiting(ShipKey ship, EventKind kind, Sighting seen, boolean emergency, int moment) {
        public Waiting {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(seen, "seen");
            if (!kind.waiting()) {
                throw new IllegalArgumentException(kind + " is no wait for a shot");
            }
        }
    }

    /** What of a drive can be seen from outside before her shot, and how far on it is, as {@link Warp.Event} says. */
    public record Stage(EventKind kind, int moment) { }

    /**
     * @param record a ship's drive
     * @param clock the warp clock the record's ticks are of
     * @param chargePermille how full her field is
     * @param leaving whether the engine is taking her into the corridor now: her shot has been told
     * @return what someone outside sees of it now; empty when there is nothing to see
     */
    public static Optional<Stage> stage(WarpRecord record, long clock, int chargePermille, boolean leaving) {
        long since = clock - record.sinceTick();
        return switch (record.state()) {
            case CHARGING -> stage(EventKind.FORMING, chargePermille);
            case READY -> stage(EventKind.FORMING, Warp.Event.MAX_MOMENT);
            case ENGAGING -> leaving ? Optional.empty() : stage(EventKind.SPINNING_UP, since);
            case TRANSIT -> {
                long left = WarpMachine.ticksLeft(record, clock);
                yield left > OPENING_TICKS ? Optional.empty() : stage(EventKind.OPENING, OPENING_TICKS - left);
            }
            case ARRIVING -> stage(EventKind.OPENING, OPENING_TICKS + since);
            default -> Optional.empty();
        };
    }

    private static Optional<Stage> stage(EventKind kind, long moment) {
        return Optional.of(new Stage(kind, (int) Math.max(0, Math.min(Warp.Event.MAX_MOMENT, moment))));
    }

    /**
     * A hull as someone outside her sees her.
     *
     * @param frame how she lies, or will lie
     * @param extent her blocks
     * @param velocity how she moves, world metres a second
     * @return her box round its own middle, wherever in it her frame is anchored
     */
    public static Sighting seen(ShipFrame frame, BlockRegion extent, WorldVector velocity) {
        WorldPoint middle = frame.toWorld(new ModelPoint((extent.min().x() + extent.max().x() + 1) / 2.0,
                (extent.min().y() + extent.max().y() + 1) / 2.0, (extent.min().z() + extent.max().z() + 1) / 2.0));
        return new Sighting(middle.x(), middle.y(), middle.z(), half(extent.min().x(), extent.max().x()),
                half(extent.min().y(), extent.max().y()), half(extent.min().z(), extent.max().z()), frame.rotation(),
                (float) velocity.x(), (float) velocity.y(), (float) velocity.z());
    }

    private static float half(int least, int most) {
        return Math.min(Sighting.MAX_HALF, (most - least + 1) / 2f);
    }

    /** One event to send to one player. */
    public record Message(UUID player, Warp.Event event) { }

    /** One picture: the wait for a shot, or the shot that came of it. */
    private static final class Show {
        final ShipKey ship;
        final long number;
        EventKind kind;
        Sighting seen;
        boolean emergency;
        /** The moment while she waits; the tick of the shot after it. */
        int moment;
        long shotAt;

        Show(ShipKey ship, long number) {
            this.ship = ship;
            this.number = number;
        }

        Warp.Event event(long now) {
            int at = kind.waiting() ? moment : (int) Math.max(0, Math.min(Warp.Event.MAX_MOMENT, now - shotAt));
            return new Warp.Event(kind, number, seen, emergency, at);
        }

        boolean over(long now) {
            return !kind.waiting() && now - shotAt >= (kind == EventKind.DEPART ? DEPART_TICKS : ARRIVE_TICKS);
        }
    }

    /** What a player was last told of one picture, and when. */
    private record Told(Show show, EventKind kind, Sighting seen, long at) { }

    private final DimensionKey dimension;
    private final LongSupplier numbers;
    /** The pictures of ships about to go, and of those about to come. A ship is in one of them at most. */
    private final Map<ShipKey, Show> going = new LinkedHashMap<>();
    private final Map<ShipKey, Show> coming = new LinkedHashMap<>();
    private final List<Show> shots = new ArrayList<>();
    private final Map<UUID, Map<Long, Told>> told = new HashMap<>();

    /**
     * @param dimension the dimension ships warp in: nobody in another sees any of it
     * @param numbers where the pictures' numbers come from: they reach players, so they must say nothing
     */
    public WarpOnlookers(DimensionKey dimension, LongSupplier numbers) {
        this.dimension = Objects.requireNonNull(dimension, "dimension");
        this.numbers = Objects.requireNonNull(numbers, "numbers");
    }

    /**
     * A ship goes or comes, now.
     *
     * @param now the server tick
     * @param ship the ship
     * @param kind {@link EventKind#DEPART}, {@link EventKind#ARRIVE} or {@link EventKind#DROP_OUT}
     * @param seen her hull: as she was when she went, or as she is where she came out
     * @param emergency whether she goes by the emergency override, or was thrown out
     * @param hidden whether her hull is hidden: nobody is ever told of this shot then
     */
    public void shot(long now, ShipKey ship, EventKind kind, Sighting seen, boolean emergency, boolean hidden) {
        if (!kind.shot()) {
            throw new IllegalArgumentException(kind + " is no shot");
        }
        Objects.requireNonNull(seen, "seen");
        if (hidden) {
            return;
        }
        Show waited = (kind.coming() ? coming : going).remove(ship);
        Show show = waited == null ? new Show(ship, numbers.getAsLong()) : waited;
        show.kind = kind;
        show.seen = seen;
        show.emergency = emergency;
        show.shotAt = now;
        shots.add(show);
    }

    /**
     * One round of events.
     *
     * @param now the server tick
     * @param people every player on the server
     * @param bubbles every ship a player might be aboard
     * @param waiting the ships about to go or to come now, all of them
     * @param hidden whether a ship's hull is hidden from whoever is not aboard her
     * @return the events to send, in order
     */
    public List<Message> tick(long now, Collection<Person> people, Collection<Bubble> bubbles,
            Collection<Waiting> waiting, Predicate<ShipKey> hidden) {
        List<Show> on = new ArrayList<>();
        follow(waiting, on);
        shots.removeIf(show -> show.over(now));
        on.addAll(shots);
        if (on.isEmpty() && told.isEmpty()) {
            return List.of();
        }
        Set<ShipKey> gone = new HashSet<>();
        for (Show show : on) {
            // Where a ship that left has been is no secret of hers now; where she waits, or came out, still is.
            if (show.kind != EventKind.DEPART && hidden.test(show.ship)) {
                gone.add(show.ship);
            }
        }
        List<Message> messages = new ArrayList<>();
        Set<UUID> online = new HashSet<>();
        for (Person person : people) {
            online.add(person.id());
            one(now, person, bubbles, on, gone, messages);
        }
        told.keySet().retainAll(online);
        return messages;
    }

    /** Takes over who waits now. One that waits no more and never went is over: nobody is told of it again. */
    private void follow(Collection<Waiting> waiting, List<Show> on) {
        Set<ShipKey> goes = new HashSet<>();
        Set<ShipKey> comes = new HashSet<>();
        for (Waiting ship : waiting) {
            boolean arrives = ship.kind().coming();
            (arrives ? comes : goes).add(ship.ship());
            Show show = (arrives ? coming : going).computeIfAbsent(ship.ship(),
                    key -> new Show(key, numbers.getAsLong()));
            show.kind = ship.kind();
            show.seen = ship.seen();
            show.emergency = ship.emergency();
            show.moment = ship.moment();
        }
        going.keySet().retainAll(goes);
        coming.keySet().retainAll(comes);
        on.addAll(going.values());
        on.addAll(coming.values());
    }

    private void one(long now, Person person, Collection<Bubble> bubbles, List<Show> on, Set<ShipKey> gone,
            List<Message> messages) {
        Map<Long, Told> before = told.getOrDefault(person.id(), Map.of());
        List<Show> seen = new ArrayList<>();
        if (person.dimension().equals(dimension)) {
            Optional<ShipKey> aboard = on.isEmpty() ? Optional.empty() : WarpCrew.shipOf(lying(person), bubbles);
            for (Show show : on) {
                if (distance(person, show) <= RANGE && !gone.contains(show.ship)
                        && aboard.filter(show.ship::equals).isEmpty()) {
                    seen.add(show);
                }
            }
        }
        if (seen.size() > MAX_SHOWS) {
            seen.sort(Comparator.<Show>comparingInt(show -> before.containsKey(show.number) ? 0 : 1)
                    .thenComparingDouble(show -> distance(person, show)));
            seen.subList(MAX_SHOWS, seen.size()).clear();
        }
        Map<Long, Told> after = new HashMap<>();
        for (Show show : seen) {
            Told last = before.get(show.number);
            if (last == null || last.kind() != show.kind || show.kind.waiting() && now - last.at() >= RENEW_TICKS) {
                last = new Told(show, show.kind, show.seen, now);
                messages.add(new Message(person.id(), show.event(now)));
            }
            after.put(show.number, last);
        }
        for (Map.Entry<Long, Told> entry : before.entrySet()) {
            Told last = entry.getValue();
            // A shot ends by itself on the client's own clock, unless the ship that came by it has hidden herself.
            if (!after.containsKey(entry.getKey()) && (last.kind().waiting()
                    || last.kind().coming() && gone.contains(last.show().ship))) {
                messages.add(new Message(person.id(),
                        new Warp.Event(EventKind.OVER, entry.getKey(), last.seen(), false, 0)));
            }
        }
        if (after.isEmpty()) {
            told.remove(person.id());
        } else {
            told.put(person.id(), after);
        }
    }

    /**
     * The same player as if alive. Her drive carries only the living, but whoever died on her deck still looks out from
     * there until they respawn, and is no more outside her than before.
     */
    private static Person lying(Person person) {
        return person.alive() ? person : new Person(person.id(), person.dimension(), person.at(), true, person.seat(),
                person.roundTripTicks());
    }

    private static double distance(Person person, Show show) {
        double x = person.at().x() - show.seen.x();
        double y = person.at().y() - show.seen.y();
        double z = person.at().z() - show.seen.z();
        return Math.sqrt(x * x + y * y + z * z);
    }

    /**
     * A message could not be sent (the player's client is still joining): they have been told nothing.
     *
     * @param message what {@link #tick} answered
     */
    public void unsent(Message message) {
        Map<Long, Told> theirs = told.get(message.player());
        if (theirs != null) {
            theirs.remove(message.event().show());
        }
    }
}
