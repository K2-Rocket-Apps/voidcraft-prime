package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.domain.match.SideId;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ewar.EwarMode;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** A hands-on engagement using the normal fleet, station, IFF, movement and sensing paths. */
final class TacticalPlaytestScenario implements ScenarioDefinition {

    private static final String CAPITAL = "Capital";
    private static final String ESCORT = "Escort";

    private final boolean formation;

    TacticalPlaytestScenario(boolean formation) {
        this.formation = formation;
    }

    @Override
    public String id() {
        return formation ? "tactical-range" : "tactical";
    }

    @Override
    public String title() {
        return "TACTICAL PLAYTEST";
    }

    @Override
    public String summary() {
        if (formation) {
            return "five contacts with USS Strake abeam at 350 m and a forward-facing phaser on each side";
        }
        return "a fitted Endeavour, an allied escort, USS Strake, three corvettes and a capital refit with decoys";
    }

    @Override
    public boolean guardsArena() {
        return false;
    }

    @Override
    public boolean staged() {
        return true;
    }

    @Override
    public Optional<ScenarioSize> size() {
        return Optional.of(formation ? new ScenarioSize("corvettes", 2, 2, 2) : new ScenarioSize("corvettes", 3, 3, 3));
    }

    @Override
    public ArenaPlan arena() {
        // Reserve the full 109-block Strake pad beyond the flagship's bow.
        return formation ? new ArenaPlan(-724, 192, -152, 414, 28) : new ArenaPlan(-136, 136, -136, 166, 28);
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        // In orbit the ships float. Packed ice beneath them obstructs the optical camera.
        boolean pads = !new DimensionKey("voidcraft", "space").equals(run.context().dimension());
        var extras = new ArrayList<ScenarioStep>();
        // The demo's blade escort, built and powered like the sandbox ship. Keep the bow gun lane clear.
        extras.addAll(SandboxScenario.strake(new CrewedShip(SandboxScenario.STRAKE), "blade",
                formation ? 33 : -42, formation ? 350 : 104,
                formation ? BlockFacing.EAST : BlockFacing.NORTH, pads));
        if (formation) {
            // Horizon occupies the distant lane. Both her hull and her return come from the real cruiser.
            extras.addAll(SandboxScenario.horizonBuild(CAPITAL, -680, 230, pads));
        } else {
            Blueprint refit = EndeavourTwoHull.blueprint();
            refit.set(new BlockCell(0, 5, 22), EwarTypes.DECOY_LAUNCHER_BLOCK, BlockFacing.SOUTH);
            extras.addAll(SandboxScenario.endeavour(new CrewedShip(CAPITAL), "capital", 82, 90,
                    BlockFacing.SOUTH, pads, refit, SandboxScenario.fitted()));
        }
        // The escort has to see both the flagship and Strake with her port array.
        int escortX = formation ? 154 : 111;
        int escortZ = formation ? 115 : 45;
        if (pads) {
            extras.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "escort-pad", r -> {
                BlockCell at = r.context().requireSite().cell(escortX, 0, escortZ);
                return BlockRegion.between(at.offset(-8, 0, -6), at.offset(8, 0, 6));
            }));
        }
        extras.addAll(ScenarioBuild.ship(ScenarioLifecycle.SETUP, ESCORT,
                r -> r.context().requireSite().cell(escortX, 1, escortZ), (r, ship) -> ship.plateCentre(),
                (r, ship) -> escort(),
                ScenarioBuild.fitted(List.of(StationRoles.TACTICAL), PowerTypes.GENERATOR, 2,
                        ShieldEmitterTypes.EMITTER, 1)));
        // The dead-ahead gunship masks the distant broadside from both the dishes and the guns.
        // The 45-degree quarter is outside the forward search array's 240-degree cone.
        var stations = formation ? List.of(FleetScenario.STATIONS.get(2),
                new FleetScenario.Station("off her starboard quarter", 17, 320, new BlockCell(-9, 3, -9), true))
                : FleetScenario.STATIONS;
        return FleetScenario.script(run, ship -> flagship(ship, pads), extras, List.of(
                ScenarioStep.act(ScenarioLifecycle.SETUP, "tactical-commission", "assign sides",
                        this::commission)), pads, stations);
    }

    private static Blueprint escort() {
        // The second Tactical crew needs its own plot of both the flagship and the forward firing lane.
        Blueprint hull = EndeavourHull.targetDrone();
        // A second player needs a deck behind the outward-facing Tactical station.
        hull.fill(new BlockCell(-2, 1, 4), new BlockCell(2, 1, 7), ScenarioHulls.PLATING);
        hull.set(new BlockCell(-3, 2, 4), SensorTypes.SEARCH_ARRAY_BLOCK, BlockFacing.WEST);
        return hull;
    }

    private List<ScenarioStep> flagship(CrewedShip ship, boolean pads) {
        // A new, face-fed branch from the original nose spine. Both dishes see the forward gunship.
        Blueprint hull = EndeavourHull.blueprint();
        // The two added sensors draw 490 W. One capital core keeps the shields and nose bus fully served.
        hull.set(EndeavourHull.WARP_CORE.get(0), EndeavourTwoHull.capital(PowerTypes.REACTOR_CORE_BLOCK));
        hull.set(new BlockCell(0, 5, 22), PowerTypes.CONDUIT_BLOCK);
        hull.set(new BlockCell(0, 6, 22), PowerTypes.CONDUIT_BLOCK);
        hull.set(new BlockCell(-1, 6, 22), SensorTypes.FIRE_CONTROL_ARRAY_BLOCK, BlockFacing.SOUTH);
        hull.set(new BlockCell(1, 6, 22), SensorTypes.STRUCTURAL_SCANNER_BLOCK, BlockFacing.SOUTH);
        if (formation) {
            // Keep Endeavour's two side feeds. The light arrays cannot reach 360 m, and their
            // outboard arcs miss the forward lane. Aim the range refit along the hull instead.
            var array = GradedBlocks.variant(WeaponTypes.PHASER_ARRAY_BLOCK, ComponentGrade.SUPERCAPITAL);
            hull.set(EndeavourHull.PORT_PHASER, array, BlockFacing.SOUTH);
            hull.set(EndeavourHull.STARBOARD_PHASER, array, BlockFacing.SOUTH);
        } else {
            // Refit one array for the original 110 m engagement down the firing lane.
            hull.clear(EndeavourHull.STARBOARD_PHASER);
            hull.set(new BlockCell(0, 6, 23), WeaponTypes.PHASER_ARRAY_BLOCK, BlockFacing.SOUTH);
        }
        return SandboxScenario.endeavour(ship, "", 0, 0, BlockFacing.SOUTH, pads, hull, SandboxScenario.fitted());
    }

    private void commission(ScenarioRun run) {
        var ctx = run.context();
        var sides = ctx.systems().sides();
        if (sides.ships() != 0 || sides.crew() != 0) {
            throw new ScenarioException("A match already owns the sides");
        }
        var capital = ctx.ship(CAPITAL);
        var pilot = ctx.crew().seat("Capital pilot", capital, StationRoles.HELM, true);
        var science = ctx.crew().seat("Capital science", capital, StationRoles.SCIENCE, true);
        ctx.resources().hold("playtest sides", sides::clear);
        var blue = new SideId("Blue");
        var red = new SideId("Red");
        var own = ctx.ship(FleetScenario.ENDEAVOUR);
        var escort = ctx.ship(ESCORT);
        for (var ship : ctx.ships()) {
            sides.assignShip(ship.key(), ship == own || ship == escort ? blue : red);
        }
        ctx.request().player().ifPresent(player -> sides.assignCrew(ActorKeys.fromUuid(player), own.key()));
        // A two-player developer run can commission an Escort gunner by UUID at scenario setup.
        // This is a normal crew assignment, cleared along with the sides when the run ends.
        if (formation) {
            Optional.ofNullable(System.getProperty("voidcraft.scenario.tactical.escort"))
                    .map(java.util.UUID::fromString)
                    .filter(player -> !ctx.request().player().equals(Optional.of(player)))
                    .ifPresent(player -> sides.assignCrew(ActorKeys.fromUuid(player), escort.key()));
        }
        for (var seat : ctx.crew().seats()) {
            sides.assignCrew(seat.actor(), seat.ship());
        }
        if (formation) {
            var blade = ctx.ship(SandboxScenario.STRAKE);
            var helm = ctx.crew().seat("Strake pilot", blade, StationRoles.HELM, true);
            sides.assignCrew(helm.actor(), blade.key());
            run.monitor(new Crossing(helm, blade));
            run.beat("Blue: " + own + " and " + escort + ". Red: USS Strake, two corvettes and " + capital
                    + ". Select the distant contact for a capital phaser engagement.");
            return;
        }
        var read = new ScenarioReadouts(ctx.systems());
        var decoy = read.components(capital.key(), EwarTypes.DECOY_LAUNCHER).stream().findFirst()
                .orElseThrow(() -> new ScenarioException("Capital decoy launcher was not discovered"));
        var mode = new CommandEnvelope(science.session(), science.takeSequence(), StationCommandKinds.EWAR_SET_MODE,
                capital.handle(ctx.systems().directory()).orElseThrow(), science.station().id(),
                new CommandTarget.OnComponent(decoy.key()), new CommandPayload.EwarModePayload(EwarMode.BARRAGE));
        run.beat("Blue: " + own + " and " + escort + ". Red: USS Strake, the three corvettes and " + capital
                + ". Press T and wait for DEEP on the forward corvette. Start to release the capital patrol.");
        run.monitor(new Patrol(pilot, mode));
    }

    /** Close laterally on first impact, presenting the same broadside throughout the pass. */
    private static final class Crossing implements java.util.function.Consumer<ScenarioRun> {
        private final CrewSeat helm;
        private final ScenarioShip ship;
        private WorldPoint start;
        private long brakingTick;
        private boolean stopped;

        Crossing(CrewSeat helm, ScenarioShip ship) {
            this.helm = helm;
            this.ship = ship;
        }

        @Override
        public void accept(ScenarioRun run) {
            if (stopped || run.lifecycle() != ScenarioLifecycle.RUNNING) {
                return;
            }
            var ctx = run.context();
            var read = new ScenarioReadouts(ctx.systems());
            var position = read.world(ship, ship.plateCentre());
            if (start == null) {
                if (position.isEmpty()
                        || read.shieldTally(ship.key()).hits() == 0 && !read.damage(ship.key()).hullTouched()) {
                    return;
                }
                start = position.orElseThrow();
                brakingTick = run.elapsedTicks() + 220;
                run.note(ctx.crew().helm(helm, HelmManeuvers.PORT).describe());
            } else if (run.elapsedTicks() >= brakingTick || position.isEmpty()
                    || position.orElseThrow().distanceTo(start) >= 28) {
                run.note(ctx.crew().helm(helm, HelmManeuvers.ALL_STOP).describe());
                stopped = true;
            }
        }
    }

    private static final class Patrol implements java.util.function.Consumer<ScenarioRun> {
        private final CrewSeat pilot;
        private final CommandEnvelope launch;
        private int legs;
        private long next;

        Patrol(CrewSeat pilot, CommandEnvelope launch) {
            this.pilot = pilot;
            this.launch = launch;
        }

        @Override
        public void accept(ScenarioRun run) {
            if (run.lifecycle() != ScenarioLifecycle.RUNNING || run.elapsedTicks() < next) {
                return;
            }
            var ctx = run.context();
            if (legs == 0) {
                var answer = ctx.systems().gateway().submit(launch, ctx.now());
                run.beat("Capital decoy launcher: " + answer.status());
            }
            var point = ctx.requireSite().cell(legs++ % 2 == 0 ? 45 : 92, 18, 96);
            var action = ctx.crew().goTo(pilot, new WorldPoint(point.x() + 0.5, point.y(), point.z() + 0.5));
            run.note(action.describe());
            next = run.elapsedTicks() + 240;
        }
    }
}
