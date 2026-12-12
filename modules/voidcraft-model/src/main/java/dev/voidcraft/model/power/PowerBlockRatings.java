package dev.voidcraft.model.power;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * The declared capacity a placed reactor core or storage block authors in each class (Issue #271,
 * ADR-0070).
 *
 * <p>The standard column is exactly what the one reactor core and one storage block authored
 * before classes existed; {@code PowerDiscoveryRules} reads it from here, so what a placed block
 * declares and what its tooltip quotes cannot drift apart. A light or capital core also runs its
 * own {@link ReactorProfile} — see {@link ReactorTuning#profileFor(int, ComponentGrade)} — which is
 * what makes its declared output coolable at 100%.
 */
public final class PowerBlockRatings {

    private PowerBlockRatings() {
    }

    /**
     * A placed reactor core's declared generation.
     *
     * @param grade the class
     * @return watts: 384 light, 1,024 standard, 4,096 capital, 16,384 supercapital, 65,536 strategic
     */
    public static int reactorCoreWatts(ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        return switch (grade) {
            case LIGHT -> 384;
            case STANDARD -> 1024;
            case CAPITAL -> 4096;
            case SUPERCAPITAL -> 16_384;
            case STRATEGIC -> 65_536;
        };
    }

    /**
     * A placed storage block's declared capacity.
     *
     * @param grade the class
     * @return watt-ticks: 16 light, 32 standard, 1,024 capital, 8,192 supercapital, 65,536 strategic
     */
    public static int storageWattTicks(ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        return switch (grade) {
            case LIGHT -> 16;
            case STANDARD -> 32;
            case CAPITAL -> 1024;
            case SUPERCAPITAL -> 8_192;
            case STRATEGIC -> 65_536;
        };
    }

    /**
     * What one conducting conduit cell of a class adds to its network's carrying rating above a plain conduit's
     * ({@code ReactorTuning.conduitRatingWatts}, 32 W shipped) (ADR-0174 D7): zero for the plain conduit, 480 for
     * a supercapital trunk (512 W a cell) and 2,016 for a strategic one (2,048 W a cell). The trunk is built in
     * standard, supercapital and strategic only; a heavier trunk is what a 100 kW plant needs, so it needs
     * thousands fewer cells than plain conduit would.
     *
     * @param grade the conduit's class
     * @return watts above a plain conduit's rating
     */
    public static int conduitRatingBonusWatts(ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        return switch (grade) {
            case STANDARD -> 0;
            case SUPERCAPITAL -> 480;
            case STRATEGIC -> 2_016;
            case LIGHT, CAPITAL -> throw new IllegalArgumentException("no " + grade + " power trunk is built");
        };
    }
}
