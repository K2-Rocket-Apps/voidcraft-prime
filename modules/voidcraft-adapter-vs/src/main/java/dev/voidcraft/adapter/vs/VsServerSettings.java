package dev.voidcraft.adapter.vs;

import org.valkyrienskies.core.impl.config.VSCoreConfig;

/** A snapshot of the active Valkyrien Skies server settings needed by Voidcraft operators. */
public record VsServerSettings(double shipLoadDistance, double shipUnloadDistance) {

    public static VsServerSettings active() {
        return new VsServerSettings(VSCoreConfig.SERVER.getShipLoadDistance(),
                VSCoreConfig.SERVER.getShipUnloadDistance());
    }
}
