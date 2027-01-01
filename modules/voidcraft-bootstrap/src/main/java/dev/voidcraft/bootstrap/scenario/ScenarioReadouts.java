package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.model.alert.ShipAlert;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldHitResult;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;

/**
 * Committed authoritative state, read the way a scenario's conditions need it.
 *
 * <p>Every answer comes from a production registry, allocation, bank, ledger or projectile registry,
 * never from something the scenario recorded itself. A script waits on these; it does not decide
 * them. A reader that cannot answer — a ship that is not active, a component that is gone — answers
 * the empty or zero value rather than throwing, so a condition simply stays false.
 */
public final class ScenarioReadouts {

    private final ScenarioSystems systems;

    public ScenarioReadouts(ScenarioSystems systems) {
        this.systems = Objects.requireNonNull(systems, "systems");
    }

    // ------------------------------------------------------------------ components

    /**
     * Every live component of a type on a ship.
     *
     * @param ship the ship
     * @param type the type
     * @return the records, destroyed ones excluded
     */
    public List<ComponentRecord> components(ShipKey ship, ComponentTypeId type) {
        return systems.registry().recordsOf(ship).stream()
                .filter(record -> record.typeId().equals(type))
                .filter(record -> record.operatingState() != ComponentOperatingState.DESTROYED)
                .toList();
    }

    /**
     * The live component of a type at a ship-local cell.
     *
     * @param ship the ship
     * @param type the type
     * @param cell the cell
     * @return the record
     */
    public Optional<ComponentRecord> componentAt(ShipKey ship, ComponentTypeId type, BlockCell cell) {
        return components(ship, type).stream().filter(record -> record.placement().cell().equals(cell)).findFirst();
    }

    /**
     * One component's current record.
     *
     * @param ship the ship
     * @param key the component
     * @return the record, empty when it is gone
     */
    public Optional<ComponentRecord> component(ShipKey ship, ComponentKey key) {
        var found = systems.registry().get(key, ship);
        return found.isAvailable() ? Optional.of(found.orElseThrow()) : Optional.empty();
    }

    /**
     * Whether a component exists and is not destroyed.
     *
     * @param ship the ship
     * @param key the component
     * @return true while it can work
     */
    public boolean alive(ShipKey ship, ComponentKey key) {
        return component(ship, key).map(record -> record.operatingState() != ComponentOperatingState.DESTROYED)
                .orElse(false);
    }

    // ------------------------------------------------------------------ power

    /**
     * Whether a ship still resolves to an active incarnation and its last allocation can be read:
     * the precondition for calling anything aboard it "served nothing". A ship deleted from under
     * the scenario has no allocation, and that is not the same as a ship whose plant is gone.
     *
     * @param ship the ship
     * @return true when the ship is active and has a committed allocation
     */
    public boolean allocationReadable(ShipKey ship) {
        return systems.directory().resolve(ship).isAvailable() && systems.allocation().last(ship).isPresent();
    }

    /**
     * Watts the committed allocation served one component.
     *
     * @param ship the ship
     * @param component the component
     * @return watts, zero when it was served nothing
     */
    public int served(ShipKey ship, ComponentKey component) {
        return systems.allocation().last(ship)
                .map(view -> view.attached().get(component))
                .map(PowerConsumerShare::served)
                .orElse(0);
    }

    /**
     * What the committed allocation did for one load this tick: its demand, what it was served,
     * and why it was short. A load that demanded nothing this tick is not in the allocation.
     *
     * @param ship the ship
     * @param component the load
     * @return its share, or empty when it demanded nothing
     */
    public Optional<PowerConsumerShare> share(ShipKey ship, ComponentKey component) {
        return systems.allocation().last(ship).map(view -> view.attached().get(component));
    }

    /**
     * Generation available to the network a component sits on.
     *
     * @param ship the ship
     * @param component the component
     * @return watts, zero when its network has none
     */
    public int generationServing(ShipKey ship, ComponentKey component) {
        return systems.allocation().last(ship)
                .flatMap(view -> systems.power().published(ship)
                        .map(published -> published.networkOf().get(PowerNodeId.ofComponent(component)))
                        .flatMap(network -> Optional.ofNullable(network).map(view.flows()::get)))
                .map(flow -> flow.generation())
                .orElse(0);
    }

    /**
     * Every reactor's committed status.
     *
     * @param ship the ship
     * @return by reactor component
     */
    public Map<PowerNodeId, ReactorStatus> reactors(ShipKey ship) {
        return systems.reactors().last(ship).map(view -> view.reactors()).orElse(Map.of());
    }

