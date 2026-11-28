package dev.voidcraft.model.drone;

import dev.voidcraft.model.component.ComponentGrade;

/** Flight bounds in blocks from the Blockbench swept-cube measurements, relative to the rendered model pivot. */
public record DroneAirframeBounds(double radius, double below, double above) {
    private static final DroneAirframeBounds LIGHT = new DroneAirframeBounds(.56, .20, .54);
    private static final DroneAirframeBounds STANDARD = new DroneAirframeBounds(.75, .32, .54);
    private static final DroneAirframeBounds CAPITAL = new DroneAirframeBounds(1.63, .82, 1.02);
    private static final DroneAirframeBounds LIGHT_LIMP = new DroneAirframeBounds(.56, .59, .54);
    private static final DroneAirframeBounds STANDARD_LIMP = new DroneAirframeBounds(.75, .83, .54);
    private static final DroneAirframeBounds CAPITAL_LIMP = new DroneAirframeBounds(1.63, 1.69, 1.02);

    public static DroneAirframeBounds of(ComponentGrade grade, boolean limp) {
        return switch (grade) {
            case LIGHT -> limp ? LIGHT_LIMP : LIGHT;
            case STANDARD -> limp ? STANDARD_LIMP : STANDARD;
            case CAPITAL -> limp ? CAPITAL_LIMP : CAPITAL;
            case SUPERCAPITAL, STRATEGIC -> throw DroneGrades.refuse(grade);
        };
    }
}
