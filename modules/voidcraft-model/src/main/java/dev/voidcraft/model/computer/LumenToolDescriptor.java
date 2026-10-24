package dev.voidcraft.model.computer;

import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.station.CommandDomain;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What a model is told about one tool (ADR-0136 D5).
 *
 * @param name the tool's name, lower snake case, unique in the registry
 * @param description what it does and when to use it, written for a model
 * @param kind whether it reads or acts
 * @param anyOf the command domains, any one of which the caller's seat must hold; empty when none is needed
 * @param requiresSeat whether the caller must hold a live station session (every action does)
 * @param parameters the JSON schema of its arguments, built with {@link ToolSchema}
 */
public record LumenToolDescriptor(String name, String description, LumenToolKind kind, Set<CommandDomain> anyOf,
        boolean requiresSeat, JsonValue.Obj parameters) {

    /** The longest name a provider is reliably given. */
    public static final int MAX_NAME_CHARS = 48;

    /** The longest description sent to a model. */
    public static final int MAX_DESCRIPTION_CHARS = 700;

    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]{1,47}");

    public LumenToolDescriptor {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(anyOf, "anyOf");
        Objects.requireNonNull(parameters, "parameters");
        if (!NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("tool name must be lower snake case, 2..48 characters: " + name);
        }
        if (description.isBlank() || description.length() > MAX_DESCRIPTION_CHARS) {
            throw new IllegalArgumentException("tool description must be 1.." + MAX_DESCRIPTION_CHARS + " characters");
        }
        if (kind == LumenToolKind.ACTION && !requiresSeat) {
            throw new IllegalArgumentException("an action always needs the caller's own seat: " + name);
        }
        if (!"object".equals(parameters.string("type").orElse(""))) {
            throw new IllegalArgumentException("tool parameters must be an object schema: " + name);
        }
        anyOf = anyOf.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(anyOf));
    }
}
