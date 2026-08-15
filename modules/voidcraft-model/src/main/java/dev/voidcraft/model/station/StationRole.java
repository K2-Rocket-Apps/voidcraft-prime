package dev.voidcraft.model.station;

import java.util.Locale;
import java.util.Objects;

/**
 * A crew role identity: what a station is for, not who is sitting at it.
 *
 * <p>The identity is a namespaced string rather than an enum constant so a later issue — or an
 * add-on — can mint a role without editing this module. Issue #18's acceptance criterion is that
 * layouts are extensible "without hard-coded ship rooms"; an enum would have made the six roles
 * this issue names the only roles that can ever exist, which is the opposite of that.
 *
 * <p>A role is not a permission. {@link StationPermissions} maps a role to the
 * {@link CommandDomain}s it may request, and a {@link ControlLease} is what turns a permitted
 * request into an admitted one. Holding the role alone grants nothing.
 *
 * @param namespace the owning mod or system, lowercase
 * @param path the role name within that namespace, lowercase
 */
public record StationRole(String namespace, String path) {

    public StationRole {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(path, "path");
        requireIdentifier(namespace, "namespace");
        requireIdentifier(path, "path");
    }

    /**
     * Parses a {@code namespace:path} identifier.
     *
     * @param id the identifier
     * @return the role
     */
    public static StationRole parse(String id) {
        Objects.requireNonNull(id, "id");
        int separator = id.indexOf(':');
        if (separator < 0 || id.indexOf(':', separator + 1) >= 0) {
            throw new IllegalArgumentException("station role must be namespace:path, got " + id);
        }
        return new StationRole(id.substring(0, separator), id.substring(separator + 1));
    }

    /**
     * The canonical {@code namespace:path} identifier.
     *
     * @return the identifier
     */
    public String id() {
        return namespace + ":" + path;
    }

    private static void requireIdentifier(String value, String field) {
        if (value.isEmpty() || value.length() > 64) {
            throw new IllegalArgumentException(
                    "station role " + field + " must be 1..64 characters, got " + value.length());
        }
        if (!value.equals(value.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("station role " + field + " must be lowercase: " + value);
        }
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            boolean allowed = (character >= 'a' && character <= 'z')
                    || (character >= '0' && character <= '9')
                    || character == '_'
                    || character == '.'
                    || character == '-';
            if (!allowed) {
                throw new IllegalArgumentException(
                        "station role " + field + " has an illegal character: " + value);
            }
        }
    }

    @Override
    public String toString() {
        return id();
    }
}
