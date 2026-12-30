package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.SalvoCount;
import dev.voidcraft.model.firecontrol.SalvoResult;
import dev.voidcraft.model.firecontrol.WeaponBank;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class TacticalVolleyTest {
    @Test
    void outOfRangeCannotTriggerOrdersWhileTheOtherBankReloads() {
        var phaser = new WeaponBank(BankFamily.PHASER, BankSector.BOW);
        var launcher = new WeaponBank(BankFamily.LAUNCHER, BankSector.BOW);
        var refused = SalvoResult.Bank.empty(phaser).plus(SalvoCount.OUT_OF_RANGE);
        var fired = SalvoResult.Bank.empty(launcher).plus(SalvoCount.FIRED);
        var volley = new SalvoResult(1, Optional.empty(), Optional.empty(), List.of(refused, fired));
        assertEquals(1 << phaser.index(), TacticalVolley.refusedBanks(volley));
        var mixed = new SalvoResult(2, Optional.empty(), Optional.empty(),
                List.of(refused.plus(SalvoCount.FIRED), fired.plus(SalvoCount.HIT)));
        assertEquals(0, TacticalVolley.refusedBanks(mixed));
    }
}
