package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Group;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Key;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Level;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Tile;
import dev.voidcraft.adapter.fabric.client.bridge.TractorHoloPage.Hit;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;
import org.lwjgl.glfw.GLFW;

/**
 * One seat at the Tractor console: which group and emitter it picked, which page of the emitters it looks at and
 * whether the live picture fills the glass, and what its clicks and keys order. Picks are kept by number, so they stay
 * with their group and emitter however the ship's lists come. Client-side, the seat's own; no GL and no network.
 */
final class TractorConsoleDesk {

    /** What the seat wants done. */
    sealed interface Order {
        /**
         * A key of the console.
         *
         * @param group the picked group's number
         * @param emitter the picked emitter's number, when the key is for it alone
         */
        record Press(Key key, OptionalInt group, OptionalInt emitter) implements Order {
        }

        /** How much the tractor computer does by itself from now on. */
        record Raise(Level level) implements Order {
        }

        /** A ship to make this seat's target, by her place in the view's list. */
        record Aim(int place) implements Order {
        }
    }

    /**
     * A key of the keyboard.
     *
     * @param code GLFW's
     * @param shift whether shift is held with it
     * @param words what is printed on it
     */
    record Hotkey(int code, boolean shift, String words) {
    }

    private OptionalInt group = OptionalInt.empty();
    private OptionalInt emitter = OptionalInt.empty();
    /** Where the picked emitter was in the ship's list. */
    private int place = -1;
    private int page;
    private boolean full;
    /** The keys that pick an emitter or a group. */
    private static final int[] WALKS = {GLFW.GLFW_KEY_UP, GLFW.GLFW_KEY_DOWN, GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_RIGHT,
        GLFW.GLFW_KEY_PAGE_DOWN, GLFW.GLFW_KEY_1, GLFW.GLFW_KEY_2, GLFW.GLFW_KEY_3, GLFW.GLFW_KEY_4, GLFW.GLFW_KEY_5,
        GLFW.GLFW_KEY_6, GLFW.GLFW_KEY_7, GLFW.GLFW_KEY_8, GLFW.GLFW_KEY_9};

    /** The keys that are down. */
    private final Set<Integer> down = new HashSet<>();

    static Hotkey hotkey(Key key) {
        return switch (key) {
            case HOLD -> new Hotkey(GLFW.GLFW_KEY_H, false, "H");
            case PULL -> new Hotkey(GLFW.GLFW_KEY_P, false, "P");
            case PUSH -> new Hotkey(GLFW.GLFW_KEY_U, false, "U");
            case TOW -> new Hotkey(GLFW.GLFW_KEY_W, false, "W");
            case DOCK -> new Hotkey(GLFW.GLFW_KEY_K, false, "K");
            // As at Tactical: T is the next target and R lets go.
            case RELEASE -> new Hotkey(GLFW.GLFW_KEY_R, false, "R");
            case RELEASE_ALL -> new Hotkey(GLFW.GLFW_KEY_R, true, "Shift+R");
            case NEXT_TARGET -> new Hotkey(GLFW.GLFW_KEY_T, false, "T");
            case DROP_TARGET -> new Hotkey(GLFW.GLFW_KEY_T, true, "Shift+T");
            case WEAKER -> new Hotkey(GLFW.GLFW_KEY_LEFT_BRACKET, false, "[");
            case STRONGER -> new Hotkey(GLFW.GLFW_KEY_RIGHT_BRACKET, false, "]");
            case SHORTER -> new Hotkey(GLFW.GLFW_KEY_COMMA, false, ",");
            case LONGER -> new Hotkey(GLFW.GLFW_KEY_PERIOD, false, ".");
            case ARM -> new Hotkey(GLFW.GLFW_KEY_A, false, "A");
            case DISARM -> new Hotkey(GLFW.GLFW_KEY_A, true, "Shift+A");
            case STAY_ARMED -> new Hotkey(GLFW.GLFW_KEY_S, false, "S");
            case AUTO_RELATCH -> new Hotkey(GLFW.GLFW_KEY_L, false, "L");
            case REPLAY -> new Hotkey(GLFW.GLFW_KEY_V, false, "V");
            case FULL_SCREEN -> new Hotkey(GLFW.GLFW_KEY_F, false, "F");
        };
    }

    /** @return the number of the group this seat picked itself, if it did */
    OptionalInt group() {
        return group;
    }

    /** @return the number of the emitter this seat picked, if it did */
    OptionalInt emitter() {
        return emitter;
    }

    /** @return whether the live picture fills the glass */
    boolean full() {
        return full;
    }

    /**
     * What the ship reports, with this seat's picks in it. A pick whose group or emitter is gone is forgotten.
     *
     * @param view what she reports; its group is the one to show a seat that picked none
     * @param shown how many emitters a page shows
     */
    TractorConsoleView arrange(TractorConsoleView view, int shown) {
        int row = group.isPresent() ? place(view.groups().size(),
                i -> view.groups().get(i).number() == group.getAsInt()) : -1;
        if (row < 0) {
            group = OptionalInt.empty();
            row = view.group();
        }
        int tile = emitter.isPresent() ? place(view.tiles().size(),
                i -> view.tiles().get(i).number() == emitter.getAsInt()) : -1;
        if (tile < 0) {
            emitter = OptionalInt.empty();
        } else if (tile != place) {
            // It moved in the list: the page goes with it.
            page = tile / shown;
        }
        place = tile;
        int pages = Math.max(1, (view.tiles().size() + shown - 1) / shown);
        page = Math.min(page, pages - 1);
        full &= view.signal() && view.watching();
        return new TractorConsoleView(view.level(), view.groups(), row, view.tiles(), tile, page, view.blips(),
                view.cones(), view.mapRange(), view.strength(), view.length(), view.cameIn(), view.live(), view.lit(),
                view.signal(), view.watching(), view.replay(), view.aimedAt(), view.reaching(), view.refusal(),
                view.emitters(), view.refusalCount());
    }

