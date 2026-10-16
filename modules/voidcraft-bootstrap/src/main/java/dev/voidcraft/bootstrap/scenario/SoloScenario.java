package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.combat.ShipCombatRecord;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * {@code /voidcraftdev scenario solo} (ADR-0129, plan §8): one player, one Halcyon-class runabout and the sandbox's
 * shielded target drone off her bow.
 *
 * <p>Everything the player does goes through the Halcyon's one Conn seat and the ordinary station pipeline. The drone
 * is crewed by one scripted gunner at its own Tactical console (ADR-0058): it holds fire until somebody holds the
 * Halcyon's Conn, then fires its one turret every {@link #DRONE_FIRE_GAP_TICKS} ticks, at what it has designated or
 * along its bore, which is laid on her pad, so a pilot has hits to read on their own ship. The scenario decides when
 * the gunner presses the key; the production systems decide what happens.
 *
 * <p>The run ends on committed state: VICTORY when the drone's authoritative combat status (ADR-0121) leaves the
 * fight, DEFEAT when the Halcyon's does and stays out for {@link #REPAIR_WINDOW_TICKS} (or she is destroyed), and
 * UNDECIDED after {@link #MAX_TICKS}.
 */
public final class SoloScenario implements ScenarioDefinition {

    /** Blocks from the Halcyon's plate to the drone's, along her bow: inside a light phaser's reach. */
    static final int DRONE_RANGE = 72;
    /** How long the drone's gunner waits between presses once the Conn is taken. */
    static final int DRONE_FIRE_GAP_TICKS = 160;
    /** How long the Halcyon may be out of the fight before the run is lost. */
    static final int REPAIR_WINDOW_TICKS = 1_200;
    /** The longest a run is fought before it is called undecided. */
    static final int MAX_TICKS = 20 * 60 * 15;
    /** How long the fight's step runs before renewing itself. */
    static final int HOLD_TICKS = 5_000;
    /** How often the score is read. */
    static final int SCORE_PERIOD_TICKS = 10;

    @Override
    public String id() {
        return "solo";
    }

    @Override
    public String title() {
        return "SOLO";
    }

    @Override
    public String summary() {
        return "fly and fight the Halcyon from her one Conn seat against a target drone";
    }

    @Override
    public ArenaPlan arena() {
        return new ArenaPlan(-16, 16, -16, DRONE_RANGE + 10, 24);
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        CrewedShip halcyon = new CrewedShip(HalcyonHull.SHIP_NAME);
        CrewedShip drone = new CrewedShip(SandboxScenario.DRONE);
        SandboxScenario.Keeper keeper = new SandboxScenario.Keeper(HalcyonHull.SHIP_NAME,
                List.of(new SandboxScenario.AirlockSite("port airlock", HalcyonHull.AIRLOCK_CONTROLLER,
                        SandboxScenario.Zone::halcyon)));
        run.monitor(keeper::observe);
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());
        steps.addAll(HalcyonHull.build(halcyon, "", 0, 0));
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "drone-pad", r -> {
            BlockCell at = r.context().requireSite().cell(0, 1, DRONE_RANGE);
            return BlockRegion.between(new BlockCell(at.x() - 8, at.y() - 1, at.z() - 6),
                    new BlockCell(at.x() + 8, at.y() - 1, at.z() + 6));
        }));
        steps.addAll(ScenarioBuild.ship(ScenarioLifecycle.SETUP, SandboxScenario.DRONE,
                r -> r.context().requireSite().cell(0, 1, DRONE_RANGE), (r, ship) -> ship.plateCentre(),
                (r, ship) -> EndeavourHull.targetDrone(),
                ScenarioBuild.fitted(List.of(StationRoles.TACTICAL), PowerTypes.GENERATOR, 2,
                        ShieldEmitterTypes.EMITTER, 1, WeaponTypes.BEAM_MOUNT, 1)));
        steps.add(SandboxScenario.claims(HalcyonHull.SHIP_NAME));
        steps.add(keeper.find(halcyon));
        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "drone-gunner", drone,
                java.util.EnumSet.of(CombatSteps.Station.TACTICAL)));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "briefing", "tell the player where everything is",
                r -> r.beat("The Halcyon stands on her pad with the target drone " + DRONE_RANGE + " m off her bow."
                        + " Walk up to her port airlock and it cycles for you; sit in her Conn seat (right-click it)"
                        + " to fly and fight her. The drone opens fire once somebody holds her Conn.")));
        Fight fight = new Fight();
        // One step that renews itself before its timeout (as the sandbox's does), keeping the fight's own clock.
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "fight", "you to disable the drone from the Conn",
                HOLD_TICKS + 1, r -> fight.begin(r.elapsedTicks()), r -> {
                    StepOutcome outcome = fight.tick(r, halcyon, drone);
                    return outcome == StepOutcome.CONTINUE && r.stepElapsedTicks() >= HOLD_TICKS
                            ? StepOutcome.goTo("fight") : outcome;
                }, r -> "the drone still fights"));
        return steps;
    }

    /** The fight's running state. */
    private static final class Fight {
        long startedAt = Long.MIN_VALUE;
        long lastShot = Long.MIN_VALUE / 2;
        long outSince = Long.MIN_VALUE;
        boolean opened;
        int shots;

        void begin(long now) {
            if (startedAt == Long.MIN_VALUE) {
                startedAt = now;
            }
        }

        StepOutcome tick(ScenarioRun run, CrewedShip halcyon, CrewedShip drone) {
            ScenarioContext ctx = run.context();
            long now = run.elapsedTicks();
            ShipKey her = halcyon.ship(ctx).key();
            ShipKey target = drone.ship(ctx).key();
            if (now % SCORE_PERIOD_TICKS == 0) {
                Optional<StepOutcome> decided = score(run, her, target, now);
                if (decided.isPresent()) {
                    return decided.orElseThrow();
                }
            }
            if (!connHeld(ctx, her)) {
                return StepOutcome.CONTINUE;
            }
            if (!opened) {
                opened = true;
                run.beat("Somebody holds the Halcyon's Conn: the drone opens fire.");
            }
            if (now - lastShot >= DRONE_FIRE_GAP_TICKS) {
                lastShot = now;
                CrewSeat gunner = drone.gunner();
                Optional<ShipKey> held = ctx.crew().designated(gunner);
                if (held.isEmpty() || !held.orElseThrow().equals(her)) {
                    // The drone carries no sensor array of its own, so Next Target usually finds nothing; its turret
                    // is laid on the Halcyon's pad either way, and Fire then shoots along it, as a corvette's does.
                    run.note("drone " + ctx.crew().nextTarget(gunner).describe());
                }
                CrewAction press = ctx.crew().fire(gunner);
                if (press.refusedLocally().isEmpty()) {
                    shots++;
                }
                run.note("drone " + press.describe());
            }
            return StepOutcome.CONTINUE;
        }

        private Optional<StepOutcome> score(ScenarioRun run, ShipKey her, ShipKey target, long now) {
            ScenarioContext ctx = run.context();
            Optional<ShipCombatRecord> mine = ctx.systems().combat().record(her);
            ShipCombatStatus status = mine.map(ShipCombatRecord::status).orElse(ShipCombatStatus.OPERATIONAL);
            long seconds = (now - startedAt) / 20;
            if (status == ShipCombatStatus.DESTROYED) {
                run.outcome(String.format(Locale.ROOT, "DEFEAT: the Halcyon is destroyed after %d s (%s)", seconds,
                        mine.orElseThrow().cause().describe()));
                return Optional.of(StepOutcome.DONE);
            }
            Optional<ShipCombatRecord> theirs = ctx.systems().combat().record(target);
            boolean droneGone = !ctx.systems().directory().resolve(target).isAvailable();
            if (droneGone || theirs.map(record -> !record.status().inTheFight()).orElse(false)) {
                run.outcome(String.format(Locale.ROOT, "VICTORY: the drone is out of the fight after %d s (%s); it"
                        + " fired %d time(s)", seconds, droneGone ? "its hull is gone"
                        : theirs.orElseThrow().status() + ", " + theirs.orElseThrow().cause().describe(), shots));
                return Optional.of(StepOutcome.DONE);
            }
            if (status == ShipCombatStatus.MISSION_KILLED) {
                if (outSince == Long.MIN_VALUE) {
                    outSince = now;
                    // The pilot is told what she lost in one line; the equipment list behind it goes to the log
                    // and scenario status, where it does not cover the canopy.
                    dev.voidcraft.model.combat.CombatStatusCause cause = mine.orElseThrow().cause();
                    run.quietBeat("The Halcyon is OUT of the fight: " + cause.describe());
                    run.beat("The Halcyon is OUT of the fight (" + lostSummary(cause) + "). Stand up and repair"
                            + " her within " + REPAIR_WINDOW_TICKS / 20 + " s.");
                } else if (now - outSince >= REPAIR_WINDOW_TICKS) {
                    run.outcome(String.format(Locale.ROOT, "DEFEAT: the Halcyon was out of the fight for %d s (%s)",
                            REPAIR_WINDOW_TICKS / 20, mine.orElseThrow().cause().describe()));
                    return Optional.of(StepOutcome.DONE);
                }
            } else if (outSince != Long.MIN_VALUE) {
                outSince = Long.MIN_VALUE;
                run.beat("The Halcyon is BACK in the fight.");
            }
            if (now - startedAt >= MAX_TICKS) {
                run.outcome(String.format(Locale.ROOT, "UNDECIDED after %d s: the drone still fights", seconds));
                return Optional.of(StepOutcome.DONE);
            }
            return Optional.empty();
        }

        /** The capabilities a cause names as lost, in one short phrase. */
        private static String lostSummary(dev.voidcraft.model.combat.CombatStatusCause cause) {
            java.util.List<String> names = new java.util.ArrayList<>();
            for (dev.voidcraft.model.combat.CombatCapability capability
                    : dev.voidcraft.model.combat.CombatCapability.values()) {
                if (cause.lost().contains(capability)) {
                    names.add(capability.name().toLowerCase(Locale.ROOT));
                }
            }
            return names.isEmpty() ? cause.destruction().map(kind -> "destroyed").orElse("nothing named")
                    : String.join(", ", names) + " lost";
        }

        /** Whether anybody (a player at her seat, or a test's seat) holds a lease at the Halcyon's Conn. */
        private static boolean connHeld(ScenarioContext ctx, ShipKey her) {
            for (StationDescriptor conn : ctx.systems().stations().stationsOf(her, StationRoles.CONN)) {
                if (!ctx.systems().gateway().leasesAt(conn.id()).isEmpty()) {
                    return true;
                }
            }
            return false;
        }
    }
}
