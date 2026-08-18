package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.bootstrap.devcommand.DevFixtureRegistry.DevFixtureRecord;
import dev.voidcraft.domain.component.ComponentCommandOrigin;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldCommandOrigin;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.power.OverloadMath;
import dev.voidcraft.model.power.ReactorProfile;
import dev.voidcraft.model.power.ReactorTuning;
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
 * same way a real ship gradually acquires reactors, storage, thrusters, shield emitters, and
 * bridge stations as it is built.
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
 */
final class DevFixtureRig {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-dev-commands");

    /**
     * Conducting conduits in the rig's trunk; with the breaker they set its ADR-0017 rating.
     *
     * <p>Four, and the fourth earns its place rather than padding the rating. On a hull whose
     * centre of mass sits on a cell boundary the thruster pairs need two rows, and the starboard
     * members then sit off the trunk's own row — so they need a node under them to be an attached
     * load rather than isolated demand. On a hull that needs only one row that node would land on
     * the trunk itself, so it becomes a plain trunk extension instead and the count stays the same
     * whatever hull the rig meets. See {@link Anchor#starboardStub}.
     */
    static final int TRUNK_CONDUIT_COUNT = 4;

    /** Breakers in the rig's trunk. One, so {@code power breaker} has something real to open. */
    static final int TRUNK_BREAKER_COUNT = 1;

    /** Maneuvering thrusters, as two mirrored pairs: one pushes +Z, one pushes -Z. */
    static final int THRUSTER_COUNT = 4;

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

    /** How far outside the hull the fitted shield field sits, metres. */
    static final double FIELD_STANDOFF_METRES = 1.5;

    /** Smallest half-extent a fitted field may have, so a one-block hull still has a real face. */
    static final double MIN_FIELD_HALF_EXTENT_METRES = 2.0;

    /** Ship-local point the whole rig is laid out around when nothing about the hull is readable. */
    static final ModelPoint ORIGIN_PIVOT = new ModelPoint(0.5, 0.5, 0.5);

    /**
     * The force a thruster puts on the ship, not where its nozzle points — see
     * {@code ActuatorDescriptor}. {@link #FORWARD} pushes the hull toward +Z.
     */
    private static final ModelVector FORWARD = new ModelVector(0, 0, 1);

    private static final ModelVector AFT = new ModelVector(0, 0, -1);

    private DevFixtureRig() {
    }

