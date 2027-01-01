package dev.voidcraft.replication.tractor;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorWire;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * When each ship's emitter states go on the wire (tractor v2): on any change but the elapsed count, every
 * {@link TractorWire#EMITTER_REFRESH_TICKS} while any emitter is not cold, and once more when a ship stops being
 * tracked, so a client that drew an emitter open sees it fold. Mirrors {@link TractorBeamCoordinator}: it decides
 * <b>when</b>; the system decides <b>what</b>, and the sink where.
 *
 * <p>Work is bounded by the ships the tractor system tracks and those a console watches, plus those it stopped
 * tracking this tick.
 */
public final class TractorEmitterPublisher {

    /** What a ship's emitters are now. */
    @FunctionalInterface
    public interface Source {
        /**
         * @param ship the ship
         * @return every emitter's sample
         */
        List<TractorEmitterSample> samples(ShipKey ship);
    }

    /** Where a due set goes. */
    @FunctionalInterface
    public interface Sink {
        /**
         * @param ship the ship
         * @param samples its set
         * @return whether it was sent; a set not sent is tried again next tick
         */
        boolean send(ShipKey ship, List<TractorEmitterSample> samples);
    }

    private final Map<ShipKey, Last> last = new LinkedHashMap<>();

    /**
     * Publishes one tick.
     *
     * @param tracked the ships the tractor system tracks now
     * @param tick now
     * @param source what each ship's emitters are
     * @param sink where a due set goes
     * @return how many ships were sent
     */
    public int publish(Collection<ShipKey> tracked, long tick, Source source, Sink sink) {
        return publish(tracked, Set.of(), tick, source, sink);
    }

    /**
     * Publishes one tick, refreshing the ships a console watches too (the owner's Aeternum bug, 1 January 2027): a
     * client forgets a ship's emitters {@link TractorWire#EMITTER_STALE_TICKS} after her last set, so a ship whose
     * emitters are all cold and unchanged, refreshed by nothing else, left her Operations console with no emitter to
     * draw a cone for. A watched ship is sent when first watched and every {@link TractorWire#EMITTER_REFRESH_TICKS}.
     *
     * @param tracked the ships the tractor system tracks now
     * @param watched the ships an Operations seat is open on now
     * @param tick now
     * @param source what each ship's emitters are
     * @param sink where a due set goes
     * @return how many ships were sent
     */
    public int publish(Collection<ShipKey> tracked, Collection<ShipKey> watched, long tick, Source source,
            Sink sink) {
        Objects.requireNonNull(tracked, "tracked");
        Objects.requireNonNull(watched, "watched");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(sink, "sink");
        Set<ShipKey> due = new LinkedHashSet<>(tracked);
        due.addAll(watched);
        due.addAll(last.keySet());
        int sent = 0;
        for (ShipKey ship : due) {
            boolean seen = watched.contains(ship);
            boolean stillTracked = seen || tracked.contains(ship);
            List<TractorEmitterSample> now = List.copyOf(source.samples(ship));
            Last previous = last.get(ship);
            boolean changed = previous == null || differs(previous.samples, now);
            boolean refresh = previous != null && (seen || !allCold(now))
                    && tick - previous.sentAt >= TractorWire.EMITTER_REFRESH_TICKS;
            if (!stillTracked) {
                if (previous != null && (changed || !allCold(previous.samples)) && sink.send(ship, now)) {
                    sent++;
                }
                last.remove(ship);
                continue;
            }
            if ((changed || refresh) && sink.send(ship, now)) {
                last.put(ship, new Last(now, tick));
                sent++;
            }
        }
        return sent;
    }

    /** @return how many ships were last sent and are still remembered */
    public int trackedShips() {
        return last.size();
    }

    private static boolean differs(List<TractorEmitterSample> before, List<TractorEmitterSample> now) {
        if (before.size() != now.size()) {
            return true;
        }
        for (int index = 0; index < now.size(); index++) {
            if (now.get(index).differsFrom(before.get(index))) {
                return true;
            }
        }
        return false;
    }

    private static boolean allCold(List<TractorEmitterSample> samples) {
        for (TractorEmitterSample sample : samples) {
            if (sample.phase() != TractorEmitterPhase.COLD && sample.phase() != TractorEmitterPhase.OFFLINE) {
                return false;
            }
        }
        return true;
    }

    private record Last(List<TractorEmitterSample> samples, long sentAt) {
    }
}
