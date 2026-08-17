package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.bootstrap.devcommand.DevFixtureRegistry.DevFixtureRecord;
import dev.voidcraft.domain.component.ComponentCommandOrigin;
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
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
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
 * bridge stations as it is built. The rig is deliberately small and geometrically connected: power
 * nodes sit in a straight adjacent line so {@code PowerNetworkSystem}'s adjacency-based topology
 * actually forms one live network, and shield emitters sit adjacent to it so the power-shield
 * interaction has something real to show.
 */
final class DevFixtureRig {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-dev-commands");

    /** Declared reactor output ceiling, watts. */
    static final int REACTOR_CAPACITY_WATTS = 5_000;

    /** Declared storage capacity, watt-ticks. */
    static final int STORAGE_CAPACITY = 2_000;

    /** Declared consumer demand, watts. */
    static final int CONSUMER_DEMAND_WATTS = 500;

    /** Rated maximum thrust per fixture thruster, newtons. */
    static final double THRUSTER_MAX_THRUST_NEWTONS = 1_000.0;

    /** How far outside the hull the fitted shield field sits, metres. */
    static final double FIELD_STANDOFF_METRES = 1.5;

    /** Smallest half-extent a fitted field may have, so a one-block hull still has a real face. */
    static final double MIN_FIELD_HALF_EXTENT_METRES = 2.0;

    private DevFixtureRig() {
    }

    static String install(DevCommandContext ctx, ShipKey ship) {
        if (ctx.fixtures().isInstalled(ship)) {
            throw new DevCommandException(
                    "a fixture is already installed on " + ship + "; run 'fixture reset' first");
        }
        TickStamp tick = ctx.tick();
        DevFixtureRecord.Builder record = DevFixtureRecord.builder();
        try {
            ComponentKey reactor = registerPower(ctx, record, ship, PowerTypes.GENERATOR,
                    new BlockCell(0, 0, 0), REACTOR_CAPACITY_WATTS, REACTOR_CAPACITY_WATTS, tick);
            ComponentKey storage = registerPower(ctx, record, ship, PowerTypes.STORAGE,
                    new BlockCell(0, 0, 1), STORAGE_CAPACITY, STORAGE_CAPACITY, tick);
            ComponentKey consumer = registerPower(ctx, record, ship, PowerTypes.CONSUMER,
                    new BlockCell(0, 0, 2), CONSUMER_DEMAND_WATTS, CONSUMER_DEMAND_WATTS, tick);
            ComponentKey breaker = registerPower(ctx, record, ship, PowerTypes.BREAKER,
                    new BlockCell(0, 0, 3), 0, REACTOR_CAPACITY_WATTS, tick);

            ComponentKey thrusterA = registerThruster(
                    ctx, record, ship, new BlockCell(0, 0, 4), new ModelVector(0, 0, 1), tick);
            ComponentKey thrusterB = registerThruster(
                    ctx, record, ship, new BlockCell(0, 0, 5), new ModelVector(0, 0, -1), tick);

            List<ComponentKey> emitters = new ArrayList<>(ShieldRegion.values().length);
            List<BlockCell> emitterCells = List.of(
                    new BlockCell(0, 1, 0), new BlockCell(0, 1, 1), new BlockCell(0, 1, 2),
                    new BlockCell(0, 1, 3), new BlockCell(0, 1, 4), new BlockCell(0, 1, 5));
            ShieldRegion[] regions = ShieldRegion.values();
            for (int i = 0; i < regions.length; i++) {
                emitters.add(registerEmitter(ctx, record, ship, emitterCells.get(i), tick));
            }
            for (int i = 0; i < regions.length; i++) {
                assignEmitter(ctx, ship, regions[i], emitters.get(i));
            }
            String fittedField = fitShieldField(ctx, ship);

            StationDescriptor engineering = ctx.stations().bind(
                    ship, StationRoles.ENGINEERING, new BlockCell(0, 2, 0), ControlSharing.EXCLUSIVE, tick);
            record.station(engineering.id());
            StationDescriptor helm = ctx.stations().bind(
                    ship, StationRoles.HELM, new BlockCell(0, 2, 1), ControlSharing.EXCLUSIVE, tick);
            record.station(helm.id());

            ctx.fixtures().put(ship, record.build());
            return "installed fixture on " + ship + ": reactor=" + reactor + " storage=" + storage
                    + " consumer=" + consumer + " breaker=" + breaker
                    + " thrusters=[" + thrusterA + "," + thrusterB + "]"
                    + " emitters=" + emitters.size()
                    + " field=" + fittedField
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

    private static ComponentKey registerPower(
            DevCommandContext ctx,
            DevFixtureRecord.Builder record,
            ShipKey ship,
            ComponentTypeId typeId,
            BlockCell cell,
            int declaredCapacity,
            int linkCapacity,
            TickStamp tick) {
        PowerLinkExtension extension = new PowerLinkExtension(typeId, declaredCapacity, linkCapacity, true);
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
            TickStamp tick) {
        ThrusterExtension extension = new ThrusterExtension(
                ThrusterTypes.MANEUVERING_THRUSTER,
                THRUSTER_MAX_THRUST_NEWTONS,
                ActuatorControlState.ENABLED,
                1.0,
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
