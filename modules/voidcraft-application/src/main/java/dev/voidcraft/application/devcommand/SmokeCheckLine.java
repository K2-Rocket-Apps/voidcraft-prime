package dev.voidcraft.application.devcommand;

import java.util.Objects;

/**
 * One formatted line of a {@code smoke run} report.
 *
 * @param passed whether this check passed
 * @param text the human-readable line, already formatted (for example {@code "[PASS] fixture present"})
 */
public record SmokeCheckLine(boolean passed, String text) {

    public SmokeCheckLine {
        Objects.requireNonNull(text, "text");
    }
}
