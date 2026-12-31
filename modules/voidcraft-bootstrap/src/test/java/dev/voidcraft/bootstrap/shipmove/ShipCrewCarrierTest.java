package dev.voidcraft.bootstrap.shipmove;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import org.junit.jupiter.api.Test;

/**
 * ADR-0170 Amendment 1: a crew member put aboard a tilted hull is put where artificial gravity reads her feet back
 * on the deck. Live, a hull released into space wore Earth's orientation there, the player was put at the feet point
 * itself, and her field judged the feet NO_DECK.
 */
class ShipCrewCarrierTest {

    private static final double EYE = 1.62;
    private static final ModelPoint FEET = new ModelPoint(-28_669_951.5, 130.0, 12_290_061.5);

    @Test
    void rollingTheDeckCarriesASidewaysLookUpWithIt() {
        Rotation roll = Rotation.ofAxisAngle(0, 0, 1, Math.PI / 3);
        ShipCrewCarrier.Look up = ShipCrewCarrier.carriedLook(Rotation.IDENTITY, roll, -90, 0);
        assertEquals(-90, up.yaw(), 1e-5);
        assertEquals(-60, up.pitch(), 1e-5);
        ShipCrewCarrier.Look back = ShipCrewCarrier.carriedLook(roll, Rotation.IDENTITY, up.yaw(), up.pitch());
        assertEquals(-90, back.yaw(), 1e-5);
        assertEquals(0, back.pitch(), 1e-5);
    }

    @Test
    void aPitchChangeCarriesTheLookAndALevelTurnStillWrapsYaw() {
        Rotation pitch = Rotation.ofAxisAngle(1, 0, 0, Math.PI / 6);
        ShipCrewCarrier.Look ahead = ShipCrewCarrier.carriedLook(pitch, Rotation.IDENTITY, 0, 30);
        assertEquals(0, ahead.pitch(), 1e-5);
        Rotation west = Rotation.ofAxisAngle(0, 1, 0, -Math.PI / 2);
        ShipCrewCarrier.Look wrapped = ShipCrewCarrier.carriedLook(Rotation.IDENTITY, west, 170, -18);
        assertEquals(-100, wrapped.yaw(), 1e-5);
        assertEquals(-18, wrapped.pitch(), 1e-5);
    }

    /** CrewGravityService.feetFromEye, the field's own reading: her eye in the world, then down her own up. */
    private static ModelPoint feetReadBack(ShipFrame frame, WorldPoint position) {
        ModelPoint eye = frame.toModel(new WorldPoint(position.x(), position.y() + EYE, position.z()));
        return new ModelPoint(eye.x(), eye.y() - EYE / frame.scale(), eye.z());
    }

    private static ShipFrame frame(Rotation rotation) {
        return new ShipFrame(new DimensionKey("voidcraft", "space"), new ModelPoint(-28_669_951.56, 132.37,
                12_290_050.48), new WorldPoint(-1_448_698.6, 175_705.2, 447_176.2), rotation, 1.0);
    }

    @Test
    void onALevelHullTheFeetAreThePointItself() {
        ShipFrame level = frame(Rotation.IDENTITY);
        WorldPoint at = ShipCrewCarrier.standingAt(level, FEET, EYE);
        assertTrue(at.minus(level.toWorld(FEET)).length() < 1e-6, "level: " + at);
    }

    @Test
    void onATiltedHullTheFieldReadsTheFeetBackOnHerDeck() {
        // The release pose seen live: Earth's +Y face is not space's +Y.
        for (Rotation tilt : new Rotation[] {Rotation.ofAxisAngle(1, 0, 0, Math.toRadians(70)),
                Rotation.ofAxisAngle(0.3, 0.2, 0.93, 2.1), Rotation.ofAxisAngle(0, 0, 1, Math.PI)}) {
            ShipFrame tilted = frame(tilt);
            WorldPoint at = ShipCrewCarrier.standingAt(tilted, FEET, EYE);
            ModelPoint back = feetReadBack(tilted, at);
            assertEquals(FEET.x(), back.x(), 1e-6);
            assertEquals(FEET.y(), back.y(), 1e-6);
            assertEquals(FEET.z(), back.z(), 1e-6);
            // What the roster records of a player standing there is the feet she is put back at.
            ModelPoint recorded = ShipCrewCarrier.feetOf(tilted, at, EYE);
            assertEquals(0.0, Math.hypot(Math.hypot(recorded.x() - FEET.x(), recorded.y() - FEET.y()),
                    recorded.z() - FEET.z()), 1e-6, "recorded and placed by one rule");
            // The point itself, as before, is read back off the deck by up to her eye height.
            ModelPoint old = feetReadBack(tilted, tilted.toWorld(FEET));
            double off = Math.hypot(Math.hypot(old.x() - FEET.x(), old.y() - FEET.y()), old.z() - FEET.z());
            assertTrue(off > 0.5, "the old placement read back " + off + " m from her feet");
        }
    }
}
