package dev.voidcraft.adapter.fake.lock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.*;
import dev.voidcraft.model.time.TickStamp;
import org.junit.jupiter.api.Test;

class ScriptedLockQualityProviderTest {
    @Test
    void returnsStagedQualityForTheStagedTickAndFullOtherwise() {
        ScriptedLockQualityProvider provider = new ScriptedLockQualityProvider();
        TargetRef target = new TargetRef(new ShipKey(2L));
        ShipHandle observer = new ShipHandle(new ShipKey(1L), ShipEpoch.INITIAL);
        provider.stageForTick(target, new TickStamp(5L), LockQuality.NONE);

        assertEquals(LockQuality.NONE, provider.query(observer, target, new TickStamp(5L)).quality());
        assertEquals(LockQuality.FULL, provider.query(observer, target, new TickStamp(6L)).quality());
    }
}