    /**
     * The live generators on a ship.
     *
     * @param ship the ship
     * @return their records
     */
    public List<ComponentRecord> generators(ShipKey ship) {
        return components(ship, PowerTypes.GENERATOR);
    }

    // ------------------------------------------------------------------ propulsion

    /**
     * Why the allocator left actuators out of this tick's solution.
     *
     * @param ship the ship
     * @return by actuator, empty when nothing is excluded or nothing was solved
     */
    public Map<ComponentKey, ActuatorExclusionReason> exclusions(ShipKey ship) {
        return systems.propulsion().solutionOf(ship).map(solution -> solution.feasibility().exclusions())
                .orElse(Map.of());
    }

    /**
     * The actuators excluded for want of power.
     *
     * @param ship the ship
     * @return their keys
     */
    public Set<ComponentKey> starved(ShipKey ship) {
        return exclusions(ship).entrySet().stream()
                .filter(entry -> entry.getValue() == ActuatorExclusionReason.POWER_STARVED)
                .map(Map.Entry::getKey)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    // ------------------------------------------------------------------ motion

    /**
     * Where a ship's frame anchor is.
     *
     * @param ship the ship
     * @return the world point
     */
    public Optional<ShipFrame> frame(ScenarioShip ship) {
        return ship.handle(systems.directory()).flatMap(handle -> {
            var framed = systems.state().frameOf(handle);
            return framed.isAvailable() ? Optional.of(framed.orElseThrow()) : Optional.empty();
        });
    }

    /**
     * A ship's linear speed.
     *
     * @param ship the ship
     * @return metres per second, zero when unreadable
     */
    public double speed(ScenarioShip ship) {
        return ship.handle(systems.directory()).map(handle -> {
            var kinematics = systems.state().kinematicsOf(handle);
            if (!kinematics.isAvailable()) {
                return 0.0;
            }
            WorldVector v = kinematics.orElseThrow().linearVelocityMetresPerSecond();
            return Math.sqrt(v.x() * v.x() + v.y() * v.y() + v.z() * v.z());
        }).orElse(0.0);
    }

    /**
     * What {@link RestWatch} reads of a ship: its speed, its spin and where its frame anchor is, all at once.
     *
     * @param ship the ship
     * @return the reading, or empty when the engine cannot be asked about the ship (unlike {@link #speed}, which
     *         answers zero then)
     */
    Optional<RestWatch.Reading> restReading(ScenarioShip ship) {
        return ship.handle(systems.directory()).flatMap(handle -> {
            var kinematics = systems.state().kinematicsOf(handle);
            var framed = systems.state().frameOf(handle);
            if (!kinematics.isAvailable() || !framed.isAvailable()) {
                return Optional.empty();
            }
            WorldVector v = kinematics.orElseThrow().linearVelocityMetresPerSecond();
            WorldVector w = kinematics.orElseThrow().angularVelocityRadiansPerSecond();
            var at = framed.orElseThrow().worldAnchor();
            return Optional.of(new RestWatch.Reading(Math.sqrt(v.x() * v.x() + v.y() * v.y() + v.z() * v.z()),
                    Math.sqrt(w.x() * w.x() + w.y() * w.y() + w.z() * w.z()), at.x(), at.y(), at.z()));
        });
    }

    /**
     * How far a ship stands from level, from the frame the Ship API reports for her.
     *
     * @param ship the ship
     * @return her pitch and roll, or empty when the engine cannot be asked about her
     */
    Optional<RestPose> restPose(ScenarioShip ship) {
        return ship.handle(systems.directory()).flatMap(handle -> {
            var framed = systems.state().frameOf(handle);
            return framed.isAvailable() ? Optional.of(RestPose.of(framed.orElseThrow())) : Optional.empty();
        });
    }

    /**
     * A ship's angular speed.
     *
     * @param ship the ship
     * @return radians per second, zero when unreadable
     */
    public double spin(ScenarioShip ship) {
        return ship.handle(systems.directory()).map(handle -> {
            var kinematics = systems.state().kinematicsOf(handle);
            if (!kinematics.isAvailable()) {
                return 0.0;
            }
            WorldVector w = kinematics.orElseThrow().angularVelocityRadiansPerSecond();
            return Math.sqrt(w.x() * w.x() + w.y() * w.y() + w.z() * w.z());
        }).orElse(0.0);
    }

    /**
     * How fast a ship turns about the world's up, from the engine's own angular velocity: what a pilot flying a turn
     * by her frames alone would read only a few ticks late.
     *
     * @param ship the ship
     * @return degrees a second, positive for a turn about up (to port, as Yaw Left turns her); empty when unreadable
     */
    public OptionalDouble yawRate(ScenarioShip ship) {
        return ship.handle(systems.directory()).map(handle -> {
            var kinematics = systems.state().kinematicsOf(handle);
            return kinematics.isAvailable()
                    ? OptionalDouble.of(Math.toDegrees(kinematics.orElseThrow().angularVelocityRadiansPerSecond().y()))
                    : OptionalDouble.empty();
        }).orElse(OptionalDouble.empty());
    }

    /**
     * A ship-local cell's centre, in the world, through the ship's current frame.
     *
     * @param ship the ship
     * @param cell the ship-local cell
     * @return the world point
     */
    public Optional<WorldPoint> world(ScenarioShip ship, BlockCell cell) {
        return frame(ship).map(frame -> frame.toWorld(cell.centreInModel()));
    }

    // ------------------------------------------------------------------ sensors and locks

    /**
     * What a seat knows about another ship.
     *
     * @param seat the observer's seat
     * @param target the ship
     * @return the contact, empty when the seat has never seen it or has forgotten it
     */
    public Optional<ContactRecord> contact(CrewSeat seat, ShipKey target) {
        return systems.knowledge().knowledgeOf(observer(seat)).flatMap(held -> held.of(target));
    }

    /**
     * Whether a seat currently plots another ship.
     *
     * @param seat the seat
     * @param target the ship
     * @return true while the contact carries a plotted position
     */
    public boolean plots(CrewSeat seat, ShipKey target) {
        return contact(seat, target).map(held -> held.state().plotted()).orElse(false);
    }

    /**
     * Where a seat's lock on a ship stands.
     *
     * @param seat the seat
     * @param target the ship
     * @return the lock state, {@link LockState#UNLOCKED} when there is none
     */
    public LockState lock(CrewSeat seat, ShipKey target) {
        return systems.locks().of(observer(seat), target)
                .map(LockRecord::cycle).map(cycle -> cycle.state()).orElse(LockState.UNLOCKED);
    }

    /**
     * The solution a seat's lock on a ship guides by: where its sensors believe she is, which a guided round steers at.
     *
     * @param seat the seat
     * @param target the ship locked
     * @return the solution, empty while the seat holds no lock with one
     */
    public Optional<dev.voidcraft.domain.targeting.TargetSolution> lockSolution(CrewSeat seat, ShipKey target) {
        return systems.locks().of(observer(seat), target).flatMap(LockRecord::solution);
    }

    /**
     * The ship a seat has designated, as the Launch key reads it.
     *
     * @param seat the seat
     * @return the ship
     */
    public Optional<ShipKey> designated(CrewSeat seat) {
        return systems.bridge().designatedTarget(seat.session(), seat.ship(), seat.role());
    }

    private static ObserverId observer(CrewSeat seat) {
        return new ObserverId(seat.session().session());
    }

    // ------------------------------------------------------------------ weapons

    /**
     * Whether a weapon mount is charged, cool and off cooldown.
     *
     * @param ship the ship
     * @param mount the mount
     * @return true when a Fire press would find it ready
     */
    public boolean weaponReady(ShipKey ship, ComponentKey mount) {
        return component(ship, mount)
                .filter(record -> record.operatingState() != ComponentOperatingState.DESTROYED)
                .filter(record -> record.extension().filter(WeaponExtension.class::isInstance).isPresent())
                .map(record -> {
                    WeaponExtension weapon = (WeaponExtension) record.extension().orElseThrow();
                    return weapon.state().capacitorCharge()
                                    >= WeaponTuning.forKind(weapon.kind(), record.grade()).shotEnergyCost()
                            && weapon.state().cooldownRemainingTicks() == 0
                            && weapon.state().alarmLevel() == ThermalAlarmLevel.NOMINAL;
                })
                .orElse(false);
    }

    /**
     * Whether a mount is still cooling down or over temperature, so a Fire press now would be
     * refused for that rather than for an empty capacitor.
     *
     * @param ship the ship
     * @param mount the mount
     * @return true while it cannot be asked yet
     */
    public boolean weaponCooling(ShipKey ship, ComponentKey mount) {
        return component(ship, mount)
                .flatMap(record -> record.extension())
                .filter(WeaponExtension.class::isInstance)
                .map(WeaponExtension.class::cast)
                .map(weapon -> weapon.state().cooldownRemainingTicks() > 0
                        || weapon.state().alarmLevel() != ThermalAlarmLevel.NOMINAL)
                .orElse(false);
    }

    /**
     * A weapon mount's state, for diagnoses.
     *
     * @param ship the ship
     * @param mount the mount
     * @return one line
     */
    public String weaponState(ShipKey ship, ComponentKey mount) {
        return component(ship, mount).flatMap(record -> record.extension())
                .filter(WeaponExtension.class::isInstance).map(WeaponExtension.class::cast)
                .map(weapon -> weapon.state() + " served=" + served(ship, mount) + "W")
                .orElse("mount gone");
    }

    /**
     * Whether a launcher is off cooldown, served its launch power (Issue #239) and not destroyed.
     *
     * @param ship the ship
     * @param launcher the launcher
     * @return true when a Launch press would find the tube ready
     */
    public boolean launcherReady(ShipKey ship, ComponentKey launcher) {
        return component(ship, launcher)
                .filter(record -> record.operatingState() != ComponentOperatingState.DESTROYED)
                .flatMap(record -> record.extension())
                .filter(LauncherExtension.class::isInstance)
                .map(LauncherExtension.class::cast)
                .map(tube -> tube.state().cooldownRemainingTicks() == 0 && tube.state().powered())
                .orElse(false);
    }

    /**
     * Rounds loaded across a ship's magazines.
     *
     * @param ship the ship
     * @return rounds
     */
    public int roundsLoaded(ShipKey ship) {
        return systems.registry().recordsOf(ship).stream()
                .filter(record -> record.operatingState() != ComponentOperatingState.DESTROYED)
                .flatMap(record -> record.extension().stream())
                .filter(MagazineExtension.class::isInstance)
                .map(MagazineExtension.class::cast)
                .mapToInt(magazine -> magazine.state().roundsLoaded())
                .sum();
    }

    /**
     * Rounds a ship has in flight.
     *
     * @param ship the ship
     * @return the rounds
     */
    public List<ProjectileState> rounds(ShipKey ship) {
        return systems.projectiles().ownedByShip(ship);
    }

    // ------------------------------------------------------------------ shields and alerts

    /**
     * A ship's shield bank.
     *
     * @param ship the ship
     * @return the snapshot
     */
    public Optional<ShieldBankSnapshot> shields(ShipKey ship) {
        var read = systems.shields().snapshot(ship);
        return read.isAvailable() ? Optional.of(read.orElseThrow()) : Optional.empty();
    }

    /**
     * One shield region's state.
     *
     * @param ship the ship
     * @param region the region
     * @return the state
     */
    public Optional<ShieldRegionState> region(ShipKey ship, ShieldRegion region) {
        return shields(ship).map(bank -> bank.region(region));
    }

    /**
     * The last shield hit a ship's bank committed.
     *
     * @param ship the ship
     * @return the hit
     */
    public Optional<ShieldHitResult> lastShieldHit(ShipKey ship) {
        return systems.shields().lastHit(ship);
    }

    /**
     * Committed damage against a ship the run watches.
     *
     * @param ship the ship
     * @return its tally, zero when it is not watched
     */
    public ScenarioDamageLedger.Tally damage(ShipKey ship) {
        return systems.damage().tally(ship).orElse(ScenarioDamageLedger.Tally.NONE);
    }

    /**
     * Every face of a ship's shield that has emitters, as one line a watcher can read at a glance:
     * each face's charge against its capacity, or that it is down and how long until it recovers,
     * followed by what the shield has absorbed while the run watched it.
     *
     * @param ship the ship
     * @return the line
     */
    public String shieldSummary(ShipKey ship) {
        Optional<ShieldBankSnapshot> bank = shields(ship);
        if (bank.isEmpty()) {
            return "no shield bank";
        }
        List<String> faces = new java.util.ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            ShieldRegionState state = bank.orElseThrow().regions().get(region);
            if (state != null && !state.emitters().isEmpty()) {
                faces.add(region + " " + CombatSteps.Impact.standing(state));
            }
        }
        ScenarioDamageLedger.ShieldTally tally = shieldTally(ship);
        return (faces.isEmpty() ? "no emitters" : String.join(" | ", faces))
                + (tally.hits() == 0 ? "" : "; " + tally.hits() + " hits taken, " + tally.absorbed() + " absorbed, "
                        + tally.collapses() + " collapse(s)");
    }

    /**
     * The shield impacts committed on a ship the run watches, in the shield system's own numbers.
     *
     * @param ship the ship
     * @return its tally, none when it is not watched
     */
    public ScenarioDamageLedger.ShieldTally shieldTally(ShipKey ship) {
        return systems.damage().shieldTally(ship);
    }

    /**
     * Which alerts a ship's crew is being shown now.
     *
     * @param ship the ship
     * @return the kinds
     */
    public Set<ShipAlertKind> alerts(ShipKey ship) {
        Set<ShipAlertKind> kinds = EnumSet.noneOf(ShipAlertKind.class);
        for (ShipAlert alert : systems.alerts().view(ship, systems.now()).alerts()) {
            kinds.add(alert.kind());
        }
        return kinds;
    }
}
