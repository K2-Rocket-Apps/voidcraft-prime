package dev.voidcraft.bootstrap.farhull;

import dev.voidcraft.contract.farhull.FarHullWire;
import dev.voidcraft.domain.farhull.FarHullBreachStream;
import dev.voidcraft.domain.farhull.FarHullShapes;
import dev.voidcraft.domain.farhull.FarHullSight;
import dev.voidcraft.model.farhull.FarHullLevel;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;

/**
 * ADR-0187: the far hulls of the break-ins, apart from {@link FarHullRuntime}'s ordinary sight. Each player a break-in
 * shows ships to is sent them from the corridor by their own stream ({@link FarHullBreachStream}); one whose break-in
 * is over is told so, and then let go. Her stealth withholds her as it does every far hull; a shape not made yet is
 * demanded now, so it is there before the tear. The levels it queues are drained by {@link FarHullRuntime} inside the
 * player's byte budget. Server thread only.
 */
public final class FarHullBreaches {

    /**
     * One hull as the far hulls hold her this tick.
     *
     * @param id her engine id
     * @param key her ship key
     * @param epoch her incarnation now
     * @param radius her bounding radius, metres
     * @param active whether the engine has her loaded
     * @param stealthed whether her stealth field hides her from those not aboard
     * @param away whether she is away in warp or in the corridor
     * @param shape her shape of this incarnation, or null while none is held ({@link #heldShape})
     */
    public record Hull(long id, ShipKey key, ShipEpoch epoch, double radius, boolean active, boolean stealthed,
            boolean away, FarHullShapes.Shape shape) {
        public Hull {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(epoch, "epoch");
        }
    }

    /** The players, as the server has them. */
    public interface Crew {
        /** @return whether they are online */
        boolean online(UUID player);

        /** @return whether they are in the corridor's sector now */
        boolean inCorridor(UUID player);

        /**
         * Sends one motion on the break-in channel ({@code FarHullNetworking.sendBreach}).
         *
         * @return whether it was sent; false when their client does not listen
         */
        boolean send(UUID player, byte[] motion);
    }

    /** One player's break-in lane. */
    static final class Lane extends FarHullLane {
        final FarHullBreachStream stream = new FarHullBreachStream();
    }

    private final FarHullShapes shapes;
    private final BiPredicate<ShipKey, UUID> hidden;
    private final Map<UUID, Lane> lanes = new LinkedHashMap<>();

    /**
     * @param shapes the shapes service
     * @param hidden whether a ship's stealth hides her from a player (false when they are aboard)
     */
    public FarHullBreaches(FarHullShapes shapes, BiPredicate<ShipKey, UUID> hidden) {
        this.shapes = Objects.requireNonNull(shapes, "shapes");
        this.hidden = Objects.requireNonNull(hidden, "hidden");
    }

    /**
     * @param shapes the shapes service
     * @param key a hull
     * @param epoch her incarnation now
     * @return her shape when it was made of this incarnation, else null: another's says nothing of her now
     */
    public static FarHullShapes.Shape heldShape(FarHullShapes shapes, ShipKey key, ShipEpoch epoch) {
        return shapes.shape(key).filter(held -> held.epoch().equals(epoch)).orElse(null);
    }

