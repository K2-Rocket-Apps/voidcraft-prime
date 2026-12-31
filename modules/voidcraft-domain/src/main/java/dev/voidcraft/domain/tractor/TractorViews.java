package dev.voidcraft.domain.tractor;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.Objects;
import java.util.Optional;

/**
 * Read-only snapshots of tractor state for diagnostics (ADR-0072 D10). They name the target's
 * {@link ShipKey}, so they live in the domain and reach an operator only through the permissioned,
 * rate-limited, audited {@code PermissionedTractorInspector}; nothing here is a wire type.
 */
public final class TractorViews {

    private TractorViews() {
    }

    /**
     * One emitter aboard a ship.
     *
     * @param emitter the component
     * @param cell its cell, ship-local
     * @param forward its beam axis, ship-local
     * @param state its operating state
     * @param healthPermille its health
     * @param grade its class
     * @param strengthPermille the crew's strength setting
     * @param heat its live heat
     * @param tripped whether it is tripped
     * @param alarm its heat alarm
     * @param pendingMode an engage waiting for P7, if any
     * @param pendingAim that engage's aim
     * @param demandWatts what it declared this tick
     * @param servedWatts what the last allocation served it
     * @param link its link, if latched
     * @param lastFault the last refusal or end, if any
     * @param lastFaultTick when that was, or zero
     * @param towLengthSetting the crew's tow length setting in metres, zero when none is set (ADR-0081 D2)
     * @param phase where its cycle stands (tractor v2): COLD when it has nothing to do
     * @param armed whether the crew armed it or set Stay armed, so it waits READY
     */
    public record Emitter(
            ComponentKey emitter,
            BlockCell cell,
            ModelVector forward,
            ComponentOperatingState state,
            int healthPermille,
            String grade,
            int strengthPermille,
            double heat,
            boolean tripped,
            ThermalAlarmLevel alarm,
            Optional<TractorMode> pendingMode,
            Optional<TractorAim> pendingAim,
            int demandWatts,
            int servedWatts,
            Optional<Link> link,
            Optional<TractorFaultCode> lastFault,
            long lastFaultTick,
            double towLengthSetting,
            TractorEmitterPhase phase,
            boolean armed) {
        public Emitter {
            Objects.requireNonNull(phase, "phase");
            Objects.requireNonNull(emitter, "emitter");
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(forward, "forward");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(grade, "grade");
            Objects.requireNonNull(alarm, "alarm");
            Objects.requireNonNull(pendingMode, "pendingMode");
            Objects.requireNonNull(pendingAim, "pendingAim");
            Objects.requireNonNull(link, "link");
            Objects.requireNonNull(lastFault, "lastFault");
        }

        /**
         * An emitter view with no tow length set, as every view was before ADR-0081.
         *
         * @param emitter the component
         * @param cell its cell
         * @param forward its beam axis
         * @param state its operating state
         * @param healthPermille its health
         * @param grade its class
         * @param strengthPermille the strength setting
         * @param heat its heat
         * @param tripped whether it is tripped
         * @param alarm its heat alarm
         * @param pendingMode a pending engage's mode
         * @param pendingAim a pending engage's aim
         * @param demandWatts its demand
         * @param servedWatts what it was served
         * @param link its link
         * @param lastFault its last fault
         * @param lastFaultTick when
         */
        public Emitter(ComponentKey emitter, BlockCell cell, ModelVector forward, ComponentOperatingState state,
                int healthPermille, String grade, int strengthPermille, double heat, boolean tripped,
                ThermalAlarmLevel alarm, Optional<TractorMode> pendingMode, Optional<TractorAim> pendingAim,
                int demandWatts, int servedWatts, Optional<Link> link, Optional<TractorFaultCode> lastFault,
                long lastFaultTick) {
            this(emitter, cell, forward, state, healthPermille, grade, strengthPermille, heat, tripped, alarm,
                    pendingMode, pendingAim, demandWatts, servedWatts, link, lastFault, lastFaultTick, 0.0,
                    link.isPresent() ? TractorEmitterPhase.HOLDING : TractorEmitterPhase.COLD, false);
        }
    }

