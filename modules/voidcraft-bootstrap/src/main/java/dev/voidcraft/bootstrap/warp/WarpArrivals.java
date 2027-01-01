package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.function.Predicate;

/**
 * Where ships on one lane come out (the owner, 2026-12-28: several ships that go to warp together "must come out at the
 * far end in the same formation, not inside one another").
 *
 * <p>Every arrival on a lane is the same lane point, and the clearance search used to ask only whether a hull already
 * stood there. A hull is moved some ticks after her place is chosen, so ships that dropped out on one tick were each
 * told the same point was clear and were put there one inside another. Here a place chosen is held until the ship
 * stands in it herself ({@link #forget}), and no other ship is given a place whose box overlaps it.
 *
 * <p>Ships that left normal space within {@link #GROUP_METRES} of one another for the same lane come out as they left:
 * each at the lane point moved by where she left from, less where the group's first ship (the lowest ship key) left
 * from. A ship alone is her own group's first, and comes out at the lane point as she always did.
 *
 * <p>Pure; the server thread's. Bounded by the ships in warp.
 */
final class WarpArrivals {

    /** How near where two ships left normal space must be for them to come out together, metres. */
    static final double GROUP_METRES = 1_000;

    private record Left(String lane, WorldPoint from) {
    }

    private final Map<ShipKey, Left> left = new LinkedHashMap<>();
    private final Map<ShipKey, WorldAabb> held = new LinkedHashMap<>();
    private final Map<ShipKey, Integer> stepsAside = new LinkedHashMap<>();
    /** A ship of a group that goes as one ({@link WarpGroups}): her place at the far end, from the lane point. */
    private final Map<ShipKey, Left> placed = new LinkedHashMap<>();
    /**
     * Ships out of warp, or gone, whose departure is kept only because a ship that left near them for the same lane is
     * still to come out: the group's first may be out and let go before the others arrive, and they still come out
     * round where she left from (review, 2026-12-28).
     */
    private final Set<ShipKey> out = new LinkedHashSet<>();

    /**
     * A ship has left normal space for a lane.
     *
     * @param ship the ship
     * @param lane her lane's key
     * @param from where she left
     */
    void departed(ShipKey ship, String lane, WorldPoint from) {
        left.put(Objects.requireNonNull(ship, "ship"), new Left(Objects.requireNonNull(lane, "lane"),
                Objects.requireNonNull(from, "from")));
        out.remove(ship);
    }

    /**
     * She goes in a group that goes as one: she comes out in her place in it, the same shape wider, whoever she left
     * beside.
     *
     * @param ship the ship
     * @param lane her lane's key
     * @param offset from the lane point to her place, metres
     */
    void inGroup(ShipKey ship, String lane, WorldVector offset) {
        placed.put(Objects.requireNonNull(ship, "ship"), new Left(Objects.requireNonNull(lane, "lane"),
                new WorldPoint(offset.x(), offset.y(), offset.z())));
    }

    /** The point and heading spectators see as the way out begins to open. */
    record Opening(WorldPoint at, WorldVector along) { }

    Optional<Opening> opening(ShipKey ship, String lane, long ticksLeft,
            LongFunction<Optional<WorldPoint>> point, LongFunction<Optional<WorldVector>> direction) {
        return point.apply(ticksLeft).map(at -> new Opening(formationPoint(ship, lane, at),
                direction.apply(ticksLeft).orElse(new WorldVector(0, 0, 1))));
    }

    /**
     * Where she comes out before anything is stepped aside: the lane point, moved by her place in her group.
     *
     * @param ship the ship
     * @param lane her lane's key
     * @param lanePoint the lane's end
     * @return her place
     */
    WorldPoint formationPoint(ShipKey ship, String lane, WorldPoint lanePoint) {
        Left group = placed.get(ship);
        if (group != null && group.lane().equals(lane)) {
            WorldPoint by = group.from();
            return new WorldPoint(lanePoint.x() + by.x(), lanePoint.y() + by.y(), lanePoint.z() + by.z());
        }
        Left her = left.get(ship);
        if (her == null || !her.lane().equals(lane)) {
            return lanePoint;
        }
        ShipKey first = ship;
        for (Map.Entry<ShipKey, Left> other : left.entrySet()) {
            if (other.getValue().lane().equals(lane) && other.getKey().value() < first.value()
                    && distance(other.getValue().from(), her.from()) <= GROUP_METRES) {
                first = other.getKey();
            }
        }
        WorldPoint from = left.get(first).from();
        return new WorldPoint(lanePoint.x() + her.from().x() - from.x(), lanePoint.y() + her.from().y() - from.y(),
                lanePoint.z() + her.from().z() - from.z());
    }

