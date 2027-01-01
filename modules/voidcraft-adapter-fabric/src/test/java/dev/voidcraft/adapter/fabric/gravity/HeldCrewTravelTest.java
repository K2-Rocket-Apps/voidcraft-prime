package dev.voidcraft.adapter.fabric.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.appearance.VanillaRegistries;
import dev.voidcraft.adapter.fabric.gravity.CrewGravityPosePacket.Pose;
import dev.voidcraft.adapter.fabric.gravity.HeldCrewTravel.Footing;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A ship's own blocks hurt the crew her field holds whichever way up she is, by vanilla's own block code. */
class HeldCrewTravelTest {

    static {
        VanillaRegistries.bootstrap();
    }

    /** Where they stand in her shipyard; the server's copy of them hangs in the world, nowhere near a block. */
    private static final Vec3 FEET = new Vec3(28_000_000.5, 65, 28_000_000.5);
    private static final Vec3 WORLD = new Vec3(100.5, 200, 100.5);
    private static final BlockPos IN = BlockPos.containing(FEET);

    private final StagedCrew.World world = StagedCrew.World.empty();
    private final StagedCrew crew = StagedCrew.in(world, WORLD);
    private final HeldCrewTravel travel = new HeldCrewTravel();
    private Vec3 feet = FEET;
    /** How often the server has moved them. */
    private long moves;

    @BeforeEach
    void sheIsUpsideDown() {
        world.put(IN.below(), Blocks.IRON_BLOCK);
        crew.setOnGround(true);
        HeldCrewTravel.standingAt(player -> Optional.of(new Footing(6, feet,
                new Quaterniond().rotateZ(Math.PI), moves)));
    }

    @AfterEach
    void forget() {
        HeldCrewTravel.standingAt(player -> Optional.empty());
    }

    @Test
    void aDescendingDeckCannotTurnWalkingOffAnEdgeIntoAJump() {
        // The server has already carried them a metre down along the inverted deck's up axis.
        // The lagging world packet looks like a rise of 0.92 m, but their local feet fell by 0.08 m.
        crew.setDeltaMovement(Vec3.ZERO);
        assertTrue(HeldCrewTravel.takeOff(crew, new Vec3(0, -0.92, 0)));
        assertEquals(Vec3.ZERO, crew.getDeltaMovement());
    }

    @Test
    void theJumpOnARisingDeckIsCountedOnceFromAcceptedFeet() {
        Quaterniond upright = lying(0);
        Pose stood = new Pose(6, new ModelPoint(FEET.x, FEET.y, FEET.z), moves, true);
        Pose rose = new Pose(6, new ModelPoint(FEET.x, FEET.y + 0.42, FEET.z), moves, false);
        assertTrue(HeldCrewTravel.takeOff(crew, new Vec3(0, -0.58, 0)));
        assertEquals(Vec3.ZERO, crew.getDeltaMovement());
        HeldCrewTravel.accepted(crew, stood, rose);
        assertEquals(0.42, inHerFrame(upright).y, 1e-6);
        crew.setDeltaMovement(Vec3.ZERO);
        HeldCrewTravel.accepted(crew, rose, new Pose(6, new ModelPoint(FEET.x, FEET.y + 0.75, FEET.z), moves, false));
        HeldCrewTravel.accepted(crew, stood, new Pose(6, rose.feet(), moves, true));
        HeldCrewTravel.accepted(crew, stood, new Pose(6, rose.feet(), moves + 1, false));
        HeldCrewTravel.accepted(crew, stood, new Pose(7, rose.feet(), moves, false));
        HeldCrewTravel.accepted(crew, stood, new Pose(6, new ModelPoint(FEET.x, FEET.y - 0.08, FEET.z), moves, false));
        assertEquals(Vec3.ZERO, crew.getDeltaMovement());
    }

    @Test
    void magmaUnderThemBurnsTheirFeet() {
        world.put(IN.below(), Blocks.MAGMA_BLOCK);
        assertTrue(travel.travel(crew));
        assertEquals(List.of("hurt 1.0"), harms());
        crew.harms.clear();
        crew.setOnGround(false);
        travel.travel(crew);
        assertEquals(List.of(), harms(), "in the middle of a jump");
    }

