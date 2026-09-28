package dev.voidcraft.application.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.tractor.TractorProtection;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0072 D9: a tractor asks the server's one damage protection policy, with the station's own
 * principal, and reads only "protection unconfigured" as permission, because a tractor damages
 * nothing.
 */
class TractorProtectionPoliciesTest {

    private static final ShipHandle SOURCE = new ShipHandle(new ShipKey(1L), new ShipEpoch(1L));
    private static final ShipHandle TARGET = new ShipHandle(new ShipKey(2L), new ShipEpoch(1L));
    private static final Optional<DamageProvenance> CREW =
            Optional.of(new DamageProvenance(new ActorKey(77L), SOURCE.ship(), Optional.empty()));

    @Test
    @DisplayName("the probe is a harmless hit on the target carrying the crew's own principal")
    void theProbeIsAZeroEnergyHitWithThePrincipal() {
        List<DamageHit> asked = new ArrayList<>();
        TractorProtection protection = TractorProtectionPolicies.nonDamaging(hit -> {
            asked.add(hit);
            return ProtectionVerdict.ALLOW;
        });

        assertEquals(Optional.empty(), protection.refusal(SOURCE, TARGET, CREW));

        assertEquals(1, asked.size());
        DamageHit probe = asked.get(0);
        assertEquals(TARGET, probe.ship(), "the ship asked about is the one the beam would hold");
        assertEquals(0, probe.energy(), "a tractor probe carries no energy");
        assertEquals(CREW, probe.provenance(), "the principal the station handler minted, unchanged");
        assertEquals(TractorProtectionPolicies.CAUSE, probe.causeRef(), "an audit can tell a tractor from a gun");
    }

    @Test
    @DisplayName("an unconfigured policy allows a tractor; every other refusal is kept with its reason")
    void onlyUnconfiguredIsReadAsPermission() {
        assertEquals(Optional.empty(), TractorProtectionPolicies.nonDamaging(
                        ProtectionPolicy.denyAll(DamageProtectionPolicies.UNCONFIGURED_REASON))
                .refusal(SOURCE, TARGET, CREW));
        for (String reason : List.of(DamageProtectionPolicies.CLAIM_DENIED_REASON,
                DamageProtectionPolicies.UNKNOWN_ATTACKER_REASON, DamageProtectionPolicies.UNKNOWN_CLAIM_REASON,
                "CLAIMS_FILE_INVALID")) {
            assertEquals(Optional.of(reason),
                    TractorProtectionPolicies.nonDamaging(ProtectionPolicy.denyAll(reason))
                            .refusal(SOURCE, TARGET, CREW),
                    reason + " must still refuse a tractor");
        }
    }

    @Test
    @DisplayName("the production default (no claims at all) lets a tractor engage")
    void theProductionDefaultAllowsTractors() {
        assertEquals(Optional.empty(), TractorProtectionPolicies.nonDamaging(
                DamageProtectionPolicies.productionDefault()).refusal(SOURCE, TARGET, CREW));
    }

    @Test
    @DisplayName("a claim decides a tractor as it decides a hit: its owner may, a stranger may not")
    void aClaimDecidesTractorsAsItDecidesHits() {
        DamageClaimRegistry claims = new DamageClaimRegistry();
        claims.replace(java.util.Map.of(TARGET.ship(), new DamageClaim(new ActorKey(77L), java.util.Set.of())));
        TractorProtection protection = TractorProtectionPolicies.nonDamaging(
                DamageProtectionPolicies.configured(claims));

        assertEquals(Optional.empty(), protection.refusal(SOURCE, TARGET, CREW));
        Optional<DamageProvenance> stranger =
                Optional.of(new DamageProvenance(new ActorKey(78L), SOURCE.ship(), Optional.empty()));
        assertEquals(Optional.of(DamageProtectionPolicies.CLAIM_DENIED_REASON),
                protection.refusal(SOURCE, TARGET, stranger));
        assertEquals(Optional.of(DamageProtectionPolicies.UNKNOWN_ATTACKER_REASON),
                protection.refusal(SOURCE, TARGET, Optional.empty()), "an unattributed engage is refused");
    }
}
