package dev.voidcraft.adapter.fabric.client.farhull;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import dev.voidcraft.client.farhull.ShipLodSettings;
import java.util.List;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code /voidcraftfar}: what this client holds of the far hulls (Issue #999), one line a hull: her owner (near, far
 * or none), the level drawn, the levels held, their bytes and the age of her last update; and {@code /voidcraftfar
 * distance <km>} sets the ship visual distance as the graphics page does; {@code /voidcraftfar terrain} prints the
 * distant-ground pass's source and counters (Issue #1002). A client command: it needs no permission and
 * asks the server for nothing.
 */
public final class FarHullCommand {
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/far-hull");

    private FarHullCommand() {
    }

    /** Registers the command; once, from the client entry point. */
    public static void registerAll() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommandManager.literal("voidcraftfar")
                        .executes(context -> {
                            List<String> lines = FarHullClient.describe();
                            for (String line : lines) {
                                context.getSource().sendFeedback(Component.literal(line));
                                LOGGER.info("FARHULL {}", line);
                            }
                            return lines.size();
                        })
                        .then(ClientCommandManager.literal("terrain").executes(context -> {
                            String line = dev.voidcraft.adapter.fabric.client.terrain.TerrainLodPass.describe();
                            context.getSource().sendFeedback(Component.literal(line));
                            LOGGER.info("FARTERRAIN {}", line);
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("distance")
                                .then(ClientCommandManager.argument("km", IntegerArgumentType.integer(0, 48))
                                        .executes(context -> {
                                            ShipLodSettings next = new ShipLodSettings(
                                                    IntegerArgumentType.getInteger(context, "km"));
                                            ShipLodSettingsStore.set(next);
                                            context.getSource().sendFeedback(Component.literal(
                                                    "ship visual distance: " + next.label()));
                                            return 1;
                                        })))));
    }
}
