package dev.voidcraft.domain.station;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.firecontrol.SeatAim;
import dev.voidcraft.domain.weapon.WeaponCommandOrigin;
import dev.voidcraft.domain.weapon.WeaponSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.space.ModelVector;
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
 * Applies {@code voidcraft:weapon.request_barrage} (Issue #716): a Capital flak cannon's Barrage, through
 * {@link WeaponSystem#requestFlakBarrage}, which checks it exactly as one shot and pays for three. It is the
 * single-fire handler's twin: the same mount target, the same payload, the same fire-result observer, so the seat
 * hears the Barrage's result as it would a shot's. Nothing else in the console sends it.
 *
 * <p>Like a phaser array's shot, a Barrage is aimed here, on the server: along the line from the cannon to where
 * the seat's own designation is believed to be, when it holds one, and along the console's boresight when not.
 */
@CalledOn(ThreadRole.GAME)
public final class FlakBarrageHandler implements StationCommandHandler {

    private final ComponentRegistry components;
    private final WeaponSystem weapons;
    private final FireCommandObserver observer;
    private final SeatAim aim;

    /**
     * @param components the registry stage 9 resolves against
     * @param weapons the authoritative weapon system
     * @param observer told the weapon system's own answer to every command, with its detail
     * @param aim where each seat's designation lies
     */
    public FlakBarrageHandler(ComponentRegistry components, WeaponSystem weapons, FireCommandObserver observer,
            SeatAim aim) {
        this.components = Objects.requireNonNull(components, "components");
        this.weapons = Objects.requireNonNull(weapons, "weapons");
        this.observer = Objects.requireNonNull(observer, "observer");
        this.aim = Objects.requireNonNull(aim, "aim");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.WEAPON_REQUEST_BARRAGE;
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
        ModelVector boresight = ((CommandPayload.WeaponFireRequestPayload) command.envelope().payload())
                .aimDirectionModel();
        Optional<ModelVector> directed = components.get(weapon, command.envelope().ship().ship()).value()
                .flatMap(record -> designatedLine(command, record)
                        .map(designated -> weapons.flakAimToward(record, designated, true)));
        if (directed.isEmpty() && aim.requiresSolution(command.session(), command.envelope().ship())) {
            return Optional.of(StationFault.of(StationFaultCode.TARGET_UNAVAILABLE,
                    command.session().ship(), command.session().station()));
        }
        ModelVector line = directed.orElse(boresight);
        WeaponResult<Void> result = weapons.requestFlakBarrage(
                WeaponCommandOrigin.SERVER, command.envelope().ship(), weapon, line,
                StationAttackPrincipal.from(command), command.envelope().sequence(), command.tick());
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

    private Optional<ModelVector> designatedLine(AdmittedCommand command, ComponentRecord cannon) {
        return aim.designated(command.session(), command.envelope().ship(), command.tick())
                .map(target -> target.believedModel().minus(cannon.placement().cell().centreInModel()))
                .filter(line -> line.length() > 0.5);
    }
}
