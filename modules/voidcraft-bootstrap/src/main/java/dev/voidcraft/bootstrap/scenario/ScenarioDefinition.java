package dev.voidcraft.bootstrap.scenario;

import java.util.List;

/**
 * One scenario a developer can start by name: what it is, where it needs room, and the script a
 * run of it follows.
 *
 * <p>A definition holds no state. {@link #script} is called once per run and returns steps that
 * close over a fresh state object of the definition's own, so two runs never share anything and a
 * stopped run leaves nothing behind for the next one to trip on.
 */
public interface ScenarioDefinition {

    /** @return the command-line name, such as {@code dogfight} */
    String id();

    /** @return the title announced when it starts, such as {@code DOGFIGHT} */
    String title();

    /** @return one line saying what a watcher will see */
    String summary();

    /** @return the room the scenario needs, relative to its arena origin */
    ArenaPlan arena();

    /**
     * The room one run needs, which may depend on what the starter chose: a hull sized by the
     * number typed after the scenario's name needs an arena sized to match.
     *
     * @param run the run being surveyed for
     * @return the room it needs; {@link #arena()} unless the scenario says otherwise
     */
    default ArenaPlan arena(ScenarioRun run) {
        return arena();
    }

    /**
     * Where the scenario is really staged. One that needs a place of its own (open space, for a warp) names it here;
     * the rest are staged where the player asked.
     *
     * @param request who asked, and from where
     * @return the request the run is staged from
     */
    default ScenarioStartRequest settle(ScenarioStartRequest request) {
        return request;
    }

    /**
     * Whether the observer is kept from breaking, placing or using anything in the arena while the
     * run stands. A scripted fight keeps its watcher's hands off the ships it is proving things
     * about; a scenario built for the player to operate by hand does not.
     *
     * @return true unless the scenario hands its ships to the player
     */
    default boolean guardsArena() {
        return true;
    }

    /**
     * Whether the scenario stages its battlefield and then waits for the player to say start
     * ({@code /voidcraftdev scenario <name> start}): its script has a {@link ScenarioStep#gate}.
     *
     * @return true for a staged scenario
     */
    default boolean staged() {
        return false;
    }

    /**
     * Whether a run that ends leaves a battlefield standing for {@code scenario stop} to remove, and
     * says so. A hangar's launch or recovery (ADR-0076) is a run of steps too, but what it built
     * belongs to its bay, not to a battlefield the player must stop.
     *
     * @return true for a scenario the player starts and stops
     */
    default boolean keepsBattlefield() {
        return true;
    }

    /**
     * Whether a step that builds the stage ({@link ScenarioStep#staging}) ends the tick it finishes in, so no two
     * pieces of one-off world work (a survey, a pad, a plate, a blueprint's commit) share one server tick. The match
     * runtime (Issue #313) needs it to keep every staging tick under its 1,000 ms budget; a developer scenario keeps
     * finishing up to {@link ScenarioRun#MAX_TRANSITIONS_PER_TICK} steps a tick.
     *
     * @return true to finish at most one staging step a tick
     */
    default boolean oneStagingStepPerTick() {
        return false;
    }

    /**
     * The most blocks of a hull that {@link ScenarioBuild#ship} commits in one server tick. The match runtime sets it,
     * because a whole Endeavour in one tick took a slow server 913 ms (Issue #473). While she is unfinished she is held
     * still and her rooms wait for their air, as a streamed capital hull's do. Everything else keeps the default, which
     * commits her in one plan.
     *
     * @return the number of blocks, or empty to commit a hull whole
     */
    default java.util.OptionalInt hullBlocksPerTick() {
        return java.util.OptionalInt.empty();
    }

    /**
     * Asked once a tick while a step waits to begin: whether to leave it for another tick. The match runtime does after
     * a long tick, so that its next piece of work does not come on top of what the last one left the server to do
     * (Issue #473). A step that has begun goes on.
     *
     * @param step the step that would begin
     * @return true to rest
     */
    default boolean restsBefore(ScenarioStep step) {
        return false;
    }

    /**
     * How many of something a starter may choose, typed after the scenario's name; a scenario with
     * none refuses a number.
     *
     * @return the size it takes, or empty
     */
    default java.util.Optional<ScenarioSize> size() {
        return java.util.Optional.empty();
    }

    /**
     * The ships this scenario can give the player to command, the default first (ADR-0074). A
     * player who starts it without naming one is asked to choose; the console gets the first.
     *
     * @return the choices; empty when the scenario has no command ship to choose
     */
    default List<ShipOption> ships() {
        return List.of();
    }

    /**
     * The parts this scenario casts a ship in, each with the ships that can play it, the default first (ADR-0138).
     * A player who starts it naming no cast is asked to choose one; the console, and a cast that leaves a role
     * out, get each role's default. A scenario offers {@link #ships()} or roles, never both.
     *
     * @return the roles, in the order the cast picker shows them; empty when the scenario casts nothing
     */
    default List<ScenarioRole> roles() {
        return List.of();
    }

    /**
     * The steps one run follows, in order.
     *
     * @param run the run, whose context the steps act through
     * @return the steps; every {@link ScenarioLifecycle#SETUP} step must come before every
     *     {@link ScenarioLifecycle#RUNNING} one
     */
    List<ScenarioStep> script(ScenarioRun run);
}
