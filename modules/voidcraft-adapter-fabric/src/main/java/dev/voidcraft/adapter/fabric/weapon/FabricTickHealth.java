package dev.voidcraft.adapter.fabric.weapon;

import dev.voidcraft.application.weapon.TickHealthPort;
import java.util.Objects;
import net.minecraft.server.MinecraftServer;

/** Mean of the server's recent tick times, for Nullstar adaptive break budgets (ADR-0151). */
public final class FabricTickHealth implements TickHealthPort {

    private final MinecraftServer server;

    public FabricTickHealth(MinecraftServer server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    @Override
    public double averageTickMillis() {
        long[] nanos = server.tickTimes;
        if (nanos == null || nanos.length == 0) {
            return 0.0;
        }
        long sum = 0L;
        for (long n : nanos) {
            sum += n;
        }
        return sum / (double) nanos.length / 1.0e6;
    }
}
