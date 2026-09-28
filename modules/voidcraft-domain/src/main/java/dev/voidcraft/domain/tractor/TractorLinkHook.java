package dev.voidcraft.domain.tractor;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.Objects;
import java.util.Optional;

/**
 * Told every committed tractor transition, in P8, after the link state it describes is committed
 * (ADR-0072 D10). The alert feed subscribes one; the beam presentation subscribes another (ADR-0073).
 *
 * <p>An event names the target's {@link ShipKey} because it is a server-side value. A subscriber that
 * reaches a client decides what it may disclose: the {@code TRACTOR_HELD} alert on the target never
 * names the source, and the {@code TRACTOR_LOST} alert on the source names only its own emitter.
 */
@FunctionalInterface
public interface TractorLinkHook {

    /**
     * One committed transition.
     *
     * @param event what happened
     */
    void onTractorEvent(Event event);

    /** What a transition was. */
    enum Kind {
        /** A link latched. */
        LATCHED,
        /** A held link changed mode. */
        MODE_CHANGED,
        /** A link ended; {@link Event#code()} says why. */
        ENDED,
        /** An engage was refused before anything latched; {@link Event#code()} says why. */
        REFUSED
    }

    /**
     * One committed tractor transition.
     *
     * @param kind what happened
     * @param link the link id, or zero for a refusal that never latched
     * @param source the ship whose emitter it is
     * @param emitter the emitter
     * @param target the ship held, empty for a refusal with no target
     * @param mode the mode the link was in, or was asked for
     * @param code the end or the refusal, empty for a latch or a mode change
     * @param strainPermille strain at the transition, in permille of the limit
     * @param tick the committing tick
     */
    record Event(
            Kind kind, long link, ShipKey source, ComponentKey emitter, Optional<ShipKey> target, TractorMode mode,
            Optional<TractorFaultCode> code, int strainPermille, TickStamp tick) {
        public Event {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(emitter, "emitter");
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(tick, "tick");
            boolean needsCode = kind == Kind.ENDED || kind == Kind.REFUSED;
            if (needsCode != code.isPresent()) {
                throw new IllegalArgumentException(kind + " events " + (needsCode ? "need" : "carry no") + " code");
            }
        }
    }
}