    @Test
    void fireHurtsThemAndThenSetsThemAlight() {
        world.put(IN, Blocks.FIRE);
        travel.travel(crew);
        assertEquals(List.of("hurt 1.0"), harms());
        for (int tick = 0; tick < 30; tick++) {
            // What vanilla's move makes of the server's copy, which stands in no fire, with every movement packet.
            if (crew.getRemainingFireTicks() <= 0) {
                crew.setRemainingFireTicks(-20);
            }
            travel.travel(crew);
        }
        assertTrue(crew.getRemainingFireTicks() > 100, "alight for " + crew.getRemainingFireTicks() + " ticks");
    }

    @Test
    void aBerryBushPricksWhoeverWalksInIt() {
        world.put(IN, Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, 3));
        travel.travel(crew);
        travel.travel(crew);
        assertEquals(List.of(), harms(), "standing still in it");
        feet = FEET.add(0.1, 0, 0);
        travel.travel(crew);
        assertEquals(List.of("hurt 1.0"), harms());
    }

    /** A weightless player's tick is another mixin's, which leaves this one with where they last stood on her deck. */
    @Test
    void aLiftOrAWayRoundOutsideTheHullIsNoStep() {
        travel.travel(crew);
        feet = FEET.add(0, 0, 40);
        BlockPos there = BlockPos.containing(feet);
        world.put(there.below(), Blocks.IRON_BLOCK);
        world.put(there, Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, 3));
        travel.travel(crew);
        assertEquals(List.of(), harms(), "put down in a bush, not walking in it");
        feet = feet.add(0.1, 0, 0);
        travel.travel(crew);
        assertEquals(List.of("hurt 1.0"), harms(), "and then a step in it");
    }

    /** The next deck is four blocks up: no farther than somebody thrown along a corridor comes in one tick. */
    @Test
    void norIsALiftToTheNextDeck() {
        travel.travel(crew);
        crew.tickCount++;
        moves++;
        putThemInABush(FEET.add(3, 4, 0));
        travel.travel(crew);
        assertEquals(List.of(), harms(), "put down in a bush, not walking in it");
        crew.tickCount++;
        feet = feet.add(0.1, 0, 0);
        travel.travel(crew);
        assertEquals(List.of("hurt 1.0"), harms(), "and then a step in it");
    }

    @Test
    void norIsAShortWayRoundOutsideTheHull() {
        travel.travel(crew);
        crew.tickCount += 40;
        putThemInABush(FEET.add(3, 4, 0));
        travel.travel(crew);
        assertEquals(List.of(), harms(), "back on her deck in a bush, not walking in it");
        crew.tickCount++;
        feet = feet.add(0.1, 0, 0);
        travel.travel(crew);
        assertEquals(List.of("hurt 1.0"), harms(), "and then a step in it");
    }

    private void putThemInABush(Vec3 there) {
        feet = there;
        BlockPos in = BlockPos.containing(there);
        world.put(in.below(), Blocks.IRON_BLOCK);
        world.put(in, Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, 3));
    }

    @Test
    void theBlowAndWhateverTheyDropDyingOfItAreWhereTheyAreInTheWorld() {
        world.put(IN.below(), Blocks.MAGMA_BLOCK);
        world.put(IN, Blocks.WITHER_ROSE);
        crew.whenHurt = () -> crew.setDeltaMovement(0.3, 0, 0);
        travel.travel(crew);
        assertEquals(List.of("hurt 1.0", "effect.minecraft.wither"), harms(), "her other blocks are asked after it");
        assertEquals(WORLD, crew.harms.get(0).at());
        assertEquals(new Vec3(0.3, 0, 0), crew.getDeltaMovement(), "what the blow left them with");
    }

    /** Vanilla begins every tick by dropping what is under 0.003 of a motion, along each of the world's axes. */
    @Test
    void whatABlowLeftIsGoneBeforeTheNextOne() {
        for (int roll = 0; roll <= 180; roll += 5) {
            Quaterniond attitude = lying(roll);
            crew.setDeltaMovement(inTheWorld(new Vector3d(0.4, 0.4, 0), attitude));
            for (int tick = 0; tick < 100; tick++) {
                Vec3 left = crew.getDeltaMovement();
                crew.setDeltaMovement(rounded(left.x), rounded(left.y), rounded(left.z));
                travel.travel(crew);
            }
            assertEquals(0, inHerFrame(attitude).x, 1e-4, "still thrown along the deck, at roll " + roll);
        }
    }

    @Test
    void aJumpAwayFromAnInvertedDeckMovesDownInTheWorld() {
        Quaterniond rolled = new Quaterniond().rotateZ(Math.PI);
        assertEquals(true, HeldCrewTravel.rises(new Vec3(0, -0.42, 0), rolled));
        assertEquals(false, HeldCrewTravel.rises(new Vec3(0, 0.42, 0), rolled));
    }

    @Test
    void vanillaReadsTheHoneyAtTheirDeckFeetForAJump() {
        Quaterniond attitude = lying(0);
        world.put(IN.below(), Blocks.HONEY_BLOCK);
        HeldCrewTravel.jump(crew, () -> crew.setDeltaMovement(0, 0.42 * crew.voidcraft$blockJumpFactor(), 0));
        assertEquals(0.21, inHerFrame(attitude).y, 1e-6);
        assertEquals(WORLD, crew.position());
    }

    @Test
    void aJumpGoesUpFromTheirDeckAndASprintsPushGoesAhead() {
        for (int roll : new int[] {0, 30, 75, 90, 150}) {
            Quaterniond attitude = lying(roll);
            crew.setYRot(0);
            assertJump(new Vector3d(0, 0.42, 0.2), attitude, new Vec3(0, 0.42, 0.2), "at roll " + roll);
        }
        crew.setYRot(90);
        assertJump(new Vector3d(-0.2, 0.42, 0), lying(75), new Vec3(-0.2, 0.42, 0), "down the slope of her deck");
        crew.setXRot(90);
        crew.setYRot(0);
        assertJump(new Vector3d(0, 0.42, 0), lying(0), new Vec3(0, 0.42, 0), "standing, looking at their feet");
    }

    @Test
    void aJumpInTheWorldIsVanillas() {
        HeldCrewTravel.standingAt(player -> Optional.empty());
        Vec3 jumped = new Vec3(0.1, 0.42, -0.2);
        HeldCrewTravel.jump(crew, () -> crew.setDeltaMovement(jumped));
        assertEquals(jumped, crew.getDeltaMovement());
    }

    /** Vanilla's jump sets the way up and adds a sprint's push, both along the world's axes. */
    private void assertJump(Vector3d expected, Quaterniond attitude, Vec3 vanilla, String where) {
        Vec3 standing = inTheWorld(new Vector3d(0, -0.0784, 0), attitude);
        crew.setDeltaMovement(standing);
        HeldCrewTravel.jump(crew, () ->
                crew.setDeltaMovement(standing.x + vanilla.x, vanilla.y, standing.z + vanilla.z));
        Vector3d felt = inHerFrame(attitude);
        assertEquals(0, felt.distance(expected), 1e-6, where + ": " + felt + ", not " + expected);
    }

    @Test
    void somebodyMovedMeanwhileIsNotPutBack() {
        world.put(IN.below(), Blocks.MAGMA_BLOCK);
        Vec3 elsewhere = new Vec3(0.5, 70, 0.5);
        crew.whenHurt = () -> crew.voidcraft$position(elsewhere);
        travel.travel(crew);
        assertEquals(elsewhere, crew.position());
    }

    @Test
    void aWitherRoseWithersThem() {
        world.put(IN, Blocks.WITHER_ROSE);
        travel.travel(crew);
        assertEquals(List.of("effect.minecraft.wither"), harms());
    }

    @Test
    void theServersCopyStaysWhereItIsAndSomebodyNotHeldIsVanillas() {
        travel.travel(crew);
        assertEquals(WORLD, crew.position());
        assertEquals(100.2, crew.getBoundingBox().minX, 1e-6);
        assertTrue(crew.onGround());
        HeldCrewTravel.standingAt(player -> Optional.empty());
        assertFalse(travel.travel(crew));
        assertEquals(List.of(), harms());
    }

    private Quaterniond lying(int roll) {
        Quaterniond attitude = new Quaterniond().rotateZ(Math.toRadians(roll));
        HeldCrewTravel.standingAt(player -> Optional.of(new Footing(6, feet, attitude, 0)));
        return attitude;
    }

    private Vector3d inHerFrame(Quaterniond attitude) {
        Vec3 motion = crew.getDeltaMovement();
        return attitude.transformInverse(new Vector3d(motion.x, motion.y, motion.z));
    }

    private static Vec3 inTheWorld(Vector3d motion, Quaterniond attitude) {
        Vector3d turned = attitude.transform(motion);
        return new Vec3(turned.x, turned.y, turned.z);
    }

    private static double rounded(double motion) {
        return Math.abs(motion) < 0.003 ? 0 : motion;
    }

    private List<String> harms() {
        return crew.harms.stream().map(StagedCrew.Harm::what).toList();
    }
}
