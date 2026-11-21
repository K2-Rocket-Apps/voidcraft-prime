package dev.voidcraft.adapter.fabric.client.space;

import dev.voidcraft.client.space.SkyDiagnostics;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code /voidcraftsky}: what the sky's last frame did with each body, and why (Issue #40's diagnostics).
 *
 * <p>A client command, answered from this client's own record of its own frame ({@link SkyDiagnostics}), so it
 * needs no permission, asks the server for nothing and discloses nothing the sky did not already send. It prints, for
 * the main view and for the viewscreen's nested pass, every presented body's surface, depth rank, size in pixels, the
 * level of detail it got, whether it was culled and why, the angle it was turned to at the game time the frame saw,
 * and the sky's revision; and the textures the sky holds. A sky the server sent that this client could not read is
 * named, with the reason.
 */
public final class SkyInspectionCommand {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/space-sky");

    private SkyInspectionCommand() {
    }

    /** Registers the command. Called once from the client entry point. */
    public static void registerAll() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommandManager.literal("voidcraftsky").executes(context -> {
                    List<String> lines = report();
                    for (String line : lines) {
                        context.getSource().sendFeedback(Component.literal(line));
                        LOGGER.info("SKYINSPECT {}", line);
                    }
                    return lines.size();
                })));
    }

    /** @return the report, one line each */
    static List<String> report() {
        List<String> lines = new ArrayList<>();
        frame("main view", CelestialPass.mainDiagnostics().last(), lines);
        frame("viewscreen pass", CelestialPass.secondaryDiagnostics().last(), lines);
        lines.addAll(SpaceTextures.report());
        if (CelestialPass.mainDiagnostics().last().isEmpty()) {
            // The main view's report says it once when it has a frame; with none, this is the only place.
            SkyProjectionClientState.refusal().ifPresent(reason -> lines.add("the last sky refused: " + reason));
        }
        return lines;
    }

    private static void frame(String name, Optional<SkyDiagnostics.Frame> frame, List<String> lines) {
        if (frame.isEmpty()) {
            lines.add(name + ": no frame has drawn the celestial sky yet (this is only in voidcraft:space)");
            return;
        }
        lines.addAll(frame.get().lines());
    }
}
