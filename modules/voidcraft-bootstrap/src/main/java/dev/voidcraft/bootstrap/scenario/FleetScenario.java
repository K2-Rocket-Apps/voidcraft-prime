package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.application.damage.DamageClaim;
import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.application.scenario.ScenarioStageException;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoLayout;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.combat.ShipCombatRecord;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * {@code /voidcraftdev scenario fleet [count]}: you, alone on the <i>Endeavour</i>, against a
 * number of corvettes you choose — five unless you say otherwise, one to eight.
 *
 * <p>She is the sandbox's ship with nobody aboard: board her through the starboard airlock and fight
 * her from her own consoles. The corvettes stand round her, each with its beam turret laid on
 * her hull. The first is dead ahead, facing her nose to nose, so her own nose turret bears on it
 * from the start. The rest are off her beams and astern, where she has to turn with Helm to bring
 * her turret round. Their scripted gunners fire in turn, one shot every {@link #FIRE_GAP_TICKS},
 * for as long as they can.
 *
 * <p>Who is in the fight is the server's own answer (Issue #312, ADR-0121): a corvette is out once
 * its combat status is not {@code OPERATIONAL} — none of its weapons can fire or be powered to, or its
 * generators or hull are gone — and back in if that changes. Its power runs down its centre line
 * ({@link ScenarioHulls#corvette}), so a beam down its axis or across its middle cuts it. The
 * <i>Endeavour</i> is lost when she is {@code DESTROYED}, or {@code MISSION_KILLED} for longer than
 * ADR-0120 D4's repair window ({@link #REPAIR_WINDOW_TICKS}): her crew may still bring her back inside
 * it. The scenario decides only when a corvette's gunner presses Fire.
 *
 * <p>The corvettes are light hulls (Issue #271, ADR-0070): light cores, a light turret and a light
 * emitter. A light core is coolable at its whole declared output, so unlike every standard core in
 * the other scenarios, a corvette's cores are not capped against #241. Its engineer is still
 * seated at its Engineering console.
 */
public final class FleetScenario implements ScenarioDefinition {

    /** The fewest, the most, and the default number of corvettes. */
    static final ScenarioSize SIZE = new ScenarioSize("enemy ships", 1, 8, 5);

    /** How often one corvette fires, in turn: with five, each fires about every eight seconds. */
    static final int FIRE_GAP_TICKS = 30;

    /** How often the battle is scored. */
    static final int SCORE_PERIOD_TICKS = 10;

    /**
     * How long the <i>Endeavour</i> may be mission-killed before the battle is lost: ADR-0120 D4's 60 s
     * repair window, in which her crew can bring her back into the fight.
     */
    static final int REPAIR_WINDOW_TICKS = 1_200;

    /** How long one battle step runs before renewing itself, inside a step's longest timeout. */
    static final int HOLD_TICKS = 5_000;

    /** When the battle is called undecided: a quarter of an hour of the simulation's time. */
    static final int MAX_BATTLE_TICKS = 18_000;

    static final String ENDEAVOUR = SandboxScenario.ENDEAVOUR;

    /**
     * Where each corvette stands, in the order they are added: its bearing from its aim point on the
     * Endeavour (0 due west, 90 due north, 180 due east, 270 due south), how far off, and the cell
     * of hers it is laid on, in her blueprint's frame. Her bow is {@code +Z}; her port side is
     * {@code +X} (ADR-0062), so the corvettes to the west are on her starboard side.
     */
    record Station(String where, double bearing, double standoff, BlockCell aim, boolean torpedoBoat) {
    }

    /**
     * How far off a torpedo boat stands: past the distance a torpedo covers before its warhead arms
     * ({@link FleetGeometry#armingRunMetres}, about 145 m), so its rounds arrive armed. A gunship
     * stands inside her beam's reach instead; every corvette carries both, and fights with the one
     * that reaches from where it stands.
     */
    static final double TORPEDO_STANDOFF = 150.0;

    static final List<Station> STATIONS = List.of(
            new Station("dead ahead", 270.0, 70.0, new BlockCell(0, 3, 24), false),
            new Station("off her starboard bow", 315.0, TORPEDO_STANDOFF, new BlockCell(-9, 3, 18), true),
            new Station("off her port beam", 180.0, 58.0, new BlockCell(9, 3, 7), false),
            new Station("off her port quarter", 135.0, TORPEDO_STANDOFF, new BlockCell(9, 3, -9), true),
            new Station("off her starboard beam", 0.0, 58.0, new BlockCell(-9, 3, 7), false),
            new Station("off her port bow", 225.0, TORPEDO_STANDOFF, new BlockCell(9, 3, 18), true),
            new Station("dead astern", 90.0, 64.0, new BlockCell(-2, 3, -15), false),
            new Station("off her starboard quarter", 45.0, TORPEDO_STANDOFF, new BlockCell(-9, 3, -9), true));

    @Override
    public String id() {
        return "fleet";
    }

    @Override
    public String title() {
        return "FLEET ACTION";
    }

    @Override
    public String summary() {
        return "you alone on the Endeavour against corvettes laid on her from every side: board her, turn her"
                + " to bring her turret to bear, and disable them before they disable her";
    }

    @Override
    public ArenaPlan arena() {
        // Wide enough for the torpedo boats on the diagonals, 150 m out, and their pads.
        return new ArenaPlan(-136, 136, -136, 142, 28);
    }

    @Override
    public boolean guardsArena() {
        return false;
    }

    @Override
    public ArenaPlan arena(ScenarioRun run) {
        if (SandboxScenario.capital(run).isPresent()) {
            return CoscoSandbox.fleetArena(SandboxScenario.capital(run).orElseThrow(), TORPEDO_STANDOFF);
        }
        return arena();
    }

    /** The Endeavour first, as before; Strake and the capital hulls when the player picks one. */
    @Override
    public List<ShipOption> ships() {
        return List.of(CommandShips.ENDEAVOUR, CommandShips.STRAKE, CommandShips.COSCO, CommandShips.TEMPEST);
    }

    @Override
    public boolean staged() {
        return true;
    }

    @Override
    public Optional<ScenarioSize> size() {
        return Optional.of(SIZE);
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        return script(run, SandboxScenario::endeavour, List.of(), List.of(), true, STATIONS);
    }

    // The Tactical playtest uses the same boarding, protection and combat loop with its own fitted arena.
    static List<ScenarioStep> script(ScenarioRun run,
            java.util.function.Function<CrewedShip, List<ScenarioStep>> buildFlagship,
            List<ScenarioStep> additionalShips, List<ScenarioStep> commissioning, boolean pads,
            List<Station> stations) {
        int count = run.context().size() > 0 ? run.context().size() : SIZE.defaultValue();
        Optional<HullProfile> capital = SandboxScenario.capital(run);
        boolean cosco = capital.isPresent();
        boolean strake = SandboxScenario.strake(run);
        String flagship = capital.map(HullProfile::shipKey)
                .orElse(strake ? SandboxScenario.STRAKE : ENDEAVOUR);
        CrewedShip endeavour = new CrewedShip(flagship);
        SandboxScenario.Keeper[] keeper = new SandboxScenario.Keeper[1];
        CoscoHull[] hull = new CoscoHull[1];
        List<CrewedShip> corvettes = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            corvettes.add(new CrewedShip(name(i)));
        }
        Battle battle = new Battle(count, endeavour.toString(), stations);

        List<ScenarioStep> steps = new ArrayList<>();
        if (cosco) {
            // Her own build, as the sandbox builds her: plan, streamed blocks, settled topology, doors and
            // split buses. The keeper is made once her plan is known.
            steps.addAll(CoscoSandbox.build(run, capital.get(), endeavour, hull, keeper));
        } else if (strake) {
            keeper[0] = new SandboxScenario.Keeper(SandboxScenario.STRAKE,
                    List.of(new SandboxScenario.AirlockSite("starboard airlock", StrakeHull.AIRLOCK_CONTROLLER,
                            SandboxScenario.Zone::strake)));
            run.monitor(CombatSteps.narrator(endeavour));
            run.monitor(r -> keeper[0].observe(r));
            steps.add(ScenarioBuild.survey());
            steps.addAll(SandboxScenario.strake(endeavour));
        } else {
            keeper[0] = new SandboxScenario.Keeper();
            run.monitor(CombatSteps.narrator(endeavour));
            run.monitor(r -> keeper[0].observe(r));
            steps.add(ScenarioBuild.survey());
            steps.addAll(buildFlagship.apply(endeavour));
        }
        for (int i = 0; i < count; i++) {
            int index = i;
            Station station = stations.get(index);
            steps.addAll(cosco
                    ? corvette(index, station, flagship, r -> coscoAim(r, flagship, hull[0], index), true, pads)
                    : corvette(index, station, flagship, r -> endeavourAim(r, index, station), false, pads));
        }
        // Task #54: every ship stands on its pad now, and the open arena between them need not tick.
        steps.addAll(additionalShips);
        steps.add(ScenarioBuild.keepGroundLoaded());
        for (int i = 0; i < count; i++) {
            CrewedShip corvette = corvettes.get(i);
            String key = ScenarioShip.keyOf(name(i));
            steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, key + "-board", corvette,
                    EnumSet.of(CombatSteps.Station.TACTICAL, CombatSteps.Station.ENGINEERING)));
        }
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "claims", "scope who may hit whom",
                r -> claims(r, endeavour, corvettes)));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "airlock", "find the airlock controllers",
                r -> keeper[0].locate(r, endeavour)));
        // A capital hull's faces hold four or more capital emitters each, and take longer to fill.
        steps.add(ScenarioStep.await(ScenarioLifecycle.SETUP, cosco ? "capital-shields" : "endeavour-shields",
                "the " + endeavour + "'s shields to charge", cosco ? 3_600 : 1_200,
                r -> charged(r.context(), endeavour),
                r -> new ScenarioReadouts(r.context().systems()).shieldSummary(endeavour.ship(r.context()).key())));
        steps.addAll(commissioning);
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "briefing", "tell the player where everything is",
                r -> {
                    if (cosco) {
                        coscoBriefing(r, flagship, count);
                    } else {
                        briefing(r, endeavour, count, stations);
                    }
                }));
        steps.add(ScenarioStep.gate("staged", "you to say /voidcraftdev scenario " + run.definition().id() + " start",
                r -> aboard(r, endeavour, cosco ? hull[0] : null)));

        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "open-fire", "open fire", r -> {
            battle.startedAt = r.elapsedTicks();
            r.beat("OPEN FIRE: " + count + " corvette" + (count == 1 ? "" : "s") + " engage the " + endeavour
                    + ", one shot every " + FIRE_GAP_TICKS / 20.0 + " s in turn");
        }));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "battle", "the battle to be decided", HOLD_TICKS + 1,
                r -> { },
                r -> fight(r, endeavour, corvettes, battle),
                r -> battle.standing()));
        return steps;
    }

    static String name(int index) {
        return "Corvette " + (index + 1);
    }

    // ------------------------------------------------------------------ setup

    /** Where corvette {@code index} is laid on the Endeavour or Strake: a skin cell of her blueprint. */
    private static WorldPoint endeavourAim(ScenarioRun run, int index, Station station) {
        ScenarioContext ctx = run.context();
        boolean strake = SandboxScenario.strake(run);
        String name = strake ? SandboxScenario.STRAKE : ENDEAVOUR;
        ScenarioShip flagship = ctx.ship(name);
        BlockCell aim = strake ? strakeAim(index) : station.aim();
        return new ScenarioReadouts(ctx.systems()).world(flagship, flagship.local(aim))
                .orElseThrow(() -> new ScenarioException(name + " has no readable frame"));
    }

    /** Skin cells on the Strake matching fleet station bearings. */
    private static BlockCell strakeAim(int index) {
        return switch (index % STATIONS.size()) {
            case 0 -> new BlockCell(0, 4, StrakeHull.BOW);
            case 1 -> new BlockCell(StrakeHull.flank(-1, 4, 23), 4, 23);
            case 2 -> new BlockCell(StrakeHull.flank(1, 4, -4), 4, -4);
            case 3 -> new BlockCell(StrakeHull.flank(1, 4, -20), 4, -20);
            case 4 -> new BlockCell(StrakeHull.flank(-1, 4, -4), 4, -4);
            case 5 -> new BlockCell(StrakeHull.flank(1, 4, 23), 4, 23);
            case 6 -> new BlockCell(0, 4, StrakeHull.STERN);
            default -> new BlockCell(StrakeHull.flank(-1, 4, -20), 4, -20);
        };
    }

    /**
     * Where corvette {@code index} is laid on the USS Cosco: the mount of hers that reaches farthest toward where
     * the corvette stands, so it is laid on her skin on that side, among those a plate can be laid level with
     * inside the world's build height.
     *
     * <p>She is a Valkyrien Skies ship, and her top may stand above the build limit; a corvette is assembled
     * from a plate of real blocks, which may not. Built on high ground, the mount farthest toward one quarter
     * stood at y 429 and the fleet failed at its fourth corvette (task #54). A mount lower on the same side is
     * as good a thing to lay a turret on.
     */
    private static WorldPoint coscoAim(ScenarioRun run, String flagship, CoscoHull hull, int index) {
        ScenarioContext ctx = run.context();
        ScenarioShip cosco = ctx.ship(flagship);
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        double radians = Math.toRadians(STATIONS.get(index).bearing());
        double dx = -Math.cos(radians);
        double dz = -Math.sin(radians);
        int ceiling = plateCeiling(ctx);
        WorldPoint best = null;
        double reach = Double.NEGATIVE_INFINITY;
        for (BlockCell mount : CoscoSandbox.outwardMounts(hull)) {
            double along = mount.x() * dx + mount.z() * dz;
            if (along <= reach) {
                continue;
            }
            WorldPoint at = read.world(cosco, cosco.local(mount))
                    .orElseThrow(() -> new ScenarioException(flagship + " has no readable frame"));
            if ((int) Math.floor(at.y()) - TURRET_ABOVE_PLATE <= ceiling) {
                best = at;
                reach = along;
            }
        }
        if (best != null) {
            return best;
        }
        BlockCell rim = CoscoSandbox.outermost(hull, dx, dz);
        return read.world(cosco, cosco.local(rim))
                .orElseThrow(() -> new ScenarioException(flagship + " has no readable frame"));
    }

    /** How far a corvette's turret stands above its plate. */
    private static final int TURRET_ABOVE_PLATE = 3;

    /** Room left above a corvette's plate for its hull and turret, under the build limit. */
    static final int CORVETTE_HEADROOM = 16;

    /** The highest y a corvette's plate may be laid at in the arena's dimension. */
    static int plateCeiling(ScenarioContext ctx) {
        return ctx.stage().buildLimits(ctx.requireSite().dimension())
                .map(limits -> limits.maxY() - CORVETTE_HEADROOM)
                .orElse(Integer.MAX_VALUE);
    }

    /**
     * One corvette, measured from the command ship's frame, padded, built laid on her, and fitted.
     *
     * @param index which station
     * @param flagship the command ship's name
     * @param aimOf the point of hers the corvette is laid on
     * @param level whether the corvette stands level with that point on a pad of its own in the air,
     *     rather than on the ground: a capital hull's rim stands far above the arena floor
     */
    private static List<ScenarioStep> corvette(int index, Station station, String flagship,
            java.util.function.Function<ScenarioRun, WorldPoint> aimOf, boolean level, boolean pads) {
        String name = name(index);
        String key = ScenarioShip.keyOf(name);
        // A gunship's fixed turret aims with its hull, so it faces her square on; a torpedo boat on a
        // diagonal faces the nearer quarter and its guided rounds turn in the rest of the way.
        BlockFacing facing = FleetGeometry.facingFrom(90.0 * Math.round(station.bearing() / 90.0 - 1e-9));
        BlockCell[] plate = new BlockCell[1];
        WorldPoint[] aim = new WorldPoint[1];
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, key + "-place", "measure where " + name + " stands", r -> {
            ScenarioContext ctx = r.context();
            aim[0] = aimOf.apply(r);
            BlockCell ground = FleetGeometry.plateOnBearing(ctx.requireSite(), aim[0], station.bearing(),
                    station.standoff(), 0);
            // Level with the point, its turret three cells above its plate as on the ground, and never above
            // the build limit, where no plate can be laid.
            plate[0] = level ? new BlockCell(ground.x(), Math.min(plateCeiling(ctx),
                    Math.max(ground.y(), (int) Math.floor(aim[0].y()) - TURRET_ABOVE_PLATE)), ground.z()) : ground;
            // To the server log only: where this corvette went and the point it is laid on, which is what a report
            // like task #54's (a plate at y 429) needs and its log did not have.
            r.note(String.format(java.util.Locale.ROOT, "%s laid at (%d, %d, %d), on her point at y %.1f",
                    name, plate[0].x(), plate[0].y(), plate[0].z(), aim[0].y()));
        }));
        if (pads) {
            steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, key + "-pad",
                    r -> FleetGeometry.corvettePad(plate[0], facing)));
        }
        steps.addAll(ScenarioBuild.ship(ScenarioLifecycle.SETUP, name, r -> plate[0],
                (r, ship) -> ship.plateCentre(),
                (r, ship) -> {
                    var frame = new ScenarioReadouts(r.context().systems()).frame(ship)
                            .orElseThrow(() -> new ScenarioException(name + " has no frame"));
                    ScenarioHulls.RaiderLayout laid = FleetGeometry.corvetteLayout(frame, ship.plateCentre(), aim[0],
                            facing);
                    // Off her diagonal there is no line to lay a turret on; the tube's rounds steer.
                    return (station.torpedoBoat()
                            ? ScenarioHulls.torpedoBoat(new ScenarioHulls.RaiderLayout(laid.launcherY(), 0))
                            : ScenarioHulls.corvette(laid)).turned(facing);
                },
                station.torpedoBoat()
                        ? ScenarioBuild.fitted(List.of(StationRoles.TACTICAL, StationRoles.ENGINEERING),
                                WeaponTypes.BEAM_MOUNT, 1, PowerTypes.GENERATOR, 2, ShieldEmitterTypes.EMITTER, 1,
                                LauncherTypes.LAUNCHER_MOUNT, 1, LauncherTypes.MAGAZINE, 1,
                                SensorTypes.SEARCH_ARRAY, 1)
                        : ScenarioBuild.fitted(List.of(StationRoles.TACTICAL, StationRoles.ENGINEERING),
                                WeaponTypes.BEAM_MOUNT, 1, PowerTypes.GENERATOR, 2, ShieldEmitterTypes.EMITTER, 1)));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, key + "-built", "announce " + name, r -> r.beat(name
                + " on station " + station.where() + ", " + Math.round(station.standoff()) + " m off, "
                + (station.torpedoBoat() ? "a torpedo boat: it launches at the " + flagship + " from outside her"
                        + " beam's reach" : "turret laid on the " + flagship))));
        return steps;
    }

    /**
     * Who may damage whom: the player, and nobody else, may damage a corvette; the corvettes'
     * gunners, and the player, may damage the Endeavour. With no player, only the corvettes fight.
     */
    private static void claims(ScenarioRun run, CrewedShip endeavour, List<CrewedShip> corvettes) {
        ScenarioContext ctx = run.context();
        Set<ActorKey> gunners = new LinkedHashSet<>();
        for (CrewedShip corvette : corvettes) {
            if (corvette.gunner != null) {
                gunners.add(corvette.gunner.actor());
            }
        }
        Optional<UUID> player = ctx.request().player();
        ActorKey owner = player.map(ActorKeys::fromUuid).orElseGet(() -> gunners.iterator().next());
        Set<ActorKey> allies = new LinkedHashSet<>(gunners);
        allies.remove(owner);
        try {
            ctx.systems().protection().scoped().grant(ctx.scope(), endeavour.ship(ctx).key(),
                    new DamageClaim(owner, allies), ctx.systems().protection().fileClaims());
            if (player.isPresent()) {
                for (CrewedShip corvette : corvettes) {
                    ctx.systems().protection().scoped().grant(ctx.scope(), corvette.ship(ctx).key(),
                            new DamageClaim(owner, Set.of()), ctx.systems().protection().fileClaims());
                }
            } else {
                run.beat("No player started this run, so nobody may damage the corvettes");
            }
        } catch (IllegalStateException refused) {
            throw new ScenarioException(refused.getMessage());
        }
        for (CrewedShip corvette : corvettes) {
            ShipKey key = corvette.ship(ctx).key();
            ctx.systems().damage().watch(key);
            ctx.resources().hold(corvette + " damage watch", () -> ctx.systems().damage().forget(key));
        }
        // The command ship too, whoever seated her crew: the battle's hull report is her tally. Her setup
        // engineer's boarding already watches the Endeavour; nothing boards the USS Cosco that way.
        ShipKey flagship = endeavour.ship(ctx).key();
        ctx.systems().damage().watch(flagship);
        ctx.resources().hold(endeavour + " damage watch", () -> ctx.systems().damage().forget(flagship));
        run.note("damage claims scoped to " + ctx.scope() + " for " + owner);
    }

    private static void briefing(ScenarioRun run, CrewedShip endeavour, int count, List<Station> stations) {
        ScenarioContext ctx = run.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ScenarioShip ship = endeavour.ship(ctx);
        WorldPoint door = read.world(ship, ship.local(EndeavourHull.OUTER_DOOR.get(0)))
                .orElseThrow(() -> new ScenarioException(ENDEAVOUR + " has no readable frame"));
        StringBuilder where = new StringBuilder();
        for (int i = 0; i < count; i++) {
            where.append(i == 0 ? "" : "; ").append(name(i)).append(' ').append(stations.get(i).where());
        }
        run.beat(count + " corvette" + (count == 1 ? "" : "s") + " stand round her: " + where + ".");
        String start = stations.get(0).bearing() == 270
                ? "Her nose turret bears on " + name(0) + " from the start. For the others, turn"
                : "The forward firing lane is clear. For the corvettes, turn";
        run.beat(start + " her with Helm's yaw"
                + " keys until her nose points at one, then designate it and fire from Tactical. A corvette is out"
                + " when its turret loses power: cut the power line down its middle.");
        if (count > 1) {
            run.beat("The corvettes on her diagonals are torpedo boats, 150 m out beyond her beam's reach: their"
                    + " rounds arm on the way in, and her point defense engages them. Close with Helm to bring the"
                    + " beam to bear, or answer with her own torpedoes.");
        }
        run.beat(String.format(Locale.ROOT, "Engineering moves shield power between faces as they take fire."
                + " Her starboard airlock is at %.0f %.0f %.0f if you want to step outside.", door.x(), door.y(),
                door.z()));
    }

    private static void coscoBriefing(ScenarioRun run, String flagship, int count) {
        StringBuilder where = new StringBuilder();
        for (int i = 0; i < count; i++) {
            where.append(i == 0 ? "" : "; ").append(name(i)).append(' ').append(STATIONS.get(i).where());
        }
        run.beat(count + " corvette" + (count == 1 ? "" : "s") + " stand round the " + flagship
                + ", each laid on her skin on its side: " + where + ".");
        run.beat("Her phaser banks bear on every side: on Tactical, step the view to Banks and fire every bank that"
                + " bears, or lock one corvette and fire at it. A corvette is out when its turret loses power.");
        if (count > 1) {
            run.beat("The corvettes on her diagonals are torpedo boats 150 m out: their rounds arm on the way in,"
                    + " and her point defense engages them.");
        }
    }

    /**
     * Puts the player on her bridge, between Helm, Tactical and the Captain's console, facing the
     * main viewscreen, and says the fight is theirs to start. They go back where they stood when
     * the scenario is stopped, so a stop does not drop them from the sky where she was.
     */
    private static void aboard(ScenarioRun run, CrewedShip endeavour, CoscoHull cosco) {
        ScenarioContext ctx = run.context();
        Optional<UUID> player = ctx.request().player();
        if (player.isPresent()) {
            ScenarioShip ship = endeavour.ship(ctx);
            ShipFrame frame = new ScenarioReadouts(ctx.systems()).frame(ship)
                    .orElseThrow(() -> new ScenarioException(endeavour + " has no readable frame"));
            BlockCell standing;
            BlockCell screen;
            if (cosco != null) {
                // Where her main bridge's Tactical officer stands, facing the console.
                CoscoLayout.Reservation tactical = cosco.layout().reservations(CoscoLayout.ReservationKind.CONSOLE)
                        .stream().filter(r -> r.label().equals("TACTICAL"))
                        .max(java.util.Comparator.comparingInt(r -> r.cell().y()))
                        .orElseThrow(() -> new ScenarioException("the " + endeavour + " has no Tactical console"));
                standing = ship.local(tactical.access().orElse(tactical.cell().offset(0, 0, -1)));
                screen = ship.local(tactical.cell());
            } else {
                standing = ship.local(EndeavourHull.BRIDGE_STANDING);
                screen = ship.local(new BlockCell(0, EndeavourHull.SCREEN_LOW + 1, EndeavourHull.SCREEN_Z));
            }
            WorldPoint feet = frame.toWorld(new ModelPoint(standing.x() + 0.5, standing.y(), standing.z() + 0.5));
            WorldPoint look = frame.toWorld(screen.centreInModel());
            Optional<ScenarioStage.ObserverSnapshot> before = ctx.stage().boardPlayer(player.orElseThrow(),
                    ctx.dimension(), feet, look);
            if (before.isPresent()) {
                ctx.resources().hold("the player back where they stood before boarding", () -> {
                    if (!ctx.stage().returnPlayer(before.orElseThrow())) {
                        throw new ScenarioStageException("the player is offline or elsewhere; left where they are");
                    }
                });
                run.beat(cosco != null
                        ? endeavour + ": you are on her main bridge at her Tactical console. Its Banks page fires"
                                + " every phaser bank that bears; Helm is beside it."
                        : ENDEAVOUR + ": you are on her bridge. Helm is ahead on your left, Tactical ahead on your"
                                + " right, the Captain's console behind you.");
            } else {
                run.beat("You are not online in this dimension, so you were not put aboard the " + endeavour + ".");
            }
        }
        String command = " /voidcraftdev scenario " + run.definition().id();
        run.beat("STAGED. Nothing fires until you say so: walk her, open any console, lock a target. Type"
                + command + " start to begin;" + command + " status or stop.");
    }

    // ------------------------------------------------------------------ the battle

    /** The battle's running score. */
    static final class Battle {
        final int count;
        final List<Station> stations;
        final String flagship;
        final boolean[] out;
        long startedAt;
        long flagshipOutSince = Long.MIN_VALUE;
        long lastShot = Long.MIN_VALUE / 2;
        int next;
        int shots;
        int torpedoes;
        String lastScore = "";

        Battle(int count, String flagship, List<Station> stations) {
            this.stations = List.copyOf(stations);
            this.count = count;
            this.flagship = flagship;
            this.out = new boolean[count];
        }

        int disabled() {
            int total = 0;
            for (boolean each : out) {
                total += each ? 1 : 0;
            }
            return total;
        }

        String standing() {
            return disabled() + " of " + count + " corvettes disabled, " + shots + " shots fired at the "
                    + flagship + " (" + torpedoes + " torpedo launches)"
                    + (lastScore.isEmpty() ? "" : "; " + lastScore);
        }
    }

    private static StepOutcome fight(ScenarioRun run, CrewedShip endeavour, List<CrewedShip> corvettes,
            Battle battle) {
        ScenarioContext ctx = run.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        long now = run.elapsedTicks();
        if (now % SCORE_PERIOD_TICKS == 0) {
            for (int i = 0; i < corvettes.size(); i++) {
                ShipKey key = corvettes.get(i).ship(ctx).key();
                Optional<ShipCombatRecord> record = ctx.systems().combat().record(key);
                boolean gone = !ctx.systems().directory().resolve(key).isAvailable();
                boolean out = gone || record.map(held -> !held.status().inTheFight()).orElse(false);
                if (out != battle.out[i]) {
                    battle.out[i] = out;
                    run.beat(out
                            ? name(i) + " is OUT of the fight: " + (gone ? "its hull is gone"
                                    : record.orElseThrow().status() + ", " + record.orElseThrow().cause().describe())
                                    + " (" + battle.disabled() + " of " + battle.count + ")"
                            : name(i) + " is BACK in the fight (" + battle.disabled() + " of " + battle.count + ")");
                }
            }
            battle.lastScore = endeavour + " " + read.shieldSummary(endeavour.ship(ctx).key());
            ShipKey flagship = endeavour.ship(ctx).key();
            Optional<ShipCombatRecord> her = ctx.systems().combat().record(flagship);
            ShipCombatStatus status = her.map(ShipCombatRecord::status).orElse(ShipCombatStatus.OPERATIONAL);
            // Her destruction is read first: a corvette going out on the score she is destroyed does not win it.
            if (status == ShipCombatStatus.DESTROYED) {
                run.outcome(String.format(Locale.ROOT, "DEFEAT: the %s is destroyed after %d s (%s), with %d of %d"
                        + " corvettes disabled", endeavour, (now - battle.startedAt) / 20,
                        her.orElseThrow().cause().describe(), battle.disabled(), battle.count));
                return StepOutcome.DONE;
            }
            if (battle.disabled() == battle.count) {
                run.outcome(String.format(Locale.ROOT, "VICTORY: the %s disabled all %d corvette%s in %d s; %s",
                        endeavour, battle.count, battle.count == 1 ? "" : "s", (now - battle.startedAt) / 20,
                        hullReport(read, endeavour.ship(ctx).key())));
                return StepOutcome.DONE;
            }
            if (status == ShipCombatStatus.MISSION_KILLED) {
                if (battle.flagshipOutSince == Long.MIN_VALUE) {
                    battle.flagshipOutSince = now;
                    run.beat(endeavour + " is OUT of the fight: " + her.orElseThrow().cause().describe() + ". Repair"
                            + " her within " + REPAIR_WINDOW_TICKS / 20 + " s.");
                } else if (now - battle.flagshipOutSince >= REPAIR_WINDOW_TICKS) {
                    run.outcome(String.format(Locale.ROOT, "DEFEAT: the %s was out of the fight for %d s (%s), with"
                            + " %d of %d corvettes disabled", endeavour, REPAIR_WINDOW_TICKS / 20,
                            her.orElseThrow().cause().describe(), battle.disabled(), battle.count));
                    return StepOutcome.DONE;
                }
            } else if (battle.flagshipOutSince != Long.MIN_VALUE) {
                battle.flagshipOutSince = Long.MIN_VALUE;
                run.beat(endeavour + " is BACK in the fight.");
            }
            if (now - battle.startedAt >= MAX_BATTLE_TICKS) {
                run.outcome(String.format(Locale.ROOT, "UNDECIDED after %d s: %d of %d corvettes disabled; %s",
                        (now - battle.startedAt) / 20, battle.disabled(), battle.count,
                        hullReport(read, endeavour.ship(ctx).key())));
                return StepOutcome.DONE;
            }
        }
        if (now - battle.lastShot >= FIRE_GAP_TICKS) {
            for (int tried = 0; tried < corvettes.size(); tried++) {
                int index = (battle.next + tried) % corvettes.size();
                if (battle.out[index]) {
                    continue;
                }
                if (battle.stations.get(index).torpedoBoat() && !tubeReady(ctx, corvettes.get(index))) {
                    // A tube that is cycling or reloading is not pressed: the turn passes on, as a
                    // gunner would not press Launch at a tube that says it is not ready.
                    continue;
                }
                battle.next = index + 1;
                battle.lastShot = now;
                CrewSeat gunner = corvettes.get(index).gunner();
                CrewAction press;
                if (battle.stations.get(index).torpedoBoat()) {
                    // A torpedo boat launches at what its own array has found and its gunner
                    // designated, and its gunner designates the flagship: Next Target steps through
                    // what the array holds — the other corvettes are contacts too — until the
                    // designation names her, and only then is Launch pressed. A corvette never
                    // launches at a corvette.
                    Optional<ShipKey> held = ctx.crew().designated(gunner);
                    if (held.isEmpty() || !held.orElseThrow().equals(endeavour.ship(ctx).key())) {
                        press = ctx.crew().nextTarget(gunner);
                    } else {
                        press = ctx.crew().launch(gunner);
                        if (press.refusedLocally().isEmpty()) {
                            battle.torpedoes++;
                        }
                    }
                } else {
                    press = ctx.crew().fire(gunner);
                }
                if (press.refusedLocally().isEmpty()) {
                    battle.shots++;
                }
                run.note(name(index) + " " + press.describe());
                break;
            }
        }
        return run.stepElapsedTicks() >= HOLD_TICKS ? StepOutcome.goTo("battle") : StepOutcome.CONTINUE;
    }

    private static boolean tubeReady(ScenarioContext ctx, CrewedShip corvette) {
        return corvette.launcher(ctx)
                .map(tube -> new ScenarioReadouts(ctx.systems()).launcherReady(corvette.ship(ctx).key(), tube))
                .orElse(false);
    }

    private static String hullReport(ScenarioReadouts read, ShipKey endeavour) {
        ScenarioDamageLedger.Tally hull = read.damage(endeavour);
        ScenarioDamageLedger.ShieldTally shields = read.shieldTally(endeavour);
        return String.format(Locale.ROOT, "her shields absorbed %d hit(s) and fell %d time(s); %d block(s) of her"
                + " hull destroyed and %d cell(s) damaged", shields.hits(), shields.collapses(), hull.blocksRemoved(),
                hull.cellsDamaged());
    }

    /** Whether every face of hers with an emitter is charged to capacity. */
    private static boolean charged(ScenarioContext ctx, CrewedShip endeavour) {
        Optional<Map<ShieldRegion, ShieldRegionState>> regions = new ScenarioReadouts(ctx.systems())
                .shields(endeavour.ship(ctx).key()).map(bank -> bank.regions());
        if (regions.isEmpty()) {
            return false;
        }
        int faces = 0;
        for (ShieldRegionState state : regions.orElseThrow().values()) {
            if (state.emitters().isEmpty()) {
                continue;
            }
            faces++;
            if (state.collapsed() || state.capacity() <= 0.0 || state.charge() < state.capacity() * 0.99) {
                return false;
            }
        }
        return faces == ShieldRegion.values().length;
    }
}
