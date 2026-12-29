package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.LifeSupportMath;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.launcher.LauncherTuning;
import dev.voidcraft.model.pointdefense.PointDefenseTuning;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerBlockRatings;
import dev.voidcraft.model.power.PowerNetworkId;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Real component discovery, published topology and allocator under reactor casualties. */
class AeternumRedundancyTest {
    private static final ShipKey SHIP = new ShipKey(2601);
    /** AUTO's longest try at a tie before it gives up: three attempts, 40 ticks apart. */
    private static final int AUTO_WORST_CASE_TICKS = 3 * 40;
    private final ComponentRegistry registry = new ComponentRegistry(types());
    private final PowerNetworkSystem power = new PowerNetworkSystem(registry, new PowerTopologyScheduler(
            List.of(PowerTopologyBudgets.tierS(), PowerTopologyBudgets.tierL(), PowerTopologyBudgets.tierM()),
            SpanningForestEngine::new));
    private final PowerAllocationSystem allocation = new PowerAllocationSystem(registry, power);
    private final Map<BlockCell, ComponentRecord> records = new HashMap<>();
    private ShipHandle handle;
    private long tick = 1;

    @Test
    void everySingleAndDoublePlantLossLeavesCombatLoadsPowered() {
        var b = AeternumHull.build().hull();
        admit();
        b.ship.blocks().forEach((cell, placement) -> OriginalHulls.catalog().find(placement.type())
                .flatMap(entry -> entry.rule().discover(
                        new BlockSample(cell, placement.type(), true, placement.facing())))
                .ifPresent(c -> records.put(cell, registry.registerGraded(SHIP, c.typeId(), c.grade(),
                        c.placement(), c.health(), c.operatingState(), c.extension(),
                        ComponentCause.EXPLICIT_MUTATION, stamp()).orElseThrow())));
        var ties = records.values().stream().filter(r -> r.typeId().equals(PowerTypes.BREAKER)).toList();
        assertTrue(ties.size() >= 200 && ties.size() <= 300);
        settle();
        for (var tie : ties) {
            power.setBreaker(handle, tie.key(), false, stamp()).orElseThrow();
        }
        var view = settle();
        assertEquals(4L, view.aggregates().values().stream().filter(a -> a.generationCapacity() > 0).count());
        var plants = new ArrayList<>(b.plants.entrySet());
        assertEquals(12, plants.size());
        commission();
        checkLoads("intact");
        int cases = 0;
        for (int i = 0; i < plants.size(); i++) {
            var a = plants.get(i);
            change(a.getValue(), true);
            checkLoads(a.getKey());
            cases++;
            for (int j = i + 1; j < plants.size(); j++) {
                var second = plants.get(j);
                change(second.getValue(), true);
                checkLoads(a.getKey() + " + " + second.getKey());
                change(second.getValue(), false);
                cases++;
            }
            change(a.getValue(), false);
        }
        assertEquals(78, cases);
        checkLoads("all repaired");
    }

    private void checkLoads(String casualty) {
        var view = settle();
        assertEquals(4L, view.aggregates().values().stream().filter(a -> a.generationCapacity() > 0).count(),
                casualty + ": independent generated networks");
        int reserved = 0;
        for (ComponentRecord r : records.values()) {
            int watts = demand(r);
            if (watts > 0) {
                assertTrue(allocation.reserveTransient(handle, r.key(), watts).isAvailable(),
                        casualty + ": reservation " + r.key());
                reserved += watts;
            }
        }
        assertTrue(reserved > 0);
        var solved = allocation.solve(handle, stamp()).orElseThrow();
        long requested = solved.attached().values().stream().mapToLong(s -> s.demand()).sum();
        long served = solved.attached().values().stream().mapToLong(s -> s.served()).sum();
        System.out.printf("AETERNUM casualty=%s requested=%d served=%d isolated=%d%n",
                casualty, requested, served, solved.isolatedDemand());
        assertEquals(0, solved.isolatedDemand(), casualty);
        // A bus that lost two of its three plants is short of generation; her batteries must carry it at least as
        // long as AUTO may take to close a tie to a neighbour (EmergencyPowerController: 3 attempts, 40 ticks apart).
        view.aggregates().keySet().forEach(grid -> solved.flow(grid).ifPresent(flow -> {
            if (flow.storageDischarge() > 0) {
                long above = storedOn(view, solved, grid) - reserveOn(view, grid);
                long ticks = above / flow.storageDischarge();
                System.out.printf("AETERNUM casualty=%s %s carried by batteries for %d ticks%n", casualty, grid,
                        ticks);
                assertTrue(ticks >= AUTO_WORST_CASE_TICKS, casualty + ": " + grid + " carried only " + ticks);
            }
        }));
        assertEquals(requested, served, () -> casualty + ": network capacities=" + view.aggregates().values()
                .stream().filter(a -> a.generationCapacity() > 0 || a.storageCapacity() > 0).toList()
                + "; underfed fittings=" + records.values().stream()
                        .filter(r -> {
                            var share = solved.attached().get(r.key());
                            return share != null && share.served() < share.demand();
                        })
                        .map(r -> r.typeId() + " at " + r.placement().cell() + " on "
                                + allocation.networkAt(SHIP, r.placement().cell()) + " "
                                + solved.attached().get(r.key()))
                        .toList());
    }

