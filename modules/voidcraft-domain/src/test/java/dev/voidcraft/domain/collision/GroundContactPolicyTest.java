package dev.voidcraft.domain.collision;

import static dev.voidcraft.domain.collision.EpisodeFixtures.againstTerrain;
import static dev.voidcraft.domain.collision.EpisodeFixtures.ontoGround;
import static dev.voidcraft.domain.collision.EpisodeFixtures.ship;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.collision.GroundContactPolicy.Facing;
import dev.voidcraft.domain.collision.GroundContactPolicy.Ground;
import dev.voidcraft.domain.collision.GroundContactPolicy.Kind;
import dev.voidcraft.domain.collision.GroundContactPolicy.Surface;
import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.collision.ContactAuthorization;
import dev.voidcraft.model.collision.ContactMath;
import dev.voidcraft.model.collision.ContactSolution;
import dev.voidcraft.model.collision.ContactTrace;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Issue #650, B3: a ground contact is named from its normal, its motion, its authorization and its world cell. */
class GroundContactPolicyTest {

    private static final ShipHandle A = ship(7);
    private static final CollisionMaterialPort.Sample STONE =
            new CollisionMaterialPort.Sample(new BlockTypeId("minecraft", "stone"), true, 1.5, 6);
    private static final CollisionMaterialPort.Sample DIRT =
            new CollisionMaterialPort.Sample(new BlockTypeId("minecraft", "dirt"), true, 0.5, 0.5);
    private static final CollisionMaterialPort.Sample BEDROCK =
            new CollisionMaterialPort.Sample(new BlockTypeId("minecraft", "bedrock"), true, -1, 3_600_000);
    private static final CollisionMaterialPort.Sample SLAB = new CollisionMaterialPort.Sample(
            new BlockTypeId("minecraft", "stone_slab"), true, 2, 6,
            List.of(new BlockCollisionBox(0, 0, 0, 1, 0.5, 1)));
    private static final CollisionMaterialPort.Sample WATER =
            new CollisionMaterialPort.Sample(new BlockTypeId("minecraft", "water"), false, 100, 100);

    private static Ground classify(CollisionWitness witness, ContactAuthorization authorization,
            Optional<CollisionMaterialPort.Sample> material) {
        Optional<ContactTrace> trace = ContactMath.solve(witness, 0) instanceof ContactSolution.Solved solved
                ? Optional.of(solved.trace()) : Optional.empty();
        return GroundContactPolicy.classify(witness, trace, authorization, material);
    }

    private static Ground impact(CollisionWitness witness, Optional<CollisionMaterialPort.Sample> material) {
        return classify(witness, ContactAuthorization.LEGACY, material);
    }

    @Test
    void aVerticalDropOntoStoneIsAFloorImpactOnARigidSurface() {
        for (double speed : new double[] {10, 30, 100}) {
            Ground ground = impact(ontoGround(A, 1, speed), Optional.of(STONE));
            assertEquals(Kind.FLOOR_IMPACT, ground.kind());
            assertEquals(Facing.FLOOR, ground.facing());
            assertEquals(Surface.RIGID, ground.surface());
            assertEquals(speed, ground.closingSpeed(), 1e-9);
        }
    }

    @Test
    void theSurfaceIsNamedFromTheCellsOwnMaterialAndShape() {
        CollisionWitness drop = ontoGround(A, 1, 10);
        assertEquals(Surface.SOFT, impact(drop, Optional.of(DIRT)).surface());
        assertEquals(Surface.UNBREAKABLE, impact(drop, Optional.of(BEDROCK)).surface());
        assertEquals(Surface.PARTIAL, impact(drop, Optional.of(SLAB)).surface(), "a slab is never a flat floor");
        assertEquals(Surface.NONE, impact(drop, Optional.of(WATER)).surface());
        assertEquals(Surface.UNKNOWN, impact(drop, Optional.empty()).surface(), "unread is unknown, never air");
    }

    @Test
    void theNormalTellsAWallAnOverhangAndASlopeFromAFloor() {
        WorldVector east = new WorldVector(5, 0, 0);
        assertEquals(Kind.WALL_IMPACT,
                impact(againstTerrain(A, 1, east, new WorldVector(-1, 0, 0)), Optional.of(STONE)).kind());
        // A nacelle tip rising at 30 m/s strikes an overhang: an impact even though it moves away from the ground.
        assertEquals(Kind.OVERHEAD_IMPACT, impact(againstTerrain(A, 1, new WorldVector(0, 30, 0),
                new WorldVector(0, -1, 0)), Optional.of(STONE)).kind());
        double s = Math.sqrt(0.5);
        assertEquals(Kind.SLOPE_IMPACT, impact(againstTerrain(A, 1, new WorldVector(0, -10, 0),
                new WorldVector(-s, s, 0)), Optional.of(STONE)).kind());
    }

    @Test
    void sustainedSupportIsRestAndAMostlyTangentialContactIsASlide() {
        assertEquals(Kind.REST, impact(ontoGround(A, 1, 0.1), Optional.of(STONE)).kind());
        // 30 m/s along the ground, closing at 2 m/s: a scrape, not a crash.
        assertEquals(Kind.SLIDE, impact(againstTerrain(A, 1, new WorldVector(30, -2, 0),
                new WorldVector(0, 1, 0)), Optional.of(DIRT)).kind());
    }

    @Test
    void anAuthorizedContactIsSupportedOrTransientNeverAnImpact() {
        CollisionWitness drop = ontoGround(A, 1, 3);
        assertEquals(Kind.SUPPORTED, classify(drop, new ContactAuthorization(ContactAuthorization.Kind.SUPPORTED,
                ContactAuthorization.Cause.SPAWN_PAD, 10, 3, false), Optional.of(STONE)).kind());
        assertEquals(Kind.TRANSIENT, classify(drop, new ContactAuthorization(ContactAuthorization.Kind.RECOVERY,
                ContactAuthorization.Cause.TELEPORTED, 12, 3, false), Optional.of(STONE)).kind());
        // Above the grant's tolerance the episode opened as an impact, and is named as one.
        assertEquals(Kind.FLOOR_IMPACT, classify(drop, ContactAuthorization.impact(3), Optional.of(STONE)).kind());
    }
}
