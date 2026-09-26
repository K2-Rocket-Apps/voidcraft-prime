package dev.voidcraft.application.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.SessionKey;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** ADR-0058: a scenario's in-memory claims, and how the protection policy weighs them. */
class ScopedDamageClaimsTest {

    private static final ShipKey RESOLUTE = new ShipKey(1L);
    private static final ShipKey RAIDER = new ShipKey(2L);
    private static final ShipKey OPERATORS = new ShipKey(3L);
    private static final ActorKey GUNNER = new ActorKey(11L);
    private static final ActorKey OUTSIDER = new ActorKey(13L);

    @Test
    void aScopeGrantsAndRevokesOnlyItsOwnClaims() {
        ScopedDamageClaims scoped = new ScopedDamageClaims();
        DamageClaimRegistry file = new DamageClaimRegistry();
        scoped.grant("scenario-1-dogfight", RESOLUTE, new DamageClaim(GUNNER, Set.of()), file);
        scoped.grant("scenario-2-ambush", RAIDER, new DamageClaim(GUNNER, Set.of()), file);

        assertEquals(1, scoped.revokeScope("scenario-1-dogfight"));
        assertTrue(scoped.claimOf(RESOLUTE).isEmpty());
        assertTrue(scoped.claimOf(RAIDER).isPresent(), "another scope's claim must survive");
        assertEquals(0, scoped.revokeScope("scenario-1-dogfight"));
        assertEquals(1, scoped.revokeScope("scenario-2-ambush"));
        assertEquals(0, scoped.size());
    }

    @Test
    void aScopeMayNotShadowTheFileOrAnotherScope() {
        ScopedDamageClaims scoped = new ScopedDamageClaims();
        DamageClaimRegistry file = new DamageClaimRegistry();
        file.replace(Map.of(OPERATORS, new DamageClaim(OUTSIDER, Set.of())));

        assertThrows(IllegalStateException.class,
                () -> scoped.grant("scenario-1-dogfight", OPERATORS, new DamageClaim(GUNNER, Set.of()), file));
        scoped.grant("scenario-1-dogfight", RESOLUTE, new DamageClaim(GUNNER, Set.of()), file);
        assertThrows(IllegalStateException.class,
                () -> scoped.grant("scenario-2-ambush", RESOLUTE, new DamageClaim(OUTSIDER, Set.of()), file));
        // Re-granting within the same scope replaces its own claim.
        scoped.grant("scenario-1-dogfight", RESOLUTE, new DamageClaim(OUTSIDER, Set.of()), file);
        assertEquals(OUTSIDER, scoped.claimOf(RESOLUTE).orElseThrow().owner());
    }

    @Test
    void grantsAreBounded() {
        ScopedDamageClaims scoped = new ScopedDamageClaims();
        DamageClaimRegistry file = new DamageClaimRegistry();
        for (long ship = 1; ship <= ScopedDamageClaims.MAX_SCOPED_SHIPS; ship++) {
            scoped.grant("s", new ShipKey(ship), new DamageClaim(GUNNER, Set.of()), file);
        }
        assertThrows(IllegalStateException.class,
                () -> scoped.grant("s", new ShipKey(1_000L), new DamageClaim(GUNNER, Set.of()), file));
    }

    @Test
    void theFileSpeaksFirstAndAScopedClaimAnswersOnlyForItsOwnShip() {
        ScopedDamageClaims scoped = new ScopedDamageClaims();
        DamageClaimRegistry file = new DamageClaimRegistry();
        var policy = DamageProtectionPolicies.configured(file, scoped);

        // No file and no scope: fails closed exactly as before.
        assertEquals(DamageProtectionPolicies.UNCONFIGURED_REASON, policy.evaluate(hit(RESOLUTE, GUNNER)).reason());

        scoped.grant("scenario-1-dogfight", RESOLUTE, new DamageClaim(GUNNER, Set.of()), file);
        assertEquals("ALLOW", policy.evaluate(hit(RESOLUTE, GUNNER)).reason());
        assertEquals(DamageProtectionPolicies.CLAIM_DENIED_REASON, policy.evaluate(hit(RESOLUTE, OUTSIDER)).reason());
        // A ship nobody scoped is still unconfigured while the file is absent.
        assertEquals(DamageProtectionPolicies.UNCONFIGURED_REASON, policy.evaluate(hit(RAIDER, GUNNER)).reason());

        // The operator's file claims another ship: the scoped ship is still judged by its scope,
        // and the operator's ship only by the file.
        file.replace(Map.of(OPERATORS, new DamageClaim(OUTSIDER, Set.of())));
        assertEquals("ALLOW", policy.evaluate(hit(RESOLUTE, GUNNER)).reason());
        assertEquals(DamageProtectionPolicies.CLAIM_DENIED_REASON, policy.evaluate(hit(OPERATORS, GUNNER)).reason());
        assertEquals(DamageProtectionPolicies.UNKNOWN_CLAIM_REASON, policy.evaluate(hit(RAIDER, GUNNER)).reason());

        scoped.revokeScope("scenario-1-dogfight");
        assertEquals(DamageProtectionPolicies.UNKNOWN_CLAIM_REASON, policy.evaluate(hit(RESOLUTE, GUNNER)).reason());
    }

    @Test
    void anOperatorReloadThatClaimsAScopedShipTakesItOver() {
        ScopedDamageClaims scoped = new ScopedDamageClaims();
        DamageClaimRegistry file = new DamageClaimRegistry();
        var policy = DamageProtectionPolicies.configured(file, scoped);
        scoped.grant("scenario-1-dogfight", RESOLUTE, new DamageClaim(GUNNER, Set.of()), file);

        file.replace(Map.of(RESOLUTE, new DamageClaim(OUTSIDER, Set.of())));

        assertEquals(DamageProtectionPolicies.CLAIM_DENIED_REASON, policy.evaluate(hit(RESOLUTE, GUNNER)).reason());
        assertEquals("ALLOW", policy.evaluate(hit(RESOLUTE, OUTSIDER)).reason());
    }

    private static DamageHit hit(ShipKey target, ActorKey actor) {
        return new DamageHit(
                new ShipHandle(target, ShipEpoch.INITIAL), 1L,
                new WorldPoint(0.5, 0.5, 0.5), Optional.empty(),
                1, 0, 1000, DamageKind.RAY, 0, 1,
                "test:scoped-claim", 1L,
                Optional.of(DamageProvenance.station(actor, new ShipKey(9L), new SessionKey(1L, 1L))));
    }
}
