package dev.voidcraft.model.helm;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * A temporary server-owned control token for one ship and one actor.
 *
 * <p><b>This is an explicit placeholder for Issue #18.</b> It is not a station lease, not a
 * permission graph, and not a bypass of the future shared command protocol. It exists so Issue
 * #13 can refuse intent that does not hold a server-issued token, transfer control, and drop it
 * on disconnect or unload, without pretending those rules are the finished bridge protocol.
 *
 * <p>The server mints the id. A client that invents one cannot match a live grant. Possession of
 * the id on the wire is a claim; only the live grant on the server is authority.
 *
 * @param id the server-issued token id, positive
 * @param ship the ship the token controls
 * @param holder the authenticated actor the server granted
 * @param issuedAt the tick the grant happened
 */
public record ControlToken(long id, ShipKey ship, ActorKey holder, TickStamp issuedAt) {

    public ControlToken {
        if (id <= 0L) {
            throw new IllegalArgumentException("control token id must be positive, got " + id);
        }
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(holder, "holder");
        Objects.requireNonNull(issuedAt, "issuedAt");
    }
}
