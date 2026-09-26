package dev.voidcraft.application.damage;

import dev.voidcraft.model.ship.ShipKey;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Damage claims that trusted server state registers in memory for ships it created itself.
 *
 * <p>The server's claim file is the operator's, and nothing that runs inside the server may write
 * it. A developer scenario, though, creates its own ships and has to say who may shoot at them, and
 * the only alternative to this is rewriting {@code damage-claims.txt} under the operator — which is
 * what Issue #171's live rig did, and what a one-command scenario must not do to a world a player
 * actually owns. So a scope (one scenario run) grants a claim per ship it made, the policy consults
 * those grants before the file, and revoking the scope removes every one of them at once.
 *
 * <p>A grant is refused for a ship the file already claims. The two sources never both speak for
 * one ship, so there is no precedence rule to get wrong: a scoped ship is judged by its scope, and
 * every other ship exactly as before. Nothing here widens who may hit a ship the operator claimed.
 *
 * <p>Bounded, and thread-safe for the one writer and many readers a server has: the policy reads an
 * immutable snapshot, so a hit resolved on a worker never sees half a grant.
 */
public final class ScopedDamageClaims {

    /** How many ships all scopes together may claim. A scenario creates a handful. */
    public static final int MAX_SCOPED_SHIPS = 64;

    private volatile Map<ShipKey, Scoped> grants = Map.of();

    /**
     * Claims one ship on behalf of a scope.
     *
     * @param scope who is granting, revoked together by {@link #revokeScope}
     * @param ship the ship being claimed, which the scope created
     * @param claim who may damage it
     * @param fileClaims the operator's configured claims, which a grant may never shadow
     * @throws IllegalStateException when the file already claims the ship, another scope does, or
     *     the bound is reached
     */
    public synchronized void grant(String scope, ShipKey ship, DamageClaim claim, DamageClaimRegistry fileClaims) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(claim, "claim");
        Objects.requireNonNull(fileClaims, "fileClaims");
        if (fileClaims.claimOf(ship).isPresent()) {
            throw new IllegalStateException("ship#" + ship.value()
                    + " is already claimed in the server's damage-claims file; a scope may not shadow it");
        }
        Scoped held = grants.get(ship);
        if (held != null && !held.scope().equals(scope)) {
            throw new IllegalStateException("ship#" + ship.value() + " is already claimed by scope " + held.scope());
        }
        if (held == null && grants.size() >= MAX_SCOPED_SHIPS) {
            throw new IllegalStateException("at most " + MAX_SCOPED_SHIPS + " ships may hold scoped claims");
        }
        Map<ShipKey, Scoped> next = new LinkedHashMap<>(grants);
        next.put(ship, new Scoped(scope, claim));
        grants = Map.copyOf(next);
    }

    /**
     * Removes every claim a scope granted.
     *
     * @param scope the scope
     * @return how many claims were removed
     */
    public synchronized int revokeScope(String scope) {
        Objects.requireNonNull(scope, "scope");
        Map<ShipKey, Scoped> next = new LinkedHashMap<>(grants);
        int before = next.size();
        next.values().removeIf(held -> held.scope().equals(scope));
        grants = Map.copyOf(next);
        return before - next.size();
    }

    /**
     * The scoped claim on a ship, if a scope holds one.
     *
     * @param ship the ship
     * @return the claim
     */
    public Optional<DamageClaim> claimOf(ShipKey ship) {
        Scoped held = grants.get(Objects.requireNonNull(ship, "ship"));
        return held == null ? Optional.empty() : Optional.of(held.claim());
    }

    /**
     * How many ships currently hold a scoped claim, for diagnostics and leak tests.
     *
     * @return the count
     */
    public int size() {
        return grants.size();
    }

    private record Scoped(String scope, DamageClaim claim) {
    }
}
