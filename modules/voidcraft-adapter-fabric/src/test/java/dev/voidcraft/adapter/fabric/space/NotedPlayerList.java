package dev.voidcraft.adapter.fabric.space;

import java.util.List;
import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.world.level.Level;

/**
 * A server's player list that sends nothing and notes whom each packet was for: the players of one world, by its name,
 * or {@code everybody}. {@code WeatherMixinRegistrationTest} makes it without its constructor.
 */
public final class NotedPlayerList extends DedicatedPlayerList {

    private List<String> told;

    private NotedPlayerList() {
        super(null, null, null);
    }

    /** @param notes where to note whom a packet was for */
    public void noteIn(List<String> notes) {
        told = notes;
    }

    @Override
    public void broadcastAll(Packet<?> packet) {
        told.add("everybody");
    }

    @Override
    public void broadcastAll(Packet<?> packet, ResourceKey<Level> dimension) {
        told.add(dimension.location().toString());
    }
}
