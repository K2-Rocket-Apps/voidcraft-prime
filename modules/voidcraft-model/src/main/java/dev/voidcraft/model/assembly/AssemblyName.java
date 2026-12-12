package dev.voidcraft.model.assembly;

import java.util.Optional;

/** Server-side validation for names proposed by a player. */
public final class AssemblyName {
    private AssemblyName() {}

    public static Optional<String> validate(String name) {
        if (name == null || name.isBlank() || name.length() > 64) {
            return Optional.of("Name must be 1-64 characters.");
        }
        if (!name.matches("[\\p{L}\\p{N} _.'-]+")) {
            return Optional.of("Name contains unsupported characters.");
        }
        return Optional.empty();
    }
}
