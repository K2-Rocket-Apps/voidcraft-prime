package dev.voidcraft.model.launcher;

import java.util.Objects;

/**
 * @param code the named reason
 * @param detail a human-readable detail, never used for control flow
 */
public record LauncherFault(LauncherFaultCode code, String detail) {

    public LauncherFault {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(detail, "detail");
    }
}
