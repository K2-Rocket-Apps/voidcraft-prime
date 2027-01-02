package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.bridge.HoloInk.Align;
import dev.voidcraft.adapter.fabric.client.bridge.HoloInk.Size;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Group;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Key;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Level;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Status;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Tile;
import dev.voidcraft.client.tactical.holo.HoloLayout;
import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import net.minecraft.network.chat.Component;

/**
 * Draws the Tractor console (tractor v2) from what the ship reports: who she holds and how well, what each emitter is
 * doing, the ships round her and the keys. It decides nothing.
 */
final class TractorHoloPage {

    /** Operations' own amber. */
    static final int ACCENT = OperationsConsoleScreen.ACCENT & 0xFFFFFF;
    private static final int MEMBERS_SHOWN = 6;
    /** Where heat is called out, and where an emitter trips, of 1000. */
    private static final double WARNS = 0.6;
    private static final double TRIPS = 0.9;

    private TractorHoloPage() {
    }

    /** What a click lands on. */
    sealed interface Hit {
        record Pressed(Key key) implements Hit {
        }

        record Set(Level level) implements Hit {
        }

        /** An emitter, by its place in the view's list. */
        record Emitter(int place) implements Hit {
        }

        /** A group, by its place in the view's list. */
        record Held(int place) implements Hit {
        }

        /** A ship on the map, by her place in the view's list. */
        record Ship(int place) implements Hit {
        }

        /** The next page of emitters. */
        record Page() implements Hit {
        }
    }

    /** @return what is drawn at a point, in the console's units, when a click there does something */
    static Optional<Hit> at(HoloLayout window, TractorConsoleView view, double x, double y) {
        TractorConsoleLayout at = TractorConsoleLayout.of(window);
        for (Key key : Key.values()) {
            if (at.key(key).holds(x, y)) {
                return view.live().contains(key) ? Optional.of(new Hit.Pressed(key)) : Optional.empty();
            }
        }
        if (!view.signal()) {
            return Optional.empty();
        }
        for (Level level : Level.values()) {
            if (at.level(level).holds(x, y)) {
                return Optional.of(new Hit.Set(level));
            }
        }
        if (view.tiles().size() > at.tilesShown() && at.pager().holds(x, y)) {
            return Optional.of(new Hit.Page());
        }
        for (int i = 0; i < at.tilesShown(); i++) {
            int place = firstTile(at, view) + i;
            if (place < view.tiles().size() && at.tile(i).holds(x, y)) {
                return Optional.of(new Hit.Emitter(place));
            }
        }
        for (int i = 0; i < at.rowsShown(); i++) {
            int place = firstRow(at, view) + i;
            if (place < view.groups().size() && at.row(i).holds(x, y)) {
                return Optional.of(new Hit.Held(place));
            }
        }
        OptionalInt ship = at.map().holds(x, y) ? TractorMap.at(at.map(), view, x, y) : OptionalInt.empty();
        return ship.isPresent() ? Optional.of(new Hit.Ship(ship.getAsInt())) : Optional.empty();
    }

