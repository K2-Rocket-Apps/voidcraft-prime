package dev.voidcraft.domain.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.helm.HullBox;
import dev.voidcraft.model.helm.NavFix;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * ADR-0095: a standoff is the clear space between two hulls. Against the USS Cosco a 77 m standoff from her
 * centre put the Endeavour's circle inside her hull; measured from box to box it is 77 m off her skin.
 */
class AutopilotStandoffTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final ModelVector COSCO = new ModelVector(133.0, 78.0, 262.0);
    private static final ModelVector ENDEAVOUR = new ModelVector(14.0, 6.0, 25.0);
    private static final WorldPoint TARGET = new WorldPoint(0, 100, 0);

    private static ShipFrame at(WorldPoint where, Rotation rotation) {
        return new ShipFrame(OVERWORLD, new ModelPoint(0, 0, 0), where, rotation, 1.0);
    }

    private static NavFix cosco(Rotation rotation) {
        HullBox box = HullBox.of(at(TARGET, rotation), new ModelPoint(0, 0, 0), COSCO);
        return new NavFix(TARGET, WorldVector.ZERO, Optional.of(box));
    }

    @Test
    void withNeitherBoxItIsTheOldPointStandoff() {
        ShipFrame her = at(new WorldPoint(500, 100, 0), Rotation.IDENTITY);
        WorldPoint point =
                AutopilotRun.standoffPoint(her, new NavFix(TARGET, WorldVector.ZERO), 77.0, Optional.empty());
        assertEquals(AutopilotRun.standoffPoint(her, TARGET, 77.0), point);
        assertEquals(new WorldPoint(77, 100, 0), point);
    }

    @Test
    void offHerBeamItIsTheStandoffBeyondHerSideAndHerOwnBow() {
        // She lies east of the Cosco, bow toward her: the Cosco's side reaches 133 m toward her, and her own
        // box reaches back its half-length, 25 m.
        Rotation bowWest = Rotation.ofAxisAngle(0, 1, 0, -Math.PI / 2.0);
        ShipFrame her = at(new WorldPoint(500, 100, 0), bowWest);
        HullBox own = HullBox.of(her, new ModelPoint(0, 0, 0), ENDEAVOUR);
        WorldPoint point = AutopilotRun.standoffPoint(her, cosco(Rotation.IDENTITY), 77.0, Optional.of(own));
        assertEquals(77.0 + 133.0 + 25.0, point.x(), 1e-6);
        assertEquals(0.0, point.z(), 1e-6);
    }

    @Test
    void offHerBowItIsTheStandoffBeyondHerStem() {
        ShipFrame her = at(new WorldPoint(0, 100, 900), Rotation.IDENTITY);
        WorldPoint point = AutopilotRun.standoffPoint(her, cosco(Rotation.IDENTITY), 77.0, Optional.empty());
        assertEquals(77.0 + 262.0, point.z(), 1e-6);
    }

    @Test
    void itFollowsTheTargetsHeading() {
        // The Cosco turned a quarter: her length now lies across the world's X, so east of her is her bow.
        ShipFrame her = at(new WorldPoint(500, 100, 0), Rotation.IDENTITY);
        WorldPoint point = AutopilotRun.standoffPoint(
                her, cosco(Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2.0)), 77.0, Optional.empty());
        assertEquals(77.0 + 262.0, point.x(), 1e-6);
    }

    @Test
    void herPositionIsPutWhereHerBoxClearsNotWhereHerAnchorWould() {
        // Her box's centre lies 30 m ahead of her anchor, toward the Cosco: her anchor stands 30 m farther out.
        Rotation bowWest = Rotation.ofAxisAngle(0, 1, 0, -Math.PI / 2.0);
        ShipFrame her = at(new WorldPoint(500, 100, 0), bowWest);
        HullBox own = HullBox.of(her, new ModelPoint(0, 0, 30), ENDEAVOUR);
        assertEquals(470.0, own.centre().x(), 1e-6, "her box's centre, 30 m west of her anchor");
        WorldPoint point = AutopilotRun.standoffPoint(her, cosco(Rotation.IDENTITY), 77.0, Optional.of(own));
        assertEquals(77.0 + 133.0 + 25.0 + 30.0, point.x(), 1e-6);
    }

    @Test
    void theClearRadiusAddsBothReaches() {
        HullBox target = cosco(Rotation.IDENTITY).hull().orElseThrow();
        assertEquals(77.0 + 262.0, AutopilotRun.clearRadius(new WorldVector(0, 0, -1), 77.0,
                Optional.of(target), Optional.empty()), 1e-9);
        assertEquals(77.0, AutopilotRun.clearRadius(new WorldVector(0, 0, -1), 77.0,
                Optional.empty(), Optional.empty()), 1e-9);
    }
}
