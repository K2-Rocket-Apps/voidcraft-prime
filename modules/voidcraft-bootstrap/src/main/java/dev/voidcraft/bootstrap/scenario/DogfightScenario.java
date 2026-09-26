package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.bootstrap.devcommand.DevCascadeHull;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/**
 * {@code /voidcraftdev scenario dogfight}: Issue #171's engagement, in one command.
 *
 * <p>The <i>Resolute</i> — Issue #31's six-deck cascade hull with a port weapons pod — is built on
 * an ice pad, crewed, and flies a Helm burn. A raider then arrives off her port beam at torpedo
 * range. Both crews find each other on sensors, lock, and fight: spinal mount and torpedoes from the
 * <i>Resolute</i>, torpedoes back from the raider. The return fire breaches the <i>Resolute</i>'s
 * Deck 6 and cuts the power run to her port thruster; her damage controller repairs it; she fights
 * on until the raider's plant is gone, its array is dark, its gunner's contact has aged out and
 * their Launch key is refused for want of a designation.
 *
 * <p>Every one of those outcomes is decided by production systems. The script decides only when
 * each crew member presses a key.
 */
public final class DogfightScenario implements ScenarioDefinition {

    /** The target every warp core is capped at, below the ~538 W one can shed (#241). */
    static final int CORE_CAP_WATTS = 450;

    /** How many volleys the Resolute fires after the repair before the scenario calls it undecided. */
    static final int MAX_VOLLEYS = 7;

    /** How many times the raider returns fire before the scenario gives up on a consequence. */
    static final int MAX_RETURN_SALVOS = 3;

    static final String RESOLUTE = "Resolute";
    static final String RAIDER = "Raider";

    @Override
    public String id() {
        return "dogfight";
    }

    @Override
    public String title() {
        return "DOGFIGHT";
    }

    @Override
    public String summary() {
        return "the Resolute flies, finds a raider, fights it, takes a hit, repairs, and disables it";
    }

