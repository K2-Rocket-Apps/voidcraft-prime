package dev.voidcraft.bootstrap.planet;

import dev.voidcraft.adapter.fabric.VoidcraftBuildIdentity;
import dev.voidcraft.adapter.fabric.planet.PlanetWorldAccess;
import dev.voidcraft.persistence.planet.EngineWorld;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

/** Installs only the JDK bridge; normal mod initialization is too late to guard the first world access. */
public final class PlanetPreLaunch implements PreLaunchEntrypoint {
    @Override public void onPreLaunch() {
        install(PlanetWorldAccess.GLOBAL, VoidcraftBuildIdentity.ownEngine());
    }

    static void install(PlanetWorldAccess bridge, boolean own) {
        if (own) {
            bridge.install(world -> {
                var check = EngineWorld.inspect(world, EngineWorld.Engine.OWN);
                if (!check.allowed()) {
                    throw new PlanetWorldAccess.Refused(check.reason());
                }
            });
        } else {
            bridge.install(PlanetRecoveryGuard::requireSafeStartup);
        }
    }
}
