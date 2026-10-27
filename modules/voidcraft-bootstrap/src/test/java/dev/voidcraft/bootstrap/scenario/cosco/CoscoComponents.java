package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.domain.atmosphere.AtmosphereDiscoveryRules;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.computer.ComputerCoreDiscoveryRules;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.ewar.EwarDiscoveryRules;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.domain.gravity.GravityGeneratorDiscoveryRules;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.launcher.LauncherDiscoveryRules;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseDiscoveryRules;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterDiscoveryRules;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorDiscoveryRules;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldDiscoveryRules;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorDiscoveryRules;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.transit.TurboliftDiscoveryRules;
import dev.voidcraft.domain.transit.TurboliftTypes;
import dev.voidcraft.domain.viewscreen.HullCameraDiscoveryRules;
import dev.voidcraft.domain.viewscreen.HullCameraTypes;
import dev.voidcraft.domain.weapon.WeaponDiscoveryRules;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The USS Cosco's components, authored from the blocks her generator emits by the production
 * discovery rules — the same fourteen rule sets, in the same order, that {@code VoidcraftBootstrap}
 * registers — and registered in a production {@link ComponentRegistry} built on the same type catalog.
 *
 * <p>This is discovery's per-block half run over her whole raster at once; the incremental scan, its
 * budgets and its section reads are exercised by {@code CoscoBuildScenarioTest} and the sandbox's
 * in-process build. What the static tests check from here — her grid, her thrust, her shields — is
 * therefore decided by the rules and systems the game runs, over the blocks the game would be given.
 */
final class CoscoComponents {

    /** One component discovery authored, and the block it came from. */
    record Found(BlockCell cell, CoscoBlocks.Block block, DiscoveredComponent component) {
    }

    private CoscoComponents() {
    }

    /** @return the production discovery catalog, as the bootstrap composes it */
    static ComponentDiscoveryCatalog discoveryCatalog() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(catalog);
        AtmosphereDiscoveryRules.registerInto(catalog);
        EwarDiscoveryRules.registerInto(catalog);
        HullCameraDiscoveryRules.registerInto(catalog);
        TurboliftDiscoveryRules.registerInto(catalog);
        GravityGeneratorDiscoveryRules.registerInto(catalog);
        ComputerCoreDiscoveryRules.registerInto(catalog);
        ThrusterDiscoveryRules.registerInto(catalog);
        ShieldDiscoveryRules.registerInto(catalog);
        SensorDiscoveryRules.registerInto(catalog);
        WeaponDiscoveryRules.registerInto(catalog);
        LauncherDiscoveryRules.registerInto(catalog);
        PointDefenseDiscoveryRules.registerInto(catalog);
        TractorDiscoveryRules.registerInto(catalog);
        return catalog;
    }

    /** @return the production component type catalog, as the bootstrap composes it */
    static ComponentTypeCatalog typeCatalog() {
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        types.register(ShieldEmitterTypes.emitterDescriptor());
        ThrusterTypes.registerInto(types);
        PowerTypes.registerInto(types);
        WeaponTypes.registerInto(types);
        TractorTypes.registerInto(types);
        AtmosphereTypes.registerInto(types);
        LauncherTypes.registerInto(types);
        PointDefenseTypes.registerInto(types);
        SensorTypes.registerInto(types);
        EwarTypes.registerInto(types);
        HullCameraTypes.registerInto(types);
        TurboliftTypes.registerInto(types);
        GravityGeneratorTypes.registerInto(types);
        ComputerCoreTypes.registerInto(types);
        return types;
    }

    /**
     * Every component discovery authors from a raster's blocks.
     *
     * @param raster the emitted hull
     * @return the components, in raster order
     */
    static List<Found> discover(CoscoRaster raster) {
        ComponentDiscoveryCatalog catalog = discoveryCatalog();
        List<Found> found = new ArrayList<>();
        for (int x = raster.minX; x <= raster.maxX(); x++) {
            for (int y = raster.minY; y <= raster.maxY(); y++) {
                for (int z = raster.minZ; z <= raster.maxZ(); z++) {
                    CoscoBlocks.Block block = raster.at(x, y, z);
                    if (block == null) {
                        continue;
                    }
                    Optional<ComponentDiscoveryCatalog.Entry> rule = catalog.find(block.id());
                    if (rule.isEmpty()) {
                        continue;
                    }
                    BlockCell cell = new BlockCell(x, y, z);
                    BlockFacing facing = raster.facingAt(x, y, z);
                    rule.get().rule().discover(new BlockSample(cell, block.id(), true, Optional.ofNullable(facing)))
                            .ifPresent(component -> found.add(new Found(cell, block, component)));
                }
            }
        }
        return found;
    }

    /**
     * Registers discovered components on one ship, as discovery would.
     *
     * @param registry the registry
     * @param ship the ship
     * @param found what discovery authored
     * @return the live records, in the same order
     */
    static List<ComponentRecord> register(ComponentRegistry registry, ShipKey ship, List<Found> found) {
        List<ComponentRecord> records = new ArrayList<>(found.size());
        TickStamp tick = new TickStamp(1L);
        for (Found f : found) {
            DiscoveredComponent c = f.component();
            records.add(registry.registerGraded(ship, c.typeId(), c.grade(), c.placement(), c.health(),
                    c.operatingState(), c.extension(), ComponentCause.EXPLICIT_MUTATION, tick).orElseThrow());
        }
        return records;
    }
}