    @Override
    public ArenaPlan arena() {
        return new ArenaPlan(-216, 14, -30, 84, 48);
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        CrewedShip resolute = new CrewedShip(RESOLUTE);
        CrewedShip raider = new CrewedShip(RAIDER);
        run.monitor(CombatSteps.narrator(resolute));
        run.monitor(CombatSteps.narrator(raider));
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());
        steps.add(ScenarioBuild.watch("watch-build",
                r -> centreOf(r.context().requireSite().cell(-34, 22, -38)),
                r -> centreOf(r.context().requireSite().cell(0, 8, 0))));
        steps.addAll(warship(ScenarioLifecycle.SETUP, RESOLUTE, r -> r.context().requireSite().cell(0, 1, 0), 70));
        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "resolute-board", resolute,
                EnumSet.allOf(CombatSteps.Station.class)));
        steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, "resolute-cores", resolute, CORE_CAP_WATTS));

        // Beat 3: a visible Helm maneuver, on the ice.
        steps.add(CombatSteps.helmBurn("helm-burn", resolute, 8.0, 100));

        // The raider arrives off the port beam, measured from wherever the Resolute came to rest.
        steps.addAll(raider(ScenarioLifecycle.RUNNING, RAIDER, RESOLUTE, 0.0));
        steps.add(CombatSteps.board(ScenarioLifecycle.RUNNING, "raider-board", raider,
                EnumSet.of(CombatSteps.Station.TACTICAL, CombatSteps.Station.ENGINEERING)));
        steps.add(CombatSteps.capReactors(ScenarioLifecycle.RUNNING, "raider-cores", raider, CORE_CAP_WATTS));
        steps.add(CombatSteps.claims(ScenarioLifecycle.RUNNING, "claims", List.of(resolute), List.of(raider)));
        List<CrewedShip> fleet = List.of(resolute, raider);
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "raider-arrives", "announce the raider",
                r -> r.beat("Raider arrived " + Math.round(FleetGeometry.STANDOFF)
                        + " m off the Resolute's port beam")));
        steps.add(CombatSteps.cut("watch-raider", raider, resolute, fleet, CombatSteps.SHOT_HOLD_TICKS));

        // Beats 4 and 5: sensors, designation, lock.
        steps.add(CombatSteps.awaitContact("resolute-sensors", resolute, raider, ScanTier.DEEP));
        steps.add(CombatSteps.designate("resolute-designate", resolute, raider));
        steps.add(CombatSteps.awaitLock("resolute-lock", resolute, raider));

        // Beats 6 to 10: the first volley.
        steps.add(CombatSteps.fire("resolute-beam", resolute, raider));
        steps.add(CombatSteps.launch("resolute-torpedo", resolute, raider));

        // Beats 11 to 13: the raider answers until it causes a real consequence.
        steps.add(CombatSteps.cut("watch-resolute", resolute, raider, fleet, CombatSteps.SHOT_HOLD_TICKS));
        steps.add(CombatSteps.awaitContact("raider-sensors", raider, resolute, ScanTier.DEEP));
        steps.add(CombatSteps.designate("raider-designate", raider, resolute));
        steps.add(CombatSteps.awaitLock("raider-lock", raider, resolute));
        int[] salvos = {0};
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "return-fire-count", "count the raider's salvos", r -> {
            salvos[0]++;
            if (salvos[0] > MAX_RETURN_SALVOS) {
                throw new ScenarioException("the raider fired " + MAX_RETURN_SALVOS
                        + " salvos without causing a subsystem consequence aboard the Resolute");
            }
        }));
        steps.add(CombatSteps.fire("return-beam", raider, resolute));
        steps.add(CombatSteps.launch("return-torpedo", raider, resolute));
        steps.add(CombatSteps.awaitConsequence("consequence", resolute, 100, "return-fire-count"));

        // Beat 14: damage control.
        steps.add(CombatSteps.repair("damage-control", resolute, EnumSet.of(RepairKind.CONDUIT, RepairKind.COMPONENT),
                DevCascadeHull.CRITICAL_CONDUIT_CELL, 8));

        // Beats 15 and 16: keep fighting until the raider cannot.
        int[] volleys = {0};
        steps.add(CombatSteps.cut("watch-raider-again", raider, resolute, fleet, CombatSteps.SHOT_HOLD_TICKS));
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "volley", "start a volley", r -> {
            volleys[0]++;
            r.beat("Resolute: volley " + volleys[0]);
        }));
        steps.add(CombatSteps.designate("volley-designate", resolute, raider));
        steps.add(CombatSteps.fire("volley-beam", resolute, raider));
        steps.add(CombatSteps.launch("volley-torpedo", resolute, raider));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "volley-assess", "the volley's effect to settle", 200,
                r -> { },
                r -> {
                    if (CombatSteps.dark(r.context(), raider)) {
                        return StepOutcome.DONE;
                    }
                    if (r.stepElapsedTicks() < 40) {
                        return StepOutcome.CONTINUE;
                    }
                    if (volleys[0] >= MAX_VOLLEYS
                            || new ScenarioReadouts(r.context().systems()).roundsLoaded(resolute.ship(r.context())
                                    .key()) == 0) {
                        return StepOutcome.fail("the raider still has power after " + volleys[0]
                                + " volleys and the Resolute has "
                                + new ScenarioReadouts(r.context().systems()).roundsLoaded(resolute.ship(r.context())
                                        .key())
                                + " torpedoes left");
                    }
                    return StepOutcome.goTo("volley");
                },
                r -> ""));
        steps.add(CombatSteps.awaitDisabled("outcome", raider, resolute));
        return steps;
    }

    // ------------------------------------------------------------------ shared by the other scenarios

    /**
     * The warship's pad and build steps.
     *
     * @param phase setup or running
     * @param name its scenario name
     * @param plate where its plate goes
     * @param slide how far along +Z its pad reaches, for a hull that will fly
     * @return the steps
     */
    static List<ScenarioStep> warship(
            ScenarioLifecycle phase, String name, java.util.function.Function<ScenarioRun, BlockCell> plate,
                    int slide) {
        List<ScenarioStep> steps = new ArrayList<>();
        String key = ScenarioShip.keyOf(name);
        steps.add(ScenarioBuild.pad(phase, key + "-pad", r -> {
            BlockCell at = plate.apply(r);
            return BlockRegion.between(new BlockCell(at.x() - 12, at.y() - 1, at.z() - 10),
                    new BlockCell(at.x() + 10, at.y() - 1, at.z() + slide));
        }));
        steps.addAll(ScenarioBuild.ship(phase, name, plate,
                (r, ship) -> offset(ship.plateCentre(), ScenarioHulls.WARSHIP_FROM_PLATE),
                (r, ship) -> ScenarioHulls.warship(),
                ScenarioBuild.fitted(
                        List.of(StationRoles.HELM, StationRoles.TACTICAL, StationRoles.ENGINEERING,
                                StationRoles.DAMAGE_CONTROL),
                        WeaponTypes.SPINAL_MOUNT, 1, LauncherTypes.LAUNCHER_MOUNT, 1, LauncherTypes.MAGAZINE, 2,
                        SensorTypes.SURVEY_ARRAY, 1, PowerTypes.GENERATOR, 7, ThrusterTypes.MAIN_ENGINE, 4,
                        ShieldEmitterTypes.EMITTER, 2)));
        steps.add(ScenarioStep.act(phase, key + "-built", "announce the ship", r ->
                r.beat(name + " built: " + ScenarioHulls.warship().size() + " blocks, "
                        + r.context().systems().registry().recordsOf(r.context().ship(name).key()).size()
                        + " components discovered")));
        return steps;
    }

    /**
     * A raider's pad and build steps, placed on a bearing from a warship's aim point.
     *
     * @param phase setup or running
     * @param name its scenario name
     * @param warship the warship it faces
     * @param bearingDegrees 0 is due west of the aim point
     * @return the steps
     */
    static List<ScenarioStep> raider(ScenarioLifecycle phase, String name, String warship, double bearingDegrees) {
        List<ScenarioStep> steps = new ArrayList<>();
        String key = ScenarioShip.keyOf(name);
        BlockCell[] plate = new BlockCell[1];
        WorldPoint[] aim = new WorldPoint[1];
        steps.add(ScenarioStep.act(phase, key + "-place", "measure where " + name + " stands", r -> {
            ScenarioReadouts read = new ScenarioReadouts(r.context().systems());
            aim[0] = FleetGeometry.aim(read, r.context().ship(warship));
            plate[0] = FleetGeometry.raiderPlate(r.context().requireSite(), aim[0], bearingDegrees);
            BlockRegion pad = FleetGeometry.raiderPad(plate[0]);
            if (!contains(r.context().requireSite().volume(), pad)) {
                throw new ScenarioException(name + "'s pad at " + pad.min() + ".." + pad.max()
                        + " falls outside the surveyed arena; " + warship + " drifted too far");
            }
        }));
        steps.add(ScenarioBuild.pad(phase, key + "-pad", r -> FleetGeometry.raiderPad(plate[0])));
        steps.addAll(ScenarioBuild.ship(phase, name, r -> plate[0],
                (r, ship) -> ship.plateCentre(),
                (r, ship) -> {
                    var layout = FleetGeometry.raiderLayout(
                            new ScenarioReadouts(r.context().systems()).frame(ship)
                                    .orElseThrow(() -> new ScenarioException(name + " has no frame")),
                            ship.plateCentre(), aim[0]);
                    // Off the beam, the launcher line cannot run through the aim point: the raider
                    // faces east and the warship is off its axis. Its mounts keep Issue #171's place
                    // on the wall, level with the aim point, and it fights with guided rounds.
                    return ScenarioHulls.raider(bearingDegrees == 0.0 ? layout
                            : new ScenarioHulls.RaiderLayout(layout.launcherY(), -FleetGeometry.RAIDER_SHIFT));
                },
                ScenarioBuild.fitted(List.of(StationRoles.TACTICAL, StationRoles.ENGINEERING),
                        WeaponTypes.SPINAL_MOUNT, 1, LauncherTypes.LAUNCHER_MOUNT, 1, LauncherTypes.MAGAZINE, 1,
                        SensorTypes.SURVEY_ARRAY, 1, PowerTypes.GENERATOR, 2, ShieldEmitterTypes.EMITTER, 4)));
        return steps;
    }

    static WorldPoint battleVantage(ScenarioRun run, List<String> ships) {
        ScenarioReadouts read = new ScenarioReadouts(run.context().systems());
        List<WorldPoint> anchors = new ArrayList<>();
        for (String name : ships) {
            read.frame(run.context().ship(name)).ifPresent(frame -> anchors.add(frame.worldAnchor()));
        }
        return FleetGeometry.vantage(anchors, 55.0, 28.0);
    }

    static WorldPoint centreOfShips(ScenarioRun run, List<String> ships) {
        ScenarioReadouts read = new ScenarioReadouts(run.context().systems());
        List<WorldPoint> anchors = new ArrayList<>();
        for (String name : ships) {
            read.frame(run.context().ship(name)).ifPresent(frame -> anchors.add(frame.worldAnchor()));
        }
        return FleetGeometry.centre(anchors);
    }

    static WorldPoint centreOf(BlockCell cell) {
        return new WorldPoint(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
    }

    static BlockCell offset(BlockCell a, BlockCell b) {
        return new BlockCell(a.x() + b.x(), a.y() + b.y(), a.z() + b.z());
    }

    private static boolean contains(BlockRegion outer, BlockRegion inner) {
        return inner.min().x() >= outer.min().x() && inner.min().z() >= outer.min().z()
                && inner.max().x() <= outer.max().x() && inner.max().z() <= outer.max().z()
                && inner.min().y() >= outer.min().y() && inner.max().y() <= outer.max().y();
    }
}
