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
            long lastFaultTick) {
        public Emitter {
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
    }

    /**
     * One latched link, as the source's emitter holds it.
     *
     * @param id the link id
     * @param target the ship held
     * @param attachmentCell the latched cell, in the target's model space
     * @param mode hold, pull or push
     * @param holdLength the commanded length, metres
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
            Optional<TractorFaultCode> grace) {
        public Link {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(attachmentCell, "attachmentCell");
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(force, "force");
            Objects.requireNonNull(torque, "torque");
            Objects.requireNonNull(onSource, "onSource");
            Objects.requireNonNull(onTarget, "onTarget");
            Objects.requireNonNull(grace, "grace");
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
}
