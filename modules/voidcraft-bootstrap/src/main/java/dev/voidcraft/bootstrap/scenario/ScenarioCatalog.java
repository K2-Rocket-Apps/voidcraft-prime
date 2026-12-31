package dev.voidcraft.bootstrap.scenario;

/** The scenarios every development server offers. */
public final class ScenarioCatalog {

    private ScenarioCatalog() {
    }

    /** @return a registry holding the built-in scenarios that need nothing but the production systems */
    public static ScenarioRegistry builtIn() {
        return builtInCore(null);
    }

    private static ScenarioRegistry builtInCore(HangarService hangars) {
        return new ScenarioRegistry()
                .register(new DogfightScenario())
                .register(new AmbushScenario())
                .register(new DamageControlScenario())
                .register(new ShieldStressScenario())
                .register(new SandboxScenario(hangars))
                .register(new FleetScenario())
                .register(new TacticalPlaytestScenario(false))
                .register(new TacticalPlaytestScenario(true))
                .register(new ScaleProbeScenario())
                .register(new TowScenario())
                .register(new TractorFilmScenario(TractorFilmScenario.Film.TOWLINE))
                .register(new TractorFilmScenario(TractorFilmScenario.Film.PUSHOFF))
                .register(new TractorFilmScenario(TractorFilmScenario.Film.BRINGIN))
                .register(new TractorFilmScenario(TractorFilmScenario.Film.TOWLINE, true))
                .register(new TractorFilmScenario(TractorFilmScenario.Film.PUSHOFF, true))
                .register(new TractorFilmScenario(TractorFilmScenario.Film.BRINGIN, true))
                .register(new SoloScenario())
                .register(new HalcyonFlightScenario())
                .register(new HalcyonFlightScenario(2));
    }

    /**
     * Every built-in scenario, the hangar carrier (ADR-0076) and the capture (ADR-0081) included.
     *
     * @param hangars the server's hangar service, which {@code scenario hangar} and {@code scenario capture}
     *     register their bays with
     * @return a registry holding them
     */
    public static ScenarioRegistry builtIn(HangarService hangars) {
        return builtInCore(hangars).register(new HangarScenario(hangars)).register(new CaptureScenario(hangars));
    }
}
