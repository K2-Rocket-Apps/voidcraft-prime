package dev.voidcraft.application.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.domain.match.SideId;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.damage.ContactSource;
import dev.voidcraft.model.damage.ContactSource.Responsibility;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Issue #670 (C3): the collision protection matrix, decided only from server state. */
class CollisionProtectionPolicyTest {
    private static final DimensionKey DIM = new DimensionKey("minecraft", "overworld");
    private static final ShipHandle TARGET = new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL);
    private static final ShipHandle OTHER = new ShipHandle(new ShipKey(2), ShipEpoch.INITIAL);
    private static final UUID ALICE = new UUID(1, 1);
    private static final UUID BOB = new UUID(2, 2);

    private final DamageClaimRegistry claims = new DamageClaimRegistry();
    private final ScopedDamageClaims scoped = new ScopedDamageClaims();

    private String decide(Responsibility r, UnclaimedShips unclaimed, MatchSides sides,
            DamageProtectionPolicies.ShipOwners owners, boolean ramming) {
        var provenance = DamageProvenance.collision(ContactSource.ship(DIM, OTHER, r));
        return DamageProtectionPolicies.configured(claims, scoped, unclaimed, sides, () -> owners, ramming)
                .evaluateContact(TARGET, provenance).reason();
    }

    private String decide(Responsibility r, UnclaimedShips unclaimed) {
        return decide(r, unclaimed, MatchSides.NONE, DamageProtectionPolicies.ShipOwners.NONE, true);
    }

    @Test
    void terrainAlwaysDamagesTheShipThatHitIt() {
        claims.replace(Map.of(TARGET.ship(), new DamageClaim(new ActorKey(5), Set.of())));
        var provenance = DamageProvenance.collision(ContactSource.terrain(DIM, new BlockCell(0, 0, 0)));
        assertEquals("ALLOW", DamageProtectionPolicies.configured(claims, scoped, UnclaimedShips.PROTECTED,
                MatchSides.NONE, () -> DamageProtectionPolicies.ShipOwners.NONE, true)
                .evaluateContact(TARGET, provenance).reason());
    }

    @Test
    void aShipThatHitsHerselfOrNothingIsRefused() {
        var self = DamageProvenance.collision(ContactSource.ship(DIM, TARGET, Responsibility.TARGET));
        assertEquals(DamageProtectionPolicies.COLLISION_SOURCE_INVALID_REASON,
                DamageProtectionPolicies.configured(claims, scoped, UnclaimedShips.OPEN, MatchSides.NONE,
                        () -> DamageProtectionPolicies.ShipOwners.NONE, true)
                        .evaluateContact(TARGET, self).reason());
        assertEquals(DamageProtectionPolicies.COLLISION_SOURCE_INVALID_REASON,
                DamageProtectionPolicies.configured(claims, scoped, UnclaimedShips.OPEN, MatchSides.NONE,
                        () -> DamageProtectionPolicies.ShipOwners.NONE, true)
                        .evaluateContact(TARGET, DamageProvenance.environment()).reason());
    }

    @Test
    void theRammerIsAlwaysCrushedByHerOwnRam() {
        claims.replace(Map.of(TARGET.ship(), new DamageClaim(new ActorKey(5), Set.of())));
        assertEquals("ALLOW", decide(Responsibility.TARGET, UnclaimedShips.PROTECTED));
        assertEquals("ALLOW", decide(Responsibility.BOTH, UnclaimedShips.PROTECTED));
    }

    @Test
    void aProtectedShipThatDidNotDriveTheContactIsRefused() {
        claims.replace(Map.of(TARGET.ship(), new DamageClaim(new ActorKey(5), Set.of())));
        for (var r : new Responsibility[] {Responsibility.OTHER, Responsibility.NEITHER, Responsibility.UNKNOWN}) {
            assertEquals(DamageProtectionPolicies.COLLISION_NOT_RESPONSIBLE_REASON,
                    decide(r, UnclaimedShips.OPEN), r.name());
        }
    }

    @Test
    void anUnclaimedShipFollowsTheOperatorsUnclaimedChoice() {
        assertEquals("ALLOW", decide(Responsibility.OTHER, UnclaimedShips.OPEN));
        assertEquals(DamageProtectionPolicies.COLLISION_NOT_RESPONSIBLE_REASON,
                decide(Responsibility.OTHER, UnclaimedShips.PROTECTED));
    }

    @Test
    void anOwnedShipIsProtectedFromAStrangersRamButNotFromHerOwnersFleet() {
        DamageProtectionPolicies.ShipOwners split = ship -> Optional.of(ship.equals(TARGET.ship()) ? ALICE : BOB);
        DamageProtectionPolicies.ShipOwners same = ship -> Optional.of(ALICE);
        assertEquals(DamageProtectionPolicies.COLLISION_NOT_RESPONSIBLE_REASON,
                decide(Responsibility.OTHER, UnclaimedShips.OPEN, MatchSides.NONE, split, true));
        assertEquals("ALLOW", decide(Responsibility.OTHER, UnclaimedShips.OPEN, MatchSides.NONE, same, true));
        assertEquals("ALLOW", decide(Responsibility.TARGET, UnclaimedShips.OPEN, MatchSides.NONE, split, true));
    }

    @Test
    void matchSidesDecideRamsBetweenMatchShips() {
        var red = new SideId("red");
        var blue = new SideId("blue");
        MatchSides opposing = sides(Map.of(TARGET.ship(), red, OTHER.ship(), blue));
        MatchSides friendly = sides(Map.of(TARGET.ship(), red, OTHER.ship(), red));
        MatchSides onlyTarget = sides(Map.of(TARGET.ship(), red));
        MatchSides onlyOther = sides(Map.of(OTHER.ship(), blue));
        var none = DamageProtectionPolicies.ShipOwners.NONE;
        assertEquals("ALLOW", decide(Responsibility.OTHER, UnclaimedShips.PROTECTED, opposing, none, true));
        assertEquals(DamageProtectionPolicies.FRIENDLY_FIRE_REASON,
                decide(Responsibility.TARGET, UnclaimedShips.OPEN, friendly, none, true));
        assertEquals(DamageProtectionPolicies.COLLISION_RAMMING_OFF_REASON,
                decide(Responsibility.OTHER, UnclaimedShips.OPEN, opposing, none, false));
        assertEquals(DamageProtectionPolicies.NOT_IN_MATCH_REASON,
                decide(Responsibility.TARGET, UnclaimedShips.OPEN, onlyTarget, none, true));
        assertEquals(DamageProtectionPolicies.NOT_IN_MATCH_REASON,
                decide(Responsibility.TARGET, UnclaimedShips.OPEN, onlyOther, none, true));
    }

    @Test
    void aShipDraggedIntoTheGroundByAStrangersBeamIsNotResponsible() {
        var tug = new ShipKey(3);
        DamageProtectionPolicies.ShipTugs held = ship -> ship.equals(TARGET.ship()) ? Set.of(tug) : Set.of();
        DamageProtectionPolicies.ShipOwners split = ship -> Optional.of(ship.equals(TARGET.ship()) ? ALICE : BOB);
        DamageProtectionPolicies.ShipOwners mine = ship -> Optional.of(ALICE);
        var ground = DamageProvenance.collision(ContactSource.terrain(DIM, new BlockCell(0, 0, 0)));
        var ram = DamageProvenance.collision(ContactSource.ship(DIM, OTHER, Responsibility.TARGET));
        assertEquals(DamageProtectionPolicies.COLLISION_NOT_RESPONSIBLE_REASON, policy(split, held, MatchSides.NONE)
                .evaluateContact(TARGET, ground).reason());
        assertEquals(DamageProtectionPolicies.COLLISION_NOT_RESPONSIBLE_REASON, policy(split, held, MatchSides.NONE)
                .evaluateContact(TARGET, ram).reason(), "her motion into the other ship is her tug's");
        assertEquals("ALLOW", policy(mine, held, MatchSides.NONE).evaluateContact(TARGET, ground).reason(),
                "her own owner's tug");
        assertEquals("ALLOW", policy(split, DamageProtectionPolicies.ShipTugs.NONE, MatchSides.NONE)
                .evaluateContact(TARGET, ground).reason(), "not held");
        var red = new SideId("red");
        var blue = new SideId("blue");
        assertEquals("ALLOW", policy(DamageProtectionPolicies.ShipOwners.NONE, held,
                sides(Map.of(TARGET.ship(), red, tug, blue))).evaluateContact(TARGET, ground).reason());
        assertEquals(DamageProtectionPolicies.FRIENDLY_FIRE_REASON, policy(DamageProtectionPolicies.ShipOwners.NONE,
                held, sides(Map.of(TARGET.ship(), red, tug, red))).evaluateContact(TARGET, ground).reason());
    }

    @Test
    void theTugRammingHerOwnTowStillCountsHerOwnMotion() {
        DamageProtectionPolicies.ShipTugs heldByOther = ship -> ship.equals(TARGET.ship()) ? Set.of(OTHER.ship())
                : Set.of();
        DamageProtectionPolicies.ShipOwners split = ship -> Optional.of(ship.equals(TARGET.ship()) ? ALICE : BOB);
        var ram = DamageProvenance.collision(ContactSource.ship(DIM, OTHER, Responsibility.OTHER));
        assertEquals(DamageProtectionPolicies.COLLISION_NOT_RESPONSIBLE_REASON,
                policy(split, heldByOther, MatchSides.NONE).evaluateContact(TARGET, ram).reason());
    }

    private dev.voidcraft.model.damage.ProtectionPolicy policy(DamageProtectionPolicies.ShipOwners owners,
            DamageProtectionPolicies.ShipTugs tugs, MatchSides sides) {
        return DamageProtectionPolicies.configured(claims, scoped, UnclaimedShips.OPEN, sides, () -> owners,
                () -> tugs, true);
    }

    private static MatchSides sides(Map<ShipKey, SideId> map) {
        return new MatchSides() {
            @Override
            public Optional<SideId> sideOf(ShipKey ship) {
                return Optional.ofNullable(map.get(ship));
            }

            @Override
            public Optional<ShipKey> crewShipOf(ActorKey actor) {
                return Optional.empty();
            }
        };
    }
}
