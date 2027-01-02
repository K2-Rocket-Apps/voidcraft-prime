package dev.voidcraft.client.gamepad;

import dev.voidcraft.client.gamepad.Pad.Action;
import dev.voidcraft.client.gamepad.Pad.Curve;
import dev.voidcraft.client.gamepad.Pad.Layout;
import dev.voidcraft.client.gamepad.Pad.Sample;
import dev.voidcraft.client.gamepad.Pad.Tune;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.EnumMap;
import java.util.Properties;

public final class Profile {
    public static final String[] AXES = {"Left X", "Left Y", "Right X", "Right Y", "Left trigger", "Right trigger"};
    public final Tune[] tunes = new Tune[AXES.length];
    public final int[] sources = {0, 1, 2, 3, 4, 5};
    public boolean cruise;
    public boolean look;
    public boolean toggle;
    public boolean tabletReady;
    public int strength = 65;
    public Layout layout;
    /** Degrees a second at a full push, across and up. */
    public int lookX = 210;
    public int lookY = 140;
    public boolean invertLook;
    /** Turn faster once the stick has been held at its rim. */
    public boolean boost = true;
    /** 0 follows the stick at once, 100 eases the most. */
    public int smoothing = 50;
    /** Percent of the menu cursor's usual speed. */
    public int cursor = 100;
    /** What the command wheel holds, eight to a page: names of key mappings, or of the pad's own commands. */
    public final String[] slots = WHEEL.clone();
    private static final String[] WHEEL = {
        "key.voidcraft.communicator_recall", "key.voidcraft.phaser.next_setting", "key.voidcraft.phaser.swap_cell",
        "key.voidcraft.sight_body", "key.voidcraft.warp_camera", "key.voidcraft.hud_density",
        "key.voidcraft.lumen_talk", "key.voidcraft.phaser.settings",
        "key.voidcraft.lumen", "key.voidcraft.plot_page", "pad.wrist", "pad.drop_stack",
        "pad.hide_hud", "pad.screenshot", "key.playerlist", "key.advancements",
        "key.voidcraft.helm.flight_view", "key.voidcraft.bug_recorder", "key.voidcraft.bug_recorder.mark",
        "key.voidcraft.performance.toggle", "key.voidcraft.performance.edit", "key.socialInteractions",
        "key.voidcraft.phaser.previous_setting", "pad.settings"};
    private final EnumMap<Action, Integer> bindings = new EnumMap<>(Action.class);

    public Profile() {
        for (int i = 0; i < tunes.length; ++i) {
            tunes[i] = new Tune(i < 4 ? .12 : .05, .04, 1, false, Curve.LINEAR);
        }
        for (Action action : Action.values()) {
            bindings.put(action, action.button);
        }
    }

    public Sample sample(int buttons, double[] raw) {
        return sample(buttons, raw, false);
    }

    public Sample sample(int buttons, double[] raw, boolean navigating) {
        double[] out = new double[6];
        for (int i = 0; i < out.length; ++i) {
            Tune tune = tunes[i];
            // Preserve the deadzones and stick assignments, but keep menu steps and sliders reachable.
            if (i < 4 && navigating) {
                tune = new Tune(tune.inner(), tune.outer(), 1, false, Curve.LINEAR);
            }
            double value = raw[sources[i]];
            if (i >= 4) {
                out[i] = tune.apply(value);
                continue;
            }
            // Round, not square: the dead zone is taken from how far the stick is pushed, and its way is kept.
            double push = Math.hypot(value, raw[sources[i ^ 1]]);
            out[i] = push > 0 && Double.isFinite(push) ? tune.apply(Math.min(1, push)) * value / push + 0.0 : 0;
        }
        // A low flight gain must never make a digital action (use, fire, zoom) unreachable.
        int digital = buttons;
        for (int trigger = 4; trigger <= 5; trigger++) {
            double pressure = raw[sources[trigger]];
            if (Double.isFinite(pressure) && pressure > Math.max(.45, tunes[trigger].inner())) {
                digital |= 1 << (11 + trigger);
            }
        }
        return new Sample(digital, out[0], out[1], out[2], out[3], out[4], out[5]);
    }

    // Tactical overrides the two UI traversal buttons. Remapping either must preserve the other UI actions.
    private static Action shared(Action action) {
        return switch (action) {
            case TACTICAL_WHEEL -> Action.PREVIOUS;
            case TACTICAL_FIRE -> Action.NEXT;
            default -> action;
        };
    }

    public int button(Action action) {
        return bindings.get(shared(action));
    }

    public void bind(Action action, int key) {
        action = shared(action);
        if (key < 0 || key > 16 || key == 8 || action.scope == 2 && key >= 15) {
            return;
        }
        for (Action other : Action.values()) {
            if (other.scope == action.scope && button(other) == key) {
                bindings.put(other, button(action));
                break;
            }
        }
        bindings.put(action, key);
    }

