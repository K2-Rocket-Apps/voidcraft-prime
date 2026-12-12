package dev.voidcraft.model.gravity;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * An artificial-gravity generator's field and draw by class (ADR-0079, ADR-0070).
 *
 * <p>Held in the model so the simulation and a block's tooltip quote the same numbers. A generator is
 * built in two classes. The standard one is ADR-0079's: a field 48 blocks in radius for 10 W, which is
 * what the Endeavour's two carry. The capital one reaches twice as far, 96 blocks, which is eight times
 * the volume, for four times the watts: what lets two generators on separate feeds cover every deck of
 * a zone of the USS Cosco. There is no light class; a hull too small for a standard field has no deck
 * to keep a crew on.
 */
public final class GravityFieldRatings {

    private GravityFieldRatings() {
    }

    /**
     * @param grade a class the generator is built in
     * @return how far its field reaches from its cell, in ship-local blocks
     */
    public static int radiusBlocks(ComponentGrade grade) {
        return switch (supported(grade)) {
            case CAPITAL -> 96;
            case SUPERCAPITAL -> 160;
            case STRATEGIC -> 256;
            case LIGHT, STANDARD -> 48;
        };
    }

    /**
     * @param grade a class the generator is built in
     * @return what it draws, continuously, in watts
     */
    public static int powerDrawWatts(ComponentGrade grade) {
        return switch (supported(grade)) {
            case CAPITAL -> 40;
            case SUPERCAPITAL -> 120;
            case STRATEGIC -> 320;
            case LIGHT, STANDARD -> 10;
        };
    }

    private static ComponentGrade supported(ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        if (grade == ComponentGrade.LIGHT) {
            throw new IllegalArgumentException("a gravity generator is not built in the light class");
        }
        return grade;
    }
}
