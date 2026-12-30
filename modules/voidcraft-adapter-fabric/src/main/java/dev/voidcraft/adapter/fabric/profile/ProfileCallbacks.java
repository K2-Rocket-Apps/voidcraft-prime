package dev.voidcraft.adapter.fabric.profile;

import dev.voidcraft.model.profile.ShipProbe;
import dev.voidcraft.model.profile.TickWork;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

/** Keep each publisher at its original position in Fabric's END callback order. */
public final class ProfileCallbacks {
    private static ShipProbe observer = ShipProbe.OFF;

    private ProfileCallbacks() { }

    public static void observe(ShipProbe probe) {
        observer = probe;
    }

    public static void end(TickWork work, ServerTickEvents.EndTick callback) {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            observer.enter(null, work);
            try {
                callback.onEndTick(server);
            } finally {
                observer.leave();
            }
        });
    }
}
