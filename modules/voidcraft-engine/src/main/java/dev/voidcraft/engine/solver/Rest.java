package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.EngineBody;

/** When a body that lies on something, or on water, has been still for long enough to go to rest. */
final class Rest {

    /** One second on something solid. No corner of the body may come further than this in it, in metres. */
    private static final int STEPS = 60;
    private static final double CREEP = 1e-3;
    /** Two seconds on water, which never lies quite still. */
    private static final int STEPS_ON_WATER = 120;
    private static final double CREEP_ON_WATER = 0.05;

    private Rest() {
    }

    /** Counts a step of a body, and returns whether she has been still for long enough. */
    static boolean calm(Mover mover, boolean mayRest) {
        EngineBody body = mover.body;
        if (!mayRest) {
            body.restless();
            return false;
        }
        boolean water = mover.outside.supports();
        body.moved(mover.movedSince(mover.started), water ? CREEP_ON_WATER : CREEP);
        return body.calmSteps() >= (water ? STEPS_ON_WATER : STEPS);
    }
}
