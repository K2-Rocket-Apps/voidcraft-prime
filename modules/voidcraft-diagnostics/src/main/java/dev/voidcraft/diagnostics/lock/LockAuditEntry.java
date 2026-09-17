package dev.voidcraft.diagnostics.lock;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/**
 * One record that a permitted operator read the locks a ship's crew holds.
 *
 * <p>The trail exists for the same reason {@code KnowledgeAuditEntry}'s does: this inspector's
 * whole purpose is to disclose what the confidentiality boundary otherwise withholds — here, which
 * ship every seat aboard a hull has a solution on. A capability that can answer "who is about to
 * shoot at whom" and leaves no trace is indistinguishable from a backdoor, however the permission
 * check is spelled.
 *
 * <p>{@code disclosed} is what the read actually returned, not what the ship held. An entry that
 * recorded the true count would claim a disclosure the operator never received, and the point of
 * the trail is to be an accurate record of what left the server.
 *
 * @param principal the operator
 * @param ship the hull whose crew's locks were read
 * @param tick when
 * @param disclosed how many lock rows were returned
 */
public record LockAuditEntry(String principal, ShipKey ship, long tick, int disclosed) {

    public LockAuditEntry {
        Objects.requireNonNull(principal, "principal");
        Objects.requireNonNull(ship, "ship");
        if (tick < 0L || disclosed < 0) {
            throw new IllegalArgumentException("audit values must not be negative");
        }
    }
}
