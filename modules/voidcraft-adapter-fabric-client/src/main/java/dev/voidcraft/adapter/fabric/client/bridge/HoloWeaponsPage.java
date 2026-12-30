package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.TacticalBankButtons;
import dev.voidcraft.client.tactical.TacticalBanksView;
import dev.voidcraft.client.tactical.holo.BoxMesh;
import dev.voidcraft.client.tactical.holo.HoloCam;
import dev.voidcraft.client.tactical.holo.HoloLayout;
import dev.voidcraft.client.tactical.holo.WeaponFamily;
import dev.voidcraft.client.tactical.holo.WeaponsBoard;
import dev.voidcraft.contract.tactical.BankReadiness;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.space.BlockFacing;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.network.chat.Component;

/**
 * The Weapons page (ADR-0135 Amendment 3): the fire control board.
 *
 * <ul>
 *   <li><b>Left:</b> a card for each weapon family the readiness report counted, with a turning hologram of the
 *       weapon and how many of its mounts would fire now. Choosing one is local.</li>
 *   <li><b>Middle:</b> the seat's own ship from above, bow up, cut from her own blocks, with every mount block of the
 *       chosen family lit where it sits and a compass round her on which the designated contact stands at its
 *       bearing from her bow. Round her are six keys, one a side: each is that side's bank of the chosen family and
 *       its FIRE key (ADR-0071), under the bank's own button id.</li>
 *   <li><b>Right:</b> the whole-ship keys, and the chosen family's single mounts, each with its own FIRE key.</li>
 * </ul>
 *
 * <p>Every answer is the Banks page's own ({@link WeaponsBoard}). A mount block is lit when its side's bank bears on
 * the target: which block is which slot is not something the report says, so no block is claimed to be a slot.
 */
final class HoloWeaponsPage {

    private static final Map<WeaponFamily, BoxMesh> MODELS = new EnumMap<>(WeaponFamily.class);

    static {
        MODELS.put(WeaponFamily.PHASERS, BoxMesh.ofBoxes(new double[][] {{0, -0.35, 0, 1, 0.3, 1},
            {0, 0, 0, 0.55, 0.45, 0.55}, {0, 0.05, 0.65, 0.2, 0.2, 1.1}, {0, 0.05, 1.2, 0.3, 0.3, 0.14}}));
        MODELS.put(WeaponFamily.BEAMS, BoxMesh.ofBoxes(new double[][] {{0, -0.35, 0, 1.1, 0.3, 1},
            {0, 0, -0.1, 0.7, 0.45, 0.6}, {0.18, 0.05, 0.6, 0.14, 0.14, 1.2}, {-0.18, 0.05, 0.6, 0.14, 0.14, 1.2}}));
        MODELS.put(WeaponFamily.SPINAL, BoxMesh.ofBoxes(new double[][] {{0, 0, 0, 0.22, 0.22, 2.4},
            {0, 0, -0.85, 0.6, 0.6, 0.6}, {0, 0, 0.2, 0.4, 0.4, 0.12}, {0, 0, 0.6, 0.4, 0.4, 0.12},
            {0, 0, 1.0, 0.4, 0.4, 0.12}}));
        MODELS.put(WeaponFamily.TUBES, BoxMesh.ofBoxes(new double[][] {{0, 0, 0, 0.32, 0.32, 1.6},
            {0, 0, 0.95, 0.2, 0.2, 0.3}, {0, 0.26, -0.65, 0.06, 0.3, 0.35}, {0, -0.26, -0.65, 0.06, 0.3, 0.35},
            {0.26, 0, -0.65, 0.3, 0.06, 0.35}, {-0.26, 0, -0.65, 0.3, 0.06, 0.35}}));
        MODELS.put(WeaponFamily.FLAK, BoxMesh.ofBoxes(new double[][] {{0, -0.4, 0, 1.1, 0.3, 1.1},
            {0, -0.05, -0.1, 0.7, 0.4, 0.6}, {0.2, 0, 0.5, 0.16, 0.16, 0.8}, {-0.2, 0, 0.5, 0.16, 0.16, 0.8},
            {0.2, 0.25, 0.5, 0.16, 0.16, 0.8}, {-0.2, 0.25, 0.5, 0.16, 0.16, 0.8}}));
        MODELS.put(WeaponFamily.NULLSTAR, BoxMesh.ofBoxes(new double[][] {{0, 0, 0, 0.8, 0.8, 0.8},
            {0, 0, 0, 1.5, 0.26, 0.26}, {0, 0, 0, 0.26, 1.5, 0.26}, {0, 0, 0, 0.26, 0.26, 1.5}}));
        MODELS.put(WeaponFamily.POINT_DEFENSE, BoxMesh.ofBoxes(new double[][] {{0, -0.3, 0, 0.9, 0.3, 0.9},
            {0, 0.05, 0, 0.5, 0.4, 0.5}, {0.1, 0.12, 0.5, 0.08, 0.08, 0.7}, {-0.1, 0.12, 0.5, 0.08, 0.08, 0.7}}));
    }

    private static final double[] V = new double[3];
    private static long nullstarArmedAt = Long.MIN_VALUE / 2;
    /** The first mount the list shows, moved by the wheel. */
    private static int mountOffset;

    /** The console opened: no key stays armed from before, and the list starts at its top. */
    static void reset() {
        nullstarArmedAt = Long.MIN_VALUE / 2;
        mountOffset = 0;
    }

    /** The wheel over the board pages the mount list. */
    static void scroll(double delta) {
        mountOffset = Math.max(0, mountOffset + (delta > 0 ? -1 : 1));
    }

    private HoloWeaponsPage() {
    }

