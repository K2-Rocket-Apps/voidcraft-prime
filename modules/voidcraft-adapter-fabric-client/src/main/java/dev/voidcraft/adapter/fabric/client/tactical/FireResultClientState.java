package dev.voidcraft.adapter.fabric.client.tactical;

import dev.voidcraft.contract.tactical.FireResultProjection;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireResult;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Client-thread store of the fire results this client's own Tactical seat has been sent, per
 * rendered ship (ADR-0067).
 *
 * <p>It decides nothing about any shot. The one thing it adds is when each answer arrived, so the
 * console can say how long ago it was: a result keeps its first arrival tick for as long as its
 * outcome is unchanged, and a result that moved on — a round from LAUNCHED to HIT SHIELD — is aged
 * from the moment the new answer came.
 */
public final class FireResultClientState {

    private static final Map<Long, Held> SHIPS = new LinkedHashMap<>();

    private FireResultClientState() {
    }

    /**
     * Holds the newest results for one ship.
     *
     * @param shipId the rendered ship id
     * @param results the arriving results
     * @param nowTick the client tick they arrived on
     */
    public static void accept(long shipId, FireResultProjection results, long nowTick) {
        Objects.requireNonNull(results, "results");
        Held before = SHIPS.get(shipId);
        Map<Long, Seen> seen = new HashMap<>();
        for (FireResult result : results.results()) {
            Seen prior = before == null ? null : before.seen().get(result.sequence());
            seen.put(result.sequence(), prior != null && prior.outcome() == result.outcome()
                    ? prior : new Seen(result.outcome(), nowTick));
        }
        SHIPS.put(shipId, new Held(results, Map.copyOf(seen)));
    }

    /**
     * Forgets one ship's results, on an entitlement removal.
     *
     * @param shipId the rendered ship id
     */
    public static void clear(long shipId) {
        SHIPS.remove(shipId);
    }

    /**
     * The most recently changed result for one ship.
     *
     * @param shipId the rendered ship id
     * @return the result, empty when none has been received
     */
    public static Optional<FireResult> latest(long shipId) {
        Held held = SHIPS.get(shipId);
        return held == null ? Optional.empty() : held.projection().latest();
    }

    /** Only the Tactical table consumes this optional result. Classic keeps its single-press history. */
    public static Optional<FireResult> tacticalImpact(long shipId) {
        Held held = SHIPS.get(shipId);
        return held == null ? Optional.empty() : held.projection().bankImpact().or(held.projection()::latest);
    }

    /**
     * The seat's last bank fire on one ship (Issue #272, ADR-0071).
     *
     * @param shipId the rendered ship id
     * @return the salvo summary, empty when none has been received
     */
    public static Optional<dev.voidcraft.model.firecontrol.SalvoResult> salvo(long shipId) {
        Held held = SHIPS.get(shipId);
        return held == null ? Optional.empty() : held.projection().salvo();
    }

    /**
     * Client ticks since the latest result arrived in its current form.
     *
     * @param shipId the rendered ship id
     * @param nowTick the current client tick
     * @return the age, 0 when there is no result
     */
    public static long ageOfLatest(long shipId, long nowTick) {
        Held held = SHIPS.get(shipId);
        if (held == null || held.projection().latest().isEmpty()) {
            return 0L;
        }
        Seen seen = held.seen().get(held.projection().latest().get().sequence());
        return seen == null ? 0L : Math.max(0L, nowTick - seen.tick());
    }

    /** Forgets every ship, on connect and on disconnect. */
    public static void reset() {
        SHIPS.clear();
    }

    private record Held(FireResultProjection projection, Map<Long, Seen> seen) {
    }

    private record Seen(FireOutcome outcome, long tick) {
    }
}
