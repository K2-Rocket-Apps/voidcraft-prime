package dev.voidcraft.model.targeting;

import dev.voidcraft.model.sensor.SubsystemClass;

/** Disclosed categories on the target rail. Keep the five TargetSystem ordinals separate. */
public enum TargetGroup {
    WEAPONS, SHIELDS, PROPULSION, POWER, SENSORS, EWAR, DEFENSE, SUPPORT;

    public int bit() {
        return 1 << (16 + ordinal());
    }

    public boolean covers(SubsystemClass type) {
        return switch (this) {
            case WEAPONS -> TargetSystem.WEAPONS.covers(type);
            case SHIELDS -> TargetSystem.SHIELDS.covers(type);
            case PROPULSION -> TargetSystem.PROPULSION.covers(type);
            case POWER -> TargetSystem.POWER.covers(type);
            case SENSORS -> TargetSystem.SENSORS.covers(type);
            case EWAR -> type == SubsystemClass.EWAR;
            case DEFENSE -> type == SubsystemClass.POINT_DEFENSE;
            case SUPPORT -> type == SubsystemClass.LIFE_SUPPORT || type == SubsystemClass.DOOR;
        };
    }
}
