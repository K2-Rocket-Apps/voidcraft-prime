package dev.voidcraft.domain.condition;

import dev.voidcraft.model.alert.ShipAlertCondition;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.condition.ShipCondition;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * ADR-0068's condition as the crew sees it: a raw derivation with its CAUTION flicker taken out (Issue #279).
 *
 * <p>A CAUTION-level cause is something impaired but working, and several of them sit on thresholds a live
 * ship crosses back and forth without anything having happened to her: supply a whisker under 98% for the
 * few ticks her reactors take to ramp to a new load, a face's charge either side of a quarter. Shown raw,
 * the Captain's display and every console light went CAUTION and back to NOMINAL every few seconds, and each
 * console light change was a block-state write. So:
 *
 * <ul>
 *   <li>a WARNING or CRITICAL cause shows the moment it is derived, and goes the moment it is not: damage,
 *       a breach, a supply a quarter short are real changes and are never delayed;
 *   <li>a CAUTION cause shows only once it has been derived continuously for {@link #ONSET_TICKS}; one
 *       that comes and goes faster than that never shows at all;
 *   <li>a CAUTION cause that has shown stays for {@link #RELEASE_TICKS} after it was last derived, so one
 *       that flickers once it has held reads as the steady caution it is;
 *   <li>so does a WARNING of a kind a working ship cycles through on its own ({@link #CYCLING}): a weapon
 *       fired as fast as it will fire trips its heat, cools below it, fires and trips again, and ENGAGE ALL
 *       does exactly that. It still shows the tick it is first derived; it clears its release after the
 *       last trip, rather than on every cool-down (task #53: its row came and went every second, and the
 *       whole alert strip jumped with it).
 * </ul>
 *
 * <p>The level is always the worst of the causes shown, so every surface still agrees with its own cause
 * list. Bounded: it remembers only causes the last derivation named or that are still releasing.
 */
public final class ConditionHysteresis {

    /** How long a CAUTION cause must be derived without a break before it shows: three seconds. */
    public static final int ONSET_TICKS = 60;

    /** How long a CAUTION cause that has shown stays after it was last derived: five seconds. */
    public static final int RELEASE_TICKS = 100;

    /** The WARNING kinds a working ship goes in and out of by itself, held through their release as a caution is. */
    static final Set<ShipAlertKind> CYCLING = java.util.EnumSet.of(ShipAlertKind.WEAPON_OVERHEATED);

    /**
     * The longest gap between two derivations that still counts as continuous: a cause is only seen when
     * somebody asks, and one last seen longer ago than this starts its onset again.
     */
    static final int CONTINUITY_TICKS = 20;

    private record CauseKey(ShipAlertKind kind, Optional<ShipAlertSubject> subject) {
    }

    private static final class Track {
        private long firstSeen;
        private long lastSeen;
        private AlertLevel level;
        private boolean shown;

        private Track(long now, AlertLevel level) {
            this.firstSeen = now;
            this.lastSeen = now;
            this.level = level;
        }
    }

    private final Map<ShipKey, Map<CauseKey, Track>> books = new HashMap<>();

    /**
     * One ship's condition with its flicker removed.
     *
     * @param raw the derivation
     * @param now the tick it was derived at
     * @return the condition to show: the raw one's unpowered list, and its causes filtered as above
     */
    public ShipCondition steady(ShipCondition raw, long now) {
        Objects.requireNonNull(raw, "raw");
        Map<CauseKey, Track> book = books.computeIfAbsent(raw.ship(), ship -> new LinkedHashMap<>());
        Map<CauseKey, AlertLevel> present = new LinkedHashMap<>();
        for (ShipAlertCondition cause : raw.causes()) {
            AlertLevel level = cause.kind().clamp(cause.level());
            present.merge(new CauseKey(cause.kind(), cause.subject()), level,
                    (a, b) -> a.compareTo(b) >= 0 ? a : b);
        }
        List<ShipAlertCondition> shown = new ArrayList<>();
        for (Map.Entry<CauseKey, AlertLevel> entry : present.entrySet()) {
            Track track = book.get(entry.getKey());
            if (track == null) {
                track = new Track(now, entry.getValue());
                book.put(entry.getKey(), track);
            } else if (!track.shown && now - track.lastSeen > CONTINUITY_TICKS) {
                track.firstSeen = now;
            }
            track.lastSeen = now;
            track.level = entry.getValue();
            if (track.shown || entry.getValue().compareTo(AlertLevel.WARNING) >= 0
                    || now - track.firstSeen >= ONSET_TICKS) {
                track.shown = true;
                shown.add(new ShipAlertCondition(entry.getKey().kind(), entry.getKey().subject(), entry.getValue()));
            }
        }
        for (Iterator<Map.Entry<CauseKey, Track>> it = book.entrySet().iterator(); it.hasNext();) {
            Map.Entry<CauseKey, Track> entry = it.next();
            if (present.containsKey(entry.getKey())) {
                continue;
            }
            Track track = entry.getValue();
            boolean held = track.level == AlertLevel.CAUTION
                    || (track.level == AlertLevel.WARNING && CYCLING.contains(entry.getKey().kind()));
            boolean releasing = track.shown && held && now - track.lastSeen < RELEASE_TICKS;
            if (!releasing) {
                it.remove();
            } else if (shown.size() < ShipCondition.MAX_CAUSES) {
                shown.add(new ShipAlertCondition(entry.getKey().kind(), entry.getKey().subject(), track.level));
            }
        }
        return new ShipCondition(raw.ship(), raw.computedAt(), ShipCondition.levelOf(shown), shown, raw.unpowered(),
                raw.unpoweredOmitted());
    }

    /**
     * Forgets every ship not in the set.
     *
     * @param active the ships still simulated
     */
    public void retainOnly(Set<ShipKey> active) {
        Objects.requireNonNull(active, "active");
        books.keySet().removeIf(ship -> !active.contains(ship));
    }
}
