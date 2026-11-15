package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.helm.PilotControlStyle;
import java.util.ArrayList;
import java.util.List;

/** Six identical, production-fitted Halcyons for a player's flight-control comparison. */
public final class HalcyonFlightScenario implements ScenarioDefinition {
    private final int set;

    public HalcyonFlightScenario() {
        this(1);
    }

    public HalcyonFlightScenario(int set) {
        if (set != 1 && set != 2) {
            throw new IllegalArgumentException("comparison set must be 1 or 2");
        }
        this.set = set;
    }

    /** Each scenario owns exactly six styles; adding another enum value cannot enlarge the original set. */
    public List<PilotControlStyle> styles() {
        return java.util.stream.IntStream.rangeClosed((set - 1) * 6 + 1, set * 6)
                .mapToObj(PilotControlStyle::fromId).toList();
    }

    @Override
    public String id() {
        return set == 1 ? "halcyon-flight" : "halcyon-flight-2";
    }

    @Override
    public String title() {
        return "HALCYON FLIGHT COMPARISON" + (set == 1 ? "" : " 2");
    }

    @Override
    public String summary() {
        return "six identical Halcyons, six chair control styles; fly them yourself";
    }

    @Override
    public ArenaPlan arena() {
        return new ArenaPlan(-80, 80, -16, 80, 24);
    }

    @Override
    public boolean guardsArena() {
        return false;
    }

    @Override
    public boolean oneStagingStepPerTick() {
        return true;
    }

    public static String shipName(PilotControlStyle style) {
        return "Halcyon " + style.id() + " " + style.label();
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());
        for (PilotControlStyle style : styles()) {
            String name = shipName(style);
            String prefix = "flight-" + style.id();
            CrewedShip ship = new CrewedShip(name);
            int index = (style.id() - 1) % 6;
            steps.addAll(HalcyonHull.build(ship, prefix, (index % 3 - 1) * 64, index / 3 * 64));
            steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, prefix + "-style", "set the chair's input style", r -> {
                var context = r.context();
                var origin = ship.ship(context).hullOrigin();
                context.stage().configurePilotChair(context.dimension(), origin.offset(0, 2, 7), style);
                r.beat(style.id() + ": " + style.label() + " ready; identical Halcyon fit, one Conn chair.");
            }));
            steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, prefix + "-claims", "grant scoped damage claims",
                    SandboxScenario.claimsShipOnly(name).enter()));
            SandboxScenario.Keeper keeper = new SandboxScenario.Keeper(name,
                    List.of(new SandboxScenario.AirlockSite("port airlock", HalcyonHull.AIRLOCK_CONTROLLER,
                            SandboxScenario.Zone::halcyon)));
            run.monitor(keeper::observe);
            steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, prefix + "-airlock", "find the airlock controller",
                    r -> keeper.locate(r, ship)));
        }
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "briefing", "explain the comparison", r -> r.beat(
                "Six Halcyons stand 64 m apart in two rows of three. Enter any port airlock and right-click the Conn."
                + " /voidcraftdev scenario " + id() + " board 1..6 puts you beside the chosen chair."
                + " The chair's style appears on your HUD. 1-5 still select system pages; V changes camera,"
                + " F4 exterior FPV, F12 camera hologram. Hold Backslash to stand. No attacker or time limit."
                + " /voidcraftdev scenario " + id() + " stop removes these six ships.")));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "fly", "compare the six flight styles", 5_001,
                r -> { }, r -> r.stepElapsedTicks() >= 5_000 ? StepOutcome.goTo("fly") : StepOutcome.CONTINUE,
                r -> "the flight comparison is still available"));
        return steps;
    }
}
