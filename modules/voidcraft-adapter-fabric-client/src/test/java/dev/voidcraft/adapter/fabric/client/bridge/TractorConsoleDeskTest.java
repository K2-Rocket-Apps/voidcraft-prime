package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleDesk.Order;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Group;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Key;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Level;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Tile;
import dev.voidcraft.adapter.fabric.client.bridge.TractorHoloPage.Hit;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

/** What this seat picked on the Tractor console, and what its clicks and keys order. */
class TractorConsoleDeskTest {

    private static final int SHOWN = 6;

    private final TractorConsoleDesk desk = new TractorConsoleDesk();

    private static TractorConsoleView with(List<Group> groups, List<Tile> tiles) {
        TractorConsoleView v = TractorConsoleSamples.towLine();
        return new TractorConsoleView(v.level(), groups, groups.isEmpty() ? -1 : 0, tiles, -1, 0, v.blips(), v.cones(),
                v.mapRange(), v.strength(), v.length(), v.cameIn(), v.live(), v.lit(), true, true, false);
    }

    private static TractorConsoleView raw() {
        TractorConsoleView v = TractorConsoleSamples.towLine();
        return with(v.groups(), v.tiles());
    }

    private TractorConsoleView seen() {
        return desk.arrange(raw(), SHOWN);
    }

    private static String name(TractorConsoleView view) {
        return view.pickedGroup().orElseThrow().target().getString();
    }

    @Test
    @DisplayName("until the seat picks, the ship's own first group is the picked one and no emitter is")
    void nothingPicked() {
        assertEquals("Strake", name(seen()));
        assertEquals(-1, seen().tile());
        assertEquals(OptionalInt.empty(), desk.group());
    }

    @Test
    @DisplayName("a pick stays with its group and its emitter when the lists come in another order")
    void picksStay() {
        assertEquals(Optional.empty(), desk.take(new Hit.Held(1), seen(), SHOWN));
        assertEquals("Halcyon", name(seen()));
        assertEquals(Optional.empty(), desk.take(new Hit.Emitter(3), seen(), SHOWN));
        assertEquals(4, seen().pickedTile().orElseThrow().number());
        List<Group> groups = new ArrayList<>(raw().groups());
        Collections.reverse(groups);
        List<Tile> tiles = new ArrayList<>(raw().tiles());
        Collections.reverse(tiles);
        TractorConsoleView turned = desk.arrange(with(groups, tiles), SHOWN);
        assertEquals("Halcyon", name(turned));
        assertEquals(4, turned.pickedTile().orElseThrow().number());
        assertEquals(1, turned.page(), "the page with the picked emitter shows");
    }

    @Test
    @DisplayName("when the picked group or emitter is gone the console falls back to the ship's first, or to none")
    void picksGo() {
        desk.take(new Hit.Held(1), seen(), SHOWN);
        desk.take(new Hit.Emitter(3), seen(), SHOWN);
        TractorConsoleView less = desk.arrange(with(raw().groups().subList(0, 1), raw().tiles().subList(0, 2)), SHOWN);
        assertEquals("Strake", name(less));
        assertEquals(-1, less.tile());
        TractorConsoleView none = desk.arrange(with(List.of(), List.of()), SHOWN);
        assertEquals(-1, none.group());
        assertEquals(0, none.page());
    }

    @Test
    @DisplayName("an emitter picked twice is let go, and one of another group brings that group with it")
    void emitters() {
        desk.take(new Hit.Emitter(2), seen(), SHOWN);
        assertEquals("Halcyon", name(seen()));
        assertEquals(OptionalInt.of(3), desk.emitter());
        desk.take(new Hit.Emitter(2), seen(), SHOWN);
        assertEquals(OptionalInt.empty(), desk.emitter());
        assertEquals("Halcyon", name(seen()));
        desk.take(new Hit.Emitter(2), seen(), SHOWN);
        desk.take(new Hit.Held(0), seen(), SHOWN);
        assertEquals(-1, seen().tile(), "picking a group is picking all of it");
    }

    @Test
    @DisplayName("a key orders for the picked group and emitter; a level and a ship are ordered as themselves")
    void orders() {
        assertEquals(Optional.of(new Order.Press(Key.TOW, OptionalInt.of(1), OptionalInt.empty())),
                desk.take(new Hit.Pressed(Key.TOW), seen(), SHOWN));
        desk.take(new Hit.Emitter(3), seen(), SHOWN);
        assertEquals(Optional.of(new Order.Press(Key.ARM, OptionalInt.of(2), OptionalInt.of(4))),
                desk.take(new Hit.Pressed(Key.ARM), seen(), SHOWN));
        assertEquals(Optional.of(new Order.Raise(Level.CATCH)), desk.take(new Hit.Set(Level.CATCH), seen(), SHOWN));
        assertEquals(Optional.empty(), desk.take(new Hit.Set(Level.GROUP), seen(), SHOWN), "it is that already");
        assertEquals(Optional.of(new Order.Aim(2)), desk.take(new Hit.Ship(2), seen(), SHOWN));
    }

