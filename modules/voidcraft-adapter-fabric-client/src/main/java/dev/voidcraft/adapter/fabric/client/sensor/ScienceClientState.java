package dev.voidcraft.adapter.fabric.client.sensor;

import dev.voidcraft.contract.sensor.ScienceProjection;
import java.util.Objects;
import java.util.Optional;

/** Client-thread store of this player's own last-received Science picture. */
public final class ScienceClientState {

    private static Optional<ScienceProjection> current = Optional.empty();

    private ScienceClientState() {
    }

    public static void accept(ScienceProjection report) {
        current = Optional.of(Objects.requireNonNull(report, "report"));
    }

    public static Optional<ScienceProjection> current() {
        return current;
    }

    public static void reset() {
        current = Optional.empty();
    }
}
