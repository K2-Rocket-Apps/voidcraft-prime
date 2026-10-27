package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.hangar.HangarConsoleTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * {@code /voidcraftdev scenario hangar}: the <i>Tender</i>, a hangar carrier with a docked shuttle and
 * a docked escape pod, and nobody aboard — for a player to launch, board, fly and recover the
 * shuttle and launch the pod from their consoles by hand (ADR-0076).
 *
 * <p>The scenario builds the carrier and registers her two bays with the server's
 * {@link HangarService}; from then on everything a console does is the service's, and nothing here
 * presses a button. The arena is not guarded: the point is that you use it. Packed-ice aprons run
 * aft of the shuttle bay and outboard of the pod bay, so a craft launched from a carrier standing on
 * her pad comes to rest on ice rather than on whatever the world has there.
 *
 * <p>Stopping it deletes every craft the bays have out, then the carrier, her pads and her
 * force-loads.
 */
public final class HangarScenario implements ScenarioDefinition {

    static final String CARRIER = "Tender";

    /** How long the standing step waits before renewing itself, inside a step's longest timeout. */
    static final int HOLD_TICKS = 5_000;

    private final HangarService hangars;

    /**
     * @param hangars the server's hangar service, which the carrier's bays are registered with
     */
    public HangarScenario(HangarService hangars) {
        this.hangars = Objects.requireNonNull(hangars, "hangars");
    }

    @Override
    public String id() {
        return "hangar";
    }

    @Override
    public String title() {
        return "HANGAR";
    }

    @Override
    public String summary() {
        return "the Tender, a carrier with a docked shuttle and a docked escape pod: launch, board, fly and recover"
                + " the shuttle and launch the pod from their hangar consoles";
    }

    @Override
    public ArenaPlan arena() {
        return new ArenaPlan(-36, 12, -46, 8, 24);
    }

    @Override
    public boolean guardsArena() {
        return false;
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "carrier-pad", r -> padAround(r, -15, 9, -19, 5)));
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "stern-apron", r -> padAround(r, -10, 10, -44, -20)));
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "pod-apron", r -> padAround(r, -34, -16, -8, 8)));
        steps.addAll(ScenarioBuild.ship(ScenarioLifecycle.SETUP, CARRIER,
                r -> r.context().requireSite().cell(0, 1, 0),
                (r, ship) -> ship.plateCentre(), (r, ship) -> TenderHull.blueprint(), fitted()));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "bays", "register the carrier's hangar bays", r -> {
            ScenarioContext ctx = r.context();
            ScenarioShip carrier = ctx.ship(CARRIER);
            // Held before the bays are registered, so a registration that fails half way still
            // releases the ones it made.
            ctx.resources().hold(CARRIER + "'s hangar bays", () -> {
                List<String> failures = hangars.unregisterScope(ctx.scope());
                if (!failures.isEmpty()) {
                    throw new dev.voidcraft.application.scenario.ScenarioStageException(String.join("; ", failures));
                }
            });
            for (HangarSite site : TenderHull.BAYS) {
                try {
                    int bay = hangars.register(ctx.scope(), carrier.key(), site.at(carrier.hullOrigin()));
                    r.note("registered " + site.name() + " as hangar bay " + bay);
                } catch (IllegalStateException refused) {
                    throw new ScenarioException(refused.getMessage());
                }
            }
        }));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "briefing", "tell the player where everything is",
                HangarScenario::briefing));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "yours", "you to launch and recover her craft",
                HOLD_TICKS + 1, held -> { },
                held -> held.stepElapsedTicks() >= HOLD_TICKS ? StepOutcome.goTo("yours") : StepOutcome.CONTINUE,
                held -> "the Tender is yours; /voidcraftdev scenario stop takes her and her craft away"));
        return steps;
    }

    static ScenarioBuild.Fitted fitted() {
        return ScenarioBuild.fitted(List.of(StationRoles.DAMAGE_CONTROL, StationRoles.TACTICAL),
                HangarConsoleTypes.CONSOLE, TenderHull.BAYS.size(),
                PowerTypes.GENERATOR, 2,
                AtmosphereTypes.DOOR, TenderHull.POD_HATCH.size(),
                TractorTypes.EMITTER, 1,
                ComputerCoreTypes.CORE, 1);
    }

    private static BlockRegion padAround(ScenarioRun run, int minX, int maxX, int minZ, int maxZ) {
        BlockCell at = run.context().requireSite().cell(0, 0, 0);
        return BlockRegion.between(new BlockCell(at.x() + minX, at.y(), at.z() + minZ),
                new BlockCell(at.x() + maxX, at.y(), at.z() + maxZ));
    }

    private static void briefing(ScenarioRun run) {
        ScenarioContext ctx = run.context();
        ScenarioShip carrier = ctx.ship(CARRIER);
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        WorldPoint shuttleConsole = read.world(carrier, carrier.local(TenderHull.SHUTTLE_CONSOLE))
                .orElseThrow(() -> new ScenarioException(CARRIER + " has no readable frame"));
        WorldPoint podConsole = read.world(carrier, carrier.local(TenderHull.POD_CONSOLE))
                .orElseThrow(() -> new ScenarioException(CARRIER + " has no readable frame"));
        run.beat(String.format(Locale.ROOT, "%s is yours: %d blocks, %d components. Her shuttle bay is open astern;"
                        + " its hangar console is against the bay's forward wall at %.0f %.0f %.0f.", CARRIER,
                TenderHull.blueprint().size(), ctx.systems().registry().recordsOf(carrier.key()).size(),
                shuttleConsole.x(), shuttleConsole.y(), shuttleConsole.z()));
        run.beat("Shuttle: LAUNCH builds her about 10 m aft of the bay; LAUNCH & BOARD also puts you at her Helm."
                + " Any Helm key arms hover. Fly her back into the bay, stop, walk out through her rear hatch (it"
                + " cycles as you walk up to it) and press RECOVER.");
        run.beat("Or bring her in on the bay's tractor beam: from the Tactical console beside the emitter on the"
                + " bay's forward wall, press DOCK on T1 with her astern of the mouth and nobody at her Helm. The"
                + " beam leads her to her dock cell, bow out, and reports DOCKED; RELEASE, then RECOVER.");
        String hatch = read.components(carrier.key(), AtmosphereTypes.DOOR).stream()
                .map(ComponentRecord::key).map(key -> String.valueOf(key.value())).toList().toString();
        run.beat(String.format(Locale.ROOT, "Escape pod: the pod bay is through the doorway to starboard; its"
                        + " console is at %.0f %.0f %.0f. Its launch hatch is closed: LAUNCH POD is refused until"
                        + " you open it, from the command line with /voidcraftdev door %d <door> open for each of"
                        + " doors %s.", podConsole.x(), podConsole.y(), podConsole.z(), carrier.key().value(),
                hatch));
        run.beat("Bays and their state: /voidcraftdev hangar status. /voidcraftdev scenario stop deletes the Tender"
                + " and every craft she has out.");
    }
}
