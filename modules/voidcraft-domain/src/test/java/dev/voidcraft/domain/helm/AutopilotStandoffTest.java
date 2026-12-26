package dev.voidcraft.domain.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.helm.HullBox;
import dev.voidcraft.model.helm.HullOutline;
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

    /*
     * ADR-0095 Amendment 1: the Cosco's box is mostly empty space round her saucer, nacelles and secondary hull, so a
     * circle drawn round it holds an Endeavour out of her guns' reach of the plating. Where the seat has been shown
     * her silhouette (ADR-0134), the circle is drawn round the plating it shows at her own height instead.
     */

    @Test
    void withAnOutlineTheCircleClearsThePlatingAtHerHeightNotTheBox() {
        HullBox target = cosco(Rotation.IDENTITY).hull().orElseThrow();
        // Two 16 m cells of plating: one 100 m astern of the box's centre at her height, one 250 m astern 60 m
        // above her, which a circle at her height cannot strike.
        HullOutline outline = new HullOutline(16.0, new double[] {0, 0, -100, 0, 60, -250});

        double radius = AutopilotRun.outlineRadius(new WorldVector(0, 0, -1), TARGET.y(), 77.0, target, outline,
                Optional.empty());

        assertEquals(100.0 + 8.0 * Math.sqrt(3.0) + 77.0, radius, 1e-9);
    }

    @Test
    void platingBesideHerLineIsClearedWhenItLiesWithinHerStandoffOfIt() {
        HullBox target = cosco(Rotation.IDENTITY).hull().orElseThrow();
        HullBox own = HullBox.of(at(new WorldPoint(0, 100, -400), Rotation.IDENTITY), new ModelPoint(0, 0, 0),
                ENDEAVOUR);
        // 120 m to port of her line: past her 14 m beam, the cell's corner and half her 77 m standoff, so she
        // passes it by.
        HullOutline beside = new HullOutline(16.0, new double[] {120, 0, -200});
        // 60 m to port: clear of her beam, but within half her standoff of her line as she circles on.
        HullOutline ahead = new HullOutline(16.0, new double[] {60, 0, -200});
        // 15 m to port: in her way.
        HullOutline inLine = new HullOutline(16.0, new double[] {15, 0, -200});
        WorldVector astern = new WorldVector(0, 0, -1);

        assertEquals(77.0 + 25.0, AutopilotRun.outlineRadius(astern, TARGET.y(), 77.0, target, beside,
                Optional.of(own)), 1e-9, "nothing near her line: her standoff from the centre");
        assertEquals(200.0 + 8.0 * Math.sqrt(3.0) + 77.0 + 25.0,
                AutopilotRun.outlineRadius(astern, TARGET.y(), 77.0, target, ahead, Optional.of(own)), 1e-9);
        assertEquals(200.0 + 8.0 * Math.sqrt(3.0) + 77.0 + 25.0,
                AutopilotRun.outlineRadius(astern, TARGET.y(), 77.0, target, inLine, Optional.of(own)), 1e-9);
    }

    @Test
    void aCellIsMeasuredToItsCornerAboveAndBelowHer() {
        HullBox target = cosco(Rotation.IDENTITY).hull().orElseThrow();
        // 15 m above her line: beyond the cell's 8 m half and 2 m, but within its 13.9 m corner and 2 m.
        HullOutline above = new HullOutline(16.0, new double[] {0, 15, -100});

        assertEquals(100.0 + 8.0 * Math.sqrt(3.0) + 77.0, AutopilotRun.outlineRadius(new WorldVector(0, 0, -1),
                TARGET.y(), 77.0, target, above, Optional.empty()), 1e-9);
    }

    @Test
    void anEmptyOutlineIsNoReasonToComeInsideHerBox() {
        HullBox target = cosco(Rotation.IDENTITY).hull().orElseThrow();
        WorldVector astern = new WorldVector(0, 0, -1);

        assertEquals(AutopilotRun.clearRadius(astern, 77.0, Optional.of(target), Optional.empty()),
                AutopilotRun.outlineRadius(astern, TARGET.y(), 77.0, target, new HullOutline(16.0, new double[0]),
                        Optional.empty()), 1e-9, "a shell with no cells is a failed scan, not an empty hull");
    }

    @Test
    void theOutlineTurnsWithHer() {
        // Turned a quarter: her model +z lies along the world's +x.
        HullBox target = cosco(Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2.0)).hull().orElseThrow();
        HullOutline outline = new HullOutline(16.0, new double[] {0, 0, 120});

        assertEquals(120.0 + 8.0 * Math.sqrt(3.0) + 77.0, AutopilotRun.outlineRadius(new WorldVector(1, 0, 0),
                TARGET.y(), 77.0, target, outline, Optional.empty()), 1e-9);
    }
}
