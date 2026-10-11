package dev.voidcraft.domain.component;

import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.sensor.SensorArrayRuntime;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.ewar.EwarEmitterRuntime;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ewar.EwarExtension;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.pointdefense.PointDefenseExtension;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.presentation.MachineryCondition;
import dev.voidcraft.model.presentation.MachineryPowerReadiness;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.sensor.SensorArrayState;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.weapon.WeaponExtension;

/** Presentation availability reads committed state; it never requests work or changes readiness. */
public final class MachineryAvailability {

    private MachineryAvailability() {
    }

    /** Cadence countdowns describe activity; heat limits describe loss of availability. */
    public static boolean sensorAvailable(SensorArrayState state, int heatLimit) {
        return state != null && state.heat() < heatLimit;
    }

    /** Reads live thermal state without creating simulation entries to make a block look active. */
    public static boolean runtimeAvailable(
            ComponentRecord record, SensorArrayRuntime sensors, EwarEmitterRuntime ewar) {
        if (record.extension().orElse(null) instanceof SensorExtension) {
            var tuning = SensorTypes.tuningOf(record);
            return tuning.isPresent() && sensorAvailable(
                    sensors.peek(record.ship(), record.key()).orElse(null), tuning.orElseThrow().heatLimit());
        }
        if (record.extension().orElse(null) instanceof EwarExtension) {
            var tuning = EwarTypes.tuningOf(record);
            return tuning.isPresent() && ewar.peek(record.ship(), record.key())
                    .filter(state -> state.mode().emitting() && state.heat() < tuning.orElseThrow().heatLimit())
                    .isPresent();
        }
        return true;
    }

    /** Commanded disable and thermal trips cannot be painted as available merely because power exists. */
    public static boolean extensionAllowed(ComponentExtension extension) {
        if (extension instanceof PowerLinkExtension power) {
            return power.closed();
        }
        if (extension instanceof ThrusterExtension thruster) {
            return thruster.controlState() == ActuatorControlState.ENABLED;
        }
        if (extension instanceof PointDefenseExtension pd) {
            return pd.state().mode() != PointDefenseMode.OFF && cool(pd.state().alarmLevel());
        }
        if (extension instanceof EwarExtension ewar) {
            return ewar.mode().emitting();
        }
        if (extension instanceof WeaponExtension weapon) {
            return cool(weapon.state().alarmLevel());
        }
        if (extension instanceof LauncherExtension launcher) {
            return cool(launcher.state().alarmLevel());
        }
        if (extension instanceof MagazineExtension magazine) {
            return magazine.feedsLauncher().isPresent() && magazine.state().roundsLoaded() > 0;
        }
        return true;
    }

    /** Damage is always visible; power and association must be known before a healthy block lights. */
    public static MachineryCondition condition(
            ComponentRecord record, ComponentRegistry registry, PowerPublishedView published,
            PowerAllocationView allocated, ReactorThermalView thermal, ShieldBankSnapshot shields) {
        return condition(record, registry, published, allocated, thermal, shields, false);
    }

    /** Idle readiness comes only from the current authoritative allocation system's cached topology. */
    public static MachineryCondition condition(
            ComponentRecord record, ComponentRegistry registry, PowerPublishedView published,
            PowerAllocationView allocated, ReactorThermalView thermal, ShieldBankSnapshot shields,
            boolean idleAvailable) {
        ComponentExtension extension = record.extension().orElse(null);
        boolean ready = extensionAllowed(extension)
                && (MachineryPowerReadiness.available(record.ship(), record.key(), published, allocated)
                        || idleAvailable);
        if (extension instanceof MagazineExtension magazine) {
            ready = extensionAllowed(magazine) && magazine.feedsLauncher()
                    .flatMap(key -> registry.get(key, record.ship()).value())
                    .filter(launcher -> launcher.health().isIntact()
                            && launcher.operatingState()
                                    == dev.voidcraft.model.component.ComponentOperatingState.OPERATIONAL)
                    .isPresent();
        }
        if (record.typeId().equals(PowerTypes.GENERATOR)) {
            var reactor = thermal != null && record.ship().equals(thermal.ship())
                    ? thermal.reactors().get(PowerNodeId.ofComponent(record.key())) : null;
            ready = ready && reactor != null && reactor.state().ceilingWatts() > 0;
        }
        if (record.typeId().equals(ShieldEmitterTypes.EMITTER)) {
            ready = ready && enabledShield(record, shields);
        }
        return MachineryCondition.of(record.health(), record.operatingState(), ready);
    }

    private static boolean enabledShield(ComponentRecord record, ShieldBankSnapshot bank) {
        if (bank == null || !bank.ship().equals(record.ship())) {
            return false;
        }
        for (ShieldRegionState region : bank.regions().values()) {
            if (region.emitters().contains(record.key())) {
                return region.enabled() && !region.collapsed();
            }
        }
        return false;
    }

    private static boolean cool(ThermalAlarmLevel alarm) {
        return alarm != ThermalAlarmLevel.CRITICAL && alarm != ThermalAlarmLevel.DAMAGING;
    }
}
