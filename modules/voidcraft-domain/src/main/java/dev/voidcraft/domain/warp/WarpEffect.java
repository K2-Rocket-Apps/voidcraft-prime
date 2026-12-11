package dev.voidcraft.domain.warp;

import dev.voidcraft.model.warp.Warp;
import java.util.Objects;

/**
 * What the warp state machine asks the runtime to do (ADR-0171 D3). The machine decides; the runtime does, against
 * the engine and the other systems, and tells the machine what happened. Every effect is idempotent in the runtime's
 * hands: a demand is for one tick, and a move is entered once, after its journal record is durable.
 */
public sealed interface WarpEffect {

    /** Demand this many watts for the coils on this tick's power solve. */
    record DemandPower(long watts) implements WarpEffect {
        public DemandPower {
            if (watts < 0) {
                throw new IllegalArgumentException("demand is non-negative");
            }
        }
    }

    /**
     * Spin-up began: neutralise her stick, let her autopilot go, hold her still, take the bubble's roster and write
     * the journal's intent. The field was spent.
     */
    record BeginEngage(long request, long spentWattTicks) implements WarpEffect { }

    /** Spin-up is over: move her, and everything in her roster, into her corridor slot. */
    record MoveToCorridor(long request) implements WarpEffect { }

    /**
     * Place her at a point on her leg's lane: its end (an arrival) or where she reached (a drop-out).
     *
     * @param request the warp
     * @param reachedPermille how far along the leg's lane, from its start system
     * @param arrival whether this is the leg's end
     * @param cause why she left early, {@link Warp.DropCause#NONE} for an arrival
     */
    record MoveToLanePoint(long request, int reachedPermille, boolean arrival, Warp.DropCause cause)
            implements WarpEffect {
        public MoveToLanePoint {
            Objects.requireNonNull(cause, "cause");
            if (reachedPermille < 0 || reachedPermille > 1000) {
                throw new IllegalArgumentException("a lane point is 0 to 1000 permille");
            }
        }
    }

    /** Tell her crew something, by alert, as it happens. */
    record Alert(String text) implements WarpEffect {
        public Alert {
            Objects.requireNonNull(text, "text");
        }
    }

    /**
     * ADR-0171 Amendment 5: raise one of the ship's typed alerts (Issue #161's alert book), so the emergency override
     * reaches the alert strips, the HUD and their sounds as every other alert does, not only the crew's chat line.
     */
    record Alarm(dev.voidcraft.model.alert.ShipAlertKind kind) implements WarpEffect {
        public Alarm {
            Objects.requireNonNull(kind, "kind");
        }
    }
}