    /**
     * Chooses where she comes out, and holds it for her: her place in her group, or else the first place stepped
     * sideways off the lane ({@link WarpRuntime#CLEARANCE_STEP} apart, {@link WarpRuntime#CLEARANCE_CANDIDATES} of
     * them) where neither a hull stands nor another arrival is held. When none is clear she comes out at her place all
     * the same, as before.
     *
     * @param ship the ship
     * @param lane her lane's key
     * @param lanePoint the lane's end
     * @param side a unit vector sideways off the lane
     * @param boxAt the box her hull covers at a point
     * @param standing whether a hull stands in a box
     * @return where she comes out
     */
    WorldPoint choose(ShipKey ship, String lane, WorldPoint lanePoint, WorldVector side,
            Function<WorldPoint, WorldAabb> boxAt, Predicate<WorldAabb> standing) {
        return chooseAt(ship, formationPoint(ship, lane, lanePoint), side, boxAt, standing);
    }

    /** A ship that opened a clear exit gets first choice of that same offset, checked again at arrival. */
    WorldPoint chooseAt(ShipKey ship, WorldPoint place, WorldVector side, Function<WorldPoint, WorldAabb> boxAt,
            Predicate<WorldAabb> standing) {
        held.remove(ship);
        int preferred = stepsAside.getOrDefault(ship, 0);
        for (int attempt = 0; attempt < WarpRuntime.CLEARANCE_CANDIDATES; attempt++) {
            int i = attempt == 0 ? preferred : attempt <= preferred ? attempt - 1 : attempt;
            // The runtime's own steps, as before: her place, then one step each way, two, and so on.
            double offset = (i % 2 == 0 ? 1 : -1) * WarpRuntime.CLEARANCE_STEP * ((i + 1) / 2);
            WorldPoint candidate = new WorldPoint(place.x() + side.x() * offset, place.y(),
                    place.z() + side.z() * offset);
            WorldAabb box = boxAt.apply(candidate);
            if (!standing.test(box) && !heldBy(box)) {
                held.put(ship, box);
                stepsAside.put(ship, i);
                return candidate;
            }
        }
        stepsAside.remove(ship);
        held.put(ship, boxAt.apply(place));
        return place;
    }

    /**
     * She flew out of her bubble's edge and left her group (the master plan's section 9): she comes out alone at her
     * own point of the lane, by nobody's place, and not beside those she left normal space with.
     *
     * @param ship the ship
     */
    void alone(ShipKey ship) {
        placed.remove(ship);
        left.remove(ship);
        held.remove(ship);
    }

    /**
     * She stands in her place now, or her warp is over: her place is let go, and where she left too once no ship that
     * left near her for the same lane is still to come out.
     *
     * @param ship the ship
     */
    void forget(ShipKey ship) {
        stepsAside.remove(ship);
        held.remove(ship);
        placed.remove(ship);
        if (left.containsKey(ship)) {
            out.add(ship);
        }
        for (Iterator<ShipKey> it = out.iterator(); it.hasNext();) {
            ShipKey gone = it.next();
            if (!awaited(gone)) {
                it.remove();
                left.remove(gone);
            }
        }
    }

    /** Whether a ship still to come out left near where this one did, for the same lane. */
    private boolean awaited(ShipKey gone) {
        Left her = left.get(gone);
        for (Map.Entry<ShipKey, Left> other : left.entrySet()) {
            if (!out.contains(other.getKey()) && other.getValue().lane().equals(her.lane())
                    && distance(other.getValue().from(), her.from()) <= GROUP_METRES) {
                return true;
            }
        }
        return false;
    }

    /** @return whether nothing is held for any ship */
    boolean isEmpty() {
        return left.isEmpty() && held.isEmpty() && placed.isEmpty();
    }

    /** @return how many ships' departures are remembered */
    int remembered() {
        return left.size();
    }

    private boolean heldBy(WorldAabb box) {
        for (WorldAabb other : held.values()) {
            if (overlap(box, other)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param a a box
     * @param b another
     * @return whether they share any space
     */
    static boolean overlap(WorldAabb a, WorldAabb b) {
        return a.dimension().equals(b.dimension()) && a.min().x() < b.max().x() && b.min().x() < a.max().x()
                && a.min().y() < b.max().y() && b.min().y() < a.max().y() && a.min().z() < b.max().z()
                && b.min().z() < a.max().z();
    }

    private static double distance(WorldPoint a, WorldPoint b) {
        return Math.sqrt((a.x() - b.x()) * (a.x() - b.x()) + (a.y() - b.y()) * (a.y() - b.y())
                + (a.z() - b.z()) * (a.z() - b.z()));
    }
}
