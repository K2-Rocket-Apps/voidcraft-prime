package dev.voidcraft.bootstrap.planet;

import dev.voidcraft.adapter.fabric.planet.PlanetWorldAccess;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

/** Installs only the JDK bridge; normal mod initialization is too late to guard the first world access. */
public final class PlanetPreLaunch implements PreLaunchEntrypoint {
    @Override public void onPreLaunch() {
        PlanetWorldAccess.GLOBAL.install(PlanetRecoveryGuard::requireSafeStartup);
    }
}
