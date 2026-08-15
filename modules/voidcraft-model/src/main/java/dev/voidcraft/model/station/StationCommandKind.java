package dev.voidcraft.model.station;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * One registered command kind: its identity, the domain it asks of, and whether it coalesces.
 *
 * <p>Construction applies ADR-0002 Decision D5's name-shape guard. A kind whose action name is
 * outcome-shaped — {@code APPLY_*}, {@code INFLICT_*}, {@code DESTROY_*}, {@code BREACH_*},
 * {@code SET_HEALTH}, {@code SET_HULL}, {@code REMOVE_BLOCK}, {@code REPORT_HIT} — is refused
 * here rather than reviewed later. The record is explicit that this guard "is a lint, not a
 * proof": the real guarantee is that no module handling a command can reach an API that sets an
 * outcome, which the ADR-0002 boundary gates enforce over the whole module graph. The lint is
 * still worth having because it fails at the moment someone writes the name.
 *
 * <p>A kind exists only together with its handler. The bus refuses to start with a declared kind
 * that has no registered handler, so a kind cannot be acknowledged {@code APPLIED} by a pipeline
 * that never applied it.
 *
 * @param namespace the owning mod or system, lowercase
 * @param path the dotted command name within that namespace, lowercase
 * @param domain the subsystem this kind asks something of
 * @param disposition whether a newer envelope may supersede an older one
 */
public record StationCommandKind(
        String namespace, String path, CommandDomain domain, CommandDisposition disposition) {

    private static final Set<String> OUTCOME_PREFIXES = Set.of("apply", "inflict", "destroy", "breach");

    private static final Set<String> OUTCOME_NAMES =
            Set.of("set_health", "set_hull", "remove_block", "report_hit");

    public StationCommandKind {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(domain, "domain");
        Objects.requireNonNull(disposition, "disposition");
        requireIdentifier(namespace, "namespace");
        requireIdentifier(path, "path");
        requireRequestShapedName(namespace, path);
    }

    /**
     * The canonical {@code namespace:path} identifier.
     *
     * @return the identifier
     */
    public String id() {
        return namespace + ":" + path;
    }

    /**
     * Whether a newer envelope of this kind may replace an undrained older one.
     *
     * @return true for idempotent desired state
     */
    public boolean coalesces() {
        return disposition == CommandDisposition.DESIRED_STATE;
    }

    private static void requireRequestShapedName(String namespace, String path) {
        List<String> segments = List.of(path.split("\\.", -1));
        String action = segments.get(segments.size() - 1);
        if (OUTCOME_NAMES.contains(action)) {
            throw new IllegalArgumentException(
                    "command kind " + namespace + ":" + path + " names an outcome, not a request");
        }
        for (String prefix : OUTCOME_PREFIXES) {
            if (action.equals(prefix) || action.startsWith(prefix + "_")) {
                throw new IllegalArgumentException(
                        "command kind " + namespace + ":" + path + " names an outcome, not a request");
            }
        }
    }

    private static void requireIdentifier(String value, String field) {
        if (value.isEmpty() || value.length() > 64) {
            throw new IllegalArgumentException(
                    "command kind " + field + " must be 1..64 characters, got " + value.length());
        }
        if (!value.equals(value.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("command kind " + field + " must be lowercase: " + value);
        }
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            boolean allowed = (character >= 'a' && character <= 'z')
                    || (character >= '0' && character <= '9')
                    || character == '_'
                    || character == '.';
            if (!allowed) {
                throw new IllegalArgumentException(
                        "command kind " + field + " has an illegal character: " + value);
            }
        }
        if (value.startsWith(".") || value.endsWith(".") || value.contains("..")) {
            throw new IllegalArgumentException("command kind " + field + " has an empty segment: " + value);
        }
    }

    @Override
    public String toString() {
        return id();
    }
}
