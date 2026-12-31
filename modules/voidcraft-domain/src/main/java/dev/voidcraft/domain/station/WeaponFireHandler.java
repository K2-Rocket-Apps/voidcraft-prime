package dev.voidcraft.domain.station;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.firecontrol.SeatAim;
import dev.voidcraft.domain.weapon.OwnHullInterlock;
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
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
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
 *
 * <p><b>A phaser array is aimed here, on the server</b> (Issue #272, ADR-0071). The payload's aim is
 * the console's boresight; for a phaser array the handler replaces it with the line from the array
 * to where this seat's own designation is believed to be ({@link SeatAim}), when the seat holds one.
 * A target outside the array's arc is refused by the weapon system as out of arc, and every phaser
 * shot is traced against its own hull first. A beam or spinal mount fires along the payload's aim
 * exactly as ADR-0067 left it.
 *
 * <p><b>A flak cannon is aimed here too</b> (Issue #716): toward the seat's designation, turned in to
 * the cannon's arc by {@link WeaponSystem#flakAimToward} rather than refused, as the Barrage handler
 * does; with nothing designated it fires along the payload's line.
 */
@CalledOn(ThreadRole.GAME)
public final class WeaponFireHandler implements StationCommandHandler {

    private final ComponentRegistry components;
    private final WeaponSystem weapons;
    private final FireCommandObserver observer;
    private final Optional<SeatAim> aim;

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
        this(components, weapons, observer, Optional.empty());
    }

    /**
     * The production composition: a phaser array is aimed at the seat's own designation.
     *
     * @param components the registry stage 9 resolves against
     * @param weapons the authoritative weapon system
     * @param observer told the weapon system's own answer to every command, with its detail
     * @param aim where each seat's designation lies
     */
    public WeaponFireHandler(
            ComponentRegistry components, WeaponSystem weapons, FireCommandObserver observer, SeatAim aim) {
        this(components, weapons, observer, Optional.of(Objects.requireNonNull(aim, "aim")));
    }

    private WeaponFireHandler(
            ComponentRegistry components, WeaponSystem weapons, FireCommandObserver observer,
            Optional<SeatAim> aim) {
        this.components = Objects.requireNonNull(components, "components");
        this.weapons = Objects.requireNonNull(weapons, "weapons");
        this.observer = Objects.requireNonNull(observer, "observer");
        this.aim = aim;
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
        ModelVector requested = ((CommandPayload.WeaponFireRequestPayload) command.envelope().payload())
                .aimDirectionModel();
        Optional<ComponentRecord> record = components.get(weapon, command.envelope().ship().ship()).value();
        boolean phaser = record.flatMap(ComponentRecord::extension)
                .filter(WeaponExtension.class::isInstance)
                .map(extension -> ((WeaponExtension) extension).kind() == WeaponKind.PHASER_ARRAY)
                .orElse(false);
        boolean flak = record.flatMap(ComponentRecord::extension)
                .filter(WeaponExtension.class::isInstance)
                .map(extension -> ((WeaponExtension) extension).kind() == WeaponKind.FLAK)
                .orElse(false);
        Optional<ModelVector> directed = phaser || flak ? phaserAim(command, record.orElseThrow()) : Optional.empty();
        if ((phaser || flak) && directed.isEmpty() && aim.isPresent()
                && aim.get().requiresSolution(command.session(), command.envelope().ship())) {
            return Optional.of(StationFault.of(StationFaultCode.TARGET_UNAVAILABLE,
                    command.session().ship(), command.session().station()));
        }
        ModelVector aimDirection;
        if (phaser) {
            aimDirection = directed.orElse(requested);
        } else if (flak) {
            // Issue #716: a flak shot goes toward the seat's designation, turned in to the cannon's arc, exactly
            // as a Barrage does; the payload's line (the cannon's facing, from a console) only when none.
            ComponentRecord cannon = record.orElseThrow();
            aimDirection = directed
                    .map(line -> weapons.flakAimToward(cannon, line, false))
                    .orElse(requested);
        } else {
            aimDirection = requested;
        }
        WeaponResult<Void> result = weapons.requestFire(
                WeaponCommandOrigin.SERVER, command.envelope().ship(), weapon, aimDirection,
                StationAttackPrincipal.from(command),
                command.envelope().sequence(), command.tick(),
                phaser ? OwnHullInterlock.ENFORCED : OwnHullInterlock.OFF);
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

    /**
     * The line from a phaser array to where this seat believes its designation is. Empty when the
     * seat has designated nothing it can still solve for, or the target sits in the array's own
     * cell, and the array then fires along the console's boresight instead: blind fire, still
     * interlocked.
     */
    private Optional<ModelVector> phaserAim(AdmittedCommand command, ComponentRecord array) {
        return aim.flatMap(seat -> seat.designated(command.session(), command.envelope().ship(), command.tick()))
                .map(target -> target.believedModel().minus(array.placement().cell().centreInModel()))
                .filter(line -> line.length() > 0.5);
    }
}