    static void render(TacticalHoloScreen screen, TacticalHoloFrame f) {
        HoloLayout.Box body = f.layout.body();
        int cardsWidth = Math.max(112, f.layout.column() - 16);
        int rightWidth = Math.max(186, body.w() * 3 / 10);
        HoloLayout.Box cards = new HoloLayout.Box(body.x(), body.y(), cardsWidth, body.h());
        HoloLayout.Box right = new HoloLayout.Box(body.right() - rightWidth, body.y(), rightWidth, body.h());
        HoloLayout.Box plan = new HoloLayout.Box(cards.right() + HoloLayout.GAP, body.y(),
                right.x() - cards.right() - 2 * HoloLayout.GAP, body.h());
        cards(f, cards);
        plan(screen, f, plan);
        int keysHeight = 170;
        wholeShip(screen, f, new HoloLayout.Box(right.x(), right.y(), right.w(), keysHeight));
        mounts(f, new HoloLayout.Box(right.x(), right.y() + keysHeight + HoloLayout.GAP, right.w(),
                right.h() - keysHeight - HoloLayout.GAP));
    }

    private static void cards(TacticalHoloFrame f, HoloLayout.Box box) {
        HoloPen pen = f.pen;
        pen.panel(box.x(), box.y(), box.w(), box.h(), null, HoloPen.AMBER);
        WeaponsBoard board = f.board;
        if (board.cards().isEmpty()) {
            pen.fitted(Component.translatable(f.readiness.isPresent() ? "voidcraft.tactical.holo.weapons.none"
                    : "voidcraft.tactical.holo.weapons.no_report"), box.x() + 8, box.y() + 10, box.w() - 16,
                    HoloPen.DIM, HoloPen.LEFT);
            return;
        }
        int each = Math.min(44, (box.h() - 6) / board.cards().size());
        int y = box.y() + 3;
        boolean still = f.config.motionReduced();
        for (WeaponsBoard.Card card : board.cards()) {
            HoloLayout.Box slot = new HoloLayout.Box(box.x() + 3, y, box.w() - 6, each - 3);
            boolean chosen = card.family() == board.selected();
            boolean hot = f.over(slot);
            int rgb = chosen ? HoloPen.AMBER : HoloPen.CYAN;
            pen.additive();
            if (chosen || hot) {
                pen.rect(slot.x(), slot.y(), slot.right(), slot.bottom(), rgb, chosen ? 0.16 : 0.1);
            }
            double[] frame = {slot.x(), slot.y(), slot.right(), slot.y(), slot.right(), slot.bottom(), slot.x(),
                slot.bottom()};
            pen.outline(frame, 4, rgb, chosen ? 1.0 : hot ? 0.8 : 0.3, 0.6);
            int side = Math.min(36, slot.h() - 2);
            pen.clip(slot.x() + 1, slot.y() + 1, side, side);
            HoloCam cam = HoloCam.orbit(slot.x() + 1, slot.y() + 1, side, side,
                    (still ? 0.7 : f.nowMs / 1000.0 * 0.7) + card.family().ordinal(), 0.42,
                    card.family() == WeaponFamily.SPINAL ? 6.0 : 4.4, 0, 0, 0.2, 0.7);
            pen.additive();
            pen.bloom(slot.x() + 1 + side / 2.0, slot.y() + 1 + side * 0.6, side * 0.5, rgb, 0.16);
            HoloSolids.mesh(pen, cam, MODELS.get(card.family()), 0, 0, 0, 1.0, HoloSolids.IDENTITY, rgb,
                    HoloSolids.Look.holo(0.22, 1.0, 0.6));
            pen.unclip();
            int textX = slot.x() + side + 5;
            pen.fitted(Component.translatable(card.family().nameKey()), textX, slot.y() + 4, slot.right() - textX - 2,
                    chosen ? HoloPen.AMBER : HoloPen.TEXT, HoloPen.LEFT);
            if (slot.h() >= 30) {
                pen.fitted(Component.translatable("voidcraft.tactical.holo.weapons.ready", card.ready(),
                        card.total()), textX, slot.y() + 15, slot.right() - textX - 2,
                        card.ready() == card.total() ? HoloPen.GREEN : card.ready() > 0 ? HoloPen.AMBER : HoloPen.DIM,
                        HoloPen.LEFT);
                pen.bar(textX, slot.y() + 26, slot.right() - textX - 4, 3,
                        card.total() == 0 ? 0 : card.ready() / (double) card.total(), rgb, 9);
            }
            WeaponFamily picked = card.family();
            f.keys.add(new TacticalHoloFrame.Key(slot, () -> TacticalHoloScreen.family(picked),
                    Component.translatable(card.family().noteKey())));
            y += each;
        }
    }

    /**
     * The ship from above, bow up and port on the left, cut from her own blocks.
     *
     * @param cx the middle of where she is drawn
     * @param cy the middle
     * @param size how long her longer side is drawn, units
     * @param big drawn with a faint fill, as the board's blueprint; small is an outline only
     */
    static void footprint(TacticalHoloFrame f, double cx, double cy, double size, double strength, boolean big) {
        HoloPen pen = f.pen;
        pen.additive();
        if (f.own.isEmpty()) {
            pen.line(cx, cy - size * 0.45, cx + size * 0.2, cy + size * 0.4, HoloPen.CYAN, strength);
            pen.line(cx + size * 0.2, cy + size * 0.4, cx - size * 0.2, cy + size * 0.4, HoloPen.CYAN, strength);
            pen.line(cx - size * 0.2, cy + size * 0.4, cx, cy - size * 0.45, HoloPen.CYAN, strength);
            return;
        }
        OwnShipHull.Model model = f.own.get();
        int nx = model.deckX();
        int nz = model.deckZ();
        boolean[] deck = model.deck();
        double cell = size / Math.max(nx, nz);
        for (int x = 0; x < nx; x++) {
            for (int z = 0; z < nz; z++) {
                if (!deck[x * nz + z]) {
                    continue;
                }
                // Bow (+Z) is up the screen and port (+X) is on the left.
                double left = cx - (x + 1 - nx / 2.0) * cell;
                double top = cy - (z + 1 - nz / 2.0) * cell;
                if (big) {
                    pen.rect(left, top, left + cell, top + cell, HoloPen.CYAN, 0.07 * strength);
                }
                if (x == nx - 1 || !deck[(x + 1) * nz + z]) {
                    pen.hair(left, top, left, top + cell, HoloPen.CYAN, 0.85 * strength);
                }
                if (x == 0 || !deck[(x - 1) * nz + z]) {
                    pen.hair(left + cell, top, left + cell, top + cell, HoloPen.CYAN, 0.85 * strength);
                }
                if (z == nz - 1 || !deck[x * nz + z + 1]) {
                    pen.hair(left, top, left + cell, top, HoloPen.CYAN, 0.85 * strength);
                }
                if (z == 0 || !deck[x * nz + z - 1]) {
                    pen.hair(left, top + cell, left + cell, top + cell, HoloPen.CYAN, 0.85 * strength);
                }
            }
        }
    }

