package dev.voidcraft.domain.collision;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;

/** Measurement-only developer seam; no engine types, and no changes to supplied ships' blocks. */
public interface CollisionBodyPort {
    record Body(ShipHandle ship, ShipFrame frame, BlockRegion extent) { }
    record Observation(ShipKinematics kinematics, long globalStep, double deltaSeconds, long capturedNanos) { }
    record Blocks(long count, String digest, int regionCells, String regionDigest) { }
    Body body(String token);
    void struckFace(Body body, String axis, double direction);
    double supportHeight(Body body);
    void move(Body body, WorldPoint position, WorldVector velocity, WorldVector spin);
    String fixture(CollisionCommand.Fixture request, DimensionKey dimension);
    Blocks blocks(Body body);
    void observe(List<ShipHandle> bodies);
    List<Observation> drain();
    long dropped();
    List<String> ownedShips();
    String reset();
}
