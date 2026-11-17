package dev.voidcraft.domain.planet;

import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.planet.PlanetFrames.SurfaceMotion;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Direction;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.planet.PlanetTransfer.Manifest;
import dev.voidcraft.model.planet.PlanetTransfer.Request;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.UUID;

/** Independent engine/storage fakes consume these same immutable inputs; no fake supplies ownership from a stage. */
final class PlanetTransferFixtures {
    static final UUID JOURNAL = new UUID(0, 39);
    static final String DIGEST = "ab".repeat(32);

    private PlanetTransferFixtures() { }

    static Manifest manifest() {
        Motion source = PlanetTransformsTest.motion(new WorldPoint(300, PlanetTransformsTest.R + 100, -20),
                new WorldVector(3, -4, 12), Rotation.IDENTITY);
        SurfaceMotion relative = PlanetTransforms.captureAssisted(PlanetTransformsTest.BINDING,
                PlanetTransformsTest.still(), source, false);
        Motion destination = new Motion(PlanetTransforms.surfaceFrame(PlanetTransformsTest.BINDING, relative),
                relative.linearVelocity(), relative.angularVelocity());
        ShipHandle ship = new ShipHandle(new ShipKey(39), ShipEpoch.INITIAL);
        Request request = new Request(new Id(JOURNAL, 1), ship, "qualified-adapter/ship-39",
                PlanetTransformsTest.BINDING, Direction.DESCEND, source, destination, relative, 0);
        return new Manifest(request, DIGEST, new ShipHandle(ship.ship(), new ShipEpoch(2)), 50, 1, DIGEST, List.of(),
                List.of(new Checkpoint("components", 17, "component-store-17", new Bytes(new byte[] {1, 2})),
                        new Checkpoint("power", 11, "power-store-11", new Bytes(new byte[] {3, 4}))));
    }
}
