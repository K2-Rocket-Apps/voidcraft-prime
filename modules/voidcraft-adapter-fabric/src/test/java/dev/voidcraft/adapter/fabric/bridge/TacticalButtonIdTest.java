package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.firecontrol.AimMode;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSelector;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #272 (ADR-0071): every key the Tactical console sends is one signed byte, no two keys share an
 * id, and each bank key's id is pinned to its meaning — a key's id is all the server reads.
 */
class TacticalButtonIdTest {
    @Test
    void holdFireIsDistinctFromTheEngagementToggleAndTheViewer() {
        assertEquals(124, TacticalFireControlButtons.HOLD_FIRE);
        assertTrue(ViewerButtons.requestOf(TacticalFireControlButtons.HOLD_FIRE).isEmpty());
        assertTrue(TacticalFireControlButtons.HOLD_FIRE != BridgeStationBlockEntity.BUTTON_TACTICAL_ENGAGE_ALL);
    }

    @Test
    void familyKeyCanOnlyNameOneOfTheFourBankFamilies() {
        for (var family : BankFamily.values()) {
            assertEquals(family, TacticalGunPacket.family(TacticalGunPacket.key(family)));
        }
        for (int key = 0; key <= 255; key++) {
            if (key == 0 || key > 4) {
                assertTrue(TacticalGunPacket.family(key) == null);
            }
        }
    }


    private static final ShipKey SHIP = new ShipKey(42L);