    /**
     * @param t the clock, seconds
     * @param flash 1 when a refusal was just told, falling to 0
     * @param calm whether the page holds still
     * @param mouseX where the mouse is, units
     * @param mouseY where it is
     */
    static void draw(HoloInk ink, HoloLayout window, TractorConsoleView view, double t, double flash, boolean calm,
            double mouseX, double mouseY) {
        TractorConsoleLayout at = TractorConsoleLayout.of(window);
        double now = calm ? 0.0 : t;
        ink.normal();
        ink.rect(0, 0, window.width(), window.height(), HoloPen.GLASS, 0.55);
        bar(ink, window, at, view, mouseX, mouseY);
        panel(ink, at.map(), "map", HoloPen.CYAN);
        panel(ink, at.live(), view.replay() ? "replay" : "live", HoloPen.CYAN);
        panel(ink, at.groups(), "groups", ACCENT);
        panel(ink, at.card(), null, ACCENT);
        panel(ink, at.tiles(), "emitters", ACCENT);
        panel(ink, window.commands(), null, HoloPen.CYAN);
        TractorMap.draw(ink, at.map(), view, now);
        live(ink, at, view);
        if (!view.signal()) {
            Box tiles = at.tiles();
            ink.text(TractorConsoleWords.say("no_signal"), tiles.x() + tiles.w() / 2.0, tiles.y() + tiles.h() / 2.0,
                    HoloPen.DIM, Align.CENTRE, Size.TEXT);
        } else {
            groups(ink, at, view, now, calm, mouseX, mouseY);
            card(ink, at.card(), view, calm ? 0.0 : flash);
            tiles(ink, at, view, now, calm, mouseX, mouseY);
        }
        for (Key key : Key.values()) {
            key(ink, at.key(key), TractorConsoleWords.key(key), view.live().contains(key), view.lit().contains(key),
                    at.key(key).holds(mouseX, mouseY), key == Key.RELEASE || key == Key.RELEASE_ALL ? HoloPen.RED
                            : key == Key.REPLAY || key == Key.FULL_SCREEN ? HoloPen.CYAN : ACCENT);
        }
        number(ink, at.strength(), TractorConsoleWords.say("strength", view.strength()));
        number(ink, at.length(), view.length().isPresent()
                ? TractorConsoleWords.say("length", view.length().getAsInt()) : TractorConsoleWords.say("no_length"));
    }

    private static void bar(HoloInk ink, HoloLayout window, TractorConsoleLayout at, TractorConsoleView view,
            double mouseX, double mouseY) {
        Box bar = window.bar();
        ink.normal();
        ink.rect(0, 0, bar.w(), bar.h(), HoloPen.GLASS, 0.85);
        ink.additive();
        ink.line(0, bar.h(), bar.w(), bar.h(), ACCENT, 0.8, 0.7);
        double y = (bar.h() - ink.height(Size.TITLE)) / 2.0;
        ink.text(TractorConsoleWords.say("title"), HoloLayout.GAP + 2, y, ACCENT, Align.LEFT, Size.TITLE);
        for (Level level : Level.values()) {
            Box box = at.level(level);
            key(ink, box, TractorConsoleWords.level(level), view.signal(), view.signal() && view.level() == level,
                    box.holds(mouseX, mouseY), ACCENT);
        }
    }

    /** The newest thing the ship warns this seat of, in the bar beside the level keys. */
    static void alert(HoloInk ink, HoloLayout window, Component words, int rgb) {
        double from = HoloLayout.GAP + 2 + ink.width(TractorConsoleWords.say("title"), Size.TITLE) + 12;
        double to = TractorConsoleLayout.of(window).level(Level.MANUAL).x() - 10;
        ink.text(ink.fit(words, to - from, Size.TEXT), to, (window.bar().h() - ink.height(Size.TEXT)) / 2.0, rgb,
                Align.RIGHT, Size.TEXT);
    }

    private static void panel(HoloInk ink, Box box, String title, int rgb) {
        double c = 5.0;
        double x = box.x();
        double y = box.y();
        double r = box.right();
        double b = box.bottom();
        double[] sheet = {x + c, y, r, y, r, b - c, r - c, b, x, b, x, y + c};
        ink.normal();
        ink.polygon(sheet, HoloPen.GLASS, 0.82);
        ink.additive();
        for (int i = 0; i < 6; i++) {
            int j = (i + 1) % 6;
            ink.hair(sheet[i * 2], sheet[i * 2 + 1], sheet[j * 2], sheet[j * 2 + 1], rgb, 0.35);
        }
        ink.line(x, y + c, x + c, y, rgb, 1.0, 0.7);
        ink.line(x + c, y, x + c + 14, y, rgb, 1.0, 0.7);
        ink.line(r, b - c, r - c, b, rgb, 1.0, 0.7);
        ink.line(r - c, b, r - c - 14, b, rgb, 1.0, 0.7);
        if (title != null) {
            ink.text(TractorConsoleWords.say(title), x + 8, y + (TractorConsoleLayout.HEAD
                    - ink.height(Size.CAPTION)) / 2.0, rgb, Align.LEFT, Size.CAPTION);
        }
    }

