package dev.voidcraft.model.targeting;

import dev.voidcraft.model.sensor.SubsystemClass;

/** Disclosed categories on the target rail. Keep the five TargetSystem ordinals separate. */
public enum TargetGroup {
    WEAPONS, SHIELDS, PROPULSION, POWER, SENSORS, EWAR, DEFENSE, SUPPORT;

    /** DEEP map refinements. Neither a component type id nor an equipment key is disclosed. */
    public enum Function {
        STANDARD, BREAKER, THRUST
    }

    /** The bridge uses the sixth position for manoeuvring and folds countermeasures into defence. */
    public boolean onPanel(SubsystemClass type, Function function) {
        return switch (this) {
            case EWAR -> function == Function.THRUST;
            case DEFENSE -> covers(type) || type == SubsystemClass.EWAR;
            case PROPULSION -> covers(type) && function != Function.THRUST;
            case POWER -> covers(type) || function == Function.BREAKER;
            default -> covers(type);
        };
    }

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
