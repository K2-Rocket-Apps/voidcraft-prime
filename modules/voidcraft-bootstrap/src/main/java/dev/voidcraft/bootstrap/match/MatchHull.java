package dev.voidcraft.bootstrap.match;

import dev.voidcraft.bootstrap.scenario.CrewedShip;
import dev.voidcraft.bootstrap.scenario.SandboxScenario;
import dev.voidcraft.bootstrap.scenario.ScenarioStep;
import java.util.List;

/**
 * A hull ADR-0120 D3 admits to the alpha roster, and how the runtime builds one: by exactly the steps the sandbox
 * and {@code ship spawn} build her with (pad, plate, blueprint, discovery, cores capped by a setup engineer who then
 * stands down), so a match ship is the ship every other test and run has measured.
 */
public enum MatchHull {
    /** The Endeavour: 43 m, every console. */
    ENDEAVOUR("endeavour", "Endeavour", 8),
    /** The USS Strake, STANDARD: about 10k blocks. */
    STRAKE("strake", "Strake", 8);

    private final String id;
    private final String title;
    private final int seats;

    MatchHull(String id, String title, int seats) {
        this.id = id;
        this.title = title;
        this.seats = seats;
    }

    /** @return the hull's name in a definition */
    public String id() {
        return id;
    }

    /** @return the hull's name in a ship's match name */
    public String title() {
        return title;
    }

    /** @return the crew consoles she carries, each a seat (ADR-0120 D2) */
    public int seats() {
        return seats;
    }

    /**
     * The steps that build one.
     *
     * @param ship her crew record, named with her match name
     * @param prefix the label prefix that keeps her steps apart from another slot's
     * @param dx blocks east of the arena origin
     * @param dz blocks south of the arena origin
     * @return the steps
     */
    List<ScenarioStep> build(CrewedShip ship, String prefix, int dx, int dz) {
        return switch (this) {
            case ENDEAVOUR -> SandboxScenario.endeavour(ship, prefix, dx, dz);
            case STRAKE -> SandboxScenario.strake(ship, prefix, dx, dz);
        };
    }
}
