package dev.voidcraft.model.power;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * The declared capacity a placed reactor core or storage block authors in each class (Issue #271,
 * ADR-0070).
 *
 * <p>The standard reactor core is exactly what the one reactor core authored before classes
 * existed; a storage block holds 100 ticks of its class's core since ADR-0016 Amendment 1, and a
 * battery saved at its old size is read at the new one ({@link #currentStorageCapacity}).
 * {@code PowerDiscoveryRules} reads both from here, so what a placed block
 * declares and what its tooltip quotes cannot drift apart. A light or capital core also runs its
 * own {@link ReactorProfile} — see {@link ReactorTuning#profileFor(int, ComponentGrade)} — which is
 * what makes its declared output coolable at 100%.
 */
public final class PowerBlockRatings {

    private static final int STORAGE_TICKS = 100;
    private static final int CHARGE_DIVISOR = 1_000;
    private static final int LIFE_SUPPORT_RESERVE_PERCENT = 20;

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
     * @return watt-ticks at the same class's reactor rating for five seconds
     */
    public static int storageWattTicks(ComponentGrade grade) {
        return reactorCoreWatts(grade) * STORAGE_TICKS;
    }

    /** Upgrades an original stock battery's rating without changing its stored energy. */
    public static int currentStorageCapacity(ComponentGrade grade, int capacity) {
        int legacy = switch (grade) {
            case LIGHT -> 16;
            case STANDARD -> 32;
            case CAPITAL -> 1_024;
            case SUPERCAPITAL -> 8_192;
            case STRATEGIC -> 65_536;
        };
        return capacity == legacy ? storageWattTicks(grade) : capacity;
    }

    /** Watt limit for charging a ship battery. Custom storage ratings retain the original behavior. */
    public static int storageChargeWatts(int capacity) {
        return stockBattery(capacity) ? (capacity + CHARGE_DIVISOR / 2) / CHARGE_DIVISOR : capacity;
    }

    /** Watt limit for discharging a ship battery. */
    public static int storageDischargeWatts(int capacity) {
        return stockBattery(capacity) ? capacity / STORAGE_TICKS : capacity;
    }

    /** Stored watt-ticks held back for attached life support units. */
    public static int lifeSupportReserve(int capacity) {
        return stockBattery(capacity) ? capacity / 100 * LIFE_SUPPORT_RESERVE_PERCENT : 0;
    }

    private static boolean stockBattery(int capacity) {
        return capacity == storageWattTicks(ComponentGrade.LIGHT)
                || capacity == storageWattTicks(ComponentGrade.STANDARD)
                || capacity == storageWattTicks(ComponentGrade.CAPITAL)
                || capacity == storageWattTicks(ComponentGrade.SUPERCAPITAL)
                || capacity == storageWattTicks(ComponentGrade.STRATEGIC);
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
