package dev.voidcraft.bootstrap.scenario.cosco;

/**
 * The USS Cosco's defining numbers, in one place (Issue #279, milestone M5a).
 *
 * <p>Everything else — the silhouette ({@link CoscoShape}), the deck plan ({@link CoscoLayout}) and
 * the blocks ({@link CoscoHull}) — is derived from {@link #LENGTH} and the deck grid below, so a
 * different size is one number.
 */
public final class CoscoSpec {

    /**
     * Bow to stern, in blocks: the length that puts the hull between {@link #BLOCKS_LOW} and
     * {@link #BLOCKS_HIGH} blocks. Calibrated by {@code CoscoHullDimensionsTest}, which counts the
     * generator's own output at this length.
     */
    public static final int LENGTH = 520;

    /**
     * A small Cosco for in-process builds through the fake adapter: the same generator and plan at a
     * length a unit test can stream, discover and topologise in seconds.
     */
    public static final int TEST_LENGTH = 200;

    /** The shortest hull the plan is defined for: below it the saucer holds no ring of rooms. */
    public static final int MIN_LENGTH = 180;

    /** The block-count range the owner asked for: about a million. */
    public static final long BLOCKS_LOW = 900_000L;

    /** The block-count range the owner asked for: about a million. */
    public static final long BLOCKS_HIGH = 1_200_000L;

    /** Floor to floor: a floor block and four of air. */
    public static final int DECK_PITCH = 5;

    /**
     * Every deck's floor lies at {@code y ≡ FLOOR_PHASE (mod DECK_PITCH)}, hull-relative. The keel's
     * outer skin is {@code y = 1} and its liner {@code y = 2}, so the lowest deck stands on the liner.
     */
    public static final int FLOOR_PHASE = 2;

    /** Air above a floor: a deck's clear height. */
    public static final int DECK_AIR = DECK_PITCH - 1;

    /** The name on her hull. */
    public static final String NAME = "USS COSCO";

    /** Her registry. */
    public static final String REGISTRY = "NCC-1797";

    /** A typical assembly pad height; her top must stay under the build limit from there. */
    public static final int TYPICAL_PAD_Y = 64;

    /** Minecraft 1.20's build limit. */
    public static final int BUILD_LIMIT_Y = 320;

    // ------------------------------------------------------------------ the systems pass (M5b)

    /**
     * The block the systems pass (M5b) places on each {@code TURBOLIFT_PAD} reservation. The plan
     * reserves the pads now — two clear cells over each, one bank per lobby, stops labelled by deck —
     * and M5b fills them once the turbolift lane's block exists.
     */
    public static final String TURBOLIFT_BLOCK = "voidcraft:turbolift";

    /** The component discovery authors from a turbolift block: one stop of a bank. */
    public static final String TURBOLIFT_COMPONENT = "voidcraft:transit/turbolift";

    /** The block the systems pass places on each {@code GRAVITY_GENERATOR} reservation. */
    public static final String GRAVITY_GENERATOR_BLOCK = "voidcraft:gravity_generator";

    /**
     * A capital gravity generator's coverage radius, in blocks. The plan puts a generator on each of
     * two buses, A and B, in every pressure zone, and {@code CoscoSystemsReservationTest} proves every
     * cell a player can stand in lies within this of one on each bus.
     */
    public static final int GRAVITY_RADIUS_CAPITAL = 96;

    private CoscoSpec() {
    }

    /**
     * Whether a hull-relative height is a deck floor.
     *
     * @param y the height
     * @return true on the floor grid
     */
    public static boolean isFloor(int y) {
        return Math.floorMod(y - FLOOR_PHASE, DECK_PITCH) == 0;
    }

    /**
     * The floor of the deck a height belongs to: the floor at or below it.
     *
     * @param y the height
     * @return that floor's height
     */
    public static int floorOf(int y) {
        return y - Math.floorMod(y - FLOOR_PHASE, DECK_PITCH);
    }

    /**
     * How far above its deck's floor a height is: 0 on the floor, 1..4 in the air above it.
     *
     * @param y the height
     * @return the level within the deck
     */
    public static int levelOf(int y) {
        return Math.floorMod(y - FLOOR_PHASE, DECK_PITCH);
    }

    /**
     * The floor grid height nearest a height.
     *
     * @param y any height
     * @return the closest floor
     */
    public static int nearestFloor(double y) {
        int below = floorOf((int) Math.floor(y));
        return y - below > DECK_PITCH / 2.0 ? below + DECK_PITCH : below;
    }
}
