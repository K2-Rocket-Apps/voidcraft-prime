package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.application.time.SimulationClock;
import dev.voidcraft.application.time.SimulationTimescale;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code /voidcraftdev timescale [<scale>|reset]}: reads and changes the live
 * {@link SimulationClock} (ADR-0059).
 */
final class DevTimescale {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-dev-commands");

    private DevTimescale() {
    }

    static List<String> query(SimulationClock clock) {
        return describe(clock.scale(), null);
    }

    static List<String> set(SimulationClock clock, String text) {
        SimulationTimescale next;
        try {
            next = SimulationTimescale.parse(text);
        } catch (IllegalArgumentException invalid) {
            throw new DevCommandException(invalid.getMessage());
        }
        return apply(clock, next);
    }

    static List<String> reset(SimulationClock clock) {
        return apply(clock, SimulationTimescale.NORMAL);
    }

    private static List<String> apply(SimulationClock clock, SimulationTimescale next) {
        Objects.requireNonNull(clock, "clock");
        SimulationTimescale previous = clock.set(next);
        if (!previous.equals(next)) {
            LOGGER.warn("Voidcraft simulation timescale changed from {} to {} by a developer command",
                    previous, next);
        }
        return describe(next, previous);
    }

    private static List<String> describe(SimulationTimescale scale, SimulationTimescale previous) {
        List<String> lines = new ArrayList<>(2);
        lines.add("Voidcraft simulation timescale: " + scale
                + (previous == null || previous.equals(scale) ? "" : " (was " + previous + ")"));
        if (!scale.isNormal()) {
            int divisor = gcd(scale.thousandths(), SimulationTimescale.MAX_THOUSANDTHS);
            lines.add("Voidcraft systems step on " + scale.thousandths() / divisor + " in "
                    + SimulationTimescale.MAX_THOUSANDTHS / divisor + " server ticks. Minecraft, "
                    + "players and Valkyrien Skies hull motion run at normal speed.");
        }
        return lines;
    }

    private static int gcd(int a, int b) {
        return b == 0 ? a : gcd(b, a % b);
    }
}
