package dev.voidcraft.bootstrap;

import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.application.component.ComponentTickDriver;
import dev.voidcraft.application.helm.FlightTickDriver;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.helm.PhysicsResultIngestor;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.persistence.component.AsyncComponentPersistence;
import dev.voidcraft.persistence.component.ComponentCodec;
import dev.voidcraft.persistence.component.FileComponentStore;
import dev.voidcraft.persistence.shield.FileShieldStore;
import dev.voidcraft.persistence.shield.ShieldCodec;
import dev.voidcraft.persistence.shield.ShieldPersister;
import java.nio.file.Path;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Composition root for Voidcraft Prime.
 *
 * <p>ADR-0002 Decision D1 makes this module the only one that may see every
 * other module, and in exchange forbids it {@code net.minecraft.network}: it
 * wires collaborators and handles nothing. Issue #10 composes the live Ship
 * API adapter with bounded component discovery, its tick driver, and
 * asynchronous persistence. Issue #20 registers the shield-emitter component
 * type and loads per-ship shield banks; the discovery catalog stays empty
 * because this issue does not author emitter blocks. Each tick binds
 * {@code frameOf} for active ships so classification uses the P1-fixed view.
 * Issue #12 registers both actuator types, solves propulsion against the
 * P1-fixed kinematics, commits materially changed demand throttles, and
 * publishes one actuator frame per active ship; actuator state persists
 * through the component store, so no separate propulsion store exists.
 * Issue #13 wires Helm sessions and the P1 physics-result ingestor through
 * {@code FlightTickDriver}: ingest consumes actuator generation (R6) before
 * bind, Helm demand feeds the same allocator, and shutdown quiesces P1.</p>
 *
 * <p>The class is deliberately not a registry, a feature flag holder, or a
 * service locator.</p>
 */
public final class VoidcraftBootstrap implements ModInitializer {

    /** Mod id declared in {@code fabric.mod.json}; the two must not drift apart. */
    public static final String MOD_ID = "voidcraft";

    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final int DISCOVERY_CELL_BUDGET = 4_096;
    private static final int OWNERSHIP_COMPONENT_BUDGET = 256;
    private static final int PERSISTENCE_CAPTURE_BUDGET = 256;

    private RuntimeState runtime;

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(this::startRuntime);
        ServerLifecycleEvents.SERVER_STOPPING.register(this::stopRuntime);
        ServerTickEvents.START_SERVER_TICK.register(this::startTick);
        ServerTickEvents.END_SERVER_TICK.register(this::endTick);
        LOGGER.info("Voidcraft Prime baseline initialised on the common entry point. "
                + "Shield emitter type is registered; discovery rules remain empty.");
    }

    private void startRuntime(MinecraftServer server) {
        ComponentTypeCatalog componentTypes = new ComponentTypeCatalog();
        componentTypes.register(ShieldEmitterTypes.emitterDescriptor());
        ThrusterTypes.registerInto(componentTypes);
        ComponentRegistry registry = new ComponentRegistry(componentTypes);
        ShieldSystem shields = new ShieldSystem(registry);
        PropulsionSystem propulsion = new PropulsionSystem(registry);
        PropulsionCommands propulsionCommands = new PropulsionCommands(propulsion, registry);
        HelmSystem helm = new HelmSystem(propulsion, propulsionCommands);
        PhysicsResultIngestor ingest = new PhysicsResultIngestor(propulsion);
        FlightTickDriver flight = new FlightTickDriver(helm, propulsion, ingest);
        registry.addListener(propulsion);
        VsShipAdapter ships = VsShipAdapter.attachTo(server);
        ships.lifecycle().addLifecycleListener(shields);
        ships.lifecycle().addLifecycleListener(propulsion);
        ships.lifecycle().addLifecycleListener(helm);
        ships.lifecycle().addLifecycleListener(flight);
        IncrementalComponentDiscovery discovery = new IncrementalComponentDiscovery(
                registry,
                new ComponentDiscoveryCatalog(),
                ships.blocks(),
                ships.lifecycle());
        ships.setIndexPublicationGate(discovery::readyForActivation);
        ComponentTickDriver tickDriver = new ComponentTickDriver(
                discovery, DISCOVERY_CELL_BUDGET, OWNERSHIP_COMPONENT_BUDGET);

        Path componentDirectory = server.getWorldPath(LevelResource.ROOT)
                .resolve("voidcraft")
                .resolve("components");
        AsyncComponentPersistence persistence = new AsyncComponentPersistence(
                new FileComponentStore(componentDirectory, new ComponentCodec(componentTypes)),
                PERSISTENCE_CAPTURE_BUDGET);
        try {
            persistence.loadAll(registry);
        } catch (RuntimeException corruptOrUnsupported) {
            LOGGER.error(
                    "Voidcraft component state in {} could not be loaded; the files were left in place",
                    componentDirectory,
                    corruptOrUnsupported);
        }
        Path shieldDirectory = server.getWorldPath(LevelResource.ROOT)
                .resolve("voidcraft")
                .resolve("shields");
        ShieldPersister shieldPersister = new ShieldPersister(
                new FileShieldStore(shieldDirectory, new ShieldCodec()));
        try {
            shieldPersister.loadAll(shields);
        } catch (RuntimeException corruptOrUnsupported) {
            LOGGER.error(
                    "Voidcraft shield state in {} could not be loaded; the files were left in place",
                    shieldDirectory,
                    corruptOrUnsupported);
        }
        runtime = new RuntimeState(
                server, ships, registry, shields, propulsion, flight, discovery, tickDriver,
                persistence, shieldPersister);
    }

    private void startTick(MinecraftServer server) {
        RuntimeState active = runtime;
        if (active == null || active.server() != server) {
            return;
        }
        active.persistence().drain(active.registry(), failure ->
                LOGGER.error("asynchronous Voidcraft component persistence failed", failure));
        active.ships().beginTick(server.getTickCount());
        active.ships().reconcileLifecycle();
        active.flight().ingestPhysics(active.ships().directory(), active.ships().physics());
        active.tickDriver().applyStructureEvents(active.ships().tick());
        active.shields().bindActiveFrames(
                active.ships().directory(), active.ships().state(), active.ships().tick());
        active.flight().bind(active.ships().directory(), active.ships().state());
    }

    private void endTick(MinecraftServer server) {
        RuntimeState active = runtime;
        if (active == null || active.server() != server) {
            return;
        }
        active.flight().solve(active.ships().directory(), active.ships().tick());
        active.tickDriver().commitOwnership(active.ships().tick());
        active.flight().commit(active.ships().directory(), active.ships().tick());
        active.persistence().capture(active.registry());
        active.shieldPersister().saveDirty(active.shields());
        active.flight().publish(
                active.ships().physics(), active.ships().directory(), active.ships().tick());
    }

    private void stopRuntime(MinecraftServer server) {
        RuntimeState active = runtime;
        if (active == null || active.server() != server) {
            return;
        }
        active.flight().beginQuiesce();
        active.persistence().flush(active.registry(), failure ->
                LOGGER.error("Voidcraft component persistence did not flush during shutdown", failure));
        active.shieldPersister().saveDirty(active.shields());
        runtime = null;
    }

    private record RuntimeState(
            MinecraftServer server,
            VsShipAdapter ships,
            ComponentRegistry registry,
            ShieldSystem shields,
            PropulsionSystem propulsion,
            FlightTickDriver flight,
            IncrementalComponentDiscovery discovery,
            ComponentTickDriver tickDriver,
            AsyncComponentPersistence persistence,
            ShieldPersister shieldPersister) {
    }
}
