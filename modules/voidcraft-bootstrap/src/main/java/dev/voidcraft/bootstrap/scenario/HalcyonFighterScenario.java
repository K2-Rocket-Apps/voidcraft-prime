package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.bootstrap.fighter.FighterWing;
import dev.voidcraft.domain.fighter.FighterArena;
import dev.voidcraft.model.fighter.FighterStyle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * The Halcyon as a fighter (ADR-0196): one Halcyon in open space, the player already in her seat, three flight styles
 * on the number keys, rings to fly through and drones to fight. She is flown by {@link FighterWing}, not by the shared
 * thrust model; every other Halcyon and every other ship still is.
 */
public final class HalcyonFighterScenario implements ScenarioDefinition {

    static final String ID = "halcyon-fighter";
    private static final ScenarioSize STYLE = new ScenarioSize("for the flight style", 1, FighterStyle.values().length,
            FighterStyle.ARCADE.id());
    /** Open space beside the Cradle Field, inside its screen: elsewhere this near the Sun the heat eats her hull. */
    static final BlockCell CENTRE = new BlockCell(150_000, 128, 4_800);
    private static final int HOLD_TICKS = 5_000;
    /** How long the player's client is given to draw the hull before they are put in her seat. */
    private static final int SETTLE_TICKS = 30;

    private final FighterWing wing;
    private final Predicate<UUID> seat;
    private final Release release;

    /** Gives a ship back. */
    @FunctionalInterface
    public interface Release {
        void release(dev.voidcraft.model.ship.ShipKey ship);
    }

    /**
     * @param wing what flies her
     * @param seat puts a player in the enrolled ship's seat; false when it could not
     * @param release gives a ship back to the shared flight model
     */
    public HalcyonFighterScenario(FighterWing wing, Predicate<UUID> seat, Release release) {
        this.wing = Objects.requireNonNull(wing, "wing");
        this.seat = Objects.requireNonNull(seat, "seat");
        this.release = Objects.requireNonNull(release, "release");
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String title() {
        return "HALCYON FIGHTER";
    }

    @Override
    public String summary() {
        return "you in a Halcyon that flies like a fighter: three styles, rings, and drones that fight back";
    }

    /** The number after the name is the flight style she starts in; the command takes its name too. */
    @Override
    public Optional<ScenarioSize> size() {
        return Optional.of(STYLE);
    }

    @Override
    public ArenaPlan arena() {
        return new ArenaPlan(-24, 24, -24, 24, 24);
    }

    /** Flown in {@code voidcraft:space}, wherever it is started. */
    @Override
    public ScenarioStartRequest settle(ScenarioStartRequest request) {
        return new ScenarioStartRequest(dev.voidcraft.adapter.fabric.space.SpaceDimension.KEY, new WorldPoint(
                CENTRE.x(), CENTRE.y(), CENTRE.z()), request.yawDegrees(), request.player(), request.size(),
                request.ship(), request.cast());
    }

    @Override
    public boolean guardsArena() {
        return false;
    }

    @Override
    public boolean oneStagingStepPerTick() {
        return true;
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        CrewedShip halcyon = new CrewedShip(HalcyonHull.SHIP_NAME);
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.openSpaceArena(dev.voidcraft.adapter.fabric.space.SpaceDimension.KEY, CENTRE, arena(),
                List.of(dev.voidcraft.model.space.BlockRegion.between(CENTRE.offset(-9, 0, -14),
                        CENTRE.offset(9, 10, 14)))));
        steps.addAll(HalcyonHull.build(halcyon, "", 0, 0, HalcyonHull.blueprint(), HalcyonHull.fitted(), false));
        steps.add(ScenarioBuild.releaseSpawns());
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "aboard", "bring the player aboard",
                r -> aboard(r, halcyon)));
        steps.add(ScenarioStep.of(ScenarioLifecycle.SETUP, "seat", "put the player in the pilot's seat", 400,
                r -> { }, r -> {
                    Optional<UUID> player = r.context().request().player();
                    if (player.isEmpty()) {
                        return StepOutcome.DONE;
                    }
                    return r.stepElapsedTicks() >= SETTLE_TICKS && seat.test(player.orElseThrow())
                            ? StepOutcome.DONE : StepOutcome.CONTINUE;
                }, r -> "the player could not be seated"));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "briefing", "say how to fly her", r -> r.beat(
                "You have the Halcyon, flying " + style(r).label()
                        + ". 1/2/3 change flight style, N what you fight, H shows every key.")));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "fly", "fly and fight her", HOLD_TICKS + 1,
                r -> { }, r -> r.stepElapsedTicks() >= HOLD_TICKS ? StepOutcome.goTo("fly") : StepOutcome.CONTINUE,
                r -> wing.arena().map(HalcyonFighterScenario::line).orElse("she is not flown")));
        return steps;
    }

    private static FighterStyle style(ScenarioRun run) {
        return FighterStyle.fromId(run.context().request().size().orElse(FighterStyle.ARCADE.id()));
    }

    private static String line(FighterArena a) {
        return a.style().label() + ", " + a.activity().label() + ": " + a.kills() + " destroyed, shot down "
                + a.deaths() + " time(s), " + a.hits() + " of " + a.fired() + " shots hit";
    }

    private void aboard(ScenarioRun run, CrewedShip halcyon) {
        ScenarioContext ctx = run.context();
        ScenarioShip ship = halcyon.ship(ctx);
        ShipKinematics hull = ship.handle(ctx.systems().directory())
                .flatMap(handle -> ctx.systems().state().kinematicsOf(handle).value())
                .orElseThrow(() -> new IllegalStateException("the Halcyon cannot be read"));
        Optional<UUID> player = ctx.request().player();
        if (player.isEmpty()) {
            run.beat("Nobody started this, so nobody flies her: run it as a player.");
            return;
        }
        BlockCell chair = ship.local(HalcyonHull.CONN);
        WorldPoint feet = hull.frame().toWorld(new dev.voidcraft.model.space.ModelPoint(chair.x() + 0.5,
                chair.y() + 0.1, chair.z() - 0.6));
        WorldPoint ahead = hull.frame().toWorld(new dev.voidcraft.model.space.ModelPoint(chair.x() + 0.5,
                chair.y() + 0.1, chair.z() + 20));
        UUID pilot = player.orElseThrow();
        ctx.stage().boardPlayerAcross(pilot, dev.voidcraft.adapter.fabric.space.SpaceDimension.KEY, feet, ahead)
                .ifPresent(before -> ctx.resources().hold("the player's place", () -> {
                    ctx.stage().returnPlayerAcross(before);
                }));
        wing.enrol(ship.key(), pilot, chair, hull, style(run));
        ctx.resources().hold("the fighter flight model", () -> release.release(ship.key()));
    }
}
