package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.application.damage.DamageClaim;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import dev.voidcraft.domain.atmosphere.AirlockRequestResult;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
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
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import dev.voidcraft.model.helm.HoverVertical;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * {@code /voidcraftdev scenario sandbox}: the <i>Endeavour</i>, every console on her bridge and
 * nobody at any of them, with a shielded target drone off her bow — for a player to board, fly and
 * fight by hand. The ship picker offers the USS Cosco first, as the default ({@link CoscoSandbox}):
 * {@code SandboxCoscoIntegrationTest} builds, fits and boards her end to end in process. The Endeavour
 * stays on offer ({@code scenario sandbox ship endeavour}) for a ship that is built in seconds.
 *
 * <p>Nothing is crewed. For one moment during setup an engineer sits at her Engineering console to
 * check the reactor targets and set up Helm. Her four capital cores can sustain their declared output.
 * Standard cores in scenario refits are held to their cooling limit (#241). The setup crew then stands down.
 * Every console is then free:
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

    private final HangarService hangars;

    public SandboxScenario() {
        this(null);
    }

    SandboxScenario(HangarService hangars) {
        this.hangars = hangars;
    }

    static final int STANDARD_CORE_CAP_WATTS = 450;
    /**
     * Strake carries six STANDARD cores and a denser thruster fit than the Endeavour. At the
     * Endeavour's 450 W cap the allocator PRIORITY-shed her lift/maneuvering bank even after every
     * hardpoint was on the plant. 700 W stays under the STANDARD core's 1024 W rating and clears
     * #241's overheat only when a core is driven harder than this by hand.
     */
    /** Matches {@link StrakeHull}'s six-core plant: 6 × 450 W = 2.7 kW without overheat scrams. */
    static final int STRAKE_CORE_CAP_WATTS = 450;

    /** Metres from the Endeavour's beam turret to the drone's face: inside a beam's 128 cells. */
    static final int DRONE_RANGE = 90;

    /** How long the standing step waits before renewing itself, inside a step's longest timeout. */
    static final int HOLD_TICKS = 5_000;

    /** How often the airlock keeper looks at where you stand. */
    static final int KEEPER_PERIOD = 5;

    /** How long the keeper waits before asking a lock that is standing idle again. */
    static final int KEEPER_RETRY_TICKS = 120;

    static final String ENDEAVOUR = "Endeavour";
    static final String STRAKE = "USS Strake";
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
        return "your command ship - the USS Cosco, the USS Tempest, or the Endeavour - with every console on her"
                + " bridge and nobody at them, and a target drone off her bow: board her through an airlock and fly and"
                + " fight her yourself";
    }

    @Override
    public ArenaPlan arena() {
        return new ArenaPlan(-20, 20, -26, 130, 24);
    }

    @Override
    public ArenaPlan arena(ScenarioRun run) {
        if (capital(run).isPresent()) {
            return CoscoSandbox.arena(capital(run).orElseThrow());
        }
        if (run.context().request().ship().flatMap(ResolutionRefit::byId).isPresent()) {
            return ResolutionRefit.ARENA;
        }
        if (strake(run)) {
            return new ArenaPlan(-28, 28, -60, 160, 28);
        }
        if (bastion(run)) {
            return BASTION_ARENA;
        }
        if (horizon(run)) {
            return new ArenaPlan(-28, 28, -52, 50, 32);
        }
        if (is(run, CommandShips.THESSALY)) {
            return THESSALY_ARENA;
        }
        if (is(run, CommandShips.CONCORDANCE)) {
            return CONCORDANCE_ARENA;
        }
        if (is(run, CommandShips.AETERNUM)) {
            return AETERNUM_ARENA;
        }
        return arena();
    }

    /**
     * The capital hull this run commands, or empty when it commands the Endeavour or Strake. A ship id
     * no capital hull answers to is a hand-authored command ship.
     */
    static Optional<HullProfile> capital(ScenarioRun run) {
        return run.context().request().ship().flatMap(HullProfile::byId);
    }

    /** The ground the USS Bastion needs: her 80 x 190 footprint and a margin, 44 high. */
    static final ArenaPlan BASTION_ARENA = new ArenaPlan(-46, 46, -102, 102, 44);

    /** Whether this run commands a given ship. */
    static boolean is(ScenarioRun run, ShipOption option) {
        return run.context().request().ship().map(id -> id.equals(option.id())).orElse(false);
    }

    /** The ground the USS Thessaly needs: her 52 x 184 footprint and a margin, 36 high. */
    static final ArenaPlan THESSALY_ARENA = new ArenaPlan(-30, 30, -96, 96, 36);

    /** The ground the USS Concordance needs: her 200 x 200 ring and a margin, 44 high. */
    static final ArenaPlan CONCORDANCE_ARENA = new ArenaPlan(-104, 104, -104, 104, 44);

    static final ArenaPlan AETERNUM_ARENA = new ArenaPlan(-98, 98, -128, 128, 72);

    /** Whether this run commands the USS Bastion. */
    static boolean bastion(ScenarioRun run) {
        return run.context().request().ship().map(id -> id.equals(CommandShips.BASTION.id())).orElse(false);
    }

    /** Whether this run commands the USS Strake. */
    static boolean endeavourTwo(ScenarioRun run) {
        return run.context().request().ship().map(id -> id.equals(CommandShips.ENDEAVOUR_2.id())).orElse(false);
    }

    static boolean endeavourThree(ScenarioRun run) {
        return run.context().request().ship().map(id -> id.equals(CommandShips.ENDEAVOUR_3.id())).orElse(false);
    }

    static boolean endeavourFour(ScenarioRun run) {
        return run.context().request().ship().map(id -> id.equals(CommandShips.ENDEAVOUR_4.id())).orElse(false);
    }

    static boolean endeavourFive(ScenarioRun run) {
        return run.context().request().ship().map(id -> id.equals(CommandShips.ENDEAVOUR_5.id())).orElse(false);
    }

    static boolean horizon(ScenarioRun run) {
        return run.context().request().ship().map(id -> id.equals(CommandShips.HORIZON.id())).orElse(false);
    }

    static boolean strake(ScenarioRun run) {
        return run.context().request().ship().map(id -> id.equals(CommandShips.STRAKE.id())).orElse(false);
    }

    @Override
    public boolean guardsArena() {
        return false;
    }

    @Override
    public List<ShipOption> ships() {
        return List.of(CommandShips.COSCO, CommandShips.TEMPEST, CommandShips.ENDEAVOUR,
                CommandShips.ENDEAVOUR_2, CommandShips.ENDEAVOUR_3, CommandShips.ENDEAVOUR_4, CommandShips.ENDEAVOUR_5,
                CommandShips.STRAKE, CommandShips.BASTION, CommandShips.HORIZON, CommandShips.THESSALY,
                CommandShips.CONCORDANCE, CommandShips.AETERNUM, ResolutionRefit.ONE.option, ResolutionRefit.TWO.option,
                ResolutionRefit.THREE.option, ResolutionRefit.FOUR.option, ResolutionRefit.FIVE.option);
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        Optional<HullProfile> capital = capital(run);
        if (capital.isPresent()) {
            return CoscoSandbox.script(run, capital.get());
        }
        Optional<ResolutionRefit> resolution = run.context().request().ship().flatMap(ResolutionRefit::byId);
        if (resolution.isPresent()) {
            return resolutionScript(run, resolution.orElseThrow());
        }
        if (strake(run)) {
            return strakeScript(run);
        }
        if (endeavourTwo(run)) {
            return endeavourTwoScript(run);
        }
        if (endeavourThree(run)) {
            return endeavourThreeScript(run);
        }
        if (endeavourFour(run)) {
            return refitScript(run, EndeavourFourHull.SHIP_NAME, SandboxScenario::endeavourFour, "supercapital");
        }
        if (endeavourFive(run)) {
            return refitScript(run, EndeavourFiveHull.SHIP_NAME, SandboxScenario::endeavourFive, "strategic");
        }
        if (bastion(run)) {
            return bastionScript(run);
        }
        if (horizon(run)) {
            return horizonScript(run);
        }
        if (is(run, CommandShips.THESSALY)) {
            return originalScript(run, ThessalyHull.SHIP_NAME, SandboxScenario::thessaly,
                    "a supercapital line-breaker: board through either deck-1 airlock amidships; the bridge is in the"
                            + " command keel on deck 5, her three reactor plants aft.");
        }
        if (is(run, CommandShips.CONCORDANCE)) {
            return originalScript(run, ConcordanceHull.SHIP_NAME, SandboxScenario::concordance,
                    "a strategic flagship: board through either ring airlock on deck 1; the flag bridge crowns the"
                            + " spindle, the battle bridge below it, a reactor plant at each quadrant of the ring.");
        }
        if (is(run, CommandShips.AETERNUM)) {
            return originalScript(run, AeternumFrame.NAME, ship -> aeternum(ship, hangars),
                    "a Strategic dreadnought with three bridges, four independent power buses and two shuttle bays.");
        }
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
        steps.add(claims(ENDEAVOUR));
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
     * Lets the player, and nobody else, damage the command ship and the drone for this run only: so
     * their shots at the drone commit, and so {@code /voidcraftdev fire} from the drone gives the
     * command ship's damage control something real to do.
     *
     * @param commandShip the command ship's scenario name
     * @return the step
     */
    static ScenarioStep claims(String commandShip) {
        return ScenarioStep.act(ScenarioLifecycle.SETUP, "claims", "let the player damage both ships", r -> {
            ScenarioContext ctx = r.context();
            ctx.systems().damage().watch(ctx.ship(DRONE).key());
            ctx.resources().hold(DRONE + " damage watch", () -> ctx.systems().damage().forget(ctx.ship(DRONE).key()));
            Optional<UUID> player = ctx.request().player();
            if (player.isEmpty()) {
                r.beat("No player started this run, so nobody may damage either ship");
                return;
            }
            ActorKey actor = ActorKeys.fromUuid(player.orElseThrow());
            for (String name : List.of(commandShip, DRONE)) {
                try {
                    ctx.systems().protection().scoped().grant(ctx.scope(), ctx.ship(name).key(),
                            new DamageClaim(actor, SKY), ctx.systems().protection().fileClaims());
                } catch (IllegalStateException refused) {
                    throw new ScenarioException(refused.getMessage());
                }
            }
            r.note("damage claims scoped to " + ctx.scope() + " for " + actor);
        });
    }

    /**
     * Issue #1055: a sandbox ship is the player's to test, the environment included, so the server-world
     * environmental actor is her claim's one ally: the sky burns her as it burns an unclaimed ship.
     */
    static final Set<ActorKey> SKY = Set.of(dev.voidcraft.model.damage.DamageProvenance.ENVIRONMENT_ACTOR);

    /** Damage claims for a lone command ship (Strake sandbox has no target drone). */
    static ScenarioStep claimsShipOnly(String commandShip) {
        return ScenarioStep.act(ScenarioLifecycle.SETUP, "claims", "let the player damage the command ship", r -> {
            ScenarioContext ctx = r.context();
            Optional<UUID> player = ctx.request().player();
            if (player.isEmpty()) {
                r.beat("No player started this run, so nobody may damage the ship");
                return;
            }
            ActorKey actor = ActorKeys.fromUuid(player.orElseThrow());
            try {
                ctx.systems().protection().scoped().grant(ctx.scope(), ctx.ship(commandShip).key(),
                        new DamageClaim(actor, SKY), ctx.systems().protection().fileClaims());
            } catch (IllegalStateException refused) {
                throw new ScenarioException(refused.getMessage());
            }
            r.note("damage claims scoped to " + ctx.scope() + " for " + actor + " on " + commandShip);
        });
    }

    /**
     * The USS Strake's pad, build and fitting, and a setup engineer that caps her cores then stands down.
     *
     * @param run the sandbox run
     * @return the setup and hold steps
     */
    /**
     * Endeavour 2: the Endeavour built to {@link EndeavourTwoHull#blueprint()} (everything with a capital
     * twin CAPITAL), her airlock minded, her cores capped. No drone: she is the player's alone.
     *
     * @param run the sandbox run
     * @return the setup and hold steps
     */
    private static List<ScenarioStep> endeavourTwoScript(ScenarioRun run) {
        CrewedShip ship = new CrewedShip(EndeavourTwoHull.SHIP_NAME);
        Keeper keeper = endeavourTwoKeeper();
        run.monitor(CombatSteps.narrator(ship));
        run.monitor(keeper::observe);
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());
        steps.addAll(endeavourTwo(ship));
        steps.add(claimsShipOnly(EndeavourTwoHull.SHIP_NAME));
        steps.add(keeper.find(ship));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "briefing", "tell the player where everything is", r -> {
            r.beat(EndeavourTwoHull.SHIP_NAME + " is yours: the Endeavour with every weapon, engine, shield"
                    + " and system refitted CAPITAL; her tube takes heavy torpedoes only."
                    + " Board through the starboard airlock; every console is free.");
        }));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "yours", "you to fly and fight Endeavour 2",
                HOLD_TICKS + 1, held -> { },
                held -> held.stepElapsedTicks() >= HOLD_TICKS ? StepOutcome.goTo("yours") : StepOutcome.CONTINUE,
                held -> "Endeavour 2 is yours; /voidcraftdev scenario stop takes her away"));
        return steps;
    }

    /**
     * Endeavour 2's setup steps at the arena origin, bow south, on a pad: the Endeavour's own build with
     * the capital refit blueprint. Discovery counts are the Endeavour's (grade does not change a type).
     *
     * @param ship her crew record, named {@link EndeavourTwoHull#SHIP_NAME}
     * @return the setup steps
     */
    static List<ScenarioStep> endeavourTwo(CrewedShip ship) {
        return endeavour(ship, "e2-", 0, 0, BlockFacing.SOUTH, true, EndeavourTwoHull.blueprint(), fitted(),
                PresetDroneBays.ENDEAVOUR_TWO);
    }

    /** @return Endeavour 2's keeper: her one starboard airlock, where the Endeavour's is */
    static Keeper endeavourTwoKeeper() {
        return new Keeper(EndeavourTwoHull.SHIP_NAME,
                List.of(new AirlockSite("starboard airlock", EndeavourHull.AIRLOCK_CONTROLLER, Zone::of)));
    }

    /**
     * Endeavour 3: the original layout refitted to STANDARD throughout.
     * No drone: the ship is entirely the player's.
     */
    private static List<ScenarioStep> endeavourThreeScript(ScenarioRun run) {
        CrewedShip ship = new CrewedShip(EndeavourThreeHull.SHIP_NAME);
        Keeper keeper = endeavourThreeKeeper();
        run.monitor(CombatSteps.narrator(ship));
        run.monitor(keeper::observe);
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());
        steps.addAll(endeavourThree(ship));
        steps.add(claimsShipOnly(EndeavourThreeHull.SHIP_NAME));
        steps.add(keeper.find(ship));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "briefing", "tell the player where everything is", r -> {
            r.beat(EndeavourThreeHull.SHIP_NAME + " is yours: the Endeavour with every graded weapon, engine,"
                    + " shield, reactor, transporter and system refitted STANDARD."
                    + " Board through the starboard airlock; every console is free.");
        }));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "yours", "you to fly and fight Endeavour 3",
                HOLD_TICKS + 1, held -> { },
                held -> held.stepElapsedTicks() >= HOLD_TICKS ? StepOutcome.goTo("yours") : StepOutcome.CONTINUE,
                held -> "Endeavour 3 is yours; /voidcraftdev scenario stop takes her away"));
        return steps;
    }

    /** Endeavour's own build and fitting steps, with the complete STANDARD refit blueprint. */
    static List<ScenarioStep> endeavourThree(CrewedShip ship) {
        return endeavour(ship, "e3-", 0, 0, BlockFacing.SOUTH, true, EndeavourThreeHull.blueprint(), fitted(),
                PresetDroneBays.ENDEAVOUR_THREE);
    }

    private static List<ScenarioStep> resolutionScript(ScenarioRun run, ResolutionRefit variant) {
        CrewedShip ship = new CrewedShip(variant.option.name());
        Keeper keeper = variant.keeper();
        run.monitor(CombatSteps.narrator(ship));
        run.monitor(keeper::observe);
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());
        steps.addAll(variant.build(ship, 0, 0, variant.blueprint(), variant.fitted(), true));
        steps.add(claimsShipOnly(ship.name()));
        steps.add(keeper.find(ship));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "yours", "you to fly and fight " + ship.name(),
                HOLD_TICKS + 1, held -> { },
                held -> held.stepElapsedTicks() >= HOLD_TICKS ? StepOutcome.goTo("yours") : StepOutcome.CONTINUE,
                held -> ship.name() + " is yours. Enter through the lower deck airlock."));
        return steps;
    }

    /**
     * The sandbox script for a class refit of the Endeavour (ADR-0174): her build, a briefing and the hold, as
     * Endeavour 3's.
     */
    private static List<ScenarioStep> refitScript(ScenarioRun run, String name,
            java.util.function.Function<CrewedShip, List<ScenarioStep>> build, String grade) {
        CrewedShip ship = new CrewedShip(name);
        Keeper keeper = refitKeeper(name);
        run.monitor(CombatSteps.narrator(ship));
        run.monitor(keeper::observe);
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());
        steps.addAll(build.apply(ship));
        steps.add(claimsShipOnly(name));
        steps.add(keeper.find(ship));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "briefing", "tell the player where everything is", r -> {
            r.beat(name + " is yours: the Endeavour with every graded weapon, engine, shield, reactor, sensor,"
                    + " transporter and system refitted " + grade + ", on a " + grade + " power trunk."
                    + " Her engineer runs her cores at their coolable line."
                    + " Board through the starboard airlock; every console is free.");
        }));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "yours", "you to fly and fight " + name,
                HOLD_TICKS + 1, held -> { },
                held -> held.stepElapsedTicks() >= HOLD_TICKS ? StepOutcome.goTo("yours") : StepOutcome.CONTINUE,
                held -> name + " is yours; /voidcraftdev scenario stop takes her away"));
        return steps;
    }

    /** Endeavour 4's own build: the Endeavour's, with the supercapital refit blueprint and a capital drone bay. */
    static List<ScenarioStep> endeavourFour(CrewedShip ship) {
        return endeavour(ship, "e4-", 0, 0, BlockFacing.SOUTH, true, EndeavourFourHull.blueprint(), fitted(),
                PresetDroneBays.ENDEAVOUR_FOUR);
    }

    /** Endeavour 5's own build: the Endeavour's, with the strategic refit blueprint and a capital drone bay. */
    static List<ScenarioStep> endeavourFive(CrewedShip ship) {
        return endeavour(ship, "e5-", 0, 0, BlockFacing.SOUTH, true, EndeavourFiveHull.blueprint(), fitted(),
                PresetDroneBays.ENDEAVOUR_FIVE);
    }

    /** A refit's starboard airlock keeper, bound to her ship name. */
    static Keeper refitKeeper(String name) {
        return new Keeper(name,
                List.of(new AirlockSite("starboard airlock", EndeavourHull.AIRLOCK_CONTROLLER, Zone::of)));
    }

    /** Endeavour 3's starboard airlock keeper, bound to her distinct ship name. */
    static Keeper endeavourThreeKeeper() {
        return new Keeper(EndeavourThreeHull.SHIP_NAME,
                List.of(new AirlockSite("starboard airlock", EndeavourHull.AIRLOCK_CONTROLLER, Zone::of)));
    }

    private static List<ScenarioStep> horizonScript(ScenarioRun run) {
        CrewedShip horizon = new CrewedShip(HorizonHull.SHIP_NAME);
        Keeper keeper = horizonKeeper();
        run.monitor(CombatSteps.narrator(horizon));
        run.monitor(keeper::observe);
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());
        steps.addAll(horizonBuild());
        steps.add(claimsShipOnly(HorizonHull.SHIP_NAME));
        steps.add(keeper.find(horizon));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "briefing", "describe the Horizon", r ->
                r.beat("USS Horizon is yours: four decks, STANDARD systems. Board through the starboard airlock;"
                        + " the bridge is on the upper deck and engineering is on the lowest.")));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "yours", "you to fly and fight the Horizon",
                HOLD_TICKS + 1, held -> { },
                held -> held.stepElapsedTicks() >= HOLD_TICKS ? StepOutcome.goTo("yours") : StepOutcome.CONTINUE,
                held -> "the Horizon is yours; /voidcraftdev scenario stop takes her away"));
        return steps;
    }

    static Keeper horizonKeeper() {
        return new Keeper(HorizonHull.SHIP_NAME, List.of(
                new AirlockSite("starboard airlock", HorizonHull.AIRLOCK, HorizonHull::airlockZone)));
    }

    static List<ScenarioStep> horizonBuild() {
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "horizon-pad", r -> {
            BlockCell at = r.context().requireSite().cell(0, 1, 0);
            return BlockRegion.between(new BlockCell(at.x() - 24, at.y() - 1, at.z() - 47),
                    new BlockCell(at.x() + 24, at.y() - 1, at.z() + 44));
        }));
        steps.addAll(ScenarioBuild.streamedShip(ScenarioLifecycle.SETUP, HorizonHull.SHIP_NAME,
                r -> r.context().requireSite().cell(0, 1, 0), (r, ship) -> ship.plateCentre(),
                (r, ship) -> HorizonHull.blueprint().asSource(), HorizonHull.fitted()));
        steps.add(PresetDroneCommissioner.step("horizon-drone-bays", HorizonHull.SHIP_NAME,
                PresetDroneBays.HORIZON));
        // Her streamed build held her still (ScenarioBuild.streamedShip, task #54) so a half-built hull could not
        // tip; once she is whole she has to be let go, or Valkyrien Skies keeps her static and no thrust moves her.
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "horizon-let-go", "let her go, whole", r -> {
            ScenarioShip ship = r.context().ship(HorizonHull.SHIP_NAME);
            boolean released = r.context().stage().holdStill(ship.key(), false);
            r.note(HorizonHull.SHIP_NAME + " let go" + (released ? "" : " (the engine no longer had her)"));
        }).asStaging());
        CrewedShip horizon = new CrewedShip(HorizonHull.SHIP_NAME);
        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "horizon-setup-engineer", horizon,
                EnumSet.of(CombatSteps.Station.ENGINEERING, CombatSteps.Station.HELM)));
        steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, "horizon-cap-cores", horizon,
                STANDARD_CORE_CAP_WATTS));
        steps.add(fullPowerVertical("horizon-vertical", horizon));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "horizon-crew-leaves",
                "release the setup stations", r -> {
                    r.context().crew().release(horizon.engineer(), r.context().now());
                    horizon.engineer = null;
                    r.context().crew().release(horizon.pilot(), r.context().now());
                    horizon.pilot = null;
                }));
        return steps;
    }

    private static List<ScenarioStep> strakeScript(ScenarioRun run) {
        CrewedShip strake = new CrewedShip(STRAKE);
        Keeper keeper = new Keeper(STRAKE,
                List.of(new AirlockSite("starboard airlock", StrakeHull.AIRLOCK_CONTROLLER, Zone::strake)));
        run.monitor(CombatSteps.narrator(strake));
        run.monitor(keeper::observe);
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());
        steps.addAll(strake(strake));
        steps.add(claimsShipOnly(STRAKE));
        steps.add(keeper.find(strake));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "briefing", "tell the player where everything is", r -> {
            r.beat(STRAKE + " is yours: a STANDARD-class blade escort with phasers and a tractor under her keel."
                    + " Board through the starboard airlock; every console is free.");
            r.beat("Helm flies her. Tactical fires her bow beam, STANDARD phaser banks and the tractor."
                    + " Engineering sets the cores and shield allocation.");
        }));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "yours", "you to fly and fight the Strake",
                HOLD_TICKS + 1, held -> { },
                held -> held.stepElapsedTicks() >= HOLD_TICKS ? StepOutcome.goTo("yours") : StepOutcome.CONTINUE,
                held -> "the Strake is yours; /voidcraftdev scenario stop takes her away"));
        return steps;
    }

    /**
     * The USS Bastion's pad, streamed build and fitting, and her two airlocks minded.
     *
     * @param run the sandbox run
     * @return the setup and hold steps
     */
    private static List<ScenarioStep> bastionScript(ScenarioRun run) {
        CrewedShip bastion = new CrewedShip(BastionHull.SHIP_NAME);
        Keeper keeper = bastionKeeper();
        run.monitor(CombatSteps.narrator(bastion));
        run.monitor(keeper::observe);
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());
        steps.addAll(bastion(bastion));
        steps.add(claimsShipOnly(BastionHull.SHIP_NAME));
        steps.add(keeper.find(bastion));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "briefing", "tell the player where everything is", r -> {
            r.beat(BastionHull.SHIP_NAME + " is yours: " + BastionHull.weaponMounts() + " capital weapon mounts, "
                    + BastionHull.count("shield_emitter_capital") + " capital shield emitters. Board through either"
                    + " D4 airlock; the bridge is on D2 forward, main engineering on D6 aft. Every console is free.");
        }));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "yours", "you to fly and fight the Bastion",
                HOLD_TICKS + 1, held -> { },
                held -> held.stepElapsedTicks() >= HOLD_TICKS ? StepOutcome.goTo("yours") : StepOutcome.CONTINUE,
                held -> "the Bastion is yours; /voidcraftdev scenario stop takes her away"));
        return steps;
    }

    /** @return the keeper that cycles the Bastion's two airlocks as a player walks up to one */
    static Keeper bastionKeeper() {
        return new Keeper(BastionHull.SHIP_NAME, List.of(
                new AirlockSite("port airlock", BastionHull.PORT_AIRLOCK_CONTROLLER, BastionHull.airlockZones(true)),
                new AirlockSite("starboard airlock", BastionHull.STBD_AIRLOCK_CONTROLLER,
                        BastionHull.airlockZones(false))));
    }

    /**
     * The Bastion's pad and streamed build: a ~190k-block hull is too large to commit in one tick, so she streams
     * a section at a time exactly as the Tempest does ({@link ScenarioBuild#streamedShip}).
     *
     * @param bastion her crew record
     * @return the setup steps
     */
    static List<ScenarioStep> bastion(CrewedShip bastion) {
        String name = bastion.name();
        List<ScenarioStep> steps = new ArrayList<>();
        // 81 x 197 = 15,957 cells: inside the 16,384-cell pad limit, under her whole keel.
        steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "bastion-pad", r -> {
            BlockCell at = r.context().requireSite().cell(0, 1, 0);
            return BlockRegion.between(new BlockCell(at.x() - 40, at.y() - 1, at.z() - 98),
                    new BlockCell(at.x() + 40, at.y() - 1, at.z() + 98));
        }));
        steps.addAll(ScenarioBuild.streamedShip(ScenarioLifecycle.SETUP, name,
                r -> r.context().requireSite().cell(0, 1, 0), (r, ship) -> ship.plateCentre(),
                (r, ship) -> BastionHull.streamed().asSource(), BastionHull.fitted(false)));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "bastion-magazines", "load her torpedo magazines", r -> {
            ScenarioContext ctx = r.context();
            ScenarioShip ship = ctx.ship(name);
            var handle = ctx.systems().directory().resolve(ship.key());
            if (!handle.isAvailable()) {
                throw new ScenarioException(name + " vanished before her magazines were loaded");
            }
            var committed = ctx.systems().blocks().commit(new dev.voidcraft.model.block.BlockMutationPlan(
                    handle.orElseThrow(), new dev.voidcraft.model.block.PlanId(ScenarioBuild.PLAN_ID - ctx.runNumber()),
                    BastionHull.magazineLoad().mutationsAt(ship.hullOrigin())));
            if (!committed.isAvailable()) {
                throw new ScenarioException(name + "'s magazines were refused: " + committed.fault().orElseThrow());
            }
        }));
        steps.add(ScenarioStep.await(ScenarioLifecycle.SETUP, "bastion-magazines-discovered",
                "discovery to author her magazines", 400,
                r -> ScenarioBuild.missing(r.context(), name, BastionHull.fitted(true)).isEmpty(),
                r -> name + " is missing " + ScenarioBuild.missing(r.context(), name, BastionHull.fitted(true))));
        steps.add(PresetDroneCommissioner.step("bastion-drone-bays", name, PresetDroneBays.BASTION));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "bastion-built", "announce the ship",
                r -> r.beat(name + " built: " + BastionHull.blueprint().size() + " blocks, "
                        + r.context().systems().registry().recordsOf(bastion.ship(r.context()).key()).size()
                        + " components discovered, " + BastionHull.CONSOLES.size() + " consoles bound")));
        // Her streamed build held her still (ScenarioBuild.streamedShip, task #54) so a half-built hull could not
        // tip; once she is whole she has to be let go, or Valkyrien Skies keeps her static and no thrust moves her.
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "bastion-let-go", "let her go, whole", r -> {
            ScenarioShip ship = r.context().ship(name);
            boolean released = r.context().stage().holdStill(ship.key(), false);
            r.note(name + " let go" + (released ? "" : " (the engine no longer had her)"));
        }).asStaging());
        return steps;
    }

    /** The script for one of ADR-0174's original hulls: build, briefing, hold. */
    private static List<ScenarioStep> originalScript(ScenarioRun run, String name,
            java.util.function.Function<CrewedShip, List<ScenarioStep>> build, String briefing) {
        CrewedShip ship = new CrewedShip(name);
        Keeper keeper = originalKeeper(name);
        run.monitor(CombatSteps.narrator(ship));
        run.monitor(keeper::observe);
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());
        steps.addAll(build.apply(ship));
        steps.add(claimsShipOnly(name));
        steps.add(keeper.find(ship));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "briefing", "tell the player where everything is",
                r -> r.beat(name + " is yours, " + briefing + " Every console is free.")));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "yours", "you to fly and fight " + name,
                HOLD_TICKS + 1, held -> { },
                held -> held.stepElapsedTicks() >= HOLD_TICKS ? StepOutcome.goTo("yours") : StepOutcome.CONTINUE,
                held -> name + " is yours; /voidcraftdev scenario stop takes her away"));
        return steps;
    }

    /** The keeper that cycles an original hull's two airlocks. */
    static Keeper originalKeeper(String name) {
        if (name.equals(AeternumFrame.NAME)) {
            var build = AeternumHull.build().hull();
            List<AirlockSite> sites = new ArrayList<>();
            build.fitted.forEach((cell, what) -> {
                if (what.equals("airlock controller")) {
                    int side = Integer.signum(cell.x());
                    sites.add(new AirlockSite(side > 0 ? "port airlock" : "starboard airlock", cell,
                            point -> aeternumZone(point, cell, side)));
                }
            });
            return new Keeper(name, sites);
        }
        List<BlockCell> locks = name.equals(ThessalyHull.SHIP_NAME) ? airlocksOf(ThessalyHull.build(),
                () -> ThessalyHull.airlocks) : airlocksOf(ConcordanceHull.build(), () -> ConcordanceHull.airlocks);
        return new Keeper(name, List.of(new AirlockSite("port airlock", locks.get(0), Zone::of),
                new AirlockSite("starboard airlock", locks.get(1), Zone::of)));
    }

    private static Zone aeternumZone(ModelPoint point, BlockCell controller, int side) {
        if (point.y() < controller.y() + 1 || point.y() >= controller.y() + 4
                || Math.abs(point.z() - controller.z() - 0.5) > 1.5) {
            return Zone.ELSEWHERE;
        }
        double distance = side * (point.x() - controller.x() - 0.5);
        if (distance >= 5.0 && distance <= 10.0) {
            return Zone.OUTSIDE;
        }
        if (distance >= 2.0 && distance < 5.0) {
            return Zone.LOCK;
        }
        return distance >= -3.0 && distance < 2.0 ? Zone.INSIDE : Zone.ELSEWHERE;
    }

    private static List<BlockCell> airlocksOf(ShipworksBuild built,
            java.util.function.Supplier<List<BlockCell>> locks) {
        return locks.get();
    }

    /** The USS Thessaly's pad, streamed build, magazines and release (ADR-0174). */
    static List<ScenarioStep> thessaly(CrewedShip ship) {
        return original(ship, "thessaly", ThessalyHull.build(), ThessalyHull.GRADE,
                List.of(new int[] {-27, 26, -93, 92}));
    }

    /** The USS Concordance's three pads (no one pad may cover her ring), streamed build, magazines and release. */
    static List<ScenarioStep> concordance(CrewedShip ship) {
        return original(ship, "concordance", ConcordanceHull.build(), ConcordanceHull.GRADE,
                List.of(new int[] {-100, 99, -100, -35}, new int[] {-100, 99, -34, 31}, new int[] {-100, 99, 32, 99}));
    }

    static List<ScenarioStep> aeternum(CrewedShip ship, HangarService hangars) {
        ShipworksBuild b = AeternumHull.build().hull();
        List<ScenarioStep> steps = original(ship, "aeternum", b, AeternumFrame.GRADE,
                List.of(new int[] {-83, 83, -121, -42}, new int[] {-83, 83, -41, 38},
                        new int[] {-83, 83, 39, 120}));
        int release = 0;
        while (!steps.get(release).label().equals("aeternum-let-go")) {
            release++;
        }
        steps.add(release++, AeternumCommissioning.openTies(ship.name()));
        steps.add(release++, PresetDroneCommissioner.step("aeternum-drone-bays", ship.name(),
                PresetDroneBays.AETERNUM));
        if (hangars != null) {
            steps.add(release, AeternumCommissioning.hangars(ship.name(), hangars));
        }
        return steps;
    }

    /**
     * One original hull's setup: her pads (each at most 16,384 cells), her streamed build less magazines, the magazine
     * load once every tube is discovered (as the Bastion's), and her release once whole.
     */
    static List<ScenarioStep> original(CrewedShip ship, String label, ShipworksBuild build,
            dev.voidcraft.model.component.ComponentGrade grade, List<int[]> pads) {
        String name = ship.name();
        Blueprint[] split = OriginalHulls.split(build);
        List<ScenarioStep> steps = new ArrayList<>();
        int padIndex = 0;
        for (int[] pad : pads) {
            steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, label + "-pad-" + padIndex++, r -> {
                BlockCell at = r.context().requireSite().cell(0, 1, 0);
                return BlockRegion.between(new BlockCell(at.x() + pad[0], at.y() - 1, at.z() + pad[2]),
                        new BlockCell(at.x() + pad[1], at.y() - 1, at.z() + pad[3]));
            }));
        }
        steps.addAll(ScenarioBuild.streamedShip(ScenarioLifecycle.SETUP, name,
                r -> r.context().requireSite().cell(0, 1, 0), (r, s) -> s.plateCentre(),
                (r, s) -> split[0].asSource(), OriginalHulls.withoutMagazines(build, grade)));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, label + "-magazines", "load her torpedo magazines", r -> {
            ScenarioContext ctx = r.context();
            ScenarioShip built = ctx.ship(name);
            var handle = ctx.systems().directory().resolve(built.key());
            if (!handle.isAvailable()) {
                throw new ScenarioException(name + " vanished before her magazines were loaded");
            }
            var committed = ctx.systems().blocks().commit(new dev.voidcraft.model.block.BlockMutationPlan(
                    handle.orElseThrow(), new dev.voidcraft.model.block.PlanId(ScenarioBuild.PLAN_ID - ctx.runNumber()),
                    split[1].mutationsAt(built.hullOrigin())));
            if (!committed.isAvailable()) {
                throw new ScenarioException(name + "'s magazines were refused: " + committed.fault().orElseThrow());
            }
        }));
        ScenarioBuild.Fitted fitted = OriginalHulls.fitted(build, grade);
        steps.add(ScenarioStep.await(ScenarioLifecycle.SETUP, label + "-magazines-discovered",
                "discovery to author her magazines", 400,
                r -> ScenarioBuild.missing(r.context(), name, fitted).isEmpty(),
                r -> name + " is missing " + ScenarioBuild.missing(r.context(), name, fitted)));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, label + "-built", "announce the ship",
                r -> r.beat(name + " built: " + build.ship.size() + " blocks, "
                        + r.context().systems().registry().recordsOf(ship.ship(r.context()).key()).size()
                        + " components discovered")));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, label + "-let-go", "let her go, whole", r -> {
            ScenarioShip held = r.context().ship(name);
            boolean released = r.context().stage().holdStill(held.key(), false);
            r.note(name + " let go" + (released ? "" : " (the engine no longer had her)"));
        }).asStaging());
        // A setup engineer caps her cores at their coolable line and stands down, as every sandbox ship's does:
        // capReactors works through a seated engineer's console, so without one the spawn fails.
        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, label + "-setup-engineer", ship,
                EnumSet.of(CombatSteps.Station.ENGINEERING)));
        steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, label + "-cores", ship, 1_024));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, label + "-setup-engineer-leaves",
                "stand the setup engineer down", r -> {
                    ScenarioContext ctx = r.context();
                    ctx.crew().release(ship.engineer(), ctx.now());
                    ship.engineer = null;
                    r.beat(name + ": the setup engineer stood down; every console is free");
                }));
        return steps;
    }

    /**
     * The Strake's pad, build and fitting, cores capped, every console free.
     *
     * @param strake her crew record
     * @return the setup steps
     */
    static List<ScenarioStep> strake(CrewedShip strake) {
        return strake(strake, "", 0, 0);
    }

    /**
     * {@link #strake(CrewedShip)} at an offset from the arena origin, with its step labels prefixed, so one
     * script can build several (Issue #313's match runtime places one per slot).
     *
     * @param strake her crew record, whose name is her scenario name
     * @param prefix put before every label that is not already hers by name; empty for the sandbox's own labels
     * @param dx blocks east of the arena origin
     * @param dz blocks south of the arena origin
     * @return the setup steps
     */
    public static List<ScenarioStep> strake(CrewedShip strake, String prefix, int dx, int dz) {
        return strake(strake, prefix, dx, dz, BlockFacing.SOUTH, true);
    }

    /**
     * {@link #strake(CrewedShip, String, int, int)} turned so that her bow faces {@code bow}, with or without the pad
     * under her (Issue #315: a match in space builds none).
     *
     * @param strake her crew record, whose name is her scenario name
     * @param prefix put before every label that is not already hers by name
     * @param dx blocks east of the arena origin
     * @param dz blocks south of the arena origin
     * @param bow where her bow points in the world
     * @param pad whether to lay a pad under her
     * @return the setup steps
     */
    public static List<ScenarioStep> strake(CrewedShip strake, String prefix, int dx, int dz, BlockFacing bow,
            boolean pad) {
        return strake(strake, prefix, dx, dz, bow, pad, StrakeHull.blueprint(), StrakeHull.fitted());
    }

    /**
     * {@link #strake(CrewedShip, String, int, int, BlockFacing, boolean)} built to a refit of her blueprint (ADR-0138:
     * a scenario that casts her in a role adds what the role needs, such as tractor emitters).
     *
     * @param strake her crew record, whose name is her scenario name
     * @param prefix put before every label that is not already hers by name
     * @param dx blocks east of the arena origin
     * @param dz blocks south of the arena origin
     * @param bow where her bow points in the world
     * @param pad whether to lay a pad under her
     * @param blueprint her blocks
     * @param fitted what discovery must author on her
     * @return the setup steps
     */
    static List<ScenarioStep> strake(CrewedShip strake, String prefix, int dx, int dz, BlockFacing bow,
            boolean pad, Blueprint blueprint, ScenarioBuild.Fitted fitted) {
        String name = strake.name();
        List<ScenarioStep> steps = new ArrayList<>();
        if (pad) {
            steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, label(prefix, "strake-pad"), r -> {
                BlockCell at = r.context().requireSite().cell(dx, 1, dz);
                return BlockRegion.between(new BlockCell(at.x() - 24, at.y() - 1, at.z() - 52),
                        new BlockCell(at.x() + 24, at.y() - 1, at.z() + 56));
            }));
        }
        steps.addAll(turned(ScenarioBuild.ship(ScenarioLifecycle.SETUP, name,
                r -> r.context().requireSite().cell(dx, 1, dz),
                (r, ship) -> ship.plateCentre(), (r, ship) -> blueprint, fitted),
                pad, label(prefix, "strake-turn"), name, bow));
        steps.add(PresetDroneCommissioner.step(label(prefix, "strake-drone-bays"), name, PresetDroneBays.STRAKE));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, label(prefix, "strake-built"), "announce the ship",
                r -> r.beat(name + " built: " + blueprint.size() + " blocks, "
                        + r.context().systems().registry().recordsOf(strake.ship(r.context()).key()).size()
                        + " components discovered, " + StrakeHull.CONSOLES + " consoles bound")));
        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, label(prefix, "setup-engineer"), strake,
                EnumSet.of(CombatSteps.Station.ENGINEERING)));
        steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, label(prefix, "strake-cores"), strake,
                STRAKE_CORE_CAP_WATTS));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, label(prefix, "setup-engineer-leaves"),
                "stand the setup engineer down", r -> {
                    ScenarioContext ctx = r.context();
                    ctx.crew().release(strake.engineer(), ctx.now());
                    strake.engineer = null;
                    r.beat(name + ": the setup engineer stood down; every console is free");
                }));
        return steps;
    }

    /**
     * A ship's build steps with her turn after her assembly, before anything is committed to her: a padded build
     * facing south, as every developer scenario builds, is left exactly as it was.
     */
    private static List<ScenarioStep> turned(List<ScenarioStep> build, boolean pad, String label, String name,
            BlockFacing bow) {
        if (pad && bow == BlockFacing.SOUTH) {
            return build;
        }
        List<ScenarioStep> steps = new ArrayList<>(build);
        steps.add(1, ScenarioBuild.turn(ScenarioLifecycle.SETUP, label, name, bow));
        return steps;
    }

    private static String label(String prefix, String label) {
        return prefix.isEmpty() ? label : prefix + "-" + label;
    }

    /**
     * The Endeavour's pad, build and fitting, and the one moment anybody sits aboard her: a setup
     * engineer caps her cores and stands down, leaving every console free.
     *
     * @param endeavour her crew record, whose setup engineer is released again
     * @return the setup steps
     */
    static List<ScenarioStep> endeavour(CrewedShip endeavour) {
        return endeavour(endeavour, "", 0, 0);
    }

    /**
     * {@link #endeavour(CrewedShip)} at an offset from the arena origin, with its step labels prefixed, so one
     * script can build several (Issue #313's match runtime places one per slot).
     *
     * @param endeavour her crew record, whose name is her scenario name
     * @param prefix put before every label that is not already hers by name; empty for the sandbox's own labels
     * @param dx blocks east of the arena origin
     * @param dz blocks south of the arena origin
     * @return the setup steps
     */
    public static List<ScenarioStep> endeavour(CrewedShip endeavour, String prefix, int dx, int dz) {
        return endeavour(endeavour, prefix, dx, dz, BlockFacing.SOUTH, true);
    }

    /**
     * {@link #endeavour(CrewedShip, String, int, int)} turned so that her bow faces {@code bow}, with or without the
     * pad under her (Issue #315: a match in space builds none).
     *
     * @param endeavour her crew record, whose name is her scenario name
     * @param prefix put before every label that is not already hers by name
     * @param dx blocks east of the arena origin
     * @param dz blocks south of the arena origin
     * @param bow where her bow points in the world
     * @param pad whether to lay a pad under her
     * @return the setup steps
     */
    public static List<ScenarioStep> endeavour(CrewedShip endeavour, String prefix, int dx, int dz, BlockFacing bow,
            boolean pad) {
        return endeavour(endeavour, prefix, dx, dz, bow, pad, EndeavourHull.blueprint(), fitted());
    }

    /**
     * {@link #endeavour(CrewedShip, String, int, int, BlockFacing, boolean)} {@code dy} blocks above the arena origin
     * as well: in space a formation stands at different heights ({@code scenario warp <n>}).
     *
     * @param endeavour her crew record, whose name is her scenario name
     * @param prefix put before every label that is not already hers by name
     * @param dx blocks east of the arena origin
     * @param dy blocks above the arena origin
     * @param dz blocks south of the arena origin
     * @param bow where her bow points in the world
     * @param pad whether to lay a pad under her
     * @return the setup steps
     */
    public static List<ScenarioStep> endeavour(CrewedShip endeavour, String prefix, int dx, int dy, int dz,
            BlockFacing bow, boolean pad) {
        return endeavour(endeavour, prefix, dx, dy, dz, bow, pad, EndeavourHull.blueprint(), fitted(),
                PresetDroneBays.ENDEAVOUR);
    }

    /**
     * {@link #endeavour(CrewedShip, String, int, int, BlockFacing, boolean)} built to a refit of her blueprint
     * (ADR-0138: a scenario that casts her in a role adds what the role needs, such as tractor emitters).
     *
     * @param endeavour her crew record, whose name is her scenario name
     * @param prefix put before every label that is not already hers by name
     * @param dx blocks east of the arena origin
     * @param dz blocks south of the arena origin
     * @param bow where her bow points in the world
     * @param pad whether to lay a pad under her
     * @param blueprint her blocks
     * @param fitted what discovery must author on her
     * @return the setup steps
     */
    static List<ScenarioStep> endeavour(CrewedShip endeavour, String prefix, int dx, int dz, BlockFacing bow,
            boolean pad, Blueprint blueprint, ScenarioBuild.Fitted fitted) {
        return endeavour(endeavour, prefix, dx, 0, dz, bow, pad, blueprint, fitted, PresetDroneBays.ENDEAVOUR);
    }

    private static List<ScenarioStep> endeavour(CrewedShip endeavour, String prefix, int dx, int dz, BlockFacing bow,
            boolean pad, Blueprint blueprint, ScenarioBuild.Fitted fitted, PresetDroneBays preset) {
        return endeavour(endeavour, prefix, dx, 0, dz, bow, pad, blueprint, fitted, preset);
    }

    private static List<ScenarioStep> endeavour(CrewedShip endeavour, String prefix, int dx, int dy, int dz,
            BlockFacing bow, boolean pad, Blueprint blueprint, ScenarioBuild.Fitted fitted, PresetDroneBays preset) {
        String name = endeavour.name();
        List<ScenarioStep> steps = new ArrayList<>();
        if (pad) {
            steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, label(prefix, "endeavour-pad"), r -> {
                BlockCell at = r.context().requireSite().cell(dx, 1, dz);
                return BlockRegion.between(new BlockCell(at.x() - 14, at.y() - 1, at.z() - 22),
                        new BlockCell(at.x() + 14, at.y() - 1, at.z() + 34));
            }));
        }
        steps.addAll(turned(ScenarioBuild.ship(ScenarioLifecycle.SETUP, name,
                r -> r.context().requireSite().cell(dx, 1 + dy, dz),
                (r, ship) -> ship.plateCentre(), (r, ship) -> blueprint, fitted),
                pad, label(prefix, "endeavour-turn"), name, bow));
        steps.add(PresetDroneCommissioner.step(label(prefix, "endeavour-drone-bays"), name, preset));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, label(prefix, "endeavour-built"), "announce the ship",
                r -> r.beat(name + " built: " + blueprint.size() + " blocks, "
                        + r.context().systems().registry().recordsOf(endeavour.ship(r.context()).key()).size()
                        + " components discovered, " + EndeavourHull.CONSOLES + " consoles bound")));

        // The one moment anybody sits aboard: cap the cores, set her Helm to full-power vertical, then stand down.
        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, label(prefix, "setup-engineer"), endeavour,
                EnumSet.of(CombatSteps.Station.ENGINEERING, CombatSteps.Station.HELM)));
        steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, label(prefix, "endeavour-cores"), endeavour,
                STANDARD_CORE_CAP_WATTS));
        steps.add(fullPowerVertical(label(prefix, "endeavour-vertical"), endeavour));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, label(prefix, "setup-engineer-leaves"),
                "stand the setup engineer down", r -> {
                    ScenarioContext ctx = r.context();
                    ctx.crew().release(endeavour.engineer(), ctx.now());
                    endeavour.engineer = null;
                    ctx.crew().release(endeavour.pilot(), ctx.now());
                    endeavour.pilot = null;
                    r.beat(name + ": the setup engineer stood down; every console is free");
                }));
        return steps;
    }

    /**
     * The Endeavour's setup pilot sets her Helm to full-power vertical (ADR-0064 Amendment 1), through the station
     * pipeline as the Fine Hover key would, pressing again until the Helm's readout says it landed.
     *
     * @param label the step's label
     * @param endeavour her crew record, whose pilot is seated
     * @return the step
     */
    static ScenarioStep fullPowerVertical(String label, CrewedShip endeavour) {
        long[] pressed = {Long.MIN_VALUE / 2};
        return ScenarioStep.of(ScenarioLifecycle.SETUP, label,
                endeavour + "'s setup pilot to set her Helm to full-power vertical (ADR-0064 Amendment 1)", 600,
                run -> pressed[0] = Long.MIN_VALUE / 2,
                run -> {
                    ScenarioContext ctx = run.context();
                    boolean fine = ctx.systems().bridge().helmStatus(endeavour.ship(ctx).key())
                            .map(words -> (words[BridgeStationBlockEntity.HELM_IDX_ASSISTS]
                                    & BridgeStationBlockEntity.HELM_ASSIST_FINE_HOVER) != 0)
                            .orElse(true);
                    if (!fine) {
                        run.beat(endeavour + ": Up and Down fly at full power; FINE HOVER on her Helm is the"
                                + " 10 m/s hover");
                        return StepOutcome.DONE;
                    }
                    if (run.elapsedTicks() - pressed[0] >= 20) {
                        pressed[0] = run.elapsedTicks();
                        ctx.crew().vertical(endeavour.pilot(), HoverVertical.FULL);
                    }
                    return StepOutcome.CONTINUE;
                },
                run -> endeavour + "'s Helm never left FINE HOVER");
    }

    static ScenarioBuild.Fitted fitted() {
        return ScenarioBuild.fitted(
                List.of(StationRoles.HELM, StationRoles.TACTICAL, StationRoles.ENGINEERING, StationRoles.SCIENCE,
                        StationRoles.CAPTAIN, StationRoles.DAMAGE_CONTROL, StationRoles.VIEWSCREEN,
                        StationRoles.OPERATIONS, StationRoles.COMPUTER, StationRoles.AUTOMATION,
                        StationRoles.DEFENSE, StationRoles.TRANSPORTER),
                PowerTypes.GENERATOR, EndeavourHull.WARP_CORE.size(),
                dev.voidcraft.domain.warp.WarpCoilTypes.COIL, EndeavourHull.WARP_COILS.size(),
                PowerTypes.STORAGE, EndeavourHull.STORAGE.size(),
                PowerTypes.BREAKER, 1,
                ShieldEmitterTypes.EMITTER, 6,
                WeaponTypes.BEAM_MOUNT, 1,
                WeaponTypes.PHASER_ARRAY, 2,
                TractorTypes.EMITTER, 1,
                LauncherTypes.LAUNCHER_MOUNT, 1,
                LauncherTypes.MAGAZINE, EndeavourHull.MAGAZINES.size(),
                SensorTypes.SURVEY_ARRAY, 1,
                SensorTypes.SEARCH_ARRAY, 1,
                PointDefenseTypes.MOUNT, 1,
                ThrusterTypes.MAIN_ENGINE, EndeavourHull.MAIN_ENGINES.size() + EndeavourHull.DORSAL_ENGINES.size(),
                ThrusterTypes.MANEUVERING_THRUSTER, 18,
                ThrusterTypes.LIFT_ENGINE, EndeavourHull.LIFT_ENGINES.size(),
                AtmosphereTypes.LIFE_SUPPORT, EndeavourHull.LIFE_SUPPORT.size(),
                AtmosphereTypes.AIRLOCK_CONTROLLER, 1,
                AtmosphereTypes.DOOR, EndeavourHull.OUTER_DOOR.size() + EndeavourHull.INNER_DOOR.size(),
                HullCameraTypes.HULL_CAMERA, EndeavourHull.CAMERAS.size(),
                ComputerCoreTypes.CORE, 1,
                dev.voidcraft.domain.hullfield.HullFieldTypes.EMITTER, EndeavourHull.HULL_FIELD_EMITTERS.size(),
                dev.voidcraft.domain.hullfield.CloakingDeviceTypes.DEVICE, 1,
                dev.voidcraft.domain.transporter.TransporterTypes.CORE, 1,
                dev.voidcraft.domain.transporter.TransporterTypes.PAD, 1,
                dev.voidcraft.domain.transporter.TransporterTypes.EMITTER, 1,
                dev.voidcraft.domain.transporter.TransporterTypes.PATTERN_BUFFER, 1);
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
                + " Science and Damage Control to starboard; Engineering, the Computer Station and a viewport to"
                + " port. A second Engineering console stands by the warp core aft, and the ship computer's core"
                + " against engineering's port wall.");
        run.beat("Helm flies her. Tactical fires the nose beam turret and, once Science or Tactical has"
                + " designated a contact, launches torpedoes (they arm after about 150 m). Engineering sets the"
                + " cores and shield allocation. " + DRONE + " stands " + DRONE_RANGE + " m off her bow.");
        run.beat("Make the drone shoot back: /voidcraftdev fire " + ctx.ship(DRONE).key().value() + " "
                + read.components(ctx.ship(DRONE).key(), WeaponTypes.BEAM_MOUNT).get(0).key().value()
                + "   Cycle the lock by hand: /voidcraftdev airlock cycle " + ship.key().value() + " "
                + keeper.controller.value() + " interior|exterior");
    }

    /**
     * Where the player stands, relative to one airlock: outside its outer door, inside the lock, inside
     * the ship by its inner door, or elsewhere.
     */
    enum Zone {
        ELSEWHERE, OUTSIDE, LOCK, INSIDE;

        /**
         * Where a point stands relative to the Endeavour's starboard airlock.
         *
         * @param blueprint a point in her blueprint's frame
         * @return the zone
         */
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

        /**
         * Where a point stands relative to the USS Strake's starboard airlock.
         *
         * @param blueprint a point in her blueprint's frame
         * @return the zone
         */
        static Zone strake(ModelPoint blueprint) {
            double x = blueprint.x();
            double y = blueprint.y();
            double z = blueprint.z();
            double row = StrakeHull.AIRLOCK_Z;
            if (z >= row && z < row + 1.0 && y >= 1.5 && y < 4.0 && x >= -9.0 && x < -7.0) {
                return LOCK;
            }
            // Each doorway counts as the side it opens from: a player standing in the outer door
            // is still outside, and one standing in the inner door is still inside.
            if (z >= row - 2.0 && z < row + 3.0 && y >= -1.0 && y < 4.5 && x >= -15.0 && x < -9.0) {
                return OUTSIDE;
            }
            if (z >= row - 2.0 && z < row + 3.0 && y >= 1.5 && y < 4.5 && x >= -7.0 && x < -3.0) {
                return INSIDE;
            }
            return ELSEWHERE;
        }

        /**
         * Where a point stands relative to the Halcyon's port airlock: a one-cell lock at {@code x = 3, z = -1}
         * between her inner hatch ({@code x = 2}) and her outer hatch ({@code x = 4}), her deck at {@code y = 1}.
         *
         * @param blueprint a point in her blueprint's frame
         * @return the zone
         */
        static Zone halcyon(ModelPoint blueprint) {
            double x = blueprint.x();
            double y = blueprint.y();
            double z = blueprint.z();
            if (z >= -1.0 && z < 0.0 && y >= 0.5 && y < 3.0 && x >= 3.0 && x < 4.0) {
                return LOCK;
            }
            // Each doorway counts as the side it opens from: a player standing in the outer door
            // is still outside, and one standing in the inner door is still inside.
            if (z >= -3.0 && z < 2.0 && y >= -2.0 && y < 3.5 && x >= 4.0 && x < 9.0) {
                return OUTSIDE;
            }
            if (z >= -3.0 && z < 2.0 && y >= 0.5 && y < 3.5 && x >= 0.0 && x < 3.0) {
                return INSIDE;
            }
            return ELSEWHERE;
        }
    }

    /**
     * One airlock the keeper minds: its controller's hull cell, and where a hull-relative position
     * stands about it.
     *
     * @param name what the briefing and the beats call it
     * @param controller the controller block's hull-relative cell
     * @param zones where a hull-relative position stands relative to this lock
     */
    record AirlockSite(String name, BlockCell controller, Function<ModelPoint, Zone> zones) {
    }

    /**
     * Cycles a ship's airlocks for the player as they walk up to one: the scripted equivalent of a
     * door sensor, pressing the one key a crew member at the lock would press. It reads committed
     * state only; the cycle is the production airlock's.
     */
    static final class Keeper {

        private final String shipName;
        private final List<Minded> sites = new ArrayList<>();

        /** The first lock's controller, once found: the one the Endeavour's briefing names. */
        ComponentKey controller;

        /** The Endeavour's keeper: her one starboard airlock. */
        Keeper() {
            this(ENDEAVOUR, List.of(new AirlockSite("starboard airlock", EndeavourHull.AIRLOCK_CONTROLLER, Zone::of)));
        }

        /**
         * A keeper for a ship's airlocks.
         *
         * @param shipName the ship's scenario name
         * @param airlocks the locks it minds
         */
        Keeper(String shipName, List<AirlockSite> airlocks) {
            this.shipName = shipName;
            for (AirlockSite site : airlocks) {
                sites.add(new Minded(site));
            }
        }

        /**
         * The step that finds each lock's controller, which this keeper then cycles.
         *
         * @param ship the ship's crew record
         * @return the step
         */
        ScenarioStep find(CrewedShip ship) {
            return ScenarioStep.act(ScenarioLifecycle.SETUP, "airlock", "find the airlock controllers",
                    r -> locate(r, ship));
        }

        /**
         * Finds each lock's controller, which this keeper then cycles.
         *
         * @param run the run
         * @param ship the ship's crew record
         * @throws ScenarioException when one was not discovered
         */
        void locate(ScenarioRun run, CrewedShip ship) {
            ScenarioContext ctx = run.context();
            ScenarioShip found = ship.ship(ctx);
            List<ComponentRecord> controllers = new ScenarioReadouts(ctx.systems()).components(found.key(),
                    AtmosphereTypes.AIRLOCK_CONTROLLER);
            for (Minded site : sites) {
                BlockCell cell = found.local(site.site.controller());
                site.controller = controllers.stream().filter(record -> record.placement().cell().equals(cell))
                        .map(ComponentRecord::key).findFirst()
                        .orElseThrow(() -> new ScenarioException(shipName + "'s " + site.site.name()
                                + " controller was not discovered"));
            }
            controller = sites.get(0).controller;
        }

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
            ScenarioShip ship = ctx.ship(shipName);
            Optional<WorldPoint> standing = ctx.stage().observerPosition(player.orElseThrow(), ctx.dimension());
            Optional<ShipFrame> frame = new ScenarioReadouts(ctx.systems()).frame(ship);
            if (standing.isEmpty() || frame.isEmpty()) {
                return;
            }
            ModelPoint local = frame.orElseThrow().toModel(standing.orElseThrow());
            ModelPoint hull = new ModelPoint(local.x() - ship.hullOrigin().x(), local.y() - ship.hullOrigin().y(),
                    local.z() - ship.hullOrigin().z());
            for (Minded site : sites) {
                site.observe(run, ctx, ship, site.site.zones().apply(hull), sites.size() > 1);
            }
        }

        /** One lock and what the keeper remembers about the player's walk past it. */
        private static final class Minded {
            private final AirlockSite site;
            private ComponentKey controller;
            private Zone last = Zone.ELSEWHERE;
            private AirlockSide destination;
            private long lastRequest = Long.MIN_VALUE / 2;

            Minded(AirlockSite site) {
                this.site = site;
            }

            void observe(ScenarioRun run, ScenarioContext ctx, ScenarioShip ship, Zone now, boolean named) {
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
                Optional<ShipHandle> handle = ship.handle(ctx.systems().directory());
                if (handle.isEmpty()) {
                    return;
                }
                if (holding) {
                    ctx.systems().airlocks().requestCycle(handle.orElseThrow(), controller, wanted, ctx.now());
                    return;
                }
                AirlockRequestResult result = ctx.systems().airlocks().requestCycle(
                        handle.orElseThrow(), controller, wanted, ctx.now());
                lastRequest = run.elapsedTicks();
                run.beat("Airlock: cycling to the " + wanted.name().toLowerCase(Locale.ROOT) + " for you"
                        + (named ? " at the " + site.name() : "")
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
}
