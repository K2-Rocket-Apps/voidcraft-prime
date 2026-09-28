package dev.voidcraft.replication.tractor;

import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.tractor.TractorBeamCadence;
import dev.voidcraft.model.tractor.TractorBeamPhase;
import dev.voidcraft.model.tractor.TractorBeamStyle;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Decides which ships' tractor beams are worth a packet this tick (ADR-0073 D2), on
 * {@link TractorBeamCadence}'s terms, in the shape of {@code ThrusterPlumeCoordinator}: one delivery
 * cursor per source ship, the projection pulled only past the gate, and the sink called only for a
 * ship that is due.
 *
 * <p>It is also a {@link TractorLinkHook}, told every committed transition in P8 before it publishes
 * in P10: a latch, a mode change or an end makes that ship due at once, and an end is turned into the
 * beam the client was last shown, marked {@link TractorBeamPhase#BROKEN} or
 * {@link TractorBeamPhase#RELEASED}, which rides {@link TractorBeamCadence#CUT_PUBLICATIONS}
 * publications and is then forgotten. A beam no client was ever shown needs no cut.
 *
 * <p>Single-threaded by contract: the server game thread owns an instance.
 */
public final class TractorBeamCoordinator implements TractorLinkHook {

    private final Map<ShipKey, Cursor> cursors = new LinkedHashMap<>();

    /** Where one ship's live beams come from, asked only when it may be published. */
    @FunctionalInterface
    public interface BeamSource {

        /**
         * @param ship the source ship
         * @return its held beams, as {@link TractorBeamProjector#project} reports them
         */
        List<TractorBeamVisual> beamsOf(ShipKey ship);
    }

    /** Where a due publication goes. */
    @FunctionalInterface
    public interface Sink {

        /**
         * Sends one ship's beams to everyone entitled to see them.
         *
         * @param ship the source ship
         * @param beams the set, possibly holding only ended beams, or empty for a ship that has no
         *     beam left to show
         * @return true when it was sent; false leaves the cursor alone so the next tick tries again
         */
        boolean send(ShipKey ship, List<TractorBeamVisual> beams);
    }

    /** What makes a set worth sending, strongest first. */
    enum Change {
        NONE,
        BAND,
        EVENT
    }

    @Override
    public void onTractorEvent(TractorLinkHook.Event event) {
        Objects.requireNonNull(event, "event");
        switch (event.kind()) {
            case LATCHED, MODE_CHANGED -> cursorOf(event.source()).eventPending = true;
            case ENDED -> {
                Cursor cursor = cursors.get(event.source());
                if (cursor == null) {
                    return;
                }
                TractorBeamPhase phase = TractorBeamPhase.endedBy(event.code().orElseThrow());
                for (TractorBeamVisual shown : cursor.sent) {
                    if (shown.emitterKey().equals(event.emitter()) && !shown.phase().ended()) {
                        cursor.cuts.put(shown.emitterKey(), new Cut(shown.ended(phase),
                                TractorBeamCadence.CUT_PUBLICATIONS));
                        cursor.eventPending = true;
                    }
                }
            }
            case REFUSED -> {
                // A refusal never put anything on screen.
            }
        }
    }

    /**
     * Publishes one tick.
     *
     * @param liveSources every ship holding at least one link this tick
     * @param tick the current server tick
     * @param source where a ship's held beams come from, asked only for a ship past the gate
     * @param sink where a due publication goes
     * @return how many ships were published this tick
     */
    public int publish(Collection<ShipKey> liveSources, long tick, BeamSource source, Sink sink) {
        Objects.requireNonNull(liveSources, "liveSources");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(sink, "sink");
        Set<ShipKey> ships = new LinkedHashSet<>(liveSources);
        ships.addAll(cursors.keySet());
        int published = 0;
        for (ShipKey ship : ships) {
            Cursor cursor = cursors.get(ship);
            boolean live = liveSources.contains(ship);
            if (cursor != null && !cursor.eventPending && cursor.lastSent >= 0L) {
                long since = tick - cursor.lastSent;
                if (since >= 0L && since < TractorBeamCadence.MIN_BAND_INTERVAL_TICKS) {
                    continue;
                }
            }
            List<TractorBeamVisual> current = compose(live ? source.beamsOf(ship) : List.of(), cursor);
            if (!due(cursor, current, tick)) {
                if (cursor != null && current.isEmpty() && cursor.cuts.isEmpty()) {
                    cursors.remove(ship);
                }
                continue;
            }
            if (!sink.send(ship, current)) {
                continue;
            }
            published++;
            Cursor sent = cursor == null ? cursorOf(ship) : cursor;
            sent.sent = current;
            sent.lastSent = tick;
            sent.eventPending = false;
            sent.cuts.replaceAll((emitter, cut) -> new Cut(cut.visual(), cut.left() - 1));
            sent.cuts.values().removeIf(cut -> cut.left() <= 0);
            if (current.stream().noneMatch(visual -> !visual.phase().ended()) && sent.cuts.isEmpty()) {
                cursors.remove(ship);
            }
        }
        return published;
    }

    /** @return how many ships hold a delivery cursor, for bounded diagnostics and tests */
    public int trackedShips() {
        return cursors.size();
    }

    /** Held beams first, in emitter order, then the ended ones still owed a cut, to the per-ship cap. */
    private static List<TractorBeamVisual> compose(List<TractorBeamVisual> held, Cursor cursor) {
        List<TractorBeamVisual> beams = new ArrayList<>(TractorBeamStyle.MAX_BEAMS_PER_SHIP);
        Set<ComponentKey> emitters = new LinkedHashSet<>();
        for (TractorBeamVisual visual : held) {
            if (beams.size() < TractorBeamStyle.MAX_BEAMS_PER_SHIP) {
                beams.add(visual);
                emitters.add(visual.emitterKey());
            }
        }
        if (cursor != null) {
            for (Cut cut : cursor.cuts.values()) {
                // An emitter that has already latched again shows its new beam; the old one is gone.
                if (beams.size() < TractorBeamStyle.MAX_BEAMS_PER_SHIP
                        && !emitters.contains(cut.visual().emitterKey())) {
                    beams.add(cut.visual());
                }
            }
        }
        return List.copyOf(beams);
    }

    private static boolean due(Cursor cursor, List<TractorBeamVisual> current, long tick) {
        if (cursor == null || cursor.lastSent < 0L) {
            // A ship nobody has been told about is only worth announcing once it shows a beam.
            return !current.isEmpty();
        }
        long since = tick - cursor.lastSent;
        if (since < 0L || cursor.eventPending) {
            return true;
        }
        Change change = change(cursor.sent, current);
        if (change == Change.EVENT) {
            return true;
        }
        if (change == Change.BAND) {
            return since >= TractorBeamCadence.MIN_BAND_INTERVAL_TICKS;
        }
        return since >= TractorBeamCadence.HEARTBEAT_TICKS && !current.isEmpty();
    }

    static Change change(List<TractorBeamVisual> previous, List<TractorBeamVisual> current) {
        if (previous.size() != current.size()) {
            return Change.EVENT;
        }
        Change strongest = Change.NONE;
        for (int index = 0; index < current.size(); index++) {
            TractorBeamVisual before = previous.get(index);
            TractorBeamVisual after = current.get(index);
            if (!before.sameBeam(after) || before.mode() != after.mode() || before.phase() != after.phase()
                    || !before.attachment().equals(after.attachment())) {
                return Change.EVENT;
            }
            if (before.strainBand() != after.strainBand()) {
                strongest = Change.BAND;
            }
        }
        return strongest;
    }

    private Cursor cursorOf(ShipKey ship) {
        return cursors.computeIfAbsent(ship, ignored -> new Cursor());
    }

    /** One ship's delivery state. */
    private static final class Cursor {
        List<TractorBeamVisual> sent = List.of();
        long lastSent = -1L;
        boolean eventPending;
        final Map<ComponentKey, Cut> cuts = new LinkedHashMap<>();
    }

    /** An ended beam still owed {@code left} more publications. */
    private record Cut(TractorBeamVisual visual, int left) {
    }
}
