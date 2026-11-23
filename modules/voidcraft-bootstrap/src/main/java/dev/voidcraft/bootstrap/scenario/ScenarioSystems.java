package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.adapter.fabric.bridge.BridgeStatusSource;
import dev.voidcraft.application.damage.DamageProtectionRuntime;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.domain.alert.ShipAlertSystem;
import dev.voidcraft.domain.atmosphere.AirlockSystem;
import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.combat.ShipCombatStatusSystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.match.MatchSideRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.domain.tractor.TractorSystem;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * The production systems a scenario acts through and reads from, as one server composed them.
 *
 * <p>A plain bundle, like {@code DevCommandContext}: every field is the instance the live tick loop
 * runs, and nothing here is a scenario's own copy. Crews press through {@link #gateway} exactly as
 * a console does, the Tactical keys resolve through {@link #bridge} exactly as the console block's
 * do, and every condition a script waits on is read from a registry, an allocation, a bank, a
 * ledger or a projectile registry those systems committed. The in-process integration test builds
 * the same bundle over the fake adapter.
 *
 * @param gateway the station boundary a console uses
 * @param stations the bound stations, to find a ship's consoles by role
 * @param bridge the server's bridge status, which the Tactical keys and Next Target read
 * @param registry every component
 * @param power the published power topology
 * @param allocation the committed power allocation
 * @param reactors reactor thermal state
 * @param shields every shield bank
 * @param propulsion the allocator's per-ship solution, for starved thrusters
 * @param projectiles rounds in flight
 * @param knowledge per-observer sensor knowledge
 * @param locks target locks
 * @param repairs physical repair
 * @param alerts Issue #161's ship alerts
 * @param directory which ships exist
 * @param state ship frames and kinematics
 * @param blocks ship blocks, through which hulls are committed
 * @param protection damage claims, where a run scopes its own
 * @param roster the scripted crew physical repair admits
 * @param damage committed damage against the ships a run watches
 * @param airlocks airlock cycles, which a scenario requests the way {@code /voidcraftdev airlock} does
 * @param clock the current server tick
 * @param build how much of a new ship discovery, the atmosphere mirror and the topologies still owe (Issue #270)
 * @param tractors tractor links, which {@code scenario tow} waits on (ADR-0072)
 * @param atmosphere compartment gas, which holds a streamed hull's air until she has arrived (Issue #279)
 * @param combat whether each ship is still in the fight (Issue #312), which decides a fleet battle
 * @param sides the side of every match ship and who crews each (Issue #314), written only by the match runtime
 * @param droneFitter the preset first-spawn fleet and supply installer
 * @param rooms the rooms each hull's generator named, which a build registers (plan section 7.3, step 4)
 */
public record ScenarioSystems(
        StationGateway gateway,
        StationRegistry stations,
        BridgeStatusSource bridge,
        ComponentRegistry registry,
        PowerNetworkSystem power,
        PowerAllocationSystem allocation,
        ReactorThermalSystem reactors,
        ShieldSystem shields,
        PropulsionSystem propulsion,
        ProjectileRegistry projectiles,
        KnowledgeLedger knowledge,
        LockRegistry locks,
        RepairSystem repairs,
        ShipAlertSystem alerts,
        ShipDirectory directory,
        ShipStatePort state,
        ShipBlockPort blocks,
        DamageProtectionRuntime protection,
        ScenarioCrewRoster roster,
        ScenarioDamageLedger damage,
        AirlockSystem airlocks,
        Supplier<TickStamp> clock,
        ShipBuildProgress build,
        TractorSystem tractors,
        CompartmentAtmosphereSystem atmosphere,
        ShipCombatStatusSystem combat,
        MatchSideRegistry sides,
        dev.voidcraft.domain.transporter.ShipRoomNames rooms,
        PresetDroneCommissioner droneFitter) {

    public ScenarioSystems {
        Objects.requireNonNull(gateway, "gateway");
        Objects.requireNonNull(stations, "stations");
        Objects.requireNonNull(bridge, "bridge");
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(power, "power");
        Objects.requireNonNull(allocation, "allocation");
        Objects.requireNonNull(reactors, "reactors");
        Objects.requireNonNull(shields, "shields");
        Objects.requireNonNull(propulsion, "propulsion");
        Objects.requireNonNull(projectiles, "projectiles");
        Objects.requireNonNull(knowledge, "knowledge");
        Objects.requireNonNull(locks, "locks");
        Objects.requireNonNull(repairs, "repairs");
        Objects.requireNonNull(alerts, "alerts");
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(protection, "protection");
        Objects.requireNonNull(roster, "roster");
        Objects.requireNonNull(damage, "damage");
        Objects.requireNonNull(airlocks, "airlocks");
        Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(build, "build");
        Objects.requireNonNull(tractors, "tractors");
        Objects.requireNonNull(atmosphere, "atmosphere");
        Objects.requireNonNull(combat, "combat");
        Objects.requireNonNull(sides, "sides");
        Objects.requireNonNull(droneFitter, "droneFitter");
        Objects.requireNonNull(rooms, "rooms");
    }

    /** @return the current server tick */
    public TickStamp now() {
        return clock.get();
    }
}
