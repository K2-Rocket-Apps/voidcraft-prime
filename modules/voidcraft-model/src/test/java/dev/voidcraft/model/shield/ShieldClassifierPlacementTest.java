package dev.voidcraft.model.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Issue #131: classifying a placed emitter's ship-local position, with no frame transform and no
 * impact vector.
 *
 * <p>This shares {@link ShieldClassifier#classify}'s own tie order and face convention — see
 * {@link ShieldClassificationGoldenTest} for the hit-classification half of the same arithmetic —
 * so the same six faces and the same edge/corner winners are asserted here, plus the far-field
 * refusal a caller uses to know a field box has not been fitted yet.
 */
class ShieldClassifierPlacementTest {

    private static final ShieldFieldGeometry UNIT = ShieldFieldGeometry.unitBox();

    @ParameterizedTest(name = "{0} at ({1},{2},{3})")
    @CsvSource({
        "FORWARD,0,0,1",
        "AFT,0,0,-1",
        "STARBOARD,1,0,0",
        "PORT,-1,0,0",
        "DORSAL,0,1,0",
        "VENTRAL,0,-1,0"
    })
    @DisplayName("a placed emitter on each of the six faces associates to that region")
    void faceCentres(ShieldRegion region, double x, double y, double z) {
        assertEquals(region, classify(x, y, z));
    }

    @Test
    @DisplayName("a forward-starboard boundary emitter is FORWARD, matching the hit classifier's tie order")
    void forwardStarboardBoundary() {
        assertEquals(ShieldRegion.FORWARD, classify(1, 0, 1));
    }

    @Test
    @DisplayName("a starboard-aft boundary emitter is STARBOARD, matching the hit classifier's tie order")
    void starboardAftBoundary() {
        assertEquals(ShieldRegion.STARBOARD, classify(1, 0, -1));
    }

    @Test
    @DisplayName("a three-axis corner emitter at +X+Y+Z is FORWARD")
    void positiveCornerBoundary() {
        assertEquals(ShieldRegion.FORWARD, classify(1, 1, 1));
    }

    @Test
    @DisplayName("an interior emitter still names the face its offset leans toward")
    void interiorOffset() {
        assertEquals(ShieldRegion.STARBOARD, classify(0.2, 0, 0));
    }

    @Test
    @DisplayName("a far-field position is refused rather than assigned an arbitrary region")
    void farFieldPositionIsRefused() {
        Optional<ShieldRegion> region = ShieldClassifier.classifyLocalPoint(
                UNIT, new ModelPoint(0, 0, 100));
        assertTrue(region.isEmpty(),
                "a position this far outside the box means the field has not been fitted to the "
                        + "hull yet, and a caller should retry rather than trust a guess");
    }

    @Test
    @DisplayName("classifyLocalPoint and classify agree on the same offset with no incoming or normal")
    void agreesWithClassifyGivenNoDirection() {
        ModelPoint local = new ModelPoint(0.3, -0.1, 0.6);
        ShieldRegion viaLocalPoint = ShieldClassifier.classifyLocalPoint(UNIT, local).orElseThrow();
        ShipFrame identity = new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);
        ShieldRegion viaClassify = ShieldClassifier.classify(
                        UNIT,
                        identity,
                        new WorldPoint(local.x(), local.y(), local.z()),
                        Optional.empty(),
                        Optional.empty())
                .orElseThrow()
                .region();
        assertEquals(viaClassify, viaLocalPoint);
    }

    private static ShieldRegion classify(double x, double y, double z) {
        return ShieldClassifier.classifyLocalPoint(UNIT, new ModelPoint(x, y, z)).orElseThrow(
                () -> new AssertionError("(" + x + "," + y + "," + z + ") should classify inside the unit box"));
    }
}