    /** @return the side of the ship a block facing that way fires from, as ADR-0071 names the sides */
    static BankSector sectorOf(BlockFacing facing) {
        return switch (facing) {
            case SOUTH -> BankSector.BOW;
            case NORTH -> BankSector.AFT;
            case EAST -> BankSector.PORT;
            case WEST -> BankSector.STARBOARD;
            case UP -> BankSector.DORSAL;
            case DOWN -> BankSector.VENTRAL;
        };
    }

    private static void plan(TacticalHoloScreen screen, TacticalHoloFrame f, HoloLayout.Box box) {
        HoloPen pen = f.pen;
        WeaponsBoard board = f.board;
        WeaponFamily chosen = board.selected();
        pen.panel(box.x(), box.y(), box.w(), box.h(), null, HoloPen.CYAN);
        double cx = box.x() + box.w() / 2.0;
        double cy = box.y() + box.h() / 2.0;
        // Room each side for a side key wide enough to say NOT BEARING whole.
        // As large as the board allows: the port and starboard keys may stand over the ring's sides, as in the mock.
        double radius = Math.max(40, Math.min(box.w() / 2.0 - 46, box.h() / 2.0 - 44));
        pen.clip(box.x() + 1, box.y() + 1, box.w() - 2, box.h() - 2);
        pen.additive();
        for (int x = box.x() + 10; x < box.right(); x += 10) {
            pen.hair(x, box.y(), x, box.bottom(), HoloPen.CYAN, (x - box.x()) % 50 == 0 ? 0.08 : 0.035);
        }
        for (int y = box.y() + 10; y < box.bottom(); y += 10) {
            pen.hair(box.x(), y, box.right(), y, HoloPen.CYAN, (y - box.y()) % 50 == 0 ? 0.08 : 0.035);
        }
        // The compass: bearings from her bow, clockwise, as a helmsman reads them.
        pen.ring(cx, cy, radius, HoloPen.CYAN, 0.4, 0.7);
        for (int degrees = 0; degrees < 360; degrees += 10) {
            double angle = Math.toRadians(degrees);
            double length = degrees % 30 == 0 ? 5 : 2.5;
            pen.hair(cx + Math.sin(angle) * radius, cy - Math.cos(angle) * radius,
                    cx + Math.sin(angle) * (radius - length), cy - Math.cos(angle) * (radius - length), HoloPen.CYAN,
                    0.6);
            if (degrees % 30 == 0 && degrees % 90 != 0 && radius > 70) {
                pen.caption(Component.translatable("voidcraft.tactical.holo.bearing",
                        String.format(Locale.ROOT, "%03d", degrees)), cx + Math.sin(angle) * (radius + 11),
                        cy - Math.cos(angle) * (radius + 11) - 3, HoloPen.DIM, HoloPen.CENTRE);
            }
        }
        // An arc on the compass over every side whose bank of this family bears on the target now, by the report.
        if (chosen.bank().isPresent() && f.readiness.isPresent() && f.designated != null) {
            for (BankReadiness bank : f.readiness.get().banks()) {
                if (bank.bank().family() != chosen.bank().get() || bank.bearing() <= 0) {
                    continue;
                }
                double middle = switch (bank.bank().sector()) {
                    case BOW -> 0.0;
                    case STARBOARD -> 90.0;
                    case AFT -> 180.0;
                    case PORT -> 270.0;
                    default -> Double.NaN;
                };
                if (Double.isNaN(middle)) {
                    continue;
                }
                // Compass degrees clockwise from the bow to the pen's angles, clockwise from the right.
                double from = Math.toRadians(middle - 45 - 90);
                double to = Math.toRadians(middle + 45 - 90);
                double pulse = f.config.flashReduced() ? 0.0 : 0.12 * Math.sin(f.nowMs / 200.0);
                pen.arc(cx, cy, radius + 3, from, to, HoloPen.AMBER, 0.75 + pulse, 2.4);
            }
        }
        double size = radius * 1.5;
        footprint(f, cx, cy, size, 1.0, true);
        // The designated contact, at its bearing from the bow.
        double markX = Double.NaN;
        double markY = 0;
        Component targetLine = null;
        int targetRgb = HoloPen.DIM;
        if (f.designated != null && f.designated.positioned()) {
            double[] at = new double[3];
            HoloBattlespace.place(f, f.designated, at);
            HoloSolids.applyInverse(f.ownRotation, at[0], at[1], at[2], V);
            double level = Math.hypot(V[0], V[2]);
            if (level > 1.0e-6) {
                markX = cx - V[0] / level * radius;
                markY = cy - V[2] / level * radius;
                int rgb = f.relationRgb(f.designated.relation().orElse(null));
                pen.additive();
                pen.dashed(cx, cy, markX, markY, HoloPen.VIOLET, 0.55, 5, f.config.motionReduced() ? 0
                        : f.nowMs / 35.0);
                // Only its number beside the mark; where it is goes in the corner, where nothing else stands.
                pen.text(f.designatedLabel(), markX + (markX < cx ? 9 : -9), markY - 13,
                        rgb, markX < cx ? HoloPen.LEFT : HoloPen.RIGHT);
                long elevation = Math.round(Math.toDegrees(Math.atan2(V[1], level)));
                long bearing = Math.round((Math.toDegrees(Math.atan2(-V[0], V[2])) % 360 + 360) % 360) % 360;
                Component where = Component.empty().append(f.designatedLabel()).append("  ")
                        .append(TacticalHoloFrame.range(f.rangeOf(f.designated))).append("  ")
                        .append(Component.translatable("voidcraft.tactical.holo.bearing",
                                String.format(Locale.ROOT, "%03d", bearing))).append("  ")
                        .append(Component.translatable(elevation > 1 ? "voidcraft.tactical.holo.above"
                                : elevation < -1 ? "voidcraft.tactical.holo.below" : "voidcraft.tactical.holo.level",
                                Math.abs(elevation)));
                targetLine = where;
                targetRgb = rgb;
            }
        }
        mountBlocks(screen, f, cx, cy, size, markX, markY);
        pen.unclip();
        // Six keys round her, one a side: that side's bank of the chosen family, and its FIRE key.
        if (chosen.bank().isPresent()) {
            int wide = Math.min(96, box.w() / 3 - 6);
            int narrow = Math.max(70, Math.min(96, (int) (box.w() / 2.0 - radius) + 26));
            HoloLayout.Box[] slots = {
                new HoloLayout.Box((int) cx - wide / 2, box.y() + 5, wide, 22),
                new HoloLayout.Box((int) cx - wide / 2, box.bottom() - 40, wide, 22),
                new HoloLayout.Box(box.x() + 5, (int) cy - 11, narrow, 22),
                new HoloLayout.Box(box.right() - 5 - narrow, (int) cy - 11, narrow, 22),
                new HoloLayout.Box(box.x() + 5, box.y() + 5, Math.max(40, (int) (cx - wide / 2.0 - box.x()) - 9), 22),
                new HoloLayout.Box((int) cx + wide / 2 + 4, box.y() + 5,
                        Math.max(40, (int) (box.right() - cx - wide / 2.0) - 9), 22)};
            if (!Double.isNaN(markX)) {
                // The target stays on its true bearing; a beam key it would land on steps above or below it.
                for (int index = 2; index <= 3; index++) {
                    slots[index] = clearOf(slots[index], index, markX, markY, box);
                }
            } else {
                MOVED[2] = false;
                MOVED[3] = false;
            }
            for (WeaponsBoard.SideKey side : board.sides()) {
                sideKey(f, slots[side.sector().ordinal()], side);
            }
        } else {
            pen.fitted(Component.translatable(chosen.noteKey()), cx, box.y() + 9, box.w() - 16,
                    chosen == WeaponFamily.NULLSTAR ? HoloPen.VIOLET : HoloPen.AMBER, HoloPen.CENTRE);
        }
        if (!Double.isNaN(markX)) {
            pen.additive();
            HoloReticle.draw(pen, markX, markY, 7, f.lock, f.lockProgress, f.motion, f.nowMs, true, f.config);
        }
        // The foot of the board: where the target is, or, with none, what the chosen family is.
        if (targetLine != null) {
            pen.fitted(targetLine, box.x() + 7, box.bottom() - 12, box.w() - 14, targetRgb, HoloPen.LEFT);
        } else {
            pen.captionFitted(Component.translatable(chosen.noteKey()), box.x() + 7, box.bottom() - 12, box.w() - 14,
                    HoloPen.DIM, HoloPen.LEFT);
        }
    }