    private static void live(HoloInk ink, TractorConsoleLayout at, TractorConsoleView view) {
        Box screen = at.screen();
        ink.additive();
        double[] corners = {screen.x(), screen.y(), 1, 1, screen.right(), screen.y(), -1, 1, screen.right(),
            screen.bottom(), -1, -1, screen.x(), screen.bottom(), 1, -1};
        for (int i = 0; i < 16; i += 4) {
            ink.hair(corners[i], corners[i + 1], corners[i] + corners[i + 2] * 10, corners[i + 1], HoloPen.CYAN, 0.8);
            ink.hair(corners[i], corners[i + 1], corners[i], corners[i + 1] + corners[i + 3] * 10, HoloPen.CYAN, 0.8);
        }
        // The picture, when there is one, is laid over it.
        ink.text(TractorConsoleWords.say(view.watching() ? "no_picture" : "nothing"),
                screen.x() + screen.w() / 2.0, screen.y() + screen.h() / 2.0 - 4, HoloPen.DIM, Align.CENTRE, Size.KEY);
    }

    // ------------------------------------------------------------------------------------------ groups

    /** @return the first group shown, so that the picked one always is */
    static int firstRow(TractorConsoleLayout at, TractorConsoleView view) {
        return Math.max(0, Math.min(view.groups().size() - at.rowsShown(), view.group() - at.rowsShown() + 1));
    }

    private static void groups(HoloInk ink, TractorConsoleLayout at, TractorConsoleView view, double now,
            boolean calm, double mouseX, double mouseY) {
        int first = firstRow(at, view);
        int more = view.groups().size() - at.rowsShown();
        if (more > 0) {
            ink.text(TractorConsoleWords.say("more", more), at.groups().right() - 8, at.groups().y()
                    + (TractorConsoleLayout.HEAD - ink.height(Size.CAPTION)) / 2.0, HoloPen.DIM, Align.RIGHT,
                    Size.CAPTION);
        }
        if (view.groups().isEmpty()) {
            Box row = at.row(0);
            ink.text(TractorConsoleWords.say("no_groups"), row.x() + 4, middle(ink, row, Size.KEY), HoloPen.DIM,
                    Align.LEFT, Size.KEY);
        }
        for (int i = 0; i < Math.min(at.rowsShown(), view.groups().size()); i++) {
            Box row = at.row(i);
            group(ink, row, view, view.groups().get(first + i), first + i == view.group(),
                    row.holds(mouseX, mouseY), now, calm);
        }
    }

    private static void group(HoloInk ink, Box row, TractorConsoleView view, Group group, boolean picked, boolean hot,
            double now, boolean calm) {
        ink.additive();
        if (picked || hot) {
            ink.rect(row.x(), row.y(), row.right(), row.bottom(), ACCENT, picked ? 0.16 : 0.08);
        }
        if (picked) {
            ink.rect(row.x(), row.y(), row.x() + 2, row.bottom(), ACCENT, 1.0);
        }
        double y = middle(ink, row, Size.CAPTION);
        double right = row.right() - 4;
        ink.text(TractorConsoleWords.status(group.status(), group.seconds()), right, y, colour(group.status()),
                Align.RIGHT, Size.CAPTION);
        right -= ink.width(TractorConsoleWords.status(Status.CANT_HOLD, 0), Size.CAPTION) + 6;
        int extra = group.members().size() - MEMBERS_SHOWN;
        if (extra > 0) {
            ink.text(TractorConsoleWords.say("plus", extra), right, y, HoloPen.DIM, Align.RIGHT, Size.CAPTION);
        }
        right -= ink.width(TractorConsoleWords.say("plus", 88), Size.CAPTION) + 3;
        double x = right - MEMBERS_SHOWN * 11.0;
        for (int i = 0; i < Math.min(MEMBERS_SHOWN, group.members().size()); i++) {
            int place = group.members().get(i);
            if (place < view.tiles().size()) {
                TractorEmitterIcon.draw(ink, x + 5.5 + i * 11.0, row.y() + row.h() / 2.0, 4.8,
                        look(view.tiles().get(place)), now, calm);
            }
        }
        x -= 42;
        meter(ink, x, row.y() + 3, 36, 2.5, group.strain() / 20.0, 0.5, 0.75);
        meter(ink, x, row.y() + 7.5, 36, 2.5, group.heat() / 1000.0, WARNS, TRIPS);
        Component linked = TractorConsoleWords.say("of", group.linked(), group.total());
        ink.text(linked, x - 6, y, group.linked() == group.total() ? HoloPen.TEXT : HoloPen.AMBER, Align.RIGHT,
                Size.CAPTION);
        x -= 6 + ink.width(TractorConsoleWords.say("of", 88, 88), Size.CAPTION) + 5;
        ink.text(TractorConsoleWords.mode(group.mode()), x, y, HoloPen.INK, Align.RIGHT, Size.CAPTION);
        x -= ink.width(TractorConsoleWords.say("mode.release"), Size.CAPTION) + 6;
        ink.text(ink.fit(group.target(), x - row.x() - 6, Size.TEXT), row.x() + 6, middle(ink, row, Size.TEXT),
                picked ? HoloPen.WHITE : HoloPen.TEXT, Align.LEFT, Size.TEXT);
    }

