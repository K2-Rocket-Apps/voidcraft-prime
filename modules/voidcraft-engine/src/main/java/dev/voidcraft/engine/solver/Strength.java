package dev.voidcraft.engine.solver;

/**
 * What a block holds at one place, for each square metre, and the work it takes to break it.
 *
 * @param push  how hard it pushes until its work is used up
 * @param still up to this push a touch leaves no wear
 * @param shear the most it holds sideways
 * @param crush joules to crush it
 * @param tear  joules to tear it out
 */
record Strength(double push, double still, double shear, double crush, double tear) {

    /** The same block with another push. */
    Strength pushing(double newtons) {
        return new Strength(newtons, still, shear, crush, tear);
    }

    /** So many times as strong, but in nothing stronger than another one. */
    Strength times(double times, Strength most) {
        return new Strength(Math.min(times * push, most.push), Math.min(times * still, most.still),
                Math.min(times * shear, most.shear), Math.min(times * crush, most.crush),
                Math.min(times * tear, most.tear));
    }

    /**
     * A block that lies in the ground with everything round it: to push it sideways is to tear it out. So it holds the
     * larger of its shear strength and its tear work over one block, as a push is the larger of two as well.
     */
    Strength bedded() {
        return new Strength(push, still, Math.max(shear, tear), crush, tear);
    }

    /**
     * A block nothing bears up from below holds only what its sides carry by shear, and gives after one block.
     *
     * @param sides how many of its four sides lie against something
     */
    Strength hung(int sides) {
        double most = Math.min(sides * shear, push);
        return new Strength(most, Math.min(most, still), Math.min(most, shear), Math.min(most, crush),
                Math.min(most, tear));
    }
}
