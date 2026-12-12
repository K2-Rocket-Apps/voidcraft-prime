package dev.voidcraft.client.tactical.holo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.tactical.TacticalBanksPresentation;
import dev.voidcraft.client.tactical.TacticalBanksView;
import dev.voidcraft.client.tactical.TargetStatus;
import dev.voidcraft.contract.tactical.BankHold;
import dev.voidcraft.contract.tactical.BankReadiness;
import dev.voidcraft.contract.tactical.LauncherReadiness;
import dev.voidcraft.contract.tactical.MagazineReadiness;
import dev.voidcraft.contract.tactical.PointDefenseMountReadiness;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.WeaponMountReadiness;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0135 Amendment 3: the fire control board is the Banks page's own answers, one family at a time. Nothing it
 * shows is decided again, and every one of the twenty-four banks stays reachable.
 */
class WeaponsBoardTest {

    private static BankReadiness bank(BankFamily family, BankSector sector, int mounts, int ready, int bearing) {
        return new BankReadiness(new WeaponBank(family, sector), mounts, ready, bearing, Math.min(ready, bearing),
                ComponentGrade.STANDARD, ready < mounts ? BankHold.COOLING : BankHold.NONE, 0, ready < mounts ? 3 : 0,
                family == BankFamily.LAUNCHER ? 4 : 0);
    }

    private static WeaponMountReadiness weapon(int slot, WeaponKind kind, BankSector sector, boolean bearing) {
        return new WeaponMountReadiness(slot, kind, Optional.empty(), 1000, 200, PowerFeed.FED,
                ThermalAlarmLevel.NOMINAL, 0, 0, ComponentGrade.STANDARD, sector, bearing);
    }

    private static LauncherReadiness tube(int slot, BankSector sector) {
        return new LauncherReadiness(slot, MunitionKind.TORPEDO, Optional.empty(), PowerFeed.FED,
                ThermalAlarmLevel.NOMINAL, 0, 0,
                Optional.of(new MagazineReadiness(MunitionKind.TORPEDO, 2, 4, 0, true)), ComponentGrade.STANDARD,
                sector, true);
    }

    private static TacticalReadinessProjection report() {
        return new TacticalReadinessProjection(
                List.of(weapon(1, WeaponKind.PHASER_ARRAY, BankSector.PORT, true),
                        weapon(2, WeaponKind.PHASER_ARRAY, BankSector.STARBOARD, false),
                        weapon(3, WeaponKind.BEAM, BankSector.BOW, false),
                        weapon(4, WeaponKind.NULLSTAR, BankSector.DORSAL, false),
                        weapon(5, WeaponKind.FLAK, BankSector.DORSAL, false)), 0,
                List.of(tube(1, BankSector.BOW)), 0,
                List.of(new PointDefenseMountReadiness(1, PointDefenseMode.AUTO, true, true, PowerFeed.FED,
                                ThermalAlarmLevel.NOMINAL, 0, ComponentGrade.LIGHT),
                        new PointDefenseMountReadiness(2, PointDefenseMode.AUTO, false, false, PowerFeed.UNFED,
                                ThermalAlarmLevel.NOMINAL, 0, ComponentGrade.LIGHT)), 0,
                true,
                List.of(bank(BankFamily.PHASER, BankSector.PORT, 4, 3, 4),
                        bank(BankFamily.PHASER, BankSector.STARBOARD, 4, 4, 0),
                        bank(BankFamily.BEAM, BankSector.BOW, 1, 1, 0),
                        bank(BankFamily.LAUNCHER, BankSector.BOW, 2, 2, 2)));
    }

    private static final TargetStatus DESIGNATED = TargetStatus.NO_PICTURE;

    private static WeaponsBoard board(WeaponFamily wanted) {
        Optional<TacticalReadinessProjection> report = Optional.of(report());
        TacticalBanksView view = TacticalBanksPresentation.viewOf(report, Optional.empty(), DESIGNATED);
        return WeaponsBoard.of(report, view, wanted);
    }

    @Test
    @DisplayName("a card for each family the report counted, in card order, with the report's own counts")
    void cards() {
        WeaponsBoard board = board(WeaponFamily.PHASERS);
        assertEquals(List.of(WeaponFamily.PHASERS, WeaponFamily.BEAMS, WeaponFamily.TUBES, WeaponFamily.FLAK,
                WeaponFamily.NULLSTAR, WeaponFamily.POINT_DEFENSE),
                board.cards().stream().map(WeaponsBoard.Card::family).toList());
        assertEquals(new WeaponsBoard.Card(WeaponFamily.PHASERS, 7, 8), board.card(WeaponFamily.PHASERS).get());
        assertEquals(new WeaponsBoard.Card(WeaponFamily.TUBES, 2, 2), board.card(WeaponFamily.TUBES).get());
        assertEquals(new WeaponsBoard.Card(WeaponFamily.NULLSTAR, 1, 1), board.card(WeaponFamily.NULLSTAR).get());
        assertEquals(new WeaponsBoard.Card(WeaponFamily.POINT_DEFENSE, 1, 2),
                board.card(WeaponFamily.POINT_DEFENSE).get(), "two mounts, one of them operational");
        assertFalse(board.card(WeaponFamily.SPINAL).isPresent(), "a family the hull lacks has no card");
    }

