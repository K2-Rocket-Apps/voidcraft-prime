// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.bootstrap;

import dev.voidcraft.adapter.fabric.VoidcraftServerTransport;
import dev.voidcraft.adapter.fake.FakeShipPhysicsAdapter;
import dev.voidcraft.application.ServerTickDriver;
import dev.voidcraft.bootstrap.engine.ShipEngines;
import dev.voidcraft.diagnostics.TickBudgetReport;
import dev.voidcraft.domain.port.ShipPhysicsPort;
import dev.voidcraft.persistence.ShipStateCodec;
import dev.voidcraft.replication.ObserverProjector;

import net.fabricmc.api.ModInitializer;
import net.minecraft.server.MinecraftServer;

/**
 * Illustrative composition root. It is the only module allowed to see every
 * other module, and in exchange it may not name a Valkyrien Skies package and
 * may not touch the network layer. Even the adapter around that engine is named
 * in one package of it only, {@code engine.vs}. Wiring and decoding live in different
 * modules on purpose: a module that can reach the domain must not also be the
 * module that reads client bytes.
 */
public final class VoidcraftComposition implements ModInitializer {

    private final ServerTickDriver driver = new ServerTickDriver();
    private final ShipStateCodec codec = new ShipStateCodec();
    private final ObserverProjector projector = new ObserverProjector();

    @Override
    public void onInitialize() {
        // Registry and lifecycle wiring happens here.
    }

    public ShipPhysicsPort physicsPortFor(MinecraftServer server, boolean headlessTest) {
        return headlessTest ? new FakeShipPhysicsAdapter() : ShipEngines.physicsPortFor(server);
    }

    public VoidcraftServerTransport transport(MinecraftServer server) {
        return new VoidcraftServerTransport(new TickDriverIngress(driver));
    }

    public TickBudgetReport report(MinecraftServer server) {
        return new TickBudgetReport(null, java.util.Map.of());
    }
}