    private static void sideKey(TacticalHoloFrame f, HoloLayout.Box box, WeaponsBoard.SideKey side) {
        HoloPen pen = f.pen;
        Optional<TacticalBanksView.BankRow> bank = side.bank();
        boolean live = bank.isPresent() && bank.get().fire().enabled();
        boolean hot = bank.isPresent() && f.over(box);
        int rgb = live ? HoloPen.AMBER : bank.isPresent() ? HoloPen.CYAN : HoloPen.DIM;
        double c = 4;
        double[] shape = {box.x() + c, box.y(), box.right(), box.y(), box.right(), box.bottom() - c,
            box.right() - c, box.bottom(), box.x(), box.bottom(), box.x(), box.y() + c};
        pen.normal();
        pen.polygon(shape, 6, HoloPen.GLASS, 0.88);
        pen.additive();
        if (live) {
            double pulse = f.config.flashReduced() ? 0.0 : 0.08 * Math.sin(f.nowMs / 160.0);
            pen.polygon(shape, 6, HoloPen.AMBER, (hot ? 0.42 : 0.24) + pulse);
        } else if (hot) {
            pen.polygon(shape, 6, HoloPen.CYAN, 0.16);
        }
        pen.outline(shape, 6, rgb, bank.isPresent() ? (live ? 1.0 : 0.55) : 0.22, live ? 1.0 : 0.6);
        Component name = Component.translatable("voidcraft.tactical.holo.side."
                + side.sector().name().toLowerCase(Locale.ROOT));
        pen.keyFitted(name, box.x() + box.w() / 2.0, box.y() + 2, box.w() - 4,
                bank.isPresent() ? (live ? HoloPen.WHITE : HoloPen.TEXT) : HoloPen.DIM, HoloPen.CENTRE);
        Component state = bank.map(row -> live
                ? (Component) Component.translatable("voidcraft.tactical.holo.side.fire", f.words(row.ready()))
                : f.words(row.status()))
                .orElse(Component.translatable("voidcraft.tactical.holo.side.none"));
        pen.fitted(state, box.x() + box.w() / 2.0, box.y() + 3 + pen.keyHeight(), box.w() - 4,
                live ? HoloPen.AMBER : bank.map(row -> f.rgbOf(row.status())).orElse(HoloPen.DIM), HoloPen.CENTRE);
        bank.ifPresent(row -> f.keys.add(new TacticalHoloFrame.Key(box,
                live ? () -> f.send.accept(TacticalBankButtons.bank(row.bank())) : null,
                TacticalConsolePanel.componentOf(row.fire().tooltip()))));
    }

