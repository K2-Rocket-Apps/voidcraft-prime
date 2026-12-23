package dev.voidcraft.bootstrap.shipmove;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.Test;

/**
 * ADR-0170 Amendment 1: a crew member put aboard a tilted hull is put where artificial gravity reads her feet back
 * on the deck. Live, a hull released into space wore Earth's orientation there, the player was put at the feet point
 * itself, and her field judged the feet NO_DECK.
 */
class ShipCrewCarrierTest {

    private static final double EYE = 1.62;
    private static final ModelPoint FEET = new ModelPoint(-28_669_951.5, 130.0, 12_290_061.5);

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

    /** What the game's two angles look along: yaw 0 is +z, yaw 90 is -x, pitch 90 is down. */
    private static WorldVector along(ShipCrewCarrier.Look look) {
        double yaw = Math.toRadians(look.yaw());
        double pitch = Math.toRadians(look.pitch());
        return new WorldVector(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
    }

    @Test
    void whoLooksAheadStillLooksAheadWhenAJumpHasTurnedHer() {
        // Sol to Alpha Centauri: she lay along +z and is put on her lane along +x -z, 135 degrees round.
        ShipFrame before = frame(Rotation.IDENTITY);
        for (double turn : new double[] {135, -90, 180, 20}) {
            ShipFrame after = frame(Rotation.ofAxisAngle(0, 1, 0, Math.toRadians(turn)));
            ShipCrewCarrier.Look now = ShipCrewCarrier.lookOut(after, ShipCrewCarrier.lookAboard(before, 0, 10));
            ModelVector seen = after.toModel(along(now));
            assertEquals(0, seen.x(), 1e-6, "turned " + turn + ": to her side");
            assertEquals(Math.cos(Math.toRadians(10)), seen.z(), 1e-6, "turned " + turn + ": ahead");
            assertEquals(10, now.pitch(), 1e-6, "turned " + turn + ": as far down as before");
        }
    }

    @Test
    void aLookIsTheSameOneAfterGoingAboardAndOut() {
        ShipFrame tilted = frame(Rotation.ofAxisAngle(0.3, 0.2, 0.93, 2.1));
        for (double yaw : new double[] {-170, -40, 0, 75, 160}) {
            for (double pitch : new double[] {-80, 0, 35}) {
                ShipCrewCarrier.Look aboard = ShipCrewCarrier.lookAboard(tilted, yaw, pitch);
                ShipCrewCarrier.Look out = ShipCrewCarrier.lookOut(tilted, aboard);
                assertEquals(yaw, out.yaw(), 1e-6);
                assertEquals(pitch, out.pitch(), 1e-6);
                ModelVector seen = tilted.toModel(along(new ShipCrewCarrier.Look(yaw, pitch)));
                WorldVector meant = along(aboard);
                assertEquals(0, Math.hypot(Math.hypot(seen.x() - meant.x(), seen.y() - meant.y()),
                        seen.z() - meant.z()), 1e-6, "the same direction, in her frame");
            }
        }
    }
}
