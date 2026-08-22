package dev.voidcraft.model.pointdefense;

import java.util.Objects;

/**
 * A recoverable point-defense command failure. Mirrors {@code dev.voidcraft.model.launcher.LauncherFault}
 * exactly: a code and a human-readable detail never used for control flow.
 *
 * @param code the named reason
 * @param detail a human-readable detail, never used for control flow
 */
public record PointDefenseFault(PointDefenseFaultCode code, String detail) {

    public PointDefenseFault {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(detail, "detail");
    }
}
