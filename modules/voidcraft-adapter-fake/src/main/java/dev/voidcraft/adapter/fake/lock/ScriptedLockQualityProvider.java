package dev.voidcraft.adapter.fake.lock;

import dev.voidcraft.domain.lock.LockQualityProvider;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.LockQualityView;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A deterministic, privileged lock-quality provider for tests: stage exact quality per
 * target/tick instead of computing one, so guidance-degradation/loss scenarios are reproducible
 * without depending on real kinematics or a distance formula.
 */
public final class ScriptedLockQualityProvider implements LockQualityProvider {

    private final Map<TargetRef, LockQuality> defaults = new LinkedHashMap<>();
    private final Map<StagedKey, LockQuality> staged = new LinkedHashMap<>();

    public void stage(TargetRef target, LockQuality quality) {
        defaults.put(Objects.requireNonNull(target, "target"), Objects.requireNonNull(quality, "quality"));
    }

    public void stageForTick(TargetRef target, TickStamp tick, LockQuality quality) {
        staged.put(new StagedKey(Objects.requireNonNull(target, "target"), Objects.requireNonNull(tick, "tick")),
                Objects.requireNonNull(quality, "quality"));
    }

    @Override
    public LockQualityView query(ShipHandle observer, TargetRef target, TickStamp tick) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(tick, "tick");
        LockQuality quality = staged.getOrDefault(
            new StagedKey(target, tick),
            defaults.getOrDefault(target, LockQuality.FULL));
        return new LockQualityView(target, quality, tick);
    }

    private record StagedKey(TargetRef target, TickStamp tick) {
    }
}
