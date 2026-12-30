package dev.voidcraft.domain.targeting;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.TargetGroup;
import java.util.List;
import org.junit.jupiter.api.Test;

class TacticalFocusTest {
    private static SubsystemAimPoint part(int index, int x, SubsystemClass type) {
        return new SubsystemAimPoint(index, new ComponentKey(index + 1), new ComponentRevision(1), type,
                new BlockCell(-28600000 + x, 64, 20), 0);
    }

    @Test
    void powerStartsOnTheNearSideAndHandsOffFromThePreviousCell() {
        var battery = part(0, 10, SubsystemClass.POWER_STORAGE);
        var breaker = part(1, -10, SubsystemClass.POWER);
        var reactor = part(2, -8, SubsystemClass.POWER_PLANT);
        var order = AimSpec.Salvo.panel(TargetGroup.POWER, null);
        var near = new ModelPoint(-28600100, 64, 20);
        assertEquals(breaker, TacticalFocus.nearest(List.of(battery, reactor, breaker), order, near));
        var last = new ModelPoint(-28600009.5, 64.5, 20.5);
        assertEquals(reactor, TacticalFocus.nearest(List.of(battery, reactor), order, last));
    }

    @Test
    void networkRetainsThePriorityOfGeneratorsOverNearerStorage() {
        var order = AimSpec.Salvo.network(1, 1, false, false);
        var battery = part(0, -10, SubsystemClass.POWER_STORAGE);
        var reactor = part(1, 5, SubsystemClass.POWER_PLANT);
        assertEquals(reactor, TacticalFocus.nearest(List.of(reactor, battery), order,
                new ModelPoint(-28600100, 64, 20)));
    }
}
