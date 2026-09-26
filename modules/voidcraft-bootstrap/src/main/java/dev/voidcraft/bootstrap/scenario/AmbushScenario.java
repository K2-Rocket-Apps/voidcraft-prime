package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.bootstrap.devcommand.DevCascadeHull;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.sensor.ScanTier;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/**
 * {@code /voidcraftdev scenario ambush}: one patrol ship, two raiders, two bearings.
 *
 * <p>The <i>Warden</i> — the same fitted cascade hull as the <i>Resolute</i> — is on patrol when two
 * raiders open fire at once: <i>Raider A</i> on her port beam, whose spinal mount stands on the line
 * to her Deck 6, and <i>Raider B</i> off her port bow, 28 degrees round, whose guided rounds have to
 * turn in. Her array plots both. Her gunner takes A first, then changes target to B and fights it
 * until B's plant is gone, its array is dark and its Launch key is refused for want of a
 * designation, while both raiders keep firing and several rounds are in the air at once.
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
     * Raider B's bearing off the beam, toward the bow. Inside the survey array's 70-degree arc on
     * both ships, and inside a torpedo's turning envelope at this range: a round leaves the Warden's
     * port-facing tube and has to come round 28 degrees to reach B, and at 190 m it can.
     */
    static final double RAIDER_B_BEARING = 28.0;

    /** How many salvos the Warden fires at B before the scenario calls it undecided. */
    static final int MAX_SALVOS_AT_B = 6;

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

    @Override
    public ArenaPlan arena() {
        return new ArenaPlan(-216, 14, -120, 40, 48);
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        CrewedShip warden = new CrewedShip(WARDEN);
        CrewedShip raiderA = new CrewedShip(RAIDER_A);
        CrewedShip raiderB = new CrewedShip(RAIDER_B);
        List<CrewedShip> fleet = List.of(warden, raiderA, raiderB);
        run.monitor(CombatSteps.narrator(warden, true));
        run.monitor(CombatSteps.narrator(raiderA, true));
        run.monitor(CombatSteps.narrator(raiderB, true));
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());
        steps.add(ScenarioBuild.watch("watch-build",
                r -> DogfightScenario.centreOf(r.context().requireSite().cell(-34, 22, -38)),
                r -> DogfightScenario.centreOf(r.context().requireSite().cell(0, 8, 0))));
        steps.addAll(DogfightScenario.warship(ScenarioLifecycle.SETUP, WARDEN,
                r -> r.context().requireSite().cell(0, 1, 0), 10));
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
        steps.add(CombatSteps.claims(ScenarioLifecycle.SETUP, "claims", fleet));

        // Both raiders find the Warden, and she finds both of them.
        steps.add(CombatSteps.cut("watch-warden", warden, raiderB, fleet, CombatSteps.SHOT_HOLD_TICKS));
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
                r -> r.beat("AMBUSH: Raider A on the port beam and Raider B off the port bow open fire together")));
        steps.add(CombatSteps.salvo("ambush-a-torpedo", raiderA, warden));
        steps.add(CombatSteps.salvo("ambush-b-torpedo", raiderB, warden));
        steps.add(CombatSteps.fire("ambush-a-beam", raiderA, warden));
        steps.add(CombatSteps.awaitRounds("ambush-lands", warden, List.of(raiderA, raiderB)));

        // The Warden answers A first.
        steps.add(CombatSteps.cut("watch-a", raiderA, warden, fleet, CombatSteps.SHOT_HOLD_TICKS));
        steps.add(CombatSteps.designate("warden-designate-a", warden, raiderA));
        steps.add(CombatSteps.awaitLock("warden-lock-a", warden, raiderA));
        steps.add(CombatSteps.fire("warden-beam-a", warden, raiderA));
        steps.add(CombatSteps.launch("warden-torpedo-a", warden, raiderA));

        // Damage control keeps her fighting if the ambush cut anything.
        steps.add(CombatSteps.repair("warden-damage-control", warden,
                EnumSet.of(RepairKind.CONDUIT, RepairKind.COMPONENT), DevCascadeHull.CRITICAL_CONDUIT_CELL, 8));

        // Target change: B, while both raiders keep firing.
        steps.add(CombatSteps.cut("watch-b", raiderB, warden, fleet, CombatSteps.SHOT_HOLD_TICKS));
        steps.add(CombatSteps.designate("warden-designate-b", warden, raiderB));
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "target-change", "announce the target change",
                r -> r.beat("Warden: TARGET CHANGE - Raider A to Raider B")));
        steps.add(CombatSteps.awaitLock("warden-lock-b", warden, raiderB));
        int[] salvos = {0};
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "salvo-at-b", "count the salvos at B", r -> {
            salvos[0]++;
            if (salvos[0] > MAX_SALVOS_AT_B) {
                throw new ScenarioException("Raider B still has power after " + MAX_SALVOS_AT_B + " salvos");
            }
            r.beat("Warden: salvo " + salvos[0] + " at Raider B");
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
        steps.add(CombatSteps.salvo("warden-torpedo-b", warden, raiderB));
        steps.add(CombatSteps.awaitRounds("salvo-lands", raiderB, List.of(warden, raiderA, raiderB)));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "salvo-assess", "Raider B's power to settle", 200,
                r -> { },
                r -> {
                    if (CombatSteps.dark(r.context(), raiderB)) {
                        return StepOutcome.DONE;
                    }
                    return r.stepElapsedTicks() < 40 ? StepOutcome.CONTINUE : StepOutcome.goTo("salvo-at-b");
                },
                r -> ""));
        steps.add(CombatSteps.awaitDisabled("outcome", raiderB, warden));
        return steps;
    }
}
