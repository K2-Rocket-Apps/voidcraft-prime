package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.targeting.AimSpec;
import java.util.Collections;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

class TacticalSolutionPageTest {
    @Test
    void changedPageCannotBorrowAnOldAimEvenWhenTheNextRowIsAnotherReactor() {
        var order = new AimSpec.Salvo(AimSpec.Salvo.SHIP);
        var type = SubsystemClass.POWER_PLANT;
        var aim = new TargetSolutionProjection(new ContactToken(5), ScanTier.DEEP, 900, 1,
                OptionalInt.of(21), Optional.of(type), false, order, 7);
        var cell = new DisclosedValue.Vector(7, 8, 9, 1);
        var rows = Collections.nCopies(22, new TargetDesk.Part(21, type, 100, cell));
        assertEquals(21, TargetDesk.focused(aim, 7, rows));
        assertEquals(-1, TargetDesk.focused(aim, 8, rows));
        assertEquals(-1, TargetDesk.focused(aim, 0, rows));
        var shifted = Collections.nCopies(22, new TargetDesk.Part(21, SubsystemClass.POWER, 100, cell));
        assertEquals(-1, TargetDesk.focused(aim, 7, shifted));
    }
}