    static String install(DevCommandContext ctx, ShipKey ship) {
        if (ctx.fixtures().isInstalled(ship)) {
            throw new DevCommandException(
                    "a fixture is already installed on " + ship + "; run 'fixture reset' first");
        }
        TickStamp tick = ctx.tick();
        HullFit fit = fitTo(ctx, ship);
        Anchor anchor = fit.anchor();
        RigBudget budget = RigBudget.of(ctx.reactorTuning(), ctx.shieldPower().tuning());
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
            registerPower(ctx, record, ship, PowerTypes.CONDUIT, anchor.starboardStub(), 0, tick);

            // Two mirrored pairs: one pushes the hull forward, the other aft. A pair's members
            // occupy the two columns whose cell centres straddle the pivot in x and the two rows
            // that straddle it in y, so both torque terms an axial thrust can produce — the yaw
            // from the arm across the hull and the pitch from the arm above or below the centre of
            // mass — are equal and opposite across the pair and cancel. A forward intent is
            // answered with forward force rather than a spin. Each of the four is face-adjacent to
            // a trunk node, which is what makes it an attached load rather than isolated demand.
            double thrust = fit.thrustPerThrusterNewtons();
            List<ComponentKey> thrusters = List.of(
                    registerThruster(
                            ctx, record, ship, anchor.thruster(false, false), FORWARD, thrust, tick),
                    registerThruster(
                            ctx, record, ship, anchor.thruster(true, false), FORWARD, thrust, tick),
                    registerThruster(
                            ctx, record, ship, anchor.thruster(false, true), AFT, thrust, tick),
                    registerThruster(
                            ctx, record, ship, anchor.thruster(true, true), AFT, thrust, tick));

            // One emitter per region, each directly above a trunk node so it too is attached.
            ShieldRegion[] regions = ShieldRegion.values();
            List<ComponentKey> emitters = new ArrayList<>(regions.length);
            for (int i = 0; i < regions.length; i++) {
                emitters.add(registerEmitter(ctx, record, ship, anchor.emitter(i - 3), tick));
            }
            for (int i = 0; i < regions.length; i++) {
                assignEmitter(ctx, ship, regions[i], emitters.get(i));
            }
            String fittedField = fitShieldField(ctx, ship);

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
     * Fits the ship's shield field box to the hull the fixture was installed on.
     *
     * <p>Without this a fixture inherits {@code ShieldFieldGeometry.standard()}, whose box is a
     * 32x16x32 m volume about model coordinate {@code (0, 0, 0)} — and Valkyrien Skies places a
     * ship's model (shipyard) coordinates far from that origin, so a hit on a real hull classifies
     * against a box the ship is nowhere near. Refitting through the existing
     * {@code ShieldCommands.setGeometry} entry point with {@code SERVER} origin is configuration,
     * not a new mechanism: the classifier, the tie order, and every policy stay exactly as ADR-0013
     * defined them, and a hit now lands on the hull a developer can see.
     *
     * <p>Best effort by design. A ship whose extent the block port cannot answer for yet keeps the
     * default box and says so in the install summary, rather than failing an install over a
     * presentation nicety.
     */
    private static String fitShieldField(DevCommandContext ctx, ShipKey ship) {
        ShipResult<ShipHandle> handle = ctx.shipDirectory().resolve(ship);
        if (!handle.isAvailable()) {
            return "default(ship-unresolved)";
        }
        ShipResult<BlockRegion> extent = ctx.shipBlocks().extentOf(handle.orElseThrow());
        if (!extent.isAvailable()) {
            return "default(extent-unavailable)";
        }
        BlockRegion region = extent.orElseThrow();
        // Block cells are unit cubes indexed by their minimum corner, so the hull spans
        // [min, max + 1) on each axis and its centre is half a block past the midpoint of the
        // indices. Getting that wrong would offset every ripple by half a metre on every axis.
        ModelPoint centre = new ModelPoint(
                (region.min().x() + region.max().x() + 1) / 2.0,
                (region.min().y() + region.max().y() + 1) / 2.0,
                (region.min().z() + region.max().z() + 1) / 2.0);
        ModelVector halfExtents = new ModelVector(
                Math.max(MIN_FIELD_HALF_EXTENT_METRES,
                        (region.max().x() - region.min().x() + 1) / 2.0 + FIELD_STANDOFF_METRES),
                Math.max(MIN_FIELD_HALF_EXTENT_METRES,
                        (region.max().y() - region.min().y() + 1) / 2.0 + FIELD_STANDOFF_METRES),
                Math.max(MIN_FIELD_HALF_EXTENT_METRES,
                        (region.max().z() - region.min().z() + 1) / 2.0 + FIELD_STANDOFF_METRES));
        ShieldFieldGeometry standard = ShieldFieldGeometry.standard();
        ShieldResult<ShieldBankSnapshot> bank = ctx.shields().snapshot(ship);
        if (!bank.isAvailable()) {
            return "default(no-bank)";
        }
        ShieldResult<ShieldBankSnapshot> updated = ctx.shieldCommands().setGeometry(
                ShieldCommandOrigin.SERVER,
                ship,
                bank.orElseThrow().revision(),
                new ShieldFieldGeometry(
                        centre,
                        halfExtents,
                        standard.surfaceEpsilonMetres(),
                        standard.maxNormalizedDistance(),
                        standard.interiorPolicy(),
                        standard.outsidePolicy(),
                        standard.tieOrder()));
        if (!updated.isAvailable()) {
            return "default(" + updated.fault().orElseThrow().code() + ")";
        }
        return "fitted@" + centre + "+-" + halfExtents;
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
     * The two axial banks are {@code THRUSTER_COUNT / 2} strong, and only one bank answers any
     * one direction, so that is the divisor.
     *
     * @param hullMassKg the hull's mass
     * @return the rating to register each thruster with
     */
    static double thrustPerThrusterFor(double hullMassKg) {
        double perDirection = THRUSTER_COUNT / 2.0;
        return hullMassKg
                * AssistGains.STANDARD.stickLinearMetresPerSecondSquared()
                * THRUST_HEADROOM
                / perDirection;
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
     * <p>Best effort by design, exactly like {@link #fitShieldField}. A ship whose extent the
     * block port cannot answer for yet still gets a complete, internally consistent rig at the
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
        // indices — the same correction fitShieldField makes.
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
     * @param cell the trunk's centre cell; the trunk and the port thrusters occupy its row
     * @param portX the x column left of the pivot
     * @param starboardX the x column right of it, at the mirrored distance
     * @param starboardRowOffset how far the starboard thrusters sit from the trunk row so that a
     *     pair's y arms cancel; {@code -1}, {@code 0}, or {@code +1}
     * @param description what the install summary reports
     */
    private record Anchor(
            BlockCell cell, int portX, int starboardX, int starboardRowOffset, String description) {

        /**
         * Lays the rig out about one point — the ship's centre of mass when it has one.
         *
         * <p>A component's force acts at its cell's <i>centre</i>, {@code cell + 0.5}, so the cell
         * whose centre is nearest a coordinate is {@code round(v - 0.5)}: that is what puts the
         * thruster row in the pivot's own plane and takes the pitch arm to zero. The two columns
         * are chosen so their centres straddle the pivot — {@code port + starboard + 1 == 2 * x} —
         * which cancels the pair's yaw torque exactly whenever {@code 2 * x} is an integer, as it
         * is for any uniform hull, and leaves at most a quarter-cell arm when it is not.
         *
         * <p>{@code port} is always one column left of the trunk's centre and {@code starboard} at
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
            int port = straddleBelow(pivot.x());
            int starboard = straddleAbove(pivot.x(), port);
            // The same straddle in y, and it is not optional. A pair sharing one row cancels its
            // yaw but keeps whatever pitch arm that row has, and a uniform hull with an even number
            // of block layers puts its centre of mass exactly on a cell boundary — half a metre from
            // any row's centre. A verifier measured that residual as 10 kN·m and 3.27 rad/s of
            // accumulated spin. When the two rows differ the starboard members move to the row that
            // makes the pair's arms equal and opposite.
            int starboardRow = straddleAbove(pivot.y(), cell.y());
            return new Anchor(cell, port, starboard, starboardRow - cell.y(), description);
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
         * layout needed two rows. That kept {@code port + starboard} unchanged, so each pair still
         * cancelled its own torque at equal throttles — but it gave the aft pair a ±1.5 m yaw lever
         * against the forward pair's ±0.5 m, and those columns are ill-conditioned enough that
         * {@code AllocationSettings.STANDARD_MAX_SWEEPS} does not converge them. Measured on the
         * boundary hull: a half-deflection stick left 29.4 kN·m of parasitic pitch and an
         * {@code INFEASIBLE} outcome the force did not deserve, and breaking a single block off the
         * hull after install was enough to do it at full deflection too. Same-column members leave
         * 0.0006 N·m.
         *
         * @param starboardSide true for the starboard member of the pair
         * @param aft true for the pair that pushes the hull backwards
         * @return the cell
         */
        BlockCell thruster(boolean starboardSide, boolean aft) {
            return starboardSide
                    ? new BlockCell(
                            starboardX, cell.y() + starboardRowOffset, cell.z() + (aft ? 1 : -1))
                    : new BlockCell(portX, cell.y(), cell.z() + (aft ? 1 : -1));
        }

        /**
         * The trunk node the starboard members hang off, or a plain extension when they do not
         * need one.
         *
         * <p>On a two-row layout the starboard pair sits one row off the trunk, so nothing on the
         * trunk is face-adjacent to it and both members would be isolated demand. This is the node
         * that attaches them. On a one-row layout the same cell is already a trunk node, so the
         * conduit goes on the end of the trunk instead — which keeps
         * {@link #TRUNK_CONDUIT_COUNT} true for every hull, and therefore keeps the ADR-0017
         * rating the rig sizes itself against the trunk it actually built.
         */
        BlockCell starboardStub() {
            return starboardRowOffset == 0
                    ? cell.offset(4, 0, 0)
                    : new BlockCell(starboardX, cell.y() + starboardRowOffset, cell.z());
        }

        /**
         * The row the shield emitters occupy: above the trunk, unless the starboard thrusters are
         * already there, in which case below it. Emitters must sit directly above or below a trunk
         * node to be fed by it, and no two rig components may share a cell.
         */
        BlockCell emitter(int column) {
            int row = cell.y() + (starboardRowOffset > 0 ? -1 : 1);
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

        static RigBudget of(ReactorTuning reactorTuning, ShieldTuning shieldTuning) {
            int rating = OverloadMath.networkRating(
                    TRUNK_CONDUIT_COUNT, TRUNK_BREAKER_COUNT, reactorTuning);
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
                        : "a trunk of " + TRUNK_CONDUIT_COUNT + " conduits and "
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
