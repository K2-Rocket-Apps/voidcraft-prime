package dev.voidcraft.engine.live;

import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyView;

/** The elapsed time on one ship. */
public record ShipTime(long tick, int remainder, long finished) {

    public ShipTime next(BodyView body) {
        return next(body.activity(), body.finishedSteps());
    }

    ShipTime next(Activity activity, long completed) {
        return new ShipTime(tick + 1, 0, completed);
    }
}