    public void axis(int index, int source) {
        if (source < 0 || source >= sources.length || (index < 4) != (source < 4)) {
            return;
        }
        for (int i = 0; i < sources.length; ++i) {
            if (sources[i] == source) {
                sources[i] = sources[index];
                sources[index] = source;
                return;
            }
        }
    }

    public String hint(Layout device, Action action, String keyboard) {
        if (device == null) {
            return keyboard;
        }
        return (layout == null ? device : layout).label(physical(action));
    }

    /** Digital trigger bits follow their assigned axis. This is the physical cap the player has to press. */
    public int physical(Action action) {
        int key = button(action);
        return key >= 15 ? 11 + sources[key - 11] : key;
    }

    public void save(Path path) throws IOException {
        Properties p = new Properties();
        p.setProperty("cruise", Boolean.toString(cruise));
        p.setProperty("look", Boolean.toString(look));
        p.setProperty("tabletReady", Boolean.toString(tabletReady));
        p.setProperty("toggle", Boolean.toString(toggle));
        p.setProperty("strength", Integer.toString(strength));
        p.setProperty("look.x", Integer.toString(lookX));
        p.setProperty("look.y", Integer.toString(lookY));
        p.setProperty("look.invert", Boolean.toString(invertLook));
        p.setProperty("look.boost", Boolean.toString(boost));
        p.setProperty("look.smoothing", Integer.toString(smoothing));
        p.setProperty("cursor", Integer.toString(cursor));
        for (int i = 0; i < slots.length; ++i) {
            p.setProperty("wheel." + i, slots[i]);
        }
        if (layout != null) {
            p.setProperty("layout", layout.name());
        }
        bindings.forEach((action, key) -> p.setProperty("button." + action, Integer.toString(button(action))));
        for (int i = 0; i < tunes.length; ++i) {
            Tune t = tunes[i];
            p.setProperty("axis." + i, sources[i] + "," + t.inner() + "," + t.outer() + "," + t.gain()
                    + "," + t.invert() + "," + t.curve());
        }
        Files.createDirectories(path.getParent());
        Path temp = Files.createTempFile(path.getParent(), "pad", ".tmp");
        try {
            try (var out = Files.newOutputStream(temp)) {
                p.store(out, "Voidcraft controller");
            }
            Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static int number(Properties p, String key, int usual, int least, int most) {
        return Math.min(most, Math.max(least, Integer.parseInt(p.getProperty(key, Integer.toString(usual)))));
    }

    public static Profile load(Path path) {
        Profile result = new Profile();
        Properties p = new Properties();
        try (var in = Files.newInputStream(path)) {
            p.load(in);
            result.cruise = Boolean.parseBoolean(p.getProperty("cruise"));
            result.look = Boolean.parseBoolean(p.getProperty("look"));
            result.tabletReady = Boolean.parseBoolean(p.getProperty("tabletReady"));
            result.toggle = Boolean.parseBoolean(p.getProperty("toggle"));
            result.strength = Math.min(100, Math.max(0, Integer.parseInt(p.getProperty("strength", "65"))));
            result.lookX = number(p, "look.x", result.lookX, 30, 600);
            result.lookY = number(p, "look.y", result.lookY, 30, 600);
            result.invertLook = Boolean.parseBoolean(p.getProperty("look.invert"));
            result.boost = Boolean.parseBoolean(p.getProperty("look.boost", "true"));
            result.smoothing = number(p, "look.smoothing", result.smoothing, 0, 100);
            result.cursor = number(p, "cursor", result.cursor, 25, 300);
            for (int i = 0; i < result.slots.length; ++i) {
                result.slots[i] = p.getProperty("wheel." + i, result.slots[i]);
            }
            if (p.containsKey("layout")) {
                result.layout = Layout.valueOf(p.getProperty("layout"));
            }
            for (Action a : Action.values()) {
                result.bind(a, Integer.parseInt(p.getProperty("button." + a, Integer.toString(a.button))));
            }
            for (int i = 0; i < result.tunes.length; ++i) {
                String[] row = p.getProperty("axis." + i, "").split(",");
                if (row.length == 6) {
                    result.axis(i, Integer.parseInt(row[0]));
                    result.tunes[i] = new Tune(Double.parseDouble(row[1]), Double.parseDouble(row[2]),
                            Double.parseDouble(row[3]), Boolean.parseBoolean(row[4]), Curve.valueOf(row[5]));
                }
            }
            return result;
        } catch (NoSuchFileException first) {
            return new Profile();
        } catch (IOException | IllegalArgumentException unreadable) {
            // Put aside, not lost: the next save would write over it.
            try {
                Files.move(path, path.resolveSibling(path.getFileName() + ".unreadable"),
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException held) {
                // It can't be moved either; the defaults still let the pad work.
            }
            return new Profile();
        }
    }
}