    /** Per beam key: whether it stood aside last frame, and to which side, so it does not flicker at the beam. */
    private static final boolean[] MOVED = new boolean[6];
    private static final boolean[] BELOW = new boolean[6];

    /**
     * @return a beam key's slot, moved above or below the target's mark when the mark would land on its words, kept
     *     between the board's top row of keys and its aft key
     */
    private static HoloLayout.Box clearOf(HoloLayout.Box slot, int index, double markX, double markY,
            HoloLayout.Box board) {
        double margin = 14;
        boolean over = markX > slot.x() - margin && markX < slot.right() + margin && markY > slot.y() - margin
                && markY < slot.bottom() + margin;
        if (!over) {
            MOVED[index] = false;
            return slot;
        }
        int top = board.y() + 31;
        int bottom = board.bottom() - 40;
        int below = (int) Math.round(markY + 16);
        int above = (int) Math.round(markY - 16 - slot.h());
        boolean wantBelow = MOVED[index] ? BELOW[index] : markY <= slot.y() + slot.h() / 2.0;
        if (wantBelow && below > bottom) {
            wantBelow = false;
        } else if (!wantBelow && above < top) {
            wantBelow = true;
        }
        MOVED[index] = true;
        BELOW[index] = wantBelow;
        int y = Math.max(top, Math.min(bottom, wantBelow ? below : above));
        return new HoloLayout.Box(slot.x(), y, slot.w(), slot.h());
    }

    /** Her own mount blocks on the blueprint: the chosen family's lit, the rest as dim points. */
    private static void mountBlocks(TacticalHoloScreen screen, TacticalHoloFrame f, double cx, double cy,
            double size, double markX, double markY) {
        if (f.own.isEmpty()) {
            return;
        }
        HoloPen pen = f.pen;
        OwnShipHull.Model model = f.own.get();
        WeaponFamily chosen = f.board.selected();
        double perUnit = size / (2.0 * Math.max(model.halfX(), model.halfZ()));
        long sinceFired = f.nowMs - screen.tank.firedAt;
        // A block is named by its slot only where nothing else could be meant: the one block of the family facing
        // a side, and the one mount the report puts on that side. Otherwise it is lit, but not named.
        Map<BankSector, Integer> blocks = new EnumMap<>(BankSector.class);
        Map<BankSector, Integer> rows = new EnumMap<>(BankSector.class);
        Map<BankSector, WeaponsBoard.Mount> rowOf = new EnumMap<>(BankSector.class);
        for (OwnShipHull.Mount mount : model.mounts()) {
            if (mount.family() == chosen) {
                blocks.merge(sectorOf(mount.facing()), 1, Integer::sum);
            }
        }
        for (WeaponsBoard.Mount mount : f.board.mounts()) {
            if (mount.sector() != null) {
                rows.merge(mount.sector(), 1, Integer::sum);
                rowOf.put(mount.sector(), mount);
            }
        }
        pen.additive();
        for (OwnShipHull.Mount mount : model.mounts()) {
            double x = cx - mount.x() * perUnit;
            double y = cy - mount.z() * perUnit;
            if (mount.family() != chosen) {
                pen.rect(x - 0.8, y - 0.8, x + 0.8, y + 0.8, HoloPen.CYAN, 0.3);
                continue;
            }
            // Lit amber when this side's bank of the family bears on the target, by the report's own count.
            boolean bears = false;
            if (chosen.bank().isPresent() && f.readiness.isPresent() && f.designated != null) {
                BankSector sector = sectorOf(mount.facing());
                for (BankReadiness bank : f.readiness.get().banks()) {
                    if (bank.bank().family() == chosen.bank().get() && bank.bank().sector() == sector) {
                        bears = bank.bearing() > 0;
                    }
                }
            }
            int rgb = chosen == WeaponFamily.NULLSTAR ? HoloPen.VIOLET : bears ? HoloPen.AMBER : HoloPen.INK;
            pen.bloom(x, y, 6, rgb, 0.45);
            pen.ring(x, y, 3, rgb, 1.0, 0.8);
            // Its side's bank's charge, as an arc round it: the report counts ready mounts per bank, not per block.
            double charge = bankCharge(f, chosen, sectorOf(mount.facing()));
            if (charge >= 0.0) {
                pen.ring(x, y, 5.5, HoloPen.DIM, 0.25, 0.5);
                pen.arc(x, y, 5.5, -Math.PI / 2, -Math.PI / 2 + 2 * Math.PI * charge, rgb, 0.9, 0.9);
            }
            double dx = -mount.facing().stepX();
            double dy = -mount.facing().stepZ();
            if (bears && !Double.isNaN(markX)) {
                double length = Math.hypot(markX - x, markY - y);
                if (length > 1) {
                    dx = (markX - x) / length;
                    dy = (markY - y) / length;
                }
            }
            if (dx != 0 || dy != 0) {
                pen.line(x, y, x + dx * 7, y + dy * 7, rgb, 1.0, 1.1);
            }
            BankSector side = sectorOf(mount.facing());
            if (blocks.getOrDefault(side, 0) == 1 && rows.getOrDefault(side, 0) == 1) {
                // At a key's size: the name a player matches to the mount list and the keys.
                pen.keyFitted(slotLabel(rowOf.get(side)), x + (dx > 0 ? -9 : 9), y - 4 - pen.keyHeight(), 60,
                        rgb, dx > 0 ? HoloPen.RIGHT : HoloPen.LEFT);
            }
            if (bears && sinceFired >= 0 && sinceFired < 450 && !Double.isNaN(markX) && !f.config.motionReduced()) {
                // The fire result says the shot left: drawn from the mounts of the bank that bears.
                double k = 1 - sinceFired / 450.0;
                pen.line(x, y, markX, markY, HoloPen.AMBER, k, 1.6);
                pen.line(x, y, markX, markY, HoloPen.WHITE, k * 0.8, 0.6);
                pen.bloom(x, y, 14 * k + 3, HoloPen.WHITE, 0.9 * k);
            }
        }
    }

