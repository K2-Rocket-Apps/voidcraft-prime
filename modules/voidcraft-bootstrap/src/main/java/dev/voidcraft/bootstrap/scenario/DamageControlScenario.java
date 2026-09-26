package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.bootstrap.devcommand.DevCascadeHull;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.sensor.ScanTier;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/**
 * {@code /voidcraftdev scenario damage-control}: the internal cascade, and the comeback.
 *
 * <p>The <i>Resolute</i> is already at stations when a raider opens fire from her port beam. Its
 * spinal mount collapses her port shield and walks through the Deck 6 armour into the one conduit
 * that feeds Deck 6 port — Issue #31's cascade, designed into this hull — and its torpedo follows.
 * Deck 6 decompresses, the aft power run splits off with no generation, and the port thruster and
 * life support are starved. Her alerts say so. Her damage controller works the repair orders the
 * damage commit minted through {@code RepairSystem}, discovery re-authors what was rebuilt, the
 * power graph rejoins, the pilot proves the repaired thrusters fire, and her gunner returns fire.
 *
 * <p>The outcome is the recovery, read from committed state: the orders done, no actuator starved,
 * and the return fire's hit on the raider.
 */
public final class DamageControlScenario implements ScenarioDefinition {

    static final String RESOLUTE = "Resolute";
    static final String RAIDER = "Raider";

    /** How many repair orders damage control works, nearest the critical conduit first. */
    static final int MAX_REPAIRS = 12;

    @Override
    public String id() {
        return "damage-control";
    }

    @Override
    public String title() {
        return "DAMAGE CONTROL";
    }

    @Override
    public String summary() {
        return "a raider cuts the Resolute's power run; her crew repair it and she returns fire";
    }

    @Override
    public ArenaPlan arena() {
        return new ArenaPlan(-216, 14, -30, 40, 48);
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        CrewedShip resolute = new CrewedShip(RESOLUTE);
        CrewedShip raider = new CrewedShip(RAIDER);
        List<CrewedShip> fleet = List.of(resolute, raider);
        run.monitor(CombatSteps.narrator(resolute));
        run.monitor(CombatSteps.narrator(raider));
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());
        steps.add(ScenarioBuild.watch("watch-build",
                r -> DogfightScenario.centreOf(r.context().requireSite().cell(-34, 22, -38)),
                r -> DogfightScenario.centreOf(r.context().requireSite().cell(0, 8, 0))));
        steps.addAll(DogfightScenario.warship(ScenarioLifecycle.SETUP, RESOLUTE,
                r -> r.context().requireSite().cell(0, 1, 0), 10));
        steps.addAll(DogfightScenario.raider(ScenarioLifecycle.SETUP, RAIDER, RESOLUTE, 0.0));
        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "resolute-board", resolute,
                EnumSet.allOf(CombatSteps.Station.class)));
        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "raider-board", raider,
                EnumSet.of(CombatSteps.Station.TACTICAL, CombatSteps.Station.ENGINEERING)));
        steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, "resolute-cores", resolute,
                DogfightScenario.CORE_CAP_WATTS));
        steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, "raider-cores", raider,
                DogfightScenario.CORE_CAP_WATTS));
        steps.add(CombatSteps.claims(ScenarioLifecycle.SETUP, "claims", List.of(resolute), List.of(raider)));

        // The attack.
        steps.add(CombatSteps.cut("watch-resolute", resolute, raider, fleet, CombatSteps.SHOT_HOLD_TICKS));
        steps.add(CombatSteps.awaitContact("raider-sensors", raider, resolute, ScanTier.DEEP));
        steps.add(CombatSteps.designate("raider-designate", raider, resolute));
        steps.add(CombatSteps.awaitLock("raider-lock", raider, resolute));
        int[] salvos = {0};
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "attack", "count the raider's salvos", r -> {
            salvos[0]++;
            if (salvos[0] > DogfightScenario.MAX_RETURN_SALVOS) {
                throw new ScenarioException("the raider fired " + DogfightScenario.MAX_RETURN_SALVOS
                        + " salvos without causing a subsystem consequence aboard the Resolute");
            }
            r.beat("Raider: OPENING FIRE on the Resolute (salvo " + salvos[0] + ")");
        }));
        steps.add(CombatSteps.fire("attack-beam", raider, resolute));
        steps.add(CombatSteps.launch("attack-torpedo", raider, resolute));
        steps.add(CombatSteps.awaitConsequence("cascade", resolute, 100, "attack"));

        // Damage control, and proof the subsystem came back.
        steps.add(CombatSteps.repair("damage-control", resolute,
                EnumSet.of(RepairKind.CONDUIT, RepairKind.COMPONENT, RepairKind.HULL_SEAL),
                DevCascadeHull.CRITICAL_CONDUIT_CELL, MAX_REPAIRS));
        steps.add(CombatSteps.provenThrust("thrust-restored", resolute));

        // The comeback.
        steps.add(CombatSteps.cut("watch-raider", raider, resolute, fleet, CombatSteps.SHOT_HOLD_TICKS));
        steps.add(CombatSteps.awaitContact("resolute-sensors", resolute, raider, ScanTier.DEEP));
        steps.add(CombatSteps.designate("resolute-designate", resolute, raider));
        steps.add(CombatSteps.awaitLock("resolute-lock", resolute, raider));
        long[] before = new long[1];
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "comeback", "record the raider's damage so far", r -> {
            before[0] = new ScenarioReadouts(r.context().systems()).damage(raider.ship(r.context()).key())
                    .blocksRemoved();
            r.beat("Resolute: RETURNING FIRE");
        }));
        steps.add(CombatSteps.fire("comeback-beam", resolute, raider));
        steps.add(CombatSteps.launch("comeback-torpedo", resolute, raider));
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "outcome", "read the recovery from committed state",
                r -> {
            ScenarioContext ctx = r.context();
            ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
            int starved = read.starved(resolute.ship(ctx).key()).size();
            long hits = read.damage(raider.ship(ctx).key()).blocksRemoved() - before[0];
            if (starved > 0) {
                throw new ScenarioException("the Resolute still has " + starved + " starved actuator(s)");
            }
            if (hits <= 0) {
                throw new ScenarioException("the Resolute's return fire committed no damage on the raider");
            }
            r.outcome("Resolute RECOVERED: power restored to every thruster, and her return fire destroyed "
                    + hits + " of the raider's blocks");
        }));
        return steps;
    }
}
