package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.application.scenario.ScenarioStageException;
import dev.voidcraft.bootstrap.devcommand.DevCascadeHull;
import dev.voidcraft.model.helm.DimensionGravity;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * {@code /voidcraftdev scenario ambush}: one patrol ship, two raiders, two bearings.
 *
 * <p>The <i>Warden</i> — the <i>Resolute</i>'s fitted cascade hull in its patrol fit
 * ({@link ScenarioHulls#patrolWarship}) — is on patrol when two
 * raiders open fire at once: <i>Raider A</i> on her starboard beam, whose spinal mount stands on the
 * line to her Deck 6, and <i>Raider B</i> off her starboard quarter, 28 degrees round, whose guided
 * rounds have to turn in. Her array plots both. Her gunner takes A first, then changes target to B and fights it
 * until B's plant is gone, its array is dark and its Launch key is refused for want of a
 * designation, while both raiders keep firing and several rounds are in the air at once.
 *
 * <p>B's port face stands between her plant and the Warden's tube. A torpedo meets a charged face at its bubble
 * (ADR-0108), and the tube's 100-tick cooldown against a collapsed face's 200-tick recovery would land every
 * second round on the tick the face comes back. So, as in the dogfight, each salvo at B is her spinal mount's
 * beam, which knocks the face down, then the torpedo, which goes through to the hull. Her mount looks along her
 * starboard beam, at A, so before each salvo her pilot turns her onto B with the Helm's yaw keys on her own
 * thrusters ({@link CombatSteps#bearOn}); the raiders go on firing while she turns, her damage control goes on
 * mending what they cut ({@link CombatSteps#damageControl}), and if she cannot come round the scenario says why.
 * None of her thrusters bears her weight, so it is fought in {@code voidcraft:space} ({@link #settle}), as the
 * Fleet Battle is.
 *
 * <p>What this proves over the dogfight is the multi-contact path: two contacts in one seat's
 * knowledge, a designation cycled between them with Next Target, two attackers' hits committed
 * against one hull, and more than one round in flight at a time.
 */
public final class AmbushScenario implements ScenarioDefinition {

    static final String WARDEN = "Warden";
    static final String RAIDER_A = "Raider A";
    static final String RAIDER_B = "Raider B";

    /**
     * Raider B's bearing off the beam, toward the stern. Inside the survey array's 70-degree arc on
     * both ships, and inside a torpedo's turning envelope at this range: a round leaves the Warden's
     * starboard-facing tube and has to come round 28 degrees to reach B, and at 190 m it can.
     */
    static final double RAIDER_B_BEARING = 28.0;

    /** How many salvos the Warden fires at B before the scenario calls it undecided. */
    static final int MAX_SALVOS_AT_B = 6;

    /** A raider that has not pressed Launch during the turn yet. */
    private static final long NEVER = -1L;

    @Override
    public String id() {
        return "ambush";
    }

    @Override
    public String title() {
        return "AMBUSH";
    }

    @Override
    public String summary() {
        return "two raiders ambush the patrol ship Warden from two bearings; she changes target and disables one";
    }

    /**
     * Where the ambush is fought: in {@code voidcraft:space}, as the Fleet Battle is (ADR-0124), wherever it is
     * asked for. Before each salvo at Raider B the Warden turns on her own thrusters, and none of them bears her
     * weight, so on a pad under gravity the pad holds her: on 2026-12-29 her 1.93 MN m of yaw torque turned her
     * 1,960 t not at all on her ice pad, and at 3.2 degrees a second in space. An ambush asked for where a ship has
     * weight is staged in space at the same x, y and z, and the player who asked is carried there to watch
     * ({@link #carryToTheFight}).
     */
    @Override
    public ScenarioStartRequest settle(ScenarioStartRequest request) {
        if (DimensionGravity.metresPerSecondSquared(request.dimension()) == 0.0) {
            return request;
        }
        return new ScenarioStartRequest(DimensionGravity.SPACE, request.origin(), request.yawDegrees(),
                request.player(), request.size(), request.ship(), request.cast());
    }

    /**
     * Carries the player who asked from another dimension to the point they asked from, in the fight's, facing the
     * Warden; they are already a Creative observer, so they float there. {@code scenario stop} puts them back where
     * they stood. A player already there, the console and a player offline are left alone.
     */
    private static ScenarioStep carryToTheFight(CrewedShip warden) {
        return ScenarioStep.act(ScenarioLifecycle.SETUP, "carry-to-the-fight", "carry the player to the fight", run -> {
            ScenarioContext ctx = run.context();
            Optional<UUID> asker = ctx.request().player();
            DimensionKey fought = ctx.requireSite().dimension();
            if (asker.isEmpty() || ctx.stage().observerPosition(asker.orElseThrow(), fought).isPresent()) {
                return;
            }
            WorldPoint feet = ctx.request().origin();
            WorldPoint toward = new ScenarioReadouts(ctx.systems()).frame(warden.ship(ctx))
                    .map(frame -> frame.worldAnchor()).orElse(feet);
            Optional<ScenarioStage.ObserverSnapshot> before =
                    ctx.stage().boardPlayerAcross(asker.orElseThrow(), fought, feet, toward);
            if (before.isEmpty()) {
                return;
            }
            ctx.resources().hold("the player, carried to the fight in " + fought, () -> {
                if (!ctx.stage().returnPlayerAcross(before.orElseThrow())) {
                    throw new ScenarioStageException("the player is offline; they will be put back where they stood"
                            + " when they rejoin");
                }
            });
            run.beat("The ambush is fought in " + fought + ", as the Fleet Battle is: the Warden turns onto Raider B"
                    + " on her own thrusters, and on a pad under gravity she cannot. You were carried there to watch,"
                    + " where you stood; /voidcraftdev scenario stop puts you back.");
        });
    }

    @Override
    public ArenaPlan arena() {
        return new ArenaPlan(-216, 14, -120, 40, 48);
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        CrewedShip warden = new CrewedShip(WARDEN);
        CrewedShip raiderA = new CrewedShip(RAIDER_A);
        CrewedShip raiderB = new CrewedShip(RAIDER_B);
        run.monitor(CombatSteps.narrator(warden, true));
        run.monitor(CombatSteps.narrator(raiderA, true));
        run.monitor(CombatSteps.narrator(raiderB, true));
        // The most rounds in the air at once, from any ship, read from the projectile registry.
        int[] peakInFlight = {0};
        run.monitor(r -> {
            if (r.lifecycle() != ScenarioLifecycle.RUNNING) {
                return;
            }
            ScenarioReadouts read = new ScenarioReadouts(r.context().systems());
            int flying = 0;
            for (ScenarioShip ship : r.context().ships()) {
                flying += read.rounds(ship.key()).size();
            }
            peakInFlight[0] = Math.max(peakInFlight[0], flying);
        });
        String[] proof = {""};
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());
        steps.addAll(DogfightScenario.warship(ScenarioLifecycle.SETUP, WARDEN,
                r -> r.context().requireSite().cell(0, 1, 0), 10, ScenarioHulls::patrolWarship));
        steps.add(carryToTheFight(warden));
        steps.addAll(DogfightScenario.raider(ScenarioLifecycle.SETUP, RAIDER_A, WARDEN, 0.0));
        steps.addAll(DogfightScenario.raider(ScenarioLifecycle.SETUP, RAIDER_B, WARDEN, RAIDER_B_BEARING));
        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "warden-board", warden,
                EnumSet.allOf(CombatSteps.Station.class)));
        for (CrewedShip raider : List.of(raiderA, raiderB)) {
            String key = raider == raiderA ? "raider-a" : "raider-b";
            steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, key + "-board", raider,
                    EnumSet.of(CombatSteps.Station.TACTICAL, CombatSteps.Station.ENGINEERING)));
            steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, key + "-cores", raider,
                    DogfightScenario.CORE_CAP_WATTS));
        }
        steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, "warden-cores", warden,
                DogfightScenario.CORE_CAP_WATTS));
        steps.add(CombatSteps.claims(ScenarioLifecycle.SETUP, "claims", List.of(warden), List.of(raiderA, raiderB)));

        // Both raiders find the Warden, and she finds both of them.
        steps.add(CombatSteps.awaitContact("warden-sees-a", warden, raiderA, ScanTier.DEEP));
        steps.add(CombatSteps.awaitContact("warden-sees-b", warden, raiderB, ScanTier.BETTER));
        for (CrewedShip raider : List.of(raiderA, raiderB)) {
            String key = raider == raiderA ? "raider-a" : "raider-b";
            steps.add(CombatSteps.awaitContact(key + "-sensors", raider, warden, ScanTier.DEEP));
            steps.add(CombatSteps.designate(key + "-designate", raider, warden));
            steps.add(CombatSteps.awaitLock(key + "-lock", raider, warden));
        }

        // The ambush: both raiders fire at once, from two bearings.
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "ambush", "announce the ambush",
                r -> r.beat("AMBUSH: Raider A on the starboard beam and Raider B off the starboard quarter"
                        + " open fire together")));
        steps.add(CombatSteps.salvo("ambush-a-torpedo", raiderA, warden));
        steps.add(CombatSteps.salvo("ambush-b-torpedo", raiderB, warden));
        steps.add(CombatSteps.fire("ambush-a-beam", raiderA, warden));
        steps.add(CombatSteps.awaitRounds("ambush-lands", warden, List.of(raiderA, raiderB)));
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "ambush-proof",
                "check both raiders' hits committed on the Warden, with rounds in the air together", r -> {
                    ScenarioContext ctx = r.context();
                    String a = struck(ctx, warden, raiderA);
                    String b = struck(ctx, warden, raiderB);
                    if (a.isEmpty() || b.isEmpty()) {
                        throw new ScenarioException("the ambush did not land from both bearings: Raider A "
                                + (a.isEmpty() ? "committed no hit" : a) + ", Raider B "
                                + (b.isEmpty() ? "committed no hit" : b));
                    }
                    if (peakInFlight[0] < 2) {
                        throw new ScenarioException("never more than " + peakInFlight[0] + " round in flight at once");
                    }
                    proof[0] = "Warden hit by Raider A (" + a + ") and Raider B (" + b + "), " + peakInFlight[0]
                            + " rounds in flight at once";
                    r.beat("AMBUSH LANDED: " + proof[0]);
                }));

        // The Warden answers A first.
        steps.add(CombatSteps.designate("warden-designate-a", warden, raiderA));
        steps.add(CombatSteps.awaitLock("warden-lock-a", warden, raiderA));
        steps.add(CombatSteps.fire("warden-beam-a", warden, raiderA));
        steps.add(CombatSteps.launch("warden-torpedo-a", warden, raiderA));

        // Damage control keeps her fighting if the ambush cut anything.
        steps.add(CombatSteps.repair("warden-damage-control", warden,
                EnumSet.of(RepairKind.CONDUIT, RepairKind.COMPONENT), DevCascadeHull.CRITICAL_CONDUIT_CELL, 8));

        // Target change: B, while both raiders keep firing.
        steps.add(CombatSteps.designate("warden-designate-b", warden, raiderB));
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "target-change", "announce the target change",
                r -> r.beat("Warden: TARGET CHANGE - Raider A to Raider B")));
        steps.add(CombatSteps.awaitLock("warden-lock-b", warden, raiderB));
        int[] salvos = {0};
        CombatSteps.Impact[] beforeSalvos = new CombatSteps.Impact[1];
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "salvo-at-b", "count the salvos at B", r -> {
            salvos[0]++;
            ScenarioReadouts read = new ScenarioReadouts(r.context().systems());
            dev.voidcraft.model.ship.ShipKey b = raiderB.ship(r.context()).key();
            if (salvos[0] == 1) {
                beforeSalvos[0] = CombatSteps.Impact.read(read, b);
            }
            if (salvos[0] > MAX_SALVOS_AT_B) {
                double range = CombatSteps.bearing(r.context(), warden, raiderB)
                        .map(CombatSteps.Bearing::rangeMetres).orElse(Double.NaN);
                throw new ScenarioException("Raider B still has power after " + MAX_SALVOS_AT_B + " salvos: "
                        + stillPowered(beforeSalvos[0], CombatSteps.Impact.read(read, b), read.generators(b).size(),
                                read.speed(warden.ship(r.context())), range));
            }
            r.beat("Warden: salvo " + salvos[0] + " at Raider B");
        }));
        // B stands 28 degrees round from the beam her spinal mount looks along, so she turns onto B with her own
        // Helm, and holds her there each salvo, while both raiders go on firing. Then the dogfight's volley: the
        // beam brings B's face down and the torpedo follows it in.
        // When each raider last pressed Launch here; NEVER until the first. (A Long.MIN_VALUE "never" overflowed in
        // the subtraction below, so the raiders never fired while she turned: review finding 1, 2026-12-29.)
        long[] raiderPressedAt = {NEVER, NEVER};
        // Her damage control goes on working while she turns: the raiders' torpedoes come through her starboard
        // face, steer at her centre of mass, which her main engines are level with, and cut the conduits that feed
        // her thrusters. A crew that stood by while that happened left her with no main engine and her manoeuvring
        // thrusters starved, coasting past the line (review finding 1, ENGINE_MASSES). It mends conduits and
        // components; a lost thruster is not rebuilt, since a rebuilt block comes back without its facing.
        java.util.function.Consumer<ScenarioRun> underFire = CombatSteps.damageControl(warden,
                task -> task.kind() == RepairKind.CONDUIT || task.kind() == RepairKind.COMPONENT,
                DevCascadeHull.CRITICAL_CONDUIT_CELL);
        steps.add(CombatSteps.bearOn("warden-bears-on-b", warden, raiderB, r -> {
            underFire.accept(r);
            ScenarioContext ctx = r.context();
            ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
            List<CrewedShip> raiders = List.of(raiderA, raiderB);
            for (int i = 0; i < raiders.size(); i++) {
                CrewedShip raider = raiders.get(i);
                dev.voidcraft.model.ship.ShipKey key = raider.ship(ctx).key();
                boolean ready = raider.launcher(ctx).map(tube -> read.launcherReady(key, tube)).orElse(false)
                        && read.roundsLoaded(key) > 0;
                if (ready && !CombatSteps.dark(ctx, raider)
                        && (raiderPressedAt[i] == NEVER || r.elapsedTicks() - raiderPressedAt[i] >= 20)) {
                    raiderPressedAt[i] = r.elapsedTicks();
                    r.note(ctx.crew().launch(raider.gunner()).describe());
                }
            }
        }));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "raiders-answer", "the raiders to answer while they can",
                1, r -> {
                    ScenarioContext ctx = r.context();
                    for (CrewedShip raider : List.of(raiderA, raiderB)) {
                        if (!CombatSteps.dark(ctx, raider)) {
                            CrewAction press = ctx.crew().launch(raider.gunner());
                            r.note(press.describe());
                        }
                    }
                }, r -> StepOutcome.DONE, r -> ""));
        steps.add(CombatSteps.fire("warden-beam-b", warden, raiderB));
        steps.add(CombatSteps.salvo("warden-torpedo-b", warden, raiderB));
        steps.add(CombatSteps.awaitRounds("salvo-lands", raiderB, List.of(warden, raiderA, raiderB)));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "salvo-assess", "Raider B's power to settle", 200,
                r -> diagnoseAim(r, warden, raiderB, salvos[0]),
                r -> {
                    if (CombatSteps.dark(r.context(), raiderB)) {
                        return StepOutcome.DONE;
                    }
                    return r.stepElapsedTicks() < 40 ? StepOutcome.CONTINUE : StepOutcome.goTo("salvo-at-b");
                },
                r -> ""));
        steps.add(CombatSteps.awaitDisabled("outcome", raiderB, warden));
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "outcome-proof", "add the ambush's proof to the outcome",
                r -> r.outcome(r.outcome() + "; " + proof[0])));
        return steps;
    }

    /**
     * With {@code -Dvoidcraft.bridgeDiagnostics=true}, where the salvo's torpedo was steered: the Warden's lock
     * solution on B against B's true centre of mass, both in B's own model frame, with the range and the solution's
     * sigma (the grid the sensors snap a belief to). A guided round steers at that belief, never at the truth.
     */
    private static void diagnoseAim(ScenarioRun r, CrewedShip warden, CrewedShip raiderB, int salvo) {
        if (!Boolean.getBoolean("voidcraft.bridgeDiagnostics") && !AIM_LOG.isDebugEnabled()) {
            return;
        }
        ScenarioContext ctx = r.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        Optional<dev.voidcraft.model.space.ShipFrame> b = read.frame(raiderB.ship(ctx));
        Optional<dev.voidcraft.model.space.ShipFrame> w = read.frame(warden.ship(ctx));
        Optional<dev.voidcraft.domain.targeting.TargetSolution> solution =
                read.lockSolution(warden.gunner(), raiderB.ship(ctx).key());
        if (b.isEmpty() || w.isEmpty() || solution.isEmpty()) {
            aim("aim salvo {} at B: unread (frame B {}, frame Warden {}, solution {})", salvo, b.isPresent(),
                    w.isPresent(), solution.isPresent());
            return;
        }
        dev.voidcraft.model.space.ShipFrame frame = b.orElseThrow();
        dev.voidcraft.domain.targeting.TargetSolution s = solution.orElseThrow();
        dev.voidcraft.model.space.ModelPoint believed = frame.toModel(s.aimPoint());
        dev.voidcraft.model.space.ModelPoint com = frame.modelAnchor();
        aim("aim salvo {} at B: believed=({}) com=({}) error=({}) sigma={} range={} quality={} B at {} Warden at {}",
                salvo, three(believed.x(), believed.y(), believed.z()), three(com.x(), com.y(), com.z()),
                three(believed.x() - com.x(), believed.y() - com.y(), believed.z() - com.z()),
                String.format(java.util.Locale.ROOT, "%.3f", s.positionSigmaMetres()),
                String.format(java.util.Locale.ROOT, "%.2f",
                        frame.worldAnchor().distanceTo(w.orElseThrow().worldAnchor())),
                s.quality().partsPerThousand(), frame.worldAnchor(), w.orElseThrow().worldAnchor());
    }

    private static final org.slf4j.Logger AIM_LOG = org.slf4j.LoggerFactory.getLogger("voidcraft/scenario-damage");

    private static void aim(String format, Object... args) {
        if (Boolean.getBoolean("voidcraft.bridgeDiagnostics")) {
            AIM_LOG.info(format, args);
        } else {
            AIM_LOG.debug(format, args);
        }
    }

    private static String three(double x, double y, double z) {
        return String.format(java.util.Locale.ROOT, "%.2f, %.2f, %.2f", x, y, z);
    }

    /**
     * What the salvos at a raider that is still lit did, in the shield system's and damage engine's own numbers:
     * what her bank stopped, what reached her hull, and how many cores still stand. A round her face stops detonates
     * on her bubble (ADR-0108), so the two halves together say why she has power.
     *
     * @param before her bank and hull at the first salvo
     * @param after now
     * @param cores her warp cores still standing
     * @param speed how fast the Warden drifts, m/s: her pilot turns her and never stops her, so a turn's push can
     *     add to it
     * @param range from the Warden's spinal mount to B, metres; NaN when it cannot be read
     * @return the description
     */
    static String stillPowered(CombatSteps.Impact before, CombatSteps.Impact after, int cores, double speed,
            double range) {
        return "her shields took " + (after.shieldTally().hits() - before.shieldTally().hits()) + " hits (absorbed "
                + (after.shieldTally().absorbed() - before.shieldTally().absorbed()) + ", collapsed "
                + (after.shieldTally().collapses() - before.shieldTally().collapses()) + " times); her hull lost "
                + (after.tally().blocksRemoved() - before.tally().blocksRemoved()) + " blocks and "
                + (after.tally().componentStrikes() - before.tally().componentStrikes()) + " components were struck; "
                + cores + (cores == 1 ? " warp core" : " warp cores") + " still lit; "
                + String.format(java.util.Locale.ROOT, "the Warden drifts at %.1f m/s, ", speed)
                + (Double.isNaN(range) ? "Raider B's range could not be read"
                        : String.format(java.util.Locale.ROOT, "Raider B %.0f m from her spinal mount", range));
    }

    /**
     * What one attacker's shots did to a victim, read from committed state: the shield regions its
     * hits struck, and how many of its shots committed hull damage.
     *
     * @return a description, empty when nothing of the attacker's committed
     */
    private static String struck(ScenarioContext ctx, CrewedShip victim, CrewedShip attacker) {
        java.util.Set<dev.voidcraft.model.shield.ShieldRegion> regions = victim.regionsStruckBy(attacker);
        long hull = ctx.systems().damage().causesOn(victim.ship(ctx).key()).stream()
                .filter(attacker.causes::contains).count();
        if (regions.isEmpty() && hull == 0) {
            return "";
        }
        return (regions.isEmpty() ? "no shield region" : regions + " shield") + ", " + hull
                + " shot(s) through to the hull";
    }
}
