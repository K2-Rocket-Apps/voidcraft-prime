package dev.voidcraft.application.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.match.MatchSideRegistry;
import dev.voidcraft.domain.match.SideId;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.SessionKey;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #314: a match ship's claim is her side. Every crew member of the other side may hit her, from any of their
 * ships or none; her own side may not (friendly fire, refused and reported); nobody outside the match may; and the
 * operator's file still speaks first.
 */
class MatchSideClaimsTest {

    private static final ShipKey A1 = new ShipKey(1L);
    private static final ShipKey A2 = new ShipKey(2L);
    private static final ShipKey B1 = new ShipKey(3L);
    private static final ShipKey OUTSIDER = new ShipKey(4L);
    private static final ActorKey ALICE = new ActorKey(10L);
    private static final ActorKey CAROL = new ActorKey(11L);
    private static final ActorKey BOB = new ActorKey(20L);
    private static final ActorKey STRANGER = new ActorKey(30L);

    private final MatchSideRegistry sides = new MatchSideRegistry();
    private final DamageClaimRegistry file = new DamageClaimRegistry();
    private final ScopedDamageClaims scoped = new ScopedDamageClaims();

    private void match() {
        sides.assignShip(A1, new SideId("A"));
        sides.assignShip(A2, new SideId("A"));
        sides.assignShip(B1, new SideId("B"));
        sides.assignCrew(ALICE, A1);
        sides.assignCrew(CAROL, A2);
        sides.assignCrew(BOB, B1);
    }

    private ProtectionPolicy policy(UnclaimedShips unclaimed) {
        return DamageProtectionPolicies.configured(file, scoped, unclaimed, sides);
    }

    private static DamageHit fromStation(ShipKey target, ActorKey actor, ShipKey source) {
        return hit(target, Optional.of(DamageProvenance.station(actor, source, new SessionKey(actor.value(), 1L))));
    }

    private static DamageHit hit(ShipKey target, Optional<DamageProvenance> provenance) {
        return new DamageHit(new ShipHandle(target, ShipEpoch.INITIAL), 1L, new WorldPoint(0.5, 0.5, 0.5),
                Optional.empty(), 1, 0, 1000, DamageKind.RAY, 0, 1, "test:match", 1L, provenance);
    }

    @Test
    @DisplayName("two humans on side A both damage side B, each from their own ship")
    void bothAlliesMayHitTheEnemy() {
        match();
        for (UnclaimedShips unclaimed : UnclaimedShips.values()) {
            ProtectionPolicy policy = policy(unclaimed);
            assertTrue(policy.evaluate(fromStation(B1, ALICE, A1)).allowed(), unclaimed.name());
            assertTrue(policy.evaluate(fromStation(B1, CAROL, A2)).allowed(), unclaimed.name());
            assertTrue(policy.evaluate(fromStation(A1, BOB, B1)).allowed(), "and side B hits back");
        }
    }

    @Test
    @DisplayName("friendly fire is refused by name, from an ally's ship or an ally with no ship")
    void friendlyFireIsRefused() {
        match();
        ProtectionPolicy policy = policy(UnclaimedShips.OPEN);
        ProtectionVerdict ally = policy.evaluate(fromStation(A2, ALICE, A1));
        assertFalse(ally.allowed());
        assertEquals(DamageProtectionPolicies.FRIENDLY_FIRE_REASON, ally.reason());
        assertEquals(DamageProtectionPolicies.FRIENDLY_FIRE_REASON,
                policy.evaluate(fromStation(A1, ALICE, A1)).reason(), "her own hull is her own side");
        assertEquals(DamageProtectionPolicies.FRIENDLY_FIRE_REASON, policy.evaluate(hit(A1,
                Optional.of(new DamageProvenance(CAROL, Optional.empty(), Optional.empty())))).reason(),
                "with no source ship, the actor's crew decides");
        assertTrue(policy.evaluate(hit(B1,
                Optional.of(new DamageProvenance(CAROL, Optional.empty(), Optional.empty())))).allowed());
    }

