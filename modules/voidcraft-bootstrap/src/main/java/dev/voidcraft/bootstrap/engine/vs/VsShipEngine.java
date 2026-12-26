package dev.voidcraft.bootstrap.engine.vs;

import dev.voidcraft.adapter.vs.AssemblerAttribution;
import dev.voidcraft.adapter.vs.VsHeldCrew;
import dev.voidcraft.adapter.vs.VsServerSettings;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.bootstrap.engine.AssemblyWatch;
import dev.voidcraft.bootstrap.engine.HeldCrew;
import dev.voidcraft.bootstrap.engine.ShipEngine;
import dev.voidcraft.bootstrap.engine.ShipLoadDistances;
import dev.voidcraft.bootstrap.engine.ShipWorld;
import java.io.InputStream;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;

/** Valkyrien Skies, through {@code voidcraft-adapter-vs}. It decides nothing: every call goes straight through. */
public final class VsShipEngine implements ShipEngine {

    /** Where Valkyrien Skies looks in every mod's data for the mass of a block. */
    private static final String BLOCK_MASSES = "/data/valkyrienskies/vs_mass/";

    @Override
    public void registerAttachments() {
        VsShipAdapter.registerAttachments();
    }

    @Override
    public ShipWorld attachTo(MinecraftServer server, boolean worldResidency, boolean flightProbe) {
        return new VsShipWorld(server, VsShipAdapter.attachTo(server, worldResidency, flightProbe));
    }

    @Override
    public void watchAssemblies(AssemblyWatch watch) {
        AssemblerAttribution.install(watch == null ? null : new AssemblerAttribution.Watch() {
            @Override
            public Set<Long> engineIds() {
                return watch.engineIds();
            }

            @Override
            public void assembled(Set<Long> before, Set<Long> after, UUID player) {
                watch.assembled(before, after, player);
            }
        });
    }

    @Override
    public void setHeldCrew(HeldCrew crew) {
        if (crew == null) {
            VsHeldCrew.clear();
        } else {
            VsHeldCrew.heldBy(crew::carrying, crew::shipsMoved, crew::returned);
        }
    }

    @Override
    public ShipLoadDistances loadDistances() {
        VsServerSettings active = VsServerSettings.active();
        return new ShipLoadDistances(active.shipLoadDistance(), active.shipUnloadDistance());
    }

    @Override
    public InputStream blockMassTable(String table) {
        return VsShipEngine.class.getResourceAsStream(BLOCK_MASSES + table + ".json");
    }
}
