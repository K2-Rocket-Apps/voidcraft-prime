package dev.voidcraft.client.gamepad;

import dev.voidcraft.client.gamepad.Pad.Action;
import dev.voidcraft.client.gamepad.Pad.Curve;
import dev.voidcraft.client.gamepad.Pad.Layout;
import dev.voidcraft.client.gamepad.Pad.Sample;
import dev.voidcraft.client.gamepad.Pad.Tune;
import java.io.IOException;
import java.nio.file.Files;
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
    private final EnumMap<Action, Integer> bindings = new EnumMap<>(Action.class);

    public Profile() {
        for (int i = 0; i < tunes.length; ++i) {
            tunes[i] = new Tune(i < 4 ? .16 : .05, .04, 1, false, Curve.LINEAR);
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
            out[i] = tune.apply(raw[sources[i]]);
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

    public static double stepDeadzone(double current) {
        int next = (int) Math.round(current * 100) + 5;
        return next > 45 ? 0 : next / 100.0;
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
        // Digital trigger bits follow their assigned axis. Name the physical cap the player has to press.
        int key = button(action);
        int physical = key >= 15 ? 11 + sources[key - 11] : key;
        return (layout == null ? device : layout).label(physical);
    }

    public void save(Path path) throws IOException {
        Properties p = new Properties();
        p.setProperty("cruise", Boolean.toString(cruise));
        p.setProperty("look", Boolean.toString(look));
        p.setProperty("tabletReady", Boolean.toString(tabletReady));
        p.setProperty("toggle", Boolean.toString(toggle));
        p.setProperty("strength", Integer.toString(strength));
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
        } catch (IOException | IllegalArgumentException unreadable) {
            return new Profile();
        }
    }
}
