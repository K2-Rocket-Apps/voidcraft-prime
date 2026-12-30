package dev.voidcraft.domain.sensor;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.sensor.SubsystemClass;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * What a scan calls each kind of component it resolves.
 *
 * <p>Classification goes through capabilities rather than through type ids, because capabilities
 * are already the registry's index and because a server that adds a second launcher type gets the
 * classification for free. The map is ordered, and the order is the tie-break: a component that
 * declares more than one classified capability is reported as the first match, so a magazine that
 * is also a power node reads as a magazine rather than as whichever hash order won.
 *
 * <p>This is the one class in the sensor package that names the other subsystems' capability
 * constants. Localising that here is deliberate: the sweep, the truth assembly, and the targeting
 * path all stay ignorant of what a weapon is, and the coupling that cannot be avoided sits in the
 * one class whose entire job is the vocabulary.
 *
 * <p>An unclassified component is {@link SubsystemClass#OTHER} rather than omitted. Dropping it
 * would make the inventory, health, and cell lists disagree about which entry is which, and an
 * observer who can see there is something there but not what it is has learned something true.
 */
public final class SubsystemCatalog {

    private static final Map<CapabilityId, SubsystemClass> BUILT_IN = builtInMap();

    private final Map<CapabilityId, SubsystemClass> classes;

    /**
     * @param classes capability to class, in match order
     */
    public SubsystemCatalog(Map<CapabilityId, SubsystemClass> classes) {
        Objects.requireNonNull(classes, "classes");
        Map<CapabilityId, SubsystemClass> copy = new LinkedHashMap<>();
        classes.forEach((capability, subsystemClass) -> copy.put(
                Objects.requireNonNull(capability, "capability"),
                Objects.requireNonNull(subsystemClass, "subsystemClass")));
        this.classes = java.util.Collections.unmodifiableMap(copy);
    }

    /**
     * The classification this repository's own component types map onto.
     *
     * @return a catalog covering every built-in capability
     */
    public static SubsystemCatalog builtIn() {
        return new SubsystemCatalog(BUILT_IN);
    }

    /**
     * What a scan calls one component.
     *
     * @param registry the registry that owns the type catalog
     * @param record the component
     * @return its class, {@link SubsystemClass#OTHER} when nothing matches
     */
    public SubsystemClass classify(ComponentRegistry registry, ComponentRecord record) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(record, "record");
        Set<CapabilityId> declared = registry.capabilitiesOf(record);
        for (Map.Entry<CapabilityId, SubsystemClass> entry : classes.entrySet()) {
            if (declared.contains(entry.getKey())) {
                if (entry.getValue() == SubsystemClass.POWER) {
                    if (record.typeId().equals(PowerTypes.GENERATOR)) {
                        return SubsystemClass.POWER_PLANT;
                    }
                    if (record.typeId().equals(PowerTypes.STORAGE)) {
                        return SubsystemClass.POWER_STORAGE;
                    }
                }
                return entry.getValue();
            }
        }
        return SubsystemClass.OTHER;
    }

    private static Map<CapabilityId, SubsystemClass> builtInMap() {
        Map<CapabilityId, SubsystemClass> map = new LinkedHashMap<>();
        // Ordered most specific first: a launcher magazine and a point-defense mount both sit in
        // the weapons family, and a reader that saw them as "weapon" would lose the distinction
        // Tactical actually aims with.
        map.put(WeaponTypes.WEAPON_MOUNT, SubsystemClass.WEAPON);
        map.put(LauncherTypes.LAUNCHER_CAPABILITY, SubsystemClass.LAUNCHER);
        map.put(LauncherTypes.MAGAZINE_CAPABILITY, SubsystemClass.LAUNCHER);
        map.put(PointDefenseTypes.CAPABILITY, SubsystemClass.POINT_DEFENSE);
        map.put(ShieldEmitterTypes.SHIELD_EMITTER, SubsystemClass.SHIELD_EMITTER);
        map.put(ThrusterTypes.PROPULSION_ACTUATOR, SubsystemClass.PROPULSION);
        map.put(SensorTypes.SENSOR_ARRAY, SubsystemClass.SENSOR);
        // Both electronic-warfare capabilities read as one class. A scan that could tell a jammer
        // array from a decoy launcher would be telling an observer which countermeasure the hull
        // is fitted with, which is precisely the thing Issue #36 exists to withhold; "there is
        // electronic-warfare hardware aboard" is the honest half of that and is worth disclosing.
        map.put(EwarTypes.EWAR_EMITTER, SubsystemClass.EWAR);
        map.put(EwarTypes.EWAR_DECOY, SubsystemClass.EWAR);
        map.put(AtmosphereTypes.LIFE_SUPPORT_UNIT, SubsystemClass.LIFE_SUPPORT);
        map.put(AtmosphereTypes.DOOR_CONTROLLABLE, SubsystemClass.DOOR);
        // Last: nearly every component on a warship is also a power node, so matching this first
        // would report the whole hull as "power".
        map.put(PowerTypes.POWER_CONNECTABLE, SubsystemClass.POWER);
        return map;
    }
}