    /**
     * A commissioned ship has charged her batteries. A fresh battery is empty, and only what is above its
     * life-support reserve may feed combat loads (ADR-0016 Amendment 1), so a casualty judged on her first tick
     * would be judged on a ship that never was.
     */
    private void commission() {
        PowerPublishedView view = settle();
        long capacity = view.aggregates().values().stream().mapToLong(a -> a.storageCapacity()).sum();
        assertTrue(capacity > 0, "she carries batteries");
        long stored = 0;
        for (int i = 0; i < 2_000 && stored < capacity; i++) {
            var solved = allocation.solve(handle, stamp()).orElseThrow();
            stored = view.aggregates().keySet().stream().mapToLong(grid -> storedOn(view, solved, grid)).sum();
        }
        assertEquals(capacity, stored, "her batteries charge full before she fights");
    }

    private static long storedOn(PowerPublishedView view, PowerAllocationView solved, PowerNetworkId grid) {
        return view.members().getOrDefault(grid, List.of()).stream()
                .mapToLong(node -> solved.storedEnergy().getOrDefault(node, 0)).sum();
    }

    private long reserveOn(PowerPublishedView view, PowerNetworkId grid) {
        return records.values().stream()
                .filter(r -> r.typeId().equals(PowerTypes.STORAGE))
                .filter(r -> allocation.networkAt(SHIP, r.placement().cell()).equals(Optional.of(grid)))
                .mapToLong(r -> PowerBlockRatings.lifeSupportReserve(PowerBlockRatings.storageWattTicks(r.grade())))
                .sum();
    }

    private static int demand(ComponentRecord r) {
        var weapon = WeaponTypes.kindOf(r.typeId());
        if (weapon.isPresent()) {
            return WeaponTuning.forKind(weapon.orElseThrow(), r.grade()).chargeRateWattsPerTick();
        }
        if (r.typeId().equals(LauncherTypes.LAUNCHER_MOUNT)) {
            return LauncherTuning.forKind(MunitionKind.TORPEDO, r.grade()).launchPowerWatts();
        }
        if (r.typeId().equals(PointDefenseTypes.MOUNT)) {
            return PointDefenseTuning.forGrade(r.grade()).engagementPowerWatts();
        }
        if (r.typeId().equals(AtmosphereTypes.LIFE_SUPPORT)) {
            return LifeSupportMath.wattsFor(AtmosphereTuning.defaults(), r.grade());
        }
        return 0;
    }

    private void change(List<BlockCell> cells, boolean damaged) {
        for (BlockCell cell : cells) {
            ComponentRecord original = records.get(cell);
            ComponentRecord live = registry.get(original.key(), SHIP).orElseThrow();
            registry.update(live.key(), live.ship(), live.revision(),
                    damaged ? new ComponentHealth(0, original.health().maximum()) : original.health(),
                    damaged ? ComponentOperatingState.INOPERATIVE : original.operatingState(), live.extension(),
                    damaged ? ComponentCause.DAMAGE : ComponentCause.REPAIR, stamp()).orElseThrow();
        }
    }

    private void admit() {
        registry.addListener(power);
        registry.addListener(allocation);
        ShipHandle untracked = new ShipHandle(SHIP, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(SHIP, untracked.epoch().next());
        handle = new ShipHandle(SHIP, discovered.epoch().next());
        for (var transition : List.of(
                new ShipLifecycleTransition(untracked, discovered, ShipLifecycleState.UNTRACKED,
                        ShipLifecycleState.DISCOVERED, LifecycleReason.APPEARED_IN_LOADED_SET, stamp()),
                new ShipLifecycleTransition(discovered, handle, ShipLifecycleState.DISCOVERED,
                        ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED, stamp()))) {
            power.onLifecycleTransition(transition);
            allocation.onLifecycleTransition(transition);
        }
    }

    private PowerPublishedView settle() {
        for (int i = 0; i < 10_000; i++) {
            var view = power.published(SHIP).orElse(null);
            if (view != null && !view.dirty() && !power.dirty(SHIP)) {
                return view;
            }
            power.pumpTopology();
        }
        throw new AssertionError("Aeternum topology did not converge");
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }

    private static ComponentTypeCatalog types() {
        var types = new ComponentTypeCatalog();
        types.register(ShieldEmitterTypes.emitterDescriptor());
        PowerTypes.registerInto(types);
        WeaponTypes.registerInto(types);
        AtmosphereTypes.registerInto(types);
        LauncherTypes.registerInto(types);
        PointDefenseTypes.registerInto(types);
        dev.voidcraft.domain.propulsion.ThrusterTypes.registerInto(types);
        dev.voidcraft.domain.sensor.SensorTypes.registerInto(types);
        dev.voidcraft.domain.ewar.EwarTypes.registerInto(types);
        dev.voidcraft.domain.tractor.TractorTypes.registerInto(types);
        dev.voidcraft.domain.viewscreen.HullCameraTypes.registerInto(types);
        dev.voidcraft.domain.transit.TurboliftTypes.registerInto(types);
        dev.voidcraft.domain.gravity.GravityGeneratorTypes.registerInto(types);
        dev.voidcraft.domain.computer.ComputerCoreTypes.registerInto(types);
        dev.voidcraft.domain.warp.WarpCoilTypes.registerInto(types);
        dev.voidcraft.domain.transporter.TransporterTypes.registerInto(types);
        dev.voidcraft.domain.hangar.HangarConsoleTypes.registerInto(types);
        dev.voidcraft.domain.hullfield.HullFieldTypes.registerInto(types);
        dev.voidcraft.domain.hullfield.CloakingDeviceTypes.registerInto(types);
        return types;
    }
}
