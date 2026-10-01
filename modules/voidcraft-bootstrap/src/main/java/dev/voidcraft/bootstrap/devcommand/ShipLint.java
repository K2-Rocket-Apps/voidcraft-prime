package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.application.devcommand.ShipLintFinding;
import dev.voidcraft.application.devcommand.ShipLintReport;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.Collectors;

/** Read-only on-demand lint over published, authoritative ship views. */
final class ShipLint {

    private ShipLint() {
    }

    static ShipLintReport run(
            DevCommandContext ctx, ShipHandle ship, Optional<String> fixtureClass) {
        long start = System.nanoTime();
        List<ShipLintFinding> findings = new ArrayList<>();
        Optional<PowerPublishedView> power = ctx.powerTopology().published(ship.ship());
        power.ifPresentOrElse(
                view -> findings.addAll(ShipLintPower.check(view)),
                () -> findings.add(new ShipLintFinding(ShipLintSeverity.WARN,
                        "power.unpublished", "power topology is not published",
                        Optional.empty())));
        List<dev.voidcraft.model.propulsion.ActuatorSample> actuators =
                ctx.propulsion().readOnlySamplesOf(ship.ship());
        List<ComponentRecord> components = ctx.registry().recordsOf(ship.ship());
        boolean explicitDeveloperRig = !actuators.isEmpty()
                && ctx.fixtures().get(ship.ship()).map(fixture -> actuators.stream()
                        .allMatch(sample -> fixture.components()
                                .contains(sample.descriptor().key()))).orElse(false);
        power.ifPresent(view -> findings.addAll(
                ShipLintPropulsion.checkPowerAdjacency(actuators, view)));
        Optional<ShipKinematics> kinematics = ctx.shipState().kinematicsOf(ship).value();
        if (kinematics.isPresent()) {
            findings.addAll(ShipLintPropulsion.check(actuators,
                    kinematics.get().mass(), kinematics.get().momentOfInertia(),
                    explicitDeveloperRig));
        } else {
            findings.add(new ShipLintFinding(ShipLintSeverity.WARN,
                    "propulsion.kinematics_unavailable",
                    "ship mass and inertia are not published", Optional.empty()));
        }
        Optional<CompartmentPublishedView> topology =
                ctx.compartmentTopology().published(ship.ship());
        ctx.shields().snapshot(ship.ship()).value().ifPresentOrElse(
                bank -> findings.addAll(ShipLintShield.check(bank, components, power)),
                () -> findings.add(new ShipLintFinding(ShipLintSeverity.FAIL,
                        "shield.absent", "shield bank is not published", Optional.empty())));
        findings.addAll(ShipLintLauncher.check(components));
        if (topology.isPresent()) {
            var airlocks = ctx.airlocks().last(ship.ship());
            findings.addAll(ShipLintAtmosphere.check(topology.get(),
                    ctx.compartmentGas().statuses(ship.ship()), airlocks));
            findings.addAll(ShipLintAccessibility.check(topology.get(), airlocks,
                    ctx.stations().stationsOf(ship.ship())));
            Optional<BlockRegion> hullExtent = ctx.shipBlocks().extentOf(ship).value();
            findings.addAll(ShipLintSurvivability.check(topology.get(), components,
                    reactorKeys(ctx, components), hullExtent,
                    cell -> ctx.shipBlocks().sample(ship, cell).value(),
                    ctx.compartmentTopology().dirty(ship.ship())));
        } else {
            findings.add(new ShipLintFinding(ShipLintSeverity.WARN,
                    "atmosphere.unpublished", "compartment topology is not published",
                    Optional.empty()));
            findings.add(new ShipLintFinding(ShipLintSeverity.WARN,
                    "access.unpublished", "compartment topology is not published",
                    Optional.empty()));
            findings.add(new ShipLintFinding(ShipLintSeverity.WARN,
                    "survivability.unpublished", "compartment topology is not published",
                    Optional.empty()));
        }
        Optional<CompartmentPublishedView> cleanTopology = topology.filter(view ->
                view.ownershipValid() && !view.dirty()
                        && !ctx.compartmentTopology().dirty(ship.ship()));
        Optional<PowerPublishedView> cleanPower = power.filter(view ->
                view.ownershipValid() && !view.dirty()
                        && !ctx.powerTopology().dirty(ship.ship()));
        fixtureClass.ifPresent(name -> findings.addAll(ShipLintConformance.check(
                name, ctx.shipBlocks().occupiedBlockCountOf(ship),
                ctx.registry().countOf(ship.ship()),
                cleanTopology.isPresent()
                        ? OptionalInt.of(cleanTopology.get().compartments().size())
                        : OptionalInt.empty(),
                observedSystemKinds(ctx, ship, cleanPower))));
        return new ShipLintReport(ship.ship(), fixtureClass,
                Math.max(0L, System.nanoTime() - start), findings);
    }

    private static Map<String, Integer> observedSystemKinds(
            DevCommandContext ctx, ShipHandle ship,
            Optional<PowerPublishedView> cleanPower) {
        Map<String, Integer> counts = new HashMap<>();
        cleanPower.ifPresent(view ->
                counts.put("power-network", view.members().size()));
        ctx.shields().snapshot(ship.ship()).value().ifPresent(bank ->
                counts.put("shield-quadrant", (int) bank.regionList().stream()
                        .filter(region -> !region.emitters().isEmpty()).count()));
        List<ComponentRecord> components = ctx.registry().recordsOf(ship.ship());
        counts.put("life-support-unit", (int) components.stream()
                .filter(record -> record.typeId().equals(AtmosphereTypes.LIFE_SUPPORT)).count());
        counts.put("sensor-array", (int) components.stream()
                .filter(record -> record.typeId().equals(SensorTypes.SEARCH_ARRAY)
                        || record.typeId().equals(SensorTypes.SURVEY_ARRAY)).count());
        counts.put("weapon-mount",
                ctx.registry().byCapability(ship.ship(), WeaponTypes.WEAPON_MOUNT).size());
        counts.put("reactor", reactorKeys(ctx, components).size());
        return Map.copyOf(counts);
    }

    private static Set<ComponentKey> reactorKeys(
            DevCommandContext ctx, List<ComponentRecord> components) {
        return components.stream()
                .filter(record -> record.typeId().equals(PowerTypes.GENERATOR))
                .filter(record -> isReactorSource(ctx.componentInspector().inspect(record.key())
                        .flatMap(inspection -> inspection.provenance())
                        .map(provenance -> provenance.upstreamBlock())))
                .map(ComponentRecord::key)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Legacy fixture generators lack physical provenance; placed generators do not count. A placed
     * reactor core counts in every class (Issue #271).
     */
    static boolean isReactorSource(Optional<BlockTypeId> upstreamBlock) {
        return upstreamBlock.map(PowerDiscoveryRules::isReactorCoreBlock).orElse(true);
    }
}
