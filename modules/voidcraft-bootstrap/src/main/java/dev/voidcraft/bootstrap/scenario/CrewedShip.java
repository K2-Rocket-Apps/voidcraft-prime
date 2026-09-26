package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import java.util.Objects;
import java.util.Optional;

/**
 * One ship in a fight and the scripted crew who fight it.
 *
 * <p>Mutable, and owned by one run: the seats are filled when the crew board, and the mounts are
 * found from what discovery authored, never registered by the scenario.
 */
public final class CrewedShip {

    private final String name;
    CrewSeat pilot;
    CrewSeat gunner;
    CrewSeat engineer;
    CrewSeat damageControl;

    /** The target's bank and hull before an unfollowed salvo, for reporting when its rounds land. */
    CombatSteps.Impact impactBefore;

    /** The actuators the last subsystem consequence left without power, for proving them fed again. */
    final java.util.Set<ComponentKey> starved = new java.util.LinkedHashSet<>();

    /** @param name the ship's scenario name */
    public CrewedShip(String name) {
        this.name = Objects.requireNonNull(name, "name");
    }

    /** @return the ship's scenario name */
    public String name() {
        return name;
    }

    /**
     * @param ctx the run's context
     * @return the ship
     */
    public ScenarioShip ship(ScenarioContext ctx) {
        return ctx.ship(name);
    }

    /**
     * @param ctx the context
     * @return the ship's discovered weapon mount
     */
    public Optional<ComponentKey> weapon(ScenarioContext ctx) {
        return first(ctx, WeaponTypes.SPINAL_MOUNT).or(() -> first(ctx, WeaponTypes.BEAM_MOUNT));
    }

    /**
     * @param ctx the context
     * @return the ship's discovered launcher
     */
    public Optional<ComponentKey> launcher(ScenarioContext ctx) {
        return first(ctx, LauncherTypes.LAUNCHER_MOUNT);
    }

    /**
     * @param ctx the context
     * @return the ship's discovered survey array
     */
    public Optional<ComponentKey> array(ScenarioContext ctx) {
        return first(ctx, SensorTypes.SURVEY_ARRAY);
    }

    private Optional<ComponentKey> first(ScenarioContext ctx, dev.voidcraft.model.component.ComponentTypeId type) {
        return new ScenarioReadouts(ctx.systems()).components(ship(ctx).key(), type).stream()
                .map(ComponentRecord::key)
                .min(java.util.Comparator.comparingLong(ComponentKey::value));
    }

    /** @return the Helm seat */
    public CrewSeat pilot() {
        return require(pilot, "pilot");
    }

    /** @return the Tactical seat */
    public CrewSeat gunner() {
        return require(gunner, "gunner");
    }

    /** @return the Engineering seat */
    public CrewSeat engineer() {
        return require(engineer, "engineer");
    }

    /** @return the Damage Control seat */
    public CrewSeat damageControl() {
        return require(damageControl, "damage controller");
    }

    private CrewSeat require(CrewSeat seat, String role) {
        if (seat == null) {
            throw new ScenarioException(name + " has no " + role + " seated");
        }
        return seat;
    }

    @Override
    public String toString() {
        return name;
    }
}