    private static int place(int size, IntPredicate is) {
        for (int i = 0; i < size; i++) {
            if (is.test(i)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Does what a click or a key was for.
     *
     * @param view the view it was made on, from {@link #arrange}
     * @return what the ship has to be told, if anything
     */
    Optional<Order> take(Hit hit, TractorConsoleView view, int shown) {
        if (hit instanceof Hit.Pressed pressed) {
            return press(pressed.key(), view);
        }
        if (hit instanceof Hit.Set set) {
            return set.level() == view.level() ? Optional.empty() : Optional.of(new Order.Raise(set.level()));
        }
        if (hit instanceof Hit.Ship ship) {
            return Optional.of(new Order.Aim(ship.place()));
        }
        if (hit instanceof Hit.Held held) {
            group = OptionalInt.of(view.groups().get(held.place()).number());
            emitter = OptionalInt.empty();
        } else if (hit instanceof Hit.Emitter one) {
            pick(one.place(), view, shown);
        } else {
            page = (page + 1) % Math.max(1, (view.tiles().size() + shown - 1) / shown);
        }
        return Optional.empty();
    }

    private Optional<Order> press(Key key, TractorConsoleView view) {
        if (!view.live().contains(key)) {
            return Optional.empty();
        }
        if (key == Key.FULL_SCREEN) {
            full = !full;
            return Optional.empty();
        }
        Optional<Group> of = view.pickedGroup();
        return Optional.of(new Order.Press(key,
                of.isPresent() ? OptionalInt.of(of.get().number()) : OptionalInt.empty(), emitter));
    }

    private void pick(int place, TractorConsoleView view, int shown) {
        Tile tile = view.tiles().get(place);
        if (emitter.isPresent() && emitter.getAsInt() == tile.number()) {
            emitter = OptionalInt.empty();
            return;
        }
        emitter = OptionalInt.of(tile.number());
        this.place = place;
        page = place / shown;
        List<Group> groups = view.groups();
        int of = place(groups.size(), i -> groups.get(i).members().contains(place));
        if (of >= 0) {
            group = OptionalInt.of(groups.get(of).number());
        }
    }

    /**
     * What a key of the keyboard is for.
     *
     * @return the same as a click there, or nothing for a key that is not the console's or does nothing now
     */
    Optional<Hit> key(int code, boolean shift, TractorConsoleView view, int shown) {
        for (Key key : Key.values()) {
            Hotkey hot = hotkey(key);
            if (hot.code() == code && hot.shift() == shift) {
                return view.live().contains(key) ? Optional.of(new Hit.Pressed(key)) : Optional.empty();
            }
        }
        int groups = view.groups().size();
        int tiles = view.tiles().size();
        return switch (code) {
            case GLFW.GLFW_KEY_DOWN -> view.group() + 1 < groups ? Optional.of(new Hit.Held(view.group() + 1))
                    : Optional.empty();
            case GLFW.GLFW_KEY_UP -> view.group() > 0 ? Optional.of(new Hit.Held(view.group() - 1))
                    : Optional.empty();
            case GLFW.GLFW_KEY_RIGHT -> view.tile() + 1 < tiles ? Optional.of(new Hit.Emitter(view.tile() + 1))
                    : Optional.empty();
            case GLFW.GLFW_KEY_LEFT -> view.tile() > 0 ? Optional.of(new Hit.Emitter(view.tile() - 1))
                    : Optional.empty();
            case GLFW.GLFW_KEY_PAGE_DOWN -> tiles > shown ? Optional.of(new Hit.Page()) : Optional.empty();
            default -> {
                int nth = code - GLFW.GLFW_KEY_1;
                int place = view.page() * shown + nth;
                yield nth >= 0 && nth < Math.min(9, shown) && place < tiles ? Optional.of(new Hit.Emitter(place))
                        : Optional.empty();
            }
        };
    }

    /**
     * The console opens: a key that was held on the way to it, as one walks with W, orders nothing before it is let go.
     *
     * @param is whether a key is down now
     */
    void alreadyDown(IntPredicate is) {
        IntStream.concat(IntStream.of(WALKS), Arrays.stream(Key.values()).mapToInt(key -> hotkey(key).code()))
                .filter(is).forEach(down::add);
    }

    /** @return whether that is a new press, and not the game repeating one */
    boolean pressed(int code) {
        return down.add(code);
    }

    void released(int code) {
        down.remove(code);
    }

    /** @return whether holding its key down does it again and again */
    static boolean repeats(Hit hit) {
        return hit instanceof Hit.Pressed pressed && switch (pressed.key()) {
            case WEAKER, STRONGER, SHORTER, LONGER -> true;
            default -> false;
        };
    }

    /** One step back out. @return whether there was one, so that the console itself stays open */
    boolean back() {
        boolean was = full;
        full = false;
        return was;
    }
}