    private static int colour(Status status) {
        return switch (status) {
            case NONE -> HoloPen.TEXT;
            case UNDER_CAP -> HoloPen.AMBER;
            case CANT_HOLD -> HoloPen.RED;
            case SYNC -> TractorEmitterIcon.BLUE;
        };
    }

    // ------------------------------------------------------------------------------------------ the picked group

    private static void card(HoloInk ink, Box box, TractorConsoleView view, double flash) {
        Group group = view.pickedGroup().orElse(null);
        double x = box.x() + 8;
        double right = box.right() - 8;
        if (group == null && view.aimedAt().isPresent()) {
            TractorAimCard.draw(ink, box, view, view.aimedAt().get(), flash);
            return;
        }
        if (group == null) {
            ink.text(TractorConsoleWords.say("pick"), box.x() + box.w() / 2.0, box.y() + box.h() / 2.0 - 4,
                    HoloPen.DIM, Align.CENTRE, Size.KEY);
            return;
        }
        Component status = TractorConsoleWords.status(group.status(), group.seconds());
        ink.text(status, right, box.y() + 6, colour(group.status()), Align.RIGHT, Size.TEXT);
        double room = right - ink.width(status, Size.TEXT) - 8 - x;
        ink.text(ink.fit(group.target(), room, Size.TEXT), x, box.y() + 6, HoloPen.WHITE, Align.LEFT, Size.TEXT);
        if (view.refusal().isPresent() && view.refusalIsForPicked()) {
            TractorAimCard.refused(ink, x, box.y() + 16, right - x, view.refusal().get(), Size.CAPTION, flash);
        } else {
            ink.text(TractorConsoleWords.linked(group), x, box.y() + 18, HoloPen.INK, Align.LEFT, Size.CAPTION);
            Component news = view.cameIn().isPresent() ? TractorConsoleWords.cameIn(view.cameIn().getAsInt())
                    : view.pickedTile().flatMap(Tile::fault).orElse(Component.empty());
            ink.text(news, right, box.y() + 18, view.cameIn().isPresent() ? HoloPen.GREEN : HoloPen.AMBER,
                    Align.RIGHT, Size.CAPTION);
        }
        double most = Math.max(1.0, Math.max(group.force(), group.need()) * 1.15);
        double enough = group.need() / most;
        gauge(ink, box, 31, "force", TractorConsoleWords.force(group.force(), group.need()), group.force() / most,
                group.force() < group.need() ? HoloPen.AMBER : TractorEmitterIcon.BLUE, enough, enough);
        double strain = group.strain() / 20.0;
        gauge(ink, box, 44, "strain.label", TractorConsoleWords.say("strain.of", group.strain()), strain,
                severity(strain, 0.5, 0.75), 0.5, 1.0);
        double heat = group.heat() / 1000.0;
        gauge(ink, box, 57, "heat", TractorConsoleWords.say("heat.of", group.heat()), heat,
                severity(heat, WARNS, TRIPS), WARNS, TRIPS);
    }

