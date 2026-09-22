package dev.voidcraft.domain.repair;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A destroyed bridge console is scheduled as console work, whichever console it was.
 *
 * <p>The mapping from a broken block to a repair family is a per-id table, and a block that is
 * missing from it does not fail — it falls through to a hull seal, so damage control would send a
 * crew to patch a hull where a console used to be, with the hull recipe's tool and material. That
 * is a silent wrong answer rather than an error, which is why it is pinned here rather than left
 * to review: Issue #163 added a third console, and this is what stops a fourth being forgotten.
 */
class DestroyedConsoleRepairKindTest {

    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(7L), new ShipEpoch(3L));

    @Test
    @DisplayName("every physical console is repaired as a console, and an unknown block as a hull seal")
    void everyConsoleIsConsoleWork() {
        record Case(String path, RepairKind expected) {
        }
        for (Case scenario : new Case[] {
                new Case("helm_console", RepairKind.CONSOLE),
                new Case("engineering_console", RepairKind.CONSOLE),
                new Case("tactical_console", RepairKind.CONSOLE),
                new Case("power_conduit", RepairKind.CONDUIT),
                new Case("hull_plating", RepairKind.HULL_SEAL)}) {
            RepairFixtures fixtures = fixtures();
            BlockTypeId type = new BlockTypeId("voidcraft", scenario.path());

            fixtures.repairs().onDamageCommitted(destroyed(type), new TickStamp(1L));

            List<RepairTask> tasks = fixtures.repairs().tasks(SHIP);
            assertEquals(1, tasks.size(), scenario.path() + " should schedule exactly one work order");
            assertEquals(scenario.expected(), tasks.get(0).kind(),
                    scenario.path() + " was scheduled as the wrong family of work");
            if (scenario.expected() == RepairKind.HULL_SEAL || scenario.expected() == RepairKind.CONDUIT) {
                assertEquals(type, tasks.get(0).replacement(),
                        scenario.path() + " must be restored as itself");
            }
        }
    }

    private static DamagePlan destroyed(BlockTypeId type) {
        return new DamagePlan(
                DamagePlan.SCHEMA_VERSION,
                SHIP,
                7L,
                7L,
                DamageKind.RAY,
                "weapon:impact:7",
                List.of(),
                List.of(),
                List.of(new BlockIntegrityChange(new BlockCell(3, 0, 0), type, 8, 8, 0)),
                List.of(),
                EnergyAccount.afterShield(1, 0, 0),
                new SplitObservation(PartitionVerdict.CONNECTED, 0, 1),
                List.of(),
                List.of(),
                false);
    }

    private static RepairFixtures fixtures() {
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        return RepairFixtures.full(new RepairFixtures.TestBlocks(SHIP), null, new ComponentRegistry(types));
    }
}
