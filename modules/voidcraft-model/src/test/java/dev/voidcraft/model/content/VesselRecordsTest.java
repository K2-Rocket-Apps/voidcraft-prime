package dev.voidcraft.model.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The value types slice 3 adds: a vessel declaration, its pose and tracked form, a discovery and a binding. Each
 * refuses what could never be sent to a client or never name a ship.
 */
class VesselRecordsTest {

    private static final CelestialKey KEY = new CelestialKey("voidcraft", "harness");
    private static final CelestialKey LOUD = new CelestialKey("voidcraft", "bad\nkey");
    private static final WorldPoint AT = new WorldPoint(1, 2, 3);

    @Test
    @DisplayName("a declaration needs a key and a look; whether the key is replicable is the catalog's to refuse")
    void declaration() {
        assertEquals(SkyAppearance.VESSEL_HULL, new VesselDeclaration(KEY, SkyAppearance.VESSEL_HULL).appearance());
        assertThrows(NullPointerException.class, () -> new VesselDeclaration(null, SkyAppearance.VESSEL_HULL));
        assertThrows(NullPointerException.class, () -> new VesselDeclaration(KEY, null));
        assertEquals(LOUD, new VesselDeclaration(LOUD, SkyAppearance.VESSEL_HULL).key());
    }

    @Test
    @DisplayName("a pose needs a finite centre and a positive finite radius")
    void pose() {
        assertEquals(4.5, new VesselPose(AT, 4.5).radiusMetres());
        assertThrows(IllegalArgumentException.class, () -> new VesselPose(AT, 0.0));
        assertThrows(IllegalArgumentException.class, () -> new VesselPose(AT, -1.0));
        assertThrows(IllegalArgumentException.class, () -> new VesselPose(AT, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new VesselPose(AT, Double.POSITIVE_INFINITY));
        assertThrows(NullPointerException.class, () -> new VesselPose(null, 1.0));
    }

    @Test
    @DisplayName("a tracked vessel carries its key, ship, pose and look")
    void tracked() {
        TrackedVessel tracked = new TrackedVessel(KEY, new ShipKey(3), new VesselPose(AT, 5.0),
                SkyAppearance.VESSEL_HULL);
        assertEquals(new ShipKey(3), tracked.ship());
        assertThrows(NullPointerException.class,
                () -> new TrackedVessel(KEY, null, new VesselPose(AT, 5.0), SkyAppearance.VESSEL_HULL));
        assertThrows(IllegalArgumentException.class,
                () -> new TrackedVessel(LOUD, new ShipKey(3), new VesselPose(AT, 5.0), SkyAppearance.VESSEL_HULL));
    }

    @Test
    @DisplayName("a discovery is a player and a replicable object key")
    void discovery() {
        assertEquals(new ActorKey(9), new Discovery(new ActorKey(9), KEY).player());
        assertThrows(NullPointerException.class, () -> new Discovery(null, KEY));
        assertThrows(NullPointerException.class, () -> new Discovery(new ActorKey(9), null));
        assertThrows(IllegalArgumentException.class, () -> new Discovery(new ActorKey(9), LOUD));
    }

    @Test
    @DisplayName("a binding names a replicable vessel and a ship the engine could have minted")
    void binding() {
        assertEquals(new ShipKey(3), new VesselBinding(KEY, new ShipKey(3)).ship());
        assertThrows(NullPointerException.class, () -> new VesselBinding(null, new ShipKey(3)));
        assertThrows(NullPointerException.class, () -> new VesselBinding(KEY, null));
        assertThrows(IllegalArgumentException.class, () -> new VesselBinding(LOUD, new ShipKey(3)));
        assertThrows(IllegalArgumentException.class,
                () -> new VesselBinding(KEY, new ShipKey(ShipKey.FIRST_RESERVED_VALUE)));
    }
}
