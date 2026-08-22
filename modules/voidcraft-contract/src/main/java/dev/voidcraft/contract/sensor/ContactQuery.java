package dev.voidcraft.contract.sensor;

import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.KnowledgeField;
import java.util.Objects;
import java.util.Set;

/**
 * A client's request for detail about one contact it already holds.
 *
 * <p>ADR-0003 keeps query and response out of the six replication classes: it is a bounded
 * request/response channel with its own permission, rate, and staleness handling. This is its
 * request half.
 *
 * <p>It carries no observer. ADR-0002 Decision D5 is explicit that identity is never taken from a
 * wire envelope, so the server resolves the observer from the authenticated session and a query
 * that named one would be offering somewhere to put a forged claim.
 *
 * @param token the contact the client believes it holds
 * @param requested which fields it wants, non-empty and capped by the field vocabulary
 * @param acknowledgedVersion the knowledge version the client last applied, non-negative
 */
public record ContactQuery(
        ContactToken token, Set<KnowledgeField> requested, long acknowledgedVersion) {

    /** The most fields one query may ask for; a query is a detail request, not a bulk export. */
    public static final int MAXIMUM_REQUESTED_FIELDS = 16;

    public ContactQuery {
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(requested, "requested");
        requested = Set.copyOf(requested);
        if (requested.isEmpty()) {
            throw new IllegalArgumentException("a query must name at least one field");
        }
        if (requested.size() > MAXIMUM_REQUESTED_FIELDS) {
            throw new IllegalArgumentException(
                    "a query may name at most " + MAXIMUM_REQUESTED_FIELDS + " fields, got "
                            + requested.size());
        }
        if (acknowledgedVersion < 0L) {
            throw new IllegalArgumentException("acknowledged version must not be negative");
        }
    }
}
