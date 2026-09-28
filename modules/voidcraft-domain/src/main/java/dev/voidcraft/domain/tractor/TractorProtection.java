package dev.voidcraft.domain.tractor;

import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.Optional;

/**
 * Whether the server's protection policy lets one ship's crew put a beam on another (ADR-0072 D9).
 *
 * <p>Asked once, at engage, with the attacking principal a station handler minted; a refusal is
 * {@code TARGET_PROTECTED}. The domain holds only this question. What counts as protected is the
 * application's decision, composed from the same configured {@code ProtectionPolicy} damage uses, so
 * a claimed ship's owner decides tractors as well as hits — see {@code TractorProtectionPolicies}.
 */
@FunctionalInterface
public interface TractorProtection {

    /** Refuses everything: the fail-closed default of a system nobody configured. */
    TractorProtection DENY_ALL = (source, target, principal) -> Optional.of("PROTECTION_NOT_WIRED");

    /**
     * Whether an engage is refused.
     *
     * @param source the ship whose emitter would latch
     * @param target the ship it would latch onto
     * @param principal who asked, when a station handler minted one
     * @return the policy's reason token when refused, empty when allowed
     */
    Optional<String> refusal(ShipHandle source, ShipHandle target, Optional<DamageProvenance> principal);
}
