package dev.voidcraft.adapter.fabric.client.seat.holo;

import dev.voidcraft.adapter.fabric.client.gamepad.Gamepad;
import dev.voidcraft.client.gamepad.Pad.Action;

import dev.voidcraft.adapter.fabric.client.alert.ShipAlertDrawing;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.bridge.TacticalConsolePanel;
import dev.voidcraft.client.alert.ShipAlertPresentation;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.seat.SeatMode;
import dev.voidcraft.client.seat.holo.RigPanel;
import dev.voidcraft.client.seat.holo.SeatHudModel;
import dev.voidcraft.client.tactical.TargetStatus;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsReactorRow;
import dev.voidcraft.contract.tactical.BankHold;
import dev.voidcraft.contract.tactical.LauncherReadiness;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.IffRelation;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * Paints the content of a seat rig's sheets (ADR-0131 D6) into their textures, with the consoles' own holographic
 * chrome ({@link HoloChrome}). Every value painted is a field of {@link Inputs}, which is the seat's own reports;
 * a report that has not arrived is painted as {@code NO FEED}, never as zero.
 *
 * <p>A sheet is painted at {@link #SCALE} texture pixels to the layout unit, so a glyph of the client's font stands
 * about 12 screen pixels tall from the seat at 1080p.
 */
final class SeatPanelPainter {

    /** Texture pixels to one layout unit. */
    static final int SCALE = 2;

    private static final int GLASS = 0x2238E1FF;
    private static final int TRACK = 0x55203A48;

    private SeatPanelPainter() {
    }

    /**
     * What a seat's sheets show this frame.
     *
     * @param own the own-ship fold
     * @param target the shared target read-out
     * @param contacts the contact stack
     * @param selectedSize the designated contact's disclosed size band, {@code [bucket, count]}
     * @param systems the seat's systems feed
     * @param readiness the seat's readiness feed
     * @param helm reads one of the seat's Helm status words
     * @param mode the pilot's focus
     * @param alerts the alert ticker's frame, empty when there is nothing to show
     * @param lockCount live locks the seat holds
     * @param interference the seat's interference band's name, empty before its report
     * @param accessibility the viewer's settings
     */
    record Inputs(SeatHudModel.OwnShip own, TargetStatus target, List<SeatHudModel.ContactRow> contacts,
            Optional<SeatHudModel.Band> selectedSize, Optional<ShipSystemsProjection> systems,
            Optional<TacticalReadinessProjection> readiness, java.util.function.IntFunction<OptionalInt> helm,
            long statusSerial,
            SeatMode mode, Optional<ShipAlertPresentation.Frame> alerts, int lockCount, Optional<String> interference,
            AccessibilityConfig accessibility) {

        /**
         * A hash of everything the sheets paint, by value: equal content hashes equal, so an unchanged sheet is not
         * repainted (ADR-0131 D7). The target read-out is hashed by what is painted of it (its source, lines and
         * contact count), because its record carries arrays; the Helm words by their serial, because they are read
         * through a function.
         *
         * @return the hash
         */
        int contentHash() {
            return java.util.Objects.hash(own, target.source(), target.lines(), target.contactsHeld(), contacts,
                    selectedSize, systems, readiness, statusSerial, mode, alerts, lockCount, interference,
                    accessibility);
        }
    }

    /**
     * Paints one sheet.
     *
     * @param panel the sheet
     * @param graphics the texture's surface, in texture pixels
     * @param font the client's font
     * @param in the values
     */
    static void paint(RigPanel panel, GuiGraphics graphics, Font font, Inputs in) {
        int width = panel.pixelsWide() / SCALE;
        int height = panel.pixelsHigh() / SCALE;
        graphics.pose().pushPose();
        try {
            graphics.pose().scale(SCALE, SCALE, 1.0f);
            switch (panel) {
                case OWN_SHIP -> ownShip(graphics, font, width, height, in);
                case TARGET -> target(graphics, font, width, height, in);
                case STATUS -> status(graphics, font, width, height, in);
                case LEFT_MFD -> leftMfd(graphics, font, width, height, in);
                case RIGHT_MFD -> rightMfd(graphics, font, width, height, in);
                case GLOBE -> {
                    // A volume, drawn by the renderer: it has no texture.
                }
                default -> throw new IllegalStateException(panel.name());
            }
        } finally {
            graphics.pose().popPose();
        }
    }

    /**
     * Paints a private sheet as a bystander sees it (plan §6.5): its frame and noise, never a value.
     *
     * @param panel the sheet
     * @param graphics the texture's surface
     * @param seed a value that moves the noise
     */
    static void paintShapeOnly(RigPanel panel, GuiGraphics graphics, long seed) {
        int width = panel.pixelsWide() / SCALE;
        int height = panel.pixelsHigh() / SCALE;
        graphics.pose().pushPose();
        try {
            graphics.pose().scale(SCALE, SCALE, 1.0f);
            frame(graphics, width, height, HoloChrome.CYAN);
            long state = seed * 6364136223846793005L + 1442695040888963407L;
            for (int row = 14; row < height - 6; row += 9) {
                state = state * 6364136223846793005L + 1442695040888963407L;
                int length = (int) ((state >>> 33) % Math.max(1, width - 24));
                graphics.fill(8, row, 8 + length, row + 3, HoloChrome.argb(0x30, HoloChrome.CYAN));
            }
        } finally {
            graphics.pose().popPose();
        }
    }

    // ------------------------------------------------------------------ sheets

    private static void ownShip(GuiGraphics g, Font font, int w, int h, Inputs in) {
        frame(g, w, h, HoloChrome.CYAN);
        boolean feed = in.systems().isPresent();
        title(g, font, w, Component.translatable("voidcraft.seat.holo.own_ship"), feed, in.accessibility());
        SeatHudModel.OwnShip own = in.own();
        int y = 18;
        if (own.pips().isPresent()) {
            SeatHudModel.Pips pips = own.pips().get();
            text(g, font, Component.translatable("voidcraft.seat.holo.pips", pips.engines(), pips.shields(),
                    pips.weapons()), 6, y,
                    ConsolePalette.TEXT_INFO);
            y += 11;
        }
        if (!feed) {
            text(g, font, Component.translatable("voidcraft.seat.holo.no_feed"), 6, y,
                    ConsolePalette.stateArgb(ConsoleState.CRITICAL, in.accessibility()));
            return;
        }
        int column = (w - 18) / 2;
        for (int index = 0; index < own.faces().size(); index++) {
            SeatHudModel.Face face = own.faces().get(index);
            int x = 6 + (index % 2) * (column + 6);
            int row = y + (index / 2) * 15;
            Component name = Component.translatable("voidcraft.shields.region."
                    + face.region().name().toLowerCase(Locale.ROOT));
            text(g, font, name, x, row, ConsolePalette.TEXT_UNIT);
            int barX = x + 52;
            int barWidth = column - 52 - 28;
            ConsoleState state = !face.fitted() ? ConsoleState.DISABLED
                    : face.collapsed() || !face.enabled() ? ConsoleState.CRITICAL
                    : face.chargePermille() < 350 ? ConsoleState.WARNING : ConsoleState.NORMAL;
            int colour = ConsolePalette.stateArgb(state, in.accessibility());
            HoloChrome.bar(g, barX, row + 1, barWidth, 6,
                    face.fitted() && face.enabled() && !face.collapsed() ? barWidth * face.chargePermille() / 1000 : 0,
                    colour);
            Component value = !face.fitted() ? Component.translatable("voidcraft.seat.holo.none")
                    : face.collapsed() ? Component.translatable("voidcraft.seat.holo.down")
                    : !face.enabled() ? Component.translatable("voidcraft.seat.holo.off")
                    : Component.literal(face.chargePermille() / 10 + "%");
            text(g, font, value, barX + barWidth + 3, row, colour);
        }
        y += 48;
        HoloChrome.rule(g, 6, y, w - 12, HoloChrome.CYAN);
        y += 5;
        if (own.power().isPresent()) {
            SeatHudModel.Power power = own.power().get();
            int served = power.demandWatts() <= 0 ? 1000
                    : Math.min(1000, power.servedWatts() * 1000 / power.demandWatts());
            ConsoleState state = power.generationWatts() == 0 ? ConsoleState.CRITICAL
                    : served < 1000 ? ConsoleState.WARNING : ConsoleState.NORMAL;
            text(g, font, Component.translatable("voidcraft.seat.holo.power", power.servedWatts(),
                    power.demandWatts(), power.capacityWatts()), 6, y,
                    ConsolePalette.stateArgb(state, in.accessibility()));
            y += 11;
        } else {
            text(g, font, Component.translatable("voidcraft.seat.holo.power_unavailable"), 6, y,
                    ConsolePalette.stateArgb(ConsoleState.CRITICAL, in.accessibility()));
            y += 11;
        }
        if (own.plant().isPresent()) {
            SeatHudModel.Plant plant = own.plant().get();
            ConsoleState state = plant.running() < plant.cores() ? ConsoleState.WARNING : ConsoleState.NORMAL;
            text(g, font, Component.translatable("voidcraft.seat.holo.plant", plant.running(), plant.cores(),
                    plant.hottestPermille() / 10), 6, y, ConsolePalette.stateArgb(state, in.accessibility()));
            y += 11;
        }
        if (own.hull().isPresent()) {
            SeatHudModel.Hull hull = own.hull().get();
            ConsoleState state = hull.breaches() > 0 ? ConsoleState.CRITICAL
                    : hull.destroyedBlocks() + hull.damagedBlocks() > 0 ? ConsoleState.WARNING : ConsoleState.NORMAL;
            text(g, font, Component.translatable("voidcraft.seat.holo.hull", hull.destroyedBlocks(),
                    hull.damagedBlocks(), hull.breaches()), 6, y, ConsolePalette.stateArgb(state, in.accessibility()));
            y += 11;
        }
        HoloChrome.rule(g, 6, y + 1, w - 12, HoloChrome.CYAN);
        y += 6;
        if (in.readiness().isEmpty()) {
            text(g, font, Component.translatable("voidcraft.tactical.banks.no_report"), 6, y, ConsolePalette.TEXT_UNIT);
            return;
        }
        if (own.banks().isEmpty()) {
            text(g, font, Component.translatable("voidcraft.tactical.banks.none"), 6, y, ConsolePalette.TEXT_UNIT);
            return;
        }
        for (SeatHudModel.Bank bank : own.banks()) {
            if (y > h - 12) {
                break;
            }
            bankRow(g, font, bank, 6, y, w - 12, in.accessibility());
            y += 11;
        }
        if (own.moreBanks() > 0 && y <= h - 12) {
            text(g, font, Component.translatable("voidcraft.seat.holo.more", own.moreBanks()), 6, y,
                    ConsolePalette.TEXT_UNIT);
        }
    }

    private static void bankRow(GuiGraphics g, Font font, SeatHudModel.Bank bank, int x, int y, int width,
            AccessibilityConfig accessibility) {
        Component name = Component.translatable("voidcraft.tactical.banks.bank",
                Component.translatable("voidcraft.tactical.banks.family."
                        + bank.bank().family().name().toLowerCase(Locale.ROOT)),
                Component.translatable("voidcraft.tactical.banks.sector."
                        + bank.bank().sector().name().toLowerCase(Locale.ROOT)));
        ConsoleState state = bank.hold() == BankHold.NONE && bank.ready() > 0 ? ConsoleState.NORMAL
                : bank.hold() == BankHold.OVERHEATED || bank.hold() == BankHold.NO_POWER ? ConsoleState.CRITICAL
                : ConsoleState.WARNING;
        int colour = ConsolePalette.stateArgb(state, accessibility);
        text(g, font, name, x, y, colour);
        String ready = bank.ready() + "/" + bank.mounts();
        int barX = x + width - 70;
        if (accessibility.textAlternatives() && bank.hold() != BankHold.NONE) {
            // The hold in words, where colour alone would carry it.
            text(g, font, Component.translatable("voidcraft.seat.holo.hold."
                    + bank.hold().name().toLowerCase(Locale.ROOT)), barX, y, colour);
        } else {
            HoloChrome.bar(g, barX, y + 2, 34, 5, 34 * Math.min(1000, bank.heatPermille()) / 1000,
                    ConsolePalette.stateArgb(bank.heatPermille() > 800 ? ConsoleState.CRITICAL : ConsoleState.WARNING,
                            accessibility));
        }
        text(g, font, Component.literal(ready), x + width - 30, y, colour);
    }

    private static void target(GuiGraphics g, Font font, int w, int h, Inputs in) {
        frame(g, w, h, HoloChrome.CONSOLE_TACTICAL);
        boolean feed = in.target().source() == TargetStatus.Source.PICTURE;
        title(g, font, w, Component.translatable("voidcraft.seat.holo.target"), feed, in.accessibility());
        int y = 18;
        // T1 (plan §5.3): a classification glyph sized by the disclosed size band, labelled as a classification.
        int glyphHeight = 44;
        if (in.selectedSize().isPresent()) {
            SeatHudModel.Band band = in.selectedSize().get();
            Optional<IffRelation> relation = in.contacts().stream().filter(SeatHudModel.ContactRow::selected)
                    .findFirst().flatMap(SeatHudModel.ContactRow::relation);
            classGlyph(g, w - 64, y + 2, 56, glyphHeight - 6, band.bucket(), band.count(), relation,
                    in.accessibility());
            text(g, font, Component.translatable("voidcraft.seat.holo.class", band.bucket() + 1, band.count()), w - 64,
                    y + glyphHeight - 2, ConsolePalette.TEXT_UNIT);
        }
        for (ConsoleText line : in.target().lines()) {
            if (y > 18 + glyphHeight + 8) {
                break;
            }
            Component text = TacticalConsolePanel.componentOf(line);
            g.drawString(font, font.plainSubstrByWidth(text.getString(), w - 76), 6, y, ConsolePalette.TEXT_PRIMARY,
                    false);
            y += 10;
        }
        y = Math.max(y, 18 + glyphHeight + 12);
        HoloChrome.rule(g, 6, y, w - 12, HoloChrome.CONSOLE_TACTICAL);
        y += 5;
        text(g, font, Component.translatable("voidcraft.seat.holo.contacts", in.target().contactsHeld()), 6, y,
                ConsolePalette.TEXT_UNIT);
        y += 11;
        for (SeatHudModel.ContactRow row : in.contacts()) {
            if (y > h - 12) {
                break;
            }
            contactRow(g, font, row, 6, y, w - 12, in.accessibility());
            y += 11;
        }
    }

    private static void contactRow(GuiGraphics g, Font font, SeatHudModel.ContactRow row, int x, int y, int width,
            AccessibilityConfig accessibility) {
        ConsoleState state = relationState(row.relation());
        int colour = ConsolePalette.stateArgb(row.selected() ? ConsoleState.SELECTED : state, accessibility);
        String relation = relationKey(row.relation());
        Component range = row.rangeMetres().isPresent()
                ? Component.translatable("voidcraft.seat.holo.range", row.rangeMetres().getAsInt())
                : row.rangeBand().map(band -> Component.translatable("voidcraft.seat.holo.band", band.bucket() + 1,
                        band.count())).orElse(Component.translatable("voidcraft.target_status.range.unknown"));
        text(g, font, Component.literal((row.selected() ? "> " : "  ") + "#" + row.token()), x, y, colour);
        text(g, font, Component.translatable(relation), x + 40, y, colour);
        text(g, font, range, x + 104, y, colour);
        Optional<LockState> lock = row.lock().filter(state1 -> state1 != LockState.RELEASED);
        if (lock.isPresent()) {
            Component lockText = lock.get() == LockState.LOCKED
                    ? Component.translatable("voidcraft.overlay.card.lock.locked")
                    : Component.translatable("voidcraft.overlay.card.lock.acquiring", row.lockPermille() / 10);
            g.drawString(font, lockText, x + width - font.width(lockText), y,
                    ConsolePalette.stateArgb(ConsoleState.LOCKED, accessibility), false);
        }
    }

    /**
     * A classification glyph (T1): an original, stylised hull silhouette whose length follows the disclosed size
     * band. It is a class, never the ship: it is drawn the same for every contact in the same band.
     */
    private static void classGlyph(GuiGraphics g, int x, int y, int width, int height, int bucket, int count,
            Optional<IffRelation> relation, AccessibilityConfig accessibility) {
        // Coloured by the relation the seat's own report disclosed, and as unknown when it disclosed none: a contact
        // is never painted hostile on a guess.
        int colour = ConsolePalette.stateArgb(relationState(relation), accessibility);
        double fraction = count <= 1 ? 1.0 : 0.45 + 0.55 * bucket / (double) (count - 1);
        int length = (int) Math.round(width * fraction);
        int left = x + (width - length) / 2;
        int mid = y + height / 2;
        int beam = Math.max(4, height / 3);
        HoloChrome.outline(g, left, mid - beam / 2, length, beam, Math.min(6, beam / 2),
                HoloChrome.argb(0xC0, colour & 0xFFFFFF));
        // Nacelles, a spine and a bow wedge, so the glyph reads as a ship and not a box.
        g.fill(left + 2, mid - beam / 2 - 3, left + length / 3, mid - beam / 2 - 1, HoloChrome.argb(0x90, colour));
        g.fill(left + 2, mid + beam / 2 + 1, left + length / 3, mid + beam / 2 + 3, HoloChrome.argb(0x90, colour));
        g.fill(left + 4, mid, left + length - 4, mid + 1, HoloChrome.argb(0x70, colour));
        g.fill(left + length - 6, mid - 2, left + length, mid + 2, HoloChrome.argb(0xC0, colour));
    }

    private static void status(GuiGraphics g, Font font, int w, int h, Inputs in) {
        frame(g, w, h, HoloChrome.CYAN);
        int x = 6;
        for (SeatMode mode : SeatMode.values()) {
            Component label = Component.translatable("voidcraft.seat.holo.mode." + mode.name().toLowerCase(Locale.ROOT),
                    mode.ordinal() + 1);
            int tab = font.width(label) + 10;
            HoloChrome.key(g, font, x, 5, tab, 14, label, mode == in.mode(), false, HoloChrome.CYAN);
            x += tab + 3;
        }
        int bars = x + 6;
        int barWidth = 70;
        SeatHudModel.OwnShip own = in.own();
        OptionalInt shields = own.shieldsPermille();
        barWithLabel(g, font, bars, 7, barWidth, Component.translatable("voidcraft.seat.holo.bar.shields"),
                shields, in.accessibility());
        OptionalInt power = own.power().map(p -> p.demandWatts() <= 0 ? OptionalInt.of(1000)
                : OptionalInt.of(Math.min(1000, p.servedWatts() * 1000 / p.demandWatts()))).orElse(OptionalInt.empty());
        barWithLabel(g, font, bars + barWidth + 8, 7, barWidth, Component.translatable("voidcraft.seat.holo.bar.power"),
                power, in.accessibility());
        OptionalInt heat = own.plant().map(p -> OptionalInt.of(1000 - Math.min(1000, p.hottestPermille())))
                .orElse(OptionalInt.empty());
        barWithLabel(g, font, bars + 2 * (barWidth + 8), 7, barWidth,
                Component.translatable("voidcraft.seat.holo.bar.cooling"), heat, in.accessibility());
        if (own.power().map(p -> p.generationWatts() == 0 && p.capacityWatts() == 0).orElse(false)) {
            Component noPower = Component.translatable("voidcraft.seat.holo.no_power");
            g.drawString(font, noPower, w - 8 - font.width(noPower), 9,
                    ConsolePalette.stateArgb(ConsoleState.CRITICAL, in.accessibility()), false);
        }
        if (in.alerts().isPresent()) {
            ShipAlertDrawing.draw(g, font, in.alerts().get(), 6, 24, w - 12, false);
        }
    }

    private static void barWithLabel(GuiGraphics g, Font font, int x, int y, int width, Component label,
            OptionalInt permille, AccessibilityConfig accessibility) {
        text(g, font, label, x, y - 1, ConsolePalette.TEXT_UNIT);
        int labelWidth = font.width(label) + 3;
        int barWidth = Math.max(10, width - labelWidth);
        if (permille.isEmpty()) {
            HoloChrome.bar(g, x + labelWidth, y + 1, barWidth, 6, 0, TRACK);
            return;
        }
        int value = permille.getAsInt();
        ConsoleState state = value < 250 ? ConsoleState.CRITICAL : value < 600 ? ConsoleState.WARNING
                : ConsoleState.NORMAL;
        HoloChrome.bar(g, x + labelWidth, y + 1, barWidth, 6, barWidth * value / 1000,
                ConsolePalette.stateArgb(state, accessibility));
    }

    /** A disclosed relation's colour state; an undisclosed one is STALE, never a guess. */
    private static ConsoleState relationState(Optional<IffRelation> relation) {
        return relation.map(known -> switch (known) {
            case HOSTILE -> ConsoleState.HOSTILE;
            case FRIENDLY -> ConsoleState.FRIENDLY;
            case NEUTRAL -> ConsoleState.NEUTRAL;
            default -> ConsoleState.WARNING;
        }).orElse(ConsoleState.STALE);
    }

    /**
     * Whether the feed a focus display shows in a mode has arrived, so its title reads LIVE only when it is live and
     * NO FEED otherwise (ADR-0131 D5: never a zero for a value that has not come).
     */
    private static boolean modeFeed(Inputs in, boolean left) {
        return switch (in.mode()) {
            case FLIGHT -> in.helm().apply(SeatWords.THROTTLE).isPresent();
            case COMBAT -> in.readiness().isPresent();
            case POWER -> left ? in.own().pips().isPresent() : in.systems().isPresent();
            case SENSORS -> left ? in.interference().isPresent() : in.target().source() == TargetStatus.Source.PICTURE;
            case SYSTEMS -> in.systems().isPresent();
        };
    }

    private static void leftMfd(GuiGraphics g, Font font, int w, int h, Inputs in) {
        frame(g, w, h, HoloChrome.CYAN);
        title(g, font, w, Component.translatable(
                "voidcraft.seat.holo.mode." + in.mode().name().toLowerCase(Locale.ROOT),
                in.mode().ordinal() + 1), modeFeed(in, true), in.accessibility());
        int y = 18;
        switch (in.mode()) {
            case FLIGHT -> {
                OptionalInt throttle = in.helm().apply(SeatWords.THROTTLE);
                if (throttle.isEmpty()) {
                    line(g, font, Component.translatable("voidcraft.seat.holo.no_feed"), y, in);
                    break;
                }
                OptionalDouble speed = SeatWords.speed(in.helm());
                line(g, font, speed.isPresent() ? Component.translatable("voidcraft.seat.holo.speed",
                        String.format(Locale.ROOT, "%.1f", speed.getAsDouble()))
                        : Component.translatable("voidcraft.seat.holo.no_feed"), y, in);
                line(g, font, throttle.isPresent()
                        ? Component.translatable("voidcraft.seat.holo.throttle", throttle.getAsInt() / 10)
                        : Component.translatable("voidcraft.seat.holo.no_feed"), y + 11, in);
                OptionalInt altitude = SeatWords.altitudeMetres(in.helm());
                if (altitude.isPresent()) {
                    line(g, font, Component.translatable("voidcraft.seat.holo.altitude", altitude.getAsInt()), y + 22,
                            in);
                }
            }
            case COMBAT -> {
                if (in.readiness().isEmpty()) {
                    line(g, font, Component.translatable("voidcraft.tactical.banks.no_report"), y, in);
                    break;
                }
                for (SeatHudModel.Bank bank : in.own().banks()) {
                    if (y > h - 12) {
                        break;
                    }
                    bankRow(g, font, bank, 6, y, w - 12, in.accessibility());
                    y += 11;
                }
                if (in.own().banks().isEmpty()) {
                    line(g, font, Component.translatable("voidcraft.tactical.banks.none"), y, in);
                }
            }
            case POWER -> {
                if (in.own().pips().isEmpty()) {
                    line(g, font, Component.translatable("voidcraft.seat.holo.no_feed"), y, in);
                    break;
                }
                SeatHudModel.Pips pips = in.own().pips().get();
                String[] names = {"voidcraft.seat.holo.pips.engines", "voidcraft.seat.holo.pips.shields",
                    "voidcraft.seat.holo.pips.weapons"};
                for (int family = 0; family < 3; family++) {
                    text(g, font, Component.translatable(names[family]), 6, y, ConsolePalette.TEXT_UNIT);
                    for (int pip = 0; pip < 8; pip++) {
                        HoloChrome.pip(g, 62 + pip * 12, y, 10, 7, pip < pips.of(family), 0xFF000000 | HoloChrome.CYAN);
                    }
                    y += 12;
                }
                line(g, font, Gamepad.prompt("voidcraft.seat.holo.pips.keys", Action.WHEEL), y + 2, in);
            }
            case SENSORS -> {
                line(g, font, Component.translatable("voidcraft.seat.holo.contacts", in.target().contactsHeld()), y,
                        in);
                line(g, font, Component.translatable("voidcraft.seat.holo.locks", in.lockCount()), y + 11, in);
                line(g, font, in.interference().map(band -> Component.translatable("voidcraft.seat.holo.interference",
                        band)).orElse(Component.translatable("voidcraft.seat.holo.no_feed")), y + 22, in);
            }
            case SYSTEMS -> {
                if (in.own().hull().isEmpty()) {
                    line(g, font, Component.translatable("voidcraft.seat.holo.no_feed"), y, in);
                    break;
                }
                SeatHudModel.Hull hull = in.own().hull().get();
                line(g, font, Component.translatable("voidcraft.seat.holo.destroyed", hull.destroyedBlocks()), y, in);
                line(g, font, Component.translatable("voidcraft.seat.holo.damaged", hull.damagedBlocks()), y + 11, in);
                line(g, font, Component.translatable("voidcraft.seat.holo.breaches", hull.breaches()), y + 22, in);
            }
            default -> throw new IllegalStateException(in.mode().name());
        }
    }

    private static void rightMfd(GuiGraphics g, Font font, int w, int h, Inputs in) {
        frame(g, w, h, HoloChrome.CYAN);
        title(g, font, w, Component.translatable("voidcraft.seat.holo.detail"), modeFeed(in, false),
                in.accessibility());
        int y = 18;
        switch (in.mode()) {
            case FLIGHT -> {
                OptionalInt mode = in.helm().apply(SeatWords.AUTOPILOT_MODE);
                if (mode.isEmpty()) {
                    line(g, font, Component.translatable("voidcraft.seat.holo.no_feed"), y, in);
                    break;
                }
                AutopilotMode[] modes = AutopilotMode.values();
                int ordinal = Math.max(0, Math.min(modes.length - 1, mode.getAsInt()));
                line(g, font, Component.translatable("voidcraft.helm.autopilot"), y, in);
                line(g, font, Component.translatable("voidcraft.helm.autopilot.mode."
                        + modes[ordinal].name().toLowerCase(Locale.ROOT)), y + 11, in);
                OptionalInt distance = SeatWords.autopilotDistanceMetres(in.helm());
                if (distance.isPresent() && distance.getAsInt() > 0) {
                    line(g, font, Component.translatable("voidcraft.seat.holo.range", distance.getAsInt()), y + 22,
                            in);
                }
            }
            case COMBAT -> {
                if (in.readiness().isEmpty()) {
                    line(g, font, Component.translatable("voidcraft.tactical.banks.no_report"), y, in);
                    break;
                }
                TacticalReadinessProjection report = in.readiness().get();
                int rounds = 0;
                for (LauncherReadiness launcher : report.launchers()) {
                    rounds += launcher.magazine().map(magazine -> magazine.rounds()).orElse(0);
                }
                line(g, font, Component.translatable("voidcraft.seat.holo.launchers", report.launchers().size(),
                        rounds), y, in);
                line(g, font, Component.translatable("voidcraft.seat.holo.point_defence",
                        report.pointDefense().size()), y + 11, in);
                line(g, font, Component.translatable(report.targetKnown() ? "voidcraft.seat.holo.target_known"
                        : "voidcraft.seat.holo.target_unknown"), y + 22, in);
            }
            case POWER -> {
                if (in.systems().isEmpty()) {
                    line(g, font, Component.translatable("voidcraft.seat.holo.no_feed"), y, in);
                    break;
                }
                for (SystemsReactorRow reactor : in.systems().get().reactors()) {
                    if (y > h - 12) {
                        break;
                    }
                    line(g, font, Component.translatable("voidcraft.seat.holo.reactor", reactor.mode().name(),
                            reactor.utilizedPermille() / 10, reactor.heatPermille() / 10), y, in);
                    y += 11;
                }
                in.own().power().ifPresent(power -> line(g, font, Component.translatable("voidcraft.seat.holo.stored",
                        power.storedPermille() / 10), Math.min(h - 12, 18 + 11 * 4), in));
            }
            case SENSORS -> {
                List<SeatHudModel.ContactRow> rows = in.contacts();
                for (SeatHudModel.ContactRow row : rows) {
                    if (y > h - 12) {
                        break;
                    }
                    contactRow(g, font, row, 6, y, w - 12, in.accessibility());
                    y += 11;
                }
                if (rows.isEmpty()) {
                    line(g, font, Component.translatable("voidcraft.target_status.no_target.empty"), y, in);
                }
            }
            case SYSTEMS -> {
                if (in.systems().isEmpty()) {
                    line(g, font, Component.translatable("voidcraft.seat.holo.no_feed"), y, in);
                    break;
                }
                ShipSystemsProjection systems = in.systems().get();
                line(g, font, Component.translatable("voidcraft.seat.holo.compartments",
                        systems.compartments().size() + systems.omittedCompartments()), y, in);
                line(g, font, Component.translatable("voidcraft.seat.holo.components",
                        systems.components().size() + systems.omittedComponents()), y + 11, in);
                line(g, font, Component.translatable("voidcraft.seat.holo.repair_hint"), y + 22, in);
            }
            default -> throw new IllegalStateException(in.mode().name());
        }
    }

    // ------------------------------------------------------------------ pieces

    private static void frame(GuiGraphics g, int w, int h, int accentRgb) {
        g.fill(0, 0, w, h, GLASS);
        HoloChrome.outline(g, 0, 0, w, h, 6, HoloChrome.argb(0xD0, accentRgb));
        // Corner brackets.
        int arm = 10;
        int argb = HoloChrome.argb(0xFF, HoloChrome.hot(accentRgb, 0.35));
        g.fill(0, 0, arm, 1, argb);
        g.fill(0, 0, 1, arm, argb);
        g.fill(w - arm, 0, w, 1, argb);
        g.fill(w - 1, 0, w, arm, argb);
        g.fill(0, h - 1, arm, h, argb);
        g.fill(0, h - arm, 1, h, argb);
        g.fill(w - arm, h - 1, w, h, argb);
        g.fill(w - 1, h - arm, w, h, argb);
        // Interlaced scanlines: a hologram's texture, faint enough to read through.
        for (int y = 2; y < h - 1; y += 3) {
            g.fill(1, y, w - 1, y + 1, 0x0C9FF3FF);
        }
    }

    private static void title(GuiGraphics g, Font font, int w, Component title, boolean live,
            AccessibilityConfig accessibility) {
        HoloChrome.glowText(g, font, title, 6, 5, ConsolePalette.TEXT_PRIMARY);
        Component state = Component.translatable(live ? "voidcraft.seat.holo.live" : "voidcraft.seat.holo.no_feed");
        g.drawString(font, state, w - 6 - font.width(state), 5,
                ConsolePalette.stateArgb(live ? ConsoleState.NORMAL : ConsoleState.CRITICAL, accessibility), false);
        HoloChrome.rule(g, 6, 15, w - 12, HoloChrome.CYAN);
    }

    private static void line(GuiGraphics g, Font font, Component text, int y, Inputs in) {
        text(g, font, text, 6, y, ConsolePalette.TEXT_PRIMARY);
    }

    private static void text(GuiGraphics g, Font font, Component text, int x, int y, int argb) {
        g.drawString(font, text, x, y, argb, false);
    }

    /** A disclosed relation's label key, the overlay's own; an undisclosed one reads UNKNOWN. */
    static String relationKey(Optional<IffRelation> relation) {
        return relation.map(r -> "voidcraft.overlay.relation." + r.name().toLowerCase(Locale.ROOT))
                .orElse("voidcraft.overlay.relation.unknown");
    }
}
