package dev.voidcraft.domain.warp;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp.State;
import java.util.Collection;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Who is aboard a ship, for her warp drive: the one rule (ADR-0171 Amendment 7). A player is aboard when her bubble
 * would carry them if she moved now: alive, in her dimension, and either in one of her seats, or on their feet inside
 * her bubble (her hull's block extent and a margin), or one of the riders of a move that is still settling round them.
 * Someone in another ship's seat is aboard that ship and no other, because a bubble moves its own hull and never a
 * second one parked in it. Everything the runtime decides about her crew asks this: whom she carries, who is told her
 * drive's progress, whose words reach the bridge and who has left.
 *
 * <p>Pure: positions and poses in, an answer out.
 */
public final class WarpCrew {

    /** The bubble's margin round the hull's block extent, blocks; twice as much above her, for her top deck. */
    public static final int MARGIN = 4;
    /** The longest round trip a player's position is allowed for, ticks: a dead connection is not allowed for. */
    public static final double MAX_ROUND_TRIP_TICKS = 10;
    /** How high a standing player's eye is, metres. */
    public static final double STANDING_EYE_HEIGHT = 1.62;

    private WarpCrew() {
    }

    /**
     * Whose gravity holds a player, and where on her deck.
     *
     * @param ship the ship whose field holds them
     * @param feet where they stand in her frame, as their client last reported it and the server accepted it
     */
    public record Footing(ShipKey ship, ModelPoint feet) {
        public Footing {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(feet, "feet");
        }
    }

    /**
     * One player, as the server has them this tick.
     *
     * @param id the player
     * @param dimension the dimension they are in
     * @param at where they are read
     * @param alive whether they are alive
     * @param seat the ship whose seat they sit in, if they sit in one
     * @param roundTripTicks how long a packet takes to their client and back, server ticks
     * @param eyeHeight how high their eye is over {@code at}, metres
     * @param footing whose gravity holds them and where, empty when nobody's does
     */
    public record Person(UUID id, DimensionKey dimension, WorldPoint at, boolean alive, Optional<ShipKey> seat,
            double roundTripTicks, double eyeHeight, Optional<Footing> footing) {
        public Person {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(seat, "seat");
            Objects.requireNonNull(footing, "footing");
        }

        /** Someone standing, or in a seat, at their full height. */
        public Person(UUID id, DimensionKey dimension, WorldPoint at, boolean alive, Optional<ShipKey> seat,
                double roundTripTicks) {
            this(id, dimension, at, alive, seat, roundTripTicks, STANDING_EYE_HEIGHT, Optional.empty());
        }

        /** Someone on their feet, on a connection with no delay to speak of. */
        public Person(UUID id, DimensionKey dimension, WorldPoint at, boolean alive) {
            this(id, dimension, at, alive, Optional.empty(), 0);
        }

        /**
         * Where their feet are in a ship's own frame. If her gravity holds them, where it holds them: their position
         * is behind her at speed. Otherwise as it would read them: their eye, then their height down her own up. On a
         * tilted hull that is not the point their position is: a jump that put them back by their position moved them
         * up to twice their eye height across her deck.
         *
         * @param ship the ship
         * @param frame her frame
         * @return their feet, in her frame
         */
        public ModelPoint feetIn(ShipKey ship, ShipFrame frame) {
            Optional<Footing> held = footing.filter(on -> on.ship().equals(ship));
            if (held.isPresent()) {
                return held.get().feet();
            }
            ModelPoint eye = frame.toModel(new WorldPoint(at.x(), at.y() + eyeHeight, at.z()));
            return new ModelPoint(eye.x(), eye.y() - eyeHeight / frame.scale(), eye.z());
        }
    }

    /**
     * A hull as the server has her this tick: her pose, her block extent, and how much farther than her bubble a player
     * may be read and still be aboard, metres ({@link WarpHulls}: zero for a hull at rest).
     */
    public record Hull(ShipFrame frame, BlockRegion extent, double slack) {
        public Hull {
            Objects.requireNonNull(frame, "frame");
            Objects.requireNonNull(extent, "extent");
        }
    }

    /**
     * One ship's bubble this tick.
     *
     * @param ship the ship
     * @param state where her drive is
     * @param dimension the dimension she is in
     * @param riders the players her last move carried, while they are hers whatever their position reads
     * @param hull her hull, empty while the engine is moving her or has not loaded her: her pose decides nothing then
     */
    public record Bubble(ShipKey ship, State state, DimensionKey dimension, Set<UUID> riders, Optional<Hull> hull) {
        public Bubble {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(dimension, "dimension");
            riders = Set.copyOf(riders);
            Objects.requireNonNull(hull, "hull");
        }
    }

    /**
     * The players who are hers whatever their position reads.
     *
     * @param state where her drive is
     * @param moving whether the engine is carrying out one of her two moves now
     * @param recovering whether where she is has yet to be observed
     * @param roster the players her bubble last counted
     * @param placed the players her last move put on her deck, for as long as positions may still lag it
     * @return them
     */
    public static Set<UUID> ridersOf(State state, boolean moving, boolean recovering, Set<UUID> roster,
            Set<UUID> placed) {
        if (recovering) {
            return Set.of();
        }
        if (moving) {
            return roster;
        }
        return switch (state) {
            case TRANSIT, DROPPING_OUT, ARRIVING -> roster;
            // Not the roster: a spin-up's is retaken as she moves, so until then only where someone stands counts.
            default -> placed;
        };
    }

    /**
     * @param extent a hull's block extent
     * @param local a point in her model space
     * @param slack metres more on every side
     * @return whether the point is inside her bubble
     */
    public static boolean inside(BlockRegion extent, ModelPoint local, double slack) {
        double margin = MARGIN + slack;
        return local.x() >= extent.min().x() - margin && local.x() <= extent.max().x() + 1 + margin
                && local.y() >= extent.min().y() - margin && local.y() <= extent.max().y() + 1 + MARGIN + margin
                && local.z() >= extent.min().z() - margin && local.z() <= extent.max().z() + 1 + margin;
    }

    /**
     * Whether a player's position reads inside a hull's bubble, allowing for how late it is read: by what her speed
     * makes of {@link WarpHulls#LAG_TICKS}, and by as much again for each {@link WarpHulls#LAG_TICKS} of their round
     * trip. A hull at rest has exactly her bubble.
     */
    private static boolean inside(Person person, ShipKey ship, Hull hull) {
        double late = 1 + Math.max(0, Math.min(MAX_ROUND_TRIP_TICKS, person.roundTripTicks())) / WarpHulls.LAG_TICKS;
        return inside(hull.extent(), person.feetIn(ship, hull.frame()), hull.slack() * late);
    }

    /**
     * @param person a player
     * @param bubble a ship's bubble
     * @return whether the player is aboard her
     */
    public static boolean aboard(Person person, Bubble bubble) {
        if (!person.alive() || !person.dimension().equals(bubble.dimension())) {
            return false;
        }
        if (person.seat().isPresent()) {
            return person.seat().get().equals(bubble.ship());
        }
        return bubble.riders().contains(person.id())
                || bubble.hull().filter(hull -> inside(person, bubble.ship(), hull)).isPresent();
    }

    /**
     * The one ship a player is aboard, when more than one ship's bubble holds them: first the ship whose move carried
     * them, then a ship in warp whose bubble is about to, then the hull they are nearest (a bubble reaches four metres
     * past its hull, and farther at speed, so it often reaches onto the next ship), then the smaller hull (a shuttle
     * inside a carrier's bay).
     *
     * @param person the player
     * @param bubbles every bubble they might be in
     * @return the ship, empty when they are aboard none
     */
    public static Optional<ShipKey> shipOf(Person person, Collection<Bubble> bubbles) {
        return bubbles.stream().filter(bubble -> aboard(person, bubble))
                .min(Comparator.<Bubble>comparingInt(bubble -> rank(person, bubble))
                        .thenComparingDouble(bubble -> bubble.hull()
                                .map(hull -> distance(person, bubble.ship(), hull))
                                .orElse(Double.MAX_VALUE))
                        .thenComparingLong(bubble -> bubble.hull().map(hull -> hull.extent().cellCount())
                                .orElse(Long.MAX_VALUE))
                        .thenComparingLong(bubble -> bubble.ship().value()))
                .map(Bubble::ship);
    }

    /** 0 for the ship whose move carried them, 1 for one in warp whose bubble would take them now, 2 for the rest. */
    private static int rank(Person person, Bubble bubble) {
        if (bubble.riders().contains(person.id())) {
            return 0;
        }
        return bubble.state().inWarp() && bubble.hull().filter(hull -> inside(hull.extent(),
                person.feetIn(bubble.ship(), hull.frame()), 0)).isPresent() ? 1 : 2;
    }

    /** How far outside a hull's block extent a player reads, metres of her frame: nothing inside it. */
    private static double distance(Person person, ShipKey ship, Hull hull) {
        ModelPoint local = person.feetIn(ship, hull.frame());
        ModelPoint near = nearest(hull.extent(), local, 0, 0);
        double x = local.x() - near.x();
        double y = local.y() - near.y();
        double z = local.z() - near.z();
        return Math.sqrt(x * x + y * y + z * z);
    }

    /** The point of a hull's block extent, grown by a margin (and by more above it), that is nearest to a point. */
    private static ModelPoint nearest(BlockRegion extent, ModelPoint local, double margin, double above) {
        return new ModelPoint(
                Math.max(extent.min().x() - margin, Math.min(extent.max().x() + 1 + margin, local.x())),
                Math.max(extent.min().y() - margin, Math.min(extent.max().y() + 1 + above, local.y())),
                Math.max(extent.min().z() - margin, Math.min(extent.max().z() + 1 + margin, local.z())));
    }

    /**
     * Where on a ship's deck a player who is aboard her stands, to put them back there later. Where they are read is
     * believed only when it is inside her bubble: a player her last move carried may still be read where she left from,
     * thousands of kilometres away, and one on a ship at speed is read behind her.
     *
     * @param person a player aboard her
     * @param bubble her bubble
     * @param carriedAt where on her deck her last move had them, if it carried them
     * @return the point in her model space, always inside her bubble, empty when nothing says where
     */
    public static Optional<ModelPoint> stoodAt(Person person, Bubble bubble, Optional<ModelPoint> carriedAt) {
        Optional<Hull> hull = bubble.hull();
        Optional<ModelPoint> read = hull.map(h -> person.feetIn(bubble.ship(), h.frame()));
        if (read.isPresent() && inside(hull.get().extent(), read.get(), 0)) {
            return read;
        }
        return carriedAt.or(() -> read.filter(local -> inside(person, bubble.ship(), hull.get()))
                .map(local -> nearest(hull.get().extent(), local, MARGIN, 2 * MARGIN)));
    }
}
