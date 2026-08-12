package dev.voidcraft.model.space;

/**
 * Shared validation for spatial value types.
 *
 * <p>ADR-0002 requires the game thread never to hand a physics backend a value it cannot
 * integrate. Rejecting NaN and infinity where the value is constructed is cheaper than rejecting
 * it at the bridge, and it names the line that produced it rather than the line that submitted it.
 */
final class Coordinates {

    private Coordinates() {
    }

    static void requireFinite(double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException(
                    "coordinate components must be finite, got (" + x + ", " + y + ", " + z + ")");
        }
    }

    static double length(double x, double y, double z) {
        return Math.sqrt(x * x + y * y + z * z);
    }
}
