package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.bootstrap.devcommand.DevFixtureRegistry.DevFixtureRecord;
import dev.voidcraft.domain.component.ComponentCommandOrigin;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldCommandOrigin;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.ewar.EwarExtension;
import dev.voidcraft.model.ewar.EwarMode;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.launcher.MagazineTuning;
import dev.voidcraft.model.pointdefense.PointDefenseExtension;
import dev.voidcraft.model.pointdefense.PointDefenseState;
import dev.voidcraft.model.power.OverloadMath;
import dev.voidcraft.model.power.ReactorProfile;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.tractor.TractorEmitterExtension;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Installs and removes a deterministic test rig on an already-assembled ship, entirely through
 * the real authoritative registration paths — {@code ComponentCommands.register} with
 * {@link ComponentCommandOrigin#SERVER} (the identical entry point incremental block discovery
 * calls), {@code ShieldCommands.setEmitters}, and {@code StationRegistry.bind}.
 *
 * <p>There is no supported way to create a Valkyrien Skies ship programmatically (ADR-0002), so a
 * fixture cannot spawn a hull. What it can do — and what every command here does — is attach a
 * known, reproducible component and station layout onto a hull a player already assembled, the
 * same way a real ship gradually acquires reactors, storage, thrusters, shield emitters, launcher
 * mounts, magazines, point-defense mounts, and bridge stations as it is built.
 *
 * <p><b>Issue #26's ordnance is registered, not wired into the power trunk.</b> A launcher mount,
 * a magazine feeding it, a point-defense mount, and Issue #36's jammer array and decoy
 * launcher ({@link #ORDNANCE_FIXTURE_COMPONENT_COUNT})
 * are installed at {@link Anchor#offset} cells clear of every other node, purely so a live
 * dedicated server can spawn a ship carrying real, correctly typed, inspectable instances of the
 * three new component types for {@code verification/issue-26-guided-weapons-point-defense}. They
 * are deliberately not face-adjacent to any conducting node: {@code LauncherTuning.launchPowerWatts}
 * is a continuous ready-to-fire demand and {@code PointDefenseTuning.engagementPowerWatts} an
 * engagement-transient one, and {@code PowerAllocationSystem} now serves both at {@code HIGH}
 * priority (Tasks 11/13) — the same band the rig's own thrusters compete in. Attaching them for
 * real would mean re-deriving {@link RigBudget}'s carrying-rating and cooling-rate inequalities
 * for a fourth and fifth kind of load, which is a rebalance of an already shipped, carefully sized
 * rig, not a documentation task. So these three read {@code power=0.00}, isolated, by design —
 * see this issue's verification README for what that leaves proven versus not. Since Issue #239 that
 * makes the launcher's power real rather than nominal: an isolated tube is refused
 * {@code UNPOWERED} ({@code NO POWER} on the fire-result channel), so {@code fire} on this rig's tube
 * is refused by name. A hull that should launch is built with a reactor core beside its tube, as
 * {@code scripts/torpedo-cascade-smoke.sh}'s attacker plate is.
 *
 * <p><b>The rig has to survive the same authoritative systems a real ship does, and an earlier
 * revision did not.</b> It declared a 5 kW reactor, a 2 kW battery and a 500 W consumer on a trunk
 * of one breaker and no conduits — an ADR-0017 carrying rating of {@code 1 x breakerRatingWatts},
 * 64 W by default. The first P5 solve pushed 2 508 W through it, {@code OverloadMath} saturated the
 * breaker's stress in a single tick, and P8 tripped the breaker open. The open breaker split the
 * line into separate networks, both thrusters lost their supply, {@code PowerAllocationSystem}
 * wrote {@code powerFraction=0} back onto their extensions every tick — erasing any manual
 * {@code propulsion setpowerfraction} override before the next P6 — and Helm reported
 * {@code POWER_STARVED} with zero feasible actuators. One of the two thrusters was never adjacent
 * to a power node at all and would have been starved even without the trip.
 *
 * <p>So the layout below is sized, not guessed, and the three properties it holds are the
 * fixture's contract: <b>(1)</b> every rig node is face-adjacent to the next, so
 * {@code PowerNetworkSystem}'s adjacency topology forms exactly one network; <b>(2)</b> the rig's
 * propulsion load fits inside the reactor's declared output, which fits inside both the trunk's
 * ADR-0017 rating and the reactor's own cooling rate, all computed from the live
 * {@link ReactorTuning} — so the protective path is armed and idle rather than tripping on install
 * and the reactor never climbs to an alarm on its own load;
 * and <b>(3)</b> every thruster and every emitter is face-adjacent to a conducting node, so the
 * authoritative allocator actually serves them. {@link RigBudget} refuses the install rather than
 * register a rig that breaks any part of (2), and {@code DevFixtureFlightTest} proves all three
 * against the shipped tuning, including that the refusals fire against a tuning that breaks them.
 *
 * <p><b>The rig is laid out about the ship's centre of mass</b>, because that is the point
 * {@code ControlAllocator} takes every thruster's arm about. Two reviewers measured what the first
 * revision cost by anchoring on the block extent instead: on a hull whose mass sits two metres
 * below its block centre, a 20 kN forward push came with 40 kN·m of pitch, and two hundred ticks of
 * "forward" left the plate spinning at 6.5 rad/s while every power assertion still passed. Laid out
 * about the centre of mass, each pair's members sit at equal and opposite arms in both x and y, so
 * their torques cancel — exactly, for any hull whose centre of mass falls on the half-cell grid on
 * those two axes, which covers every uniform hull of either thickness parity, and to within a
 * quarter of a cell per axis otherwise. A first revision straddled the mass in x only, which is
 * exact for an odd number of block layers and half a cell out for an even number; a verifier
 * measured that as 10 kN·m of pitch on an ordinary two-layer hull.
 *
 * <p>Anchoring also keeps the rig on the hull at all: Valkyrien Skies puts a ship's model
 * coordinates tens of millions of blocks from the origin, so a thruster registered at ship-local
 * {@code (0, 0, 4)} would have an arm no allocator could do anything sensible with.
 *
 * <p><b>Six axes, not one.</b> {@code ControlAllocator} has always accepted a placement-aware
 * actuator at any local position and orientation; what this rig installed was thrust on z only, so
 * a Helm Up, Down, Port, or Starboard request answered {@code INFEASIBLE} — not because the
 * allocator refused it, but because no installed actuator could ever push that axis. The rig now
 * installs three axis-aligned banks of two mirrored pairs each — {@link #Z_AXIS_THRUSTER_COUNT}
 * answering Forward/Back, {@link #Y_AXIS_THRUSTER_COUNT} answering Up/Down,
 * {@link #X_AXIS_THRUSTER_COUNT} answering Port/Starboard — every pair laid out the same
 * straddle-the-centre-of-mass way the original axial bank was, so the new banks inherit the same
 * exact-cancellation guarantee rather than approximating it. See {@link #registerVerticalFarMember}
 * and {@link #registerLateralBank} for each bank's own geometry and the numerically-conditioned
 * failure modes their design avoids.
 */
final class DevFixtureRig {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-dev-commands");

    /**
     * Conducting conduits in the rig's central trunk; with the breaker they set its ADR-0017
     * rating together with every riser conduit the vertical and lateral banks add — see
     * {@link #riserConduitCountFor}.
     *
     * <p>Four, and the fourth earns its place rather than padding the rating. On a hull whose
     * centre of mass sits on a cell boundary the thruster pairs need two rows, and the +X
     * members then sit off the trunk's own row — so they need a node under them to be an attached
     * load rather than isolated demand. On a hull that needs only one row that node would land on
     * the trunk itself, so it becomes a plain trunk extension instead and the count stays the same
     * whatever hull the rig meets. See {@link Anchor#plusXStub}.
     */
    static final int TRUNK_CONDUIT_COUNT = 4;

    /** Breakers in the rig's trunk. One, so {@code power breaker} has something real to open. */
    static final int TRUNK_BREAKER_COUNT = 1;

    /** Maneuvering thrusters answering Forward/Back, as two mirrored pairs pushing +Z and -Z. */
    static final int Z_AXIS_THRUSTER_COUNT = 4;

    /** Maneuvering thrusters answering Up/Down, as two mirrored pairs pushing +Y and -Y. */
    static final int Y_AXIS_THRUSTER_COUNT = 4;

    /**
     * Maneuvering thrusters answering Port/Starboard, as two mirrored pairs pushing +X and -X.
     */
    static final int X_AXIS_THRUSTER_COUNT = 4;

    /** Every maneuvering thruster the rig installs, across all three axes. */
    static final int THRUSTER_COUNT = Z_AXIS_THRUSTER_COUNT + Y_AXIS_THRUSTER_COUNT + X_AXIS_THRUSTER_COUNT;

    /**
     * Issue #26's ordnance fixture: one launcher mount, one magazine feeding it, one point-defense
     * mount. See the class-level note above for why these three are registered, real, and
     * inspectable, but deliberately not wired into the power trunk.
     */
    static final int ORDNANCE_FIXTURE_COMPONENT_COUNT = 5;

    /**
     * ADR-0072's fixture route: one standard tractor emitter, pointing along the hull's +Z, on the
     * emitter row's fourth column — directly over the trunk's far conduit, so unlike the ordnance it is
     * a real attached load, served at NORMAL priority beside the shield emitters. It draws nothing until
     * a {@code tractor} command engages it.
     */
    static final int TRACTOR_FIXTURE_COMPONENT_COUNT = 1;

    /**
     * Thrusters that answer any one Helm translation direction (a single mirrored pair), on every
     * axis. {@link #thrustPerThrusterFor} divides the hull's full-deflection ask by this, not by
     * {@link #THRUSTER_COUNT}, because only one axis's pair ever answers a given direction.
     */
    static final int THRUSTERS_PER_DIRECTION = 2;

    /**
     * Declared consumer demand, watts: the rig's ordinary hotel load, and deliberately the demand
     * a freshly placed consumer block already declares rather than a second number to keep in step.
     */
    static final int CONSUMER_DEMAND_WATTS = PowerDiscoveryRules.DEFAULT_CONSUMER_DEMAND;

    /**
     * Fraction of the trunk's carrying rating the reactor may declare, per mille.
     *
     * <p>Load is {@code consumption + storageCharge} and the allocator never charges storage past
     * the generation surplus, so capping declared generation below the rating caps the whole
     * trunk load below the rating — including the first tick, when an empty battery takes every
     * spare watt at once.
     */
    static final int GENERATION_OF_RATING_PERMILLE = 800;

    /** Declared storage capacity, in watt-ticks, as a multiple of declared generation. */
    static final int STORAGE_TICKS_OF_GENERATION = 2;

    /**
     * How many times the sizing may re-pick a reactor class before giving up. Capping declared
     * output can move the reactor into a smaller class with a different cooling rate, so the answer
     * is a fixed point rather than one division.
     */
    private static final int SIZING_ATTEMPTS = 8;

    /**
     * Rated thrust per fixture thruster on a hull whose mass could not be read, newtons.
     *
     * <p>A floor, not the rig's rating. {@link #thrustPerThrusterFor} sizes the real one against
     * the hull the rig is being installed on, exactly as {@link RigBudget} sizes the reactor
     * against the live balance constants. This value only applies when the ship has no physics
     * view yet — the same condition under which the anchor falls back to the block extent — and
     * the install summary says so, because {@code fixture reset} once the ship has settled is
     * what replaces both guesses with the measured answer.
     */
    static final double UNSIZED_THRUSTER_MAX_THRUST_NEWTONS = 10_000.0;

    /**
     * How much thrust the rig carries relative to the full-deflection ask.
     *
     * <p>Exactly one: the bank is rated to meet the most the flight surface can ask of this hull,
     * and not a newton more. A rig that carried headroom would be claiming a capability the
     * pilot has no way to command, and one that carried less could not answer its own stick.
     *
     * <p>It is <b>not</b> load-bearing for torque, and an earlier revision of this comment said it
     * was. Rating to exactly the ask does put a full-deflection command on the allocator's clamp,
     * where any mirrored pair cancels — but that made the rig torque-free at exactly one operating
     * point and hid a real defect everywhere else: a partial stick, a damping assist, or simply
     * breaking a block off the hull after install moves the demand into the interior. The fix for
     * that is the layout, not this number; see {@link Anchor#thruster}, and the interior cases
     * {@code DevFixtureFlightTest} now measures.
     */
    static final double THRUST_HEADROOM = 1.0;

    /** Ship-local point the whole rig is laid out around when nothing about the hull is readable. */
    static final ModelPoint ORIGIN_PIVOT = new ModelPoint(0.5, 0.5, 0.5);

    /**
     * The force a thruster puts on the ship, not where its nozzle points — see
     * {@code ActuatorDescriptor}. {@link #FORWARD} pushes the hull toward +Z, matching
     * {@code HelmIntent}'s axis convention: translation is port/up/forward on (x, y, z), port being +X
     * (ADR-0062).
     */
    private static final ModelVector FORWARD = new ModelVector(0, 0, 1);

    private static final ModelVector AFT = new ModelVector(0, 0, -1);

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private static final ModelVector DOWN = new ModelVector(0, -1, 0);

    private static final ModelVector PLUS_X = new ModelVector(1, 0, 0);

    private static final ModelVector MINUS_X = new ModelVector(-1, 0, 0);

    private DevFixtureRig() {
    }

    static String install(DevCommandContext ctx, ShipKey ship) {
        if (ctx.fixtures().isInstalled(ship)) {
            throw new DevCommandException(
                    "a fixture is already installed on " + ship + "; run 'fixture reset' first");
        }
        // Issue #130 made thrust placeable, and this rig's own ledger cannot see a thruster
        // somebody bolted on: the allocator finds actuators by capability query with no origin
        // filter, so installing on top of placed ones gives roughly double the thrust the rig
        // sized for and a reactor undersized for the combined load. The tempting reason to do it
        // is precisely that a hand-built hull has no watts yet (see ADR-0046), and that is why
        // this refuses out loud rather than quietly over-thrusting.
        int placed = ctx.registry().byCapability(ship, ThrusterTypes.PROPULSION_ACTUATOR).size();
        if (placed > 0) {
            throw new DevCommandException(
                    "ship " + ship + " already has " + placed + " propulsion actuator(s) — most"
                            + " likely from placed thruster blocks. Installing the rig on top of"
                            + " them would double-count thrust and undersize the reactor. Break"
                            + " the blocks, or fly the hull you built with 'voidcraftdev helm'.");
        }
        // Issue #127 made the rest of the power trunk placeable too, and this rig's own ledger
        // cannot see a power block somebody bolted on any more than it could see a placed
        // thruster: the allocator finds power nodes by capability query with no origin filter, so
        // installing this trunk beside a hand-built one would give the network roughly double the
        // declared generation, storage, and demand the rig sized for. Refuse out loud rather than
        // quietly building a second trunk beside the first.
        int placedPower = ctx.registry().byCapability(ship, PowerTypes.POWER_CONNECTABLE).size();
        if (placedPower > 0) {
            throw new DevCommandException(
                    "ship " + ship + " already has " + placedPower + " power component(s) — most"
                            + " likely from placed power blocks. Installing the rig's own trunk"
                            + " beside them would double-count generation, storage, and demand."
                            + " Break the blocks, or power the hull you built.");
        }
        TickStamp tick = ctx.tick();
        HullFit fit = fitTo(ctx, ship);
        Anchor anchor = fit.anchor();
        // The riser count depends only on the anchor's own derived offsets, not on anything
        // registered yet, so it is known before the trunk is built — and it must be, because the
        // reactor's declared generation is sized against the trunk's *actual* ADR-0017 rating,
        // conduits and all. Sizing against a guess that undercounts the real conduits would be
        // exactly the over-declared-trunk bug this fixture was reworked to stop reintroducing.
        int totalConduitCount = TRUNK_CONDUIT_COUNT + riserConduitCountFor(anchor);
        RigBudget budget = RigBudget.of(
                ctx.reactorTuning(), ctx.shieldPower().tuning(), totalConduitCount);
        DevFixtureRecord.Builder record = DevFixtureRecord.builder();
        try {
            // The trunk, one face-adjacent line along X through the anchor: generator, conduit,
            // storage, conduit, consumer, breaker, conduit. Registration order is layout order so
            // every node is placed next to one that already exists.
            ComponentKey reactor = registerPower(ctx, record, ship, PowerTypes.GENERATOR,
                    anchor.offset(-3, 0, 0), budget.generationWatts(), tick);
            registerPower(ctx, record, ship, PowerTypes.CONDUIT, anchor.offset(-2, 0, 0), 0, tick);
            ComponentKey storage = registerPower(ctx, record, ship, PowerTypes.STORAGE,
                    anchor.offset(-1, 0, 0), budget.storageCapacity(), tick);
            registerPower(ctx, record, ship, PowerTypes.CONDUIT, anchor.offset(0, 0, 0), 0, tick);
            ComponentKey consumer = registerPower(ctx, record, ship, PowerTypes.CONSUMER,
                    anchor.offset(1, 0, 0), CONSUMER_DEMAND_WATTS, tick);
            ComponentKey breaker = registerPower(ctx, record, ship, PowerTypes.BREAKER,
                    anchor.offset(2, 0, 0), 0, tick);
            registerPower(ctx, record, ship, PowerTypes.CONDUIT, anchor.offset(3, 0, 0), 0, tick);
            registerPower(ctx, record, ship, PowerTypes.CONDUIT, anchor.plusXStub(), 0, tick);
            // Four columns outboard of the reactor: see Anchor#hub. Every riser the vertical and
            // lateral banks lay branches from here.
            registerPower(ctx, record, ship, PowerTypes.CONDUIT, anchor.hub(), 0, tick);
            BlockCell hub = anchor.hub();

            // Two mirrored pairs: one pushes the hull forward, the other aft. A pair's members
            // occupy the two columns whose cell centres straddle the pivot in x and the two rows
            // that straddle it in y, so both torque terms an axial thrust can produce — the yaw
            // from the arm across the hull and the pitch from the arm above or below the centre of
            // mass — are equal and opposite across the pair and cancel. A forward intent is
            // answered with forward force rather than a spin. Each of the four is face-adjacent to
            // a trunk node, which is what makes it an attached load rather than isolated demand.
            double thrust = fit.thrustPerThrusterNewtons();
            List<ComponentKey> axialThrusters = List.of(
                    registerThruster(
                            ctx, record, ship, anchor.thruster(false, false), FORWARD, thrust, tick),
                    registerThruster(
                            ctx, record, ship, anchor.thruster(true, false), FORWARD, thrust, tick),
                    registerThruster(
                            ctx, record, ship, anchor.thruster(false, true), AFT, thrust, tick),
                    registerThruster(
                            ctx, record, ship, anchor.thruster(true, true), AFT, thrust, tick));

            // The vertical (Y) bank: an up pair and a down pair, each a far member whose climb off
            // the hub also gives the near member a place to branch from. See
            // #registerVerticalFarMember and #registerVerticalNearMember for the geometry and why
            // it is torque-free the same way the axial bank's is.
            VerticalFarMember upFar =
                    registerVerticalFarMember(ctx, record, ship, anchor, hub, -1, UP, thrust, tick);
            VerticalFarMember downFar =
                    registerVerticalFarMember(ctx, record, ship, anchor, hub, 1, DOWN, thrust, tick);
            List<ComponentKey> verticalThrusters = List.of(
                    upFar.key(),
                    registerVerticalNearMember(
                            ctx, record, ship, anchor, upFar.rowTwoWaypoint(), UP, thrust, tick),
                    downFar.key(),
                    registerVerticalNearMember(
                            ctx, record, ship, anchor, downFar.rowTwoWaypoint(), DOWN, thrust, tick));

            // The lateral (X) bank: a +X-push pair and a -X-push pair. See
            // #registerLateralBank.
            List<ComponentKey> lateralThrusters =
                    registerLateralBank(ctx, record, ship, anchor, thrust, tick);

            List<ComponentKey> thrusters = new ArrayList<>(THRUSTER_COUNT);
            thrusters.addAll(axialThrusters);
            thrusters.addAll(verticalThrusters);
            thrusters.addAll(lateralThrusters);

            // One emitter per region, each directly above a trunk node so it too is attached.
            ShieldRegion[] regions = ShieldRegion.values();
            List<ComponentKey> emitters = new ArrayList<>(regions.length);
            for (int i = 0; i < regions.length; i++) {
                emitters.add(registerEmitter(ctx, record, ship, anchor.emitter(i - 3), tick));
            }
            for (int i = 0; i < regions.length; i++) {
                assignEmitter(ctx, ship, regions[i], emitters.get(i));
            }
            String fittedField = describeShieldField(ctx, ship);

            // Issue #26's ordnance: a launcher mount, the magazine that feeds it, and a
            // point-defense mount — registered clear of the trunk (see the class-level note and
            // ORDNANCE_FIXTURE_COMPONENT_COUNT) so 'inspect component' has real, correctly typed
            // instances of the three new component types to show.
            ComponentKey launcher = registerOrdnance(ctx, record, ship, LauncherTypes.LAUNCHER_MOUNT,
                    anchor.offset(0, 3, 0),
                    new LauncherExtension(LauncherTypes.LAUNCHER_MOUNT, MunitionKind.TORPEDO, LauncherState.initial()),
                    tick);
            ComponentKey magazine = registerOrdnance(ctx, record, ship, LauncherTypes.MAGAZINE,
                    anchor.offset(0, 4, 0),
                    new MagazineExtension(LauncherTypes.MAGAZINE, Optional.of(launcher), MunitionKind.TORPEDO,
                            MagazineState.initial(MagazineTuning.torpedoMagazineDefaults(), MunitionKind.TORPEDO)),
                    tick);
            ComponentKey pointDefense = registerOrdnance(ctx, record, ship, PointDefenseTypes.MOUNT,
                    anchor.offset(0, 5, 0),
                    new PointDefenseExtension(PointDefenseTypes.MOUNT, PointDefenseState.initial()),
                    tick);
            // Issue #36's two emitters, installed for the same reason the ordnance above is: this
            // rig is the only path by which any gameplay component reaches a live server, so a
            // component type that is not here is a component type nobody can ever switch on. They
            // are installed in STANDBY, because an emitter that started radiating the moment a
            // developer installed a fixture would jam every scan on the test server by default.
            ComponentKey jammer = registerOrdnance(ctx, record, ship, EwarTypes.JAMMER_ARRAY,
                    anchor.offset(0, 6, 0),
                    new EwarExtension(EwarTypes.JAMMER_ARRAY, EwarMode.STANDBY),
                    tick);
            ComponentKey decoyLauncher = registerOrdnance(ctx, record, ship, EwarTypes.DECOY_LAUNCHER,
                    anchor.offset(0, 7, 0),
                    new EwarExtension(EwarTypes.DECOY_LAUNCHER, EwarMode.STANDBY),
                    tick);

            ComponentKey tractor = registerOrdnance(ctx, record, ship, TractorTypes.EMITTER,
                    anchor.emitter(3), TractorEmitterExtension.initial(TractorTypes.EMITTER), tick);

            StationDescriptor engineering = ctx.stations().bind(
                    ship, StationRoles.ENGINEERING, anchor.offset(0, 2, 0), ControlSharing.EXCLUSIVE, tick);
            record.station(engineering.id());
            StationDescriptor helm = ctx.stations().bind(
                    ship, StationRoles.HELM, anchor.offset(0, 2, 1), ControlSharing.EXCLUSIVE, tick);
            record.station(helm.id());

            ctx.fixtures().put(ship, record.build());
            return "installed fixture on " + ship + ": anchor=" + anchor.describe()
                    + " reactor=" + reactor + " storage=" + storage
                    + " consumer=" + consumer + " breaker=" + breaker
                    + " thrusters=" + thrusters
                    + " thrust=" + fit.describeThrust()
                    + " emitters=" + emitters.size()
                    + " field=" + fittedField
                    + " power=" + budget.describe()
                    + " launcher=" + launcher + " magazine=" + magazine + " pointDefense=" + pointDefense
                    + " jammer=" + jammer + " decoyLauncher=" + decoyLauncher
                    + " tractor=" + tractor
                    + " stations=[engineering#" + engineering.id().value()
                    + ",helm#" + helm.id().value() + "]";
        } catch (RuntimeException failure) {
            // Best-effort cleanup: unwind whatever the partial installation actually created
            // through the same authoritative removal path 'fixture remove' uses, so a failed
            // install never leaves an orphaned half-fixture the ledger does not know about. This
            // is genuinely best-effort: cleanup itself must never mask the original failure, and
            // anything cleanup could not remove is logged rather than silently dropped, since
            // nothing else will ever know that component existed once this method returns.
            try {
                removeRecord(ctx, ship, record.build());
            } catch (RuntimeException cleanupFailure) {
                LOGGER.error(
                        "fixture install on {} failed and cleanup itself failed; some components may be"
                                + " orphaned outside the fixture ledger",
                        ship, cleanupFailure);
            }
            throw failure instanceof DevCommandException
                    ? failure
                    : new DevCommandException("fixture install failed on " + ship + ": " + failure.getMessage());
        }
    }

    static String remove(DevCommandContext ctx, ShipKey ship) {
        DevFixtureRecord installed = ctx.fixtures().get(ship)
                .orElseThrow(() -> new DevCommandException("no fixture is installed on " + ship));
        int components = installed.components().size();
        int stations = installed.stations().size();
        removeRecord(ctx, ship, installed);
        ctx.fixtures().remove(ship);
        return "removed fixture on " + ship + ": " + components + " components, " + stations + " stations";
    }

    /**
     * Reports the shield field box the fixture's ship ended up with.
     *
     * <p>Issue #109 moved the fitting arithmetic this method used to run itself into {@code
     * ShieldSystem}, which now fits every ship's bank to its own hull automatically as soon as both
     * exist — including this fixture's, well before this dev command runs. This just describes
     * whatever the bank already carries for the install summary, rather than fitting it again.
     */
    private static String describeShieldField(DevCommandContext ctx, ShipKey ship) {
        ShieldResult<ShieldBankSnapshot> bank = ctx.shields().snapshot(ship);
        if (!bank.isAvailable()) {
            return "default(no-bank)";
        }
        ShieldFieldGeometry geometry = bank.orElseThrow().geometry();
        if (geometry.equals(ShieldFieldGeometry.standard())) {
            return "default(unfitted)";
        }
        return "fitted@" + geometry.origin() + "+-" + geometry.halfExtents();
    }

    private static void removeRecord(DevCommandContext ctx, ShipKey ship, DevFixtureRecord installed) {
        TickStamp tick = ctx.tick();
        for (StationId station : installed.stations()) {
            ctx.stations().unbind(station, tick);
        }
        for (ComponentKey key : installed.components()) {
            ComponentResult<ComponentRecord> live = ctx.registry().get(key, ship);
            if (!live.isAvailable()) {
                continue;
            }
            ComponentResult<ComponentRecord> removed = ctx.componentCommands().remove(
                    ComponentCommandOrigin.SERVER,
                    key,
                    ship,
                    live.orElseThrow().revision(),
                    ComponentCause.FIXTURE,
                    tick);
            if (!removed.isAvailable()) {
                // The ledger is about to forget this key regardless (the caller always clears or
                // never wrote its entry), so a refusal here is the last chance to say so: the
                // component stays live in the registry with nothing left tracking it as fixture
                // state.
                LOGGER.error(
                        "could not remove fixture component {} on {} during cleanup: {}; it remains"
                                + " live in the registry outside the fixture ledger",
                        key, ship, removed.fault().orElseThrow().code());
            }
        }
    }

    /**
     * Every conducting conduit the rig's risers add beyond {@link #TRUNK_CONDUIT_COUNT}: the hub
     * and the vertical bank's climbs and walks, plus the lateral bank's four row/layer walks —
     * every one derived from the same anchor offsets {@link #install} registers by, so this can
     * never drift from what actually gets built.
     *
     * <p>Hull-dependent, unlike {@link #TRUNK_CONDUIT_COUNT}: a row or layer correction is one
     * conduit or none depending on whether {@link Anchor#plusXRowOffset} or
     * {@link Anchor#farLayerOffset} happens to be zero for this hull's centre of mass. That is
     * why {@link RigBudget} takes the count as a parameter rather than reading a constant — sizing
     * the reactor against a guess that undercounts the real trunk is exactly the bug ADR-0017
     * sizing exists to prevent.
     *
     * @param anchor the layout the rig is about to build
     * @return conduits beyond {@link #TRUNK_CONDUIT_COUNT}
     */
    private static int riserConduitCountFor(Anchor anchor) {
        int hub = 1;
        int verticalFarPerMember = 3 /* climb */
                + (anchor.farLayerOffset() != 0 ? 1 : 0)
                + anchor.verticalFarLateralSteps();
        int verticalNearPerMember = Anchor.verticalNearLateralSteps();
        int vertical = 2 * verticalFarPerMember + 2 * verticalNearPerMember;

        // Mirrors registerLateralBank exactly: same anchors, same shared low/high layer pair. Each
        // member's z-riser stops one cell short of its target and the thruster takes the final
        // step itself (see registerLateralMember), so each of the four terms below is one fewer
        // conduit than the raw row/layer distance it is named for.
        int layer = anchor.cell().z();
        int lowSideLayer = layer - 2;
        int highSideLayer = anchor.pairedLayer(lowSideLayer);
        int plusXFarLayer = anchor.pairedLayer(highSideLayer);
        int lateral = (Math.abs(lowSideLayer - layer) - 1) // -X near
                + Math.abs(anchor.plusXRowOffset()) + (Math.abs(highSideLayer - layer) - 1) // -X far
                + (Math.abs(highSideLayer - layer) - 1) // +X near
                + Math.abs(anchor.plusXRowOffset()) + (Math.abs(plusXFarLayer - layer) - 1); // -far

        return hub + vertical + lateral;
    }

    /**
     * Test seam: the total conduit count {@link #install} will build the rig's trunk and risers
     * with, for the ship as it stands right now — {@link #TRUNK_CONDUIT_COUNT} plus
     * {@link #riserConduitCountFor}. Package-private so {@code DevFixtureRigTest} and
     * {@code DevFixtureFlightTest} can compute the same expected component count {@code install}
     * will actually produce, on whatever hull the harness under test has built, rather than
     * carrying a second hand-written copy of the arithmetic that could silently drift from it.
     */
    static int totalConduitCountFor(DevCommandContext ctx, ShipKey ship) {
        return TRUNK_CONDUIT_COUNT + riserConduitCountFor(fitTo(ctx, ship).anchor());
    }

    /**
     * Rated thrust for one of the rig's thrusters on a hull of this mass, newtons.
     *
     * <p><b>Why this is derived rather than a constant.</b> It was a constant — 10 kN a thruster,
     * 20 kN in either axial direction, on any hull the rig was installed on. The plate fixture
     * masses about 10⁵ kg, so a full-deflection Forward asked for
     * {@code mass × 20 m/s² ≈ 2.4 MN} and the allocator answered with 20 kN of it: a real,
     * correctly-directed, permanently {@code SATURATED} 0.16 m/s². Issue #11's live run already
     * recorded what that does to a landed hull — "horizontal force into a landed hull produced no
     * measurable Δv (collision friction)" at ten times this acceleration — so the ship sat
     * still, the Helm read 0.0 m/s, and nothing anywhere in the chain reported a fault, because
     * nothing had faulted. Every link was working; the rig was simply too small to fly the ship
     * it was bolted to.
     *
     * <p>So the rig sizes its thrust the way {@link RigBudget} sizes its reactor: from the hull in
     * front of it and the live balance constants, not from a guess. A thruster is rated to carry
     * its share of the most the flight surface can ever ask of this hull — a full-deflection
     * translation stick, {@link AssistGains#STANDARD} — with {@link #THRUST_HEADROOM} to spare.
     * Every axis's pair is {@link #THRUSTERS_PER_DIRECTION} strong, and only one axis's pair ever
     * answers a given direction — a forward stick asks nothing of the vertical or lateral banks —
     * so that is the divisor rather than {@link #THRUSTER_COUNT}.
     *
     * @param hullMassKg the hull's mass
     * @return the rating to register each thruster with
     */
    static double thrustPerThrusterFor(double hullMassKg) {
        return hullMassKg
                * AssistGains.STANDARD.stickLinearMetresPerSecondSquared()
                * THRUST_HEADROOM
                / THRUSTERS_PER_DIRECTION;
    }

    /**
     * How the rig fits the hull: the point its arms are taken about, and what its thrusters are
     * rated to push it with.
     *
     * @param anchor the layout pivot
     * @param thrustPerThrusterNewtons the rating each of the four thrusters is registered with
     * @param sizedToMass whether that rating was derived from the hull's measured mass
     */
    private record HullFit(Anchor anchor, double thrustPerThrusterNewtons, Sizing sizing) {

        /** Where the rating came from, because two of the three are not a rating for this hull. */
        private enum Sizing {
            /** Derived from the hull's measured mass. */
            MASS,
            /** Derived, but so small the floor won — the bank will over-answer its own stick. */
            FLOORED,
            /** No physics view, so no mass to derive from. */
            UNSIZED,
        }

        static HullFit unsized(Anchor anchor) {
            return new HullFit(anchor, UNSIZED_THRUSTER_MAX_THRUST_NEWTONS, Sizing.UNSIZED);
        }

        static HullFit sizedTo(Anchor anchor, double hullMassKg) {
            double sized = thrustPerThrusterFor(hullMassKg);
            // The floor is not a rating, so a rig that lands on it must not be reported as one.
            // It wins for any hull under a tonne, and for any tuning that locks the linear stick
            // at zero — both of which leave the bank over-answering its own full deflection,
            // which is the interior case the layout, not this number, has to survive.
            return sized >= UNSIZED_THRUSTER_MAX_THRUST_NEWTONS
                    ? new HullFit(anchor, sized, Sizing.MASS)
                    : new HullFit(anchor, UNSIZED_THRUSTER_MAX_THRUST_NEWTONS, Sizing.FLOORED);
        }

        String describeThrust() {
            return Math.round(thrustPerThrusterNewtons) + "N/thruster" + switch (sizing) {
                case MASS -> "";
                case FLOORED -> "(floored: this hull's full-deflection ask is below the minimum"
                        + " rating, so the bank carries more thrust than its own stick can command)";
                case UNSIZED -> "(unsized: no physics view, so this is a floor rather than a rating"
                        + " for this hull; 'fixture reset' once the ship has settled)";
            };
        }
    }

    /**
     * The cell the whole rig is laid out around and the thrust it is rated for: both read from the
     * hull's own physics view when it has one.
     *
     * <p>Best effort by design, exactly like the shield field box {@code ShieldSystem} fits
     * automatically (Issue #109). A ship whose extent the block port cannot answer for yet still
     * gets a complete, internally consistent rig at the
     * ship-local origin — the power topology is relative and works either way — and the install
     * summary says which anchor it used, because off-hull thrust geometry is worth knowing about
     * before wondering why a forward intent mostly yaws.
     */
    private static HullFit fitTo(DevCommandContext ctx, ShipKey ship) {
        ShipResult<ShipHandle> handle = ctx.shipDirectory().resolve(ship);
        if (!handle.isAvailable()) {
            return HullFit.unsized(Anchor.about(ORIGIN_PIVOT, "origin(ship-unresolved)"));
        }
        ShipHandle live = handle.orElseThrow();
        // The centre of mass, because that is the point ControlAllocator takes every arm about:
        // `arm = applicationInModel - centreOfMass`. A rig laid out about anything else has a
        // parasitic arm baked into it, and a review measured what that costs — a 2 m arm on the
        // plate fixture turned a 20 kN forward push into 40 kN·m of pitch and spun the hull at
        // 6.5 rad/s while every power assertion still passed.
        //
        // The same view carries the mass, and it is read here for the same reason: a rig whose
        // arms are right but whose thrust is a hundredth of the hull's weight answers a Helm
        // command correctly and still cannot move the ship. See `thrustPerThrusterFor`.
        ShipResult<ShipKinematics> kinematics = ctx.shipState().kinematicsOf(live);
        if (kinematics.isAvailable()) {
            MassProperties mass = kinematics.orElseThrow().mass();
            ModelPoint centreOfMass = mass.centreOfMassInModel();
            return HullFit.sizedTo(
                    Anchor.about(centreOfMass, "com@" + centreOfMass
                            + "(mass=" + Math.round(mass.massKg()) + "kg)"),
                    mass.massKg());
        }
        // No physics view yet. The hull's own centre is the best remaining guess at where its mass
        // is, and it is right for a uniform hull — but it is a guess, so the summary says so rather
        // than letting a developer wonder later why a forward intent pitches. How much the hull
        // masses is not guessable the same way, so the thrust rating falls back to its floor and
        // the summary says that too.
        ShipResult<BlockRegion> extent = ctx.shipBlocks().extentOf(live);
        if (!extent.isAvailable()) {
            return HullFit.unsized(Anchor.about(ORIGIN_PIVOT, "origin(extent-unavailable)"));
        }
        BlockRegion region = extent.orElseThrow();
        // Block cells are unit cubes indexed by their minimum corner, so the hull spans
        // [min, max + 1) on each axis and its centre is half a block past the midpoint of the
        // indices — the same correction ShieldFieldGeometry.fittedTo makes.
        ModelPoint centre = new ModelPoint(
                (region.min().x() + region.max().x() + 1) / 2.0,
                (region.min().y() + region.max().y() + 1) / 2.0,
                (region.min().z() + region.max().z() + 1) / 2.0);
        return HullFit.unsized(Anchor.about(centre, "hull@" + centre
                + "(no-physics-view: arms are about the block"
                + " centre, not the centre of mass; 'fixture reset' once the ship is settled)"));
    }

    private static ComponentKey registerPower(
            DevCommandContext ctx,
            DevFixtureRecord.Builder record,
            ShipKey ship,
            ComponentTypeId typeId,
            BlockCell cell,
            int declaredCapacity,
            TickStamp tick) {
        // The same link rating a freshly placed power block is authored with: a rig node is meant
        // to be indistinguishable from a discovered one everywhere the graph looks at it.
        PowerLinkExtension extension = new PowerLinkExtension(
                typeId, declaredCapacity, PowerDiscoveryRules.DEFAULT_LINK_CAPACITY, true);
        ComponentRecord installed = registerOrThrow(ctx, ship, typeId, cell, Optional.of(extension), tick);
        record.component(installed.key());
        return installed.key();
    }

    private static ComponentKey registerThruster(
            DevCommandContext ctx,
            DevFixtureRecord.Builder record,
            ShipKey ship,
            BlockCell cell,
            ModelVector forward,
            double maxThrustNewtons,
            TickStamp tick) {
        // Registered starved, not powered. The authoritative P5 allocator is the only thing that
        // may claim an actuator has watts, and it writes this field on the first solve after
        // install; seeding 1.0 here would make the rig look flyable for one tick whether or not
        // its trunk actually reached the thruster, which is precisely the illusion this fixture
        // was reworked to stop producing.
        ThrusterExtension extension = new ThrusterExtension(
                ThrusterTypes.MANEUVERING_THRUSTER,
                maxThrustNewtons,
                ActuatorControlState.ENABLED,
                0.0,
                0.0,
                Optional.empty());
        ComponentRecord installed = registerWithForward(
                ctx, ship, ThrusterTypes.MANEUVERING_THRUSTER, cell, forward, Optional.of(extension), tick);
        record.component(installed.key());
        return installed.key();
    }

    /**
     * Lays {@code count} conducting conduits in a straight face-adjacent line, each one step
     * {@code (dx, dy, dz)} from the last, starting from {@code from} — which must already be a
     * registered conducting node — and returns the final cell, itself now a conducting node any
     * further riser or thruster may hang off. A count of zero is a legal no-op that returns
     * {@code from} unchanged, so a caller does not have to special-case an offset that happens to
     * be zero for a particular hull.
     */
    private static BlockCell riser(
            DevCommandContext ctx,
            DevFixtureRecord.Builder record,
            ShipKey ship,
            BlockCell from,
            int dx,
            int dy,
            int dz,
            int count,
            TickStamp tick) {
        BlockCell cursor = from;
        for (int i = 0; i < count; i++) {
            cursor = cursor.offset(dx, dy, dz);
            registerPower(ctx, record, ship, PowerTypes.CONDUIT, cursor, 0, tick);
        }
        return cursor;
    }

    /**
     * Steps a riser by a signed offset on one axis at a time — {@code offset} conduits if
     * {@code offset} is positive, {@code -offset} if negative, none if zero — so a caller does not
     * have to branch on the sign of a row or layer correction that may go either way depending on
     * the hull.
     */
    private static BlockCell signedRiser(
            DevCommandContext ctx,
            DevFixtureRecord.Builder record,
            ShipKey ship,
            BlockCell from,
            int dx,
            int dy,
            int dz,
            int offset,
            TickStamp tick) {
        return riser(ctx, record, ship, from, dx * Integer.signum(offset), dy * Integer.signum(offset),
                dz * Integer.signum(offset), Math.abs(offset), tick);
    }

    /**
     * One member of the vertical (Y) bank's far pair: climbs {@link Anchor#hub} three rows toward
     * {@code ySign}, corrects onto {@link Anchor#farLayerOffset}, then walks
     * {@link Anchor#verticalFarLateralSteps} toward {@link Anchor#plusX} and settles there.
     * Face-adjacent at every step, and every cell is on the hub's own column or the row the walk
     * settles on — both of which {@link Anchor#hub}'s Javadoc establishes as untouched by anything
     * else the rig lays down.
     *
     * @param ySign {@code -1} for the member that answers Up, {@code +1} for Down
     * @return the far member's key, and the row-two cell of its climb — the point the near member
     *     of the same pair branches off, since that row is exactly as untouched as the hub's own
     *     column and needs no riser of its own to reach
     */
    private static VerticalFarMember registerVerticalFarMember(
            DevCommandContext ctx,
            DevFixtureRecord.Builder record,
            ShipKey ship,
            Anchor anchor,
            BlockCell hub,
            int ySign,
            ModelVector push,
            double thrust,
            TickStamp tick) {
        BlockCell rowOne = riser(ctx, record, ship, hub, 0, ySign, 0, 1, tick);
        BlockCell rowTwo = riser(ctx, record, ship, rowOne, 0, ySign, 0, 1, tick);
        BlockCell rowThree = riser(ctx, record, ship, rowTwo, 0, ySign, 0, 1, tick);
        BlockCell layered =
                signedRiser(ctx, record, ship, rowThree, 0, 0, 1, anchor.farLayerOffset(), tick);
        BlockCell lateralEnd =
                riser(ctx, record, ship, layered, 1, 0, 0, anchor.verticalFarLateralSteps(), tick);
        ComponentKey key = registerThruster(
                ctx, record, ship, lateralEnd.offset(1, 0, 0), push, thrust, tick);
        return new VerticalFarMember(key, rowTwo);
    }

    /** See {@link #registerVerticalFarMember}. */
    private record VerticalFarMember(ComponentKey key, BlockCell rowTwoWaypoint) {
    }

    /**
     * The vertical (Y) bank's near member for one direction: walks
     * {@link Anchor#verticalNearLateralSteps} from the far member's own row-two waypoint in to
     * {@link Anchor#minusX} and settles there. Reusing that waypoint rather than climbing
     * independently is why the near member needs no riser of its own past it: the far member's
     * climb already made that row a conducting node, and a conduit may have as many face-adjacent
     * neighbours as the layout gives it.
     */
    private static ComponentKey registerVerticalNearMember(
            DevCommandContext ctx,
            DevFixtureRecord.Builder record,
            ShipKey ship,
            Anchor anchor,
            BlockCell rowTwoWaypoint,
            ModelVector push,
            double thrust,
            TickStamp tick) {
        BlockCell lateralEnd = riser(
                ctx, record, ship, rowTwoWaypoint, 1, 0, 0, Anchor.verticalNearLateralSteps(), tick);
        return registerThruster(ctx, record, ship, lateralEnd.offset(1, 0, 0), push, thrust, tick);
    }

    /**
     * One member of the lateral (X) bank: walks from {@code anchorCell} — an existing conducting
     * node — to {@code targetRow} and {@code targetLayer} by first correcting {@code y} and then
     * {@code z}, one face-adjacent step at a time, and registers the thruster at the far end.
     *
     * <p><b>Why arm length is the whole design constraint here, not just collision-freedom.</b>
     * {@code AllocationSettings.scaledTo} sums every feasible actuator's {@code thrust × ‖arm‖} —
     * the <i>full</i> distance from the centre of mass, on every axis, not only the axes that
     * actuator's own torque depends on — into one shared torque scale the coordinate-descent solve
     * measures every actuator's residual against. A thruster with a short arm on the axes that
     * matter to it but a long one on the axis that does not still poisons that shared scale for
     * every other actuator on the ship, axial and vertical bank included. A first revision of this
     * bank placed members up to twenty metres out along {@code x} — harmless to their own torque,
     * since {@code x} is this bank's own thrust axis — and it was enough to push a boundary hull's
     * partial-stick solve from two sweeps to sixteen without converging, reintroducing exactly the
     * "half-deflection stick left 29.4 kN·m of parasitic pitch" failure mode
     * {@code AllocationSettings}'s own Javadoc already documents for mismatched arms. So every
     * member here anchors on an <i>existing</i> trunk node a couple of cells from the pivot rather
     * than on a dedicated riser run — see {@link #registerLateralBank} for how close, and why.
     *
     * @param anchorCell an existing conducting node the walk starts from
     * @param targetRow the row (y) the thruster settles on
     * @param targetLayer the layer (z) the thruster settles on
     * @param push the unit force this thruster puts on the hull
     */
    private static ComponentKey registerLateralMember(
            DevCommandContext ctx,
            DevFixtureRecord.Builder record,
            ShipKey ship,
            BlockCell anchorCell,
            int targetRow,
            int targetLayer,
            ModelVector push,
            double thrust,
            TickStamp tick) {
        BlockCell rowed =
                signedRiser(ctx, record, ship, anchorCell, 0, 1, 0, targetRow - anchorCell.y(), tick);
        // The riser's own last step registers a conduit on the cell it lands on, so walking all
        // the way to targetLayer and then registering the thruster there would put a conduit and
        // a thruster on the same cell — silently, since neither ComponentRegistry nor the power or
        // propulsion systems reject a shared cell, which is exactly why an earlier revision of this
        // method did that on every single lateral member without any test failing. One step short,
        // then the explicit final step onto targetLayer for the thruster alone, is the same pattern
        // registerVerticalFarMember and registerVerticalNearMember already use.
        int zStep = Integer.signum(targetLayer - rowed.z());
        BlockCell layered =
                signedRiser(ctx, record, ship, rowed, 0, 0, 1, (targetLayer - zStep) - rowed.z(), tick);
        return registerThruster(ctx, record, ship, layered.offset(0, 0, zStep), push, thrust, tick);
    }

    /**
     * The lateral (X) bank: a +X-push pair and a -X-push pair, each a near member at the
     * trunk's own row ({@code cell.y()}) and a far member at {@link Anchor#plusXRowOffset}
     * away from it — the same row split the axial and vertical banks use to cancel roll. Each pair
     * shares one anchor three columns out — the reactor ({@code offset(-3, 0, 0)}) for +X,
     * the trunk's far conduit ({@code offset(3, 0, 0)}) for -X — with its two members walking to
     * opposite z sides of it, so the pairs are true mirror images of each other: same distance
     * from the pivot, same structure, same arm length.
     *
     * <p><b>Three columns out, not one or two, and this is a correctness constraint rather than a
     * conditioning preference.</b> {@code x} is this bank's own thrust axis, so a member's own
     * {@code x} arm does not enter its own torque — but it is still full-length in
     * {@code AllocationSettings.scaledTo}'s shared scale (see {@link #registerLateralMember}), so a
     * closer anchor was tried for exactly the reason a shorter arm elsewhere in this file always
     * is: it measurably shrinks the boundary hull's off-clamp residual (877 N·m at three columns
     * out, 429 N·m at two, 205 N·m at one, almost exactly linear in distance). Both closer anchors
     * are wrong, the same way: {@link Anchor#minusX} is {@code cell.x() - 1} unconditionally and
     * {@link Anchor#plusX} is {@code cell.x()}, {@code + 1}, or {@code + 2} depending only on
     * the hull — see {@link Anchor#about} — and a lateral member's own walk never moves in
     * {@code x}, so anchoring on any column those two ranges cover puts every riser and the thruster
     * of the pair anchored there on top of an axial-bank member that already lives on that column,
     * on whichever hulls make the two ranges meet. One column out is storage
     * ({@code offset(-1, 0, 0)}) and the consumer ({@code offset(1, 0, 0)}) — storage's column
     * {@code cell.x() - 1} is {@code minusX} on every hull, not just some, so the +X pair
     * collided with the axial bank's -X members unconditionally. Two out is the next conduit
     * either way ({@code offset(±2, 0, 0)}) — {@code cell.x() + 2} is one of {@code plusX}'s
     * three possible values, so the -X pair collided with the axial bank's +X members
     * whenever a hull picked that one. Neither reached a test as a failure at either distance:
     * {@code ComponentRegistry} does not reject two components sharing a cell, each thruster's own
     * torque is still computed correctly from its own cell regardless of what else is on it, and a
     * co-located conduit still counts as attached. What actually caught both — after
     * {@link #registerLateralMember}'s own defect below was fixed first, since it was already
     * putting a conduit and a thruster on the same cell at every distance and would have masked
     * this one — was an exhaustive collision check across a sixteen-cubed fractional grid plus over
     * twenty thousand random pivots and masses spanning a much wider range than any hull this rig's
     * own tests use: the kind of sweep this file's geometry claims have always been validated
     * against, but checking every lateral member's own cells against every axial thruster's
     * specifically had not been. Anchoring on the reactor and the trunk's far conduit
     * ({@code offset(±3, 0, 0)}) clears both {@code minusX} and every value {@code plusX} can
     * take, by the same three-columns-out reasoning {@link Anchor#hub} already relies on for the
     * vertical bank — see that method's Javadoc — and is the closest column verified collision-free
     * by that same check, zero failures across the full sweep. The boundary hull's off-clamp
     * residual is real at three columns out and not eliminated by shortening this arm further; see
     * {@code DevFixtureFlightTest}'s two off-clamp tests for what remains and why.
     *
     * <p><b>Both pairs draw their z layers from one shared straddle, not two independent ones.</b>
     * {@code lowSideLayer} and {@code highSideLayer} are computed once, as a single
     * {@link Anchor#pairedLayer} pair, and every one of the four members sits on one of those two
     * values — -X takes low-then-high, +X high-then-low. A revision that instead gave
     * each pair its own independent offset ({@code layer - 2} for -X, {@code layer + 2} for
     * +X) still cancelled each pair's own torque exactly — {@code pairedLayer} straddles
     * whatever layer it is handed — but a fixed cell offset from {@code layer} (an integer) is not
     * the same distance from the pivot (a continuous point) on both sides unless the pivot happens
     * to sit exactly at the trunk's own half-cell centre. On a hull where it does not — the
     * boundary hull's centre of mass lands exactly on a cell boundary — {@code layer + 2} measured
     * out to a 2.5 m arm while {@code layer - 2} measured out to only 1.5 m, and the pair with the
     * longer arm needed a visibly larger throttle spread to cancel its own (correspondingly
     * larger) torque. Coordinate descent solved that slower: the short-armed pair reached its
     * {@code ACHIEVED} optimum in two sweeps every time, the long-armed one still showed
     * {@code SATURATED} with real residual torque (measured 316-555 N·m depending on which side
     * carried the longer arm — reproduced under every combination of which anchor, which push
     * direction, and which side of the straddle the longer arm landed on, which is what rules out
     * anchor choice, registration order, or push direction as the cause) after the full sweep cap.
     * Deriving the second layer from the first with {@code pairedLayer} instead of picking it
     * independently makes the two near members — and so the two pairs — exactly equidistant from
     * the pivot by construction, on every hull, not only ones where the pivot happens to land on a
     * half-cell.
     *
     * <p>No riser here is more than a couple of cells from the pivot; see
     * {@link #registerLateralMember}.
     *
     * @return the four thruster keys, in {@code {plusXNear, plusXFar, minusXNear, minusXFar}}
     *     order
     */
    private static List<ComponentKey> registerLateralBank(
            DevCommandContext ctx,
            DevFixtureRecord.Builder record,
            ShipKey ship,
            Anchor anchor,
            double thrust,
            TickStamp tick) {
        int row = anchor.cell().y();
        int layer = anchor.cell().z();

        int lowSideLayer = layer - 2;
        int highSideLayer = anchor.pairedLayer(lowSideLayer);

        ComponentKey minusXNear = registerLateralMember(ctx, record, ship,
                anchor.offset(3, 0, 0), row, lowSideLayer, MINUS_X, thrust, tick);
        ComponentKey minusXFar = registerLateralMember(ctx, record, ship,
                anchor.offset(3, 0, 0), row + anchor.plusXRowOffset(), highSideLayer,
                MINUS_X, thrust, tick);

        ComponentKey plusXNear = registerLateralMember(ctx, record, ship,
                anchor.offset(-3, 0, 0), row, highSideLayer, PLUS_X, thrust, tick);
        ComponentKey plusXFar = registerLateralMember(ctx, record, ship,
                anchor.offset(-3, 0, 0), row + anchor.plusXRowOffset(),
                anchor.pairedLayer(highSideLayer), PLUS_X, thrust, tick);

        return List.of(plusXNear, plusXFar, minusXNear, minusXFar);
    }

    private static ComponentKey registerEmitter(
            DevCommandContext ctx,
            DevFixtureRecord.Builder record,
            ShipKey ship,
            BlockCell cell,
            TickStamp tick) {
        ComponentRecord installed =
                registerOrThrow(ctx, ship, ShieldEmitterTypes.EMITTER, cell, Optional.empty(), tick);
        record.component(installed.key());
        return installed.key();
    }

    /**
     * Registers one Issue #26 ordnance component ({@code LauncherTypes.LAUNCHER_MOUNT},
     * {@code LauncherTypes.MAGAZINE}, or {@code PointDefenseTypes.MOUNT}) at {@code cell} with its
     * already-built extension, and records it for {@code fixture remove}. Mirrors
     * {@link #registerEmitter} exactly; kept as its own method (rather than reusing that one)
     * because a launcher/magazine/point-defense extension is supplied by the caller instead of
     * being built here, unlike an emitter's.
     */
    private static ComponentKey registerOrdnance(
            DevCommandContext ctx,
            DevFixtureRecord.Builder record,
            ShipKey ship,
            ComponentTypeId typeId,
            BlockCell cell,
            ComponentExtension extension,
            TickStamp tick) {
        ComponentRecord installed = registerOrThrow(ctx, ship, typeId, cell, Optional.of(extension), tick);
        record.component(installed.key());
        return installed.key();
    }

    private static void assignEmitter(DevCommandContext ctx, ShipKey ship, ShieldRegion region, ComponentKey emitter) {
        ShieldResult<ShieldBankSnapshot> current = ctx.shields().snapshot(ship);
        if (!current.isAvailable()) {
            throw new DevCommandException(
                    "no shield bank installed for " + ship + " yet (ship must be ACTIVE): "
                            + current.fault().orElseThrow().code());
        }
        ShieldResult<ShieldBankSnapshot> updated = ctx.shieldCommands().setEmitters(
                ShieldCommandOrigin.SERVER, ship, current.orElseThrow().revision(), region, List.of(emitter));
        if (!updated.isAvailable()) {
            throw new DevCommandException(
                    "could not associate emitter with " + region + " on " + ship + ": "
                            + updated.fault().orElseThrow().code());
        }
    }

    private static ComponentRecord registerOrThrow(
            DevCommandContext ctx,
            ShipKey ship,
            ComponentTypeId typeId,
            BlockCell cell,
            Optional<ComponentExtension> extension,
            TickStamp tick) {
        return registerWithForward(ctx, ship, typeId, cell, new ModelVector(0, 0, 1), extension, tick);
    }

    /**
     * The cell the rig is laid out around, the two columns its mirrored thruster pairs occupy,
     * and how all three were chosen.
     *
     * @param cell the trunk's centre cell; the trunk and the -X thrusters occupy its row
     * @param minusX the x column left of the pivot
     * @param plusX the x column right of it, at the mirrored distance
     * @param plusXRowOffset how far the +X thrusters sit from the trunk row so that a
     *     pair's y arms cancel; {@code -1}, {@code 0}, or {@code +1}
     * @param farLayerOffset how far a far bank member sits from the trunk's own z layer so that a
     *     pair's z arms cancel; {@code -1}, {@code 0}, or {@code +1} — the same role
     *     {@code plusXRowOffset} plays in y, computed the same way, and shared by the vertical
     *     and lateral banks the way {@code plusXRowOffset} is shared by the axial and lateral
     *     ones. See {@link #thruster} for why the axial (Z) bank does not need it.
     * @param pivot the point every arm in the rig is taken about, kept so a bank whose members
     *     are not at the trunk's own layer can still pair a z-offset exactly — see
     *     {@link #pairedLayer}.
     * @param description what the install summary reports
     */
    private record Anchor(
            BlockCell cell,
            int minusX,
            int plusX,
            int plusXRowOffset,
            int farLayerOffset,
            ModelPoint pivot,
            String description) {

        /**
         * Lays the rig out about one point — the ship's centre of mass when it has one.
         *
         * <p>A component's force acts at its cell's <i>centre</i>, {@code cell + 0.5}, so the cell
         * whose centre is nearest a coordinate is {@code round(v - 0.5)}: that is what puts the
         * thruster row in the pivot's own plane and takes the pitch arm to zero. The two columns
         * are chosen so their centres straddle the pivot — {@code low + high + 1 == 2 * x} —
         * which cancels the pair's yaw torque exactly whenever {@code 2 * x} is an integer, as it
         * is for any uniform hull, and leaves at most a quarter-cell arm when it is not.
         *
         * <p>{@code low} is always one column left of the trunk's centre and {@code high} at
         * most two right of it, so both always land on a trunk node and stay face-adjacent to it.
         *
         * @param pivot the point arms are taken about
         * @param description what the install summary reports
         * @return the anchor
         */
        static Anchor about(ModelPoint pivot, String description) {
            BlockCell cell = new BlockCell(
                    (int) Math.floor(pivot.x()),
                    nearestCentre(pivot.y()),
                    nearestCentre(pivot.z()));
            int low = straddleBelow(pivot.x());
            int high = straddleAbove(pivot.x(), low);
            // The same straddle in y, and it is not optional. A pair sharing one row cancels its
            // yaw but keeps whatever pitch arm that row has, and a uniform hull with an even number
            // of block layers puts its centre of mass exactly on a cell boundary — half a metre from
            // any row's centre. A verifier measured that residual as 10 kN·m and 3.27 rad/s of
            // accumulated spin. When the two rows differ the +X members move to the row that
            // makes the pair's arms equal and opposite.
            int plusXRow = straddleAbove(pivot.y(), cell.y());
            // The same straddle again, in z. Nothing in the axial (Z) bank needs it — a z arm
            // produces no torque against a z force, which is the whole reason that bank's two
            // members differ only in z — but the vertical (Y) and lateral (X) banks each thrust
            // along one of the other two axes, and a z arm very much matters to both of them.
            int farLayer = straddleAbove(pivot.z(), cell.z());
            return new Anchor(
                    cell, low, high, plusXRow - cell.y(), farLayer - cell.z(), pivot,
                    description);
        }

        /**
         * The z layer that exactly cancels a member sitting at {@code layer}, the same way
         * {@link #farLayerOffset} cancels a member at the trunk's own layer — {@code straddleAbove}
         * applied to {@link #pivot}'s z coordinate instead of {@link #cell}'s, because a lateral
         * bank member's own layer is not the trunk's.
         */
        int pairedLayer(int layer) {
            return straddleAbove(pivot.z(), layer);
        }

        /** The cell whose centre is nearest {@code coordinate}. */
        private static int nearestCentre(double coordinate) {
            return (int) Math.round(coordinate - 0.5);
        }

        /** The lower of the two cells whose centres straddle {@code coordinate}. */
        private static int straddleBelow(double coordinate) {
            return (int) Math.floor(coordinate - 1.0);
        }

        /**
         * The cell that puts {@code lower} and itself symmetrically about {@code coordinate}:
         * {@code lower + upper + 1 == 2 * coordinate}, rounded to the nearest cell. Exact whenever
         * {@code 2 * coordinate} is an integer, which is every uniform hull of either parity.
         */
        private static int straddleAbove(double coordinate, int lower) {
            return (int) Math.round(2.0 * coordinate - 1.0 - lower);
        }

        BlockCell offset(int dx, int dy, int dz) {
            return cell.offset(dx, dy, dz);
        }

        /**
         * Where one thruster goes.
         *
         * <p>One shape for every hull: a member sits in its own column, one cell along z from the
         * trunk node it hangs off, and forward and aft differ <i>only</i> in z. That is the whole
         * point. A z arm produces no torque against a z force, so the two pairs have <b>identical</b>
         * x and y arms — which makes their columns mirror images and the least-squares optimum the
         * symmetric one for any demand, not just a demand that happens to pin both thrusters at the
         * allocator's clamp.
         *
         * <p>An earlier revision shifted the aft pair one column outward on both sides when the
         * layout needed two rows. That kept {@code low + high} unchanged, so each pair still
         * cancelled its own torque at equal throttles — but it gave the aft pair a ±1.5 m yaw lever
         * against the forward pair's ±0.5 m, and those columns are ill-conditioned enough that
         * {@code AllocationSettings.STANDARD_MAX_SWEEPS} does not converge them. Measured on the
         * boundary hull: a half-deflection stick left 29.4 kN·m of parasitic pitch and an
         * {@code INFEASIBLE} outcome the force did not deserve, and breaking a single block off the
         * hull after install was enough to do it at full deflection too. Same-column members leave
         * 0.0006 N·m.
         *
         * @param plusXSide true for the +X member of the pair
         * @param aft true for the pair that pushes the hull backwards
         * @return the cell
         */
        BlockCell thruster(boolean plusXSide, boolean aft) {
            return plusXSide
                    ? new BlockCell(
                            plusX, cell.y() + plusXRowOffset, cell.z() + (aft ? 1 : -1))
                    : new BlockCell(minusX, cell.y(), cell.z() + (aft ? 1 : -1));
        }

        /**
         * The trunk node the +X members hang off, or a plain extension when they do not
         * need one.
         *
         * <p>On a two-row layout the +X pair sits one row off the trunk, so nothing on the
         * trunk is face-adjacent to it and both members would be isolated demand. This is the node
         * that attaches them. On a one-row layout the same cell is already a trunk node, so the
         * conduit goes on the end of the trunk instead — which keeps
         * {@link #TRUNK_CONDUIT_COUNT} true for every hull, and therefore keeps the ADR-0017
         * rating the rig sizes itself against the trunk it actually built.
         */
        BlockCell plusXStub() {
            return plusXRowOffset == 0
                    ? cell.offset(4, 0, 0)
                    : new BlockCell(plusX, cell.y() + plusXRowOffset, cell.z());
        }

        /**
         * Where the vertical (Y) and lateral (X) banks branch off the trunk: four cells outboard
         * of the reactor along x, so every riser those banks lay is on a column the axial (Z) bank,
         * the trunk, and the six emitters never touch — {@code minusX} is the trunk's own nearest
         * column and the emitters span from three outboard of the trunk to two inboard of it, so
         * four clears both with a cell to spare — and every riser can be laid by single-axis,
         * face-adjacent steps with no case analysis over where {@code plusX} or either row/
         * layer offset happens to land.
         */
        BlockCell hub() {
            return cell.offset(-4, 0, 0);
        }

        /**
         * How many face-adjacent {@code +x} steps a vertical bank's far member takes along its own
         * row, from {@link #hub} to one short of {@link #plusX} — the same distance the axial
         * bank's +X member sits from {@code minusX}, just measured from four columns further
         * out.
         */
        int verticalFarLateralSteps() {
            return plusX - hub().x() - 1;
        }

        /**
         * How many face-adjacent {@code +x} steps a vertical bank's near member takes from the
         * row it shares with the far member's climb back in to {@link #minusX}. Fixed at two:
         * {@code minusX} is always exactly three columns inboard of {@link #hub}, and the far
         * member's climb passes through the column one short of that.
         */
        static int verticalNearLateralSteps() {
            return 2;
        }

        /**
         * The row the shield emitters occupy: above the trunk, unless the +X thrusters are
         * already there, in which case below it. Emitters must sit directly above or below a trunk
         * node to be fed by it, and no two rig components may share a cell.
         */
        BlockCell emitter(int column) {
            int row = cell.y() + (plusXRowOffset > 0 ? -1 : 1);
            return new BlockCell(cell.x() + column, row, cell.z());
        }

        String describe() {
            return description;
        }
    }

    /**
     * The rig's declared watts, derived from the live balance constants rather than guessed.
     *
     * <p>Declared generation is {@code min(fraction of the trunk rating, what the reactor class can
     * cool)} — solved as a fixed point, since capping the declaration can select a smaller reactor
     * class. Two inequalities over it hold, and the rig is only a working fixture while both do.
     *
     * <ol>
     *   <li>{@code generation <= trunkRating}: the trunk carries everything the reactor can put
     *       through it — including the first tick, when an empty battery takes every spare watt at
     *       once — without integrating ADR-0017 overload stress, so the breaker stays armed and
     *       closed instead of tripping and splitting the network. This one holds by construction,
     *       because declared generation is derived as {@link #GENERATION_OF_RATING_PERMILLE} of the
     *       rating; {@code DevFixtureFlightTest} pins that constant at or below 1000, which is what
     *       makes a runtime check unnecessary rather than merely unreachable.
     *   <li>{@code steadyLoad <= generation}: the rig's propulsion and hotel load is never shed, so
     *       a thruster's served fraction is 1.0 and stays there. Shield recharge is deliberately
     *       <i>not</i> in this one: emitters are NORMAL and actuators are HIGH, so recharge is the
     *       band that is supposed to wait, and it charges off whatever the thrusters leave.
     * </ol>
     *
     * <p>Capping generation by the cooling rate is what the second inequality buys beyond "nothing
     * is shed": utilized watts can never exceed declared generation, so if generation is inside the
     * profile's removal rate, no burst — battery charge, shield recharge, or both at once — can push
     * the heat stock up at all. A review measured the uncapped version holding a WARNING alarm for
     * twenty-nine ticks after every install, and a sibling rig one watt over the line reaching its
     * auto-scram at tick 471.
     *
     * <p>A rebalance that breaks the second is a named refusal on the command rather than a rig
     * that quietly stops flying.
     *
     * @param trunkRatingWatts ADR-0017 carrying rating of this rig's conduits and breaker
     * @param generationWatts the reactor's declared output
     * @param storageCapacity the battery's declared capacity, in watt-ticks
     * @param steadyLoadWatts what the rig draws once its shields are charged
     * @param peakLoadWatts what it draws in a tick where they are not
     */
    private record RigBudget(
            int trunkRatingWatts,
            int generationWatts,
            int storageCapacity,
            int steadyLoadWatts,
            int peakLoadWatts) {

        static RigBudget of(ReactorTuning reactorTuning, ShieldTuning shieldTuning, int totalConduitCount) {
            int rating = OverloadMath.networkRating(
                    totalConduitCount, TRUNK_BREAKER_COUNT, reactorTuning);
            // Never above the trunk's rating, because GENERATION_OF_RATING_PERMILLE is at or below
            // 1000 and a test pins it there. That is inequality (1), held by construction rather
            // than by a runtime check nothing could ever trip.
            int wiringBudget = Math.toIntExact(
                    (long) rating * GENERATION_OF_RATING_PERMILLE / 1000L);
            int generation = coolableGeneration(reactorTuning, wiringBudget);
            int coolable = coolableWatts(reactorTuning.profileFor(generation));
            int steady = CONSUMER_DEMAND_WATTS
                    + THRUSTER_COUNT * PowerAllocationSystem.DEFAULT_ACTUATOR_DEMAND_WATTS;
            // What Issue #21 can reserve on this rig's emitters in one tick. Shield recharge is
            // NORMAL and propulsion is HIGH, so this is the part of the rig that is *meant* to be
            // shed when the two do not both fit — it charges off whatever the thrusters leave.
            int peak = steady
                    + ShieldRegion.values().length * shieldTuning.perEmitterRechargeWatts();
            if (steady > generation) {
                // One refusal, naming which of the two limits bound the reactor, because the fix
                // differs: too little wiring is a wider trunk, too little cooling is a reactor
                // class that can carry the load without climbing to an auto-scram.
                String bound = coolable < wiringBudget
                        ? "its reactor class removes only " + coolable + " W of its own heat, so it"
                                + " would auto-scram itself at anything more"
                        : "a trunk of " + totalConduitCount + " conduits and "
                                + TRUNK_BREAKER_COUNT + " breakers rates only " + rating + " W";
                throw new DevCommandException(
                        "the fixture rig cannot be installed against this balance configuration: its"
                                + " propulsion and hotel load of " + steady + " W does not fit inside"
                                + " the " + generation + " W its reactor may declare, because "
                                + bound + ".");
            }
            return new RigBudget(
                    rating, generation, generation * STORAGE_TICKS_OF_GENERATION, steady, peak);
        }

        /**
         * The most a reactor may declare and still cool itself.
         *
         * <p>Solved rather than computed once, because {@code ReactorTuning.profileFor} selects the
         * reactor class from the <i>declared</i> capacity, and capping the declaration can drop it
         * into a smaller class with a smaller cooling rate. A verifier built a tuning where taking
         * the first answer installed a rig whose reactor then auto-scrammed before tick 50 — the
         * cap had been computed against the warp-core profile the rig no longer qualified for. The
         * iteration is monotonically decreasing and bounded by the class count, so it settles; a
         * tuning whose classes disagree without settling is refused rather than installed.
         *
         * @param tuning the balance constants
         * @param wiringBudget the most the trunk may carry
         * @return the declared generation to install with
         */
        private static int coolableGeneration(ReactorTuning tuning, int wiringBudget) {
            int generation = wiringBudget;
            for (int attempt = 0; attempt < SIZING_ATTEMPTS; attempt++) {
                int coolable = coolableWatts(tuning.profileFor(generation));
                int next = Math.min(wiringBudget, coolable);
                if (next == generation) {
                    return generation;
                }
                generation = next;
            }
            throw new DevCommandException(
                    "the fixture rig cannot be installed against this balance configuration: its"
                            + " reactor classes disagree about how much output each other can cool,"
                            + " so no declared capacity settles inside its own class's cooling rate."
                            + " Give the classes consistent cooling, or size the rig by hand.");
        }

        /**
         * The utilized watts a reactor of this class can run indefinitely: the load whose heat its
         * cooling exactly removes, after the idle heat every running reactor makes.
         */
        private static int coolableWatts(ReactorProfile profile) {
            if (profile.heatPerHundredWatts() == 0) {
                return Integer.MAX_VALUE;
            }
            int removable = profile.coolingRemovalPerTick() - profile.idleHeatPerTick();
            return Math.max(0, removable) * 100 / profile.heatPerHundredWatts();
        }

        String describe() {
            return "generation=" + generationWatts + "W steadyLoad=" + steadyLoadWatts
                    + "W peakLoad=" + peakLoadWatts + "W trunkRating=" + trunkRatingWatts + "W";
        }
    }

    private static ComponentRecord registerWithForward(
            DevCommandContext ctx,
            ShipKey ship,
            ComponentTypeId typeId,
            BlockCell cell,
            ModelVector forward,
            Optional<ComponentExtension> extension,
            TickStamp tick) {
        ComponentResult<ComponentRecord> result = ctx.componentCommands().register(
                ComponentCommandOrigin.SERVER,
                ship,
                typeId,
                new ComponentPlacement(cell, forward),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                extension,
                ComponentCause.FIXTURE,
                tick);
        if (!result.isAvailable()) {
            throw new DevCommandException(
                    "could not register " + typeId + " at " + cell + " on " + ship + ": "
                            + result.fault().orElseThrow().code());
        }
        return result.orElseThrow();
    }
}
