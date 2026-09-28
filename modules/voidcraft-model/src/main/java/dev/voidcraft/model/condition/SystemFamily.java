package dev.voidcraft.model.condition;

import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Objects;
import java.util.Optional;

/**
 * Which ship capability a component belongs to, for ADR-0068's ship condition.
 *
 * <p>Read from the family prefix every Voidcraft component type id already carries
 * ({@code voidcraft:weapon/beam_mount} is a weapon), which is also how the systems display colours
 * its marks. A type of another namespace, or a prefix Voidcraft does not name, is
 * {@link #SYSTEMS}: it is still counted, never silently dropped.
 *
 * <p>Each family names the condition alert its damage raises and which of its types are its
 * <em>core</em>: the equipment without which the ship has lost the capability outright. A family
 * whose every core component is destroyed or inoperative is critical; a magazine or a conduit is part
 * of a family without being what makes the ship able to fight or to produce power.
 */
public enum SystemFamily {

    /** Weapon mounts, launchers, magazines and point defense. Core: weapon mounts and launchers. */
    WEAPONS(Optional.of(ShipAlertKind.WEAPONS_DAMAGED)),

    /** Sensor arrays and electronic warfare. Core: sensor arrays. */
    SENSORS(Optional.of(ShipAlertKind.SENSORS_DAMAGED)),

    /** Shield emitters, all core. */
    SHIELDS(Optional.of(ShipAlertKind.SHIELD_EMITTERS_DAMAGED)),

    /** Generators, reactors, storage, breakers, conduits and plain consumers. Core: generators. */
    POWER(Optional.of(ShipAlertKind.POWER_DAMAGED)),

    /**
     * Thrusters and main engines, all core. Their loss is reported as
     * {@link ShipAlertKind#PROPULSION_OFFLINE}, which also carries the committed solution's own
     * exclusions.
     */
    PROPULSION(Optional.of(ShipAlertKind.PROPULSION_OFFLINE)),

    /** Life support, airlock controllers and doors. Core: life-support units. */
    LIFE_SUPPORT(Optional.of(ShipAlertKind.LIFE_SUPPORT_DAMAGED)),

    /** Everything else: hull cameras, fixtures, another mod's components. Never core. */
    SYSTEMS(Optional.of(ShipAlertKind.SYSTEMS_DAMAGED));

    private static final String VOIDCRAFT = "voidcraft";

    private final Optional<ShipAlertKind> damageKind;

    SystemFamily(Optional<ShipAlertKind> damageKind) {
        this.damageKind = damageKind;
    }

    /** @return the condition alert this family's damage raises */
    public ShipAlertKind damageKind() {
        return damageKind.orElseThrow();
    }

    /**
     * The family of a component type.
     *
     * @param type the type
     * @return its family
     */
    public static SystemFamily of(ComponentTypeId type) {
        Objects.requireNonNull(type, "type");
        if (!VOIDCRAFT.equals(type.namespace())) {
            return SYSTEMS;
        }
        return switch (group(type)) {
            // A tractor emitter is fire control's to operate (ADR-0072), so its damage is reported to
            // the station that operates it; it is never core, since losing it loses no armament.
            case "weapon", "launcher", "pointdefense", "tractor" -> WEAPONS;
            case "sensor", "ewar" -> SENSORS;
            case "shield" -> SHIELDS;
            case "power" -> POWER;
            case "thruster", "propulsion" -> PROPULSION;
            case "atmosphere" -> LIFE_SUPPORT;
            default -> SYSTEMS;
        };
    }

    /**
     * Whether a type is its family's core: the equipment whose total loss is the loss of the
     * capability itself.
     *
     * @param type the type
     * @return true for core equipment
     */
    public static boolean core(ComponentTypeId type) {
        Objects.requireNonNull(type, "type");
        if (!VOIDCRAFT.equals(type.namespace())) {
            return false;
        }
        return switch (of(type)) {
            case WEAPONS -> type.path().startsWith("weapon/") || type.path().equals("launcher/mount");
            case SENSORS -> type.path().startsWith("sensor/");
            case SHIELDS, PROPULSION -> true;
            case POWER -> type.path().equals("power/generator");
            case LIFE_SUPPORT -> type.path().equals("atmosphere/life_support");
            case SYSTEMS -> false;
        };
    }

    private static String group(ComponentTypeId type) {
        int slash = type.path().indexOf('/');
        return slash < 0 ? type.path() : type.path().substring(0, slash);
    }
}