    /** @return the share of a side's bank of a family that is ready, or negative with no such bank reported */
    private static double bankCharge(TacticalHoloFrame f, WeaponFamily family, BankSector sector) {
        if (family.bank().isEmpty() || f.readiness.isEmpty()) {
            return -1.0;
        }
        for (BankReadiness bank : f.readiness.get().banks()) {
            if (bank.bank().family() == family.bank().get() && bank.bank().sector() == sector && bank.mounts() > 0) {
                return bank.ready() / (double) bank.mounts();
            }
        }
        return -1.0;
    }

    /** @return the mode the report gives every point-defense mount, or empty with none or with mixed modes */
    private static Optional<PointDefenseMode> pointDefenseMode(TacticalHoloFrame f) {
        if (f.readiness.isEmpty() || f.readiness.get().pointDefense().isEmpty()) {
            return Optional.empty();
        }
        PointDefenseMode first = f.readiness.get().pointDefense().get(0).mode();
        for (var mount : f.readiness.get().pointDefense()) {
            if (mount.mode() != first) {
                return Optional.empty();
            }
        }
        return Optional.of(first);
    }

    /** @return a mount's short name: W and its slot for a weapon, L for a launcher tube, PD for point defense */
    private static Component slotLabel(WeaponsBoard.Mount mount) {
        if (mount == null) {
            return Component.empty();
        }
        String key = mount.numbering() == null ? "voidcraft.tactical.holo.mount.short.pd"
                : mount.numbering() == FireMount.LAUNCHER ? "voidcraft.tactical.holo.mount.short.launcher"
                : "voidcraft.tactical.holo.mount.short.weapon";
        return Component.translatable(key, mount.slot());
    }

    private static void wholeShip(TacticalHoloScreen screen, TacticalHoloFrame f, HoloLayout.Box box) {
        HoloPen pen = f.pen;
        pen.panel(box.x(), box.y(), box.w(), box.h(), Component.translatable("voidcraft.tactical.holo.whole_ship"),
                HoloPen.AMBER);
        TacticalBanksView banks = f.banks;
        int keyWidth = (box.w() - 15) / 2;
        int x0 = box.x() + 6;
        int x1 = x0 + keyWidth + 3;
        int y = box.y() + 17;
        f.command(new HoloLayout.Box(x0, y, keyWidth, 18),
                Component.translatable("voidcraft.tactical.holo.key.fire_all"), HoloPen.AMBER,
                banks.fireAllBearing().enabled(), false, TacticalBankButtons.FIRE_ALL_BEARING,
                TacticalConsolePanel.componentOf(banks.fireAllBearing().tooltip()));
        f.command(new HoloLayout.Box(x1, y, keyWidth, 18),
                Component.translatable("voidcraft.tactical.holo.key.salvo"), HoloPen.AMBER,
                banks.torpedoSalvo().enabled(), false, TacticalBankButtons.TORPEDO_SALVO,
                TacticalConsolePanel.componentOf(banks.torpedoSalvo().tooltip()));
        y += 20;
        f.command(new HoloLayout.Box(x0, y, keyWidth, 18),
                Component.translatable("voidcraft.tactical.holo.key.barrage"), HoloPen.AMBER,
                banks.barrage().enabled(), false, BridgeStationBlockEntity.BUTTON_TACTICAL_FLAK_BARRAGE,
                TacticalConsolePanel.componentOf(banks.barrage().tooltip()));
        // The Nullstar asks twice: the first press arms the key for three seconds, the second launches.
        boolean carried = f.board.card(WeaponFamily.NULLSTAR).isPresent();
        boolean armed = f.nowMs - nullstarArmedAt < 3_000;
        f.key(new HoloLayout.Box(x1, y, keyWidth, 18), Component.translatable(armed
                        ? "voidcraft.tactical.holo.key.nullstar_confirm" : "voidcraft.tactical.holo.key.nullstar"),
                armed ? HoloPen.RED : HoloPen.VIOLET, carried, armed, () -> {
                    if (f.nowMs - nullstarArmedAt < 3_000) {
                        nullstarArmedAt = Long.MIN_VALUE / 2;
                        f.send.accept(BridgeStationBlockEntity.BUTTON_TACTICAL_NULLSTAR_LAUNCH);
                    } else {
                        nullstarArmedAt = f.nowMs;
                    }
                }, Component.translatable(carried ? "voidcraft.tactical.holo.key.nullstar.tooltip"
                        : "voidcraft.tactical.holo.key.nullstar.none"));
        y += 20;
        f.command(new HoloLayout.Box(x0, y, keyWidth, 18),
                Component.translatable("voidcraft.tactical.holo.key.phasers"), HoloPen.AMBER,
                banks.phasers().enabled(), false, TacticalBankButtons.PHASERS,
                TacticalConsolePanel.componentOf(banks.phasers().tooltip()));
        // PURSUE & DESTROY (ADR-0106): chase the designated ship and fire only at it, under ENGAGE ALL's own order.
        f.command(new HoloLayout.Box(x1, y, keyWidth, 18),
                Component.translatable("voidcraft.tactical.holo.key.pursue"), HoloPen.RED, f.seatDesignates(),
                false, BridgeStationBlockEntity.BUTTON_TACTICAL_PURSUE,
                Component.translatable("voidcraft.tactical.holo.key.pursue.tooltip"));
        y += 21;
        // Point defense: OFF and AUTO set every mount (ADR-0071); MANUAL is the classic console's own key. The mode
        // the report gives every mount is lit; mounts in different modes light none.
        pen.caption(Component.translatable("voidcraft.tactical.holo.pd"), x0, y + 4, HoloPen.DIM, HoloPen.LEFT);
        int labelWidth = pen.captionWidth(Component.translatable("voidcraft.tactical.holo.pd")) + 6;
        int third = (box.w() - 12 - labelWidth - 6) / 3;
        int pdX = x0 + labelWidth;
        Optional<PointDefenseMode> mode = pointDefenseMode(f);
        boolean pd = banks.pointDefense().enabled();
        f.command(new HoloLayout.Box(pdX, y, third, 16), Component.translatable("voidcraft.tactical.holo.key.pd_off"),
                HoloPen.DIM, pd, mode.filter(PointDefenseMode.OFF::equals).isPresent(),
                TacticalBankButtons.POINT_DEFENSE_OFF_ALL,
                TacticalConsolePanel.componentOf(banks.pointDefense().tooltip()));
        f.command(new HoloLayout.Box(pdX + third + 3, y, third, 16),
                Component.translatable("voidcraft.tactical.holo.key.pd_auto"), HoloPen.GREEN, pd,
                mode.filter(PointDefenseMode.AUTO::equals).isPresent(), TacticalBankButtons.POINT_DEFENSE_AUTO_ALL,
                TacticalConsolePanel.componentOf(banks.pointDefense().tooltip()));
        // MANUAL is the classic console's key: it sets the primary mount only, so it says so, and is lit from that
        // mount's own mode, while OFF and AUTO are lit when every mount agrees.
        boolean primaryManual = f.readiness.isPresent() && !f.readiness.get().pointDefense().isEmpty()
                && f.readiness.get().pointDefense().get(0).mode() == PointDefenseMode.MANUAL;
        f.command(new HoloLayout.Box(pdX + 2 * (third + 3), y, third, 16),
                Component.translatable("voidcraft.tactical.holo.key.pd_manual"), HoloPen.AMBER, pd, primaryManual,
                BridgeStationBlockEntity.BUTTON_TACTICAL_POINT_DEFENSE_MANUAL,
                Component.translatable("voidcraft.tactical.holo.key.pd_manual.tooltip"));
        y += 19;
        // ADR-0192: the fire-control arrays' mode is Tactical's. Each key sets every one of them; the mode they share
        // is lit, and arrays in different modes light none, as point defense's keys do.
        fireControlKeys(screen, f, x0, y, box.w() - 12);
        y += 19;
        boolean auto = screen.nullstarAuto();
        String autoKey = auto ? "voidcraft.tactical.holo.key.nullstar_auto.on"
                : "voidcraft.tactical.holo.key.nullstar_auto.off";
        f.command(new HoloLayout.Box(x0, y, box.w() - 12, 16), Component.translatable(autoKey),
                HoloPen.VIOLET, carried, auto, BridgeStationBlockEntity.BUTTON_TACTICAL_NULLSTAR_AUTO,
                Component.translatable("voidcraft.tactical.banks.nullstar_auto.tooltip"));
        y += 20;
        // The target and the lock, as the board's own line, under the keys that fire at it.
        if (f.designated != null) {
            Component target = Component.translatable("voidcraft.tactical.holo.weapons.target", f.designatedLabel());
            pen.text(target, x0, y, f.relationRgb(f.designated.relation().orElse(null)), HoloPen.LEFT);
            pen.text(f.lockWord(), x0 + pen.width(target) + 8, y, f.lockRgb(), HoloPen.LEFT);
        }
        y += 11;
        // The server's answer to this seat's newest press, counted by reason for a bank fire (ADR-0071).
        pen.fitted(TacticalHoloScreen.upper(f.words(banks.salvo())), x0, y, box.w() - 12, f.rgbOf(banks.salvo()),
                HoloPen.LEFT);
    }

