package dev.voidcraft.model.assembly;

import java.util.List;
import java.util.Objects;

/** An immutable, server-produced view of an assembly candidate. */
public record AssemblySummary(String name, int blocks, int width, int height, int length,
        boolean helm, boolean engines, boolean power, boolean lifeSupport,
        boolean assemblyAllowed, boolean flightReady, List<String> warnings) {
    /** Block state after a scan: 2 ready, 3 warning, 4 blocked. */
    public int status() {
        return !assemblyAllowed ? 4 : flightReady && warnings.isEmpty() ? 2 : 3;
    }

    public AssemblySummary {
        Objects.requireNonNull(name, "name");
        warnings = List.copyOf(warnings);
        if (AssemblyName.validate(name).isPresent() || blocks < 0 || width < 0 || height < 0 || length < 0
                || warnings.size() > 16 || warnings.stream().anyMatch(s -> s.length() > 256)) {
            throw new IllegalArgumentException("Invalid assembly summary");
        }
    }
}
