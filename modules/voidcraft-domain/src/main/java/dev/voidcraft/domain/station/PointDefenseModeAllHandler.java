package dev.voidcraft.domain.station;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.pointdefense.PointDefenseCommandOrigin;
import dev.voidcraft.domain.pointdefense.PointDefenseSystem;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.pointdefense.PointDefenseExtension;
import dev.voidcraft.model.pointdefense.PointDefenseFault;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.pointdefense.PointDefenseResult;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Objects;
import java.util.Optional;

/**
 * Applies {@code voidcraft:pointdefense.set_mode_all}: every point-defense mount on the commanding
 * ship set to one mode at once, Tactical's "PD AUTO ALL" (Issue #272, ADR-0071).
 *
 * <p>Each mount goes through {@link PointDefenseSystem#setMode} exactly as the one-mount command's
 * does, so a light mount still refuses {@code MANUAL} by name and keeps its mode; the others take the
 * new one. The command applies when at least one mount took it. It is bounded at
 * {@value #MAXIMUM_MOUNTS} mounts a command: a hull with more has the rest set by the next press, which
 * a desired-state command makes harmless.
 */
@CalledOn(ThreadRole.GAME)
public final class PointDefenseModeAllHandler implements StationCommandHandler {

    /** The most mounts one command sets. */
    public static final int MAXIMUM_MOUNTS = 64;

    private final ComponentRegistry components;
    private final PointDefenseSystem pointDefense;

    /**
     * @param components the registry mounts are read from
     * @param pointDefense the authoritative point-defense system
     */
    public PointDefenseModeAllHandler(ComponentRegistry components, PointDefenseSystem pointDefense) {
        this.components = Objects.requireNonNull(components, "components");
        this.pointDefense = Objects.requireNonNull(pointDefense, "pointDefense");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.POINT_DEFENSE_SET_MODE_ALL;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.PointDefenseModeRequestPayload
                && target instanceof CommandTarget.OnShip;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        ShipKey named = ((CommandTarget.OnShip) command.envelope().target()).ship();
        return named.equals(command.session().ship()) && named.equals(command.envelope().ship().ship())
                ? Optional.empty()
                : Optional.of(StationFault.of(StationFaultCode.TARGET_UNAVAILABLE,
                        command.session().ship(), command.session().station()));
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        PointDefenseMode mode =
                ((CommandPayload.PointDefenseModeRequestPayload) command.envelope().payload()).mode();
        int set = 0;
        int considered = 0;
        Optional<PointDefenseFault> first = Optional.empty();
        for (ComponentRecord record
                : components.byCapability(command.envelope().ship().ship(), PointDefenseTypes.CAPABILITY)) {
            if (!(record.extension().orElse(null) instanceof PointDefenseExtension)) {
                continue;
            }
            if (considered++ == MAXIMUM_MOUNTS) {
                break;
            }
            PointDefenseResult<Void> result = pointDefense.setMode(
                    PointDefenseCommandOrigin.SERVER, command.envelope().ship(), record.key(), mode, command.tick());
            if (result.isAvailable()) {
                set++;
            } else if (first.isEmpty()) {
                first = result.fault();
            }
        }
        if (set > 0) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(
                first.map(fault -> PointDefenseFaultTranslation.translate(fault.code()))
                        .orElse(StationFaultCode.TARGET_UNAVAILABLE),
                command.session().ship(),
                command.session().station()));
    }
}
