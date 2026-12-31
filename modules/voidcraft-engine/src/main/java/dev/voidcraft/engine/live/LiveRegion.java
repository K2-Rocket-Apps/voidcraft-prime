package dev.voidcraft.engine.live;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.TickResult;
import java.util.Optional;
import java.util.concurrent.Executor;

/** The lab's synchronous tick, as a baseline for the running game's tick boundary. */
public final class LiveRegion {

    private final EngineRegion region;
    private TickResult done;

    public LiveRegion(EngineRegion region, Executor executor) {
        this.region = region;
    }

    public void seal(StepInput input, boolean advance) {
        done = advance ? region.tick(input) : null;
    }

    public Optional<TickResult> open() {
        return Optional.ofNullable(done);
    }
}
