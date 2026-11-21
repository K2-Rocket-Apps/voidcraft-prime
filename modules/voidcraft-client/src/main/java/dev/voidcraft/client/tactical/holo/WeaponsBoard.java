package dev.voidcraft.client.tactical.holo;

import dev.voidcraft.client.tactical.TacticalBanksView;
import dev.voidcraft.contract.tactical.BankReadiness;
import dev.voidcraft.contract.tactical.LauncherReadiness;
import dev.voidcraft.contract.tactical.PointDefenseMountReadiness;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.WeaponMountReadiness;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.FireMount;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The fire control board (ADR-0135 Amendment 3): the Banks page's own answers (ADR-0071), regrouped so that one
 * weapon family shows at a time.
 *
 * <p>Nothing here is decided again. A side key is that side's {@link TacticalBanksView.BankRow} of the chosen
 * family, with the row's own FIRE command; a mount row is the Banks page's own mount row; the counts on a card are the
 * readiness report's own. Choosing a family is local and sends nothing. What changes is only how much is on the
 * screen at once: six side keys reach all twenty-four bank ids, and the mount list shows one family.
 *
 * @param cards one per family the ship carries, in {@link WeaponFamily} order; a family with nothing reported has none
 * @param selected the family the centre and the mount list show
 * @param sides the chosen family's six side keys, in {@link BankSector} order; all empty for a family with no banks
 * @param mounts the chosen family's single mounts the report carried
 * @param omittedMounts mounts of any family the report did not carry
 */
public record WeaponsBoard(List<Card> cards, WeaponFamily selected, List<SideKey> sides, List<Mount> mounts,
        int omittedMounts) {

    /**
     * One family's card.
     *
     * @param family the family
     * @param ready how many of its mounts would fire now
     * @param total how many mounts of it the report counted
     */
    public record Card(WeaponFamily family, int ready, int total) {
    }

    /**
     * One side of the ship for the chosen family.
     *
     * @param sector the side
     * @param bank that side's bank of the family, empty when the hull has none there
     */
    public record SideKey(BankSector sector, Optional<TacticalBanksView.BankRow> bank) {
    }

    /**
     * One mount in the list.
     *
     * @param numbering which of the console's numberings it is in; null for a point-defense mount
     * @param slot its slot, 1 up
     * @param sector the side it faces; null when the report does not say
     * @param ready whether nothing blocks it
     * @param bearing whether its arc holds the seat's target
     * @param row the Banks page's own row for it, with its status words and FIRE command, when the page listed it
     * @param engaging for a point-defense mount, whether it is engaging now
     */
    public record Mount(FireMount numbering, int slot, BankSector sector, boolean ready, boolean bearing,
            Optional<TacticalBanksView.MountRow> row, boolean engaging) {
    }

    public WeaponsBoard {
        cards = List.copyOf(cards);
        Objects.requireNonNull(selected, "selected");
        sides = List.copyOf(sides);
        mounts = List.copyOf(mounts);
    }

    /**
     * @param family a family
     * @return its card, empty when the ship carries none of it
     */
    public Optional<Card> card(WeaponFamily family) {
        for (Card card : cards) {
            if (card.family() == family) {
                return Optional.of(card);
            }
        }
        return Optional.empty();
    }

    /**
     * Folds the board.
     *
     * @param report this seat's readiness report, empty before one has arrived
     * @param view the Banks page as its own presentation decided it, from the same report
     * @param wanted the family the operator chose; when the ship carries none of it, the first she does carry shows
     * @return the board
     */
    public static WeaponsBoard of(Optional<TacticalReadinessProjection> report, TacticalBanksView view,
            WeaponFamily wanted) {
        Objects.requireNonNull(report, "report");
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(wanted, "wanted");
        Map<WeaponFamily, int[]> counts = new EnumMap<>(WeaponFamily.class);
        if (report.isPresent()) {
            TacticalReadinessProjection found = report.get();
            for (BankReadiness bank : found.banks()) {
                int[] count = counts.computeIfAbsent(WeaponFamily.of(bank.bank().family()), key -> new int[2]);
                count[0] += bank.ready();
                count[1] += bank.mounts();
            }
            for (WeaponMountReadiness mount : found.weapons()) {
                WeaponFamily family = WeaponFamily.of(mount.kind());
                if (family.bank().isEmpty()) {
                    int[] count = counts.computeIfAbsent(family, key -> new int[2]);
                    count[0] += mount.blocking().isEmpty() ? 1 : 0;
                    count[1]++;
                }
            }
            if (!found.pointDefense().isEmpty() || found.omittedPointDefense() > 0) {
                int[] count = counts.computeIfAbsent(WeaponFamily.POINT_DEFENSE, key -> new int[2]);
                for (PointDefenseMountReadiness mount : found.pointDefense()) {
                    count[0] += mount.operational() ? 1 : 0;
                }
                count[1] += found.pointDefense().size() + found.omittedPointDefense();
            }
        }
        List<Card> cards = new ArrayList<>();
        for (WeaponFamily family : WeaponFamily.values()) {
            int[] count = counts.get(family);
            if (count != null && count[1] > 0) {
                cards.add(new Card(family, count[0], count[1]));
            }
        }
        WeaponFamily selected = wanted;
        if (!cards.isEmpty() && cards.stream().noneMatch(card -> card.family() == wanted)) {
            selected = cards.get(0).family();
        }
        List<SideKey> sides = new ArrayList<>();
        for (BankSector sector : BankSector.values()) {
            Optional<TacticalBanksView.BankRow> row = Optional.empty();
            if (selected.bank().isPresent()) {
                for (TacticalBanksView.BankRow bank : view.banks()) {
                    if (bank.bank().family() == selected.bank().get() && bank.bank().sector() == sector) {
                        row = Optional.of(bank);
                        break;
                    }
                }
            }
            sides.add(new SideKey(sector, row));
        }
        List<Mount> mounts = new ArrayList<>();
        int omitted = view.omittedMounts();
        if (report.isPresent()) {
            TacticalReadinessProjection found = report.get();
            if (selected == WeaponFamily.TUBES) {
                for (LauncherReadiness launcher : found.launchers()) {
                    mounts.add(new Mount(FireMount.LAUNCHER, launcher.slot(), launcher.sector(),
                            launcher.blocking().isEmpty(), launcher.bearing(),
                            rowOf(view, FireMount.LAUNCHER, launcher.slot()), false));
                }
            } else if (selected == WeaponFamily.POINT_DEFENSE) {
                for (PointDefenseMountReadiness mount : found.pointDefense()) {
                    mounts.add(new Mount(null, mount.slot(), null, mount.operational(), false, Optional.empty(),
                            mount.engaging()));
                }
            } else {
                for (WeaponMountReadiness mount : found.weapons()) {
                    if (WeaponFamily.of(mount.kind()) == selected) {
                        mounts.add(new Mount(FireMount.WEAPON, mount.slot(), mount.sector(),
                                mount.blocking().isEmpty(), mount.bearing(),
                                rowOf(view, FireMount.WEAPON, mount.slot()), false));
                    }
                }
            }
        }
        return new WeaponsBoard(cards, selected, sides, mounts, omitted);
    }

    private static Optional<TacticalBanksView.MountRow> rowOf(TacticalBanksView view, FireMount numbering, int slot) {
        for (TacticalBanksView.MountRow row : view.mounts()) {
            if (row.mount() == numbering && row.slot() == slot) {
                return Optional.of(row);
            }
        }
        return Optional.empty();
    }
}