    @Test
    @DisplayName("the source ship is the shooter: a side-B actor's round from side A's ship is side A's")
    void theSourceShipDecides() {
        match();
        assertEquals(DamageProtectionPolicies.FRIENDLY_FIRE_REASON,
                policy(UnclaimedShips.OPEN).evaluate(fromStation(A2, BOB, A1)).reason());
    }

    @Test
    @DisplayName("nobody outside the match may hit a match ship, whatever unclaimed ships answer")
    void outsidersAreRefused() {
        match();
        ProtectionPolicy policy = policy(UnclaimedShips.OPEN);
        assertEquals(DamageProtectionPolicies.NOT_IN_MATCH_REASON,
                policy.evaluate(fromStation(A1, STRANGER, OUTSIDER)).reason());
        assertEquals(DamageProtectionPolicies.NOT_IN_MATCH_REASON,
                policy.evaluate(hit(A1, Optional.of(DamageProvenance.environment()))).reason());
        assertEquals(DamageProtectionPolicies.UNKNOWN_ATTACKER_REASON,
                policy.evaluate(hit(A1, Optional.empty())).reason());
        assertTrue(policy.evaluate(fromStation(OUTSIDER, ALICE, A1)).allowed(),
                "a ship outside the match answers to her own claim, here none, open");
    }

    @Test
    @DisplayName("the operator's file still speaks first, and a scoped claim never shadows a side")
    void theFileSpeaksFirst() {
        match();
        file.replace(Map.of(B1, new DamageClaim(STRANGER, Set.of())));
        assertEquals(DamageProtectionPolicies.CLAIM_DENIED_REASON,
                policy(UnclaimedShips.OPEN).evaluate(fromStation(B1, ALICE, A1)).reason());
        assertTrue(policy(UnclaimedShips.OPEN).evaluate(fromStation(B1, STRANGER, OUTSIDER)).allowed());
        scoped.grant("scope", A2, new DamageClaim(STRANGER, Set.of()), file);
        assertEquals(DamageProtectionPolicies.NOT_IN_MATCH_REASON,
                policy(UnclaimedShips.OPEN).evaluate(fromStation(A2, STRANGER, OUTSIDER)).reason());
    }

    @Test
    @DisplayName("once the match clears its sides, every ship answers exactly as before")
    void outsideAMatchNothingChanges() {
        match();
        sides.clear();
        assertTrue(policy(UnclaimedShips.OPEN).evaluate(fromStation(A2, ALICE, A1)).allowed());
        assertEquals(DamageProtectionPolicies.UNCONFIGURED_REASON,
                policy(UnclaimedShips.PROTECTED).evaluate(fromStation(A2, ALICE, A1)).reason());
    }

    @Test
    @DisplayName("a claims file that never parsed refuses every other ship but leaves a match ship to her side")
    void anInvalidFileDoesNotStopAMatch(@org.junit.jupiter.api.io.TempDir java.nio.file.Path temporary)
            throws java.io.IOException {
        match();
        java.nio.file.Path claims = temporary.resolve("damage-claims.txt");
        java.nio.file.Files.writeString(claims, "this is not a claim\n");
        DamageProtectionRuntime runtime = new DamageProtectionRuntime(claims, UnclaimedShips.OPEN, sides);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, runtime::reload);
        assertTrue(runtime.failedClosed());
        assertTrue(runtime.policy().evaluate(fromStation(B1, ALICE, A1)).allowed());
        assertEquals(DamageProtectionPolicies.FRIENDLY_FIRE_REASON,
                runtime.policy().evaluate(fromStation(A2, ALICE, A1)).reason());
        assertEquals(DamageProtectionRuntime.INVALID_FILE_REASON,
                runtime.policy().evaluate(fromStation(OUTSIDER, ALICE, A1)).reason(), "every other ship fails closed");
    }
}
