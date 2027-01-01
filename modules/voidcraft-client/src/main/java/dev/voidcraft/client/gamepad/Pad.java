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
    private boolean armed;
    private boolean active;
    private int edges;
    private Sample previous = Sample.IDLE;
    private double cruise;
    private boolean suspended;

    /** Disarm on ownership changes. Neutral reconnects never steal keyboard focus. */
    public boolean update(int id, Sample current, Object owner) {
        if (id < 0 || device != id || !Objects.equals(context, owner)) {
            if (id < 0 || device != id) {
                active = false;
            }
            device = id;
            context = owner;
            armed = false;
            clear();
        }
        edges = 0;
        if (id >= 0 && armed) {
            edges = current.buttons & ~previous.buttons;
            active |= !current.idle();
        } else {
            armed = id >= 0 && current.idle();
        }
        if (current.idle()) {
            suspended = false;
        }
        previous = current;
        return active && armed;
    }

    public boolean pressed(int button) {
        return (edges & (1 << button)) != 0;
    }

    public void keyboard() {
        active = false;
        armed = previous.idle();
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
