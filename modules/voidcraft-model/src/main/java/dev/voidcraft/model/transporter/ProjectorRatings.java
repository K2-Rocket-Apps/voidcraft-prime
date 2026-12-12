package dev.voidcraft.model.transporter;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * A holographic projector table's class (plan section 5.7): its draw and the hologram volume it fills above itself.
 *
 * @param watts what it draws while it shows a console's hologram (PROPOSED: 40 STANDARD, 90 CAPITAL)
 * @param width the volume's width and depth, cells
 * @param height the volume's height, cells
 * @param minimumLod the coarsest level of detail it draws at, 0 the finest
 */
public record ProjectorRatings(int watts, int width, int height, int minimumLod) {

    /** How far from a transporter console a table binds to it, cells, the larger of the axis distances. */
    public static final int BINDING_REACH = 8;
    /** The clear cells a table needs above it for its hologram. */
    public static final int CLEAR_ABOVE = 3;

    public ProjectorRatings {
        if (watts <= 0 || width <= 0 || height <= 0 || minimumLod < 0) {
            throw new IllegalArgumentException("a table draws watts and fills a volume");
        }
    }

    /**
     * @param grade a table's class
     * @return its ratings: STANDARD 40 W and 3 by 3 by 2, CAPITAL 90 W and 3 by 3 by 3 at a finer level of detail
     */
    public static ProjectorRatings of(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case CAPITAL -> new ProjectorRatings(90, 3, 3, 0);
            // ADR-0174: the same finest-detail volume as capital, held at a higher draw for its denser hologram.
            case SUPERCAPITAL -> new ProjectorRatings(160, 3, 3, 0);
            case STRATEGIC -> new ProjectorRatings(280, 3, 3, 0);
            case LIGHT, STANDARD -> new ProjectorRatings(40, 3, 2, 1);
        };
    }
}