    /** Tactical's three fire-control mode keys, behind their caption, lit from the mode every array shares. */
    private static void fireControlKeys(TacticalHoloScreen screen, TacticalHoloFrame f, int x, int y, int width) {
        HoloPen pen = f.pen;
        dev.voidcraft.adapter.fabric.bridge.FireControlStatusWord arrays = screen.fireControl();
        Component caption = Component.translatable("voidcraft.tactical.holo.fc");
        pen.caption(caption, x, y + 4, HoloPen.DIM, HoloPen.LEFT);
        int labelWidth = pen.captionWidth(caption) + 6;
        int third = (width - labelWidth - 6) / 3;
        boolean fitted = arrays.count() > 0;
        Component tooltip = fitted
                ? Component.translatable("voidcraft.tactical.holo.key.fc.tooltip", arrays.count())
                : Component.translatable("voidcraft.tactical.holo.key.fc.none");
        dev.voidcraft.model.sensor.SensorMode[] modes = dev.voidcraft.model.sensor.SensorMode.values();
        int[] colours = {HoloPen.DIM, HoloPen.AMBER, HoloPen.RED};
        for (int index = 0; index < modes.length; index++) {
            dev.voidcraft.model.sensor.SensorMode mode = modes[index];
            f.command(new HoloLayout.Box(x + labelWidth + index * (third + 3), y, third, 16),
                    Component.translatable("voidcraft.tactical.holo.key.fc." + mode.name().toLowerCase(
                            java.util.Locale.ROOT)), colours[index], fitted,
                    arrays.mode().filter(mode::equals).isPresent(),
                    dev.voidcraft.adapter.fabric.bridge.TacticalFireControlButtons.keyOf(mode), tooltip);
        }
    }

    /** @return a mount's state in its own words: its row's status when the report carries one */
    private static Component stateOf(TacticalHoloFrame f, WeaponsBoard.Mount mount) {
        return mount.row().map(found -> f.words(found.status()))
                .orElse(Component.translatable(mount.engaging() ? "voidcraft.tactical.holo.mount.engaging"
                        : mount.ready() ? "voidcraft.tactical.holo.mount.ready"
                        : "voidcraft.tactical.holo.mount.blocked"));
    }