    @Test
    @DisplayName("a key that does nothing now orders nothing, however it is pressed")
    void deadKeys() {
        TractorConsoleView quiet = desk.arrange(TractorConsoleSamples.quiet(), SHOWN);
        for (Key key : Key.values()) {
            assertEquals(Optional.empty(), desk.take(new Hit.Pressed(key), quiet, SHOWN), key.name());
            TractorConsoleDesk.Hotkey hot = TractorConsoleDesk.hotkey(key);
            assertEquals(Optional.empty(), desk.key(hot.code(), hot.shift(), quiet, SHOWN), key.name());
        }
        assertFalse(desk.full());
    }

    @Test
    @DisplayName("the pages of emitters turn round, and a pick by keyboard turns to its page")
    void pages() {
        desk.take(new Hit.Page(), seen(), SHOWN);
        assertEquals(1, seen().page());
        desk.take(new Hit.Page(), seen(), SHOWN);
        assertEquals(0, seen().page());
        desk.take(new Hit.Emitter(5), seen(), SHOWN);
        desk.take(desk.key(GLFW.GLFW_KEY_RIGHT, false, seen(), SHOWN).orElseThrow(), seen(), SHOWN);
        assertEquals(7, seen().pickedTile().orElseThrow().number());
        assertEquals(1, seen().page());
        desk.take(new Hit.Page(), seen(), SHOWN);
        assertEquals(0, seen().page(), "the pager turns away from the picked emitter");
        assertEquals(7, seen().pickedTile().orElseThrow().number());
    }

    @Test
    @DisplayName("when the emitters no longer fill the page looked at, the last page there is shows")
    void fewerPages() {
        desk.take(new Hit.Page(), seen(), SHOWN);
        assertEquals(0, desk.arrange(with(raw().groups(), raw().tiles().subList(0, 2)), SHOWN).page());
    }

    @Test
    @DisplayName("every key of the console has a key of the keyboard, no two the same, and none the game closes it by")
    void hotkeys() {
        Set<TractorConsoleDesk.Hotkey> seen = new HashSet<>();
        for (Key key : Key.values()) {
            TractorConsoleDesk.Hotkey hot = TractorConsoleDesk.hotkey(key);
            assertTrue(seen.add(hot), key + " shares " + hot);
            assertFalse(hot.code() == GLFW.GLFW_KEY_E || hot.code() == GLFW.GLFW_KEY_ESCAPE, key.name());
            assertEquals(Optional.of(new Hit.Pressed(key)), desk.key(hot.code(), hot.shift(), seen(), SHOWN));
        }
        assertEquals(Optional.empty(), desk.key(GLFW.GLFW_KEY_E, false, seen(), SHOWN));
    }

    @Test
    @DisplayName("the arrows walk the groups and emitters and stop at the ends; a number picks one on the page shown")
    void walks() {
        assertEquals(Optional.of(new Hit.Held(1)), desk.key(GLFW.GLFW_KEY_DOWN, false, seen(), SHOWN));
        assertEquals(Optional.empty(), desk.key(GLFW.GLFW_KEY_UP, false, seen(), SHOWN));
        assertEquals(Optional.of(new Hit.Emitter(0)), desk.key(GLFW.GLFW_KEY_RIGHT, false, seen(), SHOWN));
        desk.take(new Hit.Held(1), seen(), SHOWN);
        assertEquals(Optional.empty(), desk.key(GLFW.GLFW_KEY_DOWN, false, seen(), SHOWN));
        desk.take(new Hit.Page(), seen(), SHOWN);
        assertEquals(Optional.of(new Hit.Emitter(7)), desk.key(GLFW.GLFW_KEY_2, false, seen(), SHOWN));
        assertEquals(Optional.empty(), desk.key(GLFW.GLFW_KEY_5, false, seen(), SHOWN), "ten emitters, four here");
        assertEquals(Optional.empty(), desk.key(GLFW.GLFW_KEY_7, false, seen(), SHOWN), "six to a page");
    }

    @Test
    @DisplayName("full screen is this seat's own: it orders nothing, and the way out of it comes before the console's")
    void fullScreen() {
        assertFalse(desk.back());
        assertEquals(Optional.empty(), desk.take(new Hit.Pressed(Key.FULL_SCREEN), seen(), SHOWN));
        assertTrue(desk.full());
        assertTrue(desk.back());
        assertFalse(desk.full());
        desk.take(new Hit.Pressed(Key.FULL_SCREEN), seen(), SHOWN);
        desk.arrange(TractorConsoleView.NO_SIGNAL, SHOWN);
        assertFalse(desk.full(), "with nothing to watch the console is back");
    }

