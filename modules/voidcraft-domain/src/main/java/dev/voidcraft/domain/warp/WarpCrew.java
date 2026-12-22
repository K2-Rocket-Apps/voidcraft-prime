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
 * would carry them if she moved now: alive, in her dimension, and either inside her bubble (her hull's block extent and
 * a margin) or one of the riders of a move that is still settling round them. Everything the runtime decides about her
 * crew asks this: whom she carries, who is told her drive's progress, whose words reach the bridge and who has left.
 *
 * <p>Pure: positions and poses in, an answer out.
 */
public final class WarpCrew {

    /** The bubble's margin round the hull's block extent, blocks; twice as much above her, for her top deck. */
    public static final int MARGIN = 4;

    private WarpCrew() {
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
     */
    public record Person(UUID id, DimensionKey dimension, WorldPoint at, boolean alive, Optional<ShipKey> seat,
            double roundTripTicks) {
        public Person {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(seat, "seat");
        }

        /** Someone on their feet, on a connection with no delay to speak of. */
        public Person(UUID id, DimensionKey dimension, WorldPoint at, boolean alive) {
            this(id, dimension, at, alive, Optional.empty(), 0);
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
     * @param person a player
     * @param bubble a ship's bubble
     * @return whether the player is aboard her
     */
    public static boolean aboard(Person person, Bubble bubble) {
        if (!person.alive() || !person.dimension().equals(bubble.dimension())) {
            return false;
        }
        return bubble.riders().contains(person.id()) || bubble.hull()
                .filter(hull -> inside(hull.extent(), hull.frame().toModel(person.at()), hull.slack())).isPresent();
    }

    /**
     * The one ship a player is aboard, when more than one ship's bubble holds them: first the ship whose move carried
     * them, then a ship in warp, which is about to, then the smaller hull (a shuttle beside a carrier).
     *
     * @param person the player
     * @param bubbles every bubble they might be in
     * @return the ship, empty when they are aboard none
     */
    public static Optional<ShipKey> shipOf(Person person, Collection<Bubble> bubbles) {
        return bubbles.stream().filter(bubble -> aboard(person, bubble))
                .min(Comparator.<Bubble>comparingInt(bubble -> bubble.riders().contains(person.id()) ? 0
                                : bubble.state().inWarp() ? 1 : 2)
                        .thenComparingLong(bubble -> bubble.hull().map(hull -> hull.extent().cellCount())
                                .orElse(Long.MAX_VALUE))
                        .thenComparingLong(bubble -> bubble.ship().value()))
                .map(Bubble::ship);
    }

    /**
     * Where on a ship's deck a player who is aboard her stands, to put them back there later.
     *
     * @param person a player aboard her
     * @param bubble her bubble
     * @param carriedAt where on her deck her last move had them, if it carried them
     * @return the point in her model space, empty when nothing says where
     */
    public static Optional<ModelPoint> stoodAt(Person person, Bubble bubble, Optional<ModelPoint> carriedAt) {
        return bubble.hull().map(hull -> hull.frame().toModel(person.at())).or(() -> carriedAt);
    }
}
