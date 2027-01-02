package dev.voidcraft.client.gamepad;

import dev.voidcraft.contract.seat.SeatCommand;
import java.util.Locale;
import java.util.Objects;

/** GLFW's standard physical positions, independent of the letters printed on the caps. */
public final class Pad {
    public enum Layout {
        XBOX("A B X Y LB RB View Menu Guide LS RS ↑ → ↓ ← LT RT"),
        PS("× ○ □ △ L1 R1 Share Options PS L3 R3 ↑ → ↓ ← L2 R2"),
        SWITCH("B A Y X L R − + Home LS RS ↑ → ↓ ← ZL ZR");

        private final String[] labels;

        Layout(String labels) {
            this.labels = labels.split(" ");
        }

        public String label(int button) {
            return labels[button];
        }

        public static Layout detect(String name, String mapping) {
            String id = (name + " " + mapping).toLowerCase(Locale.ROOT);
            if (id.contains("switch") || id.contains("nintendo") || id.contains("pro controller")) {
                return SWITCH;
            }
            return id.contains("dual") || id.contains("playstation") || id.contains("ps4") || id.contains("ps5")
                    || id.contains("wireless controller") && !id.contains("xbox") ? PS : XBOX;
        }
    }

    public enum Curve {
        LINEAR, SMOOTH, AGGRESSIVE;

        public double shape(double value) {
            return switch (this) {
                case LINEAR -> value;
                case SMOOTH -> value * value * (3 - 2 * value);
                case AGGRESSIVE -> value * (2 - value);
            };
        }
    }

    public record Tune(double inner, double outer, double gain, boolean invert, Curve curve) {
        public Tune {
            if (!(inner >= 0 && inner <= .45 && outer >= 0 && outer <= .45 && gain >= .1 && gain <= 3)) {
                throw new IllegalArgumentException("Axis outside tuning range");
            }
            Objects.requireNonNull(curve);
        }

        public double apply(double raw) {
            if (!Double.isFinite(raw) || Math.abs(raw) <= inner) {
                return 0;
            }
            double t = Math.min(1, (Math.abs(raw) - inner) / (1 - inner - outer));
            return Math.copySign(Math.min(1, curve.shape(t) * gain), invert ? -raw : raw);
        }
    }

    // Scopes share physical controls, never bindings. IDs 15 and 16 are digital trigger thresholds.
    public enum Action {
        ACCEPT(0, 0), BACK(0, 1), SECONDARY(0, 2), TABLET(0, 3), PREVIOUS(0, 4), NEXT(0, 5),
        SETTINGS(0, 6), ORDERS(0, 7), TYPE(0, 9), AIM(0, 10), UP(0, 11), RIGHT(0, 12),
        DOWN(0, 13), LEFT(0, 14), ZOOM_OUT(0, 15), ZOOM_IN(0, 16),
        JUMP(1, 0), CROUCH(1, 1), DROP(1, 2), INVENTORY(1, 3), SLOT_LEFT(1, 4), SLOT_RIGHT(1, 5),
        WRIST(1, 6), PAUSE(1, 7), SPRINT(1, 9), CAMERA(1, 10), CHAT(1, 11), SWAP(1, 12),
        PICK(1, 13), GUIDE(1, 14), USE(1, 15), ATTACK(1, 16),
        FIRE(2, 0), STOP(2, 1), TORPEDO(2, 2), TARGET(2, 3), DESCEND(2, 4), LIFT(2, 5),
        WHEEL(2, 6), MENU(2, 7), BOOST(2, 9), CHASE(2, 10), DRIVE(2, 11), SHIELDS(2, 12),
        ALERTS(2, 13), COMMANDS(2, 14),
        TACTICAL_WHEEL(3, 4), TACTICAL_FIRE(3, 5);

        public final int scope;
        public final int button;

        Action(int scope, int button) {
            this.scope = scope;
            this.button = button;
        }
    }

    public record Sample(int buttons, double lx, double ly, double rx, double ry, double lt, double rt) {
        public static final Sample IDLE = new Sample(0, 0, 0, 0, 0, 0, 0);

        public boolean down(int button) {
            return (buttons & (1 << button)) != 0;
        }

        public boolean idle() {
            return buttons == 0 && lx == 0 && ly == 0 && rx == 0 && ry == 0 && lt == 0 && rt == 0;
        }
    }

