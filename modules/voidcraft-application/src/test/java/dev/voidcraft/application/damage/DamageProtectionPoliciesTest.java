package dev.voidcraft.application.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DamageProtectionPoliciesTest {

    @Test
    void configuredClaimsEntitleOnlyTheCurrentOwnerOrAlly() {
        ShipKey target = new ShipKey(1L);
        ShipKey source = new ShipKey(2L);
        ActorKey owner = new ActorKey(11L);
        ActorKey ally = new ActorKey(12L);
        ActorKey outsider = new ActorKey(13L);
        DamageClaimRegistry claims = new DamageClaimRegistry();
        claims.replace(Map.of(target, new DamageClaim(owner, Set.of(ally))));
        var policy = DamageProtectionPolicies.configured(claims);

        assertEquals("ALLOW", policy.evaluate(hit(target, source, owner)).reason());
        assertEquals("ALLOW", policy.evaluate(hit(target, source, ally)).reason());
        assertEquals(DamageProtectionPolicies.CLAIM_DENIED_REASON,
                policy.evaluate(hit(target, source, outsider)).reason());
        assertEquals(DamageProtectionPolicies.UNKNOWN_ATTACKER_REASON,
                policy.evaluate(hit(target, source, null)).reason());
        assertEquals(DamageProtectionPolicies.UNKNOWN_CLAIM_REASON,
                policy.evaluate(hit(new ShipKey(99L), source, owner)).reason());
    }

    @Test
    void absentConfiguredProviderStillFailsClosedBeforeClaimLookup() {
        DamageClaimRegistry claims = new DamageClaimRegistry();
        var verdict = DamageProtectionPolicies.configured(claims).evaluate(
                hit(new ShipKey(1L), new ShipKey(2L), new ActorKey(11L)));
        assertEquals(DamageProtectionPolicies.UNCONFIGURED_REASON, verdict.reason());
    }

    @Test
    void environmentDamageUsesTheNormalClaimEntitlementWithoutInventingASourceShip() {
        ShipKey target = new ShipKey(1L);
        DamageClaimRegistry claims = new DamageClaimRegistry();
        claims.replace(Map.of(target, new DamageClaim(
                DamageProvenance.ENVIRONMENT_ACTOR, Set.of())));

        DamageHit environment = new DamageHit(
                new ShipHandle(target, ShipEpoch.INITIAL), 1L,
                new WorldPoint(0.5, 0.5, 0.5), Optional.empty(),
                1, 0, 1000, DamageKind.BLAST, 1, 0,
                "minecraft:explosion", 1L, Optional.of(DamageProvenance.environment()));

        assertTrue(DamageProvenance.environment().sourceShip().isEmpty());
        assertEquals("ALLOW", DamageProtectionPolicies.configured(claims).evaluate(environment).reason());
    }

    private static DamageHit hit(ShipKey target, ShipKey source, ActorKey actor) {
        return new DamageHit(
                new ShipHandle(target, ShipEpoch.INITIAL), 1L,
                new WorldPoint(0.5, 0.5, 0.5), Optional.empty(),
                1, 0, 1000, DamageKind.RAY, 0, 1,
                "test:claim", 1L,
                actor == null ? Optional.empty() : Optional.of(
                        DamageProvenance.station(actor, source, new SessionKey(1L, 1L))));
    }

    static DamageHit hitForBenchmark(ShipKey target, ActorKey owner) {
        return hit(target, new ShipKey(2L), owner);
    }

    @Test
    void productionDefaultFailsClosedUntilAnAuthoritativeProviderIsComposed() {
        var verdict = DamageProtectionPolicies.productionDefault().evaluate(new DamageHit(
                new ShipHandle(new ShipKey(1L), ShipEpoch.INITIAL),
                1L,
                new WorldPoint(0.5, 0.5, 0.5),
                Optional.empty(),
                1,
                0,
                1000,
                DamageKind.RAY,
                0,
                1,
                "test:bootstrap-protection",
                1L));

        assertFalse(verdict.allowed());
        assertEquals(DamageProtectionPolicies.UNCONFIGURED_REASON, verdict.reason());
    }
}