    /**
     * One latched link, as the source's emitter holds it.
     *
     * @param id the link id
     * @param target the ship held
     * @param attachmentCell the latched cell, in the target's model space
     * @param mode hold, pull, push, tow or dock
     * @param holdLength the commanded length, metres: a hold's rest distance, a reel's current length, a
     *     tow's tether length
     * @param beamLength the length last solved, metres
     * @param strain the accumulated strain
     * @param strainLimit the strain that breaks it
     * @param forceCap the cap last solved, newtons
     * @param force the force last put on the target, world axes
     * @param torque the damping torque last put on the target, world axes
     * @param onSource the wrench last written for the source
     * @param onTarget the wrench last written for the target
     * @param ticksSolved how many ticks it has been solved
     * @param grace a line fault inside its grace, if any
     * @param lengthSetting the length a tow is reeling its tether to, when the crew set one (ADR-0081 D2)
     * @param dock where a DOCK link is leading its craft, and how far it has come (ADR-0081 D3)
     */
    public record Link(
            long id,
            ShipKey target,
            BlockCell attachmentCell,
            TractorMode mode,
            double holdLength,
            double beamLength,
            double strain,
            double strainLimit,
            double forceCap,
            WorldVector force,
            WorldVector torque,
            Wrench onSource,
            Wrench onTarget,
            long ticksSolved,
            Optional<TractorFaultCode> grace,
            Optional<Double> lengthSetting,
            Optional<Dock> dock) {
        public Link {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(attachmentCell, "attachmentCell");
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(force, "force");
            Objects.requireNonNull(torque, "torque");
            Objects.requireNonNull(onSource, "onSource");
            Objects.requireNonNull(onTarget, "onTarget");
            Objects.requireNonNull(grace, "grace");
            Objects.requireNonNull(lengthSetting, "lengthSetting");
            Objects.requireNonNull(dock, "dock");
        }

        /**
         * A link view with no tow setting and no dock, as every link was before ADR-0081.
         *
         * @param id the link id
         * @param target the ship held
         * @param attachmentCell the latched cell
         * @param mode its mode
         * @param holdLength the commanded length
         * @param beamLength the beam's length
         * @param strain its strain
         * @param strainLimit the strain that breaks it
         * @param forceCap its cap
         * @param force its force on the target
         * @param torque its torque on the target
         * @param onSource the source's wrench
         * @param onTarget the target's wrench
         * @param ticksSolved ticks solved
         * @param grace a line fault inside its grace
         */
        public Link(long id, ShipKey target, BlockCell attachmentCell, TractorMode mode, double holdLength,
                double beamLength, double strain, double strainLimit, double forceCap, WorldVector force,
                WorldVector torque, Wrench onSource, Wrench onTarget, long ticksSolved,
                Optional<TractorFaultCode> grace) {
            this(id, target, attachmentCell, mode, holdLength, beamLength, strain, strainLimit, forceCap, force, torque,
                    onSource, onTarget, ticksSolved, grace, Optional.empty(), Optional.empty());
        }
    }

    /**
     * A DOCK link's progress (ADR-0081 D3).
     *
     * @param name the dock point's name, such as a bay's
     * @param distanceMetres how far the craft's reference point stands from the dock point
     * @param attitudeErrorDegrees how far her attitude lies from the dock's
     * @param relativeSpeedMetresPerSecond how fast her reference point moves relative to the carrier there
     * @param restAtDock whether the beam's rest point has reached the dock point
     * @param docked whether she is docked: the rest point there, and she within the docked tolerances
     */
    public record Dock(String name, double distanceMetres, double attitudeErrorDegrees,
            double relativeSpeedMetresPerSecond, boolean restAtDock, boolean docked) {
        public Dock {
            Objects.requireNonNull(name, "name");
        }
    }

    /**
     * One link holding a ship, as the target sees it: never which ship or emitter holds it.
     *
     * @param mode what the link is doing
     * @param strainFraction strain over its limit
     */
    public record Held(TractorMode mode, double strainFraction) {
        public Held {
            Objects.requireNonNull(mode, "mode");
        }
    }

    /**
     * One ship of a crew's auto catch list.
     *
     * @param target the listed ship
     * @param mode the mode she is caught in
     * @param state where the catch stands
     * @param lastRefusal why the last try was refused, if it was
     */
    public record Catch(ShipKey target, TractorMode mode, dev.voidcraft.model.tractor.TractorCatchState state,
            Optional<TractorFaultCode> lastRefusal) {
        public Catch {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(lastRefusal, "lastRefusal");
        }
    }

    /**
     * One of a ship's groups as the Operations page's group row needs it (tractor v2, plan 6.2).
     *
     * @param id its number aboard, the number its emitters' cycles carry
     * @param target the hull it holds or is about to
     * @param mode what it does with her
     * @param forceNewtons what its latched beams can pull, their caps once the latch ramp is over; 0 with none
     * @param needNewtons what holding her took on the last solve
     * @param syncTicks ticks until called beams fire together; 0 when no sync is open
     */
    public record Group(int id, ShipKey target, TractorMode mode, double forceNewtons, double needNewtons,
            int syncTicks) {
        public Group {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(mode, "mode");
            if (syncTicks < 0) {
                throw new IllegalArgumentException("syncTicks must be non-negative, got " + syncTicks);
            }
        }
    }
}
