package dev.voidcraft.adapter.fabric.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.appearance.VanillaRegistries;
import dev.voidcraft.adapter.fabric.gravity.HeldCrewTravel.Footing;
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

    @BeforeEach
    void sheIsUpsideDown() {
        world.put(IN.below(), Blocks.IRON_BLOCK);
        crew.setOnGround(true);
        HeldCrewTravel.standingAt(player -> Optional.of(new Footing(6, feet,
                new Quaterniond().rotateZ(Math.PI))));
    }

    @AfterEach
    void forget() {
        HeldCrewTravel.standingAt(player -> Optional.empty());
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
        HeldCrewTravel.standingAt(player -> Optional.of(new Footing(6, feet, attitude)));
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
