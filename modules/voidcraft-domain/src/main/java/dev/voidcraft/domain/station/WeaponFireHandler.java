package dev.voidcraft.domain.station;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.weapon.WeaponCommandOrigin;
import dev.voidcraft.domain.weapon.WeaponSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.weapon.WeaponResult;
import java.util.Objects;
import java.util.Optional;

/**
 * Applies {@code voidcraft:weapon.request_fire}. Validates and commits the shot's resource cost
 * synchronously; the actual ray/hit resolution happens later this tick in
 * {@link WeaponSystem#resolveFire}, using the freshest ship frame.
 *
 * <p>Stage 9 resolves the mount against the registry, exactly like {@code PowerPriorityHandler}
 * does for its own {@code OnComponent} target; stage 10 lets {@link WeaponSystem} decide whether
 * that mount can actually fire.
 */
@CalledOn(ThreadRole.GAME)
public final class WeaponFireHandler implements StationCommandHandler {

    private final ComponentRegistry components;
    private final WeaponSystem weapons;
    private final FireCommandObserver observer;

    /**
     * @param components the registry stage 9 resolves against
     * @param weapons the authoritative weapon system
     */
    public WeaponFireHandler(ComponentRegistry components, WeaponSystem weapons) {
        this(components, weapons, FireCommandObserver.NONE);
    }

    /**
     * @param components the registry stage 9 resolves against
     * @param weapons the authoritative weapon system
     * @param observer told the weapon system's own answer to every command, with its detail
     */
    public WeaponFireHandler(ComponentRegistry components, WeaponSystem weapons, FireCommandObserver observer) {
        this.components = Objects.requireNonNull(components, "components");
        this.weapons = Objects.requireNonNull(weapons, "weapons");
        this.observer = Objects.requireNonNull(observer, "observer");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.WEAPON_REQUEST_FIRE;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.WeaponFireRequestPayload
                && target instanceof CommandTarget.OnComponent;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        ComponentKey weapon = ((CommandTarget.OnComponent) command.envelope().target()).component();
        return components.get(weapon, command.session().ship()).isAvailable()
                ? Optional.empty()
                : Optional.of(StationFault.of(
                        StationFaultCode.TARGET_UNAVAILABLE,
                        command.session().ship(),
                        command.session().station()));
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        ComponentKey weapon = ((CommandTarget.OnComponent) command.envelope().target()).component();
        var aim = ((CommandPayload.WeaponFireRequestPayload) command.envelope().payload()).aimDirectionModel();
        WeaponResult<Void> result = weapons.requestFire(
                WeaponCommandOrigin.SERVER, command.envelope().ship(), weapon, aim,
                StationAttackPrincipal.from(command),
                command.envelope().sequence(), command.tick());
        observer.onWeaponFireCommand(command.session().key(), command.envelope().sequence(),
                command.envelope().ship().ship(), weapon, result.fault(), command.tick());
        if (result.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(
                WeaponFaultTranslation.translate(result.fault().orElseThrow().code()),
                command.session().ship(),
                command.session().station()));
    }
}
