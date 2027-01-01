package dev.voidcraft.bootstrap.engine.own;

import dev.voidcraft.bootstrap.engine.AssemblyWatch;
import dev.voidcraft.bootstrap.engine.ShipEngine;
import dev.voidcraft.bootstrap.engine.ShipLoadDistances;
import dev.voidcraft.bootstrap.engine.ShipWorld;
import dev.voidcraft.persistence.hull.FileShipPackages;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

/** No world state or engine-specific attachment registration survives a server restart. */
public final class OwnShipEngine implements ShipEngine {

    @Override
    public void registerAttachments() {
        // The package writer stores complete ships independently of host chunks.
    }

    @Override
    public ShipWorld attachTo(MinecraftServer server, boolean worldResidency, boolean flightProbe) {
        var packages = new FileShipPackages(server.getWorldPath(LevelResource.ROOT));
        try {
            return new OwnShipWorld(server, new StoredFleet(packages.headers()));
        } catch (IOException damaged) {
            throw new UncheckedIOException("Cannot open the saved ship directory", damaged);
        }
    }

    @Override
    public void watchAssemblies(AssemblyWatch watch) {
        if (watch != null) {
            throw new IllegalStateException("Manual assembly is unavailable in the flight prototype");
        }
    }

    @Override
    public ShipLoadDistances loadDistances() {
        return EngineSettings.load(FabricLoader.getInstance().getConfigDir()).distances();
    }

    @Override
    public InputStream blockMassTable(String table) {
        return switch (table) {
            case "voidcraft_five_class", "voidcraft_breach_field" ->
                    OwnShipEngine.class.getResourceAsStream("/data/voidcraft/ship_mass/" + table + ".json");
            default -> null;
        };
    }
}
