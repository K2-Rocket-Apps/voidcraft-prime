package dev.voidcraft.model.alert;

import dev.voidcraft.model.bridge.AlertLevel;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One ship's live alerts: Issue #161's aggregation, expiry and live-cap policy in one place.
 *
 * <p>Engine-agnostic and single-threaded: the server's alert system owns one per ship on the game
 * thread, and client tests drive the same class to prove the policy with no game running. Nothing
 * here scans anything. An occurrence arrives as a {@link #raise} from a committed event, or as the
 * complete set of currently-true conditions handed to {@link #replaceConditions}; all work is
 * proportional to the occurrences handed in and to the vocabulary's size.
 *
 * <ul>
 *   <li><b>Aggregation</b> — every occurrence of a kind folds into that kind's one entry, whose count
 *       grows; see {@link ShipAlert}. The fold happens here, on the server, before anything is
 *       projected, so a wire never carries twelve shield hits.
 *   <li><b>Expiry</b> — an event occurrence keeps its entry live for its kind's lifetime after the
 *       most recent one; a condition keeps its entry live exactly while it is still handed in. No
 *       entry survives both running out.
 *   <li><b>Live cap</b> — {@link #MAX_LIVE_ALERTS}, which is the vocabulary's size, so aggregation
 *       by kind already enforces it; and a kind holds at most {@link #MAX_HELD_SUBJECTS} distinct
 *       condition subjects, the rest counted rather than kept.
 * </ul>
 */
public final class ShipAlertBook {

    /** The most live alerts one ship carries: one per vocabulary entry. */
    public static final int MAX_LIVE_ALERTS = ShipAlertKind.values().length;

    /** The most distinct subjects one kind's condition half tracks; the rest are only counted. */
    public static final int MAX_HELD_SUBJECTS = 32;

    private final Map<ShipAlertKind, Entry> entries = new EnumMap<>(ShipAlertKind.class);
    private long raised;
    private long heldOverflow;
    private int peakLive;

    /**
     * Records one committed event occurrence.
     *
     * @param kind a kind that may be raised
     * @param subject the own-ship subject it names, if any
     * @param level the level its source reports, clamped into the kind's range
     * @param tick the committing tick
     */
    public void raise(ShipAlertKind kind, Optional<ShipAlertSubject> subject, AlertLevel level, long tick) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(level, "level");
        if (!kind.raisable()) {
            throw new IllegalArgumentException(kind + " is a condition and cannot be raised as an event");
        }
        if (subject.isPresent() && subject.get().type() != kind.subjectType()) {
            throw new IllegalArgumentException(kind + " cannot name a " + subject.get().type());
        }
        Entry entry = entries.computeIfAbsent(kind, ignored -> new Entry());
        if (tick >= entry.eventExpires) {
            entry.resetEvents();
        }
        entry.eventCount = Math.min(ShipAlert.MAX_COUNT, entry.eventCount + 1);
        entry.eventLevel = max(entry.eventLevel, kind.clamp(level));
        if (entry.eventCount == 1) {
            entry.eventSubject = subject;
        } else if (!entry.eventSubject.equals(subject)) {
            entry.eventSubject = Optional.empty();
        }
        entry.eventExpires = tick + kind.lifetimeTicks();
        entry.lastChange = Math.max(entry.lastChange, tick);
        raised++;
        notePeak(tick);
    }

    /**
     * Replaces every held condition with the set that is true now.
     *
     * <p>A condition absent from {@code current} is released: its half of the entry goes at once,
     * which is what "no alert is sticky unless its condition persists" means.
     *
     * @param current every condition true of this ship right now
     * @param tick the tick they were read on
     */
    public void replaceConditions(Collection<ShipAlertCondition> current, long tick) {
        Objects.requireNonNull(current, "current");
        Map<ShipAlertKind, Map<Optional<ShipAlertSubject>, AlertLevel>> next = new EnumMap<>(ShipAlertKind.class);
        Map<ShipAlertKind, Integer> overflow = new EnumMap<>(ShipAlertKind.class);
        for (ShipAlertCondition condition : current) {
            Objects.requireNonNull(condition, "condition");
            Map<Optional<ShipAlertSubject>, AlertLevel> held =
                    next.computeIfAbsent(condition.kind(), ignored -> new LinkedHashMap<>());
            AlertLevel level = condition.kind().clamp(condition.level());
            if (held.containsKey(condition.subject())) {
                held.merge(condition.subject(), level, ShipAlertBook::max);
            } else if (held.size() < MAX_HELD_SUBJECTS) {
                held.put(condition.subject(), level);
            } else {
                overflow.merge(condition.kind(), 1, Integer::sum);
                heldOverflow++;
            }
        }
        for (ShipAlertKind kind : ShipAlertKind.values()) {
            Map<Optional<ShipAlertSubject>, AlertLevel> held = next.getOrDefault(kind, Map.of());
            int extra = overflow.getOrDefault(kind, 0);
            Entry entry = entries.get(kind);
            if (entry == null) {
                if (held.isEmpty()) {
                    continue;
                }
                entry = new Entry();
                entries.put(kind, entry);
            }
            if (!entry.held.equals(held) || entry.heldExtra != extra) {
                entry.lastChange = Math.max(entry.lastChange, tick);
            }
            entry.held = Map.copyOf(held);
            entry.heldExtra = extra;
        }
        notePeak(tick);
    }

    /**
     * Every live alert at a tick, worst first, dropping whatever has expired.
     *
     * @param tick the tick to read at
     * @return at most {@link #MAX_LIVE_ALERTS} alerts in {@link ShipAlert#PRIORITY} order
     */
    public List<ShipAlert> live(long tick) {
        List<ShipAlert> alerts = new ArrayList<>();
        entries.entrySet().removeIf(each -> {
            Optional<ShipAlert> alert = each.getValue().toAlert(each.getKey(), tick);
            alert.ifPresent(alerts::add);
            return alert.isEmpty();
        });
        alerts.sort(ShipAlert.PRIORITY);
        return List.copyOf(alerts);
    }

    /** @return whether nothing is live or pending expiry */
    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /** @return event occurrences recorded over this book's life */
    public long raisedOccurrences() {
        return raised;
    }

    /** @return condition subjects over {@link #MAX_HELD_SUBJECTS} that were counted, not kept */
    public long heldOverflow() {
        return heldOverflow;
    }

    /** @return the most live alerts this book ever held at once */
    public int peakLive() {
        return peakLive;
    }

    private void notePeak(long tick) {
        int live = 0;
        for (Entry entry : entries.values()) {
            if (entry.liveAt(tick)) {
                live++;
            }
        }
        peakLive = Math.max(peakLive, live);
    }

    private static AlertLevel max(AlertLevel a, AlertLevel b) {
        return a.compareTo(b) >= 0 ? a : b;
    }

    /** One kind's two halves: events within their lifetime, and conditions still held. */
    private static final class Entry {

        private int eventCount;
        private AlertLevel eventLevel = AlertLevel.NOMINAL;
        private Optional<ShipAlertSubject> eventSubject = Optional.empty();
        private long eventExpires = Long.MIN_VALUE;
        private Map<Optional<ShipAlertSubject>, AlertLevel> held = Map.of();
        private int heldExtra;
        private long lastChange = Long.MIN_VALUE;

        private void resetEvents() {
            eventCount = 0;
            eventLevel = AlertLevel.NOMINAL;
            eventSubject = Optional.empty();
            eventExpires = Long.MIN_VALUE;
        }

        private boolean liveAt(long tick) {
            return !held.isEmpty() || (eventCount > 0 && tick < eventExpires);
        }

        private Optional<ShipAlert> toAlert(ShipAlertKind kind, long tick) {
            boolean eventsLive = eventCount > 0 && tick < eventExpires;
            if (!eventsLive) {
                resetEvents();
            }
            if (!eventsLive && held.isEmpty()) {
                return Optional.empty();
            }
            AlertLevel level = eventsLive ? eventLevel : AlertLevel.NOMINAL;
            for (AlertLevel each : held.values()) {
                level = max(level, each);
            }
            int heldCount = held.size() + heldExtra;
            int count = Math.min(ShipAlert.MAX_COUNT, Math.max(eventsLive ? eventCount : 0, heldCount));
            Optional<ShipAlertSubject> subject = singleSubject(eventsLive);
            long expires = held.isEmpty() ? eventExpires : ShipAlert.HELD;
            long raisedAt = lastChange == Long.MIN_VALUE ? tick : Math.min(lastChange, expires);
            return Optional.of(new ShipAlert(kind, level, subject, count, raisedAt, expires));
        }

        private Optional<ShipAlertSubject> singleSubject(boolean eventsLive) {
            if (heldExtra > 0 || held.size() > 1) {
                return Optional.empty();
            }
            Optional<ShipAlertSubject> heldSubject = held.isEmpty()
                    ? Optional.empty()
                    : held.keySet().iterator().next();
            if (!eventsLive) {
                return heldSubject;
            }
            if (held.isEmpty()) {
                return eventSubject;
            }
            return heldSubject.equals(eventSubject) ? heldSubject : Optional.empty();
        }
    }
}
