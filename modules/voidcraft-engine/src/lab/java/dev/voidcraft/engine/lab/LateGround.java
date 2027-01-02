package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.ground.GroundState;
import java.util.function.IntPredicate;

/**
 * Ground of which a part has not come yet. Nobody knows what is in there until it comes, between two steps.
 */
public final class LateGround implements GroundSource {

    private final GroundSource ground;
    private final IntPredicate late;
    private boolean here;

    /** @param late whether the cells with this z are still to come */
    public LateGround(GroundSource ground, IntPredicate late) {
        this.ground = ground;
        this.late = late;
    }

    /** All of it is here from now on. */
    public void comes() {
        here = true;
    }

    private boolean known(int z) {
        return here || !late.test(z);
    }

    @Override
    public GroundState state(int x, int y, int z) {
        return known(z) ? ground.state(x, y, z) : GroundState.UNKNOWN;
    }

    @Override
    public int material(int x, int y, int z) {
        return known(z) ? ground.material(x, y, z) : 0;
    }

    @Override
    public boolean maybeSolid(int sectionX, int sectionY, int sectionZ) {
        for (int z = sectionZ << 4; z < (sectionZ << 4) + 16; z++) {
            if (!known(z)) {
                return true;
            }
        }
        return ground.maybeSolid(sectionX, sectionY, sectionZ);
    }
}
