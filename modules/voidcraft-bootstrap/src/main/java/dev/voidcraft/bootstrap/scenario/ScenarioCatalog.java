package dev.voidcraft.bootstrap.scenario;

/** The scenarios every development server offers. */
public final class ScenarioCatalog {

    private ScenarioCatalog() {
    }

    /** @return a registry holding the built-in scenarios */
    public static ScenarioRegistry builtIn() {
        return new ScenarioRegistry()
                .register(new DogfightScenario())
                .register(new AmbushScenario())
                .register(new DamageControlScenario())
                .register(new ShieldStressScenario())
                .register(new SandboxScenario())
                .register(new FleetScenario())
                .register(new ScaleProbeScenario())
                .register(new TowScenario());
    }
}