    /** Every id the Tactical console's screen can send, old keys and bank keys alike. */
    private static List<Integer> everyTacticalId() {
        List<Integer> ids = new ArrayList<>();
        for (int offset = 0; offset < ShieldRegion.values().length * 2; offset++) {
            ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_OVERCHARGE_BASE + offset);
        }
        ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_WEAPON_FIRE);
        ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_LAUNCHER_FIRE);
        ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_POINT_DEFENSE_OFF);
        ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_POINT_DEFENSE_AUTO);
        ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_POINT_DEFENSE_MANUAL);
        ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_DESIGNATE_NEXT);
        ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_RELEASE_TARGET);
        for (ShieldColour colour : ShieldColour.values()) {
            ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_SHIELD_COLOUR_BASE + colour.wireId());
        }
        ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_SHIELD_OFF);
        ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_SHIELD_ON);
        for (int slot = 1; slot <= BridgeStationBlockEntity.TACTICAL_WEAPON_SLOTS; slot++) {
            ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_WEAPON_SLOT_BASE + slot - 1);
        }
        for (int slot = 1; slot <= BridgeStationBlockEntity.TACTICAL_LAUNCHER_SLOTS; slot++) {
            ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_LAUNCHER_SLOT_BASE + slot - 1);
        }
        ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_FIRE_ALL);
        ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_NULLSTAR_LAUNCH);
        ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_FLAK_BARRAGE);
        // Plan section 12.3, D-07: the transport window keys.
        for (int region = 0; region < ShieldRegion.values().length; region++) {
            ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_WINDOW_BASE + region);
            int close = BridgeStationBlockEntity.tacticalCloseWindowButton(ShieldRegion.values()[region]);
            assertTrue(ViewerButtons.requestOf(close).isEmpty());
            ids.add(close);
        }
        ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_WINDOW_AUTO);
        ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_WINDOW_APPROVE);
        ids.add(BridgeStationBlockEntity.BUTTON_TACTICAL_WINDOW_DENY);
        ids.addAll(bankIds());
        ids.addAll(tractorIds());
        // Plan 3.1 (ADR-0191): the aim keys.
        ids.addAll(TacticalAimButtons.ids());
        // ADR-0192: the fire-control array's three mode keys.
        ids.add(TacticalFireControlButtons.PASSIVE);
        ids.add(TacticalFireControlButtons.ACTIVE);
        ids.add(TacticalFireControlButtons.FOCUSED);
        ids.add(TacticalFireControlButtons.SCAN_TARGET);
        ids.add(TacticalFireControlButtons.HOLD_FIRE);
        return ids;
    }

    /** The Tractor page's keys (Issue #276, ADR-0081): ten for each of T1 and T2. */
    private static List<Integer> tractorIds() {
        List<Integer> ids = new ArrayList<>();
        for (int slot = 1; slot <= TacticalTractorButtons.SLOTS; slot++) {
            for (TacticalTractorButtons.Key key : TacticalTractorButtons.Key.values()) {
                ids.add(TacticalTractorButtons.id(slot, key));
            }
        }
        return ids;
    }

    private static List<Integer> bankIds() {
        List<Integer> ids = new ArrayList<>();
        for (int slot = 1; slot <= TacticalBankButtons.WEAPON_MOUNT_KEYS; slot++) {
            ids.add(TacticalBankButtons.weaponMount(slot));
        }
        for (int slot = 1; slot <= TacticalBankButtons.LAUNCHER_MOUNT_KEYS; slot++) {
            ids.add(TacticalBankButtons.launcherMount(slot));
        }
        for (WeaponBank bank : WeaponBank.all()) {
            ids.add(TacticalBankButtons.bank(bank));
        }
        ids.add(TacticalBankButtons.FIRE_ALL_BEARING);
        ids.add(TacticalBankButtons.TORPEDO_SALVO);
        ids.add(TacticalBankButtons.POINT_DEFENSE_AUTO_ALL);
        ids.add(TacticalBankButtons.POINT_DEFENSE_OFF_ALL);
        ids.add(TacticalBankButtons.PHASERS);
        return ids;
    }

    @Test
    void closingAWindowCannotBecomeAnOpenOrAnExtension() {
        for (var region : ShieldRegion.values()) {
            var close = CommandPayload.TransportWindowPayload.close(region);
            assertEquals(region, close.region());
            assertTrue(close.closing());
            assertEquals(0, close.durationTicks());
            assertThrows(IllegalArgumentException.class, () -> new CommandPayload.TransportWindowPayload(region, 0));
            assertThrows(IllegalArgumentException.class,
                    () -> new CommandPayload.TransportWindowPayload(region, 1, true));
        }
    }

    @Test
    @DisplayName("every Tactical key fits the signed byte a container button click carries, and none repeats")
    void idsAreUniqueSignedBytes() {
        List<Integer> ids = everyTacticalId();
        Set<Integer> seen = new HashSet<>();
        for (int id : ids) {
            assertTrue(id >= Byte.MIN_VALUE && id <= Byte.MAX_VALUE, id + " is not a signed byte");
            assertTrue(id != 0, "0 is no key");
            assertTrue(seen.add(id), id + " is sent by two keys");
        }
        assertEquals(bankIds().size(), 64 + 16 + 24 + 5);
    }

    @Test
    @DisplayName("the bank keys are pinned: -1..-64 weapon slots, -65..-80 tubes, -81..-104 banks, then -105..-108")
    void bankIdsArePinned() {
        assertEquals(-1, TacticalBankButtons.weaponMount(1));
        assertEquals(-64, TacticalBankButtons.weaponMount(64));
        assertEquals(-65, TacticalBankButtons.launcherMount(1));
        assertEquals(-80, TacticalBankButtons.launcherMount(16));
        assertEquals(-81, TacticalBankButtons.bank(WeaponBank.ofIndex(0)));
        assertEquals(-104, TacticalBankButtons.bank(WeaponBank.ofIndex(WeaponBank.COUNT - 1)));
        assertEquals(-105, TacticalBankButtons.FIRE_ALL_BEARING);
        assertEquals(-106, TacticalBankButtons.TORPEDO_SALVO);
        assertEquals(-107, TacticalBankButtons.POINT_DEFENSE_AUTO_ALL);
        assertEquals(-108, TacticalBankButtons.POINT_DEFENSE_OFF_ALL);
        assertEquals(-108, TacticalBankButtons.LOWEST);
        assertEquals(109, TacticalBankButtons.PHASERS, "the negative half is full; PHASERS sits below the viewer");
        assertTrue(TacticalBankButtons.PHASERS < ViewerButtons.BASE);
        assertThrows(IllegalArgumentException.class, () -> TacticalBankButtons.weaponMount(65));
        assertThrows(IllegalArgumentException.class, () -> TacticalBankButtons.launcherMount(0));
    }

    @Test
    @DisplayName("each bank key asks for exactly its own bank, mount or salvo, on the seat's own ship")
    void eachKeyMeansItsOwnSelector() {
        for (int slot = 1; slot <= TacticalBankButtons.WEAPON_MOUNT_KEYS; slot++) {
            assertEquals(new BankSelector.Mount(FireMount.WEAPON, slot),
                    bankFire(TacticalBankButtons.weaponMount(slot)).selector());
        }
        for (int slot = 1; slot <= TacticalBankButtons.LAUNCHER_MOUNT_KEYS; slot++) {
            assertEquals(new BankSelector.Mount(FireMount.LAUNCHER, slot),
                    bankFire(TacticalBankButtons.launcherMount(slot)).selector());
        }
        for (WeaponBank bank : WeaponBank.all()) {
            CommandPayload.BankFirePayload payload = bankFire(TacticalBankButtons.bank(bank));
            assertEquals(new BankSelector.Bank(bank), payload.selector());
            assertEquals(AimMode.DESIGNATION_OR_BORESIGHT, payload.aim(), "a bank fires blind with no target");
        }
        CommandPayload.BankFirePayload all = bankFire(TacticalBankButtons.FIRE_ALL_BEARING);
        assertEquals(BankSelector.ALL_BEARING, all.selector());
        assertEquals(AimMode.DESIGNATION_OR_BORESIGHT, all.aim(), "at the lock, or ahead without one (ADR-0090)");
        CommandPayload.BankFirePayload phasers = bankFire(TacticalBankButtons.PHASERS);
        assertEquals(new BankSelector.Family(BankFamily.PHASER), phasers.selector());
        assertEquals(AimMode.DESIGNATION_OR_BORESIGHT, phasers.aim());
        CommandPayload.BankFirePayload salvo = bankFire(TacticalBankButtons.TORPEDO_SALVO);
        assertEquals(new BankSelector.Family(BankFamily.LAUNCHER), salvo.selector());
        assertEquals(AimMode.DESIGNATION, salvo.aim());
    }

    @Test
    @DisplayName("the point-defense keys set every mount's mode through the whole-ship command")
    void pointDefenseKeys() {
        TacticalFirePresets.Submit auto =
                TacticalBankButtons.pressFor(TacticalBankButtons.POINT_DEFENSE_AUTO_ALL, SHIP).orElseThrow();
        assertEquals(StationCommandKinds.POINT_DEFENSE_SET_MODE_ALL, auto.kind());
        assertEquals(new CommandTarget.OnShip(SHIP), auto.target());
        assertEquals(new CommandPayload.PointDefenseModeRequestPayload(PointDefenseMode.AUTO), auto.payload());
        assertEquals(new CommandPayload.PointDefenseModeRequestPayload(PointDefenseMode.OFF),
                TacticalBankButtons.pressFor(TacticalBankButtons.POINT_DEFENSE_OFF_ALL, SHIP).orElseThrow().payload());
    }

    @Test
    @DisplayName("no older Tactical key is read as a bank key, and nothing below the lowest bank key is one")
    void olderKeysAreNotBankKeys() {
        List<Integer> older = new ArrayList<>(everyTacticalId());
        older.removeAll(bankIds());
        older.removeAll(tractorIds());
        for (int id : older) {
            assertEquals(Optional.empty(), TacticalBankButtons.pressFor(id, SHIP), id + " is an older key");
        }
        for (int id = Byte.MIN_VALUE; id < TacticalBankButtons.LOWEST; id++) {
            assertEquals(Optional.empty(), TacticalBankButtons.pressFor(id, SHIP), id + " is no bank key");
        }
        for (int id = Byte.MIN_VALUE; id < TacticalTractorButtons.LOWEST; id++) {
            assertEquals(Optional.empty(), TacticalTractorButtons.keyOf(id), id + " is no key");
        }
        assertEquals(Optional.empty(), TacticalBankButtons.pressFor(0, SHIP));
    }

    @Test
    @DisplayName("no Tactical key is one of the viewer's keys, which every console reads first")
    void noTacticalKeyIsAViewerKey() {
        for (int id : everyTacticalId()) {
            assertEquals(Optional.empty(), ViewerButtons.requestOf(id), id + " would be read as a viewer key");
        }
        // The tractor keys' second block (ADR-0081) took -121..-128, the last ids a button byte carries.
        assertEquals(Byte.MIN_VALUE, TacticalTractorButtons.LOWEST);
    }

    @Test
    @DisplayName("the tractor keys are pinned: T1 hold -109 to stronger -114, T2 -115 to -120; then T1 tow -121 to"
            + " longer -124, T2 -125 to -128")
    void tractorIdsArePinned() {
        assertEquals(TacticalBankButtons.LOWEST - 1, TacticalTractorButtons.FIRST, "right below the bank keys");
        assertEquals(-109, TacticalTractorButtons.id(1, TacticalTractorButtons.Key.HOLD));
        assertEquals(-110, TacticalTractorButtons.id(1, TacticalTractorButtons.Key.PULL));
        assertEquals(-111, TacticalTractorButtons.id(1, TacticalTractorButtons.Key.PUSH));
        assertEquals(-112, TacticalTractorButtons.id(1, TacticalTractorButtons.Key.RELEASE));
        assertEquals(-113, TacticalTractorButtons.id(1, TacticalTractorButtons.Key.WEAKER));
        assertEquals(-114, TacticalTractorButtons.id(1, TacticalTractorButtons.Key.STRONGER));
        assertEquals(-115, TacticalTractorButtons.id(2, TacticalTractorButtons.Key.HOLD));
        assertEquals(-120, TacticalTractorButtons.id(2, TacticalTractorButtons.Key.STRONGER));
        // ADR-0081's second block, below the first so none of the first block's ids moved.
        assertEquals(-121, TacticalTractorButtons.id(1, TacticalTractorButtons.Key.TOW));
        assertEquals(-122, TacticalTractorButtons.id(1, TacticalTractorButtons.Key.DOCK));
        assertEquals(-123, TacticalTractorButtons.id(1, TacticalTractorButtons.Key.SHORTER));
        assertEquals(-124, TacticalTractorButtons.id(1, TacticalTractorButtons.Key.LONGER));
        assertEquals(-125, TacticalTractorButtons.id(2, TacticalTractorButtons.Key.TOW));
        assertEquals(-126, TacticalTractorButtons.id(2, TacticalTractorButtons.Key.DOCK));
        assertEquals(-127, TacticalTractorButtons.id(2, TacticalTractorButtons.Key.SHORTER));
        assertEquals(-128, TacticalTractorButtons.id(2, TacticalTractorButtons.Key.LONGER));
        assertEquals(-128, TacticalTractorButtons.LOWEST);
        assertEquals(20, tractorIds().size());
        assertEquals(20, new java.util.HashSet<>(tractorIds()).size(), "no two keys share an id");
        for (int id : tractorIds()) {
            TacticalTractorButtons.Pressed pressed = TacticalTractorButtons.keyOf(id).orElseThrow();
            assertEquals(id, TacticalTractorButtons.id(pressed.slot(), pressed.key()), "an id reads back as itself");
            assertEquals(Optional.empty(), TacticalBankButtons.pressFor(id, SHIP), id + " is no bank key");
        }
        for (int id : bankIds()) {
            assertEquals(Optional.empty(), TacticalTractorButtons.keyOf(id), id + " is no tractor key");
        }
    }

    private static CommandPayload.BankFirePayload bankFire(int id) {
        TacticalFirePresets.Submit submit = TacticalBankButtons.pressFor(id, SHIP).orElseThrow();
        assertEquals(StationCommandKinds.WEAPON_REQUEST_BANK_FIRE, submit.kind());
        assertEquals(new CommandTarget.OnShip(SHIP), submit.target(), "a bank key names the seat's own ship only");
        return (CommandPayload.BankFirePayload) submit.payload();
    }
}
