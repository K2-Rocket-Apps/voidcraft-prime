package dev.voidcraft.client.personal;

/** Simulation runs at 20 Hz. Rendering samples the same interval without integrating a second time. */
public final class AxMotion {
    public record Pose(double x, double y, double z, double pitch, double yaw, double roll,
            double aim, double brace, double sprint, double walk, double kick, double reload) { }

    private static final class Spring {
        double before;
        double x;
        double velocity;

        // Analytic critically damped spring. Omega is in inverse ticks.
        void approach(double goal, double omega) {
            before = x;
            double decay = Math.exp(-omega);
            double delta = x - goal;
            double derivative = velocity + omega * delta;
            x = goal + (delta + derivative) * decay;
            velocity = (velocity - omega * derivative) * decay;
        }

        double sample(double t) {
            return before + (x - before) * t;
        }
    }

    private final Spring gait = new Spring();
    private final Spring run = new Spring();
    private final Spring brace = new Spring();
    private final Spring raise = new Spring();
    private final Spring crouch = new Spring();
    private final Spring lift = new Spring();
    private final Spring pan = new Spring();
    private final Spring tilt = new Spring();
    private boolean grounded = true;
    private double fall;
    private double previousPhase;
    private double phase;

    public void step(double distance, double dy, boolean ground, boolean sprint, boolean aiming,
            boolean sneaking, double yawDelta, double pitchDelta) {
        step(distance, dy, ground, sprint, aiming, sneaking, yawDelta, pitchDelta, false);
    }

    public void step(double distance, double dy, boolean ground, boolean sprint, boolean aiming,
            boolean sneaking, double yawDelta, double pitchDelta, boolean firing) {
        brace.approach(firing || aiming ? 1 : 0, 1.52);
        double pace = ground && distance < .8 ? Math.min(1, distance / .21) : 0;
        gait.approach(pace, .87);
        run.approach(sprint && !aiming ? pace : 0, .77);
        raise.approach(aiming ? 1 : 0, 1.18);
        crouch.approach(sneaking ? 1 : 0, .9);
        if (ground && !grounded) {
            lift.velocity -= Math.min(1.6, fall * 2.4);
        }
        fall = ground ? 0 : Math.max(fall, -dy);
        grounded = ground;
        lift.approach(ground ? 0 : clamp(-dy * 1.35, .65), .83);
        pan.approach(clamp(Math.IEEEremainder(yawDelta, 360) * .17, 2.6), 1.05);
        tilt.approach(clamp(pitchDelta * .15, 2.1), 1.05);
        previousPhase = phase;
        phase += pace * (.49 + .18 * run.x);
    }

    private static double clamp(double value, double max) {
        return Math.max(-max, Math.min(max, value));
    }

    public static double recoil(int mode, double age) {
        if (age < 0 || age > 34) {
            return 0;
        }
        double duration = switch (mode) {
            case 0 -> .65;
            case 1 -> 1.18;
            case 2 -> 1.6;
            default -> 1.75;
        };
        double magnitude = switch (mode) {
            case 0 -> .74;
            case 1 -> .94;
            case 2 -> .52;
            default -> 1.28;
        };
        double x = age / duration;
        return magnitude * x * Math.exp(1 - x);
    }

    public Pose pose(double t, double age, double kick, double vibration, double reload) {
        double aim = raise.sample(t);
        double steady = 1 - .79 * aim;
        double walk = gait.sample(t) * steady;
        double sprint = run.sample(t) * (1 - aim);
        double a = previousPhase + (phase - previousPhase) * t;
        double swing = Math.sin(a) * walk;
        double bob = Math.sin(2 * a - .7) * walk;
        double breath = Math.sin((age + t) * .103) * steady;
        double rise = lift.sample(t) * steady;
        double yaw = pan.sample(t) * steady;
        double pitch = tilt.sample(t) * steady;
        return new Pose(.012 * swing - .045 * sprint + .005 * yaw + .003 * breath,
                .006 * bob - .033 * sprint + .003 * breath + .037 * rise - .011 * crouch.sample(t)
                        - .069 * reload + .003 * vibration,
                .009 * Math.cos(a * 2) * walk + .035 * sprint + .068 * kick - .013 * aim,
                .58 * bob - 4.1 * sprint + .22 * breath + 2.4 * rise + pitch + 3.9 * kick
                        - 5.8 * reload + .35 * vibration,
                .9 * swing + 9.5 * sprint + yaw + .1 * breath,
                -.74 * swing - 10 * sprint - .65 * yaw - 14 * reload + .35 * kick,
                aim, brace.sample(t), sprint, walk, kick, reload);
    }
}
