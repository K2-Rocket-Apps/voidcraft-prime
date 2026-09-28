package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.application.damage.DamageClaim;
import dev.voidcraft.domain.atmosphere.AirlockRequestResult;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.viewscreen.HullCameraTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.atmosphere.AirlockPhase;
import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.atmosphere.AirlockStatus;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * {@code /voidcraftdev scenario sandbox}: the <i>Endeavour</i>, every console on her bridge and
 * nobody at any of them, with a shielded target drone off her bow — for a player to board, fly and
 * fight by hand.
 *
 * <p>Nothing is crewed. For one moment during setup an engineer sits at her Engineering console to
 * cap her four warp cores at {@value #CORE_CAP_WATTS} W each through the console's own
 * {@code reactor.set_target} (#241: a placed core declares more output than it can shed), and then
 * stands down, releasing the console, before anything else happens. Every console is then free:
 * right-click one and it opens for you, holds its lease for you, and acts on this ship.
 *
 * <p>The arena is not guarded, unlike the scripted fights: the point is that you use it.
 *
 * <p><b>Boarding.</b> Her hull is sealed and her life support holds pressure, so the only way in is
 * the starboard airlock, and a pressure door has no handle — it moves only when an airlock cycles it or
 * Damage Control commands it. So this scenario keeps the lock for you: walk up to the outer door and
 * it cycles to let you in; step into the lock and it cycles you through; walk up to the inner door
 * from inside and it cycles to let you out. Each of those is one {@code airlock.request_cycle}, the
 * request {@code /voidcraftdev airlock cycle} makes, and the pump, the pressure interlock and the
 * doors are the production airlock's. The keeper reads where you stand; it never moves you.
 *
 * <p><b>Damage.</b> You may damage the drone and the Endeavour, and nobody else may, for this run
 * only: so your shots at the drone commit, and so {@code /voidcraftdev fire} from the drone's turret
 * at the Endeavour gives her damage control something real to do.
 */
public final class SandboxScenario implements ScenarioDefinition {

    static final int CORE_CAP_WATTS = 450;

    /** Metres from the Endeavour's beam turret to the drone's face: inside a beam's 128 cells. */
    static final int DRONE_RANGE = 90;

    /** How long the standing step waits before renewing itself, inside a step's longest timeout. */
    static final int HOLD_TICKS = 5_000;

    /** How often the airlock keeper looks at where you stand. */
    static final int KEEPER_PERIOD = 5;

    /** How long the keeper waits before asking a lock that is standing idle again. */
    static final int KEEPER_RETRY_TICKS = 120;

    static final String ENDEAVOUR = "Endeavour";
    static final String DRONE = "Target Drone";

    @Override
    public String id() {
        return "sandbox";
    }

    @Override
    public String title() {
        return "SANDBOX";
    }

    @Override
    public String summary() {
        return "the Endeavour, every console on her bridge and nobody at them, with a target drone off her"
                + " bow: board her through the starboard airlock and fly and fight her yourself";
    }

    @Override
    public ArenaPlan arena() {
        return new ArenaPlan(-20, 20, -26, 130, 24);
    }

    @Override
    public boolean guardsArena() {
        return false;
    }

    @Override
    public List<ShipOption> ships() {
        return List.of(CommandShips.ENDEAVOUR);
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        CrewedShip endeavour = new CrewedShip(ENDEAVOUR);
        Keeper keeper = new Keeper();
        run.monitor(CombatSteps.narrator(endeavour));
        run.monitor(keeper::observe);
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());
        steps.addAll(endeavour(endeavour));
        // The drone, on the line of her beam turret.
        BlockCell[] dronePlate = new BlockCell[1];
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "drone-place", "measure where the drone stands", r -> {
            ScenarioContext ctx = r.context();
            ScenarioShip ship = endeavour.ship(ctx);
            WorldPoint muzzle = new ScenarioReadouts(ctx.systems()).world(ship, ship.local(EndeavourHull.BEAM))
                    .orElseThrow(() -> new ScenarioException(ENDEAVOUR + " has no readable frame"));
            dronePlate[0] = new BlockCell((int) Math.floor(muzzle.x()), ctx.requireSite().padY() + 1,
                    (int) Math.floor(muzzle.z()) + DRONE_RANGE + 4);
        }));
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "drone-pad", r -> BlockRegion.between(
                new BlockCell(dronePlate[0].x() - 8, dronePlate[0].y() - 1, dronePlate[0].z() - 6),
                new BlockCell(dronePlate[0].x() + 8, dronePlate[0].y() - 1, dronePlate[0].z() + 6))));
        steps.addAll(ScenarioBuild.ship(ScenarioLifecycle.SETUP, DRONE, r -> dronePlate[0],
                (r, ship) -> ship.plateCentre(), (r, ship) -> EndeavourHull.targetDrone(),
                ScenarioBuild.fitted(List.of(StationRoles.TACTICAL), PowerTypes.GENERATOR, 2,
                        ShieldEmitterTypes.EMITTER, 1, WeaponTypes.BEAM_MOUNT, 1)));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "claims", "let the player damage both ships", r -> {
            ScenarioContext ctx = r.context();
            ctx.systems().damage().watch(ctx.ship(DRONE).key());
            ctx.resources().hold(DRONE + " damage watch", () -> ctx.systems().damage().forget(ctx.ship(DRONE).key()));
            Optional<UUID> player = ctx.request().player();
            if (player.isEmpty()) {
                r.beat("No player started this run, so nobody may damage either ship");
                return;
            }
            ActorKey actor = ActorKeys.fromUuid(player.orElseThrow());
            for (String name : List.of(ENDEAVOUR, DRONE)) {
                try {
                    ctx.systems().protection().scoped().grant(ctx.scope(), ctx.ship(name).key(),
                            new DamageClaim(actor, Set.of()), ctx.systems().protection().fileClaims());
                } catch (IllegalStateException refused) {
                    throw new ScenarioException(refused.getMessage());
                }
            }
            r.note("damage claims scoped to " + ctx.scope() + " for " + actor);
        }));
        steps.add(keeper.find(endeavour));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "briefing", "tell the player where everything is",
                r -> briefing(r, endeavour, keeper)));

        // Hers until stopped: one step that renews itself before its timeout, for as long as she stands.
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "yours", "you to fly and fight the Endeavour",
                HOLD_TICKS + 1, held -> { },
                held -> held.stepElapsedTicks() >= HOLD_TICKS ? StepOutcome.goTo("yours") : StepOutcome.CONTINUE,
                held -> "the Endeavour is yours; /voidcraftdev scenario stop takes her away"));
        return steps;
    }

    /**
     * The Endeavour's pad, build and fitting, and the one moment anybody sits aboard her: a setup
     * engineer caps her cores and stands down, leaving every console free.
     *
     * @param endeavour her crew record, whose setup engineer is released again
     * @return the setup steps
     */
    static List<ScenarioStep> endeavour(CrewedShip endeavour) {
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "endeavour-pad", r -> {
            BlockCell at = r.context().requireSite().cell(0, 1, 0);
            return BlockRegion.between(new BlockCell(at.x() - 14, at.y() - 1, at.z() - 22),
                    new BlockCell(at.x() + 14, at.y() - 1, at.z() + 34));
        }));
        steps.addAll(ScenarioBuild.ship(ScenarioLifecycle.SETUP, ENDEAVOUR,
                r -> r.context().requireSite().cell(0, 1, 0),
                (r, ship) -> ship.plateCentre(), (r, ship) -> EndeavourHull.blueprint(), fitted()));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "endeavour-built", "announce the ship", r -> r.beat(
                ENDEAVOUR + " built: " + EndeavourHull.blueprint().size() + " blocks, "
                        + r.context().systems().registry().recordsOf(endeavour.ship(r.context()).key()).size()
                        + " components discovered, " + EndeavourHull.CONSOLES + " consoles bound")));

        // The one moment anybody sits aboard: cap the cores, then stand down.
        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "setup-engineer", endeavour,
                EnumSet.of(CombatSteps.Station.ENGINEERING)));
        steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, "endeavour-cores", endeavour, CORE_CAP_WATTS));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "setup-engineer-leaves",
                "stand the setup engineer down", r -> {
                    ScenarioContext ctx = r.context();
                    ctx.crew().release(endeavour.engineer(), ctx.now());
                    endeavour.engineer = null;
                    r.beat(ENDEAVOUR + ": the setup engineer stood down; every console is free");
                }));
        return steps;
    }

    static ScenarioBuild.Fitted fitted() {
        return ScenarioBuild.fitted(
                List.of(StationRoles.HELM, StationRoles.TACTICAL, StationRoles.ENGINEERING, StationRoles.SCIENCE,
                        StationRoles.CAPTAIN, StationRoles.DAMAGE_CONTROL, StationRoles.VIEWSCREEN),
                PowerTypes.GENERATOR, EndeavourHull.WARP_CORE.size(),
                PowerTypes.STORAGE, EndeavourHull.STORAGE.size(),
                PowerTypes.BREAKER, 1,
                ShieldEmitterTypes.EMITTER, 6,
                WeaponTypes.BEAM_MOUNT, 1,
                LauncherTypes.LAUNCHER_MOUNT, 1,
                LauncherTypes.MAGAZINE, EndeavourHull.MAGAZINES.size(),
                SensorTypes.SURVEY_ARRAY, 1,
                SensorTypes.SEARCH_ARRAY, 1,
                PointDefenseTypes.MOUNT, 1,
                ThrusterTypes.MAIN_ENGINE, EndeavourHull.MAIN_ENGINES.size(),
                ThrusterTypes.MANEUVERING_THRUSTER, 18,
                ThrusterTypes.LIFT_ENGINE, EndeavourHull.LIFT_ENGINES.size(),
                AtmosphereTypes.LIFE_SUPPORT, EndeavourHull.LIFE_SUPPORT.size(),
                AtmosphereTypes.AIRLOCK_CONTROLLER, 1,
                AtmosphereTypes.DOOR, EndeavourHull.OUTER_DOOR.size() + EndeavourHull.INNER_DOOR.size(),
                HullCameraTypes.HULL_CAMERA, EndeavourHull.CAMERAS.size());
    }

    private static void briefing(ScenarioRun run, CrewedShip endeavour, Keeper keeper) {
        ScenarioContext ctx = run.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ScenarioShip ship = endeavour.ship(ctx);
        WorldPoint door = read.world(ship, ship.local(EndeavourHull.OUTER_DOOR.get(0)))
                .orElseThrow(() -> new ScenarioException(ENDEAVOUR + " has no readable frame"));
        run.beat(String.format(Locale.ROOT, "%s is yours. Board through the starboard airlock at %.0f %.0f %.0f:"
                + " walk up to the outer door and the lock cycles you in.", ENDEAVOUR, door.x(), door.y(), door.z()));
        run.beat("Bridge, forward: main viewscreen on the front wall; Helm (left) and Tactical (right) facing it;"
                + " Captain behind them, with the viewscreen console beside him (one click puts her bow, stern,"
                + " either side, up, down or a chase view on the screen; the Captain's Viewer page does the same);"
                + " Science and Damage Control to starboard; Engineering and a viewport to"
                + " port. A second Engineering console stands by the warp core aft.");
        run.beat("Helm flies her. Tactical fires the nose beam turret and, once Science or Tactical has"
                + " designated a contact, launches torpedoes (they arm after about 150 m). Engineering sets the"
                + " cores and shield allocation. " + DRONE + " stands " + DRONE_RANGE + " m off her bow.");
        run.beat("Make the drone shoot back: /voidcraftdev fire " + ctx.ship(DRONE).key().value() + " "
                + read.components(ctx.ship(DRONE).key(), WeaponTypes.BEAM_MOUNT).get(0).key().value()
                + "   Cycle the lock by hand: /voidcraftdev airlock cycle " + ship.key().value() + " "
                + keeper.controller.value() + " interior|exterior");
    }

    /**
     * Where the player stands, relative to the Endeavour's starboard airlock: outside its outer door,
     * inside the lock, inside the ship by its inner door, or elsewhere.
     */
    enum Zone {
        ELSEWHERE, OUTSIDE, LOCK, INSIDE;

        static Zone of(ModelPoint blueprint) {
            double x = blueprint.x();
            double y = blueprint.y();
            double z = blueprint.z();
            if (z >= 4.0 && z < 6.0 && y >= 1.5 && y < 4.0 && x >= -6.0 && x < -4.0) {
                return LOCK;
            }
            // Each doorway counts as the side it opens from: a player standing in the outer door
            // is still outside, and one standing in the inner door is still inside.
            if (z >= 2.0 && z < 7.0 && y >= -1.0 && y < 4.5 && x >= -11.0 && x < -6.0) {
                return OUTSIDE;
            }
            if (z >= 3.0 && z < 7.0 && y >= 1.5 && y < 4.5 && x >= -4.0 && x < -1.0) {
                return INSIDE;
            }
            return ELSEWHERE;
        }
    }

    /**
     * Cycles the starboard airlock for the player as they walk up to it: the scripted equivalent of a
     * door sensor, pressing the one key a crew member at the lock would press. It reads committed
     * state only; the cycle is the production airlock's.
     */
    static final class Keeper {
        ComponentKey controller;

        /**
         * The step that finds her starboard airlock's controller, which this keeper then cycles.
         *
         * @param endeavour her crew record
         * @return the step
         */
        ScenarioStep find(CrewedShip endeavour) {
            return ScenarioStep.act(ScenarioLifecycle.SETUP, "airlock", "find the starboard airlock", r -> {
                ScenarioContext ctx = r.context();
                ScenarioShip ship = endeavour.ship(ctx);
                controller = new ScenarioReadouts(ctx.systems())
                        .componentAt(ship.key(), AtmosphereTypes.AIRLOCK_CONTROLLER,
                                ship.local(EndeavourHull.AIRLOCK_CONTROLLER))
                        .map(ComponentRecord::key)
                        .orElseThrow(() -> new ScenarioException(
                                ENDEAVOUR + "'s airlock controller was not discovered"));
            });
        }

        private Zone last = Zone.ELSEWHERE;
        private AirlockSide destination;
        private long lastRequest = Long.MIN_VALUE / 2;
        private AirlockSide lastSide;

        void observe(ScenarioRun run) {
            boolean live = run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle() == ScenarioLifecycle.STAGED;
            if (controller == null || !live || run.elapsedTicks() % KEEPER_PERIOD != 0) {
                return;
            }
            ScenarioContext ctx = run.context();
            Optional<UUID> player = ctx.request().player();
            if (player.isEmpty()) {
                return;
            }
            ScenarioShip ship = ctx.ship(ENDEAVOUR);
            Optional<WorldPoint> standing = ctx.stage().observerPosition(player.orElseThrow(), ctx.dimension());
            Optional<ShipFrame> frame = new ScenarioReadouts(ctx.systems()).frame(ship);
            if (standing.isEmpty() || frame.isEmpty()) {
                return;
            }
            ModelPoint local = frame.orElseThrow().toModel(standing.orElseThrow());
            Zone now = Zone.of(new ModelPoint(local.x() - ship.hullOrigin().x(), local.y() - ship.hullOrigin().y(),
                    local.z() - ship.hullOrigin().z()));
            Zone before = last;
            last = now;
            if (now == Zone.LOCK && before != Zone.LOCK) {
                // Where someone stepping into the lock is going is decided the moment they step in,
                // and kept while they stand there: it is the side they did not come from.
                destination = before == Zone.OUTSIDE ? AirlockSide.INTERIOR
                        : before == Zone.INSIDE ? AirlockSide.EXTERIOR : null;
            }
            AirlockSide wanted = switch (now) {
                case OUTSIDE -> AirlockSide.EXTERIOR;
                case INSIDE -> AirlockSide.INTERIOR;
                case LOCK -> destination;
                case ELSEWHERE -> null;
            };
            if (wanted == null) {
                return;
            }
            boolean entered = now != before;
            boolean idleAgain = !entered && idle(ctx, ship)
                    && run.elapsedTicks() - lastRequest >= KEEPER_RETRY_TICKS;
            // A door sensor holds a door open while someone stands at it: asking again for the side
            // it is already open to restarts the airlock's own unlocked hold. Without this the door
            // resealed five seconds after opening, before a player had climbed the boarding steps.
            boolean holding = !entered && openTo(ctx, ship, wanted);
            if (!entered && !idleAgain && !holding) {
                return;
            }
            if (holding) {
                Optional<ShipHandle> held = ship.handle(ctx.systems().directory());
                held.ifPresent(handle -> ctx.systems().airlocks().requestCycle(handle, controller, wanted, ctx.now()));
                return;
            }
            Optional<ShipHandle> handle = ship.handle(ctx.systems().directory());
            if (handle.isEmpty()) {
                return;
            }
            AirlockRequestResult result = ctx.systems().airlocks().requestCycle(
                    handle.orElseThrow(), controller, wanted, ctx.now());
            lastRequest = run.elapsedTicks();
            lastSide = wanted;
            run.beat("Airlock: cycling to the " + wanted.name().toLowerCase(Locale.ROOT) + " for you"
                    + result.fault().map(fault -> " - refused: " + fault).orElse(""));
        }

        private Optional<AirlockStatus> status(ScenarioContext ctx, ScenarioShip ship) {
            return ctx.systems().airlocks().last(ship.key()).flatMap(view -> view.airlocks().stream()
                    .filter(lock -> lock.controller().equals(controller)).findFirst());
        }

        private boolean idle(ScenarioContext ctx, ScenarioShip ship) {
            return status(ctx, ship).map(lock -> lock.phase() == AirlockPhase.IDLE).orElse(false);
        }

        private boolean openTo(ScenarioContext ctx, ScenarioShip ship, AirlockSide side) {
            return status(ctx, ship).map(lock -> lock.phase() == AirlockPhase.UNLOCKED && lock.target() == side)
                    .orElse(false);
        }
    }
}
