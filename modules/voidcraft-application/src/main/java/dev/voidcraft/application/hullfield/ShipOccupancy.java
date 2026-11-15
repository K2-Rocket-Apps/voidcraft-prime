package dev.voidcraft.application.hullfield;

import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentLookup;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Who the server counts aboard a ship, for one purpose: deciding who sees a camouflaged or cloaked ship as she is
 * (ADR-0148 D9).
 *
 * <p><b>The rule.</b> A player is aboard a ship when they ride a seat on her, or when any cell their body overlaps is
 * one of her <b>interior compartments</b>: the enclosed air ADR-0033's topology publishes. That is the body-cell probe
 * ADR-0107's life support breathes from ({@code CrewAir}), so a player in a pressure door between two rooms, in an
 * airlock, or in a room whose air has vented through a breach is aboard (and so is a body standing wholly inside a
 * doorway, whose cells are in no compartment but lie beside one), and a player standing on her outer plating,
 * touching her side, or inside her bounding box in open air above her deck is not. A bounding box would let all three
 * of those see her; compartments are enclosed air by construction, so irregular hulls, turning ships and open hatches
 * are decided by code that already has its own tests. Until a ship's rooms are classified only her seats count, so a
 * ship that has just loaded hides from everyone who is not seated.
 *
 * <p><b>Hysteresis.</b> A new answer must hold {@value #ENTER_TICKS} consecutive ticks before it is taken when it puts
 * a player aboard, and {@value #EXIT_TICKS} when it takes them off, so a player crossing a hatch does not make the ship
 * flicker. A seat is certain and is taken at once.
 *
 * <p><b>Staying aboard.</b> A player already counted aboard a ship stays aboard while the Ship API still says she
 * carries them and a cell of their body is still inside her block extent, even when no room holds them now
 * ({@link Why#KEPT}). Breaking a block of her hull from inside opens the room to the outside, and an opened room is
 * exterior air to the topology, so without this the player who broke it would be counted outside her and a cloaked
 * ship would vanish around her own crew; so would a room being re-read after any block change. Only boarding needs
 * a room: someone standing on her roof or pressed against her side is outside her extent and was never aboard.
 *
 * <p><b>Outline.</b> A player who was aboard a ship in the last {@value #OUTLINE_WINDOW_TICKS} ticks (ten minutes) may
 * see the faint outline of her field from outside: her crew stepping out of the airlock can still find her. (Holding
 * one of her consoles needs no rule of its own: a player at a console is aboard.) Nothing else of her is shown to
 * them, and the permission lapses with the window: the replication hook sends a player's outline set again whenever
 * it changes.
 *
 * <p>Every answer is the server's alone and is sent only to the player it is about.
 */
public final class ShipOccupancy {

    /** Consecutive ticks a new "aboard" answer must hold. */
    public static final int ENTER_TICKS = 4;

    /** Consecutive ticks a new "not aboard" answer must hold. */
    public static final int EXIT_TICKS = 10;

    /** How long a player stays allowed to see a ship's outline after they were last aboard or at her console. */
    public static final long OUTLINE_WINDOW_TICKS = 12_000L;

    /** The most ships one player remembers being aboard, for the outline. */
    public static final int MAX_REMEMBERED_SHIPS = 8;

    /** Why a player is or is not aboard. */
    public enum Why {
        /** They ride a seat on her. */
        SEATED,
        /** A cell of their body is one of her rooms. */
        ROOM,
        /** They were aboard her, she still carries them and their body is inside her block extent. */
        KEPT,
        /** Neither. */
        NONE
    }

    /** The atmosphere topology's answers this needs. */
    @FunctionalInterface
    public interface Rooms {

        /**
         * @param ship a ship
         * @return her published compartment lookup, empty while her rooms are not classified
         */
        Optional<CompartmentLookup> lookup(ShipKey ship);
    }

    /** Each ship's block extent, for {@link Why#KEPT}. */
    @FunctionalInterface
    public interface Extents {

        /**
         * @param ship a ship
         * @return the smallest region holding every block of hers, empty when it cannot be read
         */
        Optional<BlockRegion> extentOf(ShipHandle ship);
    }

    /**
     * One player as the server holds them this tick.
     *
     * @param player the player
     * @param seated the ship whose seat they ride, if any
     * @param candidate the ship whose rooms might hold them: the one the Ship API says carries them
     * @param body points inside their body, in world coordinates: the eye and the corners of their box
     */
    public record Sample(UUID player, Optional<ShipHandle> seated, Optional<ShipHandle> candidate,
            List<WorldPoint> body) {

        public Sample {
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(seated, "seated");
            Objects.requireNonNull(candidate, "candidate");
            body = List.copyOf(Objects.requireNonNull(body, "body"));
        }
    }

    /**
     * One player's answer.
     *
     * @param aboard the ship they are aboard, if any
     * @param why how that was decided
     * @param room the compartment their body is in, when {@code why} is {@link Why#ROOM}
     */
    public record Answer(Optional<ShipKey> aboard, Why why, Optional<CompartmentId> room) {

        /** Aboard nothing. */
        public static final Answer NOWHERE = new Answer(Optional.empty(), Why.NONE, Optional.empty());

        public Answer {
            Objects.requireNonNull(aboard, "aboard");
            Objects.requireNonNull(why, "why");
            Objects.requireNonNull(room, "room");
        }
    }

    private static final class Track {
        Answer committed = Answer.NOWHERE;
        Optional<ShipKey> pending = Optional.empty();
        int run;
        final Map<ShipKey, Long> lastAboard = new LinkedHashMap<>();
    }

    private static final int[][] FACES = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1},
    };

    private final ShipStatePort frames;
    private final Rooms rooms;
    private final Extents extents;
    private final Map<UUID, Track> tracks = new HashMap<>();
    private final Set<UUID> changed = new LinkedHashSet<>();

    /**
     * @param frames where each ship is, to take a body into her frame
     * @param rooms each ship's published compartments
     */
    public ShipOccupancy(ShipStatePort frames, Rooms rooms) {
        this(frames, rooms, ship -> Optional.empty());
    }

    /**
     * @param frames where each ship is, to take a body into her frame
     * @param rooms each ship's published compartments
     * @param extents each ship's block extent, which keeps a player aboard once a room no longer holds them
     */
    public ShipOccupancy(ShipStatePort frames, Rooms rooms, Extents extents) {
        this.frames = Objects.requireNonNull(frames, "frames");
        this.rooms = Objects.requireNonNull(rooms, "rooms");
        this.extents = Objects.requireNonNull(extents, "extents");
    }

    /**
     * What the rule answers for one sample, with no hysteresis.
     *
     * @param sample the player
     * @return the instantaneous answer
     */
    public Answer judge(Sample sample) {
        Objects.requireNonNull(sample, "sample");
        if (sample.seated().isPresent()) {
            return new Answer(Optional.of(sample.seated().get().ship()), Why.SEATED, Optional.empty());
        }
        if (sample.candidate().isEmpty()) {
            return Answer.NOWHERE;
        }
        ShipHandle ship = sample.candidate().get();
        Optional<CompartmentLookup> lookup = rooms.lookup(ship.ship());
        ShipResult<ShipFrame> frame = frames.frameOf(ship);
        if (lookup.isEmpty() || !frame.isAvailable()) {
            return Answer.NOWHERE;
        }
        Set<BlockCell> body = new LinkedHashSet<>();
        for (WorldPoint point : sample.body()) {
            body.add(frame.orElseThrow().toModel(point).containingCell());
        }
        for (BlockCell cell : body) {
            Optional<CompartmentId> room = lookup.get().compartmentAt(cell);
            if (room.isPresent()) {
                return new Answer(Optional.of(ship.ship()), Why.ROOM, room);
            }
        }
        // A body wholly inside a doorway (a pressure door, an open hatch, a hole in her plating) is in no
        // compartment itself, but a room is right beside it: a cell can only be beside her room air by being in
        // one of her openings, since her walls stand between that air and everything outside.
        for (BlockCell cell : body) {
            for (int[] face : FACES) {
                Optional<CompartmentId> room = lookup.get().compartmentAt(cell.offset(face[0], face[1], face[2]));
                if (room.isPresent()) {
                    return new Answer(Optional.of(ship.ship()), Why.ROOM, room);
                }
            }
        }
        return Answer.NOWHERE;
    }

    /**
     * One tick for the players given: each answer is judged and taken once it has held long enough. Players not given
     * keep their answers; {@link #retain} forgets those who left.
     *
     * @param samples the players to judge this tick
     * @param tick the server tick
     */
    public void step(Collection<Sample> samples, long tick) {
        for (Sample sample : Objects.requireNonNull(samples, "samples")) {
            Track track = tracks.computeIfAbsent(sample.player(), k -> new Track());
            Answer now = judge(sample);
            if (now.aboard().isEmpty()) {
                now = kept(sample, track.committed).orElse(now);
            }
            if (now.aboard().equals(track.committed.aboard())) {
                track.pending = track.committed.aboard();
                track.run = 0;
                if (!now.equals(track.committed)) {
                    track.committed = now;
                }
            } else {
                if (!now.aboard().equals(track.pending)) {
                    track.pending = now.aboard();
                    track.run = 0;
                }
                track.run++;
                int needed = now.why() == Why.SEATED ? 1 : now.aboard().isPresent() ? ENTER_TICKS : EXIT_TICKS;
                if (track.run >= needed) {
                    track.committed = now;
                    track.run = 0;
                    changed.add(sample.player());
                }
            }
            track.committed.aboard().ifPresent(ship -> remember(track.lastAboard, ship, tick));
        }
    }

    /**
     * Whether a player counted aboard a ship is still aboard her though no room holds them: she still carries them
     * and a cell of their body is inside her block extent.
     */
    private Optional<Answer> kept(Sample sample, Answer committed) {
        if (committed.aboard().isEmpty() || sample.seated().isPresent() || sample.candidate().isEmpty()) {
            return Optional.empty();
        }
        ShipHandle ship = sample.candidate().get();
        if (!ship.ship().equals(committed.aboard().get())) {
            return Optional.empty();
        }
        ShipResult<ShipFrame> frame = frames.frameOf(ship);
        Optional<BlockRegion> extent = extents.extentOf(ship);
        if (!frame.isAvailable() || extent.isEmpty()) {
            return Optional.empty();
        }
        for (WorldPoint point : sample.body()) {
            if (extent.get().contains(frame.orElseThrow().toModel(point).containingCell())) {
                return Optional.of(new Answer(Optional.of(ship.ship()), Why.KEPT, Optional.empty()));
            }
        }
        return Optional.empty();
    }

    private static void remember(Map<ShipKey, Long> memory, ShipKey ship, long tick) {
        memory.remove(ship);
        memory.put(ship, tick);
        while (memory.size() > MAX_REMEMBERED_SHIPS) {
            Iterator<ShipKey> oldest = memory.keySet().iterator();
            oldest.next();
            oldest.remove();
        }
    }

    /**
     * @param player a player
     * @return the ship the server counts them aboard, if any
     */
    public Optional<ShipKey> aboard(UUID player) {
        return answer(player).aboard();
    }

    /**
     * @param player a player
     * @return their committed answer, {@link Answer#NOWHERE} for one never judged
     */
    public Answer answer(UUID player) {
        Track track = tracks.get(player);
        return track == null ? Answer.NOWHERE : track.committed;
    }

    /**
     * The ships whose field outline a player may see from outside.
     *
     * @param player the player
     * @param tick the server tick
     * @return ships they were aboard in the last ten minutes
     */
    public Set<ShipKey> outlineAuthorised(UUID player, long tick) {
        Set<ShipKey> out = new HashSet<>();
        Track track = tracks.get(player);
        if (track != null) {
            collect(track.lastAboard, tick, out);
        }
        return out;
    }

    private static void collect(Map<ShipKey, Long> memory, long tick, Set<ShipKey> out) {
        for (Map.Entry<ShipKey, Long> entry : memory.entrySet()) {
            if (tick - entry.getValue() <= OUTLINE_WINDOW_TICKS) {
                out.add(entry.getKey());
            }
        }
    }

    /** @return players whose committed answer changed since the last drain */
    public Set<UUID> drainChanged() {
        Set<UUID> out = Set.copyOf(changed);
        changed.clear();
        return out;
    }

    /**
     * Forgets every player not in a set: those who left the server.
     *
     * @param online the players still here
     */
    public void retain(Set<UUID> online) {
        tracks.keySet().retainAll(online);
        changed.retainAll(online);
    }

    /**
     * Forgets a ship that was retired: nobody is aboard her and nobody may see her outline.
     *
     * @param ship the ship
     */
    public void forgetShip(ShipKey ship) {
        for (Map.Entry<UUID, Track> entry : tracks.entrySet()) {
            Track track = entry.getValue();
            track.lastAboard.remove(ship);
            if (track.committed.aboard().equals(Optional.of(ship))) {
                track.committed = Answer.NOWHERE;
                track.pending = Optional.empty();
                track.run = 0;
                changed.add(entry.getKey());
            }
        }
    }
}
