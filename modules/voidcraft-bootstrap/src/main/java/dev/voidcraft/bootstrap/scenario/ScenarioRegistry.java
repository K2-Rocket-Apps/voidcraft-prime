package dev.voidcraft.bootstrap.scenario;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/** The scenarios a server offers, by command-line name. */
public final class ScenarioRegistry {

    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9-]{1,31}");

    /** Names the command tree uses itself, which no scenario may take. */
    private static final List<String> RESERVED = List.of("list", "stop", "status");

    private final Map<String, ScenarioDefinition> definitions = new LinkedHashMap<>();

    /**
     * Adds a scenario.
     *
     * @param definition the scenario
     * @return this registry
     */
    public ScenarioRegistry register(ScenarioDefinition definition) {
        Objects.requireNonNull(definition, "definition");
        if (!ID.matcher(definition.id()).matches() || RESERVED.contains(definition.id())) {
            throw new IllegalArgumentException("not a usable scenario id: " + definition.id());
        }
        List<ScenarioRole> roles = definition.roles();
        if (!roles.isEmpty() && !definition.ships().isEmpty()) {
            throw new IllegalArgumentException("scenario " + definition.id() + " offers both a ship and a cast");
        }
        if (roles.size() > ScenarioRole.MAX_ROLES) {
            throw new IllegalArgumentException("scenario " + definition.id() + " casts " + roles.size()
                    + " roles; at most " + ScenarioRole.MAX_ROLES);
        }
        if (roles.stream().map(ScenarioRole::id).distinct().count() != roles.size()) {
            throw new IllegalArgumentException("scenario " + definition.id() + " names a role twice");
        }
        if (definitions.putIfAbsent(definition.id(), definition) != null) {
            throw new IllegalArgumentException("scenario " + definition.id() + " is already registered");
        }
        return this;
    }

    /**
     * @param id a command-line name
     * @return the scenario
     */
    public Optional<ScenarioDefinition> find(String id) {
        return Optional.ofNullable(definitions.get(id));
    }

    /** @return every scenario, in registration order */
    public List<ScenarioDefinition> all() {
        return List.copyOf(definitions.values());
    }
}
