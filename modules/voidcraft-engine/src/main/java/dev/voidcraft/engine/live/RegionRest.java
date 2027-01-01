package dev.voidcraft.engine.live;

import dev.voidcraft.engine.StepInput;
import dev.voidcraft.model.hull.EngineView;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.hull.ShipRest;
import java.util.function.Supplier;

/** Commands collected while the owner has the last complete publication. */
public final class RegionRest implements ShipRest {

    private final Supplier<EngineView> view;

    public RegionRest(Supplier<EngineView> view) {
        this.view = view;
    }

    @Override
    public void requestWake(ShipId ship, String reason) {
    }

    @Override
    public void blockRest(ShipId ship, String reason) {
    }

    @Override
    public int stepsPassed(ShipId ship) {
        return 0;
    }

    @Override
    public void link(ShipId first, ShipId second) {
    }

    @Override
    public void unlink(ShipId first, ShipId second) {
    }

    public void seal(LiveRegion region, StepInput input, boolean advance) {
        region.seal(input, advance);
    }
}