    private static void gauge(HoloInk ink, Box box, int down, String name, Component value, double part, int rgb,
            double mark, double limit) {
        double y = box.y() + down;
        double left = box.x() + 8 + ink.width(TractorConsoleWords.say("strain.label"), Size.CAPTION) + 6;
        double right = box.right() - 8 - ink.width(TractorConsoleWords.say("force.mn", "888.8", "888.8"), Size.KEY)
                - 6;
        ink.text(TractorConsoleWords.say(name), box.x() + 8, y + (8 - ink.height(Size.CAPTION)) / 2.0, HoloPen.DIM,
                Align.LEFT, Size.CAPTION);
        ink.text(value, box.right() - 8, y + (8 - ink.height(Size.KEY)) / 2.0, HoloPen.TEXT, Align.RIGHT, Size.KEY);
        ink.additive();
        int cells = 40;
        double cell = (right - left - (cells - 1)) / cells;
        for (int i = 0; i < cells; i++) {
            double from = left + i * (cell + 1.0);
            ink.rect(from, y + 1, from + cell, y + 7, rgb, i < Math.round(Math.min(1.0, part) * cells) ? 0.85 : 0.1);
        }
        for (double place : new double[] {mark, limit}) {
            double x = left + Math.min(1.0, place) * (right - left);
            ink.line(x, y - 0.5, x, y + 8.5, place == limit && limit != mark ? HoloPen.RED : HoloPen.WHITE, 0.8, 0.6);
        }
    }

    private static void meter(HoloInk ink, double x, double y, double w, double h, double part, double warns,
            double trips) {
        int rgb = severity(part, warns, trips);
        ink.rect(x, y, x + w, y + h, rgb, 0.13);
        ink.rect(x, y, x + w * Math.max(0.0, Math.min(1.0, part)), y + h, rgb, 0.9);
    }

    private static int severity(double part, double warns, double trips) {
        return part >= trips ? HoloPen.RED : part >= warns ? HoloPen.AMBER : TractorEmitterIcon.BLUE;
    }

    // ------------------------------------------------------------------------------------------ the emitters

    /** @return the first emitter of the page that shows */
    static int firstTile(TractorConsoleLayout at, TractorConsoleView view) {
        int pages = Math.max(1, (view.tiles().size() + at.tilesShown() - 1) / at.tilesShown());
        return Math.floorMod(view.page(), pages) * at.tilesShown();
    }

    private static void tiles(HoloInk ink, TractorConsoleLayout at, TractorConsoleView view, double now, boolean calm,
            double mouseX, double mouseY) {
        List<Tile> tiles = view.tiles();
        int first = firstTile(at, view);
        int last = Math.min(tiles.size(), first + at.tilesShown());
        if (tiles.isEmpty()) {
            ink.text(TractorConsoleWords.say("no_emitters"), at.tiles().x() + at.tiles().w() / 2.0,
                    at.tiles().y() + at.tiles().h() / 2.0, HoloPen.DIM, Align.CENTRE, Size.KEY);
            return;
        }
        if (tiles.size() > at.tilesShown()) {
            Box pager = at.pager();
            key(ink, pager, TractorConsoleWords.say("page", first + 1, last, tiles.size()), true, false,
                    pager.holds(mouseX, mouseY), ACCENT);
        }
        for (int i = first; i < last; i++) {
            Box box = at.tile(i - first);
            boolean member = view.pickedGroup().isPresent() && view.pickedGroup().get().members().contains(i);
            tile(ink, box, tiles.get(i), i == view.tile(), member, box.holds(mouseX, mouseY), now, calm);
        }
    }

