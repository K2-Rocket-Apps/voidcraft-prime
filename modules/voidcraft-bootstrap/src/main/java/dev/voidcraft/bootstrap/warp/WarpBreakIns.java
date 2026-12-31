package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.domain.farhull.FarHullSight;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Function;

/**
 * ADR-0187: each break-in as far as it has been told, kept for the far hulls ({@link FarHullSight#shownInBreach}):
 * from her CLOSING or its locked tear until {@value FarHullSight#AFTER_TEAR_TICKS} ticks after the tear, or until it
 * fails or either ship leaves the warp it began in. One a chaser; in memory only, so a restart forgets them, and the
 * corridor is then blind again until the next is told. Server thread only.
 */
final class WarpBreakIns {

    private record Entry(ShipKey host, Warp.BreachStage stage, long tornAt, long chaserRequest, long hostRequest) { }

    private final Map<ShipKey, Entry> entries = new LinkedHashMap<>();

    /**
     * One stage told.
     *
     * @param chaser her who breaks in
     * @param host the ship whose bubble it is; while she closes, the ship she chases
     * @param stage the stage
     * @param now this tick
     * @param chaserRequest her warp's request
     * @param hostRequest his
     */
    void told(ShipKey chaser, ShipKey host, Warp.BreachStage stage, long now, long chaserRequest, long hostRequest) {
        Objects.requireNonNull(chaser, "chaser");
        Objects.requireNonNull(host, "host");
        Entry was = entries.get(chaser);
        switch (stage) {
            case FAILED -> entries.remove(chaser);
            case CLOSING -> {
                if (was == null || was.stage() == Warp.BreachStage.CLOSING) {
                    entries.put(chaser, new Entry(host, stage, -1, chaserRequest, hostRequest));
                }
            }
            case BREAKING_IN -> entries.put(chaser, new Entry(host, stage, -1, chaserRequest, hostRequest));
            case GOT_AWAY -> entries.put(chaser, new Entry(host, stage, now, chaserRequest, hostRequest));
            case TEAR, JOINED -> {
                long torn = was != null && was.tornAt() >= 0 ? was.tornAt() : now;
                entries.put(chaser, new Entry(host, stage, torn, chaserRequest, hostRequest));
            }
        }
    }

    /**
     * The break-ins still open; every other is let go.
     *
     * @param now this tick
     * @param transitRequest the request of a ship's warp while she is in transit, else empty
     * @param engineId a ship's engine id, empty when the engine does not know her
     * @param mates every other ship already in a host's bubble
     * @return them, by engine id
     */
    List<FarHullSight.BreakIn> open(long now, Function<ShipKey, OptionalLong> transitRequest,
            Function<ShipKey, OptionalLong> engineId, Function<ShipKey, List<ShipKey>> mates) {
        List<FarHullSight.BreakIn> open = new ArrayList<>();
        for (Iterator<Map.Entry<ShipKey, Entry>> it = entries.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<ShipKey, Entry> each = it.next();
            Entry e = each.getValue();
            boolean sameWarp = same(transitRequest.apply(each.getKey()), e.chaserRequest())
                    && same(transitRequest.apply(e.host()), e.hostRequest());
            OptionalLong chaser = engineId.apply(each.getKey());
            OptionalLong host = engineId.apply(e.host());
            FarHullSight.BreakIn breakIn = new FarHullSight.BreakIn(chaser.orElse(-1), host.orElse(-1), Set.of(),
                    e.stage(), e.tornAt(), sameWarp);
            if (!FarHullSight.open(breakIn, now)) {
                it.remove();
                continue;
            }
            if (chaser.isEmpty() || host.isEmpty()) {
                // The engine does not know one of them for this look (a ship being moved): nothing is shown of it
                // now, and it is kept. CLOSING is told once; let go here, it would not be told again before the tear.
                continue;
            }
            Set<Long> mateIds = new HashSet<>();
            for (ShipKey mate : mates.apply(e.host())) {
                if (!mate.equals(each.getKey())) {
                    engineId.apply(mate).ifPresent(mateIds::add);
                }
            }
            open.add(new FarHullSight.BreakIn(breakIn.chaser(), breakIn.host(), mateIds, e.stage(), e.tornAt(), true));
        }
        return open;
    }

    private static boolean same(OptionalLong now, long then) {
        return now.isPresent() && now.getAsLong() == then;
    }

    /**
     * @param chaser a ship
     * @return the stage last told of her break-in while it is kept, for {@code warp <ship> inspect}
     */
    java.util.Optional<Warp.BreachStage> stageOf(ShipKey chaser) {
        return java.util.Optional.ofNullable(entries.get(chaser)).map(Entry::stage);
    }

    /** @return how many break-ins are kept */
    int size() {
        return entries.size();
    }

    /** @return whether none is kept */
    boolean isEmpty() {
        return entries.isEmpty();
    }
}
