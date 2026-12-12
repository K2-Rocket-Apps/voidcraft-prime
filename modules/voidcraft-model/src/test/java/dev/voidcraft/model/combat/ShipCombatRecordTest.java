package dev.voidcraft.model.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #312's record invariants and its one disclosed bit. */
class ShipCombatRecordTest {

    private static final ShipKey SHIP = new ShipKey(3L);

    @Test
    @DisplayName("a status is always its cause's, and only a fielded capability can be lost")
    void invariants() {
        CombatStatusCause weapons = new CombatStatusCause(Set.of(CombatCapability.WEAPONS), Optional.empty(), -1, -1,
                List.of(), 0);
        assertEquals(ShipCombatStatus.MISSION_KILLED, weapons.status());
        assertThrows(IllegalArgumentException.class, () -> new ShipCombatRecord(SHIP, ShipCombatStatus.OPERATIONAL,
                1L, weapons, Set.of(CombatCapability.WEAPONS), 0, -1));
        assertThrows(IllegalArgumentException.class, () -> new ShipCombatRecord(SHIP, ShipCombatStatus.MISSION_KILLED,
                1L, weapons, Set.of(), 0, -1));
        assertEquals(ShipCombatStatus.DESTROYED, new CombatStatusCause(Set.of(), Optional.of(DestructionKind.CORE_LOSS),
                -1, -1, List.of(), 0).status());
        assertThrows(IllegalArgumentException.class, () -> new CombatStatusCause(Set.of(), Optional.empty(), 10, 5,
                List.of(), 0), "a hull never holds more than its peak");
    }

    @Test
    @DisplayName("the cause reads as what is lost, what of, and by whose fire")
    void describe() {
        LostEquipment gun = new LostEquipment(new ComponentKey(9L),
                new ComponentTypeId("voidcraft", "weapon/beam_mount"),
                new BlockCell(0, 0, 0), CombatCapability.WEAPONS, EquipmentLoss.DESTROYED,
                Optional.of(new StrikeProvenance(Optional.of(new ShipKey(4L)), "weapon:component#2", 10L)));
        assertEquals("weapons lost: weapon/beam_mount component#9 DESTROYED by ship#4",
                new CombatStatusCause(Set.of(CombatCapability.WEAPONS), Optional.empty(), -1, -1, List.of(gun), 0)
                        .describe());
        LostEquipment rammed = new LostEquipment(new ComponentKey(9L),
                new ComponentTypeId("voidcraft", "weapon/beam_mount"),
                new BlockCell(0, 0, 0), CombatCapability.WEAPONS, EquipmentLoss.DESTROYED,
                Optional.of(new StrikeProvenance(Optional.of(new ShipKey(4L)), "collision:e7:1", 10L)));
        assertEquals("weapons lost: weapon/beam_mount component#9 DESTROYED in a collision with ship#4",
                new CombatStatusCause(Set.of(CombatCapability.WEAPONS), Optional.empty(), -1, -1, List.of(rammed), 0)
                        .describe(), "Issue #680: a ram names the ship she hit, not a shooter");
        LostEquipment grounded = new LostEquipment(new ComponentKey(9L),
                new ComponentTypeId("voidcraft", "weapon/beam_mount"),
                new BlockCell(0, 0, 0), CombatCapability.WEAPONS, EquipmentLoss.DESTROYED,
                Optional.of(new StrikeProvenance(Optional.empty(), "collision:e8:2", 10L)));
        assertEquals("weapons lost: weapon/beam_mount component#9 DESTROYED in a collision with terrain",
                new CombatStatusCause(Set.of(CombatCapability.WEAPONS), Optional.empty(), -1, -1,
                        List.of(grounded), 0).describe());
        assertEquals("nothing lost", CombatStatusCause.NONE.describe());
        assertEquals("hull broken: 40 of 100 blocks left", new CombatStatusCause(Set.of(),
                Optional.of(DestructionKind.STRUCTURAL), 40, 100, List.of(), 0).describe());
    }

    @Test
    @DisplayName("only the 'out' bucket of the two-bucket field is evidence that a contact is out")
    void disclosedBit() {
        assertTrue(ShipCombatStatus.disclosesOut(new DisclosedValue.Bucket(1, 2)));
        assertFalse(ShipCombatStatus.disclosesOut(new DisclosedValue.Bucket(0, 2)));
        assertFalse(ShipCombatStatus.disclosesOut(new DisclosedValue.Bucket(1, 4)), "not on the field's scale");
        assertFalse(ShipCombatStatus.disclosesOut(DisclosedValue.Existence.PRESENT));
        assertTrue(ShipCombatStatus.OPERATIONAL.inTheFight());
        assertFalse(ShipCombatStatus.MISSION_KILLED.inTheFight());
        assertFalse(ShipCombatStatus.DESTROYED.inTheFight());
    }

    @Test
    @DisplayName("a cause reference too long to keep is cut to fit, never refused at a damage commit")
    void provenanceIsBounded() {
        StrikeProvenance kept = StrikeProvenance.of(Optional.empty(), "x".repeat(400), 1L);
        assertEquals(StrikeProvenance.MAX_CAUSE_BYTES, kept.causeRef().length());
    }
}
