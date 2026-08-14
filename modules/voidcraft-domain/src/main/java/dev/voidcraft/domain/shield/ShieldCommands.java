package dev.voidcraft.domain.shield;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldFault;
import dev.voidcraft.model.shield.ShieldFaultCode;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldHitCause;
import dev.voidcraft.model.shield.ShieldHitPlan;
import dev.voidcraft.model.shield.ShieldHitResult;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Origin gate in front of {@link ShieldSystem}.
 *
 * <p>A CLIENT origin cannot classify a hit, claim a region, or mutate charge, collapse, geometry,
 * or emitters. The impact command has no region field: a spoofed quadrant has nowhere to live
 * except {@link #claimRegion}, which is refused for every CLIENT call.
 */
public final class ShieldCommands {

    private final ShieldSystem system;

    /**
     * @param system the authoritative banks
     */
    public ShieldCommands(ShieldSystem system) {
        this.system = Objects.requireNonNull(system, "system");
    }

    /**
     * Resolves a world-space impact if {@code origin} is allowed to classify.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param expectedFrameVersion the bound frame version
     * @param impact world impact
     * @param incoming incoming vector
     * @param normal surface normal
     * @param cause why the hit is being resolved
     * @param causeRef compact provenance
     * @return a P7 plan, or {@code UNAUTHORIZED_ORIGIN}
     */
    public ShieldResult<ShieldHitPlan> resolveImpact(
            ShieldCommandOrigin origin,
            ShipHandle ship,
            long expectedFrameVersion,
            WorldPoint impact,
            Optional<WorldVector> incoming,
            Optional<WorldVector> normal,
            ShieldHitCause cause,
            String causeRef) {
        Optional<ShieldFault> refusal = refusal(origin, ship);
        if (refusal.isPresent()) {
            return ShieldResult.unavailable(refusal.get());
        }
        return system.resolve(ship, expectedFrameVersion, impact, incoming, normal, cause, causeRef);
    }

    /**
     * Commits a P7 plan if {@code origin} is allowed to mutate.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param plan the plan
     * @param tick the committing tick
     * @return the committed hit
     */
    public ShieldResult<ShieldHitResult> commit(
            ShieldCommandOrigin origin, ShipHandle ship, ShieldHitPlan plan, TickStamp tick) {
        Optional<ShieldFault> refusal = refusal(origin, ship);
        if (refusal.isPresent()) {
            return ShieldResult.unavailable(refusal.get());
        }
        return system.commit(ship, plan, tick);
    }

    /**
     * A client-submitted claimed region. Always refused for {@link ShieldCommandOrigin#CLIENT};
     * the claimed value is not read. SERVER must classify through {@link #resolveImpact}.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param claimed the region the client wanted
     * @return {@code UNAUTHORIZED_ORIGIN}
     */
    public ShieldResult<ShieldHitPlan> claimRegion(
            ShieldCommandOrigin origin, ShipHandle ship, ShieldRegion claimed) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(claimed, "claimed");
        return ShieldResult.unavailable(ShieldFault.of(ShieldFaultCode.UNAUTHORIZED_ORIGIN, ship));
    }

    /**
     * Replaces one region's base state if {@code origin} is allowed to mutate.
     *
     * @param origin where the command came from
     * @param ship the ship
     * @param expectedRevision the revision last observed
     * @param state the new state
     * @return the updated bank
     */
    public ShieldResult<ShieldBankSnapshot> replaceRegion(
            ShieldCommandOrigin origin, ShipKey ship, long expectedRevision, ShieldRegionState state) {
        Optional<ShieldFault> refusal = refusal(origin);
        if (refusal.isPresent()) {
            return ShieldResult.unavailable(refusal.get());
        }
        return system.replaceRegion(ship, expectedRevision, state);
    }

    /**
     * Associates emitters if {@code origin} is allowed to mutate.
     *
     * @param origin where the command came from
     * @param ship the ship
     * @param expectedRevision the revision last observed
     * @param region the face
     * @param keys emitter keys
     * @return the updated bank
     */
    public ShieldResult<ShieldBankSnapshot> setEmitters(
            ShieldCommandOrigin origin,
            ShipKey ship,
            long expectedRevision,
            ShieldRegion region,
            List<ComponentKey> keys) {
        Optional<ShieldFault> refusal = refusal(origin);
        if (refusal.isPresent()) {
            return ShieldResult.unavailable(refusal.get());
        }
        return system.setEmitters(ship, expectedRevision, region, keys);
    }

    /**
     * Replaces geometry if {@code origin} is allowed to mutate.
     *
     * @param origin where the command came from
     * @param ship the ship
     * @param expectedRevision the revision last observed
     * @param geometry the new box
     * @return the updated bank
     */
    public ShieldResult<ShieldBankSnapshot> setGeometry(
            ShieldCommandOrigin origin, ShipKey ship, long expectedRevision, ShieldFieldGeometry geometry) {
        Optional<ShieldFault> refusal = refusal(origin);
        if (refusal.isPresent()) {
            return ShieldResult.unavailable(refusal.get());
        }
        return system.setGeometry(ship, expectedRevision, geometry);
    }

    private static Optional<ShieldFault> refusal(ShieldCommandOrigin origin) {
        Objects.requireNonNull(origin, "origin");
        if (origin == ShieldCommandOrigin.CLIENT) {
            return Optional.of(ShieldFault.of(ShieldFaultCode.UNAUTHORIZED_ORIGIN));
        }
        return Optional.empty();
    }

    private static Optional<ShieldFault> refusal(ShieldCommandOrigin origin, ShipHandle ship) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        if (origin == ShieldCommandOrigin.CLIENT) {
            return Optional.of(ShieldFault.of(ShieldFaultCode.UNAUTHORIZED_ORIGIN, ship));
        }
        return Optional.empty();
    }
}