    private int device = -1;
    private Object context;
    private boolean active;
    private int edges;
    /** Buttons seen down in a frame since the last tick: a quick tap must not fall between two ticks. */
    private int tapped;
    /** What was held when the context changed. It counts for nothing until it is let go. */
    private int stale;
    private boolean staleLeft;
    private boolean staleRight;
    private boolean staleTriggers;
    private Sample raw = Sample.IDLE;
    private Sample previous = Sample.IDLE;
    private double cruise;
    private boolean suspended;

    /**
     * A drawn frame between two ticks.
     *
     * @return what counts of it
     */
    public Sample frame(Sample now) {
        Sample counts = masked(now);
        tapped |= counts.buttons;
        return counts;
    }

    /**
     * One tick. What is held across a change of context stays behind until it is let go, each control by itself, so
     * that nothing chosen in one place acts in the next. A neutral pad never takes the prompts from the keyboard.
     *
     * @param id the device, negative for none
     * @param now what it reports
     * @param owner whose controls these are now
     * @param sticksCarry whether sticks already held go on working here, as they do when a walker closes a menu
     * @return whether the pad is what the player uses
     */
    public boolean update(int id, Sample now, Object owner, boolean sticksCarry) {
        boolean other = id < 0 || device != id;
        if (other || !Objects.equals(context, owner)) {
            if (other) {
                active = false;
            }
            device = id;
            context = owner;
            hold(now, !other && sticksCarry);
            previous = Sample.IDLE;
            clear();
        }
        edges = 0;
        raw = now;
        if (id < 0) {
            return false;
        }
        Sample current = masked(now);
        edges = (current.buttons | tapped) & ~previous.buttons;
        tapped = 0;
        active |= edges != 0 || !current.idle();
        if (current.idle()) {
            suspended = false;
        }
        previous = current;
        return active;
    }

    private void hold(Sample now, boolean sticksCarry) {
        stale = now.buttons;
        staleLeft = !sticksCarry;
        staleRight = !sticksCarry;
        staleTriggers = true;
        tapped = 0;
    }

    /** What counts of a report, and what has been let go since. */
    private Sample masked(Sample now) {
        stale &= now.buttons;
        staleLeft &= now.lx != 0 || now.ly != 0;
        staleRight &= now.rx != 0 || now.ry != 0;
        staleTriggers &= now.lt != 0 || now.rt != 0;
        return new Sample(now.buttons & ~stale, staleLeft ? 0 : now.lx, staleLeft ? 0 : now.ly,
                staleRight ? 0 : now.rx, staleRight ? 0 : now.ry, staleTriggers ? 0 : now.lt,
                staleTriggers ? 0 : now.rt);
    }

    /** What counts of the last tick's report. */
    public Sample current() {
        return previous;
    }

    /** @return whether anything was pressed since the last tick */
    public boolean pressedAny() {
        return edges != 0;
    }

    public boolean pressed(int button) {
        return (edges & (1 << button)) != 0;
    }

    public void keyboard() {
        active = false;
        hold(raw, false);
        previous = Sample.IDLE;
        edges = 0;
        clear();
    }

    public void clear() {
        cruise = 0;
    }

    /** A brake press is a separate physical edge even while autopilot supersedes latched cruise. */
    public static int flightKeys(SeatCommand.Stick stick, boolean braking) {
        return (stick.equals(SeatCommand.Stick.CENTRED) ? 0 : 1 << 24) | (braking ? 1 << 25 : 0);
    }

    public void suspendFlight() {
        clear();
        suspended = true;
    }

    public SeatCommand.Stick flight(Sample sample, Profile profile) {
        if (suspended) {
            suspended = !sample.idle();
            return SeatCommand.Stick.CENTRED;
        }
        double thrust = sample.rt - sample.lt;
        cruise = profile.cruise ? Math.max(-1, Math.min(1, cruise + thrust * .05)) : 0;
        double forward = profile.cruise ? cruise : thrust;
        if (sample.down(profile.button(Action.BOOST))) {
            forward = 1;
        }
        int vertical = (sample.down(profile.button(Action.LIFT)) ? 1 : 0)
                - (sample.down(profile.button(Action.DESCEND)) ? 1 : 0);
        return new SeatCommand.Stick(profile.look ? 0 : axis(-sample.rx), vertical * 127, axis(forward),
                axis(sample.ly), axis(-sample.lx), profile.look ? 0 : axis(sample.ry));
    }

    private static int axis(double value) {
        return (int) Math.round(Math.max(-1, Math.min(1, value)) * 127);
    }
}