    /**
     * One plan.
     *
     * @param tick this tick
     * @param shownInBreach the ships each player is shown by an open break-in, by engine id
     * @param hulls every hull the far hulls hold this tick, by engine id
     * @param crew the players
     * @param levelBytes one level's encoded body, by its key
     * @return the motion bytes sent
     */
    public long plan(long tick, Map<UUID, Set<Long>> shownInBreach, Map<Long, Hull> hulls, Crew crew,
            BiFunction<String, FarHullLevel, byte[]> levelBytes) {
        if (shownInBreach.isEmpty() && lanes.isEmpty()) {
            return 0;
        }
        long bytesSent = 0;
        Set<UUID> players = new HashSet<>(shownInBreach.keySet());
        players.addAll(lanes.keySet());
        for (UUID id : players) {
            if (!crew.online(id)) {
                lanes.remove(id);
                continue;
            }
            boolean inCorridor = crew.inCorridor(id);
            List<FarHullBreachStream.Shown> shown = new ArrayList<>();
            Map<Long, FarHullShapes.Shape> shapesOf = new HashMap<>();
            for (long ship : shownInBreach.getOrDefault(id, Set.of())) {
                Hull hull = hulls.get(ship);
                if (hull == null || FarHullSight.hidden(new FarHullSight.Hull(hull.active(),
                        hull.active() && hidden.test(hull.key(), id), hull.stealthed(), hull.away()), inCorridor,
                        true)) {
                    continue;
                }
                if (hull.active()) {
                    shapes.demand(hull.key(), hull.stealthed(), tick);
                }
                if (hull.shape() == null) {
                    continue;
                }
                int levels = 0;
                for (FarHullLevel level : hull.shape().levels()) {
                    levels |= 1 << level.level();
                }
                shapesOf.put(ship, hull.shape());
                shown.add(new FarHullBreachStream.Shown(ship, (int) hull.epoch().value(), hull.shape().revision(),
                        hull.radius(), levels));
            }
            Lane lane = lanes.get(id);
            if (lane == null) {
                if (shown.isEmpty()) {
                    continue;
                }
                lane = new Lane();
                lanes.put(id, lane);
            }
            FarHullBreachStream.Plan plan = lane.stream.plan(tick, shown);
            boolean listens = true;
            for (int from = 0; from < plan.entries().size(); from += FarHullWire.MAX_ENTRIES) {
                byte[] bytes = FarHullWire.encodeMotion(tick, plan.entries().subList(from,
                        Math.min(plan.entries().size(), from + FarHullWire.MAX_ENTRIES)));
                if (crew.send(id, bytes)) {
                    bytesSent += bytes.length;
                } else {
                    listens = false;
                }
            }
            if (listens) {
                for (FarHullBreachStream.Push push : plan.pushes()) {
                    FarHullLevel level = shapesOf.get(push.id()).level(push.level());
                    String key = push.id() + "/" + push.incarnation() + "/" + push.revision() + "/" + level.level();
                    if (lane.levels.add(key)) {
                        lane.queue.add(new FarHullLane.Outgoing(key, push.id(), level.level(),
                                FarHullWire.encodePieces(push.id(), push.incarnation(), push.revision(),
                                        level.level(), levelBytes.apply(key, level))));
                    }
                }
            }
            if (lane.stream.idle()) {
                lanes.remove(id); // told it is over: nothing of the corridor is left with them
            }
        }
        return bytesSent;
    }

    /** @return the player's lane, or null while nothing of a break-in is shown them */
    Lane lane(UUID player) {
        return lanes.get(player);
    }

    /** @return the players with a lane */
    Set<UUID> players() {
        return Set.copyOf(lanes.keySet());
    }

    /**
     * @param player a player
     * @return the levels queued for them, by key ({@code id/incarnation/revision/level}), in order
     */
    public List<String> queued(UUID player) {
        Lane lane = lanes.get(player);
        if (lane == null) {
            return List.of();
        }
        List<String> keys = new ArrayList<>();
        for (FarHullLane.Outgoing each : lane.queue) {
            keys.add(each.key);
        }
        return keys;
    }

    /** @param player a player who left */
    void left(UUID player) {
        lanes.remove(player);
    }

    /** Forgets every lane; the server is stopping. */
    void clear() {
        lanes.clear();
    }

    /** @return how many players have a lane */
    int size() {
        return lanes.size();
    }

    /** @return each lane's line for {@code /voidcraftdev farhull}, by player */
    Map<UUID, String> describe() {
        Map<UUID, String> lines = new LinkedHashMap<>();
        for (Map.Entry<UUID, Lane> lane : lanes.entrySet()) {
            lines.put(lane.getKey(), lane.getValue().stream.describe() + " queuedLevels="
                    + lane.getValue().queue.size());
        }
        return lines;
    }
}