    private static void mounts(TacticalHoloFrame f, HoloLayout.Box box) {
        HoloPen pen = f.pen;
        WeaponsBoard board = f.board;
        pen.panel(box.x(), box.y(), box.w(), box.h(), Component.translatable("voidcraft.tactical.holo.mounts",
                Component.translatable(board.selected().nameKey())), HoloPen.CYAN);
        int y = box.y() + 18;
        int shown = 0;
        int fireWidth = 30;
        // The columns' headings, as the mock's board has them, each column as wide as its widest word.
        Component headMount = Component.translatable("voidcraft.tactical.holo.mounts.head.mount");
        Component headSide = Component.translatable("voidcraft.tactical.holo.mounts.head.side");
        // Each column as wide as the words this list holds, so the state, which a row is read for, has the rest.
        int mountWidth = pen.captionWidth(headMount);
        int sideWidth = pen.captionWidth(headSide);
        for (WeaponsBoard.Mount mount : board.mounts()) {
            mountWidth = Math.max(mountWidth, pen.width(slotLabel(mount)));
            if (mount.sector() != null) {
                sideWidth = Math.max(sideWidth, pen.width(Component.translatable("voidcraft.tactical.holo.side."
                        + mount.sector().name().toLowerCase(Locale.ROOT))));
            }
        }
        int sideX = box.x() + 8 + mountWidth + 8;
        int stateX = sideX + sideWidth + 8;
        pen.caption(headMount, box.x() + 8, y, HoloPen.DIM, HoloPen.LEFT);
        pen.caption(headSide, sideX, y, HoloPen.DIM, HoloPen.LEFT);
        // The state is what a row is read for and has the rest of the row; the bank's charge is a thin bar under it,
        // on every row at every size, as the mock's rows have it.
        int textEnd = box.x() + 8 + (box.w() - 16 - fireWidth - 4);
        if (board.selected().bank().isPresent()) {
            // The bars under the rows are the bank's charge, the same on every mount of a side: said once, here.
            pen.caption(Component.translatable("voidcraft.tactical.holo.mounts.head.bank"), textEnd, y, HoloPen.DIM,
                    HoloPen.RIGHT);
        }
        pen.caption(Component.translatable("voidcraft.tactical.holo.mounts.head.state"), stateX, y, HoloPen.DIM,
                HoloPen.LEFT);
        y += 12;
        // The wheel pages the list when it is longer than the panel: every listed mount can be reached.
        int fits = Math.max(1, (box.bottom() - 4 - y) / 13);
        mountOffset = Math.max(0, Math.min(mountOffset, board.mounts().size() - fits));
        int index = -1;
        for (WeaponsBoard.Mount mount : board.mounts()) {
            index++;
            if (index < mountOffset) {
                continue;
            }
            if (y + 12 > box.bottom() - 4) {
                break;
            }
            if (shown % 2 == 0) {
                pen.additive();
                pen.rect(box.x() + 4, y - 1, box.right() - 4, y + 11, HoloPen.CYAN, 0.035);
            }
            Optional<TacticalBanksView.MountRow> row = mount.row();
            boolean live = row.isPresent() && row.get().fire().enabled();
            // Mount, side, state: three columns, as the artifact's board has them.
            pen.text(slotLabel(mount), box.x() + 8, y + 1, live ? HoloPen.AMBER : HoloPen.TEXT,
                    HoloPen.LEFT);
            if (mount.sector() != null) {
                pen.alpha *= 0.8;
                pen.fitted(Component.translatable("voidcraft.tactical.holo.side."
                        + mount.sector().name().toLowerCase(Locale.ROOT)), sideX, y + 1, stateX - sideX - 4,
                        HoloPen.DIM,
                        HoloPen.LEFT);
                pen.alpha /= 0.8;
            }
            Component state = stateOf(f, mount);
            double charge = mount.sector() == null ? -1.0 : bankCharge(f, board.selected(), mount.sector());
            if (charge >= 0.0) {
                pen.additive();
                // The console's own segmented bar, under the row's right end, two whole units tall.
                double under = y + 2 + pen.lineHeight();
                int barWidth = Math.min(48, textEnd - stateX);
                pen.bar(textEnd - barWidth, under, barWidth, 2, charge, mount.ready() ? HoloPen.CYAN : HoloPen.DIM, 8);
            }
            pen.fitted(state, stateX, y + 1, textEnd - stateX,
                    row.map(found -> f.rgbOf(found.status())).orElse(mount.ready() ? HoloPen.GREEN : HoloPen.DIM),
                    HoloPen.LEFT);
            // A mount beyond the keys' reach (W64, L16) is fired with its bank, as on the classic console.
            java.util.OptionalInt id = row.isPresent() ? TacticalBanksControls.mountKey(row.get())
                    : java.util.OptionalInt.empty();
            if (id.isPresent()) {
                f.command(new HoloLayout.Box(box.right() - 6 - fireWidth, y - 1, fireWidth, 12),
                        Component.translatable("voidcraft.tactical.holo.key.fire"), HoloPen.AMBER, live, false,
                        id.getAsInt(), TacticalConsolePanel.componentOf(row.get().fire().tooltip()));
            } else if (row.isPresent()) {
                pen.text(Component.translatable("voidcraft.tactical.holo.mount.by_bank"), box.right() - 6, y + 1,
                        HoloPen.DIM, HoloPen.RIGHT);
            }
            y += 13;
            shown++;
        }
        int unseen = board.mounts().size() - shown - mountOffset;
        if (board.mounts().isEmpty()) {
            pen.fitted(Component.translatable("voidcraft.tactical.holo.mounts.none"), box.x() + 8, y, box.w() - 16,
                    HoloPen.DIM, HoloPen.LEFT);
        } else if (unseen > 0 || mountOffset > 0 || board.omittedMounts() > 0) {
            Component paged = board.mounts().size() > shown
                    ? Component.translatable("voidcraft.tactical.holo.mounts.paged", mountOffset + 1,
                            mountOffset + shown, board.mounts().size())
                    : Component.empty();
            if (board.omittedMounts() > 0) {
                // Mounts the report did not carry cannot be paged to; they fire with their bank.
                paged = paged.copy().append(paged.getString().isEmpty() ? "" : "  ").append(Component.translatable(
                        "voidcraft.tactical.holo.mounts.omitted", board.omittedMounts()));
            }
            pen.text(paged, box.right() - 8, box.y() + 5, HoloPen.DIM, HoloPen.RIGHT);
        }
    }
}
