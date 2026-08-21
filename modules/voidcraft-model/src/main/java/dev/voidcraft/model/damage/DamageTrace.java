package dev.voidcraft.model.damage;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Complete bounded explanation of one queued interaction's ten stages. */
public record DamageTrace(
        ShipKey ship,
        long queueId,
        long requestSequence,
        TickStamp tick,
        List<DamageStageReport> stages,
        Optional<DamageFaultCode> terminalFault) {

    public DamageTrace {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(stages, "stages");
        Objects.requireNonNull(terminalFault, "terminalFault");
        if (queueId <= 0L || requestSequence <= 0L
                || stages.size() != DamageStage.values().length) {
            throw new IllegalArgumentException("damage trace identity or stage count is invalid");
        }
        stages = List.copyOf(stages);
        EnumSet<DamageStage> seen = EnumSet.noneOf(DamageStage.class);
        for (DamageStageReport stage : stages) {
            if (!seen.add(stage.stage())) {
                throw new IllegalArgumentException("damage trace repeats stage " + stage.stage());
            }
        }
    }
}
