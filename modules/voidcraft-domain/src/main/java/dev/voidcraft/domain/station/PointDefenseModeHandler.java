package dev.voidcraft.domain.station;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.pointdefense.PointDefenseCommandOrigin;
import dev.voidcraft.domain.pointdefense.PointDefenseSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.pointdefense.PointDefenseResult;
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
 * Applies {@code voidcraft:pointdefense.set_mode}. The only player-facing command
 * {@link PointDefenseSystem} exposes; it only ever changes a mount's engagement mode and never
 * fires anything itself — engagement is autonomous, decided by {@link PointDefenseSystem#engage}.
 *
 * <p>Mirrors {@link WeaponFireHandler}'s shape: stage 9 resolves the mount against the registry
 * the same way, and stage 10 lets {@link PointDefenseSystem} decide whether the mode change takes.
 */
@CalledOn(ThreadRole.GAME)
public final class PointDefenseModeHandler implements StationCommandHandler {

    private final ComponentRegistry components;
    private final PointDefenseSystem pointDefense;

    /**
     * @param components the registry stage 9 resolves against
     * @param pointDefense the authoritative point-defense system
     */
    public PointDefenseModeHandler(ComponentRegistry components, PointDefenseSystem pointDefense) {
        this.components = Objects.requireNonNull(components, "components");
        this.pointDefense = Objects.requireNonNull(pointDefense, "pointDefense");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.POINT_DEFENSE_SET_MODE;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.PointDefenseModeRequestPayload
                && target instanceof CommandTarget.OnComponent;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        ComponentKey mount = ((CommandTarget.OnComponent) command.envelope().target()).component();
        return components.get(mount, command.session().ship()).isAvailable()
                ? Optional.empty()
                : Optional.of(StationFault.of(
                        StationFaultCode.TARGET_UNAVAILABLE,
                        command.session().ship(),
                        command.session().station()));
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        ComponentKey mount = ((CommandTarget.OnComponent) command.envelope().target()).component();
        PointDefenseMode mode =
                ((CommandPayload.PointDefenseModeRequestPayload) command.envelope().payload()).mode();
        PointDefenseResult<Void> result = pointDefense.setMode(
                PointDefenseCommandOrigin.SERVER, command.envelope().ship(), mount, mode,
                command.tick());
        if (result.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(
                PointDefenseFaultTranslation.translate(result.fault().orElseThrow().code()),
                command.session().ship(),
                command.session().station()));
    }
}
