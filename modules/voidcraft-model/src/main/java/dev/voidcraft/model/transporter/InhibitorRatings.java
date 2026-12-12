package dev.voidcraft.model.transporter;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/** A transport inhibitor's ratings by class (plan section 5.8, PROPOSED): its watts and its reach in rooms. */
public final class InhibitorRatings {

    private InhibitorRatings() {
    }

    /**
     * @param grade its class
     * @return what it draws while it is on: 60, 150, 400, 800 or 1,600 W
     */
    public static int watts(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT -> 60;
            case STANDARD -> 150;
            case CAPITAL -> 400;
            case SUPERCAPITAL -> 800;
            case STRATEGIC -> 1_600;
        };
    }

    /**
     * @param grade its class
     * @return how many rooms beyond its own it protects, by the topology's connections: 0, 1, 2, 3 or 4
     */
    public static int reach(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT -> 0;
            case STANDARD -> 1;
            case CAPITAL -> 2;
            case SUPERCAPITAL -> 3;
            case STRATEGIC -> 4;
        };
    }
}