    @Test
    @DisplayName("the six side keys are the chosen family's banks, each the Banks page's own row")
    void sideKeys() {
        Optional<TacticalReadinessProjection> report = Optional.of(report());
        TacticalBanksView view = TacticalBanksPresentation.viewOf(report, Optional.empty(), DESIGNATED);
        WeaponsBoard board = WeaponsBoard.of(report, view, WeaponFamily.PHASERS);
        assertEquals(List.of(BankSector.values()), board.sides().stream().map(WeaponsBoard.SideKey::sector).toList());
        for (WeaponsBoard.SideKey side : board.sides()) {
            boolean expected = side.sector() == BankSector.PORT || side.sector() == BankSector.STARBOARD;
            assertEquals(expected, side.bank().isPresent(), side.sector().name());
            side.bank().ifPresent(row -> assertTrue(view.banks().stream().anyMatch(each -> each == row),
                    "the very row the Banks page would draw"));
        }
    }

    @Test
    @DisplayName("every bank the Banks page lists is on exactly one family's side key")
    void everyBankIsReachable() {
        Optional<TacticalReadinessProjection> report = Optional.of(report());
        TacticalBanksView view = TacticalBanksPresentation.viewOf(report, Optional.empty(), DESIGNATED);
        int reached = 0;
        for (WeaponFamily family : WeaponFamily.values()) {
            WeaponsBoard board = WeaponsBoard.of(report, view, family);
            if (board.selected() != family) {
                continue;
            }
            for (WeaponsBoard.SideKey side : board.sides()) {
                if (side.bank().isPresent()) {
                    assertSame(family.bank().orElseThrow(), side.bank().get().bank().family());
                    reached++;
                }
            }
        }
        assertEquals(view.banks().size(), reached);
        assertEquals(4, reached);
    }

    @Test
    @DisplayName("the mount list is the chosen family's mounts, joined to the Banks page's own rows by slot")
    void mounts() {
        WeaponsBoard phasers = board(WeaponFamily.PHASERS);
        assertEquals(List.of(1, 2), phasers.mounts().stream().map(WeaponsBoard.Mount::slot).toList());
        assertTrue(phasers.mounts().stream().allMatch(mount -> mount.numbering() == FireMount.WEAPON));
        assertTrue(phasers.mounts().get(0).bearing());
        assertTrue(phasers.mounts().get(0).row().isPresent());
        assertEquals(1, phasers.mounts().get(0).row().get().slot());
        WeaponsBoard tubes = board(WeaponFamily.TUBES);
        assertEquals(List.of(1), tubes.mounts().stream().map(WeaponsBoard.Mount::slot).toList());
        assertEquals(FireMount.LAUNCHER, tubes.mounts().get(0).numbering());
        WeaponsBoard nullstar = board(WeaponFamily.NULLSTAR);
        assertEquals(List.of(4), nullstar.mounts().stream().map(WeaponsBoard.Mount::slot).toList());
        assertTrue(nullstar.sides().stream().allMatch(side -> side.bank().isEmpty()),
                "a Nullstar belongs to no bank, so no side key fires it (ADR-0151)");
        WeaponsBoard defense = board(WeaponFamily.POINT_DEFENSE);
        assertEquals(2, defense.mounts().size());
        assertTrue(defense.mounts().get(0).engaging());
        assertFalse(defense.mounts().get(1).ready());
    }

    @Test
    @DisplayName("choosing a family the ship does not carry shows the first she does")
    void fallsBack() {
        assertEquals(WeaponFamily.PHASERS, board(WeaponFamily.SPINAL).selected());
    }

    @Test
    @DisplayName("before a report the board is empty, and keeps the family asked for")
    void noReport() {
        TacticalBanksView view = TacticalBanksPresentation.viewOf(Optional.empty(), Optional.empty(), DESIGNATED);
        WeaponsBoard board = WeaponsBoard.of(Optional.empty(), view, WeaponFamily.TUBES);
        assertTrue(board.cards().isEmpty());
        assertTrue(board.mounts().isEmpty());
        assertEquals(WeaponFamily.TUBES, board.selected());
        assertEquals(6, board.sides().size());
    }

    @Test
    @DisplayName("a mount block's family is read from its registry path, and nothing else is a weapon mount")
    void blocks() {
        assertEquals(Optional.of(WeaponFamily.PHASERS), WeaponFamily.ofBlock("phaser_array_capital"));
        assertEquals(Optional.of(WeaponFamily.BEAMS), WeaponFamily.ofBlock("beam_mount"));
        assertEquals(Optional.of(WeaponFamily.SPINAL), WeaponFamily.ofBlock("spinal_mount_capital"));
        assertEquals(Optional.of(WeaponFamily.TUBES), WeaponFamily.ofBlock("launcher_mount_light"));
        assertEquals(Optional.of(WeaponFamily.FLAK), WeaponFamily.ofBlock("flak_cannon"));
        assertEquals(Optional.of(WeaponFamily.NULLSTAR), WeaponFamily.ofBlock("nullstar_launcher_light"));
        assertEquals(Optional.of(WeaponFamily.POINT_DEFENSE), WeaponFamily.ofBlock("pointdefense_mount"));
        assertEquals(Optional.empty(), WeaponFamily.ofBlock("launcher_magazine"), "a magazine is not a mount");
        assertEquals(Optional.empty(), WeaponFamily.ofBlock("tractor_emitter"));
        assertEquals(Optional.empty(), WeaponFamily.ofBlock(null));
    }
}
