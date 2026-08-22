package dev.voidcraft.verification.issue25;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.station.StationCommandBus;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.domain.station.WeaponFireHandler;
import dev.voidcraft.domain.weapon.WeaponCommandOrigin;
import dev.voidcraft.domain.weapon.WeaponSystem;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationResult;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponResult;
import dev.voidcraft.model.weapon.WeaponState;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Server half of the Issue #25 weapon combat probe.
 *
 * <p>Assembles the real Issue #25 pipeline — {@code ComponentRegistry}, power allocation, the
 * shield chain {@code DamageEngine} depends on, {@code DamageEngine}, {@code WeaponSystem}, and
 * the real Issue #18 station protocol/command bus with {@code WeaponFireHandler} registered —
 * against the real {@code VsShipAdapter}, exactly like {@code WeaponFireIntegrationTest} does
 * against the fake, but now driven every real server tick and reachable by real connected
 * players through dev commands rather than direct method calls.
 *
 * <p>The dev commands deliberately do not bypass station authority the way {@code
 * helm-flight-smoke.sh}'s does: {@code fire} always goes through {@link StationCommandBus#submit}
 * and is dispatched by {@link StationCommandBus#drain} on the next {@link #driveTick}, so an
 * unauthorized fire attempt is refused by the real {@link StationProtocol} lease and proximity
 * check, not by a probe-side shortcut.
 */
public final class WeaponCombatProbe implements ModInitializer {

    private static final ModelVector FORWARD = new ModelVector(1, 0, 0);

    private static volatile VsShipAdapter adapter;
    private static ComponentRegistry registry;
    private static PowerNetworkSystem topology;
    private static PowerAllocationSystem allocation;
    private static ShieldSystem shields;
    private static DamageEngine damage;
    private static WeaponSystem weapons;
    private static StationRegistry stations;
    private static StationProtocol protocol;
    private static StationCommandBus bus;

    private static final AtomicLong ticks = new AtomicLong();
    private static final AtomicLong nextSessionId = new AtomicLong(1);
    private static volatile ComponentKey weaponMountKey;
    private static volatile long latestStationId = -1L;
    private static final Map<UUID, SessionKey> sessionByPlayer = new ConcurrentHashMap<>();
    private static final Map<UUID, AtomicLong> sequenceByPlayer = new ConcurrentHashMap<>();

    @Override
    public void onInitialize() {
        Evidence.record("probe-initialised", Evidence.fields(
                "source", Evidence.source(), "evidenceFile", Evidence.file().toString()));

        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            adapter = VsShipAdapter.attachTo(server);
            buildDomain();
            Evidence.record("adapter-attached", Evidence.fields());
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server ->
                Evidence.record("server-stopping", Evidence.fields(
                        "ticks", ticks.get(), "writeFailures", Evidence.writeFailures())));
        ServerTickEvents.END_SERVER_TICK.register(this::driveTick);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            StationProtocol current = protocol;
            if (current == null) {
                return;
            }
            ActorKey actor = ActorKeys.fromUuid(handler.getPlayer().getUUID());
            int closed = current.disconnect(actor, new TickStamp(Math.max(1L, ticks.get())));
            Evidence.record("player-disconnected", Evidence.fields(
                    "player", handler.getPlayer().getGameProfile().getName(), "sessionsClosed", closed));
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dispatcher.register(Commands.literal("vcweapon")
                        .requires(source -> source.hasPermission(2))
                        .then(Commands.literal("attach")
                                .then(Commands.argument("mount", BlockPosArgument.blockPos())
                                        .then(Commands.argument("power", BlockPosArgument.blockPos())
                                                .executes(WeaponCombatProbe::commandAttach))))
                        .then(Commands.literal("bindstation")
                                .then(Commands.argument("cell", BlockPosArgument.blockPos())
                                        .executes(WeaponCombatProbe::commandBindStation)))
                        .then(Commands.literal("opensession").executes(WeaponCombatProbe::commandOpenSession))
                        .then(Commands.literal("acquire").executes(WeaponCombatProbe::commandAcquire))
                        .then(Commands.literal("fire")
                                .then(Commands.argument("dx", DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("dy", DoubleArgumentType.doubleArg())
                                                .then(Commands.argument("dz", DoubleArgumentType.doubleArg())
                                                        .executes(WeaponCombatProbe::commandFire)))))
                        .then(Commands.literal("status").executes(WeaponCombatProbe::commandStatus))
                        .then(Commands.literal("shipinfo").executes(WeaponCombatProbe::commandShipInfo))
                        .then(Commands.literal("toworld")
                                .then(Commands.argument("cell", BlockPosArgument.blockPos())
                                        .executes(WeaponCombatProbe::commandToWorld)))
                        .then(Commands.literal("sample")
                                .then(Commands.argument("cell", BlockPosArgument.blockPos())
                                        .executes(WeaponCombatProbe::commandSample)))
                        .then(Commands.literal("traces").executes(WeaponCombatProbe::commandTraces))));
    }

    private static void buildDomain() {
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        WeaponTypes.registerInto(types);
        registry = new ComponentRegistry(types);
        topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
        BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
        shields = new ShieldSystem(registry, Optional.of(journal));
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, topology, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.of(journal), Optional.empty());
        BoundedInvalidationQueue invalidations = new BoundedInvalidationQueue(32);
        damage = new DamageEngine(
                adapter.directory(), adapter.state(), adapter.blocks(), registry, shields, shieldPower,
                ProductionMaterialCatalog.create(), DamageConfig.defaults(DamageTier.S), ProtectionPolicy.ALLOW_ALL,
                new DamageState(new DamageRuntimeConfig(8, 16, 8, 7, 32, 1, 1_000_000)),
                invalidations, Optional.of(journal));
        weapons = new WeaponSystem(registry, allocation, damage, adapter.state(), adapter.blocks(), Optional.empty());

        stations = new StationRegistry();
        protocol = new StationProtocol(
                stations, StationPolicy.standard(), StationPermissions.standard(), adapter.proximity());
        bus = new StationCommandBus(protocol, List.of(StationCommandKinds.WEAPON_REQUEST_FIRE));
        bus.register(new WeaponFireHandler(registry, weapons));
        bus.start();

        registry.addListener(topology);
        registry.addListener(allocation);
        adapter.lifecycle().addLifecycleListener(topology);
        adapter.lifecycle().addLifecycleListener(allocation);
        adapter.lifecycle().addLifecycleListener(shields);
        adapter.lifecycle().addLifecycleListener(shieldPower);
        adapter.lifecycle().addLifecycleListener(damage);
    }

    private void driveTick(MinecraftServer server) {
        VsShipAdapter current = adapter;
        if (current == null) {
            return;
        }
        long tickValue = ticks.incrementAndGet();
        TickStamp tick = new TickStamp(tickValue);
        try {
            current.beginTick(server.getTickCount());
            current.reconcileLifecycle();
            for (ShipHandle ship : current.directory().activeShips()) {
                protocol.observe(ship);
            }
            for (CommandAcknowledgement ack : bus.drain(tick)) {
                Evidence.record("fire-dispatched", Evidence.fields(
                        "session", ack.session().session(),
                        "incarnation", ack.session().incarnation(),
                        "sequence", ack.sequence(),
                        "status", ack.status().name(),
                        "fault", ack.reason().map(Enum::name).orElse(null),
                        "tick", tickValue));
            }
            shields.bindActiveFrames(current.directory(), current.state(), tick);
            damage.beginTick(tick);
            Map<ShipKey, String> frameAtBeginTick = new LinkedHashMap<>();
            for (ShipHandle ship : current.directory().activeShips()) {
                weapons.declareDemand(ship, tick);
                var frame = current.state().frameOf(ship);
                if (frame.isAvailable()) {
                    frameAtBeginTick.put(ship.ship(), frame.orElseThrow().toString());
                }
            }
            topology.pumpTopology();
            for (ShipHandle ship : current.directory().activeShips()) {
                allocation.solve(ship, tick);
                weapons.solve(ship, tick);
            }
            for (ShipHandle ship : current.directory().activeShips()) {
                var frameAtResolveFire = current.state().frameOf(ship);
                String before = frameAtBeginTick.get(ship.ship());
                if (before != null && frameAtResolveFire.isAvailable()
                        && !before.equals(frameAtResolveFire.orElseThrow().toString())) {
                    Evidence.record("frame-drift-detected", Evidence.fields(
                            "tick", tickValue,
                            "frameAtBeginTick", before,
                            "frameAtResolveFire", frameAtResolveFire.orElseThrow().toString()));
                }
                var submitted = weapons.resolveFire(ship, tick);
                if (!submitted.isEmpty()) {
                    Evidence.record("raycast-submitted", Evidence.fields(
                            "count", submitted.size(),
                            "allAvailable", submitted.stream().allMatch(
                                    dev.voidcraft.model.damage.DamageResult::isAvailable),
                            "tick", tickValue));
                }
            }
            damage.resolveQueued();
            damage.commitResolved();
            protocol.expire(tick);
            for (ShipHandle ship : current.directory().activeShips()) {
                current.physics().drainResults(ship, frame -> { });
                current.physics().publish(new ActuatorFrame(
                        ship, current.nextFrameVersion(), current.tick(), ActuatorGeneration.INITIAL, Wrench.ZERO));
            }
        } catch (RuntimeException failure) {
            Evidence.record("tick-failed", Evidence.fields(
                    "tick", tickValue, "exception", failure.getClass().getName(),
                    "message", String.valueOf(failure.getMessage())));
        }
    }

    private static TickStamp stamp() {
        return new TickStamp(Math.max(1L, ticks.get()));
    }

    private static Optional<ShipHandle> firstActiveShip() {
        for (ShipHandle ship : adapter.directory().activeShips()) {
            return Optional.of(ship);
        }
        return Optional.empty();
    }

    private static int commandAttach(CommandContext<CommandSourceStack> context)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        BlockCell mount = cellOf(context, "mount");
        BlockCell power = cellOf(context, "power");
        Optional<ShipHandle> ship = firstActiveShip();
        if (ship.isEmpty()) {
            context.getSource().sendFailure(Component.literal("vcweapon attach: no active ship"));
            return 0;
        }
        WeaponExtension extension = new WeaponExtension(
                WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ,
                WeaponState.initial());
        ComponentRecord weapon = registry.register(
                ship.get().ship(), WeaponTypes.BEAM_MOUNT, new ComponentPlacement(mount, FORWARD),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(extension), ComponentCause.FIXTURE, stamp()).orElseThrow();
        weaponMountKey = weapon.key();
        registry.register(
                ship.get().ship(), PowerTypes.GENERATOR, new ComponentPlacement(power, FORWARD),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(PowerTypes.GENERATOR, 4000, 16, true)),
                ComponentCause.FIXTURE, stamp());
        String shieldFieldFit = fitShieldFieldToShip(ship.get());
        Evidence.record("weapon-attached", Evidence.fields(
                "mountKey", weapon.key().toString(), "mount", cellFields(mount), "power", cellFields(power),
                "shieldFieldFit", shieldFieldFit));
        context.getSource().sendSuccess(() -> Component.literal(
                "vcweapon attach: mount=" + weapon.key() + " at " + mount), true);
        return 1;
    }

    /**
     * Re-centres the ship's shield field on its own hull, the same fix {@code DevFixtureRig}
     * documents: {@link ShieldFieldGeometry#standard()} is a box about model {@code (0,0,0)}, but a
     * Valkyrien Skies ship's model (shipyard) coordinates sit far from that origin, so an
     * unrefitted box classifies every real hit as {@code INVALID_IMPACT}.
     *
     * <p>Best effort, and it says so in the evidence: this exists specifically to fix a class of
     * bug ({@code INVALID_HIT} at {@code SHIELD_RESOLUTION} from an unfitted box) that would
     * otherwise be silent and hard to tell apart from a genuinely broken raycast, so a failure
     * here must not itself be silent.
     *
     * @return {@code "fitted"}, or {@code "default(<reason>)"} naming why the default box was kept
     */
    private static String fitShieldFieldToShip(ShipHandle ship) {
        var frameResult = adapter.state().frameOf(ship);
        if (!frameResult.isAvailable()) {
            return "default(frame-unavailable)";
        }
        var bank = shields.snapshot(ship.ship());
        if (!bank.isAvailable()) {
            return "default(no-bank)";
        }
        ShieldFieldGeometry standard = ShieldFieldGeometry.standard();
        ShieldFieldGeometry fitted = new ShieldFieldGeometry(
                frameResult.orElseThrow().modelAnchor(),
                standard.halfExtents(),
                standard.surfaceEpsilonMetres(),
                standard.maxNormalizedDistance(),
                standard.interiorPolicy(),
                standard.outsidePolicy(),
                standard.tieOrder());
        var updated = shields.setGeometry(ship.ship(), bank.orElseThrow().revision(), fitted);
        if (!updated.isAvailable()) {
            return "default(setGeometry-" + updated.fault().orElseThrow().code() + ")";
        }
        return "fitted";
    }

    private static int commandBindStation(CommandContext<CommandSourceStack> context)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        BlockCell cell = cellOf(context, "cell");
        Optional<ShipHandle> ship = firstActiveShip();
        if (ship.isEmpty()) {
            context.getSource().sendFailure(Component.literal("vcweapon bindstation: no active ship"));
            return 0;
        }
        StationDescriptor station = stations.bind(
                ship.get().ship(), dev.voidcraft.model.station.StationRoles.TACTICAL, cell,
                ControlSharing.EXCLUSIVE, stamp());
        latestStationId = station.id().value();
        Evidence.record("station-bound", Evidence.fields(
                "stationId", station.id().value(), "cell", cellFields(cell)));
        context.getSource().sendSuccess(() -> Component.literal(
                "vcweapon bindstation: stationId=" + station.id().value() + " at " + cell), true);
        return 1;
    }

    private static int commandOpenSession(CommandContext<CommandSourceStack> context) {
        ServerPlayer player;
        try {
            player = context.getSource().getPlayerOrException();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            context.getSource().sendFailure(Component.literal("vcweapon opensession: must be run by a player"));
            return 0;
        }
        Optional<ShipHandle> ship = firstActiveShip();
        if (ship.isEmpty() || latestStationId < 0) {
            context.getSource().sendFailure(Component.literal("vcweapon opensession: no ship or station"));
            return 0;
        }
        ActorKey actor = ActorKeys.fromUuid(player.getUUID());
        SessionKey key = new SessionKey(nextSessionId.getAndIncrement(), 1L);
        StationResult<?> result = protocol.openSession(
                key, actor, ship.get(), new dev.voidcraft.model.station.StationId(latestStationId),
                StationAccessMode.PHYSICAL, stamp());
        boolean available = result.isAvailable();
        if (available) {
            sessionByPlayer.put(player.getUUID(), key);
            sequenceByPlayer.putIfAbsent(player.getUUID(), new AtomicLong(0));
        }
        Evidence.record("session-open-attempt", Evidence.fields(
                "player", player.getGameProfile().getName(),
                "session", key.session(), "available", available,
                "fault", available ? null : result.fault().map(Object::toString).orElse("unknown")));
        context.getSource().sendSuccess(() -> Component.literal(
                "vcweapon opensession: available=" + available), true);
        return available ? 1 : 0;
    }

    private static int commandAcquire(CommandContext<CommandSourceStack> context) {
        ServerPlayer player;
        try {
            player = context.getSource().getPlayerOrException();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            context.getSource().sendFailure(Component.literal("vcweapon acquire: must be run by a player"));
            return 0;
        }
        SessionKey key = sessionByPlayer.get(player.getUUID());
        if (key == null) {
            context.getSource().sendFailure(Component.literal("vcweapon acquire: no open session"));
            return 0;
        }
        StationResult<?> result = protocol.acquire(key, stamp());
        boolean available = result.isAvailable();
        Evidence.record("lease-acquire-attempt", Evidence.fields(
                "player", player.getGameProfile().getName(), "session", key.session(),
                "available", available,
                "fault", available ? null : result.fault().map(Object::toString).orElse("unknown")));
        context.getSource().sendSuccess(() -> Component.literal(
                "vcweapon acquire: available=" + available), true);
        return available ? 1 : 0;
    }

    private static int commandFire(CommandContext<CommandSourceStack> context) {
        ServerPlayer player;
        try {
            player = context.getSource().getPlayerOrException();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            context.getSource().sendFailure(Component.literal("vcweapon fire: must be run by a player"));
            return 0;
        }
        Optional<ShipHandle> ship = firstActiveShip();
        ComponentKey weapon = weaponMountKey;
        if (ship.isEmpty() || weapon == null) {
            context.getSource().sendFailure(Component.literal("vcweapon fire: no ship or weapon"));
            return 0;
        }
        double dx = DoubleArgumentType.getDouble(context, "dx");
        double dy = DoubleArgumentType.getDouble(context, "dy");
        double dz = DoubleArgumentType.getDouble(context, "dz");
        // A player who never opened a session fires under a session nobody ever authenticated, so
        // StationCommandBus.submit refuses it NOT_AUTHENTICATED — the real pipeline's answer to an
        // unauthorized fire attempt, not a probe-side shortcut.
        SessionKey key = sessionByPlayer.computeIfAbsent(
                player.getUUID(), ignored -> new SessionKey(nextSessionId.getAndIncrement(), 1L));
        long sequence = sequenceByPlayer
                .computeIfAbsent(player.getUUID(), ignored -> new AtomicLong(0))
                .incrementAndGet();
        CommandEnvelope envelope = new CommandEnvelope(
                key, sequence, StationCommandKinds.WEAPON_REQUEST_FIRE, ship.get(),
                new dev.voidcraft.model.station.StationId(Math.max(1L, latestStationId)),
                new CommandTarget.OnComponent(weapon),
                new CommandPayload.WeaponFireRequestPayload(new ModelVector(dx, dy, dz)));
        CommandAcknowledgement ack = bus.submit(envelope, stamp());
        Evidence.record("fire-submitted", Evidence.fields(
                "player", player.getGameProfile().getName(), "session", key.session(),
                "sequence", sequence, "status", ack.status().name(),
                "fault", ack.reason().map(Enum::name).orElse(null)));
        context.getSource().sendSuccess(() -> Component.literal(
                "vcweapon fire: submit=" + ack.status()
                        + ack.reason().map(f -> " (" + f + ")").orElse("")), true);
        return ack.status() == CommandStatus.ACCEPTED ? 1 : 0;
    }

    private static int commandStatus(CommandContext<CommandSourceStack> context) {
        ComponentKey weapon = weaponMountKey;
        Optional<ShipHandle> ship = firstActiveShip();
        if (weapon == null || ship.isEmpty()) {
            context.getSource().sendSuccess(() -> Component.literal("vcweapon status: no fixture"), false);
            return 0;
        }
        var record = registry.get(weapon, ship.get().ship());
        if (!record.isAvailable()) {
            context.getSource().sendSuccess(() -> Component.literal("vcweapon status: weapon unknown"), false);
            return 0;
        }
        WeaponExtension extension = (WeaponExtension) record.orElseThrow().extension().orElseThrow();
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("operatingState", record.orElseThrow().operatingState().name());
        fields.put("capacitorCharge", extension.state().capacitorCharge());
        fields.put("heat", extension.state().heat());
        fields.put("cooldownRemainingTicks", extension.state().cooldownRemainingTicks());
        fields.put("tick", ticks.get());
        Evidence.record("weapon-status", fields);
        context.getSource().sendSuccess(() -> Component.literal("vcweapon status: " + fields), false);
        return 1;
    }

    private static int commandShipInfo(CommandContext<CommandSourceStack> context) {
        Optional<ShipHandle> ship = firstActiveShip();
        if (ship.isEmpty()) {
            context.getSource().sendSuccess(() -> Component.literal("vcweapon shipinfo: no active ship"), false);
            return 0;
        }
        var frame = adapter.state().frameOf(ship.get());
        context.getSource().sendSuccess(() -> Component.literal(
                "vcweapon shipinfo: ship=" + ship.get().ship() + " frame=" + frame), false);
        return 1;
    }

    private static int commandToWorld(CommandContext<CommandSourceStack> context)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        BlockCell cell = cellOf(context, "cell");
        Optional<ShipHandle> ship = firstActiveShip();
        if (ship.isEmpty()) {
            context.getSource().sendFailure(Component.literal("vcweapon toworld: no active ship"));
            return 0;
        }
        var frame = adapter.state().frameOf(ship.get());
        if (!frame.isAvailable()) {
            context.getSource().sendFailure(Component.literal("vcweapon toworld: ship frame unavailable"));
            return 0;
        }
        var world = frame.orElseThrow().toWorld(cell.centreInModel());
        context.getSource().sendSuccess(() -> Component.literal(
                "vcweapon toworld: " + cell + " -> world x=" + world.x() + " y=" + world.y() + " z=" + world.z()), false);
        return 1;
    }

    /** Diagnostic only: exposes exactly what {@link dev.voidcraft.domain.weapon.WeaponRaycast}
     * would see at one ship-local cell, to debug a raycast that resolved without hitting the
     * fixture's own placed target. */
    private static int commandSample(CommandContext<CommandSourceStack> context)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        BlockCell cell = cellOf(context, "cell");
        Optional<ShipHandle> ship = firstActiveShip();
        if (ship.isEmpty()) {
            context.getSource().sendFailure(Component.literal("vcweapon sample: no active ship"));
            return 0;
        }
        var sample = adapter.blocks().sample(ship.get(), cell);
        context.getSource().sendSuccess(() -> Component.literal(
                "vcweapon sample: " + cell + " -> " + sample), false);
        return 1;
    }

    /** Diagnostic only: {@code DamageEngineIntegrationTest}'s own tool for "what happened to this
     * queued damage request", exposed live to debug a submission that never visibly committed. */
    private static int commandTraces(CommandContext<CommandSourceStack> context) {
        Optional<ShipHandle> ship = firstActiveShip();
        if (ship.isEmpty()) {
            context.getSource().sendFailure(Component.literal("vcweapon traces: no active ship"));
            return 0;
        }
        var traces = damage.traces(ship.get().ship());
        int queued = damage.state().queuedCount(ship.get().ship());
        context.getSource().sendSuccess(() -> Component.literal(
                "vcweapon traces: queuedCount=" + queued + " traces=" + traces), false);
        return 1;
    }

    private static BlockCell cellOf(CommandContext<CommandSourceStack> context, String name)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        // Plain getBlockPos, not getLoadedBlockPos: these cells are ship-local model-space
        // coordinates used for pure ComponentRegistry/StationRegistry bookkeeping, not a claim
        // about which world chunk is currently loaded. A freshly assembled ship's own model
        // anchor sits at whatever shipyard offset Valkyrien Skies assigned it, which the console
        // issuing this command has no reason to have loaded yet.
        var pos = BlockPosArgument.getBlockPos(context, name);
        return new BlockCell(pos.getX(), pos.getY(), pos.getZ());
    }

    private static Map<String, Object> cellFields(BlockCell cell) {
        return Evidence.fields("x", cell.x(), "y", cell.y(), "z", cell.z());
    }
}
