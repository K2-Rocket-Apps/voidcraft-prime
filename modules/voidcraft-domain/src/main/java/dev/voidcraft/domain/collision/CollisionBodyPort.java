package dev.voidcraft.domain.collision;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;

/**
 * Measurement-only developer seam; no engine types. It changes no ship's blocks except through {@link #carve}, the
 * deliberate removal Issue #666 (B8) measures.
 */
public interface CollisionBodyPort {
    record Body(ShipHandle ship, ShipFrame frame, BlockRegion extent) { }
    record Observation(ShipKinematics kinematics, long globalStep, double deltaSeconds, long capturedNanos) { }
    /** A solid reference cell opposite the range's +X and +Z carves, selected once after the census. */
    dev.voidcraft.model.space.BlockCell referenceCell(Body body);

    /** A complete extent scan is only allowed for small range bodies. */
    static boolean fullCensus(BlockRegion extent) {
        return extent.cellCount() <= 1_000_000;
    }

    /** The region is always measured. A missing whole-hull census is explicit, never reported as an empty hull. */
    record Blocks(long count, String digest, int regionCells, String regionDigest) {
        public static Blocks patch(BlockRegion region, String digest) {
            if (region.cellCount() > 729) { throw new IllegalArgumentException("oversized range patch"); }
            return new Blocks(-1, "", (int) region.cellCount(), digest);
        }
    }
    /**
     * One point of an engine-reported contact (#644, ADR-0166), copied as the engine gave it: world position, the
     * engine's normal, its separation in metres (negative is penetration) and relative velocity (A minus B).
     */
    record ContactSample(WorldPoint position, WorldVector normal, double separation, WorldVector relativeVelocity) { }
    /**
     * One engine collision event for a recorded body. {@code bodyA}/{@code bodyB} are {@code ship#N} for a Voidcraft
     * ship, otherwise {@code engine#<id>} for a body Voidcraft does not track (the ground is one). This is developer
     * evidence only (ADR-0166 D7): no gameplay reads it, and A2's witness never carries an engine id. {@code
     * pointCount} is the engine's own count; at most a bounded number of {@code points} are kept.
     */
    record Contact(String phase, DimensionKey dimension, String bodyA, String bodyB, long globalStep,
            long capturedNanos, int pointCount, List<ContactSample> points) { }
    Body body(String token);
    void struckFace(Body body, String axis, double direction);
    double supportHeight(Body body);
    void move(Body body, WorldPoint position, WorldVector velocity, WorldVector spin, boolean opposing);
    String fixture(CollisionCommand.Fixture request, DimensionKey dimension);
    Blocks blocks(Body body);
    /** Invalidate the range census for silent, successfully committed damage transactions. */
    void damaged(dev.voidcraft.model.damage.DamagePlan plan);
    void observe(List<ShipHandle> bodies);
    List<Observation> drain();
    long dropped();
    /** Engine contact events for the recorded bodies since the last drain; empty when none were reported. */
    List<Contact> drainContacts();
    /** Contact events refused by the bounded queue, and events seen for bodies not being recorded. */
    long contactsDropped();
    long contactsUnselected();
    /**
     * Issue #666 (B8): remove up to {@code count} occupied cells of the ship, outermost layer of {@code face} first
     * ({@code front} is +z, {@code side} is +x), without drops.
     *
     * @return the number of cells removed
     */
    int carve(Body body, int count, String face);
    List<String> ownedShips();
    String reset();
}
