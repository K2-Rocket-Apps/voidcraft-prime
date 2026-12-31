package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.hull.HoldOwner;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * The drydock's clamps (Issue #340, ADR-0110 D9): a capital hull that a scenario built held still on her pylons stays
 * held, exactly as her build left her, until something pushes her.
 *
 * <p><b>Why.</b> The USS Tempest has a fifth of the Cosco's mass on the same six columns of packed ice, and a
 * released hull's rest on them is not the same twice. On a dedicated server that kept up she settled in 4 to 6
 * seconds, level to a third of a degree, and then slid: 0.7 m and 0.9 degrees over the next forty seconds, at up to
 * 20 mm/s, after {@link RestWatch} had called her at rest. On one that fell 646 ticks behind during the release she
 * did not come to rest in sixty seconds and stood pitched -1.4 and rolled -1.6 degrees, 4.8 m from where she was
 * built. That is what a client's integrated server, sharing four CPUs with a software renderer, does to her: the tour
 * found her pitched -1.4, rolled -1.7 and 4.9 m aside when it first flew her. A pylon of stone (friction 0.6) slid
 * her exactly as far as one of packed ice (0.02). Nothing found stops a free hull sliding on those columns, and a
 * briefing that names where her bridge, her airlocks and her consoles are is wrong by the time she has. So the
 * scenario stops asking the contact solver to hold a hull it holds badly: it does not let her go.
 *
 * <p><b>What it does.</b> {@link #engage} keeps the hold her streamed build gave her ({@link ScenarioStage#holdStill}),
 * so she stays where she was assembled: level, on her pylons, with the pose the briefing names.
 * {@link #beforeActuatorFrame} lets her go before the first P10 frame for her that carries a force or torque reaches
 * the physics bridge; {@link #observe} is a later backstop. Helm, autopilot, ENGAGE ALL and tractor pulls publish such
 * frames. Direct collisions and weapon damage do not pass through this observer. An ended run still observes P10
 * frames while its battlefield stands; without an actuator push, the hold lasts until the run is stopped and its
 * resources release every hold.
 *
 * <p><b>What it is not.</b> It is not applied to the Cosco, whose pylons hold her level without it (her rest pose is
 * pinned and unchanged). It changes no flight, hover or Helm behaviour: once she is let go she is the free body she
 * always was. It does not claim the contact solver was fixed: with {@code -Dvoidcraft.scenario.drydockClamp=off} the
 * Tempest is let go and left to rest as she was before, which is how the free rest is measured
 * ({@code scripts/capital-rest-pose.sh}). A failed run left standing for inspection has no monitor ticks, but its
 * P10 observer still frees her on an actuator push.
 */
final class DrydockClamp {

    /** The system property that, set to {@code off}, lets a clamped hull go and leaves her to rest freely. */
    static final String PROPERTY = "voidcraft.scenario.drydockClamp";

    /** A force of less than this, in newtons, pushes nothing: the Tempest weighs 2.5 billion. */
    static final double PUSH_NEWTONS = 1.0;

    /** A torque of less than this, in newton-metres, turns nothing. */
    static final double PUSH_NEWTON_METRES = 1.0;

    private final String shipName;
    private final Function<ShipKey, Optional<Wrench>> published;
    private ShipKey held;
    private long engagedTick;

    /**
     * @param shipName the ship's scenario name, for its beats
     * @param published the wrench the last actuator frame Voidcraft published for a ship carried, if any
     */
    DrydockClamp(String shipName, Function<ShipKey, Optional<Wrench>> published) {
        this.shipName = Objects.requireNonNull(shipName, "shipName");
        this.published = Objects.requireNonNull(published, "published");
    }

    /**
     * The clamp for a ship in this run, reading what the production propulsion system published.
     *
     * @param shipName the ship's scenario name
     * @param systems the production systems
     * @return the clamp
     */
    static DrydockClamp of(String shipName, ScenarioSystems systems) {
        return new DrydockClamp(shipName,
                ship -> systems.propulsion().lastPublishedFrame(ship).map(ActuatorFrame::wrench));
    }

    /** @return whether clamps are on: they are unless the server was started with the property set to {@code off} */
    static boolean enabled() {
        return !"off".equalsIgnoreCase(System.getProperty(PROPERTY, ""));
    }

    /**
     * Whether a wrench is a push on a ship: a force of at least a newton or a torque of at least a newton-metre.
     *
     * @param wrench what a frame carried
     * @return true when the ship would be moved or turned by it
     */
    static boolean pushes(Wrench wrench) {
        double force = Math.sqrt(square(wrench.forceNewtons().x()) + square(wrench.forceNewtons().y())
                + square(wrench.forceNewtons().z()));
        double torque = Math.sqrt(square(wrench.torqueNewtonMetres().x()) + square(wrench.torqueNewtonMetres().y())
                + square(wrench.torqueNewtonMetres().z()));
        return force >= PUSH_NEWTONS || torque >= PUSH_NEWTON_METRES;
    }

    private static double square(double value) {
        return value * value;
    }

    /**
     * Keeps a ship held, and says how she stands.
     *
     * @param run the run
     * @param ship the ship, already held still by her build
     * @param pose how she stands, empty when the engine could not be asked
     * @return what happened, in words for the beat
     */
    String engage(ScenarioRun run, ScenarioShip ship, Optional<RestPose> pose) {
        Objects.requireNonNull(run, "run");
        if (!run.context().stage().holdStill(ship.key(), HoldOwner.DRYDOCK, true)) {
            return "NOT HELD: the engine no longer had her";
        }
        // Transfer the hold without allowing one free physics frame between the two owners.
        run.context().stage().holdStill(ship.key(), HoldOwner.BUILD, false);
        held = ship.key();
        run.context().resources().hold(shipName + " drydock clamps", () -> {
            if (held != null) {
                run.context().stage().holdStill(held, HoldOwner.DRYDOCK, false);
                held = null;
            }
        });
        engagedTick = run.context().now().tick();
        if (pose.isEmpty()) {
            return "held on her drydock clamps, pose unavailable; the first thrust published for her lets her go";
        }
        String where = pose.map(p -> " (" + p + ")").orElse("");
        if (pose.isPresent() && !pose.get().isLevel()) {
            return String.format(Locale.ROOT, "held on her drydock clamps, but TILTED by %.2f deg%s, over the %.1f"
                    + " deg a level hull is allowed; the first thrust published for her lets her go",
                    pose.get().tiltDegrees(), where, RestPose.LEVEL_TOLERANCE_DEGREES);
        }
        return "held level on her drydock clamps" + where + " until the first thrust is published for her";
    }

    /** @return whether the clamps hold her now */
    boolean isHeld() {
        return held != null;
    }

    /**
     * Backstop for a published push observed after P10. Normal release precedes the P10 physics publish.
     *
     * @param run the run
     */
    void observe(ScenarioRun run) {
        if (held == null) {
            return;
        }
        Optional<Wrench> wrench = published.apply(held);
        if (wrench.isEmpty() || !pushes(wrench.get())) {
            return;
        }
        release(run);
    }

    /** Frees the hull before this P10 frame reaches the physics bridge, including a one-tick push. */
    void beforeActuatorFrame(ScenarioRun run, ActuatorFrame frame) {
        if (held != null && held.equals(frame.ship().ship()) && pushes(frame.wrench())) {
            release(run);
        }
    }

    private void release(ScenarioRun run) {
        ShipKey ship = held;
        held = null;
        boolean released = run.context().stage().holdStill(ship, HoldOwner.DRYDOCK, false);
        if (released) {
            // Issue #664 (B6): what she settles onto as the clamps open is the drydock's, not a crash.
            dev.voidcraft.bootstrap.collision.SoftContactGrants.supported(ship,
                    dev.voidcraft.model.collision.ContactAuthorization.Cause.DRYDOCK);
        }
        run.quietBeat(shipName + " let go by her drydock clamps after "
                + String.format(Locale.ROOT, "%.1f s", (run.context().now().tick() - engagedTick) / 20.0)
                + ": " + (released ? "the first thrust was published for her" : "the engine no longer had her"));
    }
}
