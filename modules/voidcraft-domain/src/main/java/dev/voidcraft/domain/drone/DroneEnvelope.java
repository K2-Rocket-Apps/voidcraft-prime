package dev.voidcraft.domain.drone;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;

/** Swept solid-cube bounds in blocks, measured at 30 Hz in the Blockbench flight-bounds verification. */
enum DroneEnvelope {
    LIGHT(ComponentGrade.LIGHT, false, .91), STANDARD(ComponentGrade.STANDARD, false, 1.23),
    CAPITAL(ComponentGrade.CAPITAL, false, 2.68), LIGHT_LIMP(ComponentGrade.LIGHT, true, .91),
    STANDARD_LIMP(ComponentGrade.STANDARD, true, 1.23), CAPITAL_LIMP(ComponentGrade.CAPITAL, true, 2.68);

    final double radius;
    final double below;
    final double above;
    final double workingRadius;
    final List<BlockCell> footprint;

    DroneEnvelope(ComponentGrade grade, boolean limp, double workingRadius) {
        DroneAirframeBounds body = DroneAirframeBounds.of(grade, limp);
        this.radius = body.radius();
        this.below = body.below();
        this.above = body.above();
        this.workingRadius = workingRadius;
        List<BlockCell> cells = new ArrayList<>();
        for (int x = (int) Math.floor(.5 - radius); x <= Math.floor(.5 + radius); x++) {
            for (int z = (int) Math.floor(.5 - radius); z <= Math.floor(.5 + radius); z++) {
                double dx = Math.max(0, Math.abs(x) - .5), dz = Math.max(0, Math.abs(z) - .5);
                if (dx * dx + dz * dz >= radius * radius) {
                    continue;
                }
                for (int y = (int) Math.floor(.5 - below); y <= Math.floor(.5 + above); y++) {
                    cells.add(new BlockCell(x, y, z));
                }
            }
        }
        this.footprint = List.copyOf(cells);
    }

    static DroneEnvelope of(ComponentGrade grade, boolean limp) {
        return switch (grade) {
            case LIGHT -> limp ? LIGHT_LIMP : LIGHT;
            case STANDARD -> limp ? STANDARD_LIMP : STANDARD;
            case CAPITAL -> limp ? CAPITAL_LIMP : CAPITAL;
            case SUPERCAPITAL, STRATEGIC -> throw dev.voidcraft.model.drone.DroneGrades.refuse(grade);
        };
    }

    double workDistance(int normalY) {
        double nominal = this == LIGHT ? 1 : 2;
        double extent = normalY > 0 ? below : normalY < 0 ? above : radius;
        return Math.max(nominal, .53 + extent);
    }
}