    @Test
    @DisplayName("holding a key down steps the strength and the length on, and nothing else")
    void repeats() {
        for (Key key : Key.values()) {
            assertEquals(Set.of(Key.WEAKER, Key.STRONGER, Key.SHORTER, Key.LONGER).contains(key),
                    TractorConsoleDesk.repeats(new Hit.Pressed(key)), key.name());
        }
        assertFalse(TractorConsoleDesk.repeats(new Hit.Held(0)));
    }

    @Test
    @DisplayName("a key held since before the console opened orders nothing until it is let go and pressed again")
    void walkingIn() {
        TractorConsoleDesk desk = new TractorConsoleDesk();
        desk.alreadyDown(code -> code == GLFW.GLFW_KEY_W || code == GLFW.GLFW_KEY_LEFT);
        assertFalse(desk.pressed(GLFW.GLFW_KEY_W), "the game repeats a key that is held, and it is no new press");
        assertFalse(desk.pressed(GLFW.GLFW_KEY_LEFT));
        assertTrue(desk.pressed(GLFW.GLFW_KEY_A));
        assertFalse(desk.pressed(GLFW.GLFW_KEY_A));
        desk.released(GLFW.GLFW_KEY_W);
        assertTrue(desk.pressed(GLFW.GLFW_KEY_W));
    }

    @Test
    @DisplayName("every key of the console that is held when it opens is known to be")
    void walkingInOnAnyKey() {
        for (Key key : Key.values()) {
            TractorConsoleDesk desk = new TractorConsoleDesk();
            int code = TractorConsoleDesk.hotkey(key).code();
            desk.alreadyDown(any -> any == code);
            assertFalse(desk.pressed(code), key.name());
        }
    }

    @Test
    @DisplayName("what the mouse is on is explained in whole English words, a key with the key that presses it")
    void tips() {
        TractorConsoleView view = seen();
        for (Key key : Key.values()) {
            List<String> lines = tip(new Hit.Pressed(key), view);
            assertEquals(2, lines.size(), key.name());
            assertTrue(lines.get(0).endsWith("[" + TractorConsoleDesk.hotkey(key).words() + "]"), lines.get(0));
        }
        for (Level level : Level.values()) {
            assertEquals(2, tip(new Hit.Set(level), view).size());
        }
        assertEquals(List.of("T1 · STRAIN 14/20", "LEAD · TOW · HEAT 640 / 1000"), tip(new Hit.Emitter(0), view));
        TractorConsoleView wide = TractorConsoleSamples.widest();
        for (int i = 0; i < wide.tiles().size(); i++) {
            TractorEmitterPhase phase = wide.tiles().get(i).phase();
            boolean works = phase.beamOut() || phase == TractorEmitterPhase.BOOTING
                    || phase == TractorEmitterPhase.CHARGING;
            assertEquals(!works, tip(new Hit.Emitter(i), wide).contains("The line of sight was blocked"),
                    "why it last let go is not said of a beam that works: " + phase);
        }
        assertEquals(List.of("T9 · COLD", "HEAT 0 / 1000"), tip(new Hit.Emitter(8), view));
        assertEquals(List.of("Kestrel", "446 m · HOSTILE"), tip(new Hit.Ship(2), view));
    }

    private static List<String> tip(Hit hit, TractorConsoleView view) {
        List<String> lines = TractorConsoleWords.tip(hit, view).stream().map(EnglishWords::of).toList();
        lines.forEach(line -> assertFalse(line.contains("voidcraft.") || line.isBlank(), line));
        return lines;
    }

    @Test
    @DisplayName("the narrator is told the picked group in one line")
    void narration() {
        assertEquals("Strake, TOW, 2 of 2 emitters linked, strain 14 of 20, heat 640 of 1000",
                EnglishWords.of(TractorConsoleWords.narration(seen())));
        assertEquals("No ship held. Pick a target and a mode.",
                EnglishWords.of(TractorConsoleWords.narration(TractorConsoleSamples.quiet())));
        assertEquals("Target #2. 1 of 10 emitters reach.", EnglishWords.of(TractorConsoleWords.narration(
                TractorConsoleSamples.aimed(TractorConsoleSamples.idle(), "#2", 1, Optional.empty()))));
        assertEquals("No emitter faces her. Turn the ship.", EnglishWords.of(TractorConsoleWords.narration(
                TractorConsoleSamples.aimed(seen(), "#2", 0, Optional.of(Component.translatable(
                        "voidcraft.tactical.tractor.order.out_of_arc"))))));
        assertEquals("NO SIGNAL", EnglishWords.of(TractorConsoleWords.narration(TractorConsoleView.NO_SIGNAL)));
    }
}
