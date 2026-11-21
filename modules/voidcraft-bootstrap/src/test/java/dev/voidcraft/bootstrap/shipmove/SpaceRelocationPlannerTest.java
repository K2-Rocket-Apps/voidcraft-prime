package dev.voidcraft.bootstrap.shipmove;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #745: where {@code ship space} puts a ship, and every reason it refuses before anything is moved. */
class SpaceRelocationPlannerTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final SpaceRelocationPlanner.Band BAND = new SpaceRelocationPlanner.Band(-384, 640);
    private static final SpaceRelocationPlanner.Border OPEN = (x, z) -> true;
    /** A 21 x 5 x 9 hull in the shipyard, her model anchor at its centre. */
    private static final BlockRegion EXTENT = BlockRegion.between(new BlockCell(1_000, 0, 2_000),
            new BlockCell(1_020, 4, 2_008));
    private static final ModelPoint MODEL_ANCHOR = new ModelPoint(1_010.5, 2.5, 2_004.5);

    private static ShipFrame overworld(Rotation rotation) {
        return new ShipFrame(OVERWORLD, MODEL_ANCHOR, new WorldPoint(40.5, 80.5, -12.5), rotation, 1.0);
    }

    @Test
    @DisplayName("by default she arrives in front of the Cradle, at rest in her own rotation")
    void defaultArrival() {
        Rotation yawed = Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2);
        var result = new SpaceRelocationPlanner().plan(overworld(yawed), EXTENT, SPACE, Optional.empty(), BAND, OPEN,
                1);
        var accepted = assertInstanceOf(SpaceRelocationPlanner.Accepted.class, result);
        assertEquals(SPACE, accepted.target().dimension());
        assertEquals(yawed, accepted.target().rotation());
        assertEquals(MODEL_ANCHOR, accepted.target().modelAnchor());
        assertEquals(SpaceRelocationPlanner.DEFAULT_ARRIVAL.x(), accepted.box().minX(), 1e-9,
                "her hull's box starts at the arrival point");
        assertEquals(SpaceRelocationPlanner.DEFAULT_ARRIVAL.y(), accepted.target().worldAnchor().y(), 1e-9);
        assertEquals(SpaceRelocationPlanner.DEFAULT_ARRIVAL.z(), accepted.target().worldAnchor().z(), 1e-9);
    }

    @Test
    @DisplayName("each later default send lands past the one before, with a gap between them")
    void successiveSendsDoNotOverlap() {
        SpaceRelocationPlanner planner = new SpaceRelocationPlanner();
        var first = (SpaceRelocationPlanner.Accepted) planner.plan(overworld(Rotation.IDENTITY), EXTENT, SPACE,
                Optional.empty(), BAND, OPEN, 0);
        planner.accept(first);
        var second = (SpaceRelocationPlanner.Accepted) planner.plan(overworld(Rotation.IDENTITY), EXTENT, SPACE,
                Optional.empty(), BAND, OPEN, 0);
        assertEquals(first.box().maxX() + SpaceRelocationPlanner.SPACING, second.box().minX(), 1e-9);
    }

    @Test
    @DisplayName("a plan that was not accepted does not move the next one, and a named point never does")
    void onlyAcceptedDefaultsAdvance() {
        SpaceRelocationPlanner planner = new SpaceRelocationPlanner();
        planner.plan(overworld(Rotation.IDENTITY), EXTENT, SPACE, Optional.empty(), BAND, OPEN, 0);
        var named = (SpaceRelocationPlanner.Accepted) planner.plan(overworld(Rotation.IDENTITY), EXTENT, SPACE,
                Optional.of(new WorldPoint(5.0, 300.0, 6.0)), BAND, OPEN, 0);
        assertEquals(new WorldPoint(5.0, 300.0, 6.0), named.target().worldAnchor());
        planner.accept(named);
        var next = (SpaceRelocationPlanner.Accepted) planner.plan(overworld(Rotation.IDENTITY), EXTENT, SPACE,
                Optional.empty(), BAND, OPEN, 0);
        assertEquals(SpaceRelocationPlanner.DEFAULT_ARRIVAL.x(), next.box().minX(), 1e-9);
    }

    @Test
    @DisplayName("refused: already in space, too many players, outside the band, across the border")
    void refusals() {
        SpaceRelocationPlanner planner = new SpaceRelocationPlanner();
        ShipFrame inSpace = new ShipFrame(SPACE, MODEL_ANCHOR, new WorldPoint(0, 0, 0), Rotation.IDENTITY, 1.0);
        assertRefused(planner.plan(inSpace, EXTENT, SPACE, Optional.empty(), BAND, OPEN, 0), "already in");
        assertRefused(planner.plan(overworld(Rotation.IDENTITY), EXTENT, SPACE, Optional.empty(), BAND, OPEN,
                SpaceRelocationPlanner.MAX_PLAYERS + 1), "at most 16");
        assertRefused(planner.plan(overworld(Rotation.IDENTITY), EXTENT, SPACE,
                Optional.of(new WorldPoint(0, 638.0, 0)), BAND, OPEN, 0), "holds y -384 to 639");
        assertRefused(planner.plan(overworld(Rotation.IDENTITY), EXTENT, SPACE,
                Optional.of(new WorldPoint(0, -383.0, 0)), BAND, OPEN, 0), "holds y -384 to 639");
        assertRefused(planner.plan(overworld(Rotation.IDENTITY), EXTENT, SPACE, Optional.of(new WorldPoint(0, 0, 0)),
                BAND, (x, z) -> x < 5.0, 0), "world border");
    }

    @Test
    @DisplayName("brought back, she goes to the named point in the Overworld, keeps her rotation, and moves no default")
    void bringBack() {
        SpaceRelocationPlanner planner = new SpaceRelocationPlanner();
        Rotation yawed = Rotation.ofAxisAngle(0, 1, 0, Math.PI / 3);
        ShipFrame inSpace = new ShipFrame(SPACE, MODEL_ANCHOR, new WorldPoint(150_000.5, 128.5, 3_000.5), yawed, 1.0);
        SpaceRelocationPlanner.Band overworldBand = new SpaceRelocationPlanner.Band(-64, 320);
        var back = assertInstanceOf(SpaceRelocationPlanner.Accepted.class, planner.planTo(inSpace, EXTENT, OVERWORLD,
                new WorldPoint(40.5, 80.5, -12.5), overworldBand, OPEN, 1));
        assertEquals(OVERWORLD, back.target().dimension());
        assertEquals(new WorldPoint(40.5, 80.5, -12.5), back.target().worldAnchor());
        assertEquals(yawed, back.target().rotation());
        planner.accept(back);
        var next = (SpaceRelocationPlanner.Accepted) planner.plan(overworld(Rotation.IDENTITY), EXTENT, SPACE,
                Optional.empty(), BAND, OPEN, 0);
        assertEquals(SpaceRelocationPlanner.DEFAULT_ARRIVAL.x(), next.box().minX(), 1e-9);
        assertRefused(planner.planTo(overworld(Rotation.IDENTITY), EXTENT, OVERWORLD, new WorldPoint(0, 80, 0),
                overworldBand, OPEN, 0), "already in minecraft:overworld");
        assertRefused(planner.planTo(inSpace, EXTENT, OVERWORLD, new WorldPoint(0, 318, 0), overworldBand, OPEN, 0),
                "holds y -64 to 319");
    }

    @Test
    @DisplayName("sixteen players aboard are carried")
    void sixteenPlayersAreCarried() {
        assertInstanceOf(SpaceRelocationPlanner.Accepted.class, new SpaceRelocationPlanner().plan(
                overworld(Rotation.IDENTITY), EXTENT, SPACE, Optional.empty(), BAND, OPEN,
                SpaceRelocationPlanner.MAX_PLAYERS));
    }

    @Test
    @DisplayName("aboard means within her extent, a block's margin round it and four blocks above her top")
    void aboard() {
        assertTrue(ShipCrewCarrier.inside(EXTENT, new ModelPoint(1_010.0, 6.0, 2_004.0)), "standing on her top deck");
        assertTrue(!ShipCrewCarrier.inside(EXTENT, new ModelPoint(1_010.0, 9.5, 2_004.0)), "well above her");
        assertTrue(!ShipCrewCarrier.inside(EXTENT, new ModelPoint(1_030.0, 2.0, 2_004.0)), "beside her");
    }

    private static void assertRefused(SpaceRelocationPlanner.Result result, String reason) {
        var refused = assertInstanceOf(SpaceRelocationPlanner.Refused.class, result);
        assertTrue(refused.reason().contains(reason), refused.reason());
    }
}
