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
     * @return watts: 384 light, 1,024 standard, 4,096 capital
     */
    public static int reactorCoreWatts(ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        return switch (grade) {
            case LIGHT -> 384;
            case STANDARD -> 1024;
            case CAPITAL -> 4096;
        };
    }

    /**
     * A placed storage block's declared capacity.
     *
     * @param grade the class
     * @return watt-ticks: 16 light, 32 standard, 1,024 capital
     */
    public static int storageWattTicks(ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        return switch (grade) {
            case LIGHT -> 16;
            case STANDARD -> 32;
            case CAPITAL -> 1024;
        };
    }
}
