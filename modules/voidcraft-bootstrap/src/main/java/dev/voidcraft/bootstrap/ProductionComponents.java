package dev.voidcraft.bootstrap;

import dev.voidcraft.domain.atmosphere.AtmosphereDiscoveryRules;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.ewar.EwarDiscoveryRules;
import dev.voidcraft.domain.ewar.EwarTypes;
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
import dev.voidcraft.domain.viewscreen.HullCameraDiscoveryRules;
import dev.voidcraft.domain.viewscreen.HullCameraTypes;
import dev.voidcraft.domain.weapon.WeaponDiscoveryRules;
import dev.voidcraft.domain.weapon.WeaponTypes;

/**
 * The server's one list of component types and of the discovery rules that author them from placed blocks. The server
 * composes from it, and so do the scenario hulls' catalog and the in-process scenario harness: each used to keep a copy
 * by hand, and a family added to the server alone was quietly missing from the others. The turbolift pads (Issue #279)
 * were found that way; the survey instruments (plan 8.4) were not, until a Resolution flew to Alpha Centauri on
 * 2026-12-30 with plating where her scanners should be, and read nothing ahead in warp (ADR-0193).
 */
public final class ProductionComponents {

    private ProductionComponents() {
    }

    /**
     * Every component type the server registers.
     *
     * @param types the catalog to fill
     */
    public static void registerTypesInto(ComponentTypeCatalog types) {
        types.register(ShieldEmitterTypes.emitterDescriptor());
        ThrusterTypes.registerInto(types);
        PowerTypes.registerInto(types);
        WeaponTypes.registerInto(types);
        TractorTypes.registerInto(types);
        AtmosphereTypes.registerInto(types);
        LauncherTypes.registerInto(types);
        PointDefenseTypes.registerInto(types);
        SensorTypes.registerInto(types);
        dev.voidcraft.domain.survey.SurveyInstrumentTypes.registerInto(types);
        EwarTypes.registerInto(types);
        HullCameraTypes.registerInto(types);
        dev.voidcraft.domain.transit.TurboliftTypes.registerInto(types);
        dev.voidcraft.domain.gravity.GravityGeneratorTypes.registerInto(types);
        dev.voidcraft.domain.warp.WarpCoilTypes.registerInto(types);
        dev.voidcraft.domain.warp.WarpDriveCoreTypes.registerInto(types);
        dev.voidcraft.domain.sensor.WarpScannerTypes.registerInto(types);
        dev.voidcraft.domain.computer.ComputerCoreTypes.registerInto(types);
        dev.voidcraft.domain.transporter.TransporterTypes.registerInto(types);
        dev.voidcraft.domain.weapon.personal.ArmoryRackTypes.registerInto(types);
        dev.voidcraft.domain.hangar.HangarConsoleTypes.registerInto(types);
        // ADR-0148: the hull field emitter and the cloaking device, in all three classes.
        dev.voidcraft.domain.hullfield.HullFieldTypes.registerInto(types);
        dev.voidcraft.domain.hullfield.CloakingDeviceTypes.registerInto(types);
    }

    /** @return a fresh catalog of every component type the server registers */
    public static ComponentTypeCatalog types() {
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        registerTypesInto(types);
        return types;
    }

    /**
     * Every discovery rule the server registers: which placed block authors which component.
     *
     * @param catalog the catalog to fill
     */
    public static void registerDiscoveryInto(ComponentDiscoveryCatalog catalog) {
        PowerDiscoveryRules.registerInto(catalog);
        AtmosphereDiscoveryRules.registerInto(catalog);
        EwarDiscoveryRules.registerInto(catalog);
        HullCameraDiscoveryRules.registerInto(catalog);
        dev.voidcraft.domain.transit.TurboliftDiscoveryRules.registerInto(catalog);
        dev.voidcraft.domain.gravity.GravityGeneratorDiscoveryRules.registerInto(catalog);
        dev.voidcraft.domain.warp.WarpCoilTypes.registerDiscoveryInto(catalog);
        dev.voidcraft.domain.warp.WarpDriveCoreTypes.registerDiscoveryInto(catalog);
        dev.voidcraft.domain.sensor.WarpScannerTypes.registerDiscoveryInto(catalog);
        dev.voidcraft.domain.computer.ComputerCoreDiscoveryRules.registerInto(catalog);
        dev.voidcraft.domain.weapon.personal.ArmoryRackTypes.registerDiscovery(catalog);
        dev.voidcraft.domain.hangar.HangarConsoleDiscoveryRules.registerInto(catalog);
        dev.voidcraft.domain.hullfield.HullFieldDiscoveryRules.registerInto(catalog);
        ThrusterDiscoveryRules.registerInto(catalog);
        ShieldDiscoveryRules.registerInto(catalog);
        SensorDiscoveryRules.registerInto(catalog);
        dev.voidcraft.domain.survey.SurveyInstrumentTypes.registerDiscoveryInto(catalog);
        WeaponDiscoveryRules.registerInto(catalog);
        LauncherDiscoveryRules.registerInto(catalog);
        PointDefenseDiscoveryRules.registerInto(catalog);
        TractorDiscoveryRules.registerInto(catalog);
        dev.voidcraft.domain.transporter.TransporterDiscoveryRules.registerInto(catalog);
    }

    /** @return a fresh catalog of every discovery rule the server registers */
    public static ComponentDiscoveryCatalog discovery() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        registerDiscoveryInto(catalog);
        return catalog;
    }
}
