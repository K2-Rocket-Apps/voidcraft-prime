package dev.voidcraft.model.helm;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * The server-owned control token for one ship and one actor.
 *
 * <p>Issue #13 introduced this as an explicit placeholder that minted its own ids. Issue #18
 * replaced the minting: {@code id} is now the {@code ControlLease} id the station protocol
 * issued, so the flight surface and the station protocol cannot hold different opinions about who
 * is flying. What the token still is not is a permission graph — the lease's role and the
 * permission table decide what may be requested, and this value only says which lease control is
 * currently bound to.
 *
 * <p>The server mints the id. A client that invents one cannot match a live lease. Possession of
 * the id on the wire is a claim; only the live lease on the server is authority.
 *
 * @param id the station lease id control is bound to, positive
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
