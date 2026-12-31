package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.LifeSupportMath;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.launcher.LauncherTuning;
import dev.voidcraft.model.pointdefense.PointDefenseTuning;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * One hull's components, discovered from its blocks by production discovery, in the production power system and
 * allocator. No world, no thermal model: generation is what each core declares.
 */
final class BlueprintPowerGrid {
    final ShipKey ship;
    final ComponentRegistry registry = new ComponentRegistry(types());
    final PowerNetworkSystem power = new PowerNetworkSystem(registry, new PowerTopologyScheduler(
            List.of(PowerTopologyBudgets.tierS(), PowerTopologyBudgets.tierL(), PowerTopologyBudgets.tierM()),
            SpanningForestEngine::new));
    final PowerAllocationSystem allocation = new PowerAllocationSystem(registry, power);
    /** Every discovered component by its cell, in blueprint order. */
    final Map<BlockCell, ComponentRecord> records = new LinkedHashMap<>();
    ShipHandle handle;
    private long tick = 1;

    BlueprintPowerGrid(ShipKey ship, Blueprint blocks) {
        this(ship, blocks, (type, extension) -> extension);
    }

    /**
     * @param extensions rewrites a discovered component's extension before it is registered
     */
    BlueprintPowerGrid(ShipKey ship, Blueprint blocks,
            BiFunction<ComponentTypeId, Optional<ComponentExtension>, Optional<ComponentExtension>> extensions) {
        this.ship = ship;
        admit();
        blocks.blocks().forEach((cell, placement) -> OriginalHulls.catalog().find(placement.type())
                .flatMap(entry -> entry.rule().discover(
                        new BlockSample(cell, placement.type(), true, placement.facing())))
                .ifPresent(c -> records.put(cell, registry.registerGraded(ship, c.typeId(), c.grade(),
                        c.placement(), c.health(), c.operatingState(), extensions.apply(c.typeId(), c.extension()),
                        ComponentCause.EXPLICIT_MUTATION, stamp()).orElseThrow())));
    }

    List<ComponentRecord> of(ComponentTypeId type) {
        return records.values().stream().filter(r -> r.typeId().equals(type)).toList();
    }

    /** Damages (or repairs) the component at {@code cell} through the registry, as a hit or a repair does. */
    void damage(BlockCell cell, boolean damaged) {
        ComponentRecord original = records.get(cell);
        ComponentRecord live = registry.get(original.key(), ship).orElseThrow();
        registry.update(live.key(), live.ship(), live.revision(),
                damaged ? new ComponentHealth(0, original.health().maximum()) : original.health(),
                damaged ? ComponentOperatingState.INOPERATIVE : original.operatingState(), live.extension(),
                damaged ? ComponentCause.DAMAGE : ComponentCause.REPAIR, stamp()).orElseThrow();
    }

    /** Pumps topology until the published view is current. */
    PowerPublishedView settle() {
        for (int i = 0; i < 100_000; i++) {
            var view = power.published(ship).orElse(null);
            if (view != null && !view.dirty() && !power.dirty(ship)) {
                return view;
            }
            power.pumpTopology();
        }
        throw new AssertionError("topology did not converge");
    }

    /** Every load asks for its full draw ({@link #demand}), then one solve. */
    PowerAllocationView solveAtFullDemand() {
        for (ComponentRecord r : records.values()) {
            int watts = demand(r);
            if (watts > 0) {
                allocation.reserveTransient(handle, r.key(), watts);
            }
        }
        return allocation.solve(handle, stamp()).orElseThrow();
    }

    TickStamp stamp() {
        return new TickStamp(tick++);
    }

    /**
     * What a load draws at full work: a gun charging, a launcher at its heaviest round, point defense engaging, a
     * sensor array sweeping, life support working. Zero for everything else.
     */
    static int demand(ComponentRecord r) {
        var weapon = WeaponTypes.kindOf(r.typeId());
        if (weapon.isPresent()) {
            return WeaponTuning.forKind(weapon.orElseThrow(), r.grade()).chargeRateWattsPerTick();
        }
        if (r.typeId().equals(LauncherTypes.LAUNCHER_MOUNT)) {
            MunitionKind kind = LauncherTuning.chambers(MunitionKind.TORPEDO, r.grade()) ? MunitionKind.TORPEDO
                    : MunitionKind.MISSILE;
            return LauncherTuning.forKind(kind, r.grade()).launchPowerWatts();
        }
        if (r.typeId().equals(PointDefenseTypes.MOUNT)) {
            return PointDefenseTuning.forGrade(r.grade()).engagementPowerWatts();
        }
        if (r.typeId().equals(AtmosphereTypes.LIFE_SUPPORT)) {
            return LifeSupportMath.wattsFor(AtmosphereTuning.defaults(), r.grade());
        }
        return SensorTypes.tuningOf(r).map(t -> t.powerDrawWatts()).orElse(0);
    }

    private void admit() {
        registry.addListener(power);
        registry.addListener(allocation);
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        handle = new ShipHandle(ship, discovered.epoch().next());
        for (var transition : List.of(
                new ShipLifecycleTransition(untracked, discovered, ShipLifecycleState.UNTRACKED,
                        ShipLifecycleState.DISCOVERED, LifecycleReason.APPEARED_IN_LOADED_SET, stamp()),
                new ShipLifecycleTransition(discovered, handle, ShipLifecycleState.DISCOVERED,
                        ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED, stamp()))) {
            power.onLifecycleTransition(transition);
            allocation.onLifecycleTransition(transition);
        }
    }

    static ComponentTypeCatalog types() {
        var types = new ComponentTypeCatalog();
        types.register(ShieldEmitterTypes.emitterDescriptor());
        PowerTypes.registerInto(types);
        WeaponTypes.registerInto(types);
        AtmosphereTypes.registerInto(types);
        LauncherTypes.registerInto(types);
        PointDefenseTypes.registerInto(types);
        dev.voidcraft.domain.propulsion.ThrusterTypes.registerInto(types);
        SensorTypes.registerInto(types);
        dev.voidcraft.domain.ewar.EwarTypes.registerInto(types);
        dev.voidcraft.domain.tractor.TractorTypes.registerInto(types);
        dev.voidcraft.domain.viewscreen.HullCameraTypes.registerInto(types);
        dev.voidcraft.domain.transit.TurboliftTypes.registerInto(types);
        dev.voidcraft.domain.gravity.GravityGeneratorTypes.registerInto(types);
        dev.voidcraft.domain.computer.ComputerCoreTypes.registerInto(types);
        dev.voidcraft.domain.warp.WarpCoilTypes.registerInto(types);
        dev.voidcraft.domain.warp.WarpDriveCoreTypes.registerInto(types);
        dev.voidcraft.domain.sensor.WarpScannerTypes.registerInto(types);
        dev.voidcraft.domain.transporter.TransporterTypes.registerInto(types);
        dev.voidcraft.domain.hangar.HangarConsoleTypes.registerInto(types);
        dev.voidcraft.domain.hullfield.HullFieldTypes.registerInto(types);
        dev.voidcraft.domain.hullfield.CloakingDeviceTypes.registerInto(types);
        return types;
    }
}