    private static void tile(HoloInk ink, Box box, Tile tile, boolean picked, boolean member, boolean hot, double now,
            boolean calm) {
        double strain = tile.strain() / 20.0;
        int rgb = TractorEmitterIcon.colour(tile.phase(), strain);
        ink.additive();
        ink.rect(box.x(), box.y(), box.right(), box.bottom(), picked ? ACCENT : rgb, picked ? 0.14 : hot ? 0.1 : 0.05);
        frame(ink, box, picked ? ACCENT : rgb, picked ? 1.0 : member || hot ? 0.7 : 0.25);
        double r = Math.min(13.0, (box.h() - 12) / 2.0);
        double x = box.x() + 3 + r;
        TractorEmitterIcon.draw(ink, x, box.y() + 2 + r, r, look(tile), now, calm);
        double left = x + r + 4;
        double right = box.right() - 4;
        ink.text(TractorConsoleWords.say("emitter", tile.number()), left, box.y() + 4, HoloPen.WHITE, Align.LEFT,
                Size.TEXT);
        Component role = TractorConsoleWords.role(tile.role());
        ink.text(role, right, box.y() + 4 + (8 - ink.height(Size.CAPTION)) / 2.0,
                HoloPen.INK, Align.RIGHT, Size.CAPTION);
        meter(ink, left, box.y() + 16, right - left, 2.5, strain, 0.5, 0.75);
        meter(ink, left, box.y() + 21, right - left, 2.5, tile.heat() / 1000.0, WARNS, TRIPS);
        Component word = TractorConsoleWords.state(tile);
        Size size = ink.width(word, Size.KEY) <= box.w() - 8 ? Size.KEY : Size.CAPTION;
        ink.text(word, box.x() + 4, box.bottom() - 2 - (8 + ink.height(size)) / 2.0, rgb == TractorEmitterIcon.DEAD
                || rgb == TractorEmitterIcon.COLD ? HoloPen.DIM : rgb, Align.LEFT, size);
        ink.additive();
        if (tile.phase().timed()) {
            double part = Math.max(0.0, Math.min(1.0, tile.progress()));
            ink.rect(box.x(), box.bottom() - 1, box.x() + box.w() * part, box.bottom(), rgb, 1.0);
        }
    }

    private static TractorEmitterIcon.Look look(Tile tile) {
        return new TractorEmitterIcon.Look(tile.phase(), tile.progress(), tile.strain() / 20.0, tile.heat() / 1000.0);
    }

    // ------------------------------------------------------------------------------------------ keys

    private static void key(HoloInk ink, Box box, Component label, boolean live, boolean lit, boolean hot, int rgb) {
        int colour = live ? rgb : TractorEmitterIcon.DEAD;
        ink.additive();
        ink.rect(box.x(), box.y(), box.right(), box.bottom(), colour, lit ? 0.42 : live && hot ? 0.26 : 0.09);
        frame(ink, box, colour, lit || live && hot ? 1.0 : live ? 0.5 : 0.25);
        if (lit) {
            ink.rect(box.x() + 2, box.bottom() - 2, box.right() - 2, box.bottom() - 1, HoloPen.WHITE, 0.9);
        }
        ink.text(ink.fit(label, box.w() - 4, Size.KEY), box.x() + box.w() / 2.0, middle(ink, box, Size.KEY),
                lit ? HoloPen.WHITE : live ? HoloPen.TEXT : HoloPen.DIM, Align.CENTRE, Size.KEY);
    }

    private static void number(HoloInk ink, Box box, Component words) {
        ink.text(words, box.x() + box.w() / 2.0, middle(ink, box, Size.KEY), HoloPen.INK, Align.CENTRE, Size.KEY);
    }

    private static void frame(HoloInk ink, Box box, int rgb, double strength) {
        ink.hair(box.x(), box.y(), box.right(), box.y(), rgb, strength);
        ink.hair(box.right(), box.y(), box.right(), box.bottom(), rgb, strength);
        ink.hair(box.right(), box.bottom(), box.x(), box.bottom(), rgb, strength);
        ink.hair(box.x(), box.bottom(), box.x(), box.y(), rgb, strength);
    }

    private static double middle(HoloInk ink, Box box, Size size) {
        return box.y() + (box.h() - ink.height(size)) / 2.0;
    }
}
